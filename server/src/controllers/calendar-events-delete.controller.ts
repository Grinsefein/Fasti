import { recordChange } from '../db/database.ts';
import { parseRRule, buildRRuleString, computeCutUntilUtc } from '../utils/time.ts';
import { buildIcsCalendar } from '../utils/ics.ts';
import { getCalendarAccess, loadEventRelations } from '../services/calendar.service.ts';
import type { FastiControllerDeps } from './controller-deps.ts';

export function registerCalendarEventDeleteRoutes(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  const {
    extractBasicAuthFromBody, buildFeedAuthColumns, loadFeedBasicAuth, serializeFeed,
    mapShareRow, mapLinkRow, getShareBundle, syncPrimaryPublicSlug, listAccessibleCalendars,
    upsertImportedEvents, resolvePublicLink,
  } = helpers;

  app.delete('/api/calendar/events/:id', authMiddleware, async (req: any, res: any) => {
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
        await db.run(
          "UPDATE events SET status = 'cancelled', updated_at = ? WHERE uid = ? AND organizer_id = ? AND id != ?",
          [now, target.uid, target.organizer_id, target.id],
        );
      }
      await recordChange(db, target.calendar_id, target.id, 'delete', now);
      res.json({ deleted: true, scope: 'all', masterId: target.id });
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  });
  app.get('/api/calendar/events/:id/invite.ics', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) {
      res.status(500).send(err.message);
    }
  });

}
