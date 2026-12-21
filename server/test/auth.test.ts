import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import http from 'node:http';
import { DatabaseSync } from 'node:sqlite';
import bcrypt from 'bcryptjs';

import { createApp } from '../src/app.ts';
import { verifySessionTokenSync } from '../src/shared/index.ts';

async function startApp(opts: any) {
  const { app, db } = await createApp(opts);
  const server = http.createServer(app);
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', () => resolve()));
  const port = (server.address() as any).port;
  const base = `http://127.0.0.1:${port}`;
  const request = async (method: string, urlPath: string, token: string | null, body?: any) => {
    const res = await fetch(base + urlPath, {
      method,
      headers: {
        'Content-Type': 'application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: body ? JSON.stringify(body) : undefined,
    });
    const text = await res.text();
    let json: any = null;
    try {
      json = JSON.parse(text);
    } catch {
      // non-json
    }
    return { status: res.status, json, text };
  };
  const stop = async () => {
    await new Promise<void>((resolve) => server.close(() => resolve()));
    await db.close();
  };
  return { request, stop, db };
}

function legacyFastiToken(payload: Record<string, unknown>, secret: string): string {
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const body = Buffer.from(JSON.stringify(payload)).toString('base64url');
  const sig = crypto.createHmac('sha256', secret).update(`${header}.${body}`).digest('base64url');
  return `${header}.${body}.${sig}`;
}

test('Fasti canonical health/auth endpoints preserve legacy payload fields', async () => {
  const secret = 'fasti-auth-test-secret';
  const { request, stop } = await startApp({ dbPath: ':memory:', jwtSecret: secret, feedSecret: secret });
  try {
    for (const p of ['/api/v1/health', '/api/health']) {
      const res = await request('GET', p, null);
      assert.equal(res.status, 200);
      assert.equal(res.json.status, 'ok');
      assert.equal(res.json.ok, true);
      assert.equal(res.json.app, 'fasti');
      assert.equal(res.json.service, 'chronoself-server');
      assert.equal(res.json.version, '3.0.0');
      assert.equal(res.json.schema, 'blueprint-normalized');
      assert.equal(res.json.allowRegistration, true);
      assert.equal(typeof res.json.serverTime, 'number');
      assert.deepEqual(res.json.sso, { enabled: false });
    }

    const status = await request('GET', '/api/v1/auth/status', null);
    assert.equal(status.status, 200);
    assert.equal(status.json.allowRegistration, true);
    assert.equal(status.json.service, 'chronoself-server');
    assert.equal(status.json.schema, 'blueprint-normalized');

    const reg = await request('POST', '/api/v1/auth/register', null, {
      email: ' Alice@Example.COM ',
      password: 'password123',
      name: 'Alice',
      tzid: 'Europe/Berlin',
    });
    assert.equal(reg.status, 201);
    assert.equal(reg.json.user.id.startsWith('reg-') || typeof reg.json.user.id === 'string', true);
    assert.equal(reg.json.user.email, 'alice@example.com');
    assert.equal(reg.json.user.name, 'Alice');
    assert.equal(reg.json.user.secondaryTzid, 'Europe/Berlin');
    const claims = verifySessionTokenSync(reg.json.token, secret);
    assert.ok(claims);
    assert.equal(claims!.email, 'alice@example.com');
    assert.equal(claims!.role, 'user');

    // Default calendars created with legacy ids/kinds
    const cals = await request('GET', '/api/calendar/calendars', reg.json.token);
    assert.equal(cals.status, 200);
    assert.deepEqual(
      cals.json.calendars.map((c: any) => c.name).sort(),
      ['Personal', 'Tasks', 'Work'],
    );
    assert.equal(cals.json.calendars.find((c: any) => c.name === 'Personal').kind, 'primary');

    const login = await request('POST', '/api/v1/auth/login', null, {
      email: 'ALICE@example.com',
      password: 'password123',
    });
    assert.equal(login.status, 200);
    assert.equal(login.json.user.secondaryTzid, 'Europe/Berlin');
    assert.deepEqual(login.json.user.workingHours, { days: [1, 2, 3, 4, 5], startMin: 540, endMin: 1020 });

    const me = await request('GET', '/api/v1/auth/me', login.json.token);
    assert.equal(me.status, 200);
    assert.equal(me.json.user.email, 'alice@example.com');
    assert.equal(me.json.user.secondaryTzid, 'Europe/Berlin');

    const logout = await request('POST', '/api/v1/auth/logout', login.json.token);
    assert.equal(logout.status, 204);

    // Legacy Fasti token shape { id, email, name } without iss/aud/sub is still accepted.
    const legacy = legacyFastiToken(
      { id: reg.json.user.id, email: 'alice@example.com', name: 'Alice', exp: Math.floor(Date.now() / 1000) + 3600 },
      secret,
    );
    const profile = await request('GET', '/api/calendar/profile', legacy);
    assert.equal(profile.status, 200);
    assert.equal(profile.json.email, 'alice@example.com');
    assert.equal(profile.json.secondaryTzid, 'Europe/Berlin');

    // Invalid token rejected
    const bad = await request('GET', '/api/calendar/profile', `${legacy}tamper`);
    assert.equal(bad.status, 401);
  } finally {
    await stop();
  }
});

test('Fasti migrates a legacy bcrypt users table and rehashes password on login', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'fasti-migration-test-'));
  const dbPath = path.join(tmpDir, 'chronoself.db');
  const legacy = new DatabaseSync(dbPath);
  legacy.exec(`
    CREATE TABLE users (
      id TEXT PRIMARY KEY,
      email TEXT UNIQUE NOT NULL,
      name TEXT NOT NULL,
      password_hash TEXT NOT NULL,
      secondary_tzid TEXT NOT NULL DEFAULT '',
      working_hours_json TEXT NOT NULL DEFAULT '{"days":[1,2,3,4,5],"startMin":540,"endMin":1020}',
      created_at INTEGER NOT NULL
    );
    CREATE TABLE calendars (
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
  `);
  const legacyHash = await bcrypt.hash('password123', 4);
  legacy
    .prepare('INSERT INTO users (id, email, name, password_hash, secondary_tzid, created_at) VALUES (?, ?, ?, ?, ?, ?)')
    .run('legacy-user-1', 'legacy@example.com', 'Legacy', legacyHash, 'UTC', 1000);
  legacy
    .prepare('INSERT INTO calendars (id, user_id, name, color_key, tzid, kind, is_default, visible_default, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?)')
    .run('legacy-user-1-personal', 'legacy-user-1', 'Personal', 'peacock', 'UTC', 'primary', 1, 1000);
  legacy.close();

  const { request, stop, db } = await startApp({ dbPath, jwtSecret: 'fasti-migration-secret' });
  try {
    const login = await request('POST', '/api/v1/auth/login', null, {
      email: 'legacy@example.com',
      password: 'password123',
    });
    assert.equal(login.status, 200);
    const row = db.get('SELECT password_hash FROM users WHERE id = ?', ['legacy-user-1']);
    assert.ok(String(row.password_hash).startsWith('scrypt$'));

    const events = await request('GET', '/api/calendar/events?expand=false', login.json.token);
    assert.equal(events.status, 200);
    assert.equal(events.json.events.length, 0);
  } finally {
    await stop();
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});
