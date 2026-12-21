'use strict';

const express = require('express');
const cors = require('cors');
const bcrypt = require('bcryptjs');
const jwt = require('jsonwebtoken');
const path = require('path');
const crypto = require('crypto');

const { openAndInitDb, recordChange, DEFAULT_DB_PATH } = require('./db');
const {
  expandEventOccurrences,
  parseRRule,
  buildRRuleString,
  computeCutUntilUtc,
  isValidTimeZone,
  MAX_EXPANSION_INSTANCES,
} = require('./time');
const {
  buildIcsCalendar,
  parseIcs,
  fetchExternalIcs,
  normalizeBasicAuth,
  encryptFeedSecret,
  decryptFeedSecret,
} = require('./ics');
const {
  safeColorKey,
  resolveSharePermissions,
  deriveRoleFromPermissions,
  getCalendarAccess,
  loadEventRelations,
  serializeEvent,
  replaceAlarms,
  syncAttendeesAndCopies,
  computeBusyIntervalsForUser,
  suggestMeetingSlots,
  applySeriesSplitFollowing,
} = require('./service');

const PORT = process.env.PORT || 8080;
const ALLOW_REGISTRATION = process.env.ALLOW_REGISTRATION !== 'false';
const JWT_SECRET = process.env.JWT_SECRET || crypto.randomBytes(32).toString('hex');

function escapeHtml(s) {
  return String(s || '').replace(/[&<>"']/g, (m) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  }[m]));
}

function deriveImportedEventId(userId, calendarId, rawUid, fallbackIndex) {
  const base = rawUid && String(rawUid).trim()
    ? `${userId}:${calendarId}:${String(rawUid).trim()}`
    : `${userId}:${calendarId}:idx-${fallbackIndex}-${Date.now()}`;
  return `imp-${crypto.createHash('sha256').update(base).digest('hex').slice(0, 28)}`;
}

async function createApp(opts = {}) {
  const db = await openAndInitDb(opts.dbPath || DEFAULT_DB_PATH);
  const jwtSecret = opts.jwtSecret || JWT_SECRET;
  const feedSecret = opts.feedSecret || process.env.FEED_SECRET_KEY || jwtSecret;
  const allowRegistration = opts.allowRegistration !== undefined ? opts.allowRegistration : ALLOW_REGISTRATION;

  function extractBasicAuthFromBody(body) {
    if (!body || typeof body !== 'object') return null;
    if (body.basicAuth && typeof body.basicAuth === 'object') {
      return normalizeBasicAuth(body.basicAuth);
    }
    if (body.authUsername !== undefined || body.authPassword !== undefined) {
      return normalizeBasicAuth({ username: body.authUsername, password: body.authPassword });
    }
    return null;
  }

  function buildFeedAuthColumns(basicAuth) {
    if (!basicAuth) {
      return { authType: null, authUsername: null, authPasswordEnc: null };
    }
    return {
      authType: 'basic',
      authUsername: basicAuth.username,
      authPasswordEnc: encryptFeedSecret(basicAuth.password, feedSecret),
    };
  }

  function loadFeedBasicAuth(feedRow) {
    if (!feedRow || feedRow.auth_type !== 'basic' || !feedRow.auth_password_enc) return null;
    try {
      const password = decryptFeedSecret(feedRow.auth_password_enc, feedSecret);
      return { username: feedRow.auth_username || '', password };
    } catch {
      throw new Error('Stored feed credentials could not be decrypted. Please re-enter the username and password.');
    }
  }

  function serializeFeed(row, calendarName) {
    const hasAuth = Boolean(row.auth_type === 'basic' && row.auth_password_enc);
    return {
      id: row.id,
      calendarId: row.calendar_id,
      calendarName: calendarName || row.calendar_name || 'Calendar',
      name: row.name,
      url: row.url,
      hasAuth,
      authType: hasAuth ? 'basic' : null,
      authUsername: hasAuth ? (row.auth_username || null) : null,
      lastSyncedAt: row.last_synced_at,
      lastEventCount: Number(row.last_event_count || 0),
      lastError: row.last_error || null,
    };
  }

  const app = express();
  app.use(cors());
  app.use(express.json({ limit: '8mb' }));
  app.use(express.urlencoded({ extended: false }));
  app.use(express.static(path.join(__dirname, '..', 'public')));

  function authMiddleware(req, res, next) {
    const header = req.headers.authorization || '';
    const token = header.startsWith('Bearer ') ? header.slice(7) : null;
    if (!token) return res.status(401).json({ error: 'Missing Authorization Bearer token' });
    try {
      req.user = jwt.verify(token, jwtSecret);
      next();
    } catch {
      return res.status(401).json({ error: 'Invalid or expired token' });
    }
  }

  function mapShareRow(row) {
    return {
      id: row.id,
      email: row.shared_with_email || row.email,
      role: row.role,
      permissions: resolveSharePermissions(row.role, row.permissions_json),
      createdAt: row.created_at || row.createdAt,
    };
  }

  function mapLinkRow(row) {
    return {
      id: row.id,
      calendarId: row.calendar_id,
      label: row.label,
      slug: row.slug,
      detailLevel: row.detail_level === 'FREE_BUSY' ? 'FREE_BUSY' : 'FULL',
      allowIcs: Boolean(row.allow_ics),
      allowCreate: Boolean(row.allow_create),
      allowEdit: Boolean(row.allow_edit),
      allowDelete: Boolean(row.allow_delete),
      isActive: Boolean(row.is_active),
      expiresAt: row.expires_at || null,
      createdAt: row.created_at,
      updatedAt: row.updated_at,
    };
  }

  async function getShareBundle(calendarId) {
    const cal = await db.get('SELECT public_slug FROM calendars WHERE id = ?', [calendarId]);
    const shareRows = await db.all('SELECT * FROM calendar_shares WHERE calendar_id = ? ORDER BY created_at DESC', [calendarId]);
    const linkRows = await db.all('SELECT * FROM calendar_share_links WHERE calendar_id = ? ORDER BY created_at DESC', [calendarId]);
    return {
      publicSlug: cal ? cal.public_slug || null : null,
      shares: shareRows.map(mapShareRow),
      links: linkRows.map(mapLinkRow),
    };
  }

  async function syncPrimaryPublicSlug(calendarId) {
    const firstActive = await db.get(
      `SELECT slug FROM calendar_share_links
       WHERE calendar_id = ? AND is_active = 1 AND (expires_at IS NULL OR expires_at > ?)
       ORDER BY created_at ASC LIMIT 1`,
      [calendarId, Date.now()]
    );
    const nextSlug = firstActive ? firstActive.slug : null;
    await db.run('UPDATE calendars SET public_slug = ?, updated_at = ? WHERE id = ?', [nextSlug, Date.now(), calendarId]);
    return nextSlug;
  }

  async function listAccessibleCalendars(user) {
    const owned = await db.all(
      `SELECT *, 'OWNER' AS share_role, NULL AS permissions_json
       FROM calendars WHERE user_id = ? AND deleted_at IS NULL`,
      [user.id]
    );
    const shared = await db.all(
      `SELECT c.*, cs.role AS share_role, cs.permissions_json AS permissions_json
       FROM calendars c
       INNER JOIN calendar_shares cs ON cs.calendar_id = c.id
       WHERE LOWER(cs.shared_with_email) = LOWER(?) AND c.deleted_at IS NULL`,
      [user.email]
    );
    const map = new Map();
    [...owned, ...shared].forEach((c) => { if (!map.has(c.id)) map.set(c.id, c); });
    return Array.from(map.values());
  }

  async function upsertImportedEvents({ user, calendarId, colorKey, parsedEvents }) {
    const now = Date.now();
    let importedCount = 0;
    let updatedCount = 0;
    await db.exec('BEGIN');
    try {
      for (let i = 0; i < parsedEvents.length; i++) {
        const ev = parsedEvents[i];
        const eventId = deriveImportedEventId(user.id, calendarId, ev.uid, i);
        const existing = await db.get('SELECT id, user_id, calendar_id FROM events WHERE id = ?', [eventId]);
        const rruleParsed = (() => { try { return parseRRule(ev.rrule, { recurrence_rule: ev.recurrenceRule, recurrence_interval: ev.recurrenceInterval, recurrence_days_of_week: ev.recurrenceDaysOfWeek, by_month_day: ev.byMonthDay, recurrence_count: ev.recurrenceCount, until_utc: ev.recurrenceUntilEpochMillis }); } catch { return null; } })();
        const untilUtc = rruleParsed ? rruleParsed.untilUtc : null;
        if (existing) {
          if (existing.user_id !== user.id && existing.calendar_id !== calendarId) continue;
          await db.run(
            `UPDATE events SET
               title = ?, description = ?, location = ?, meeting_url = ?,
               start_epoch_millis = ?, end_epoch_millis = ?, start_date = ?, end_date = ?, is_all_day = ?,
               recurrence_rule = ?, rrule = ?, recurrence_interval = ?, recurrence_days_of_week = ?, by_month_day = ?,
               recurrence_until_epoch_millis = ?, until_utc = ?, recurrence_count = ?, exception_dates = ?,
               time_zone_id = ?, reminder_minutes = ?, status = ?, transparency = ?, visibility = ?,
               sequence = ?, updated_at = ?, deleted_at = NULL
             WHERE id = ?`,
            [
              ev.title, ev.description || '', ev.location || '', ev.meetingUrl || '',
              Number(ev.startEpochMillis), Number(ev.endEpochMillis), ev.startDate || null, ev.endDate || null, ev.isAllDay ? 1 : 0,
              ev.recurrenceRule || 'NONE', ev.rrule || '', Math.max(1, Number(ev.recurrenceInterval || 1)),
              String(ev.recurrenceDaysOfWeek || ''), String(ev.byMonthDay || ''),
              untilUtc, untilUtc, ev.recurrenceCount != null ? Number(ev.recurrenceCount) : null,
              String(ev.exceptionDates || ''), ev.timeZoneId || 'UTC', Number(ev.reminderMinutes ?? 0),
              ev.status || 'confirmed', ev.transparency || 'opaque', ev.visibility || 'default',
              Number(ev.sequence || 0), now, eventId,
            ]
          );
          updatedCount++;
        } else {
          await db.run(
            `INSERT INTO events (
               id, user_id, calendar_id, uid, master_id, recurrence_id, series_link_id,
               title, description, location, meeting_url, event_type,
               start_epoch_millis, end_epoch_millis, start_date, end_date, is_all_day, color_key,
               recurrence_rule, rrule, recurrence_interval, recurrence_days_of_week, by_month_day,
               recurrence_until_epoch_millis, until_utc, recurrence_count, exception_dates, series_parent_id,
               time_zone_id, end_time_zone_id, status, transparency, visibility,
               organizer_id, organizer_email, sequence, reminder_minutes, is_starred, is_completed,
               attachment_uri, created_at, updated_at, deleted_at
             ) VALUES (?, ?, ?, ?, NULL, NULL, NULL, ?, ?, ?, ?, 'EVENT', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, '', ?, ?, ?, ?, ?, ?, ?, 0, 0, NULL, ?, ?, NULL)`,
            [
              eventId, user.id, calendarId, ev.uid || eventId,
              ev.title, ev.description || '', ev.location || '', ev.meetingUrl || '',
              Number(ev.startEpochMillis), Number(ev.endEpochMillis), ev.startDate || null, ev.endDate || null, ev.isAllDay ? 1 : 0, safeColorKey(colorKey),
              ev.recurrenceRule || 'NONE', ev.rrule || '', Math.max(1, Number(ev.recurrenceInterval || 1)),
              String(ev.recurrenceDaysOfWeek || ''), String(ev.byMonthDay || ''),
              untilUtc, untilUtc, ev.recurrenceCount != null ? Number(ev.recurrenceCount) : null, String(ev.exceptionDates || ''),
              ev.timeZoneId || 'UTC', ev.status || 'confirmed', ev.transparency || 'opaque', ev.visibility || 'default',
              user.id, ev.organizerEmail || user.email, Number(ev.sequence || 0), Number(ev.reminderMinutes ?? 0), now, now,
            ]
          );
          importedCount++;
        }
        await recordChange(db, calendarId, eventId, 'upsert', now);
      }
      await db.run('UPDATE calendars SET updated_at = ? WHERE id = ?', [now, calendarId]);
      await db.exec('COMMIT');
    } catch (err) {
      await db.exec('ROLLBACK');
      throw err;
    }
    return { importedCount, updatedCount };
  }

  async function resolvePublicLink(slug) {
    const link = await db.get('SELECT * FROM calendar_share_links WHERE slug = ?', [slug]);
    if (link) {
      if (!link.is_active) return { errorStatus: 403, errorMessage: 'This share link has been paused or disabled.' };
      if (link.expires_at && Number(link.expires_at) <= Date.now()) {
        return { errorStatus: 410, errorMessage: 'This share link has expired.' };
      }
      const cal = await db.get('SELECT * FROM calendars WHERE id = ? AND deleted_at IS NULL', [link.calendar_id]);
      if (!cal) return { errorStatus: 404, errorMessage: 'Calendar not found.' };
      return { calendar: cal, link: mapLinkRow(link) };
    }
    const cal = await db.get('SELECT * FROM calendars WHERE public_slug = ? AND deleted_at IS NULL', [slug]);
    if (!cal) return { errorStatus: 404, errorMessage: 'Shared calendar link not found.' };
    return {
      calendar: cal,
      link: {
        id: cal.id, calendarId: cal.id, label: 'Public link', slug,
        detailLevel: 'FULL', allowIcs: true, allowCreate: false, allowEdit: false, allowDelete: false, isActive: true, expiresAt: null,
      },
    };
  }

  // ===================== Health & Auth =====================

  app.get('/api/v1/health', (_req, res) => {
    res.json({
      status: 'ok',
      service: 'chronoself-server',
      version: '3.0.0',
      schema: 'blueprint-normalized',
      allowRegistration,
      serverTime: Date.now(),
    });
  });

  app.post('/api/v1/auth/register', async (req, res) => {
    try {
      if (!allowRegistration) return res.status(403).json({ error: 'Public registration is disabled on this server' });
      const email = String(req.body.email || '').trim().toLowerCase();
      const password = String(req.body.password || '');
      const name = String(req.body.name || email.split('@')[0] || 'User').trim();
      const tzid = isValidTimeZone(req.body.tzid) ? req.body.tzid : 'UTC';
      if (!email || !email.includes('@') || password.length < 4) {
        return res.status(400).json({ error: 'Valid email and password (min 4 chars) required' });
      }
      const existing = await db.get('SELECT id FROM users WHERE LOWER(email) = LOWER(?)', [email]);
      if (existing) return res.status(409).json({ error: 'Account already exists for this email' });

      const userId = crypto.randomUUID();
      const now = Date.now();
      const hash = await bcrypt.hash(password, 10);
      await db.run(
        'INSERT INTO users (id, email, name, password_hash, secondary_tzid, created_at) VALUES (?, ?, ?, ?, ?, ?)',
        [userId, email, name, hash, tzid, now]
      );
      const defaults = [
        { id: `${userId}-personal`, name: 'Personal', colorKey: 'peacock', isDefault: 1, kind: 'primary' },
        { id: `${userId}-work`, name: 'Work', colorKey: 'blueberry', isDefault: 0, kind: 'secondary' },
        { id: `${userId}-tasks`, name: 'Tasks', colorKey: 'sage', isDefault: 0, kind: 'secondary' },
      ];
      for (const cal of defaults) {
        await db.run(
          `INSERT INTO calendars (id, user_id, name, color_key, tzid, kind, is_default, visible_default, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?)`,
          [cal.id, userId, cal.name, cal.colorKey, tzid, cal.kind, cal.isDefault, now]
        );
      }
      const token = jwt.sign({ id: userId, email, name }, jwtSecret, { expiresIn: '90d' });
      res.status(201).json({ token, user: { id: userId, email, name, secondaryTzid: tzid } });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  app.post('/api/v1/auth/login', async (req, res) => {
    try {
      const email = String(req.body.email || '').trim().toLowerCase();
      const password = String(req.body.password || '');
      const user = await db.get('SELECT * FROM users WHERE LOWER(email) = LOWER(?)', [email]);
      if (!user || !(await bcrypt.compare(password, user.password_hash))) {
        return res.status(401).json({ error: 'Invalid email or password' });
      }
      const token = jwt.sign({ id: user.id, email: user.email, name: user.name }, jwtSecret, { expiresIn: '90d' });
      res.json({
        token,
        user: {
          id: user.id,
          email: user.email,
          name: user.name,
          secondaryTzid: user.secondary_tzid || '',
          workingHours: (() => { try { return JSON.parse(user.working_hours_json); } catch { return { days: [1, 2, 3, 4, 5], startMin: 540, endMin: 1020 }; } })(),
        },
      });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  // ===================== Blueprint API (/api/calendar/*) =====================

  app.get('/api/calendar/profile', authMiddleware, async (req, res) => {
    const user = await db.get('SELECT id, email, name, secondary_tzid, working_hours_json FROM users WHERE id = ?', [req.user.id]);
    if (!user) return res.status(404).json({ error: 'User not found' });
    let workingHours = { days: [1, 2, 3, 4, 5], startMin: 540, endMin: 1020 };
    try { workingHours = JSON.parse(user.working_hours_json); } catch {}
    res.json({ id: user.id, email: user.email, name: user.name, secondaryTzid: user.secondary_tzid || '', workingHours });
  });

  app.patch('/api/calendar/profile', authMiddleware, async (req, res) => {
    try {
      const user = await db.get('SELECT * FROM users WHERE id = ?', [req.user.id]);
      if (!user) return res.status(404).json({ error: 'User not found' });
      const secondaryTzid = req.body.secondaryTzid !== undefined
        ? (isValidTimeZone(req.body.secondaryTzid) ? req.body.secondaryTzid : '')
        : (user.secondary_tzid || '');
      let workingHours = user.working_hours_json;
      if (req.body.workingHours && typeof req.body.workingHours === 'object') {
        const wh = req.body.workingHours;
        const clean = {
          days: Array.isArray(wh.days) ? wh.days.map(Number).filter((d) => d >= 0 && d <= 6) : [1, 2, 3, 4, 5],
          startMin: Math.max(0, Math.min(1425, Number(wh.startMin ?? 540))),
          endMin: Math.max(15, Math.min(1440, Number(wh.endMin ?? 1020))),
        };
        workingHours = JSON.stringify(clean);
      }
      await db.run('UPDATE users SET secondary_tzid = ?, working_hours_json = ? WHERE id = ?', [secondaryTzid, workingHours, req.user.id]);
      res.json({ secondaryTzid, workingHours: JSON.parse(workingHours) });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  app.get('/api/calendar/calendars', authMiddleware, async (req, res) => {
    try {
      const cals = await listAccessibleCalendars(req.user);
      res.json({
        calendars: cals.map((c) => ({
          id: c.id,
          ownerId: c.user_id,
          name: c.name,
          colorKey: c.color_key,
          tzid: c.tzid || 'UTC',
          kind: c.kind || (c.is_default ? 'primary' : 'secondary'),
          sourceUrl: c.source_url || null,
          isDefault: Boolean(c.is_default),
          visibleDefault: c.visible_default !== 0,
          shareRole: c.share_role || 'OWNER',
          sharePermissions: resolveSharePermissions(c.share_role || 'OWNER', c.permissions_json),
          publicSlug: c.public_slug || null,
          updatedAt: c.updated_at,
        })),
      });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  app.post('/api/calendar/calendars', authMiddleware, async (req, res) => {
    try {
      const name = String(req.body.name || '').trim().slice(0, 60);
      if (!name) return res.status(400).json({ error: 'Calendar name is required' });
      const id = crypto.randomUUID();
      const now = Date.now();
      const colorKey = safeColorKey(req.body.colorKey || 'peacock');
      const tzid = isValidTimeZone(req.body.tzid) ? req.body.tzid : 'UTC';
      const sourceUrl = req.body.sourceUrl ? String(req.body.sourceUrl).trim() : null;
      const basicAuth = sourceUrl ? extractBasicAuthFromBody(req.body) : null;
      const allowedKinds = new Set(['primary', 'secondary', 'subscribed', 'birthdays', 'holidays']);
      const kind = sourceUrl ? 'subscribed' : (allowedKinds.has(req.body.kind) ? req.body.kind : 'secondary');

      let fetched = null;
      let parsedFeed = null;
      if (sourceUrl) {
        fetched = await fetchExternalIcs(sourceUrl, { basicAuth });
        parsedFeed = parseIcs(fetched.body);
      }

      const persistedSourceUrl = fetched ? fetched.finalUrl : sourceUrl;
      await db.run(
        `INSERT INTO calendars (id, user_id, name, color_key, tzid, kind, source_url, is_default, visible_default, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, 0, 1, ?)`,
        [id, req.user.id, name, colorKey, tzid, kind, persistedSourceUrl, now]
      );
      await recordChange(db, id, null, 'calendar_upsert', now);

      let importedCount = 0;
      if (fetched && parsedFeed) {
        const counts = await upsertImportedEvents({ user: req.user, calendarId: id, colorKey, parsedEvents: parsedFeed.events });
        importedCount = counts.importedCount + counts.updatedCount;
        const authCols = buildFeedAuthColumns(basicAuth);
        await db.run(
          `INSERT INTO external_feeds (id, user_id, calendar_id, name, url, auth_type, auth_username, auth_password_enc, last_synced_at, last_event_count, last_error, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?)`,
          [crypto.randomUUID(), req.user.id, id, name, fetched.finalUrl, authCols.authType, authCols.authUsername, authCols.authPasswordEnc, now, importedCount, now]
        );
      }

      res.status(201).json({
        calendar: { id, ownerId: req.user.id, name, colorKey, tzid, kind, sourceUrl: persistedSourceUrl, hasAuth: Boolean(basicAuth), isDefault: false, visibleDefault: true, shareRole: 'OWNER', sharePermissions: resolveSharePermissions('OWNER', null), updatedAt: now },
        importedCount,
      });
    } catch (err) {
      res.status(400).json({ error: err.message });
    }
  });

  app.patch('/api/calendar/calendars/:id', authMiddleware, async (req, res) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) {
        return res.status(403).json({ error: 'Calendar not found or manage permission required' });
      }
      const c = access.calendar;
      const now = Date.now();
      const name = req.body.name !== undefined ? String(req.body.name).trim().slice(0, 60) || c.name : c.name;
      const colorKey = req.body.colorKey !== undefined ? safeColorKey(req.body.colorKey) : c.color_key;
      const tzid = req.body.tzid !== undefined && isValidTimeZone(req.body.tzid) ? req.body.tzid : (c.tzid || 'UTC');
      const visibleDefault = req.body.visibleDefault !== undefined ? (req.body.visibleDefault ? 1 : 0) : c.visible_default;
      await db.run(
        'UPDATE calendars SET name = ?, color_key = ?, tzid = ?, visible_default = ?, updated_at = ? WHERE id = ?',
        [name, colorKey, tzid, visibleDefault, now, c.id]
      );
      await recordChange(db, c.id, null, 'calendar_upsert', now);
      res.json({ id: c.id, name, colorKey, tzid, visibleDefault: Boolean(visibleDefault), updatedAt: now });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  app.delete('/api/calendar/calendars/:id', authMiddleware, async (req, res) => {
    try {
      const cal = await db.get('SELECT * FROM calendars WHERE id = ? AND user_id = ?', [req.params.id, req.user.id]);
      if (!cal) return res.status(403).json({ error: 'Only the owner can delete a calendar' });
      const now = Date.now();
      await db.run('UPDATE calendars SET deleted_at = ?, updated_at = ? WHERE id = ?', [now, now, cal.id]);
      await recordChange(db, cal.id, null, 'calendar_delete', now);
      res.json({ deleted: true });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  app.get('/api/calendar/events', authMiddleware, async (req, res) => {
    try {
      const fromUtc = req.query.from ? Number(req.query.from) : Date.now() - 60 * 86_400_000;
      const toUtc = req.query.to ? Number(req.query.to) : Date.now() + 365 * 86_400_000;
      const expand = req.query.expand !== 'false';
      const requestedIds = req.query.calendars
        ? String(req.query.calendars).split(',').map((s) => s.trim()).filter(Boolean)
        : null;

      const accessible = await listAccessibleCalendars(req.user);
      const filteredCals = requestedIds
        ? accessible.filter((c) => requestedIds.includes(c.id))
        : accessible;

      if (!filteredCals.length) return res.json({ events: [], expanded: expand });

      const permMap = new Map();
      for (const c of filteredCals) {
        const perms = resolveSharePermissions(c.share_role || 'OWNER', c.permissions_json);
        permMap.set(c.id, { isOwner: c.user_id === req.user.id, freeBusyOnly: c.user_id !== req.user.id && perms.detailLevel === 'FREE_BUSY' });
      }
      const calIds = filteredCals.map((c) => c.id);
      const ph = calIds.map(() => '?').join(',');

      const rows = expand
        ? await db.all(
            `SELECT * FROM events m
             WHERE m.calendar_id IN (${ph}) AND m.deleted_at IS NULL AND m.master_id IS NULL
               AND (
                 (m.start_epoch_millis <= ? AND (m.until_utc IS NULL OR m.until_utc >= ?))
                 OR EXISTS (
                   SELECT 1 FROM events ov
                   WHERE ov.master_id = m.id AND ov.deleted_at IS NULL
                     AND ov.start_epoch_millis <= ? AND ov.end_epoch_millis >= ?
                 )
               )`,
            [...calIds, toUtc, fromUtc, toUtc, fromUtc]
          )
        : await db.all(
            `SELECT * FROM events WHERE calendar_id IN (${ph}) AND deleted_at IS NULL`,
            calIds
          );

      const masterIds = rows.map((r) => r.id);
      let overridesByMaster = new Map();
      const relationIds = [...masterIds];
      if (expand && masterIds.length) {
        const mph = masterIds.map(() => '?').join(',');
        const ovRows = await db.all(`SELECT * FROM events WHERE master_id IN (${mph}) AND deleted_at IS NULL`, masterIds);
        for (const ov of ovRows) {
          if (!overridesByMaster.has(ov.master_id)) overridesByMaster.set(ov.master_id, []);
          overridesByMaster.get(ov.master_id).push(ov);
          relationIds.push(ov.id);
        }
      }
      const { exdatesByEvent, attendeesByEvent, alarmsByEvent } = await loadEventRelations(db, relationIds);

      const out = [];
      let totalInstances = 0;
      for (const row of rows) {
        const accessMeta = permMap.get(row.calendar_id) || { isOwner: false, freeBusyOnly: true };
        const hideDetails = accessMeta.freeBusyOnly || (!accessMeta.isOwner && row.visibility === 'private');
        if (!expand) {
          out.push(serializeEvent(row, {
            hideDetails,
            attendees: attendeesByEvent.get(row.id) || [],
            alarms: alarmsByEvent.get(row.id) || [],
            exdates: exdatesByEvent.get(row.id) || [],
          }));
          continue;
        }
        const remaining = Math.max(0, MAX_EXPANSION_INSTANCES - totalInstances);
        if (remaining === 0) break;
        const occs = expandEventOccurrences(row, fromUtc, toUtc, {
          exdates: exdatesByEvent.get(row.id) || [],
          overrides: overridesByMaster.get(row.id) || [],
          maxInstances: remaining,
        });
        for (const occ of occs) {
          totalInstances++;
          out.push(serializeEvent(occ, {
            hideDetails,
            attendees: attendeesByEvent.get(occ.id) || attendeesByEvent.get(row.id) || [],
            alarms: alarmsByEvent.get(occ.id) || alarmsByEvent.get(row.id) || [],
            exdates: exdatesByEvent.get(row.id) || [],
          }));
        }
      }
      out.sort((a, b) => a.startEpochMillis - b.startEpochMillis);
      res.json({ events: out, expanded: expand, capped: totalInstances >= MAX_EXPANSION_INSTANCES });
    } catch (err) {
      res.status(400).json({ error: err.message });
    }
  });

  app.post('/api/calendar/events', authMiddleware, async (req, res) => {
    try {
      const b = req.body;
      let calendarId = b.calendarId;
      if (!calendarId) {
        const primary = await db.get(
          `SELECT id FROM calendars WHERE user_id = ? AND deleted_at IS NULL
           ORDER BY CASE WHEN kind = 'primary' THEN 0 WHEN is_default = 1 THEN 1 ELSE 2 END LIMIT 1`,
          [req.user.id]
        );
        if (!primary) return res.status(400).json({ error: 'No calendar available' });
        calendarId = primary.id;
      }
      const access = await getCalendarAccess(db, calendarId, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canCreate || access.permissions.detailLevel === 'FREE_BUSY') {
        return res.status(403).json({ error: 'No create permission on this calendar' });
      }

      const id = b.id || crypto.randomUUID();
      const uid = b.uid || crypto.randomUUID();
      const now = Date.now();
      const isAllDay = Boolean(b.isAllDay || b.allDay);
      const startMs = Number(b.startEpochMillis != null ? b.startEpochMillis : b.startUtc);
      const endMs = Number(b.endEpochMillis != null ? b.endEpochMillis : b.endUtc);
      if (Number.isNaN(startMs) || Number.isNaN(endMs)) {
        return res.status(400).json({ error: 'Valid start and end times are required' });
      }
      const tzid = isValidTimeZone(b.timeZoneId || b.tzid) ? (b.timeZoneId || b.tzid) : (access.calendar.tzid || 'UTC');

      // Validate recurrence rule (rejects unbounded sub-daily rules!)
      const parsedRule = parseRRule(b.rrule, {
        recurrence_rule: b.recurrenceRule,
        recurrence_interval: b.recurrenceInterval,
        recurrence_days_of_week: b.recurrenceDaysOfWeek,
        by_month_day: b.byMonthDay,
        recurrence_count: b.recurrenceCount,
        until_utc: b.untilUtc != null ? b.untilUtc : b.recurrenceUntilEpochMillis,
      });
      const canonicalRrule = parsedRule ? buildRRuleString(parsedRule) : '';
      const untilUtc = parsedRule ? parsedRule.untilUtc : null;

      await db.run(
        `INSERT INTO events (
           id, user_id, calendar_id, uid, master_id, recurrence_id, series_link_id,
           title, description, location, meeting_url, event_type,
           start_epoch_millis, end_epoch_millis, start_date, end_date, is_all_day, color_key,
           recurrence_rule, rrule, recurrence_interval, recurrence_days_of_week, by_month_day,
           recurrence_until_epoch_millis, until_utc, recurrence_count, exception_dates, series_parent_id,
           time_zone_id, end_time_zone_id, status, transparency, visibility,
           organizer_id, organizer_email, sequence, reminder_minutes, is_starred, is_completed,
           attachment_uri, created_at, updated_at, deleted_at
         ) VALUES (?, ?, ?, ?, NULL, NULL, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, NULL)`,
        [
          id, access.calendar.user_id, calendarId, uid, b.seriesLinkId || null,
          String(b.title || b.summary || '(No title)').trim() || '(No title)',
          String(b.description || ''), String(b.location || ''), String(b.meetingUrl || ''),
          String(b.eventType || 'EVENT'),
          startMs, Math.max(startMs + (isAllDay ? 0 : 60_000), endMs),
          b.startDate || null, b.endDate || null, isAllDay ? 1 : 0,
          safeColorKey(b.colorKey || b.color || access.calendar.color_key),
          parsedRule ? parsedRule.freq : 'NONE', canonicalRrule,
          parsedRule ? parsedRule.interval : 1,
          String(b.recurrenceDaysOfWeek || ''), String(b.byMonthDay || ''),
          untilUtc, untilUtc, parsedRule ? parsedRule.count : null,
          String(b.exceptionDates || ''),
          tzid, String(b.endTimeZoneId || ''),
          String(b.status || 'confirmed'), String(b.transparency || 'opaque'), String(b.visibility || 'default'),
          req.user.id, req.user.email,
          Number(b.reminderMinutes ?? 15), b.isStarred ? 1 : 0, b.isCompleted ? 1 : 0,
          b.attachmentUri || null, now, now,
        ]
      );

      await replaceAlarms(db, id, b.alarms, b.reminderMinutes ?? 15);
      const created = await db.get('SELECT * FROM events WHERE id = ?', [id]);
      if (Array.isArray(b.attendees) && b.attendees.length) {
        await syncAttendeesAndCopies(db, created, b.attendees, req.user, false);
      }
      await db.run('UPDATE calendars SET updated_at = ? WHERE id = ?', [now, calendarId]);
      await recordChange(db, calendarId, id, 'upsert', now);

      const rels = await loadEventRelations(db, [id]);
      res.status(201).json({
        event: serializeEvent(created, {
          attendees: rels.attendeesByEvent.get(id) || [],
          alarms: rels.alarmsByEvent.get(id) || [],
          exdates: rels.exdatesByEvent.get(id) || [],
        }),
      });
    } catch (err) {
      res.status(400).json({ error: err.message });
    }
  });

  app.patch('/api/calendar/events/:id', authMiddleware, async (req, res) => {
    try {
      const existing = await db.get('SELECT * FROM events WHERE id = ? AND deleted_at IS NULL', [req.params.id]);
      if (!existing) return res.status(404).json({ error: 'Event not found' });
      const access = await getCalendarAccess(db, existing.calendar_id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canEdit || access.permissions.detailLevel === 'FREE_BUSY') {
        return res.status(403).json({ error: 'No edit permission on this event' });
      }

      const scope = String(req.query.scope || req.body.scope || 'all').toLowerCase();
      if (!['this', 'following', 'all'].includes(scope)) {
        return res.status(400).json({ error: 'scope must be this, following, or all' });
      }
      const rawInstance = req.query.instance != null ? req.query.instance : req.body.instanceUtc;
      const parsedInstance = rawInstance != null && String(rawInstance).trim() !== '' ? Number(rawInstance) : null;
      const expectedSeq = req.query.expectedSequence != null
        ? Number(req.query.expectedSequence)
        : (req.body.expectedSequence != null ? Number(req.body.expectedSequence) : null);
      const b = req.body || {};
      const now = Date.now();

      const master = existing.master_id
        ? (await db.get('SELECT * FROM events WHERE id = ? AND deleted_at IS NULL', [existing.master_id]) || existing)
        : existing;
      const targetForSeq = (scope === 'this') ? existing : master;

      // Conflict detection for concurrent edits on "following" or guarded edits
      if (expectedSeq != null && Number.isFinite(expectedSeq) && Number(targetForSeq.sequence || 0) !== expectedSeq) {
        return res.status(409).json({
          error: 'This series was modified by another session. Please refresh and try again.',
          currentSequence: Number(targetForSeq.sequence || 0),
        });
      }

      if (scope === 'this') {
        const recId = existing.master_id && existing.recurrence_id != null && Number.isFinite(Number(existing.recurrence_id))
          ? Number(existing.recurrence_id)
          : parsedInstance;
        if (recId == null || !Number.isFinite(recId)) {
          return res.status(400).json({ error: 'A valid instance timestamp is required when scope=this' });
        }

        const prevOv = await db.get(
          'SELECT * FROM events WHERE master_id = ? AND recurrence_id = ?',
          [master.id, recId]
        );
        const base = prevOv || master;
        const duration = Math.max(60_000, Number(base.end_epoch_millis) - Number(base.start_epoch_millis));
        const ovAllDay = b.isAllDay !== undefined
          ? (b.isAllDay ? 1 : 0)
          : (b.allDay !== undefined ? (b.allDay ? 1 : 0) : base.is_all_day);
        const defaultStart = prevOv ? Number(prevOv.start_epoch_millis) : recId;
        const rawStart = b.startEpochMillis != null ? b.startEpochMillis : b.startUtc;
        const rawEnd = b.endEpochMillis != null ? b.endEpochMillis : b.endUtc;
        const ovStart = rawStart != null ? Number(rawStart) : defaultStart;
        const ovEnd = rawEnd != null
          ? Number(rawEnd)
          : (prevOv && rawStart == null ? Number(prevOv.end_epoch_millis) : ovStart + duration);
        if (!Number.isFinite(ovStart) || !Number.isFinite(ovEnd)) {
          return res.status(400).json({ error: 'Valid start and end times are required' });
        }
        const safeEnd = Math.max(ovStart + (ovAllDay ? 0 : 60_000), ovEnd);
        const ovStartDate = b.startDate !== undefined ? b.startDate : (ovAllDay ? base.start_date : null);
        const ovEndDate = b.endDate !== undefined ? b.endDate : (ovAllDay ? base.end_date : null);
        const ovTz = (b.timeZoneId || b.tzid) && isValidTimeZone(b.timeZoneId || b.tzid)
          ? (b.timeZoneId || b.tzid)
          : (base.time_zone_id || 'UTC');
        const ovEndTz = b.endTimeZoneId !== undefined ? String(b.endTimeZoneId) : (base.end_time_zone_id || '');
        const ovTitle = b.title !== undefined
          ? (String(b.title).trim() || base.title)
          : (b.summary !== undefined ? (String(b.summary).trim() || base.title) : base.title);
        const ovReminder = b.reminderMinutes != null ? Number(b.reminderMinutes) : Number(base.reminder_minutes ?? 15);
        const ovStarred = b.isStarred !== undefined ? (b.isStarred ? 1 : 0) : (base.is_starred ? 1 : 0);
        const ovCompleted = b.isCompleted !== undefined ? (b.isCompleted ? 1 : 0) : (base.is_completed ? 1 : 0);
        const ovId = prevOv ? prevOv.id : crypto.randomUUID();

        if (prevOv) {
          await db.run(
            `UPDATE events SET
               title = ?, description = ?, location = ?, meeting_url = ?, event_type = ?,
               start_epoch_millis = ?, end_epoch_millis = ?, start_date = ?, end_date = ?, is_all_day = ?,
               color_key = ?, time_zone_id = ?, end_time_zone_id = ?,
               status = ?, transparency = ?, visibility = ?,
               reminder_minutes = ?, is_starred = ?, is_completed = ?,
               sequence = sequence + 1, updated_at = ?, deleted_at = NULL
             WHERE id = ?`,
            [
              ovTitle,
              b.description !== undefined ? String(b.description) : prevOv.description,
              b.location !== undefined ? String(b.location) : prevOv.location,
              b.meetingUrl !== undefined ? String(b.meetingUrl) : prevOv.meeting_url,
              b.eventType || prevOv.event_type || 'EVENT',
              ovStart, safeEnd, ovStartDate, ovEndDate, ovAllDay,
              safeColorKey(b.colorKey || b.color || prevOv.color_key),
              ovTz, ovEndTz,
              b.status || prevOv.status || 'confirmed',
              b.transparency || prevOv.transparency || 'opaque',
              b.visibility || prevOv.visibility || 'default',
              ovReminder, ovStarred, ovCompleted,
              now, ovId,
            ]
          );
        } else {
          await db.run(
            `INSERT INTO events (
               id, user_id, calendar_id, uid, master_id, recurrence_id, series_link_id,
               title, description, location, meeting_url, event_type,
               start_epoch_millis, end_epoch_millis, start_date, end_date, is_all_day, color_key,
               recurrence_rule, rrule, recurrence_interval, recurrence_days_of_week, by_month_day,
               recurrence_until_epoch_millis, until_utc, recurrence_count, exception_dates, series_parent_id,
               time_zone_id, end_time_zone_id, status, transparency, visibility,
               organizer_id, organizer_email, sequence, reminder_minutes, is_starred, is_completed,
               attachment_uri, created_at, updated_at, deleted_at
             ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'NONE', '', 1, '', '', NULL, NULL, NULL, '', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL)`,
            [
              ovId, master.user_id, master.calendar_id, master.uid || master.id, master.id, recId, master.series_link_id || null,
              ovTitle,
              b.description !== undefined ? String(b.description) : master.description,
              b.location !== undefined ? String(b.location) : master.location,
              b.meetingUrl !== undefined ? String(b.meetingUrl) : (master.meeting_url || ''),
              b.eventType || master.event_type || 'EVENT',
              ovStart, safeEnd, ovStartDate, ovEndDate, ovAllDay,
              safeColorKey(b.colorKey || b.color || master.color_key),
              master.id, ovTz, ovEndTz,
              b.status || master.status || 'confirmed',
              b.transparency || master.transparency || 'opaque',
              b.visibility || master.visibility || 'default',
              master.organizer_id, master.organizer_email,
              Number(master.sequence || 0) + 1, ovReminder, ovStarred, ovCompleted,
              master.attachment_uri || null, now, now,
            ]
          );
        }

        // Remove any conflicting exclusion date for this occurrence
        await db.run('DELETE FROM exdates WHERE event_id = ? AND instance_utc = ?', [master.id, recId]);

        if (b.alarms || b.reminderMinutes != null || !prevOv) {
          await replaceAlarms(db, ovId, b.alarms, ovReminder);
        }
        if (Array.isArray(b.attendees)) {
          await db.run('DELETE FROM attendees WHERE event_id = ?', [ovId]);
          const seen = new Set();
          for (const raw of b.attendees) {
            const email = String(typeof raw === 'string' ? raw : raw.email || '').trim().toLowerCase();
            if (!email || !email.includes('@') || seen.has(email)) continue;
            seen.add(email);
            const targetUser = await db.get('SELECT id FROM users WHERE LOWER(email) = LOWER(?)', [email]);
            await db.run(
              `INSERT INTO attendees (event_id, user_id, email, role, partstat, comment, rsvp_token)
               VALUES (?, ?, ?, ?, ?, ?, ?)`,
              [
                ovId,
                targetUser ? targetUser.id : null,
                email,
                typeof raw === 'object' && raw.role ? String(raw.role) : 'REQ-PARTICIPANT',
                typeof raw === 'object' && raw.partstat ? String(raw.partstat).toLowerCase() : 'needs-action',
                typeof raw === 'object' && raw.comment ? String(raw.comment) : '',
                crypto.randomBytes(18).toString('hex'),
              ]
            );
          }
        }

        await recordChange(db, master.calendar_id, ovId, 'upsert', now);
        const ovRow = await db.get('SELECT * FROM events WHERE id = ?', [ovId]);
        const rels = await loadEventRelations(db, [ovId, master.id]);
        return res.json({
          scope: 'this',
          masterId: master.id,
          event: serializeEvent({ ...ovRow, is_override: true, instance_start_utc: ovRow.start_epoch_millis, instance_end_utc: ovRow.end_epoch_millis }, {
            attendees: rels.attendeesByEvent.get(ovId) || rels.attendeesByEvent.get(master.id) || [],
            alarms: rels.alarmsByEvent.get(ovId) || rels.alarmsByEvent.get(master.id) || [],
            exdates: rels.exdatesByEvent.get(master.id) || [],
          }),
        });
      }

      if (scope === 'following') {
        const recId = existing.master_id && existing.recurrence_id != null && Number.isFinite(Number(existing.recurrence_id))
          ? Number(existing.recurrence_id)
          : parsedInstance;
        if (recId == null || !Number.isFinite(recId)) {
          return res.status(400).json({ error: 'A valid instance timestamp is required when scope=following' });
        }
        const result = await applySeriesSplitFollowing(db, master, recId, b, req.user);
        return res.json({
          scope: 'following',
          oldMasterId: result.oldMasterId,
          event: serializeEvent(result.newMaster),
        });
      }

      // Default scope = 'all' (always resolve to master when triggered from an override)
      const target = master;
      const nextStart = b.startEpochMillis != null ? Number(b.startEpochMillis) : Number(target.start_epoch_millis);
      const nextEnd = b.endEpochMillis != null ? Number(b.endEpochMillis) : Number(target.end_epoch_millis);
      const nextLoc = b.location !== undefined ? String(b.location) : target.location;
      const nextTitle = b.title !== undefined ? String(b.title).trim() || target.title : (b.summary !== undefined ? String(b.summary).trim() || target.title : target.title);
      const nextRruleInput = b.rrule !== undefined ? b.rrule : target.rrule;
      const parsedRule = parseRRule(nextRruleInput, {
        recurrence_rule: b.recurrenceRule !== undefined ? b.recurrenceRule : target.recurrence_rule,
        recurrence_interval: b.recurrenceInterval !== undefined ? b.recurrenceInterval : target.recurrence_interval,
        recurrence_days_of_week: b.recurrenceDaysOfWeek !== undefined ? b.recurrenceDaysOfWeek : target.recurrence_days_of_week,
        by_month_day: b.byMonthDay !== undefined ? b.byMonthDay : target.by_month_day,
        recurrence_count: b.recurrenceCount !== undefined ? b.recurrenceCount : target.recurrence_count,
        until_utc: b.untilUtc !== undefined ? b.untilUtc : target.until_utc,
      });
      const canonicalRrule = parsedRule ? buildRRuleString(parsedRule) : '';
      const untilUtc = parsedRule ? parsedRule.untilUtc : null;

      const significantChange =
        nextStart !== Number(target.start_epoch_millis) ||
        nextEnd !== Number(target.end_epoch_millis) ||
        nextLoc !== target.location ||
        (b.startDate !== undefined && b.startDate !== target.start_date);
      const ruleOrTimeChanged = significantChange || canonicalRrule !== String(target.rrule || '');
      const nextSeq = significantChange ? Number(target.sequence || 0) + 1 : Number(target.sequence || 0);

      await db.run(
        `UPDATE events SET
           title = ?, description = ?, location = ?, meeting_url = ?, event_type = ?,
           start_epoch_millis = ?, end_epoch_millis = ?, start_date = ?, end_date = ?, is_all_day = ?,
           color_key = ?, recurrence_rule = ?, rrule = ?, recurrence_interval = ?, recurrence_days_of_week = ?,
           by_month_day = ?, recurrence_until_epoch_millis = ?, until_utc = ?, recurrence_count = ?,
           time_zone_id = ?, end_time_zone_id = ?, status = ?, transparency = ?, visibility = ?,
           reminder_minutes = ?, is_starred = ?, is_completed = ?, sequence = ?, updated_at = ?
         WHERE id = ?`,
        [
          nextTitle,
          b.description !== undefined ? String(b.description) : target.description,
          nextLoc,
          b.meetingUrl !== undefined ? String(b.meetingUrl) : (target.meeting_url || ''),
          b.eventType || target.event_type,
          nextStart, nextEnd,
          b.startDate !== undefined ? b.startDate : target.start_date,
          b.endDate !== undefined ? b.endDate : target.end_date,
          b.isAllDay !== undefined ? (b.isAllDay ? 1 : 0) : target.is_all_day,
          safeColorKey(b.colorKey || b.color || target.color_key),
          parsedRule ? parsedRule.freq : 'NONE', canonicalRrule,
          parsedRule ? parsedRule.interval : 1,
          b.recurrenceDaysOfWeek !== undefined ? String(b.recurrenceDaysOfWeek) : target.recurrence_days_of_week,
          b.byMonthDay !== undefined ? String(b.byMonthDay) : target.by_month_day,
          untilUtc, untilUtc, parsedRule ? parsedRule.count : null,
          b.timeZoneId && isValidTimeZone(b.timeZoneId) ? b.timeZoneId : target.time_zone_id,
          b.endTimeZoneId !== undefined ? String(b.endTimeZoneId) : target.end_time_zone_id,
          b.status || target.status,
          b.transparency || target.transparency,
          b.visibility || target.visibility,
          b.reminderMinutes != null ? Number(b.reminderMinutes) : target.reminder_minutes,
          b.isStarred !== undefined ? (b.isStarred ? 1 : 0) : target.is_starred,
          b.isCompleted !== undefined ? (b.isCompleted ? 1 : 0) : target.is_completed,
          nextSeq, now, target.id,
        ]
      );

      let droppedOverrides = 0;
      if (ruleOrTimeChanged && !target.master_id) {
        const ovs = await db.all('SELECT id FROM events WHERE master_id = ?', [target.id]);
        for (const o of ovs) {
          await db.run('DELETE FROM alarms WHERE event_id = ?', [o.id]);
          await db.run('DELETE FROM attendees WHERE event_id = ?', [o.id]);
          await recordChange(db, target.calendar_id, o.id, 'delete', now);
        }
        const delRes = await db.run('DELETE FROM events WHERE master_id = ?', [target.id]);
        droppedOverrides = delRes.changes || 0;
      }

      if (b.alarms || b.reminderMinutes != null) {
        await replaceAlarms(db, target.id, b.alarms, b.reminderMinutes != null ? b.reminderMinutes : target.reminder_minutes);
      }

      const updated = await db.get('SELECT * FROM events WHERE id = ?', [target.id]);
      if (Array.isArray(b.attendees)) {
        await syncAttendeesAndCopies(db, updated, b.attendees, req.user, significantChange);
      } else if (significantChange) {
        const existingAtts = await db.all('SELECT * FROM attendees WHERE event_id = ?', [target.id]);
        if (existingAtts.length) {
          await syncAttendeesAndCopies(db, updated, existingAtts, req.user, true);
        }
      }

      await recordChange(db, target.calendar_id, target.id, 'upsert', now);
      const rels = await loadEventRelations(db, [target.id]);
      res.json({
        scope: 'all',
        droppedOverrides,
        event: serializeEvent(updated, {
          attendees: rels.attendeesByEvent.get(target.id) || [],
          alarms: rels.alarmsByEvent.get(target.id) || [],
          exdates: rels.exdatesByEvent.get(target.id) || [],
        }),
      });
    } catch (err) {
      res.status(400).json({ error: err.message });
    }
  });

  app.delete('/api/calendar/events/:id', authMiddleware, async (req, res) => {
    try {
      const existing = await db.get('SELECT * FROM events WHERE id = ?', [req.params.id]);
      if (!existing) return res.status(404).json({ error: 'Event not found' });
      const access = await getCalendarAccess(db, existing.calendar_id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canDelete || access.permissions.detailLevel === 'FREE_BUSY') {
        return res.status(403).json({ error: 'No delete permission on this event' });
      }
      const scope = String(req.query.scope || 'all').toLowerCase();
      if (!['this', 'following', 'all'].includes(scope)) {
        return res.status(400).json({ error: 'scope must be this, following, or all' });
      }
      const parsedInstance = req.query.instance != null && String(req.query.instance).trim() !== ''
        ? Number(req.query.instance)
        : null;
      const now = Date.now();
      const master = existing.master_id
        ? (await db.get('SELECT * FROM events WHERE id = ?', [existing.master_id]) || existing)
        : existing;

      if (scope === 'this') {
        const recId = existing.master_id && existing.recurrence_id != null && Number.isFinite(Number(existing.recurrence_id))
          ? Number(existing.recurrence_id)
          : parsedInstance;
        if (recId == null || !Number.isFinite(recId)) {
          return res.status(400).json({ error: 'A valid instance timestamp is required when scope=this' });
        }
        await db.run('INSERT OR IGNORE INTO exdates (event_id, instance_utc) VALUES (?, ?)', [master.id, recId]);
        const ovsToRemove = await db.all(
          'SELECT id FROM events WHERE (master_id = ? AND recurrence_id = ?) OR (id = ? AND master_id IS NOT NULL)',
          [master.id, recId, existing.id]
        );
        for (const o of ovsToRemove) {
          await db.run('DELETE FROM alarms WHERE event_id = ?', [o.id]);
          await db.run('DELETE FROM attendees WHERE event_id = ?', [o.id]);
          await db.run('DELETE FROM events WHERE id = ?', [o.id]);
          await recordChange(db, master.calendar_id, o.id, 'delete', now);
        }
        await db.run('UPDATE events SET updated_at = ? WHERE id = ?', [now, master.id]);
        await recordChange(db, master.calendar_id, master.id, 'upsert', now);
        return res.json({ scope: 'this', masterId: master.id, excludedInstance: recId });
      }

      if (scope === 'following') {
        const recId = existing.master_id && existing.recurrence_id != null && Number.isFinite(Number(existing.recurrence_id))
          ? Number(existing.recurrence_id)
          : parsedInstance;
        if (recId == null || !Number.isFinite(recId)) {
          return res.status(400).json({ error: 'A valid instance timestamp is required when scope=following' });
        }
        const cutUntil = computeCutUntilUtc(recId, master.time_zone_id || 'UTC', Boolean(master.is_all_day));
        const parsed = parseRRule(master.rrule, master);
        const nextRrule = parsed ? buildRRuleString({ ...parsed, count: null, untilUtc: cutUntil }) : '';
        await db.run(
          'UPDATE events SET rrule = ?, until_utc = ?, recurrence_until_epoch_millis = ?, recurrence_count = NULL, sequence = sequence + 1, updated_at = ? WHERE id = ?',
          [nextRrule, cutUntil, cutUntil, now, master.id]
        );
        const ovsToRemove = await db.all('SELECT id FROM events WHERE master_id = ? AND recurrence_id >= ?', [master.id, recId]);
        for (const o of ovsToRemove) {
          await db.run('DELETE FROM alarms WHERE event_id = ?', [o.id]);
          await db.run('DELETE FROM attendees WHERE event_id = ?', [o.id]);
          await recordChange(db, master.calendar_id, o.id, 'delete', now);
        }
        await db.run('DELETE FROM events WHERE master_id = ? AND recurrence_id >= ?', [master.id, recId]);
        await db.run('DELETE FROM exdates WHERE event_id = ? AND instance_utc >= ?', [master.id, recId]);
        await recordChange(db, master.calendar_id, master.id, 'upsert', now);
        return res.json({ scope: 'following', masterId: master.id, untilUtc: cutUntil });
      }

      // Soft delete (moves master series to Bin), drop child overrides, & propagate cancellation to attendee copies by UID
      const target = master;
      await db.run('UPDATE events SET deleted_at = ?, status = ?, updated_at = ? WHERE id = ?', [now, 'cancelled', now, target.id]);
      const ovs = await db.all('SELECT id FROM events WHERE master_id = ?', [target.id]);
      for (const o of ovs) {
        await db.run('UPDATE events SET deleted_at = ?, status = ?, updated_at = ? WHERE id = ?', [now, 'cancelled', now, o.id]);
        await recordChange(db, target.calendar_id, o.id, 'delete', now);
      }
      if (target.uid && target.organizer_id === req.user.id) {
        await db.run("UPDATE events SET status = 'cancelled', updated_at = ? WHERE uid = ? AND id != ?", [now, target.uid, target.id]);
      }
      await recordChange(db, target.calendar_id, target.id, 'delete', now);
      res.json({ deleted: true, scope: 'all', masterId: target.id });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  // ---- Invitations & RSVP ----

  app.post('/api/calendar/events/:id/rsvp', authMiddleware, async (req, res) => {
    try {
      const partstat = String(req.body.partstat || req.body.status || '').toLowerCase();
      if (!['accepted', 'declined', 'tentative', 'needs-action'].includes(partstat)) {
        return res.status(400).json({ error: 'partstat must be accepted, declined, tentative, or needs-action' });
      }
      const comment = String(req.body.comment || '').slice(0, 300);
      const ev = await db.get('SELECT * FROM events WHERE id = ?', [req.params.id]);
      if (!ev) return res.status(404).json({ error: 'Event not found' });

      const uid = ev.uid || ev.id;
      const related = await db.all('SELECT id, calendar_id FROM events WHERE uid = ?', [uid]);
      const now = Date.now();
      let updatedRows = 0;
      for (const r of related) {
        const resUpdate = await db.run(
          'UPDATE attendees SET partstat = ?, comment = ? WHERE event_id = ? AND LOWER(email) = LOWER(?)',
          [partstat, comment, r.id, req.user.email]
        );
        if (resUpdate.changes > 0) {
          updatedRows += resUpdate.changes;
          await db.run('UPDATE events SET updated_at = ? WHERE id = ?', [now, r.id]);
          await recordChange(db, r.calendar_id, r.id, 'upsert', now);
        }
      }
      if (!updatedRows) return res.status(403).json({ error: 'You are not listed as an attendee on this event' });
      res.json({ partstat, comment, updated: true });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  app.get('/rsvp/:token', async (req, res) => {
    try {
      const att = await db.get('SELECT * FROM attendees WHERE rsvp_token = ? LIMIT 1', [req.params.token]);
      if (!att) return res.status(404).send('<h1>Invitation link not found or expired.</h1>');
      const ev = await db.get('SELECT * FROM events WHERE id = ?', [att.event_id]);
      if (!ev) return res.status(404).send('<h1>Event no longer exists.</h1>');
      res.send(`<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>RSVP — ${escapeHtml(ev.title)}</title></head>
        <body style="font-family:system-ui,sans-serif;max-width:480px;margin:40px auto;padding:24px;background:#f8fafd;color:#1f1f1f;">
          <div style="background:#fff;border:1px solid #e0e3e7;border-radius:20px;padding:24px;">
            <h2 style="margin-top:0;">${escapeHtml(ev.title)}</h2>
            <p style="color:#5f6368;font-size:14px;">${new Date(ev.start_epoch_millis).toLocaleString()} – ${new Date(ev.end_epoch_millis).toLocaleTimeString()}</p>
            ${ev.location ? `<p style="font-size:14px;">Location: ${escapeHtml(ev.location)}</p>` : ''}
            <p style="font-size:13px;">Responding as <strong>${escapeHtml(att.email)}</strong> (currently <strong>${escapeHtml(att.partstat)}</strong>)</p>
            <form method="POST" action="/rsvp/${encodeURIComponent(req.params.token)}" style="display:flex;flex-direction:column;gap:10px;">
              <input name="comment" placeholder="Optional note..." value="${escapeHtml(att.comment || '')}" style="padding:10px;border-radius:10px;border:1px solid #dadce0;" />
              <div style="display:flex;gap:8px;flex-wrap:wrap;">
                <button name="partstat" value="accepted" style="flex:1;padding:10px;border-radius:999px;border:none;background:#0b57d0;color:#fff;font-weight:600;cursor:pointer;">Yes</button>
                <button name="partstat" value="tentative" style="flex:1;padding:10px;border-radius:999px;border:1px solid #dadce0;background:#fff;font-weight:600;cursor:pointer;">Maybe</button>
                <button name="partstat" value="declined" style="flex:1;padding:10px;border-radius:999px;border:1px solid #f2b8b5;background:#fff;color:#b3261e;font-weight:600;cursor:pointer;">No</button>
              </div>
            </form>
          </div>
        </body></html>`);
    } catch (err) {
      res.status(500).send(err.message);
    }
  });

  app.post('/rsvp/:token', async (req, res) => {
    try {
      const partstat = String(req.body.partstat || '').toLowerCase();
      if (!['accepted', 'declined', 'tentative'].includes(partstat)) {
        return res.status(400).send('Invalid RSVP choice.');
      }
      const comment = String(req.body.comment || '').slice(0, 300);
      const att = await db.get('SELECT * FROM attendees WHERE rsvp_token = ? LIMIT 1', [req.params.token]);
      if (!att) return res.status(404).send('Invitation link not found.');
      const ev = await db.get('SELECT uid, id FROM events WHERE id = ?', [att.event_id]);
      if (!ev) return res.status(404).send('Event not found.');
      const now = Date.now();
      const related = await db.all('SELECT id, calendar_id FROM events WHERE uid = ?', [ev.uid || ev.id]);
      for (const r of related) {
        await db.run('UPDATE attendees SET partstat = ?, comment = ? WHERE event_id = ? AND LOWER(email) = LOWER(?)', [partstat, comment, r.id, att.email]);
        await db.run('UPDATE events SET updated_at = ? WHERE id = ?', [now, r.id]);
        await recordChange(db, r.calendar_id, r.id, 'upsert', now);
      }
      res.redirect(`/rsvp/${encodeURIComponent(req.params.token)}`);
    } catch (err) {
      res.status(500).send(err.message);
    }
  });

  app.get('/api/calendar/events/:id/invite.ics', authMiddleware, async (req, res) => {
    try {
      const ev = await db.get('SELECT * FROM events WHERE id = ?', [req.params.id]);
      if (!ev) return res.status(404).send('Event not found');
      const access = await getCalendarAccess(db, ev.calendar_id, req.user);
      if (!access.calendar || !access.permissions || access.permissions.detailLevel === 'FREE_BUSY') {
        return res.status(403).send('Permission denied');
      }
      const rels = await loadEventRelations(db, [ev.id]);
      const ics = buildIcsCalendar({
        calendarName: ev.title,
        events: [ev],
        method: 'REQUEST',
        attendeesByEvent: rels.attendeesByEvent,
        exdatesByEvent: rels.exdatesByEvent,
        alarmsByEvent: rels.alarmsByEvent,
      });
      res.setHeader('Content-Type', 'text/calendar; charset=utf-8');
      res.setHeader('Content-Disposition', 'attachment; filename="invite.ics"');
      res.send(ics);
    } catch (err) {
      res.status(500).send(err.message);
    }
  });

  // ---- Free/Busy & Find-a-Time ----

  app.post('/api/calendar/freebusy', authMiddleware, async (req, res) => {
    try {
      const emails = Array.isArray(req.body.users) ? req.body.users : [req.user.email];
      const fromUtc = Number(req.body.from || Date.now());
      const toUtc = Number(req.body.to || fromUtc + 7 * 86_400_000);
      const calendars = {};
      for (const raw of emails) {
        const em = String(raw || '').trim().toLowerCase();
        if (!em) continue;
        const user = await db.get('SELECT * FROM users WHERE LOWER(email) = LOWER(?)', [em]);
        if (!user) { calendars[em] = { busy: [] }; continue; }
        const busy = await computeBusyIntervalsForUser(db, user, fromUtc, toUtc);
        calendars[em] = { busy: busy.map(([startUtc, endUtc]) => ({ startUtc, endUtc })) };
      }
      res.json({ fromUtc, toUtc, calendars });
    } catch (err) {
      res.status(400).json({ error: err.message });
    }
  });

  app.get('/api/calendar/suggest', authMiddleware, async (req, res) => {
    try {
      const rawUsers = req.query.users ? String(req.query.users).split(',') : [req.user.email];
      const emails = Array.from(new Set([req.user.email, ...rawUsers.map((s) => s.trim().toLowerCase()).filter(Boolean)]));
      const duration = Math.max(15, Number(req.query.duration || 30));
      const fromUtc = Number(req.query.from || Date.now());
      const toUtc = Number(req.query.to || fromUtc + 7 * 86_400_000);
      const slots = await suggestMeetingSlots(db, emails, duration, fromUtc, toUtc, 8);
      res.json({ durationMinutes: duration, slots });
    } catch (err) {
      res.status(400).json({ error: err.message });
    }
  });

  // ---- Cursor Change Feed & Idempotent Mutations ----

  app.get('/api/calendar/changes', authMiddleware, async (req, res) => {
    try {
      const cursor = Math.max(0, Number(req.query.cursor || 0));
      const accessible = await listAccessibleCalendars(req.user);
      if (!accessible.length) return res.json({ cursor, changes: [] });
      const calIds = accessible.map((c) => c.id);
      const ph = calIds.map(() => '?').join(',');
      const rows = await db.all(
        `SELECT * FROM changes WHERE calendar_id IN (${ph}) AND seq > ? ORDER BY seq ASC LIMIT 500`,
        [...calIds, cursor]
      );
      const nextCursor = rows.length ? rows[rows.length - 1].seq : cursor;
      res.json({ cursor: nextCursor, changes: rows });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  app.post('/api/calendar/mutations', authMiddleware, async (req, res) => {
    try {
      const key = String(req.body.idempotencyKey || '').trim();
      if (!key) return res.status(400).json({ error: 'idempotencyKey is required' });
      const cached = await db.get(
        'SELECT response_json FROM idempotency_keys WHERE user_id = ? AND key = ?',
        [req.user.id, key]
      );
      if (cached) {
        return res.json({ deduplicated: true, ...JSON.parse(cached.response_json) });
      }
      const action = String(req.body.action || '');
      const payload = req.body.payload || {};
      const now = Date.now();
      let result = { applied: true, action };
      if (action === 'toggle_completed' && payload.eventId) {
        const ev = await db.get('SELECT * FROM events WHERE id = ?', [payload.eventId]);
        if (ev) {
          const access = await getCalendarAccess(db, ev.calendar_id, req.user);
          if (access.permissions && access.permissions.canEdit) {
            await db.run('UPDATE events SET is_completed = ?, updated_at = ? WHERE id = ?', [payload.isCompleted ? 1 : 0, now, ev.id]);
            await recordChange(db, ev.calendar_id, ev.id, 'upsert', now);
          }
        }
      }
      await db.run(
        'INSERT OR REPLACE INTO idempotency_keys (key, user_id, response_json, created_at) VALUES (?, ?, ?, ?)',
        [key, req.user.id, JSON.stringify(result), now]
      );
      res.json({ deduplicated: false, ...result });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  // Blueprint aliases for import/export
  async function handleExportIcs(req, res, forcedCalendarId = '') {
    try {
      const requestedCalId = forcedCalendarId || (req.query.calendarId ? String(req.query.calendarId).trim() : '');
      const accessible = await listAccessibleCalendars(req.user);
      const exportable = [];
      const freeBusyCalIds = new Set();
      const calendarNameMap = new Map();
      for (const cal of accessible) {
        if (requestedCalId && cal.id !== requestedCalId) continue;
        const perms = resolveSharePermissions(cal.share_role || 'OWNER', cal.permissions_json);
        if (cal.user_id !== req.user.id && !perms.canExport) continue;
        exportable.push(cal);
        calendarNameMap.set(cal.id, cal.name);
        if (cal.user_id !== req.user.id && perms.detailLevel === 'FREE_BUSY') freeBusyCalIds.add(cal.id);
      }
      if (requestedCalId && !exportable.length) {
        return res.status(403).json({ error: 'Calendar not found or export permission denied.' });
      }
      let events = [];
      if (exportable.length) {
        const ids = exportable.map((c) => c.id);
        const ph = ids.map(() => '?').join(',');
        events = await db.all(`SELECT * FROM events WHERE calendar_id IN (${ph}) AND deleted_at IS NULL ORDER BY start_epoch_millis ASC`, ids);
      }
      const rels = await loadEventRelations(db, events.map((e) => e.id));
      const calLabel = requestedCalId && exportable[0] ? exportable[0].name : `${req.user.name || req.user.email} — All Calendars`;
      const safeFileBase = (requestedCalId && exportable[0] ? exportable[0].name : 'chronoself-all-calendars')
        .replace(/[^A-Za-z0-9_-]+/g, '_').replace(/^_+|_+$/g, '').slice(0, 48) || 'chronoself-calendars';
      const ics = buildIcsCalendar({
        calendarName: calLabel,
        events,
        calendarNameMap,
        freeBusyCalIds,
        includeCalendarMeta: !requestedCalId,
        attendeesByEvent: rels.attendeesByEvent,
        exdatesByEvent: rels.exdatesByEvent,
        alarmsByEvent: rels.alarmsByEvent,
      });
      res.setHeader('Content-Type', 'text/calendar; charset=utf-8');
      res.setHeader('Content-Disposition', `attachment; filename="${safeFileBase}.ics"`);
      res.send(ics);
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  }

  async function handleImportIcs(req, res) {
    try {
      const hasUrlField = req.body.url !== undefined && String(req.body.url || '').trim() !== '';
      const mode = req.body.mode === 'url' || (!req.body.mode && hasUrlField) ? 'url' : 'content';
      const requestedTarget = String(req.body.targetCalendarId || req.body.calendarId || '__new__').trim();
      const requestedName = String(req.body.newCalendarName || req.body.calendarName || '').trim().slice(0, 60);
      const requestedColor = safeColorKey(req.body.colorKey || 'peacock');
      const saveFeed = Boolean(req.body.saveFeed);
      const basicAuth = mode === 'url' ? extractBasicAuthFromBody(req.body) : null;
      let rawIcs = '';
      let finalFeedUrl = null;
      if (mode === 'url') {
        const fetched = await fetchExternalIcs(req.body.url, { basicAuth });
        rawIcs = fetched.body;
        finalFeedUrl = fetched.finalUrl;
      } else {
        rawIcs = String(req.body.content !== undefined ? req.body.content : (req.body.icsContent || ''));
        if (!rawIcs.trim()) return res.status(400).json({ error: 'Please select an .ics file to import.' });
      }
      const parsed = parseIcs(rawIcs);
      if (!parsed.events.length) return res.status(400).json({ error: 'No events (VEVENT entries) were found in this calendar feed.' });
      const now = Date.now();
      let targetCal = null;
      if (requestedTarget && requestedTarget !== '__new__') {
        const access = await getCalendarAccess(db, requestedTarget, req.user);
        if (!access.calendar || !access.permissions || !access.permissions.canCreate || access.permissions.detailLevel === 'FREE_BUSY') {
          return res.status(403).json({ error: 'You do not have permission to import events into the selected calendar.' });
        }
        targetCal = access.calendar;
      } else {
        const calId = crypto.randomUUID();
        const calName = requestedName || parsed.calendarName || (mode === 'url' ? 'External Feed' : 'Imported Calendar');
        await db.run(
          `INSERT INTO calendars (id, user_id, name, color_key, tzid, kind, source_url, is_default, visible_default, updated_at)
           VALUES (?, ?, ?, ?, 'UTC', ?, ?, 0, 1, ?)`,
          [calId, req.user.id, calName, requestedColor, mode === 'url' ? 'subscribed' : 'secondary', finalFeedUrl, now]
        );
        targetCal = await db.get('SELECT * FROM calendars WHERE id = ?', [calId]);
        await recordChange(db, calId, null, 'calendar_upsert', now);
      }
      const counts = await upsertImportedEvents({ user: req.user, calendarId: targetCal.id, colorKey: targetCal.color_key || requestedColor, parsedEvents: parsed.events });
      let feed = null;
      if (mode === 'url' && saveFeed && finalFeedUrl) {
        const feedId = crypto.randomUUID();
        const feedName = requestedName || parsed.calendarName || targetCal.name;
        const authCols = buildFeedAuthColumns(basicAuth);
        await db.run(
          `INSERT INTO external_feeds (id, user_id, calendar_id, name, url, auth_type, auth_username, auth_password_enc, last_synced_at, last_event_count, last_error, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?)`,
          [feedId, req.user.id, targetCal.id, feedName, finalFeedUrl, authCols.authType, authCols.authUsername, authCols.authPasswordEnc, now, parsed.events.length, now]
        );
        feed = serializeFeed({
          id: feedId,
          calendar_id: targetCal.id,
          name: feedName,
          url: finalFeedUrl,
          auth_type: authCols.authType,
          auth_username: authCols.authUsername,
          auth_password_enc: authCols.authPasswordEnc,
          last_synced_at: now,
          last_event_count: parsed.events.length,
          last_error: null,
        }, targetCal.name);
      }
      res.status(201).json({
        importedCount: counts.importedCount,
        updatedCount: counts.updatedCount,
        totalFound: parsed.events.length,
        feedName: parsed.calendarName || null,
        calendar: { id: targetCal.id, name: targetCal.name, colorKey: targetCal.color_key },
        feed,
      });
    } catch (err) {
      res.status(400).json({ error: err.message || 'Failed to import calendar feed.' });
    }
  }

  app.get('/api/calendar/export/all.ics', authMiddleware, (req, res) => handleExportIcs(req, res));
  app.get('/api/calendar/:id.ics', authMiddleware, (req, res) => handleExportIcs(req, res, req.params.id));
  app.post('/api/calendar/import', authMiddleware, handleImportIcs);
  app.get('/api/v1/export/all.ics', authMiddleware, (req, res) => handleExportIcs(req, res));
  app.post('/api/v1/import/ics', authMiddleware, handleImportIcs);

  // ---- External Feeds ----
  app.get('/api/v1/feeds', authMiddleware, async (req, res) => {
    try {
      const rows = await db.all(
        `SELECT f.id, f.calendar_id, f.name, f.url, f.auth_type, f.auth_username, f.auth_password_enc,
                f.last_synced_at, f.last_event_count, f.last_error, f.created_at,
                c.name AS calendar_name
         FROM external_feeds f
         LEFT JOIN calendars c ON c.id = f.calendar_id
         WHERE f.user_id = ? ORDER BY f.created_at DESC`,
        [req.user.id]
      );
      res.json({
        feeds: rows.map((r) => serializeFeed(r, r.calendar_name)),
      });
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  app.patch('/api/v1/feeds/:id', authMiddleware, async (req, res) => {
    try {
      const feed = await db.get('SELECT * FROM external_feeds WHERE id = ? AND user_id = ?', [req.params.id, req.user.id]);
      if (!feed) return res.status(404).json({ error: 'Feed subscription not found.' });

      const nextName = req.body.name !== undefined
        ? (String(req.body.name || '').trim().slice(0, 60) || feed.name)
        : feed.name;
      const clearAuth = Boolean(req.body.clearAuth);
      const hasAuthUpdate = clearAuth || req.body.basicAuth !== undefined || req.body.authUsername !== undefined || req.body.authPassword !== undefined;

      let nextAuthCols = {
        authType: feed.auth_type || null,
        authUsername: feed.auth_username || null,
        authPasswordEnc: feed.auth_password_enc || null,
      };
      let authToVerify = null;

      if (clearAuth) {
        nextAuthCols = { authType: null, authUsername: null, authPasswordEnc: null };
      } else if (hasAuthUpdate) {
        const rawInput = (req.body.basicAuth && typeof req.body.basicAuth === 'object')
          ? req.body.basicAuth
          : { username: req.body.authUsername, password: req.body.authPassword };
        const suppliedUser = rawInput.username !== undefined ? String(rawInput.username || '').trim() : '';
        const suppliedPass = rawInput.password !== undefined ? String(rawInput.password || '') : '';
        if (!suppliedUser && !suppliedPass) {
          return res.status(400).json({ error: 'Provide a username and password, or choose Clear Auth.' });
        }
        let effectivePass = suppliedPass;
        if (!effectivePass && feed.auth_type === 'basic' && feed.auth_password_enc) {
          effectivePass = loadFeedBasicAuth(feed).password;
        }
        const effectiveAuth = normalizeBasicAuth({
          username: suppliedUser || feed.auth_username || '',
          password: effectivePass,
        });
        authToVerify = effectiveAuth;
        nextAuthCols = buildFeedAuthColumns(effectiveAuth);
      }

      if (authToVerify && req.body.verify !== false) {
        await fetchExternalIcs(feed.url, { basicAuth: authToVerify });
      }

      await db.run(
        `UPDATE external_feeds
         SET name = ?, auth_type = ?, auth_username = ?, auth_password_enc = ?, last_error = NULL
         WHERE id = ? AND user_id = ?`,
        [nextName, nextAuthCols.authType, nextAuthCols.authUsername, nextAuthCols.authPasswordEnc, feed.id, req.user.id]
      );
      const updated = await db.get(
        `SELECT f.id, f.calendar_id, f.name, f.url, f.auth_type, f.auth_username, f.auth_password_enc,
                f.last_synced_at, f.last_event_count, f.last_error, f.created_at,
                c.name AS calendar_name
         FROM external_feeds f
         LEFT JOIN calendars c ON c.id = f.calendar_id
         WHERE f.id = ? AND f.user_id = ?`,
        [feed.id, req.user.id]
      );
      res.json({ feed: serializeFeed(updated, updated.calendar_name), verified: Boolean(authToVerify && req.body.verify !== false) });
    } catch (err) {
      res.status(400).json({ error: err.message || 'Failed to update feed settings.' });
    }
  });

  app.post('/api/v1/feeds/:id/refresh', authMiddleware, async (req, res) => {
    try {
      const feed = await db.get('SELECT * FROM external_feeds WHERE id = ? AND user_id = ?', [req.params.id, req.user.id]);
      if (!feed) return res.status(404).json({ error: 'Feed subscription not found.' });
      const access = await getCalendarAccess(db, feed.calendar_id, req.user);
      if (!access.calendar || access.calendar.deleted_at != null || !access.permissions || !access.permissions.canCreate) {
        return res.status(403).json({ error: 'Target calendar is no longer writable or was deleted.' });
      }
      const basicAuth = loadFeedBasicAuth(feed);
      const fetched = await fetchExternalIcs(feed.url, { basicAuth });
      const parsed = parseIcs(fetched.body);
      const counts = await upsertImportedEvents({ user: req.user, calendarId: access.calendar.id, colorKey: access.calendar.color_key || 'peacock', parsedEvents: parsed.events });
      const now = Date.now();
      await db.run('UPDATE external_feeds SET last_synced_at = ?, last_event_count = ?, last_error = NULL WHERE id = ? AND user_id = ?', [now, parsed.events.length, feed.id, req.user.id]);
      res.json({ importedCount: counts.importedCount, updatedCount: counts.updatedCount, totalFound: parsed.events.length, lastSyncedAt: now });
    } catch (err) {
      try { await db.run('UPDATE external_feeds SET last_error = ? WHERE id = ? AND user_id = ?', [String(err.message || 'Refresh failed').slice(0, 200), req.params.id, req.user.id]); } catch {}
      res.status(400).json({ error: err.message || 'Failed to refresh feed.' });
    }
  });

  app.delete('/api/v1/feeds/:id', authMiddleware, async (req, res) => {
    try {
      const result = await db.run('DELETE FROM external_feeds WHERE id = ? AND user_id = ?', [req.params.id, req.user.id]);
      if (!result.changes) return res.status(404).json({ error: 'Feed subscription not found.' });
      res.json({ deleted: true });
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  // ===================== Shares & Multi-Link Public Sharing =====================

  app.get('/api/v1/calendars/:id/shares', authMiddleware, async (req, res) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) {
        return res.status(403).json({ error: 'Calendar not found or manage permission required' });
      }
      res.json(await getShareBundle(access.calendar.id));
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  app.post('/api/v1/calendars/:id/shares', authMiddleware, async (req, res) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) {
        return res.status(403).json({ error: 'Manage permission required to share this calendar' });
      }
      const email = String(req.body.email || '').trim().toLowerCase();
      if (!email || !email.includes('@')) return res.status(400).json({ error: 'Valid recipient email required' });
      if (email === req.user.email.toLowerCase()) return res.status(400).json({ error: 'Cannot share calendar with yourself' });
      const permissions = resolveSharePermissions(req.body.role, req.body.permissions);
      const role = deriveRoleFromPermissions(permissions, req.body.role);
      const now = Date.now();
      await db.run(
        `INSERT INTO calendar_shares (id, calendar_id, owner_user_id, shared_with_email, role, permissions_json, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(calendar_id, shared_with_email) DO UPDATE SET role = excluded.role, permissions_json = excluded.permissions_json`,
        [crypto.randomUUID(), access.calendar.id, access.calendar.user_id, email, role, JSON.stringify(permissions), now]
      );
      await db.run('UPDATE calendars SET updated_at = ? WHERE id = ?', [now, access.calendar.id]);
      res.json(await getShareBundle(access.calendar.id));
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  app.patch('/api/v1/calendars/:id/shares/:shareId', authMiddleware, async (req, res) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) return res.status(403).json({ error: 'Manage permission required' });
      const existing = await db.get('SELECT * FROM calendar_shares WHERE id = ? AND calendar_id = ?', [req.params.shareId, access.calendar.id]);
      if (!existing) return res.status(404).json({ error: 'Share entry not found' });
      const baseRole = req.body.role || existing.role;
      const basePerms = req.body.permissions || (req.body.role ? null : existing.permissions_json);
      const permissions = resolveSharePermissions(baseRole, basePerms);
      const role = deriveRoleFromPermissions(permissions, baseRole);
      await db.run('UPDATE calendar_shares SET role = ?, permissions_json = ? WHERE id = ? AND calendar_id = ?', [role, JSON.stringify(permissions), req.params.shareId, access.calendar.id]);
      await db.run('UPDATE calendars SET updated_at = ? WHERE id = ?', [Date.now(), access.calendar.id]);
      res.json(await getShareBundle(access.calendar.id));
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  app.delete('/api/v1/calendars/:id/shares/:shareId', authMiddleware, async (req, res) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) return res.status(403).json({ error: 'Manage permission required' });
      await db.run('DELETE FROM calendar_shares WHERE id = ? AND calendar_id = ?', [req.params.shareId, access.calendar.id]);
      await db.run('UPDATE calendars SET updated_at = ? WHERE id = ?', [Date.now(), access.calendar.id]);
      res.json(await getShareBundle(access.calendar.id));
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  app.post('/api/v1/calendars/:id/links', authMiddleware, async (req, res) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) return res.status(403).json({ error: 'Manage permission required' });
      const now = Date.now();
      const slug = crypto.randomBytes(8).toString('hex');
      const label = String(req.body.label || 'Share link').trim().slice(0, 60) || 'Share link';
      const detailLevel = req.body.detailLevel === 'FREE_BUSY' ? 'FREE_BUSY' : 'FULL';
      const allowIcs = req.body.allowIcs !== undefined ? Boolean(req.body.allowIcs) : detailLevel === 'FULL';
      const allowCreate = detailLevel === 'FREE_BUSY' ? false : Boolean(req.body.allowCreate);
      const allowEdit = detailLevel === 'FREE_BUSY' ? false : Boolean(req.body.allowEdit);
      const allowDelete = detailLevel === 'FREE_BUSY' ? false : Boolean(req.body.allowDelete);
      const isActive = req.body.isActive !== undefined ? Boolean(req.body.isActive) : true;
      const expiresAt = req.body.expiresAt != null ? Number(req.body.expiresAt) : (req.body.expiresInDays != null && Number(req.body.expiresInDays) > 0 ? now + Number(req.body.expiresInDays) * 86_400_000 : null);
      await db.run(
        `INSERT INTO calendar_share_links (id, calendar_id, label, slug, detail_level, allow_ics, allow_create, allow_edit, allow_delete, is_active, expires_at, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        [crypto.randomUUID(), access.calendar.id, label, slug, detailLevel, allowIcs ? 1 : 0, allowCreate ? 1 : 0, allowEdit ? 1 : 0, allowDelete ? 1 : 0, isActive ? 1 : 0, expiresAt, now, now]
      );
      await syncPrimaryPublicSlug(access.calendar.id);
      res.status(201).json(await getShareBundle(access.calendar.id));
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  app.patch('/api/v1/calendars/:id/links/:linkId', authMiddleware, async (req, res) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) return res.status(403).json({ error: 'Manage permission required' });
      const existing = await db.get('SELECT * FROM calendar_share_links WHERE id = ? AND calendar_id = ?', [req.params.linkId, access.calendar.id]);
      if (!existing) return res.status(404).json({ error: 'Share link not found' });
      const label = req.body.label !== undefined ? String(req.body.label).trim().slice(0, 60) || existing.label : existing.label;
      const detailLevel = (req.body.detailLevel === 'FREE_BUSY' || req.body.detailLevel === 'FULL') ? req.body.detailLevel : existing.detail_level;
      const allowIcs = req.body.allowIcs !== undefined ? (req.body.allowIcs ? 1 : 0) : existing.allow_ics;
      const allowCreate = detailLevel === 'FREE_BUSY' ? 0 : (req.body.allowCreate !== undefined ? (req.body.allowCreate ? 1 : 0) : existing.allow_create);
      const allowEdit = detailLevel === 'FREE_BUSY' ? 0 : (req.body.allowEdit !== undefined ? (req.body.allowEdit ? 1 : 0) : existing.allow_edit);
      const allowDelete = detailLevel === 'FREE_BUSY' ? 0 : (req.body.allowDelete !== undefined ? (req.body.allowDelete ? 1 : 0) : existing.allow_delete);
      const isActive = req.body.isActive !== undefined ? (req.body.isActive ? 1 : 0) : existing.is_active;
      const now = Date.now();
      let expiresAt = existing.expires_at;
      if (req.body.clearExpiry) expiresAt = null;
      else if (req.body.expiresAt !== undefined) expiresAt = req.body.expiresAt == null ? null : Number(req.body.expiresAt);
      else if (req.body.expiresInDays !== undefined) expiresAt = Number(req.body.expiresInDays) > 0 ? now + Number(req.body.expiresInDays) * 86_400_000 : null;
      await db.run(
        `UPDATE calendar_share_links SET label = ?, detail_level = ?, allow_ics = ?, allow_create = ?, allow_edit = ?, allow_delete = ?, is_active = ?, expires_at = ?, updated_at = ?
         WHERE id = ? AND calendar_id = ?`,
        [label, detailLevel, allowIcs, allowCreate, allowEdit, allowDelete, isActive, expiresAt, now, req.params.linkId, access.calendar.id]
      );
      await syncPrimaryPublicSlug(access.calendar.id);
      res.json(await getShareBundle(access.calendar.id));
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  app.post('/api/v1/calendars/:id/links/:linkId/regenerate', authMiddleware, async (req, res) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) return res.status(403).json({ error: 'Manage permission required' });
      await db.run('UPDATE calendar_share_links SET slug = ?, updated_at = ? WHERE id = ? AND calendar_id = ?', [crypto.randomBytes(8).toString('hex'), Date.now(), req.params.linkId, access.calendar.id]);
      await syncPrimaryPublicSlug(access.calendar.id);
      res.json(await getShareBundle(access.calendar.id));
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  app.delete('/api/v1/calendars/:id/links/:linkId', authMiddleware, async (req, res) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) return res.status(403).json({ error: 'Manage permission required' });
      await db.run('DELETE FROM calendar_share_links WHERE id = ? AND calendar_id = ?', [req.params.linkId, access.calendar.id]);
      await syncPrimaryPublicSlug(access.calendar.id);
      res.json(await getShareBundle(access.calendar.id));
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  app.post('/api/v1/calendars/:id/public-link', authMiddleware, async (req, res) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) return res.status(403).json({ error: 'Manage permission required' });
      const now = Date.now();
      if (!req.body.enabled) {
        await db.run('DELETE FROM calendar_share_links WHERE calendar_id = ?', [access.calendar.id]);
        await db.run('UPDATE calendars SET public_slug = NULL, updated_at = ? WHERE id = ?', [now, access.calendar.id]);
        return res.json({ publicSlug: null });
      }
      const existing = await db.get('SELECT * FROM calendar_share_links WHERE calendar_id = ? ORDER BY created_at ASC LIMIT 1', [access.calendar.id]);
      if (existing) {
        const slug = req.body.regenerate ? crypto.randomBytes(8).toString('hex') : existing.slug;
        await db.run('UPDATE calendar_share_links SET slug = ?, is_active = 1, updated_at = ? WHERE id = ?', [slug, now, existing.id]);
      } else {
        await db.run(
          `INSERT INTO calendar_share_links (id, calendar_id, label, slug, detail_level, allow_ics, allow_create, allow_edit, allow_delete, is_active, created_at, updated_at)
           VALUES (?, ?, 'Public read-only link', ?, 'FULL', 1, 0, 0, 0, 1, ?, ?)`,
          [crypto.randomUUID(), access.calendar.id, crypto.randomBytes(8).toString('hex'), now, now]
        );
      }
      res.json({ publicSlug: await syncPrimaryPublicSlug(access.calendar.id) });
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  app.post('/api/v1/events/purge', authMiddleware, async (req, res) => {
    try {
      const ids = Array.isArray(req.body.ids) ? req.body.ids : [];
      let purged = 0;
      for (const id of ids) {
        const ev = await db.get('SELECT id, user_id, calendar_id FROM events WHERE id = ?', [id]);
        if (!ev) continue;
        if (ev.user_id === req.user.id) {
          await db.run('DELETE FROM events WHERE id = ?', [id]);
          await db.run('DELETE FROM attendees WHERE event_id = ?', [id]);
          await db.run('DELETE FROM alarms WHERE event_id = ?', [id]);
          await db.run('DELETE FROM exdates WHERE event_id = ?', [id]);
          await recordChange(db, ev.calendar_id, id, 'purge', Date.now());
          purged++;
        } else {
          const access = await getCalendarAccess(db, ev.calendar_id, req.user);
          if (access.permissions && access.permissions.canDelete) {
            await db.run('DELETE FROM events WHERE id = ?', [id]);
            await recordChange(db, ev.calendar_id, id, 'purge', Date.now());
            purged++;
          }
        }
      }
      res.json({ purged });
    } catch (err) { res.status(500).json({ error: err.message }); }
  });

  // ===================== Public Share Link Views =====================

  app.get('/public/:slug.ics', async (req, res) => {
    try {
      const resolved = await resolvePublicLink(req.params.slug);
      if (resolved.errorStatus) return res.status(resolved.errorStatus).send(resolved.errorMessage);
      const { calendar: cal, link } = resolved;
      if (!link.allowIcs) return res.status(403).send('iCal (.ics) feed is disabled for this share link.');
      const events = await db.all('SELECT * FROM events WHERE calendar_id = ? AND deleted_at IS NULL ORDER BY start_epoch_millis ASC', [cal.id]);
      const ics = buildIcsCalendar({ calendarName: cal.name, events, defaultFreeBusy: link.detailLevel === 'FREE_BUSY' });
      res.setHeader('Content-Type', 'text/calendar; charset=utf-8');
      res.send(ics);
    } catch (err) { res.status(500).send(err.message); }
  });

  app.get('/public/:slug', async (req, res) => {
    try {
      const resolved = await resolvePublicLink(req.params.slug);
      if (resolved.errorStatus) return res.status(resolved.errorStatus).send(`<h1>${escapeHtml(resolved.errorMessage)}</h1>`);
      const { calendar: cal, link } = resolved;
      const isFreeBusy = link.detailLevel === 'FREE_BUSY';
      const events = await db.all('SELECT * FROM events WHERE calendar_id = ? AND deleted_at IS NULL ORDER BY start_epoch_millis ASC', [cal.id]);
      const itemsHtml = events.map((e) => {
        const displayTitle = isFreeBusy ? 'Busy' : e.title;
        return `<div style="padding:12px 14px;margin-bottom:8px;border-radius:12px;background:#edf2fa;border-left:4px solid #0b57d0;">
          <div style="font-weight:600;">${escapeHtml(displayTitle)}</div>
          <div style="font-size:12px;color:#5f6368;">${new Date(e.start_epoch_millis).toLocaleString()} – ${new Date(e.end_epoch_millis).toLocaleTimeString()}</div>
          ${!isFreeBusy && e.location ? `<div style="font-size:12px;color:#444;">${escapeHtml(e.location)}</div>` : ''}
        </div>`;
      }).join('');
      res.send(`<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${escapeHtml(cal.name)} — ChronoSelf</title></head>
        <body style="font-family:system-ui,sans-serif;max-width:740px;margin:24px auto;padding:0 16px;background:#f8fafd;color:#1f1f1f;">
          <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:14px;">
            <h1 style="margin:0;font-size:22px;">${escapeHtml(cal.name)}</h1>
            ${link.allowIcs ? `<a href="/public/${encodeURIComponent(req.params.slug)}.ics" style="padding:8px 14px;border-radius:999px;background:#0b57d0;color:#fff;text-decoration:none;font-size:13px;font-weight:600;">Subscribe .ICS</a>` : ''}
          </div>
          ${itemsHtml || '<p style="color:#5f6368;">No scheduled events.</p>'}
        </body></html>`);
    } catch (err) { res.status(500).send(err.message); }
  });

  // ===================== Legacy Delta Sync (/api/v1/sync) =====================

  app.post('/api/v1/sync', authMiddleware, async (req, res) => {
    try {
      const userId = req.user.id;
      const since = Number(req.body.since || 0);
      const incomingCalendars = Array.isArray(req.body.calendars) ? req.body.calendars : [];
      const incomingEvents = Array.isArray(req.body.events) ? req.body.events : [];
      const serverTime = Date.now();

      await db.exec('BEGIN');
      try {
        for (const cal of incomingCalendars) {
          const access = await getCalendarAccess(db, cal.id, req.user);
          if (access.calendar && (!access.permissions || !access.permissions.canManageShares)) continue;
          const ownerId = access.calendar ? access.calendar.user_id : userId;
          if (!access.calendar || Number(cal.updatedAt) >= Number(access.calendar.updated_at)) {
            await db.run(
              `INSERT INTO calendars (id, user_id, name, color_key, tzid, kind, source_url, is_default, visible_default, public_slug, updated_at, deleted_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?)
               ON CONFLICT(id) DO UPDATE SET
                 name = excluded.name, color_key = excluded.color_key, is_default = excluded.is_default,
                 updated_at = excluded.updated_at, deleted_at = excluded.deleted_at`,
              [
                cal.id, ownerId, cal.name, safeColorKey(cal.colorKey || 'peacock'),
                isValidTimeZone(cal.tzid) ? cal.tzid : 'UTC', cal.kind || (cal.isDefault ? 'primary' : 'secondary'), cal.sourceUrl || null,
                cal.isDefault ? 1 : 0, access.calendar ? access.calendar.public_slug : null,
                Number(cal.updatedAt || serverTime), cal.deletedAt || null,
              ]
            );
            await recordChange(db, cal.id, null, 'calendar_upsert', serverTime);
          }
        }

        for (const ev of incomingEvents) {
          const access = await getCalendarAccess(db, ev.calendarId, req.user);
          const existing = await db.get('SELECT updated_at, user_id, deleted_at FROM events WHERE id = ?', [ev.id]);
          if (access.calendar && access.permissions) {
            const isDeleteOp = ev.deletedAt != null && (!existing || existing.deleted_at == null);
            const allowed = isDeleteOp ? access.permissions.canDelete : (!existing ? access.permissions.canCreate : access.permissions.canEdit);
            if (!allowed) continue;
          } else if (access.calendar && !access.permissions) {
            continue;
          }
          const ownerId = existing ? existing.user_id : userId;
          if (!existing || Number(ev.updatedAt) >= Number(existing.updated_at)) {
            const parsedRule = (() => {
              try {
                return parseRRule(ev.rrule, {
                  recurrence_rule: ev.recurrenceRule,
                  recurrence_interval: ev.recurrenceInterval,
                  recurrence_days_of_week: ev.recurrenceDaysOfWeek,
                  by_month_day: ev.byMonthDay,
                  recurrence_count: ev.recurrenceCount,
                  until_utc: ev.untilUtc != null ? ev.untilUtc : ev.recurrenceUntilEpochMillis,
                });
              } catch { return null; }
            })();
            const rruleStr = parsedRule ? buildRRuleString(parsedRule) : '';
            const untilUtc = parsedRule ? parsedRule.untilUtc : null;
            await db.run(
              `INSERT INTO events (
                 id, user_id, calendar_id, uid, master_id, recurrence_id, series_link_id,
                 title, description, location, meeting_url, event_type,
                 start_epoch_millis, end_epoch_millis, start_date, end_date, is_all_day, color_key,
                 recurrence_rule, rrule, recurrence_interval, recurrence_days_of_week, by_month_day,
                 recurrence_until_epoch_millis, until_utc, recurrence_count, exception_dates, series_parent_id,
                 time_zone_id, end_time_zone_id, status, transparency, visibility,
                 organizer_id, organizer_email, sequence, reminder_minutes, is_starred, is_completed,
                 attachment_uri, created_at, updated_at, deleted_at
               ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT(id) DO UPDATE SET
                 calendar_id = excluded.calendar_id, title = excluded.title, description = excluded.description,
                 location = excluded.location, meeting_url = excluded.meeting_url, event_type = excluded.event_type,
                 start_epoch_millis = excluded.start_epoch_millis, end_epoch_millis = excluded.end_epoch_millis,
                 start_date = excluded.start_date, end_date = excluded.end_date, is_all_day = excluded.is_all_day,
                 color_key = excluded.color_key, recurrence_rule = excluded.recurrence_rule, rrule = excluded.rrule,
                 recurrence_interval = excluded.recurrence_interval, recurrence_days_of_week = excluded.recurrence_days_of_week,
                 by_month_day = excluded.by_month_day, recurrence_until_epoch_millis = excluded.recurrence_until_epoch_millis,
                 until_utc = excluded.until_utc, recurrence_count = excluded.recurrence_count, exception_dates = excluded.exception_dates,
                 series_parent_id = excluded.series_parent_id, series_link_id = excluded.series_link_id,
                 master_id = excluded.master_id, recurrence_id = excluded.recurrence_id,
                 time_zone_id = excluded.time_zone_id, end_time_zone_id = excluded.end_time_zone_id,
                 status = excluded.status, transparency = excluded.transparency, visibility = excluded.visibility,
                 sequence = excluded.sequence, reminder_minutes = excluded.reminder_minutes,
                 is_starred = excluded.is_starred, is_completed = excluded.is_completed,
                 attachment_uri = excluded.attachment_uri, updated_at = excluded.updated_at, deleted_at = excluded.deleted_at`,
              [
                ev.id, ownerId, ev.calendarId, ev.uid || ev.id, ev.masterId || null, ev.recurrenceId || null, ev.seriesLinkId || null,
                ev.title, ev.description || '', ev.location || '', ev.meetingUrl || '', ev.eventType || 'EVENT',
                Number(ev.startEpochMillis), Number(ev.endEpochMillis), ev.startDate || null, ev.endDate || null, ev.isAllDay ? 1 : 0, safeColorKey(ev.colorKey || 'peacock'),
                ev.recurrenceRule || 'NONE', rruleStr, Math.max(1, Number(ev.recurrenceInterval || 1)),
                String(ev.recurrenceDaysOfWeek || ''), String(ev.byMonthDay || ''),
                untilUtc, untilUtc, ev.recurrenceCount != null ? Number(ev.recurrenceCount) : null, String(ev.exceptionDates || ''), ev.seriesParentId || null,
                String(ev.timeZoneId || 'UTC'), String(ev.endTimeZoneId || ''),
                String(ev.status || 'confirmed'), String(ev.transparency || 'opaque'), String(ev.visibility || 'default'),
                ev.organizerId || ownerId, ev.organizerEmail || req.user.email, Number(ev.sequence || 0),
                Number(ev.reminderMinutes ?? 15), ev.isStarred ? 1 : 0, ev.isCompleted ? 1 : 0,
                ev.attachmentUri || null, Number(ev.createdAt || serverTime), Number(ev.updatedAt || serverTime), ev.deletedAt || null,
              ]
            );
            await recordChange(db, ev.calendarId, ev.id, ev.deletedAt ? 'delete' : 'upsert', serverTime);
          }
        }
        await db.exec('COMMIT');
      } catch (txErr) {
        await db.exec('ROLLBACK');
        throw txErr;
      }

      const ownedCalRows = await db.all("SELECT *, 'OWNER' AS share_role, NULL AS permissions_json FROM calendars WHERE user_id = ? AND updated_at > ?", [userId, since]);
      const sharedCalRows = await db.all(
        `SELECT c.*, cs.role AS share_role, cs.permissions_json AS permissions_json
         FROM calendars c INNER JOIN calendar_shares cs ON cs.calendar_id = c.id
         WHERE LOWER(cs.shared_with_email) = LOWER(?) AND (c.updated_at > ? OR cs.created_at > ?)`,
        [req.user.email, since, since]
      );
      const calMap = new Map();
      [...ownedCalRows, ...sharedCalRows].forEach((c) => calMap.set(c.id, c));

      const accessibleCals = await listAccessibleCalendars(req.user);
      const calPermLookup = new Map();
      accessibleCals.forEach((c) => {
        const perms = resolveSharePermissions(c.share_role || 'OWNER', c.permissions_json);
        calPermLookup.set(c.id, { isOwner: c.user_id === userId, freeBusyOnly: c.user_id !== userId && perms.detailLevel === 'FREE_BUSY' });
      });

      const calIds = Array.from(calPermLookup.keys());
      let evRows = [];
      if (calIds.length > 0) {
        const ph = calIds.map(() => '?').join(',');
        evRows = await db.all(`SELECT * FROM events WHERE (user_id = ? OR calendar_id IN (${ph})) AND updated_at > ?`, [userId, ...calIds, since]);
      }
      const rels = await loadEventRelations(db, evRows.map((r) => r.id));

      res.json({
        serverTime,
        calendars: Array.from(calMap.values()).map((c) => ({
          id: c.id,
          name: c.name,
          colorKey: c.color_key,
          tzid: c.tzid || 'UTC',
          kind: c.kind || (c.is_default ? 'primary' : 'secondary'),
          sourceUrl: c.source_url || null,
          isDefault: Boolean(c.is_default),
          shareRole: c.share_role || 'OWNER',
          sharePermissions: resolveSharePermissions(c.share_role || 'OWNER', c.permissions_json),
          publicSlug: c.public_slug || null,
          updatedAt: c.updated_at,
          deletedAt: c.deleted_at,
        })),
        events: evRows.map((e) => {
          const meta = calPermLookup.get(e.calendar_id) || { isOwner: e.user_id === userId, freeBusyOnly: false };
          const hideDetails = meta.freeBusyOnly || (!meta.isOwner && e.visibility === 'private');
          return serializeEvent(e, {
            hideDetails,
            attendees: rels.attendeesByEvent.get(e.id) || [],
            alarms: rels.alarmsByEvent.get(e.id) || [],
            exdates: rels.exdatesByEvent.get(e.id) || [],
          });
        }),
      });
    } catch (err) {
      res.status(500).json({ error: err.message });
    }
  });

  return { app, db };
}

if (require.main === module) {
  createApp().then(({ app }) => {
    app.listen(PORT, () => {
      console.log(`ChronoSelf Server v3.0 (Blueprint Normalized) listening on port ${PORT}`);
    });
  }).catch((err) => {
    console.error('Failed to start ChronoSelf Server:', err);
    process.exit(1);
  });
}

module.exports = { createApp };
