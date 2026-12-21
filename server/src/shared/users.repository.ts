/**
 * LATEINLABS SHARED BACKEND CONTRACT v1 — VENDORED FILE
 * Spec: server/README.md ("Shared backend contract").
 * MUST remain byte-identical across Fasti, Horrea and Instrumenta.
 * Sync check: npm test -- test/contract.test.ts
 */
import crypto from 'node:crypto';
import {
  EMAIL_PATTERN,
  ERROR_CODES,
  USERNAME_PATTERN,
  type UserDTO,
  type UserRecord,
} from './contract.ts';
import type { SqliteDatabase } from './db.ts';
import { HttpError } from './errors.ts';

export interface UserRepositoryOptions {
  /** App-specific columns on `users` that may be written via `extras`. */
  extraColumns?: string[];
}

export interface CreateUserInput {
  id?: string;
  email?: string | null;
  username?: string | null;
  name: string;
  passwordHash?: string | null;
  role?: string;
  createdAt?: number;
  extras?: Record<string, unknown>;
}

export interface UpdateUserInput {
  name?: string;
  email?: string | null;
  username?: string | null;
  passwordHash?: string | null;
  role?: string;
}

export function normalizeEmail(raw: unknown): string | null {
  if (raw === undefined || raw === null) return null;
  const value = String(raw).trim().toLowerCase();
  if (!value) return null;
  if (value.length > 254 || !EMAIL_PATTERN.test(value)) {
    throw new HttpError(400, ERROR_CODES.INVALID_INPUT, 'Invalid email address.');
  }
  return value;
}

export function normalizeUsername(raw: unknown): string | null {
  if (raw === undefined || raw === null) return null;
  const value = String(raw).trim().toLowerCase();
  if (!value) return null;
  if (!USERNAME_PATTERN.test(value)) {
    throw new HttpError(
      400,
      ERROR_CODES.INVALID_INPUT,
      'Username must be 3-32 characters (letters, numbers, _, ., -).',
    );
  }
  return value;
}

export function normalizeName(raw: unknown): string | null {
  if (raw === undefined || raw === null) return null;
  const value = String(raw).trim();
  if (!value) return null;
  return value.slice(0, 120);
}

function mapUserRow(row: Record<string, any>): UserRecord {
  return {
    id: String(row.id),
    email: row.email === undefined || row.email === null || row.email === '' ? null : String(row.email),
    username:
      row.username === undefined || row.username === null || row.username === ''
        ? null
        : String(row.username),
    name: String(row.name ?? ''),
    role: String(row.role || 'user'),
    passwordHash:
      row.password_hash === undefined || row.password_hash === null ? null : String(row.password_hash),
    createdAt: Number(row.created_at ?? 0),
    updatedAt: Number(row.updated_at ?? row.created_at ?? 0),
    raw: { ...row },
  };
}

export function toUserDTO(record: UserRecord): UserDTO {
  return {
    id: record.id,
    email: record.email,
    username: record.username,
    name: record.name,
    role: record.role,
  };
}

export class UserRepository {
  readonly db: SqliteDatabase;
  readonly extraColumns: string[];

  constructor(db: SqliteDatabase, options: UserRepositoryOptions = {}) {
    this.db = db;
    this.extraColumns = (options.extraColumns ?? []).filter((name) => /^[A-Za-z_][A-Za-z0-9_]*$/.test(name));
  }

  getRecordById(id: string): UserRecord | null {
    if (!id) return null;
    const row = this.db.get<Record<string, any>>('SELECT * FROM users WHERE id = ?', [id]);
    return row ? mapUserRow(row) : null;
  }

  getRecordByEmail(email: string): UserRecord | null {
    const value = String(email ?? '').trim().toLowerCase();
    if (!value) return null;
    const row = this.db.get<Record<string, any>>('SELECT * FROM users WHERE LOWER(email) = ?', [value]);
    return row ? mapUserRow(row) : null;
  }

  getRecordByUsername(username: string): UserRecord | null {
    const value = String(username ?? '').trim().toLowerCase();
    if (!value) return null;
    const row = this.db.get<Record<string, any>>('SELECT * FROM users WHERE LOWER(username) = ?', [value]);
    return row ? mapUserRow(row) : null;
  }

  findByLogin(identifier: string): UserRecord | null {
    const value = String(identifier ?? '').trim().toLowerCase();
    if (!value) return null;
    // `@` selects email-first, otherwise username-first. Cross-field collisions
    // are rejected at write time, so the fallback can never be ambiguous.
    if (value.includes('@')) {
      return this.getRecordByEmail(value) ?? this.getRecordByUsername(value);
    }
    return this.getRecordByUsername(value) ?? this.getRecordByEmail(value);
  }

  countAdmins(): number {
    const row = this.db.get<{ cnt: number }>("SELECT COUNT(*) AS cnt FROM users WHERE role = 'admin'");
    return Number(row?.cnt ?? 0);
  }

  private findIdentityConflict(value: string, excludeUserId?: string): UserRecord | null {
    const row = excludeUserId
      ? this.db.get<Record<string, any>>(
          'SELECT * FROM users WHERE id != ? AND (LOWER(email) = ? OR LOWER(username) = ?) LIMIT 1',
          [excludeUserId, value, value],
        )
      : this.db.get<Record<string, any>>(
          'SELECT * FROM users WHERE LOWER(email) = ? OR LOWER(username) = ? LIMIT 1',
          [value, value],
        );
    return row ? mapUserRow(row) : null;
  }

  assertIdentityAvailable(
    input: { email?: string | null; username?: string | null },
    excludeUserId?: string,
  ): void {
    const email = input.email ?? null;
    const username = input.username ?? null;
    if (email) {
      const conflict = this.findIdentityConflict(email, excludeUserId);
      if (conflict) {
        if (conflict.email && conflict.email.toLowerCase() === email.toLowerCase()) {
          throw new HttpError(409, ERROR_CODES.EMAIL_TAKEN, 'An account already exists for this email.');
        }
        throw new HttpError(
          409,
          ERROR_CODES.IDENTITY_CONFLICT,
          'This email conflicts with another account identifier.',
        );
      }
    }
    if (username) {
      const conflict = this.findIdentityConflict(username, excludeUserId);
      if (conflict) {
        if (conflict.username && conflict.username.toLowerCase() === username.toLowerCase()) {
          throw new HttpError(409, ERROR_CODES.USERNAME_TAKEN, 'Username already exists.');
        }
        throw new HttpError(
          409,
          ERROR_CODES.IDENTITY_CONFLICT,
          'This username conflicts with another account identifier.',
        );
      }
    }
  }

  private mapConstraintError(err: unknown): never {
    const message = String((err as { message?: string } | null)?.message ?? '');
    if (message.includes('users.email')) {
      throw new HttpError(409, ERROR_CODES.EMAIL_TAKEN, 'An account already exists for this email.');
    }
    if (message.includes('users.username')) {
      throw new HttpError(409, ERROR_CODES.USERNAME_TAKEN, 'Username already exists.');
    }
    if (message.includes('UNIQUE constraint failed')) {
      throw new HttpError(409, ERROR_CODES.IDENTITY_CONFLICT, 'Account identifier conflict.');
    }
    throw err;
  }

  create(input: CreateUserInput): UserRecord {
    const email = normalizeEmail(input.email);
    const username = normalizeUsername(input.username);
    const name = normalizeName(input.name) ?? username ?? email?.split('@')[0] ?? 'User';
    this.assertIdentityAvailable({ email, username });

    const id = input.id ?? crypto.randomUUID();
    const now = Date.now();
    const createdAt = input.createdAt ?? now;
    const columns = ['id', 'email', 'username', 'name', 'password_hash', 'role', 'created_at', 'updated_at'];
    const values: unknown[] = [
      id,
      email,
      username,
      name,
      input.passwordHash ?? null,
      input.role ?? 'user',
      createdAt,
      createdAt,
    ];
    const extras = input.extras ?? {};
    for (const [key, value] of Object.entries(extras)) {
      if (!this.extraColumns.includes(key)) {
        throw new Error(`Unknown user extra column: ${key}`);
      }
      if (value === undefined) continue;
      columns.push(key);
      values.push(value);
    }
    const placeholders = columns.map(() => '?').join(', ');
    try {
      this.db.run(`INSERT INTO users (${columns.join(', ')}) VALUES (${placeholders})`, values);
    } catch (err) {
      this.mapConstraintError(err);
    }
    const created = this.getRecordById(id);
    if (!created) throw new Error('Failed to load created user');
    return created;
  }

  update(id: string, patch: UpdateUserInput): UserRecord {
    const current = this.getRecordById(id);
    if (!current) throw HttpError.notFound('User not found');
    const sets: string[] = [];
    const values: unknown[] = [];

    if (patch.name !== undefined) {
      const name = normalizeName(patch.name);
      if (!name) throw HttpError.badRequest('Name is required.');
      sets.push('name = ?');
      values.push(name);
    }
    let email = current.email;
    let username = current.username;
    if (patch.email !== undefined) {
      email = normalizeEmail(patch.email);
      sets.push('email = ?');
      values.push(email);
    }
    if (patch.username !== undefined) {
      username = normalizeUsername(patch.username);
      sets.push('username = ?');
      values.push(username);
    }
    if (patch.email !== undefined || patch.username !== undefined) {
      this.assertIdentityAvailable({ email, username }, id);
    }
    if (patch.passwordHash !== undefined) {
      sets.push('password_hash = ?');
      values.push(patch.passwordHash);
    }
    if (patch.role !== undefined) {
      sets.push('role = ?');
      values.push(patch.role);
    }
    if (sets.length === 0) return current;
    sets.push('updated_at = ?');
    values.push(Date.now(), id);
    try {
      this.db.run(`UPDATE users SET ${sets.join(', ')} WHERE id = ?`, values);
    } catch (err) {
      this.mapConstraintError(err);
    }
    const updated = this.getRecordById(id);
    if (!updated) throw HttpError.notFound('User not found');
    return updated;
  }

  updatePasswordHash(id: string, passwordHash: string): void {
    this.db.run('UPDATE users SET password_hash = ?, updated_at = ? WHERE id = ?', [
      passwordHash,
      Date.now(),
      id,
    ]);
  }

  updateExtra(id: string, column: string, value: unknown): void {
    if (!this.extraColumns.includes(column)) {
      throw new Error(`Unknown user extra column: ${column}`);
    }
    this.db.run(`UPDATE users SET ${column} = ?, updated_at = ? WHERE id = ?`, [value, Date.now(), id]);
  }
}
