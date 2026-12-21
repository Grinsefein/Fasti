import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import http from 'node:http';
import { fileURLToPath } from 'node:url';

import { expandEventOccurrences, parseRRule } from '../src/utils/time.ts';
import { packDayColumns, splitAcrossMidnight, packMonthWeekLanes } from '../src/utils/layout.ts';
import {
  buildIcsCalendar,
  parseIcs,
  normalizeFeedUrl,
  normalizeBasicAuth,
  buildBasicAuthHeader,
  shouldForwardAuthHeader,
  encryptFeedSecret,
  decryptFeedSecret,
  isBlockedIp,
} from '../src/utils/ics.ts';
import { createApp } from '../src/app.ts';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

const fixtures = JSON.parse(
  fs.readFileSync(path.join(__dirname, '..', '..', 'fixtures', 'calendar_fixtures.json'), 'utf8')
);

test('shared recurrence fixtures: EU/US DST, BYMONTHDAY=-1, 31st skip, leap-day', () => {
  for (const fx of fixtures.recurrenceFixtures) {
    const ev = fx.event;
    if (ev.allDay) {
      const fromUtc = Date.parse(fx.rangeFromDate + 'T00:00:00Z');
      const toUtc = Date.parse(fx.rangeToDate + 'T23:59:59Z');
      const occs = expandEventOccurrences({
        id: ev.id,
        all_day: 1,
        start_date: ev.startDate,
        end_date: ev.endDate,
        rrule: ev.rrule,
        tzid: 'UTC',
      }, fromUtc, toUtc);
      assert.deepEqual(
        occs.map((o) => o.instance_start_date),
        fx.expectedDates,
        `Fixture failed: ${fx.name}`
      );
    } else {
      const occs = expandEventOccurrences({
        id: ev.id,
        all_day: 0,
        start_utc: Date.parse(ev.startUtc),
        end_utc: Date.parse(ev.endUtc),
        tzid: ev.tzid,
        rrule: ev.rrule,
      }, Date.parse(fx.rangeFromUtc), Date.parse(fx.rangeToUtc));
      assert.deepEqual(
        occs.map((o) => new Date(o.instance_start_utc).toISOString().replace('.000Z', 'Z')),
        fx.expectedStartsUtc,
        `Fixture failed: ${fx.name}`
      );
    }
  }
});

test('recurrence guard rejects unbounded sub-daily rules and caps expansion at 5000', () => {
  assert.throws(() => parseRRule('FREQ=HOURLY'), /UNTIL or COUNT/);
  const daily = expandEventOccurrences({
    id: 'cap-test',
    all_day: 0,
    start_utc: Date.UTC(2020, 0, 1, 9, 0),
    end_utc: Date.UTC(2020, 0, 1, 10, 0),
    tzid: 'UTC',
    rrule: 'FREQ=DAILY',
  }, Date.UTC(2020, 0, 1), Date.UTC(2040, 0, 1));
  assert.ok(daily.length <= 5000);
});

test('shared day/week overlap-spanning, 10-way overlap, and midnight split fixtures', () => {
  for (const fx of fixtures.dayColumnFixtures) {
    if (fx.name === 'midnight_crossing_split') {
      const segs = splitAcrossMidnight(fx.event);
      assert.deepEqual(segs, fx.expectedSegments);
      continue;
    }
    const packed = packDayColumns(fx.events, { hourHeight: fx.hourHeight, minHeight: fx.minHeight });
    if (fx.expectedTotalColumns) {
      assert.ok(packed.every((p) => p.totalColumns === fx.expectedTotalColumns), fx.name);
      const uniqueCols = new Set(packed.map((p) => p.column));
      assert.equal(uniqueCols.size, fx.expectedTotalColumns);
    } else {
      for (const exp of fx.expected) {
        const got = packed.find((p) => p.id === exp.id);
        assert.ok(got, `Missing ${exp.id} in ${fx.name}`);
        assert.equal(got.column, exp.column, `${fx.name} ${exp.id} column`);
        assert.equal(got.totalColumns, exp.totalColumns, `${fx.name} ${exp.id} totalColumns`);
        if (exp.span !== undefined) assert.equal(got.span, exp.span, `${fx.name} ${exp.id} span`);
        if (exp.left !== undefined) assert.equal(got.left, exp.left);
        if (exp.width !== undefined) assert.equal(got.width, exp.width);
        if (exp.top !== undefined) assert.equal(got.top, exp.top);
        if (exp.height !== undefined) assert.equal(got.height, exp.height);
      }
    }
  }
});

test('shared month multi-day lane packing fixture', () => {
  for (const fx of fixtures.monthLaneFixtures) {
    const res = packMonthWeekLanes(fx.weekStart, fx.events, fx.maxLanes);
    for (const exp of fx.expectedSegments) {
      const got = res.segments.find((s) => s.id === exp.id);
      assert.ok(got, `Missing segment ${exp.id}`);
      assert.equal(got.startCol, exp.startCol);
      assert.equal(got.span, exp.span);
      assert.equal(got.lane, exp.lane);
    }
    assert.deepEqual(res.overflowByDay, fx.expectedOverflowByDay);
  }
});

test('ICS METHOD:REQUEST export/import and SSRF protection', () => {
  const ics = buildIcsCalendar({
    calendarName: 'Invite',
    method: 'REQUEST',
    events: [{
      id: 'ev-1', uid: 'u-1@chronoself', calendar_id: 'c1',
      title: 'Team Sync', start_epoch_millis: Date.UTC(2026, 11, 21, 9, 0),
      end_epoch_millis: Date.UTC(2026, 11, 21, 10, 0), is_all_day: 0,
      time_zone_id: 'Europe/Berlin', sequence: 2, status: 'confirmed',
      transparency: 'opaque', visibility: 'default', organizer_email: 'alice@example.com',
      updated_at: Date.UTC(2026, 11, 20, 12, 0), reminder_minutes: 15,
    }],
    attendeesByEvent: new Map([['ev-1', [{ email: 'bob@example.com', role: 'REQ-PARTICIPANT', partstat: 'needs-action' }]]]),
  });
  assert.ok(ics.includes('METHOD:REQUEST'));
  assert.ok(ics.includes('SEQUENCE:2'));
  assert.ok(ics.includes('ORGANIZER:mailto:alice@example.com'));
  const unfoldedIcs = ics.replace(/\r\n[ \t]/g, '');
  assert.ok(unfoldedIcs.includes('ATTENDEE;ROLE=REQ-PARTICIPANT;PARTSTAT=NEEDS-ACTION;RSVP=TRUE:mailto:bob@example.com'));
  const parsed = parseIcs(ics);
  assert.equal(parsed.events.length, 1);
  assert.equal(parsed.events[0].sequence, 2);
  assert.equal(parsed.events[0].attendees[0].email, 'bob@example.com');

  assert.equal(normalizeFeedUrl('webcals://example.com/feed.ics').parsed.protocol, 'https:');
  assert.throws(() => normalizeFeedUrl('file:///etc/passwd'));
  assert.equal(isBlockedIp('169.254.169.254'), true);
  assert.equal(isBlockedIp('127.0.0.1'), true);
  assert.equal(isBlockedIp('10.0.0.1'), true);
  assert.equal(isBlockedIp('8.8.8.8'), false);
  assert.throws(() => normalizeFeedUrl('https://alice:secret@example.com/feed.ics'), /HTTP Basic Auth/);
});

test('ICS feed Basic Auth validation, encrypted storage, and redirect origin guard', () => {
  assert.equal(normalizeBasicAuth(null), null);
  assert.equal(normalizeBasicAuth({ username: '', password: '' }), null);
  assert.throws(() => normalizeBasicAuth({ username: 'alice', password: '' }), /password is required/);
  assert.throws(() => normalizeBasicAuth({ username: '', password: 'pw' }), /username is required/);
  assert.throws(() => normalizeBasicAuth({ username: 'ali:ce', password: 'pw' }), /colons/);
  assert.throws(() => normalizeBasicAuth({ username: 'alice\r\n', password: 'pw' }), /colons|line breaks/);
  assert.throws(() => normalizeBasicAuth({ username: 'alice', password: 'pw\n' }), /line breaks/);

  const header = buildBasicAuthHeader({ username: 'alice', password: 'p:a ss' });
  assert.equal(header, `Basic ${Buffer.from('alice:p:a ss', 'utf8').toString('base64')}`);

  assert.equal(shouldForwardAuthHeader('https://cal.example.com', new URL('https://cal.example.com/v2.ics')), true);
  assert.equal(shouldForwardAuthHeader('https://cal.example.com', new URL('https://cdn.example.net/v2.ics')), false);
  assert.equal(shouldForwardAuthHeader('https://cal.example.com', new URL('http://cal.example.com/v2.ics')), false);

  const enc1 = encryptFeedSecret('top-secret-app-password', 'server-secret-a');
  const enc2 = encryptFeedSecret('top-secret-app-password', 'server-secret-a');
  assert.notEqual(enc1, enc2);
  assert.ok(!enc1.includes('top-secret-app-password'));
  assert.equal(decryptFeedSecret(enc1, 'server-secret-a'), 'top-secret-app-password');
  assert.throws(() => decryptFeedSecret(enc1, 'server-secret-b'));
  assert.throws(() => decryptFeedSecret(enc1.slice(0, -2) + 'AA', 'server-secret-a'));
});

test('two-account E2E: invites, RSVP reset, free/busy, suggest, following split, 409, cursor & idempotency', async () => {
  const { app, db } = await createApp({ dbPath: ':memory:', jwtSecret: 'test-secret-key' });
  const server = http.createServer(app);
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', () => resolve()));
  const port = (server.address() as any).port;
  const base = `http://127.0.0.1:${port}`;

  const req = async (method: string, urlPath: string, token: string | null, body?: any) => {
    const resp = await fetch(base + urlPath, {
      method,
      headers: {
        'Content-Type': 'application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: body ? JSON.stringify(body) : undefined,
    });
    const text = await resp.text();
    let json = null;
    try { json = JSON.parse(text); } catch {}
    return { status: resp.status, json, text };
  };

  try {
    // 1. Register Alice and Bob
    const aliceReg = await req('POST', '/api/v1/auth/register', null, { email: 'alice@test.local', password: 'secret123', name: 'Alice', tzid: 'UTC' });
    const bobReg = await req('POST', '/api/v1/auth/register', null, { email: 'bob@test.local', password: 'secret123', name: 'Bob', tzid: 'UTC' });
    assert.equal(aliceReg.status, 201);
    assert.equal(bobReg.status, 201);
    const aliceToken = aliceReg.json.token;
    const bobToken = bobReg.json.token;

    // 2. Alice creates a weekly recurring meeting inviting Bob
    const start1 = Date.UTC(2026, 11, 7, 10, 0); // Monday
    const createRes = await req('POST', '/api/calendar/events', aliceToken, {
      title: 'Weekly Blueprint Review',
      location: 'Room 101',
      startUtc: start1,
      endUtc: start1 + 3600_000,
      tzid: 'UTC',
      rrule: 'FREQ=WEEKLY',
      visibility: 'private',
      attendees: ['alice@test.local', 'bob@test.local'],
    });
    assert.equal(createRes.status, 201);
    const masterId = createRes.json.event.id;

    // 3. Verify Bob received personal copy in primary calendar with needs-action
    const bobEventsRes = await req('GET', `/api/calendar/events?from=${Date.UTC(2026, 11, 1)}&to=${Date.UTC(2026, 11, 31)}&expand=false`, bobToken);
    assert.equal(bobEventsRes.status, 200);
    assert.equal(bobEventsRes.json.events.length, 1);
    const bobEvent = bobEventsRes.json.events[0];
    assert.equal(bobEvent.attendees.find((a) => a.email === 'bob@test.local').partstat, 'needs-action');

    // 4. Bob RSVPs Yes -> propagates back to Alice
    const rsvpRes = await req('POST', `/api/calendar/events/${bobEvent.id}/rsvp`, bobToken, { partstat: 'accepted', comment: 'See you there!' });
    assert.equal(rsvpRes.status, 200);
    const aliceCheck = await req('GET', `/api/calendar/events?from=${Date.UTC(2026, 11, 1)}&to=${Date.UTC(2026, 11, 31)}&expand=false`, aliceToken);
    assert.equal(aliceCheck.json.events[0].attendees.find((a) => a.email === 'bob@test.local').partstat, 'accepted');

    // 5. Alice changes location -> sequence bumps and resets Bob RSVP to needs-action
    const moveRes = await req('PATCH', `/api/calendar/events/${masterId}?scope=all`, aliceToken, { location: 'Room 202' });
    assert.equal(moveRes.status, 200);
    assert.equal(moveRes.json.event.sequence, 1);
    assert.equal(moveRes.json.event.attendees.find((a) => a.email === 'bob@test.local').partstat, 'needs-action');

    // 6. Stale expectedSequence returns 409 Conflict
    const conflictRes = await req('PATCH', `/api/calendar/events/${masterId}?scope=following&instance=${start1 + 14 * 86_400_000}&expectedSequence=0`, aliceToken, { title: 'Stale' });
    assert.equal(conflictRes.status, 409);

    // 7. Split "this and following" on 3rd occurrence (Dec 21)
    const thirdInstance = start1 + 14 * 86_400_000;
    const splitRes = await req('PATCH', `/api/calendar/events/${masterId}?scope=following&instance=${thirdInstance}&expectedSequence=1`, aliceToken, {
      title: 'Updated Blueprint Review',
      startEpochMillis: thirdInstance + 3600_000,
      endEpochMillis: thirdInstance + 7200_000,
    });
    assert.equal(splitRes.status, 200);
    assert.equal(splitRes.json.scope, 'following');
    const expanded = await req('GET', `/api/calendar/events?from=${Date.UTC(2026, 11, 1)}&to=${Date.UTC(2026, 11, 31)}`, aliceToken);
    const titles = expanded.json.events.map((e) => e.title);
    assert.deepEqual(titles, ['Weekly Blueprint Review', 'Weekly Blueprint Review', 'Updated Blueprint Review', 'Updated Blueprint Review']);

    // 8. Free/Busy returns busy intervals without leaking private titles
    const fbRes = await req('POST', '/api/calendar/freebusy', bobToken, {
      users: ['alice@test.local'],
      from: Date.UTC(2026, 11, 7, 0, 0),
      to: Date.UTC(2026, 11, 8, 0, 0),
    });
    assert.equal(fbRes.status, 200);
    assert.equal(fbRes.json.calendars['alice@test.local'].busy.length, 1);
    assert.ok(!fbRes.text.includes('Weekly Blueprint Review'));

    // 9. Find-a-time suggest skips busy 10:00–11:00 slot
    const sugRes = await req('GET', `/api/calendar/suggest?users=alice@test.local,bob@test.local&duration=30&from=${Date.UTC(2026, 11, 7, 9, 0)}&to=${Date.UTC(2026, 11, 7, 13, 0)}`, aliceToken);
    assert.equal(sugRes.status, 200);
    assert.ok(sugRes.json.slots.length > 0);
    assert.ok(sugRes.json.slots.every((s) => !(s.startUtc < start1 + 3600_000 && s.endUtc > start1)));

    // 10. Cursor change feed + idempotent mutation deduplication
    const chRes = await req('GET', '/api/calendar/changes?cursor=0', aliceToken);
    assert.equal(chRes.status, 200);
    assert.ok(chRes.json.changes.length >= 2);
    const m1 = await req('POST', '/api/calendar/mutations', aliceToken, { idempotencyKey: 'k-1', action: 'toggle_completed', payload: { eventId: masterId, isCompleted: true } });
    const m2 = await req('POST', '/api/calendar/mutations', aliceToken, { idempotencyKey: 'k-1', action: 'toggle_completed', payload: { eventId: masterId, isCompleted: true } });
    assert.equal(m1.json.deduplicated, false);
    assert.equal(m2.json.deduplicated, true);

    // 11. Invite .ics export
    const invRes = await req('GET', `/api/calendar/events/${masterId}/invite.ics`, aliceToken);
    assert.equal(invRes.status, 200);
    assert.ok(invRes.text.includes('METHOD:REQUEST'));

    // 12. UID collisions must not overwrite, alter RSVP for, or cancel another organizer's event
    const collisionUid = 'shared-known-uid';
    const bobOwnEventRes = await req('POST', '/api/calendar/events', bobToken, {
      uid: collisionUid,
      title: 'Bob independent event',
      startUtc: start1,
      endUtc: start1 + 3600_000,
      attendees: ['bob@test.local'],
    });
    assert.equal(bobOwnEventRes.status, 201);
    const bobOwnEventId = bobOwnEventRes.json.event.id;
    const alicePrivateEventRes = await req('POST', '/api/calendar/events', aliceToken, {
      uid: collisionUid,
      title: 'Private planning',
      description: 'Sensitive description',
      location: 'Secret Room',
      meetingUrl: 'https://private.example.test/meeting',
      startUtc: start1 + 2 * 3600_000,
      endUtc: start1 + 3 * 3600_000,
      visibility: 'private',
      attendees: ['alice@test.local', 'bob@test.local'],
    });
    assert.equal(alicePrivateEventRes.status, 201);
    const alicePrivateEventId = alicePrivateEventRes.json.event.id;

    const bobOwnEvent = await db.get('SELECT * FROM events WHERE id = ?', [bobOwnEventId]);
    assert.equal(bobOwnEvent.title, 'Bob independent event');
    assert.equal(bobOwnEvent.organizer_id, bobReg.json.user.id);
    const aliceInviteeCopy = await db.get(
      'SELECT * FROM events WHERE uid = ? AND user_id = ? AND organizer_id = ?',
      [collisionUid, bobReg.json.user.id, aliceReg.json.user.id],
    );
    assert.ok(aliceInviteeCopy);

    const collisionRsvp = await req('POST', `/api/calendar/events/${aliceInviteeCopy.id}/rsvp`, bobToken, { partstat: 'declined' });
    assert.equal(collisionRsvp.status, 200);
    const bobOwnAttendee = await db.get('SELECT partstat FROM attendees WHERE event_id = ? AND LOWER(email) = ?', [bobOwnEventId, 'bob@test.local']);
    assert.equal(bobOwnAttendee.partstat, 'accepted');
    const rsvpToken = await db.get('SELECT rsvp_token FROM attendees WHERE event_id = ? AND LOWER(email) = ?', [alicePrivateEventId, 'bob@test.local']);
    const tokenRsvp = await req('POST', `/rsvp/${rsvpToken.rsvp_token}`, null, { partstat: 'tentative' });
    assert.equal(tokenRsvp.status, 200);
    const bobOwnAttendeeAfterTokenRsvp = await db.get('SELECT partstat FROM attendees WHERE event_id = ? AND LOWER(email) = ?', [bobOwnEventId, 'bob@test.local']);
    assert.equal(bobOwnAttendeeAfterTokenRsvp.partstat, 'accepted');

    const aliceCalendar = await db.get('SELECT calendar_id FROM events WHERE id = ?', [alicePrivateEventId]);
    const publicLinkRes = await req('POST', `/api/v1/calendars/${aliceCalendar.calendar_id}/public-link`, aliceToken, { enabled: true });
    assert.equal(publicLinkRes.status, 200);
    const publicSlug = publicLinkRes.json.publicSlug;
    const publicHtml = await req('GET', `/public/${publicSlug}`, null);
    assert.equal(publicHtml.status, 200);
    assert.ok(publicHtml.text.includes('Busy'));
    assert.ok(!publicHtml.text.includes('Private planning'));
    assert.ok(!publicHtml.text.includes('Sensitive description'));
    assert.ok(!publicHtml.text.includes('Secret Room'));

    const publicIcs = await req('GET', `/public/${publicSlug}.ics`, null);
    assert.equal(publicIcs.status, 200);
    assert.ok(publicIcs.text.includes('SUMMARY:Busy'));
    assert.ok(!publicIcs.text.includes('Private planning'));
    assert.ok(!publicIcs.text.includes('Sensitive description'));
    assert.ok(!publicIcs.text.includes('Secret Room'));
    assert.ok(!publicIcs.text.includes('private.example.test'));
    assert.ok(!publicIcs.text.includes('CLASS:PRIVATE'));

    const ownerExport = await req('GET', '/api/v1/export/all.ics', aliceToken);
    assert.equal(ownerExport.status, 200);
    assert.ok(ownerExport.text.includes('SUMMARY:Private planning'));

    const deletePrivateEvent = await req('DELETE', `/api/calendar/events/${alicePrivateEventId}`, aliceToken);
    assert.equal(deletePrivateEvent.status, 200);
    const bobOwnEventAfterDelete = await db.get('SELECT status FROM events WHERE id = ?', [bobOwnEventId]);
    assert.equal(bobOwnEventAfterDelete.status, 'confirmed');
  } finally {
    await new Promise<void>((resolve) => server.close(() => resolve()));
    await db.close();
  }
});

test('recurrence expansion: numeric exdates, override replacement, moved overrides across window boundaries', () => {
  const start = Date.UTC(2026, 11, 7, 10, 0); // Mon Dec 7
  const day = 86_400_000;
  const occ2 = start + 7 * day;  // Mon Dec 14
  const occ3 = start + 14 * day; // Mon Dec 21
  const occ4 = start + 21 * day; // Mon Dec 28
  const master = {
    id: 'm1',
    title: 'Standup',
    all_day: 0,
    start_utc: start,
    end_utc: start + 3600_000,
    tzid: 'UTC',
    rrule: 'FREQ=WEEKLY',
  };

  // Numeric exdate (matching SQLite row format) excludes Dec 14
  // Override moves Dec 21 forward to Dec 30
  // Override moves Dec 28 backward to Dec 10 (inside Dec 7-13 window)
  const overrides = [
    {
      id: 'ov-3',
      master_id: 'm1',
      recurrence_id: occ3,
      title: 'Standup (Moved forward)',
      all_day: 0,
      start_utc: Date.UTC(2026, 11, 30, 14, 0),
      end_utc: Date.UTC(2026, 11, 30, 15, 0),
      tzid: 'UTC',
    },
    {
      id: 'ov-4',
      master_id: 'm1',
      recurrence_id: occ4,
      title: 'Standup (Moved backward)',
      all_day: 0,
      start_utc: Date.UTC(2026, 11, 10, 11, 0),
      end_utc: Date.UTC(2026, 11, 10, 12, 0),
      tzid: 'UTC',
    },
  ];

  // Window 1: Dec 7-13 should include Dec 7 (master) + moved-backward Dec 28 -> Dec 10
  const w1 = expandEventOccurrences(master, Date.UTC(2026, 11, 7), Date.UTC(2026, 11, 13, 23, 59), {
    exdates: [occ2],
    overrides,
  });
  assert.equal(w1.length, 2);
  assert.equal(w1[0].is_override, false);
  assert.equal(w1[1].is_override, true);
  assert.equal(w1[1].title, 'Standup (Moved backward)');
  assert.equal(w1[1].recurrence_id, occ4);

  // Window 2: Dec 14-20 should be EMPTY (Dec 14 excluded by numeric exdate)
  const w2 = expandEventOccurrences(master, Date.UTC(2026, 11, 14), Date.UTC(2026, 11, 20, 23, 59), {
    exdates: [occ2],
    overrides,
  });
  assert.equal(w2.length, 0);

  // Window 3: Dec 29-31 should contain the override moved forward from Dec 21 to Dec 30
  const w3 = expandEventOccurrences(master, Date.UTC(2026, 11, 29), Date.UTC(2026, 11, 31, 23, 59), {
    exdates: [occ2],
    overrides,
  });
  assert.equal(w3.length, 1);
  assert.equal(w3[0].is_override, true);
  assert.equal(w3[0].title, 'Standup (Moved forward)');
  assert.equal(w3[0].recurrence_id, occ3);

  // Cancelled/deleted override + exdate never resurrects the instance
  const wCancelled = expandEventOccurrences(master, Date.UTC(2026, 11, 14), Date.UTC(2026, 11, 14, 23, 59), {
    exdates: [occ2],
    overrides: [{ ...overrides[0], recurrence_id: occ2, status: 'cancelled' }],
  });
  assert.equal(wCancelled.length, 0);
});

test('E2E single-instance recurring override modify, re-edit, delete, and scope=all from override', async () => {
  const { app, db } = await createApp({ dbPath: ':memory:', jwtSecret: 'test-secret-key' });
  const server = http.createServer(app);
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', () => resolve()));
  const base = `http://127.0.0.1:${(server.address() as any).port}`;

  const req = async (method: string, urlPath: string, token: string | null, body?: any) => {
    const resp = await fetch(base + urlPath, {
      method,
      headers: {
        'Content-Type': 'application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: body ? JSON.stringify(body) : undefined,
    });
    const text = await resp.text();
    let json = null;
    try { json = JSON.parse(text); } catch {}
    return { status: resp.status, json, text };
  };

  try {
    const reg = await req('POST', '/api/v1/auth/register', null, { email: 'solo@test.local', password: 'secret123', name: 'Solo', tzid: 'UTC' });
    const token = reg.json.token;

    const start1 = Date.UTC(2026, 11, 7, 9, 0);
    const day = 86_400_000;
    const occ2 = start1 + 7 * day;
    const occ3 = start1 + 14 * day;

    const created = await req('POST', '/api/calendar/events', token, {
      title: 'Team Sync',
      startUtc: start1,
      endUtc: start1 + 3600_000,
      tzid: 'UTC',
      rrule: 'FREQ=WEEKLY;COUNT=4',
      reminderMinutes: 15,
    });
    const masterId = created.json.event.id;

    // 1. Modify 2nd instance (Dec 14) -> create override and move it to Dec 15 11:00
    const movedStart = occ2 + day + 2 * 3600_000;
    const ov1 = await req('PATCH', `/api/calendar/events/${masterId}?scope=this&instance=${occ2}`, token, {
      title: 'Special Sync',
      startEpochMillis: movedStart,
      endEpochMillis: movedStart + 5400_000,
      reminderMinutes: 30,
    });
    assert.equal(ov1.status, 200);
    assert.equal(ov1.json.event.isOverride, true);
    assert.equal(ov1.json.event.masterId, masterId);
    assert.equal(ov1.json.event.recurrenceId, occ2);
    assert.equal(ov1.json.event.reminderMinutes, 30);
    const ovId = ov1.json.event.id;

    // 2. Re-edit the already-overridden instance using its override ID
    const ov2 = await req('PATCH', `/api/calendar/events/${ovId}?scope=this&instance=${movedStart}`, token, {
      title: 'Special Sync v2',
      location: 'Room B',
    });
    assert.equal(ov2.status, 200);
    assert.equal(ov2.json.event.id, ovId);
    assert.equal(ov2.json.event.recurrenceId, occ2);
    assert.equal(ov2.json.event.startEpochMillis, movedStart);
    assert.equal(ov2.json.event.title, 'Special Sync v2');

    // Verify 4 occurrences returned with Dec 14 replaced by Special Sync v2 on Dec 15
    const list1 = await req('GET', `/api/calendar/events?from=${Date.UTC(2026, 11, 1)}&to=${Date.UTC(2026, 11, 31)}`, token);
    assert.equal(list1.json.events.length, 4);
    assert.equal(list1.json.events.filter((e) => e.title === 'Special Sync v2').length, 1);

    // 3. Delete the ALREADY-OVERRIDDEN 2nd instance via its override ID
    const delOv = await req('DELETE', `/api/calendar/events/${ovId}?scope=this&instance=${movedStart}`, token);
    assert.equal(delOv.status, 200);
    assert.equal(delOv.json.masterId, masterId);
    assert.equal(delOv.json.excludedInstance, occ2);

    // Verify it does NOT reappear from the master
    const list2 = await req('GET', `/api/calendar/events?from=${Date.UTC(2026, 11, 1)}&to=${Date.UTC(2026, 11, 31)}`, token);
    assert.equal(list2.json.events.length, 3);
    assert.ok(list2.json.events.every((e) => e.recurrenceId !== occ2));

    // 4. Delete normal 3rd instance directly via master ID
    const del3 = await req('DELETE', `/api/calendar/events/${masterId}?scope=this&instance=${occ3}`, token);
    assert.equal(del3.status, 200);
    const list3 = await req('GET', `/api/calendar/events?from=${Date.UTC(2026, 11, 1)}&to=${Date.UTC(2026, 11, 31)}`, token);
    assert.equal(list3.json.events.length, 2);

    // 5. Create another override on 1st instance, then edit ALL from override row -> updates master & clears override
    const ovFirst = await req('PATCH', `/api/calendar/events/${masterId}?scope=this&instance=${start1}`, token, {
      title: 'One-off Kickoff',
    });
    const allEdit = await req('PATCH', `/api/calendar/events/${ovFirst.json.event.id}?scope=all`, token, {
      title: 'Renamed Series',
      startEpochMillis: start1 + 3600_000,
      endEpochMillis: start1 + 7200_000,
    });
    assert.equal(allEdit.status, 200);
    assert.equal(allEdit.json.event.id, masterId);
    assert.equal(allEdit.json.droppedOverrides, 1);
    const list4 = await req('GET', `/api/calendar/events?from=${Date.UTC(2026, 11, 1)}&to=${Date.UTC(2026, 11, 31)}`, token);
    assert.ok(list4.json.events.every((e) => e.title === 'Renamed Series' && !e.isOverride));
  } finally {
    await new Promise<void>((resolve) => server.close(() => resolve()));
    await db.close();
  }
});
