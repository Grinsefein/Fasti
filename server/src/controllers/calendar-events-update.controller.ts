import crypto from 'node:crypto';
import { recordChange } from '../db/database.ts';
import { isValidTimeZone, parseRRule, buildRRuleString } from '../utils/time.ts';
import { safeColorKey, getCalendarAccess, loadEventRelations, serializeEvent, replaceAlarms, syncAttendeesAndCopies, applySeriesSplitFollowing } from '../services/calendar.service.ts';
import type { FastiControllerDeps } from './controller-deps.ts';

export function registerCalendarEventUpdateRoutes(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  const {
    extractBasicAuthFromBody, buildFeedAuthColumns, loadFeedBasicAuth, serializeFeed,
    mapShareRow, mapLinkRow, getShareBundle, syncPrimaryPublicSlug, listAccessibleCalendars,
    upsertImportedEvents, resolvePublicLink,
  } = helpers;

  app.patch('/api/calendar/events/:id', authMiddleware, async (req: any, res: any) => {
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
          const seen = new Set<string>();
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
    } catch (err: any) {
      res.status(400).json({ error: err.message });
    }
  });
}
