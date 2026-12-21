import { recordChange } from '../db/database.ts';
import { isValidTimeZone, parseRRule, buildRRuleString } from '../utils/time.ts';
import { safeColorKey, resolveSharePermissions, getCalendarAccess, loadEventRelations, serializeEvent } from '../services/calendar.service.ts';
import type { FastiControllerDeps } from './controller-deps.ts';

export function registerCalendarSyncRoutes(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  const {
    extractBasicAuthFromBody, buildFeedAuthColumns, loadFeedBasicAuth, serializeFeed,
    mapShareRow, mapLinkRow, getShareBundle, syncPrimaryPublicSlug, listAccessibleCalendars,
    upsertImportedEvents, resolvePublicLink,
  } = helpers;

  app.post('/api/v1/events/purge', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) { res.status(500).json({ error: err.message }); }
  });
  // ===================== Legacy Delta Sync (/api/v1/sync) =====================

  app.post('/api/v1/sync', authMiddleware, async (req: any, res: any) => {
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
      } catch (txErr: any) {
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
      const calMap = new Map<string, any>();
      [...ownedCalRows, ...sharedCalRows].forEach((c) => calMap.set(c.id, c));

      const accessibleCals = await listAccessibleCalendars(req.user);
      const calPermLookup = new Map<string, any>();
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
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  });
}
