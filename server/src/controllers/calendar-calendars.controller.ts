import crypto from 'node:crypto';
import { recordChange } from '../db/database.ts';
import { isValidTimeZone } from '../utils/time.ts';
import { parseIcs, fetchExternalIcs } from '../utils/ics.ts';
import { safeColorKey, resolveSharePermissions, getCalendarAccess } from '../services/calendar.service.ts';
import type { FastiControllerDeps } from './controller-deps.ts';

export function registerCalendarCrudRoutes(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  const {
    extractBasicAuthFromBody, buildFeedAuthColumns, loadFeedBasicAuth, serializeFeed,
    mapShareRow, mapLinkRow, getShareBundle, syncPrimaryPublicSlug, listAccessibleCalendars,
    upsertImportedEvents, resolvePublicLink,
  } = helpers;

  app.get('/api/calendar/calendars', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  });

  app.post('/api/calendar/calendars', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) {
      res.status(400).json({ error: err.message });
    }
  });

  app.patch('/api/calendar/calendars/:id', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  });

  app.delete('/api/calendar/calendars/:id', authMiddleware, async (req: any, res: any) => {
    try {
      const cal = await db.get('SELECT * FROM calendars WHERE id = ? AND user_id = ?', [req.params.id, req.user.id]);
      if (!cal) return res.status(403).json({ error: 'Only the owner can delete a calendar' });
      const now = Date.now();
      await db.run('UPDATE calendars SET deleted_at = ?, updated_at = ? WHERE id = ?', [now, now, cal.id]);
      await recordChange(db, cal.id, null, 'calendar_delete', now);
      res.json({ deleted: true });
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  });
}
