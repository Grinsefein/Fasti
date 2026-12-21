import crypto from 'node:crypto';
import { recordChange } from '../db/database.ts';
import {
  expandEventOccurrences,
  parseRRule,
  buildRRuleString,
  computeCutUntilUtc,
  isValidTimeZone,
  getZonedParts,
  dateDayOfWeek,
  MAX_EXPANSION_INSTANCES,
} from '../utils/time.ts';

export interface SharePermissions {
  detailLevel: 'FULL' | 'FREE_BUSY';
  canCreate: boolean;
  canEdit: boolean;
  canDelete: boolean;
  canExport: boolean;
  canManageShares: boolean;
}

export type CalendarUser = { id: string; email?: string | null; name?: string | null };

const ALLOWED_COLOR_KEYS = new Set([
  'peacock', 'blueberry', 'lavender', 'sage', 'basil',
  'tomato', 'flamingo', 'tangerine', 'banana', 'grape', 'graphite',
]);

export function safeColorKey(raw: any): string {
  return ALLOWED_COLOR_KEYS.has(raw) ? raw : 'peacock';
}

export function defaultPermissionsForRole(role: string): SharePermissions {
  switch (role) {
    case 'OWNER':
    case 'MANAGE':
    case 'owner':
      return { detailLevel: 'FULL', canCreate: true, canEdit: true, canDelete: true, canExport: true, canManageShares: true };
    case 'EDIT':
    case 'writer':
      return { detailLevel: 'FULL', canCreate: true, canEdit: true, canDelete: true, canExport: true, canManageShares: false };
    case 'FREE_BUSY':
    case 'freebusy':
      return { detailLevel: 'FREE_BUSY', canCreate: false, canEdit: false, canDelete: false, canExport: false, canManageShares: false };
    case 'VIEW':
    case 'reader':
    default:
      return { detailLevel: 'FULL', canCreate: false, canEdit: false, canDelete: false, canExport: true, canManageShares: false };
  }
}

export function normalizeRole(raw: any): string {
  const map: Record<string, string> = { owner: 'OWNER', writer: 'EDIT', reader: 'VIEW', freebusy: 'FREE_BUSY' };
  const mapped = map[String(raw || '').toLowerCase()] || raw;
  if (['OWNER', 'MANAGE', 'EDIT', 'VIEW', 'FREE_BUSY'].includes(mapped)) return mapped;
  return 'VIEW';
}

export function resolveSharePermissions(role: any, rawPerms: any): SharePermissions {
  const base = defaultPermissionsForRole(normalizeRole(role));
  let parsed: any = rawPerms;
  if (typeof rawPerms === 'string' && rawPerms.trim()) {
    try { parsed = JSON.parse(rawPerms); } catch { parsed = null; }
  }
  if (!parsed || typeof parsed !== 'object') return base;
  const detailLevel: 'FULL' | 'FREE_BUSY' =
    parsed.detailLevel === 'FREE_BUSY' ? 'FREE_BUSY' : (parsed.detailLevel === 'FULL' ? 'FULL' : base.detailLevel);
  const canManageShares = parsed.canManageShares !== undefined ? Boolean(parsed.canManageShares) : base.canManageShares;
  const canCreate = detailLevel === 'FREE_BUSY' ? false : (parsed.canCreate !== undefined ? Boolean(parsed.canCreate) : base.canCreate);
  const canEdit = detailLevel === 'FREE_BUSY' ? false : (parsed.canEdit !== undefined ? Boolean(parsed.canEdit) : base.canEdit);
  const canDelete = detailLevel === 'FREE_BUSY' ? false : (parsed.canDelete !== undefined ? Boolean(parsed.canDelete) : base.canDelete);
  const canExport = parsed.canExport !== undefined ? Boolean(parsed.canExport) : base.canExport;
  return { detailLevel, canCreate, canEdit, canDelete, canExport, canManageShares };
}

export function deriveRoleFromPermissions(perms: SharePermissions, requestedRole?: any): string {
  if (perms.canManageShares) return 'MANAGE';
  if (perms.canCreate || perms.canEdit || perms.canDelete) return 'EDIT';
  if (perms.detailLevel === 'FREE_BUSY') return 'FREE_BUSY';
  return normalizeRole(requestedRole || 'VIEW');
}

export function mergeIntervals(intervals: any[]): Array<[number, number]> {
  if (!intervals.length) return [];
  const sorted = intervals
    .map(([s, e]): [number, number] => [Number(s), Number(e)])
    .filter(([s, e]) => e > s)
    .sort((a, b) => a[0] - b[0]);
  const out: Array<[number, number]> = [];
  for (const [s, e] of sorted) {
    if (!out.length || s > out[out.length - 1][1]) {
      out.push([s, e]);
    } else if (e > out[out.length - 1][1]) {
      out[out.length - 1][1] = e;
    }
  }
  return out;
}

export async function getCalendarAccess(db: any, calendarId: string, user: CalendarUser): Promise<any> {
  const cal = await db.get('SELECT * FROM calendars WHERE id = ?', [calendarId]);
  if (!cal) return { calendar: null, role: 'OWNER', permissions: defaultPermissionsForRole('OWNER') };
  if (cal.user_id === user.id) {
    return { calendar: cal, role: 'OWNER', permissions: defaultPermissionsForRole('OWNER') };
  }
  const share = await db.get(
    'SELECT role, permissions_json FROM calendar_shares WHERE calendar_id = ? AND LOWER(shared_with_email) = LOWER(?)',
    [calendarId, user.email],
  );
  if (!share) return { calendar: cal, role: null, permissions: null };
  return {
    calendar: cal,
    role: share.role,
    permissions: resolveSharePermissions(share.role, share.permissions_json),
  };
}

export async function loadEventRelations(db: any, eventIds: string[]): Promise<any> {
  const exdatesByEvent = new Map<string, any[]>();
  const attendeesByEvent = new Map<string, any[]>();
  const alarmsByEvent = new Map<string, any[]>();
  if (!eventIds.length) return { exdatesByEvent, attendeesByEvent, alarmsByEvent };

  const placeholders = eventIds.map(() => '?').join(',');
  const exRows = await db.all(`SELECT * FROM exdates WHERE event_id IN (${placeholders})`, eventIds);
  for (const r of exRows) {
    if (!exdatesByEvent.has(r.event_id)) exdatesByEvent.set(r.event_id, []);
    exdatesByEvent.get(r.event_id)!.push(Number(r.instance_utc));
  }
  const attRows = await db.all(`SELECT * FROM attendees WHERE event_id IN (${placeholders})`, eventIds);
  for (const r of attRows) {
    if (!attendeesByEvent.has(r.event_id)) attendeesByEvent.set(r.event_id, []);
    attendeesByEvent.get(r.event_id)!.push(r);
  }
  const alarmRows = await db.all(`SELECT * FROM alarms WHERE event_id IN (${placeholders})`, eventIds);
  for (const r of alarmRows) {
    if (!alarmsByEvent.has(r.event_id)) alarmsByEvent.set(r.event_id, []);
    alarmsByEvent.get(r.event_id)!.push(r);
  }
  return { exdatesByEvent, attendeesByEvent, alarmsByEvent };
}

export function serializeEvent(row: any, opts: any = {}): any {
  const hideDetails = Boolean(opts.hideDetails);
  const attendees = opts.attendees || [];
  const alarms = opts.alarms || [];
  const exdates = opts.exdates || [];
  const startMs = row.instance_start_utc != null ? Number(row.instance_start_utc) : Number(row.start_epoch_millis);
  const endMs = row.instance_end_utc != null ? Number(row.instance_end_utc) : Number(row.end_epoch_millis);
  const rruleStr = row.rrule && String(row.rrule).trim()
    ? String(row.rrule).replace(/^RRULE:/i, '')
    : buildRRuleString(parseRRule(null, row));
  return {
    id: row.id,
    calendarId: row.calendar_id,
    uid: row.uid || row.id,
    masterId: row.master_id || null,
    recurrenceId: row.recurrence_id != null ? Number(row.recurrence_id) : null,
    seriesLinkId: row.series_link_id || null,
    isOverride: Boolean(row.is_override),
    title: hideDetails ? 'Busy' : row.title,
    summary: hideDetails ? 'Busy' : row.title,
    description: hideDetails ? '' : (row.description || ''),
    location: hideDetails ? '' : (row.location || ''),
    meetingUrl: hideDetails ? '' : (row.meeting_url || ''),
    eventType: row.event_type || 'EVENT',
    startEpochMillis: startMs,
    endEpochMillis: endMs,
    instanceStartUtc: startMs,
    instanceEndUtc: endMs,
    startUtc: startMs,
    endUtc: endMs,
    startDate: row.instance_start_date || row.start_date || null,
    endDate: row.instance_end_date || row.end_date || null,
    isAllDay: Boolean(row.is_all_day),
    colorKey: row.color_key || 'peacock',
    recurrenceRule: row.recurrence_rule || 'NONE',
    rrule: rruleStr,
    recurrenceInterval: Number(row.recurrence_interval || 1),
    recurrenceDaysOfWeek: row.recurrence_days_of_week || '',
    byMonthDay: row.by_month_day || '',
    recurrenceUntilEpochMillis: row.until_utc != null ? Number(row.until_utc) : (row.recurrence_until_epoch_millis != null ? Number(row.recurrence_until_epoch_millis) : null),
    untilUtc: row.until_utc != null ? Number(row.until_utc) : null,
    recurrenceCount: row.recurrence_count != null ? Number(row.recurrence_count) : null,
    exceptionDates: row.exception_dates || '',
    exdates,
    seriesParentId: row.series_parent_id || row.master_id || null,
    timeZoneId: row.time_zone_id || 'UTC',
    endTimeZoneId: row.end_time_zone_id || '',
    status: row.status || 'confirmed',
    transparency: row.transparency || 'opaque',
    visibility: row.visibility || 'default',
    organizerId: hideDetails ? null : (row.organizer_id || null),
    organizerEmail: hideDetails ? null : (row.organizer_email || null),
    sequence: Number(row.sequence || 0),
    reminderMinutes: Number(row.reminder_minutes ?? 15),
    alarms: hideDetails ? [] : alarms.map((a: any) => ({ minutesBefore: Number(a.minutes_before), method: a.method || 'push' })),
    attendees: hideDetails ? [] : attendees.map((a: any) => ({
      email: a.email,
      userId: a.user_id || null,
      role: a.role || 'REQ-PARTICIPANT',
      partstat: a.partstat || 'needs-action',
      comment: a.comment || '',
    })),
    isStarred: hideDetails ? false : Boolean(row.is_starred),
    isCompleted: Boolean(row.is_completed),
    attachmentUri: hideDetails ? null : (row.attachment_uri || null),
    createdAt: row.created_at || row.updated_at,
    updatedAt: row.updated_at,
    deletedAt: row.deleted_at || null,
  };
}

export async function replaceAlarms(db: any, eventId: string, alarmsInput: any, fallbackMinutes: any): Promise<void> {
  await db.run('DELETE FROM alarms WHERE event_id = ?', [eventId]);
  const list = Array.isArray(alarmsInput) && alarmsInput.length
    ? alarmsInput
    : (fallbackMinutes != null && Number(fallbackMinutes) > 0
      ? [{ minutesBefore: Number(fallbackMinutes), method: 'push' }]
      : []);
  for (const a of list) {
    const mins = Number(a.minutesBefore != null ? a.minutesBefore : a.minutes_before);
    if (!Number.isFinite(mins) || mins < 0) continue;
    await db.run(
      'INSERT INTO alarms (id, event_id, minutes_before, method) VALUES (?, ?, ?, ?)',
      [crypto.randomUUID(), eventId, Math.round(mins), a.method === 'email' ? 'email' : 'push'],
    );
  }
}

export async function syncAttendeesAndCopies(
  db: any,
  organizerEvent: any,
  attendeesInput: any,
  organizerUser: any,
  resetPartstat: boolean = false,
): Promise<any[]> {
  if (!Array.isArray(attendeesInput)) return [];
  const normalized: any[] = [];
  const seen = new Set<string>();
  for (const raw of attendeesInput) {
    const email = String(typeof raw === 'string' ? raw : raw.email || '').trim().toLowerCase();
    if (!email || !email.includes('@') || seen.has(email)) continue;
    seen.add(email);
    normalized.push({
      email,
      role: typeof raw === 'object' && raw.role ? String(raw.role) : 'REQ-PARTICIPANT',
      partstat: typeof raw === 'object' && raw.partstat ? String(raw.partstat).toLowerCase() : 'needs-action',
      comment: typeof raw === 'object' && raw.comment ? String(raw.comment) : '',
    });
  }

  const existingAtts = await db.all('SELECT * FROM attendees WHERE event_id = ?', [organizerEvent.id]);
  const existingMap = new Map(existingAtts.map((a: any) => [String(a.email).toLowerCase(), a]));

  const finalAttRows: any[] = [];
  for (const att of normalized) {
    const prev: any = existingMap.get(att.email);
    const targetUser = await db.get('SELECT id, email FROM users WHERE LOWER(email) = LOWER(?)', [att.email]);
    const isOrganizer = organizerUser && att.email === String(organizerUser.email).toLowerCase();
    const nextPartstat = isOrganizer
      ? 'accepted'
      : (resetPartstat ? 'needs-action' : (prev ? prev.partstat : att.partstat));
    const token = prev && prev.rsvp_token ? prev.rsvp_token : crypto.randomBytes(18).toString('hex');
    finalAttRows.push({
      email: att.email,
      user_id: targetUser ? targetUser.id : null,
      role: att.role,
      partstat: nextPartstat,
      comment: resetPartstat ? '' : (prev ? prev.comment : att.comment),
      rsvp_token: token,
    });
  }

  await db.run('DELETE FROM attendees WHERE event_id = ?', [organizerEvent.id]);
  for (const row of finalAttRows) {
    await db.run(
      `INSERT INTO attendees (event_id, user_id, email, role, partstat, comment, rsvp_token)
       VALUES (?, ?, ?, ?, ?, ?, ?)`,
      [organizerEvent.id, row.user_id, row.email, row.role, row.partstat, row.comment, row.rsvp_token],
    );
  }

  // Copy per calendar for internal invitees (same uid, personal calendar/color/alarms/RSVP)
  const now = Date.now();
  const uid = organizerEvent.uid || organizerEvent.id;
  const organizerId = organizerEvent.organizer_id || (organizerUser ? organizerUser.id : null);
  for (const row of finalAttRows) {
    if (!row.user_id || (organizerUser && row.user_id === organizerUser.id)) continue;
    const primaryCal = await db.get(
      `SELECT * FROM calendars WHERE user_id = ? AND deleted_at IS NULL
       ORDER BY CASE WHEN kind = 'primary' THEN 0 WHEN is_default = 1 THEN 1 ELSE 2 END LIMIT 1`,
      [row.user_id],
    );
    if (!primaryCal) continue;
    const existingCopy = await db.get(
      'SELECT * FROM events WHERE uid = ? AND user_id = ? AND organizer_id IS ? AND deleted_at IS NULL',
      [uid, row.user_id, organizerId],
    );
    if (existingCopy) {
      await db.run(
        `UPDATE events SET
           title = ?, description = ?, location = ?, meeting_url = ?, event_type = ?,
           start_epoch_millis = ?, end_epoch_millis = ?, start_date = ?, end_date = ?, is_all_day = ?,
           recurrence_rule = ?, rrule = ?, recurrence_interval = ?, recurrence_days_of_week = ?,
           by_month_day = ?, recurrence_until_epoch_millis = ?, until_utc = ?, recurrence_count = ?,
           exception_dates = ?, time_zone_id = ?, end_time_zone_id = ?,
           status = ?, transparency = ?, visibility = ?, sequence = ?, updated_at = ?
         WHERE id = ?`,
        [
          organizerEvent.title, organizerEvent.description, organizerEvent.location, organizerEvent.meeting_url || '', organizerEvent.event_type || 'EVENT',
          organizerEvent.start_epoch_millis, organizerEvent.end_epoch_millis, organizerEvent.start_date || null, organizerEvent.end_date || null, organizerEvent.is_all_day ? 1 : 0,
          organizerEvent.recurrence_rule || 'NONE', organizerEvent.rrule || '', organizerEvent.recurrence_interval || 1, organizerEvent.recurrence_days_of_week || '',
          organizerEvent.by_month_day || '', organizerEvent.until_utc || null, organizerEvent.until_utc || null, organizerEvent.recurrence_count || null,
          organizerEvent.exception_dates || '', organizerEvent.time_zone_id || 'UTC', organizerEvent.end_time_zone_id || '',
          organizerEvent.status || 'confirmed', organizerEvent.transparency || 'opaque', organizerEvent.visibility || 'default',
          organizerEvent.sequence || 0, now, existingCopy.id,
        ],
      );
      await db.run('DELETE FROM attendees WHERE event_id = ?', [existingCopy.id]);
      for (const a of finalAttRows) {
        await db.run(
          `INSERT INTO attendees (event_id, user_id, email, role, partstat, comment, rsvp_token)
           VALUES (?, ?, ?, ?, ?, ?, ?)`,
          [existingCopy.id, a.user_id, a.email, a.role, a.partstat, a.comment, a.rsvp_token],
        );
      }
      await recordChange(db, existingCopy.calendar_id, existingCopy.id, 'upsert', now);
    } else {
      const copyId = crypto.randomUUID();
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
         ) VALUES (?, ?, ?, ?, NULL, NULL, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?, ?, 15, 0, 0, NULL, ?, ?, NULL)`,
        [
          copyId, row.user_id, primaryCal.id, uid, organizerEvent.series_link_id || null,
          organizerEvent.title, organizerEvent.description, organizerEvent.location, organizerEvent.meeting_url || '', organizerEvent.event_type || 'EVENT',
          organizerEvent.start_epoch_millis, organizerEvent.end_epoch_millis, organizerEvent.start_date || null, organizerEvent.end_date || null, organizerEvent.is_all_day ? 1 : 0, primaryCal.color_key || 'peacock',
          organizerEvent.recurrence_rule || 'NONE', organizerEvent.rrule || '', organizerEvent.recurrence_interval || 1, organizerEvent.recurrence_days_of_week || '', organizerEvent.by_month_day || '',
          organizerEvent.until_utc || null, organizerEvent.until_utc || null, organizerEvent.recurrence_count || null, organizerEvent.exception_dates || '',
          organizerEvent.time_zone_id || 'UTC', organizerEvent.end_time_zone_id || '',
          organizerEvent.status || 'confirmed', organizerEvent.transparency || 'opaque', organizerEvent.visibility || 'default',
          organizerEvent.organizer_id || (organizerUser ? organizerUser.id : null), organizerEvent.organizer_email || (organizerUser ? organizerUser.email : null),
          organizerEvent.sequence || 0, now, now,
        ],
      );
      for (const a of finalAttRows) {
        await db.run(
          `INSERT INTO attendees (event_id, user_id, email, role, partstat, comment, rsvp_token)
           VALUES (?, ?, ?, ?, ?, ?, ?)`,
          [copyId, a.user_id, a.email, a.role, a.partstat, a.comment, a.rsvp_token],
        );
      }
      await replaceAlarms(db, copyId, [{ minutesBefore: 15, method: 'push' }], null);
      await recordChange(db, primaryCal.id, copyId, 'upsert', now);
    }
  }
  return finalAttRows;
}

export async function computeBusyIntervalsForUser(db: any, user: any, fromUtc: number, toUtc: number): Promise<Array<[number, number]>> {
  const ownedCals = await db.all(
    'SELECT id FROM calendars WHERE user_id = ? AND deleted_at IS NULL',
    [user.id],
  );
  if (!ownedCals.length) return [];
  const calIds = ownedCals.map((c: any) => c.id);
  const ph = calIds.map(() => '?').join(',');
  const masters = await db.all(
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
    [...calIds, toUtc, fromUtc, toUtc, fromUtc],
  );
  if (!masters.length) return [];
  const masterIds = masters.map((m: any) => m.id);
  const mph = masterIds.map(() => '?').join(',');
  const overrides = await db.all(
    `SELECT * FROM events WHERE master_id IN (${mph})`,
    masterIds,
  );
  const overridesByMaster = new Map<string, any[]>();
  for (const ov of overrides) {
    if (!overridesByMaster.has(ov.master_id)) overridesByMaster.set(ov.master_id, []);
    overridesByMaster.get(ov.master_id)!.push(ov);
  }
  const { exdatesByEvent, attendeesByEvent } = await loadEventRelations(db, masterIds);

  const busy: Array<[number, number]> = [];
  for (const m of masters) {
    if (m.status === 'cancelled' || m.transparency === 'transparent') continue;
    const atts = attendeesByEvent.get(m.id) || [];
    const selfAtt = atts.find((a: any) => String(a.email).toLowerCase() === String(user.email).toLowerCase());
    if (selfAtt && selfAtt.partstat === 'declined') continue;
    const occs = expandEventOccurrences(m, fromUtc, toUtc, {
      exdates: exdatesByEvent.get(m.id) || [],
      overrides: overridesByMaster.get(m.id) || [],
      maxInstances: MAX_EXPANSION_INSTANCES,
    });
    for (const o of occs) {
      if (o.status === 'cancelled' || o.transparency === 'transparent') continue;
      busy.push([
        Math.max(fromUtc, Number(o.instance_start_utc)),
        Math.min(toUtc, Number(o.instance_end_utc)),
      ]);
    }
  }
  return mergeIntervals(busy);
}

export async function suggestMeetingSlots(
  db: any,
  emails: string[],
  durationMinutes: any,
  fromUtc: number,
  toUtc: number,
  limit: number = 8,
): Promise<any[]> {
  const durationMs = Math.max(15, Number(durationMinutes || 30)) * 60_000;
  const users: any[] = [];
  for (const em of emails) {
    const u = await db.get('SELECT * FROM users WHERE LOWER(email) = LOWER(?)', [em.trim()]);
    if (u) users.push(u);
  }
  if (!users.length) return [];

  let allBusy: Array<[number, number]> = [];
  const workingConfigs: any[] = [];
  for (const u of users) {
    const b = await computeBusyIntervalsForUser(db, u, fromUtc, toUtc);
    allBusy = allBusy.concat(b);
    let wh: any = { days: [1, 2, 3, 4, 5], startMin: 540, endMin: 1020 };
    try { wh = JSON.parse(u.working_hours_json || ''); } catch { /* keep default */ }
    workingConfigs.push({
      tzid: isValidTimeZone(u.secondary_tzid) ? u.secondary_tzid : 'UTC',
      days: Array.isArray(wh.days) ? wh.days : [1, 2, 3, 4, 5],
      startMin: Number(wh.startMin ?? 540),
      endMin: Number(wh.endMin ?? 1020),
    });
  }
  const mergedBusy = mergeIntervals(allBusy);

  // Build candidate 15-minute slots inside ALL users' working hours
  const stepMs = 15 * 60_000;
  const startRounded = Math.ceil(fromUtc / stepMs) * stepMs;
  const candidates: any[] = [];

  for (let t = startRounded; t + durationMs <= toUtc && candidates.length < 400; t += stepMs) {
    const end = t + durationMs;
    const withinAll = workingConfigs.every((wc: any) => {
      const sp = getZonedParts(t, wc.tzid);
      const ep = getZonedParts(end, wc.tzid);
      if (sp.year !== ep.year || sp.month !== ep.month || sp.day !== ep.day) return false;
      const dow = dateDayOfWeek({ year: sp.year, month: sp.month, day: sp.day });
      if (!wc.days.includes(dow)) return false;
      const sMin = sp.hour * 60 + sp.minute;
      const eMin = ep.hour * 60 + ep.minute;
      return sMin >= wc.startMin && eMin <= wc.endMin;
    });
    if (!withinAll) continue;
    const overlaps = mergedBusy.some(([bs, be]) => t < be && end > bs);
    if (overlaps) continue;
    const adjacent = mergedBusy.some(([bs, be]) => bs === end || be === t);
    candidates.push({ startUtc: t, endUtc: end, adjacent });
  }

  // Prefer slots adjacent to existing events, otherwise earliest non-overlapping slots spaced apart
  candidates.sort((a, b) => (Number(b.adjacent) - Number(a.adjacent)) || (a.startUtc - b.startUtc));
  const picked: any[] = [];
  for (const c of candidates) {
    if (picked.length >= limit) break;
    if (picked.some((p) => Math.abs(p.startUtc - c.startUtc) < durationMs)) continue;
    picked.push({ startUtc: c.startUtc, endUtc: c.endUtc, score: c.adjacent ? 'adjacent' : 'open' });
  }
  return picked.sort((a, b) => a.startUtc - b.startUtc);
}

export async function applySeriesSplitFollowing(
  db: any,
  master: any,
  instanceUtc: number,
  patch: any,
  user: any,
): Promise<any> {
  const tzId = master.time_zone_id || 'UTC';
  const isAllDay = Boolean(master.is_all_day);
  const cutUntil = computeCutUntilUtc(instanceUtc, tzId, isAllDay);
  const now = Date.now();
  const seriesLinkId = master.series_link_id || master.uid || master.id;

  // Terminate old master the day before the selected instance
  const oldParsed = parseRRule(master.rrule, master);
  const nextOldRrule = oldParsed ? buildRRuleString({ ...oldParsed, count: null, untilUtc: cutUntil }) : '';
  await db.run(
    `UPDATE events SET
       rrule = ?, until_utc = ?, recurrence_until_epoch_millis = ?, recurrence_count = NULL,
       series_link_id = ?, sequence = sequence + 1, updated_at = ?
     WHERE id = ?`,
    [nextOldRrule, cutUntil, cutUntil, seriesLinkId, now, master.id],
  );

  // Move any overrides/exdates >= instanceUtc onto the new master or clear obsolete ones
  const newId = crypto.randomUUID();
  const newUid = crypto.randomUUID();
  const duration = Math.max(60_000, Number(master.end_epoch_millis) - Number(master.start_epoch_millis));
  const nextStart = patch.startEpochMillis != null ? Number(patch.startEpochMillis) : Number(instanceUtc);
  const nextEnd = patch.endEpochMillis != null ? Number(patch.endEpochMillis) : (nextStart + duration);
  const nextRrule = patch.rrule !== undefined ? String(patch.rrule).replace(/^RRULE:/i, '') : String(master.rrule || '');
  const nextParsed = parseRRule(nextRrule, {
    recurrence_rule: patch.recurrenceRule || master.recurrence_rule,
    recurrence_interval: patch.recurrenceInterval != null ? patch.recurrenceInterval : master.recurrence_interval,
    recurrence_days_of_week: patch.recurrenceDaysOfWeek !== undefined ? patch.recurrenceDaysOfWeek : master.recurrence_days_of_week,
    by_month_day: patch.byMonthDay !== undefined ? patch.byMonthDay : master.by_month_day,
    recurrence_count: patch.recurrenceCount !== undefined ? patch.recurrenceCount : null,
    until_utc: patch.untilUtc !== undefined ? patch.untilUtc : (oldParsed ? oldParsed.untilUtc : null),
  });
  const canonicalRrule = nextParsed ? buildRRuleString(nextParsed) : '';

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
     ) VALUES (?, ?, ?, ?, NULL, NULL, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '', ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, NULL)`,
    [
      newId, master.user_id, patch.calendarId || master.calendar_id, newUid, seriesLinkId,
      patch.title !== undefined ? patch.title : master.title,
      patch.description !== undefined ? patch.description : master.description,
      patch.location !== undefined ? patch.location : master.location,
      patch.meetingUrl !== undefined ? patch.meetingUrl : (master.meeting_url || ''),
      patch.eventType || master.event_type || 'EVENT',
      nextStart, nextEnd,
      patch.startDate !== undefined ? patch.startDate : null,
      patch.endDate !== undefined ? patch.endDate : null,
      patch.isAllDay !== undefined ? (patch.isAllDay ? 1 : 0) : master.is_all_day,
      safeColorKey(patch.colorKey || master.color_key),
      nextParsed ? nextParsed.freq : 'NONE',
      canonicalRrule,
      nextParsed ? nextParsed.interval : 1,
      patch.recurrenceDaysOfWeek !== undefined ? patch.recurrenceDaysOfWeek : (master.recurrence_days_of_week || ''),
      patch.byMonthDay !== undefined ? patch.byMonthDay : (master.by_month_day || ''),
      nextParsed ? nextParsed.untilUtc : null,
      nextParsed ? nextParsed.untilUtc : null,
      nextParsed ? nextParsed.count : null,
      master.id,
      patch.timeZoneId || master.time_zone_id || 'UTC',
      patch.endTimeZoneId !== undefined ? patch.endTimeZoneId : (master.end_time_zone_id || ''),
      patch.status || master.status || 'confirmed',
      patch.transparency || master.transparency || 'opaque',
      patch.visibility || master.visibility || 'default',
      master.organizer_id || user.id,
      master.organizer_email || user.email,
      patch.reminderMinutes != null ? Number(patch.reminderMinutes) : master.reminder_minutes,
      master.is_starred ? 1 : 0,
      master.is_completed ? 1 : 0,
      master.attachment_uri || null,
      now, now,
    ],
  );

  // Drop overrides on old master that fall at or after the cut point
  await db.run('DELETE FROM events WHERE master_id = ? AND recurrence_id >= ?', [master.id, instanceUtc]);
  await db.run('DELETE FROM exdates WHERE event_id = ? AND instance_utc >= ?', [master.id, instanceUtc]);

  await recordChange(db, master.calendar_id, master.id, 'upsert', now);
  await recordChange(db, patch.calendarId || master.calendar_id, newId, 'upsert', now);

  const newMaster = await db.get('SELECT * FROM events WHERE id = ?', [newId]);
  if (patch.attendees) {
    await syncAttendeesAndCopies(db, newMaster, patch.attendees, user, true);
  }
  await replaceAlarms(db, newId, patch.alarms, newMaster.reminder_minutes);
  return { oldMasterId: master.id, newMaster };
}
