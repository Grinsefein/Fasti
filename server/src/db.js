'use strict';

const path = require('path');
const fs = require('fs');
const sqlite3 = require('sqlite3');
const { open } = require('sqlite');
const crypto = require('crypto');

const DEFAULT_DB_PATH = process.env.DB_PATH || path.join(__dirname, '..', 'data', 'chronoself.db');

async function openAndInitDb(dbPath = DEFAULT_DB_PATH) {
  if (dbPath !== ':memory:') {
    fs.mkdirSync(path.dirname(dbPath), { recursive: true });
  }
  const db = await open({ filename: dbPath, driver: sqlite3.Database });

  await db.exec(`
    PRAGMA journal_mode = WAL;
    PRAGMA foreign_keys = OFF;

    CREATE TABLE IF NOT EXISTS users (
      id TEXT PRIMARY KEY,
      email TEXT UNIQUE NOT NULL,
      name TEXT NOT NULL,
      password_hash TEXT NOT NULL,
      secondary_tzid TEXT NOT NULL DEFAULT '',
      working_hours_json TEXT NOT NULL DEFAULT '{"days":[1,2,3,4,5],"startMin":540,"endMin":1020}',
      created_at INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS calendars (
      id TEXT PRIMARY KEY,
      user_id TEXT NOT NULL,
      name TEXT NOT NULL,
      color_key TEXT NOT NULL DEFAULT 'peacock',
      tzid TEXT NOT NULL DEFAULT 'UTC',
      kind TEXT NOT NULL DEFAULT 'secondary',
      source_url TEXT,
      is_default INTEGER NOT NULL DEFAULT 0,
      visible_default INTEGER NOT NULL DEFAULT 1,
      public_slug TEXT,
      updated_at INTEGER NOT NULL,
      deleted_at INTEGER
    );

    CREATE TABLE IF NOT EXISTS calendar_shares (
      id TEXT PRIMARY KEY,
      calendar_id TEXT NOT NULL,
      owner_user_id TEXT NOT NULL,
      shared_with_email TEXT NOT NULL,
      role TEXT NOT NULL DEFAULT 'VIEW',
      permissions_json TEXT,
      created_at INTEGER NOT NULL,
      UNIQUE(calendar_id, shared_with_email)
    );

    CREATE TABLE IF NOT EXISTS calendar_share_links (
      id TEXT PRIMARY KEY,
      calendar_id TEXT NOT NULL,
      label TEXT NOT NULL DEFAULT 'Public Link',
      slug TEXT UNIQUE NOT NULL,
      detail_level TEXT NOT NULL DEFAULT 'FULL',
      allow_ics INTEGER NOT NULL DEFAULT 1,
      allow_create INTEGER NOT NULL DEFAULT 0,
      allow_edit INTEGER NOT NULL DEFAULT 0,
      allow_delete INTEGER NOT NULL DEFAULT 0,
      is_active INTEGER NOT NULL DEFAULT 1,
      expires_at INTEGER,
      created_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS events (
      id TEXT PRIMARY KEY,
      user_id TEXT NOT NULL,
      calendar_id TEXT NOT NULL,
      uid TEXT,
      master_id TEXT,
      recurrence_id INTEGER,
      series_link_id TEXT,
      title TEXT NOT NULL,
      description TEXT NOT NULL DEFAULT '',
      location TEXT NOT NULL DEFAULT '',
      meeting_url TEXT NOT NULL DEFAULT '',
      event_type TEXT NOT NULL DEFAULT 'EVENT',
      start_epoch_millis INTEGER NOT NULL,
      end_epoch_millis INTEGER NOT NULL,
      start_date TEXT,
      end_date TEXT,
      is_all_day INTEGER NOT NULL DEFAULT 0,
      color_key TEXT NOT NULL DEFAULT 'peacock',
      recurrence_rule TEXT NOT NULL DEFAULT 'NONE',
      rrule TEXT NOT NULL DEFAULT '',
      recurrence_interval INTEGER NOT NULL DEFAULT 1,
      recurrence_days_of_week TEXT NOT NULL DEFAULT '',
      by_month_day TEXT NOT NULL DEFAULT '',
      recurrence_until_epoch_millis INTEGER,
      until_utc INTEGER,
      recurrence_count INTEGER,
      exception_dates TEXT NOT NULL DEFAULT '',
      series_parent_id TEXT,
      time_zone_id TEXT NOT NULL DEFAULT 'UTC',
      end_time_zone_id TEXT NOT NULL DEFAULT '',
      status TEXT NOT NULL DEFAULT 'confirmed',
      transparency TEXT NOT NULL DEFAULT 'opaque',
      visibility TEXT NOT NULL DEFAULT 'default',
      organizer_id TEXT,
      organizer_email TEXT,
      sequence INTEGER NOT NULL DEFAULT 0,
      reminder_minutes INTEGER NOT NULL DEFAULT 15,
      is_starred INTEGER NOT NULL DEFAULT 0,
      is_completed INTEGER NOT NULL DEFAULT 0,
      attachment_uri TEXT,
      created_at INTEGER,
      updated_at INTEGER NOT NULL,
      deleted_at INTEGER
    );

    CREATE TABLE IF NOT EXISTS exdates (
      event_id TEXT NOT NULL,
      instance_utc INTEGER NOT NULL,
      PRIMARY KEY (event_id, instance_utc)
    );

    CREATE TABLE IF NOT EXISTS attendees (
      event_id TEXT NOT NULL,
      user_id TEXT,
      email TEXT NOT NULL,
      role TEXT NOT NULL DEFAULT 'REQ-PARTICIPANT',
      partstat TEXT NOT NULL DEFAULT 'needs-action',
      comment TEXT NOT NULL DEFAULT '',
      rsvp_token TEXT,
      PRIMARY KEY (event_id, email)
    );

    CREATE TABLE IF NOT EXISTS alarms (
      id TEXT PRIMARY KEY,
      event_id TEXT NOT NULL,
      minutes_before INTEGER NOT NULL,
      method TEXT NOT NULL DEFAULT 'push'
    );

    CREATE TABLE IF NOT EXISTS changes (
      seq INTEGER PRIMARY KEY AUTOINCREMENT,
      calendar_id TEXT NOT NULL,
      event_id TEXT,
      kind TEXT NOT NULL,
      ts INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS idempotency_keys (
      key TEXT NOT NULL,
      user_id TEXT NOT NULL,
      response_json TEXT NOT NULL,
      created_at INTEGER NOT NULL,
      PRIMARY KEY (user_id, key)
    );

    CREATE TABLE IF NOT EXISTS external_feeds (
      id TEXT PRIMARY KEY,
      user_id TEXT NOT NULL,
      calendar_id TEXT NOT NULL,
      name TEXT NOT NULL,
      url TEXT NOT NULL,
      auth_type TEXT,
      auth_username TEXT,
      auth_password_enc TEXT,
      last_synced_at INTEGER,
      last_event_count INTEGER NOT NULL DEFAULT 0,
      last_error TEXT,
      created_at INTEGER NOT NULL
    );

    CREATE INDEX IF NOT EXISTS idx_events_user_updated ON events(user_id, updated_at);
    CREATE INDEX IF NOT EXISTS idx_events_cal_updated ON events(calendar_id, updated_at);
    CREATE INDEX IF NOT EXISTS idx_events_window ON events(calendar_id, start_epoch_millis, until_utc);
    CREATE INDEX IF NOT EXISTS idx_events_master ON events(master_id);
    CREATE INDEX IF NOT EXISTS idx_events_uid ON events(uid);
    CREATE INDEX IF NOT EXISTS idx_calendars_user_updated ON calendars(user_id, updated_at);
    CREATE INDEX IF NOT EXISTS idx_shares_email ON calendar_shares(shared_with_email);
    CREATE INDEX IF NOT EXISTS idx_share_links_cal ON calendar_share_links(calendar_id);
    CREATE INDEX IF NOT EXISTS idx_share_links_slug ON calendar_share_links(slug);
    CREATE INDEX IF NOT EXISTS idx_attendees_token ON attendees(rsvp_token);
    CREATE INDEX IF NOT EXISTS idx_attendees_user ON attendees(user_id);
    CREATE INDEX IF NOT EXISTS idx_changes_cal ON changes(calendar_id, seq);
    CREATE INDEX IF NOT EXISTS idx_external_feeds_user ON external_feeds(user_id);
  `);

  // Safe additive migrations for pre-existing v1/v2 SQLite databases
  const alters = [
    "ALTER TABLE users ADD COLUMN secondary_tzid TEXT NOT NULL DEFAULT ''",
    `ALTER TABLE users ADD COLUMN working_hours_json TEXT NOT NULL DEFAULT '{"days":[1,2,3,4,5],"startMin":540,"endMin":1020}'`,
    "ALTER TABLE calendars ADD COLUMN tzid TEXT NOT NULL DEFAULT 'UTC'",
    "ALTER TABLE calendars ADD COLUMN kind TEXT NOT NULL DEFAULT 'secondary'",
    'ALTER TABLE calendars ADD COLUMN source_url TEXT',
    'ALTER TABLE calendars ADD COLUMN visible_default INTEGER NOT NULL DEFAULT 1',
    'ALTER TABLE calendar_shares ADD COLUMN permissions_json TEXT',
    'ALTER TABLE events ADD COLUMN uid TEXT',
    'ALTER TABLE events ADD COLUMN master_id TEXT',
    'ALTER TABLE events ADD COLUMN recurrence_id INTEGER',
    'ALTER TABLE events ADD COLUMN series_link_id TEXT',
    "ALTER TABLE events ADD COLUMN meeting_url TEXT NOT NULL DEFAULT ''",
    'ALTER TABLE events ADD COLUMN start_date TEXT',
    'ALTER TABLE events ADD COLUMN end_date TEXT',
    "ALTER TABLE events ADD COLUMN rrule TEXT NOT NULL DEFAULT ''",
    'ALTER TABLE events ADD COLUMN recurrence_interval INTEGER NOT NULL DEFAULT 1',
    "ALTER TABLE events ADD COLUMN recurrence_days_of_week TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE events ADD COLUMN by_month_day TEXT NOT NULL DEFAULT ''",
    'ALTER TABLE events ADD COLUMN recurrence_until_epoch_millis INTEGER',
    'ALTER TABLE events ADD COLUMN until_utc INTEGER',
    'ALTER TABLE events ADD COLUMN recurrence_count INTEGER',
    "ALTER TABLE events ADD COLUMN exception_dates TEXT NOT NULL DEFAULT ''",
    'ALTER TABLE events ADD COLUMN series_parent_id TEXT',
    "ALTER TABLE events ADD COLUMN time_zone_id TEXT NOT NULL DEFAULT 'UTC'",
    "ALTER TABLE events ADD COLUMN end_time_zone_id TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE events ADD COLUMN status TEXT NOT NULL DEFAULT 'confirmed'",
    "ALTER TABLE events ADD COLUMN transparency TEXT NOT NULL DEFAULT 'opaque'",
    "ALTER TABLE events ADD COLUMN visibility TEXT NOT NULL DEFAULT 'default'",
    'ALTER TABLE events ADD COLUMN organizer_id TEXT',
    'ALTER TABLE events ADD COLUMN organizer_email TEXT',
    'ALTER TABLE events ADD COLUMN sequence INTEGER NOT NULL DEFAULT 0',
    'ALTER TABLE events ADD COLUMN created_at INTEGER',
    'ALTER TABLE external_feeds ADD COLUMN auth_type TEXT',
    'ALTER TABLE external_feeds ADD COLUMN auth_username TEXT',
    'ALTER TABLE external_feeds ADD COLUMN auth_password_enc TEXT',
  ];
  for (const sql of alters) {
    try {
      await db.exec(sql);
    } catch {
      // Column already exists
    }
  }

  // Backfill uid and calendar kind on legacy rows
  await db.run("UPDATE events SET uid = id WHERE uid IS NULL OR uid = ''");
  await db.run("UPDATE calendars SET kind = 'primary' WHERE is_default = 1 AND (kind IS NULL OR kind = 'secondary')");

  // Migrate legacy public_slug into calendar_share_links
  const legacyCals = await db.all(
    `SELECT id, public_slug, updated_at FROM calendars
     WHERE public_slug IS NOT NULL AND public_slug != ''
     AND NOT EXISTS (SELECT 1 FROM calendar_share_links l WHERE l.calendar_id = calendars.id)`
  );
  for (const c of legacyCals) {
    const now = c.updated_at || Date.now();
    await db.run(
      `INSERT OR IGNORE INTO calendar_share_links
       (id, calendar_id, label, slug, detail_level, allow_ics, allow_create, allow_edit, allow_delete, is_active, expires_at, created_at, updated_at)
       VALUES (?, ?, 'Public read-only link', ?, 'FULL', 1, 0, 0, 0, 1, NULL, ?, ?)`,
      [crypto.randomUUID(), c.id, c.public_slug, now, now]
    );
  }

  return db;
}

async function recordChange(db, calendarId, eventId, kind, ts = Date.now()) {
  await db.run(
    'INSERT INTO changes (calendar_id, event_id, kind, ts) VALUES (?, ?, ?, ?)',
    [calendarId, eventId || null, kind, ts]
  );
}

module.exports = {
  openAndInitDb,
  recordChange,
  DEFAULT_DB_PATH,
};
