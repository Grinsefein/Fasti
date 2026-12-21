import crypto from 'node:crypto';
import { recordChange } from '../db/database.ts';
import { isValidTimeZone, parseRRule, buildRRuleString } from '../utils/time.ts';
import { safeColorKey, getCalendarAccess, loadEventRelations, serializeEvent, replaceAlarms, syncAttendeesAndCopies } from '../services/calendar.service.ts';
import type { FastiControllerDeps } from './controller-deps.ts';

export function registerCalendarEventCreateRoutes(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  const {
    extractBasicAuthFromBody, buildFeedAuthColumns, loadFeedBasicAuth, serializeFeed,
    mapShareRow, mapLinkRow, getShareBundle, syncPrimaryPublicSlug, listAccessibleCalendars,
    upsertImportedEvents, resolvePublicLink,
  } = helpers;

  app.post('/api/calendar/events', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) {
      res.status(400).json({ error: err.message });
    }
  });
}
