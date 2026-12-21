import crypto from 'node:crypto';
import { recordChange } from '../db/database.ts';
import {
  isValidTimeZone,
  parseRRule,
  buildRRuleString,
  computeCutUntilUtc,
  MAX_EXPANSION_INSTANCES,
} from '../utils/time.ts';
import { buildIcsCalendar, parseIcs, fetchExternalIcs, normalizeBasicAuth } from '../utils/ics.ts';
import {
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
} from '../services/calendar.service.ts';
import { escapeHtml } from '../services/calendar-data.service.ts';
import type { FastiControllerDeps } from './controller-deps.ts';

export function registerSharingController(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  const {
    extractBasicAuthFromBody, buildFeedAuthColumns, loadFeedBasicAuth, serializeFeed,
    mapShareRow, mapLinkRow, getShareBundle, syncPrimaryPublicSlug, listAccessibleCalendars,
    upsertImportedEvents, resolvePublicLink,
  } = helpers;

  // Blueprint aliases for import/export
  async function handleExportIcs(req: any, res: any, forcedCalendarId = '') {
    try {
      const requestedCalId = forcedCalendarId || (req.query.calendarId ? String(req.query.calendarId).trim() : '');
      const accessible = await listAccessibleCalendars(req.user);
      const exportable = [];
      const freeBusyCalIds = new Set<string>();
      const calendarNameMap = new Map<string, any>();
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
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  }

  async function handleImportIcs(req: any, res: any) {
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
    } catch (err: any) {
      res.status(400).json({ error: err.message || 'Failed to import calendar feed.' });
    }
  }

  app.get('/api/calendar/export/all.ics', authMiddleware, (req: any, res: any) => handleExportIcs(req, res));
  app.get('/api/calendar/:id.ics', authMiddleware, (req: any, res: any) => handleExportIcs(req, res, req.params.id));
  app.post('/api/calendar/import', authMiddleware, handleImportIcs);
  app.get('/api/v1/export/all.ics', authMiddleware, (req: any, res: any) => handleExportIcs(req, res));
  app.post('/api/v1/import/ics', authMiddleware, handleImportIcs);

  // ---- External Feeds ----
  app.get('/api/v1/feeds', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });

  app.patch('/api/v1/feeds/:id', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) {
      res.status(400).json({ error: err.message || 'Failed to update feed settings.' });
    }
  });

  app.post('/api/v1/feeds/:id/refresh', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) {
      try { await db.run('UPDATE external_feeds SET last_error = ? WHERE id = ? AND user_id = ?', [String(err.message || 'Refresh failed').slice(0, 200), req.params.id, req.user.id]); } catch {}
      res.status(400).json({ error: err.message || 'Failed to refresh feed.' });
    }
  });

  app.delete('/api/v1/feeds/:id', authMiddleware, async (req: any, res: any) => {
    try {
      const result = await db.run('DELETE FROM external_feeds WHERE id = ? AND user_id = ?', [req.params.id, req.user.id]);
      if (!result.changes) return res.status(404).json({ error: 'Feed subscription not found.' });
      res.json({ deleted: true });
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });

  // ===================== Shares & Multi-Link Public Sharing =====================

  app.get('/api/v1/calendars/:id/shares', authMiddleware, async (req: any, res: any) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) {
        return res.status(403).json({ error: 'Calendar not found or manage permission required' });
      }
      res.json(await getShareBundle(access.calendar.id));
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });

  app.post('/api/v1/calendars/:id/shares', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });

  app.patch('/api/v1/calendars/:id/shares/:shareId', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });

  app.delete('/api/v1/calendars/:id/shares/:shareId', authMiddleware, async (req: any, res: any) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) return res.status(403).json({ error: 'Manage permission required' });
      await db.run('DELETE FROM calendar_shares WHERE id = ? AND calendar_id = ?', [req.params.shareId, access.calendar.id]);
      await db.run('UPDATE calendars SET updated_at = ? WHERE id = ?', [Date.now(), access.calendar.id]);
      res.json(await getShareBundle(access.calendar.id));
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });

  app.post('/api/v1/calendars/:id/links', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });

  app.patch('/api/v1/calendars/:id/links/:linkId', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });

  app.post('/api/v1/calendars/:id/links/:linkId/regenerate', authMiddleware, async (req: any, res: any) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) return res.status(403).json({ error: 'Manage permission required' });
      await db.run('UPDATE calendar_share_links SET slug = ?, updated_at = ? WHERE id = ? AND calendar_id = ?', [crypto.randomBytes(8).toString('hex'), Date.now(), req.params.linkId, access.calendar.id]);
      await syncPrimaryPublicSlug(access.calendar.id);
      res.json(await getShareBundle(access.calendar.id));
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });

  app.delete('/api/v1/calendars/:id/links/:linkId', authMiddleware, async (req: any, res: any) => {
    try {
      const access = await getCalendarAccess(db, req.params.id, req.user);
      if (!access.calendar || !access.permissions || !access.permissions.canManageShares) return res.status(403).json({ error: 'Manage permission required' });
      await db.run('DELETE FROM calendar_share_links WHERE id = ? AND calendar_id = ?', [req.params.linkId, access.calendar.id]);
      await syncPrimaryPublicSlug(access.calendar.id);
      res.json(await getShareBundle(access.calendar.id));
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });

  app.post('/api/v1/calendars/:id/public-link', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });
  // ===================== Public Share Link Views =====================

  app.get('/public/:slug.ics', async (req: any, res: any) => {
    try {
      const resolved = await resolvePublicLink(req.params.slug);
      if (resolved.errorStatus) return res.status(resolved.errorStatus).send(resolved.errorMessage);
      const { calendar: cal, link } = resolved;
      if (!link.allowIcs) return res.status(403).send('iCal (.ics) feed is disabled for this share link.');
      const events = await db.all('SELECT * FROM events WHERE calendar_id = ? AND deleted_at IS NULL ORDER BY start_epoch_millis ASC', [cal.id]);
      const ics = buildIcsCalendar({
        calendarName: cal.name,
        events,
        defaultFreeBusy: link.detailLevel === 'FREE_BUSY',
        hidePrivate: true,
      });
      res.setHeader('Content-Type', 'text/calendar; charset=utf-8');
      res.send(ics);
    } catch (err: any) { res.status(500).send(err.message); }
  });

  app.get('/public/:slug', async (req: any, res: any) => {
    try {
      const resolved = await resolvePublicLink(req.params.slug);
      if (resolved.errorStatus) return res.status(resolved.errorStatus).send(`<h1>${escapeHtml(resolved.errorMessage)}</h1>`);
      const { calendar: cal, link } = resolved;
      const isFreeBusy = link.detailLevel === 'FREE_BUSY';
      const events = await db.all('SELECT * FROM events WHERE calendar_id = ? AND deleted_at IS NULL ORDER BY start_epoch_millis ASC', [cal.id]);
      const itemsHtml = events.map((e) => {
        const hideDetails = isFreeBusy || String(e.visibility || '').toLowerCase() === 'private';
        const displayTitle = hideDetails ? 'Busy' : e.title;
        return `<div style="padding:12px 14px;margin-bottom:8px;border-radius:12px;background:#edf2fa;border-left:4px solid #0b57d0;">
          <div style="font-weight:600;">${escapeHtml(displayTitle)}</div>
          <div style="font-size:12px;color:#5f6368;">${new Date(e.start_epoch_millis).toLocaleString()} – ${new Date(e.end_epoch_millis).toLocaleTimeString()}</div>
          ${!hideDetails && e.location ? `<div style="font-size:12px;color:#444;">${escapeHtml(e.location)}</div>` : ''}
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
    } catch (err: any) { res.status(500).send(err.message); }
  });

}
