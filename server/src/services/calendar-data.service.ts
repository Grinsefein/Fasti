import crypto from 'node:crypto';
import type { SqliteDatabase } from '../shared/index.ts';
import { recordChange } from '../db/database.ts';
import { parseRRule } from '../utils/time.ts';
import { encryptFeedSecret, decryptFeedSecret, normalizeBasicAuth } from '../utils/ics.ts';
import { resolveSharePermissions, safeColorKey } from './calendar.service.ts';

export function escapeHtml(s: unknown): string {
  return String(s || '').replace(/[&<>"']/g, (m) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  }[m] as string));
}

export function deriveImportedEventId(userId: string, calendarId: string, rawUid: unknown, fallbackIndex: number): string {
  const base = rawUid && String(rawUid).trim()
    ? `${userId}:${calendarId}:${String(rawUid).trim()}`
    : `${userId}:${calendarId}:idx-${fallbackIndex}-${Date.now()}`;
  return `imp-${crypto.createHash('sha256').update(base).digest('hex').slice(0, 28)}`;
}

export function createCalendarHelpers(db: SqliteDatabase, feedSecret: string) {
  function extractBasicAuthFromBody(body: any): { username: string; password: string } | null {
    if (!body || typeof body !== 'object') return null;
    if (body.basicAuth && typeof body.basicAuth === 'object') {
      return normalizeBasicAuth(body.basicAuth);
    }
    if (body.authUsername !== undefined || body.authPassword !== undefined) {
      return normalizeBasicAuth({ username: body.authUsername, password: body.authPassword });
    }
    return null;
  }

  function buildFeedAuthColumns(basicAuth: { username: string; password: string } | null) {
    if (!basicAuth) {
      return { authType: null, authUsername: null, authPasswordEnc: null };
    }
    return {
      authType: 'basic',
      authUsername: basicAuth.username,
      authPasswordEnc: encryptFeedSecret(basicAuth.password, feedSecret),
    };
  }

  function loadFeedBasicAuth(feedRow: any): { username: string; password: string } | null {
    if (!feedRow || feedRow.auth_type !== 'basic' || !feedRow.auth_password_enc) return null;
    try {
      const password = decryptFeedSecret(feedRow.auth_password_enc, feedSecret);
      return { username: feedRow.auth_username || '', password };
    } catch {
      throw new Error('Stored feed credentials could not be decrypted. Please re-enter the username and password.');
    }
  }

  function serializeFeed(row: any, calendarName?: string): any {
    const hasAuth = Boolean(row.auth_type === 'basic' && row.auth_password_enc);
    return {
      id: row.id,
      calendarId: row.calendar_id,
      calendarName: calendarName || row.calendar_name || 'Calendar',
      name: row.name,
      url: row.url,
      hasAuth,
      authType: hasAuth ? 'basic' : null,
      authUsername: hasAuth ? (row.auth_username || null) : null,
      lastSyncedAt: row.last_synced_at,
      lastEventCount: Number(row.last_event_count || 0),
      lastError: row.last_error || null,
    };
  }

  function mapShareRow(row: any): any {
    return {
      id: row.id,
      email: row.shared_with_email || row.email,
      role: row.role,
      permissions: resolveSharePermissions(row.role, row.permissions_json),
      createdAt: row.created_at || row.createdAt,
    };
  }

  function mapLinkRow(row: any): any {
    return {
      id: row.id,
      calendarId: row.calendar_id,
      label: row.label,
      slug: row.slug,
      detailLevel: row.detail_level === 'FREE_BUSY' ? 'FREE_BUSY' : 'FULL',
      allowIcs: Boolean(row.allow_ics),
      allowCreate: Boolean(row.allow_create),
      allowEdit: Boolean(row.allow_edit),
      allowDelete: Boolean(row.allow_delete),
      isActive: Boolean(row.is_active),
      expiresAt: row.expires_at || null,
      createdAt: row.created_at,
      updatedAt: row.updated_at,
    };
  }

  async function getShareBundle(calendarId: string): Promise<any> {
    const cal = await db.get('SELECT public_slug FROM calendars WHERE id = ?', [calendarId]);
    const shareRows = await db.all('SELECT * FROM calendar_shares WHERE calendar_id = ? ORDER BY created_at DESC', [calendarId]);
    const linkRows = await db.all('SELECT * FROM calendar_share_links WHERE calendar_id = ? ORDER BY created_at DESC', [calendarId]);
    return {
      publicSlug: cal ? cal.public_slug || null : null,
      shares: shareRows.map(mapShareRow),
      links: linkRows.map(mapLinkRow),
    };
  }

  async function syncPrimaryPublicSlug(calendarId: string): Promise<string | null> {
    const firstActive = await db.get(
      `SELECT slug FROM calendar_share_links
       WHERE calendar_id = ? AND is_active = 1 AND (expires_at IS NULL OR expires_at > ?)
       ORDER BY created_at ASC LIMIT 1`,
      [calendarId, Date.now()],
    );
    const nextSlug = firstActive ? firstActive.slug : null;
    await db.run('UPDATE calendars SET public_slug = ?, updated_at = ? WHERE id = ?', [nextSlug, Date.now(), calendarId]);
    return nextSlug;
  }

  async function listAccessibleCalendars(user: any): Promise<any[]> {
    const owned = await db.all(
      `SELECT *, 'OWNER' AS share_role, NULL AS permissions_json
       FROM calendars WHERE user_id = ? AND deleted_at IS NULL`,
      [user.id],
    );
    const shared = await db.all(
      `SELECT c.*, cs.role AS share_role, cs.permissions_json AS permissions_json
       FROM calendars c
       INNER JOIN calendar_shares cs ON cs.calendar_id = c.id
       WHERE LOWER(cs.shared_with_email) = LOWER(?) AND c.deleted_at IS NULL`,
      [user.email],
    );
    const map = new Map<string, any>();
    [...owned, ...shared].forEach((c) => { if (!map.has(c.id)) map.set(c.id, c); });
    return Array.from(map.values());
  }

  async function upsertImportedEvents(opts: { user: any; calendarId: string; colorKey: any; parsedEvents: any[] }): Promise<{ importedCount: number; updatedCount: number }> {
    const { user, calendarId, colorKey, parsedEvents } = opts;
    const now = Date.now();
    let importedCount = 0;
    let updatedCount = 0;
    db.exec('BEGIN');
    try {
      for (let i = 0; i < parsedEvents.length; i++) {
        const ev = parsedEvents[i];
        const eventId = deriveImportedEventId(user.id, calendarId, ev.uid, i);
        const existing = await db.get('SELECT id, user_id, calendar_id FROM events WHERE id = ?', [eventId]);
        const rruleParsed = (() => {
          try {
            return parseRRule(ev.rrule, {
              recurrence_rule: ev.recurrenceRule,
              recurrence_interval: ev.recurrenceInterval,
              recurrence_days_of_week: ev.recurrenceDaysOfWeek,
              by_month_day: ev.byMonthDay,
              recurrence_count: ev.recurrenceCount,
              until_utc: ev.recurrenceUntilEpochMillis,
            });
          } catch { return null; }
        })();
        const untilUtc = rruleParsed ? rruleParsed.untilUtc : null;
        if (existing) {
          if (existing.user_id !== user.id && existing.calendar_id !== calendarId) continue;
          await db.run(
            `UPDATE events SET
               title = ?, description = ?, location = ?, meeting_url = ?,
               start_epoch_millis = ?, end_epoch_millis = ?, start_date = ?, end_date = ?, is_all_day = ?,
               recurrence_rule = ?, rrule = ?, recurrence_interval = ?, recurrence_days_of_week = ?, by_month_day = ?,
               recurrence_until_epoch_millis = ?, until_utc = ?, recurrence_count = ?, exception_dates = ?,
               time_zone_id = ?, reminder_minutes = ?, status = ?, transparency = ?, visibility = ?,
               sequence = ?, updated_at = ?, deleted_at = NULL
             WHERE id = ?`,
            [
              ev.title, ev.description || '', ev.location || '', ev.meetingUrl || '',
              Number(ev.startEpochMillis), Number(ev.endEpochMillis), ev.startDate || null, ev.endDate || null, ev.isAllDay ? 1 : 0,
              ev.recurrenceRule || 'NONE', ev.rrule || '', Math.max(1, Number(ev.recurrenceInterval || 1)),
              String(ev.recurrenceDaysOfWeek || ''), String(ev.byMonthDay || ''),
              untilUtc, untilUtc, ev.recurrenceCount != null ? Number(ev.recurrenceCount) : null,
              String(ev.exceptionDates || ''), ev.timeZoneId || 'UTC', Number(ev.reminderMinutes ?? 0),
              ev.status || 'confirmed', ev.transparency || 'opaque', ev.visibility || 'default',
              Number(ev.sequence || 0), now, eventId,
            ],
          );
          updatedCount++;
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
             ) VALUES (?, ?, ?, ?, NULL, NULL, NULL, ?, ?, ?, ?, 'EVENT', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, '', ?, ?, ?, ?, ?, ?, ?, 0, 0, NULL, ?, ?, NULL)`,
            [
              eventId, user.id, calendarId, ev.uid || eventId,
              ev.title, ev.description || '', ev.location || '', ev.meetingUrl || '',
              Number(ev.startEpochMillis), Number(ev.endEpochMillis), ev.startDate || null, ev.endDate || null, ev.isAllDay ? 1 : 0, safeColorKey(colorKey),
              ev.recurrenceRule || 'NONE', ev.rrule || '', Math.max(1, Number(ev.recurrenceInterval || 1)),
              String(ev.recurrenceDaysOfWeek || ''), String(ev.byMonthDay || ''),
              untilUtc, untilUtc, ev.recurrenceCount != null ? Number(ev.recurrenceCount) : null, String(ev.exceptionDates || ''),
              ev.timeZoneId || 'UTC', ev.status || 'confirmed', ev.transparency || 'opaque', ev.visibility || 'default',
              user.id, ev.organizerEmail || user.email, Number(ev.sequence || 0), Number(ev.reminderMinutes ?? 0), now, now,
            ],
          );
          importedCount++;
        }
        await recordChange(db, calendarId, eventId, 'upsert', now);
      }
      await db.run('UPDATE calendars SET updated_at = ? WHERE id = ?', [now, calendarId]);
      db.exec('COMMIT');
    } catch (err) {
      db.exec('ROLLBACK');
      throw err;
    }
    return { importedCount, updatedCount };
  }

  async function resolvePublicLink(slug: string): Promise<any> {
    const link = await db.get('SELECT * FROM calendar_share_links WHERE slug = ?', [slug]);
    if (link) {
      if (!link.is_active) return { errorStatus: 403, errorMessage: 'This share link has been paused or disabled.' };
      if (link.expires_at && Number(link.expires_at) <= Date.now()) {
        return { errorStatus: 410, errorMessage: 'This share link has expired.' };
      }
      const cal = await db.get('SELECT * FROM calendars WHERE id = ? AND deleted_at IS NULL', [link.calendar_id]);
      if (!cal) return { errorStatus: 404, errorMessage: 'Calendar not found.' };
      return { calendar: cal, link: mapLinkRow(link) };
    }
    const cal = await db.get('SELECT * FROM calendars WHERE public_slug = ? AND deleted_at IS NULL', [slug]);
    if (!cal) return { errorStatus: 404, errorMessage: 'Shared calendar link not found.' };
    return {
      calendar: cal,
      link: {
        id: cal.id, calendarId: cal.id, label: 'Public link', slug,
        detailLevel: 'FULL', allowIcs: true, allowCreate: false, allowEdit: false, allowDelete: false, isActive: true, expiresAt: null,
      },
    };
  }

  return {
    extractBasicAuthFromBody,
    buildFeedAuthColumns,
    loadFeedBasicAuth,
    serializeFeed,
    mapShareRow,
    mapLinkRow,
    getShareBundle,
    syncPrimaryPublicSlug,
    listAccessibleCalendars,
    upsertImportedEvents,
    resolvePublicLink,
  };
}

export type CalendarHelpers = ReturnType<typeof createCalendarHelpers>;
