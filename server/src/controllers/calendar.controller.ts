import crypto from 'node:crypto';
import { recordChange } from '../db/database.ts';
import {
  isValidTimeZone,
  parseRRule,
  buildRRuleString,
  computeCutUntilUtc,
  MAX_EXPANSION_INSTANCES,
  expandEventOccurrences,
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

export function registerCalendarController(app: any, deps: FastiControllerDeps): void {
  const { db, authMiddleware, helpers } = deps;
  const {
    extractBasicAuthFromBody, buildFeedAuthColumns, loadFeedBasicAuth, serializeFeed,
    mapShareRow, mapLinkRow, getShareBundle, syncPrimaryPublicSlug, listAccessibleCalendars,
    upsertImportedEvents, resolvePublicLink,
  } = helpers;

  app.get('/api/calendar/profile', authMiddleware, async (req: any, res: any) => {
    const user = await db.get('SELECT id, email, name, secondary_tzid, working_hours_json FROM users WHERE id = ?', [req.user.id]);
    if (!user) return res.status(404).json({ error: 'User not found' });
    let workingHours = { days: [1, 2, 3, 4, 5], startMin: 540, endMin: 1020 };
    try { workingHours = JSON.parse(user.working_hours_json); } catch {}
    res.json({ id: user.id, email: user.email, name: user.name, secondaryTzid: user.secondary_tzid || '', workingHours });
  });

  app.patch('/api/calendar/profile', authMiddleware, async (req: any, res: any) => {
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
    } catch (err: any) {
      res.status(500).json({ error: err.message });
    }
  });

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
        await db.run("UPDATE events SET status = 'cancelled', updated_at = ? WHERE uid = ? AND id != ?", [now, target.uid, target.id]);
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
