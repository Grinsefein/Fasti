import { MAX_EXPANSION_INSTANCES, expandEventOccurrences } from '../utils/time.ts';
import { resolveSharePermissions, loadEventRelations, serializeEvent } from '../services/calendar.service.ts';
import type { FastiControllerDeps } from './controller-deps.ts';

export function registerCalendarEventReadRoutes(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  const {
    extractBasicAuthFromBody, buildFeedAuthColumns, loadFeedBasicAuth, serializeFeed,
    mapShareRow, mapLinkRow, getShareBundle, syncPrimaryPublicSlug, listAccessibleCalendars,
    upsertImportedEvents, resolvePublicLink,
  } = helpers;

  app.get('/api/calendar/events', authMiddleware, async (req: any, res: any) => {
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

      const permMap = new Map<string, any>();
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
      let overridesByMaster = new Map<string, any>();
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
    } catch (err: any) {
      res.status(400).json({ error: err.message });
    }
  });
}
