/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';

export type SqlParam = string | number | bigint | null | Uint8Array;

export interface RunResult {
  changes: number;
  lastInsertRowid: number;
}

function normalizeParams(params: unknown[]): SqlParam[] {
  return params.map((value) => {
    if (value === undefined) return null;
    if (typeof value === 'boolean') return value ? 1 : 0;
    return value as SqlParam;
  });
}

/** Thin synchronous wrapper around node:sqlite with a stable, typed surface. */
export class SqliteDatabase {
  readonly raw: DatabaseSync;
  readonly path: string;

  constructor(dbPath: string) {
    this.path = dbPath;
    if (dbPath !== ':memory:') {
      fs.mkdirSync(path.dirname(path.resolve(dbPath)), { recursive: true });
    }
    this.raw = new DatabaseSync(dbPath);
    this.raw.exec('PRAGMA foreign_keys = ON; PRAGMA busy_timeout = 5000;');
    if (dbPath !== ':memory:') {
      this.raw.exec('PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL;');
    }
  }

  exec(sql: string): void {
    this.raw.exec(sql);
  }

  prepare(sql: string) {
    return this.raw.prepare(sql);
  }

  get<T = any>(sql: string, params: unknown[] = []): T | undefined {
    const row = this.raw.prepare(sql).get(...normalizeParams(params));
    return row as T | undefined;
  }

  all<T = any>(sql: string, params: unknown[] = []): T[] {
    return this.raw.prepare(sql).all(...normalizeParams(params)) as T[];
  }

  run(sql: string, params: unknown[] = []): RunResult {
    const result = this.raw.prepare(sql).run(...normalizeParams(params));
    return {
      changes: Number(result.changes ?? 0),
      lastInsertRowid: Number(result.lastInsertRowid ?? 0),
    };
  }

  transaction<T>(fn: () => T): T {
    this.raw.exec('BEGIN IMMEDIATE');
    try {
      const result = fn();
      this.raw.exec('COMMIT');
      return result;
    } catch (err) {
      try {
        this.raw.exec('ROLLBACK');
      } catch {
        // ignore rollback failure
      }
      throw err;
    }
  }

  tableExists(table: string): boolean {
    const row = this.get<{ name: string }>(
      "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?",
      [table],
    );
    return Boolean(row);
  }

  tableColumns(table: string): string[] {
    if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(table)) return [];
    return this.all<{ name: string }>(`PRAGMA table_info(${table})`).map((row) => row.name);
  }

  close(): void {
    try {
      if (this.path !== ':memory:') this.raw.exec('PRAGMA wal_checkpoint(TRUNCATE);');
    } catch {
      // ignore checkpoint failures on close
    }
    this.raw.close();
  }
}

export function openSqliteDatabase(dbPath: string): SqliteDatabase {
  return new SqliteDatabase(dbPath);
}

export const CANONICAL_USERS_TABLE_SQL = `
  CREATE TABLE IF NOT EXISTS users (
    id TEXT PRIMARY KEY,
    email TEXT,
    username TEXT,
    name TEXT NOT NULL,
    password_hash TEXT,
    role TEXT NOT NULL DEFAULT 'user',
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
  );
`;

export const USER_IDENTITIES_TABLE_SQL = `
  CREATE TABLE IF NOT EXISTS user_identities (
    provider TEXT NOT NULL,
    subject TEXT NOT NULL,
    user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    email TEXT,
    created_at INTEGER NOT NULL,
    PRIMARY KEY (provider, subject)
  );
`;

/**
 * Ensures the canonical auth tables/columns/indexes exist.
 * Safe for legacy databases: only adds missing columns; never drops data.
 */
export function ensureAuthTables(db: SqliteDatabase): void {
  db.exec(CANONICAL_USERS_TABLE_SQL);

  const columns = new Set(db.tableColumns('users'));
  const addColumn = (name: string, definition: string) => {
    if (!columns.has(name)) {
      db.exec(`ALTER TABLE users ADD COLUMN ${name} ${definition}`);
      columns.add(name);
    }
  };
  addColumn('email', 'TEXT');
  addColumn('username', 'TEXT');
  addColumn('password_hash', 'TEXT');
  addColumn('role', "TEXT NOT NULL DEFAULT 'user'");
  addColumn('updated_at', 'INTEGER NOT NULL DEFAULT 0');
  if (!columns.has('created_at')) {
    addColumn('created_at', 'INTEGER NOT NULL DEFAULT 0');
  }
  db.exec('UPDATE users SET updated_at = created_at WHERE updated_at = 0');
  db.exec('UPDATE users SET role = \'user\' WHERE role IS NULL OR role = \'\'');

  db.exec(USER_IDENTITIES_TABLE_SQL);
  db.exec('CREATE UNIQUE INDEX IF NOT EXISTS idx_users_email_unique ON users(email) WHERE email IS NOT NULL');
  db.exec('CREATE UNIQUE INDEX IF NOT EXISTS idx_users_username_unique ON users(username) WHERE username IS NOT NULL');
}
