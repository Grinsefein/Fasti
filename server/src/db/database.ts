import { openSqliteDatabase, type SqliteDatabase } from '../shared/index.ts';
import { config } from '../config.ts';
import { initializeSchema } from './migrations.ts';

export const DEFAULT_DB_PATH = config.dbPath;

export function openAndInitDb(dbPath: string = DEFAULT_DB_PATH): SqliteDatabase {
  const db = openSqliteDatabase(dbPath);
  db.exec('PRAGMA foreign_keys = OFF;');
  initializeSchema(db);
  return db;
}

export function recordChange(
  db: SqliteDatabase,
  calendarId: string,
  eventId: string | null,
  kind: string,
  ts: number = Date.now(),
): void {
  db.run('INSERT INTO changes (calendar_id, event_id, kind, ts) VALUES (?, ?, ?, ?)', [
    calendarId,
    eventId || null,
    kind,
    ts,
  ]);
}
