import { recordChange } from '../db/database.ts';
import { getCalendarAccess, computeBusyIntervalsForUser, suggestMeetingSlots } from '../services/calendar.service.ts';
import type { FastiControllerDeps } from './controller-deps.ts';

export function registerCalendarSchedulingRoutes(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  const {
    extractBasicAuthFromBody, buildFeedAuthColumns, loadFeedBasicAuth, serializeFeed,
    mapShareRow, mapLinkRow, getShareBundle, syncPrimaryPublicSlug, listAccessibleCalendars,
    upsertImportedEvents, resolvePublicLink,
  } = helpers;

  // ---- Free/Busy & Find-a-Time ----
  app.post('/api/calendar/freebusy', authMiddleware, async (req: any, res: any) => {
    try {
      const emails = Array.isArray(req.body.users) ? req.body.users : [req.user.email];
      const fromUtc = Number(req.body.from || Date.now());
      const toUtc = Number(req.body.to || fromUtc + 7 * 86_400_000);
      const calendars: Record<string, any> = {};
      for (const raw of emails) {
        const em = String(raw || '').trim().toLowerCase();
        if (!em) continue;
        const user = await db.get('SELECT * FROM users WHERE LOWER(email) = LOWER(?)', [em]);
        if (!user) { calendars[em] = { busy: [] }; continue; }
        const busy = await computeBusyIntervalsForUser(db, user, fromUtc, toUtc);
        calendars[em] = { busy: busy.map(([startUtc, endUtc]) => ({ startUtc, endUtc })) };
      }
      res.json({ fromUtc, toUtc, calendars });
    } catch (err: any) {
      res.status(400).json({ error: err.message });
    }
  });

  app.get('/api/calendar/suggest', authMiddleware, async (req: any, res: any) => {
    try {
      const rawUsers = req.query.users ? String(req.query.users).split(',') : [req.user.email];
      const emails = Array.from(new Set([req.user.email, ...rawUsers.map((s) => s.trim().toLowerCase()).filter(Boolean)]));
      const duration = Math.max(15, Number(req.query.duration || 30));
      const fromUtc = Number(req.query.from || Date.now());
      const toUtc = Number(req.query.to || fromUtc + 7 * 86_400_000);
      const slots = await suggestMeetingSlots(db, emails, duration, fromUtc, toUtc, 8);
      res.json({ durationMinutes: duration, slots });
    } catch (err: any) {
      res.status(400).json({ error: err.message });
    }
  });

  // ---- Cursor Change Feed & Idempotent Mutations ----

  app.get('/api/calendar/changes', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  });

  app.post('/api/calendar/mutations', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  });
}
