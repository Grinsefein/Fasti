import crypto from 'node:crypto';
import dns from 'node:dns';
import net from 'node:net';
import http from 'node:http';
import https from 'node:https';
import {
  isValidTimeZone,
  getZonedParts,
  zonedWallTimeToUtc,
  parseRRule,
  buildRRuleString,
  JS_DOW_TO_CAL,
} from './time.ts';

const MAX_ICS_BYTES = 5 * 1024 * 1024; // 5 MB
const MAX_IMPORT_EVENTS = 2500;
const MAX_REDIRECTS = 3;
const FETCH_TIMEOUT_MS = 10_000;

function formatIcsDate(epochMillis, isAllDay) {
  const d = new Date(Number(epochMillis));
  if (isAllDay) {
    return d.toISOString().slice(0, 10).replace(/-/g, '');
  }
  return d.toISOString().replace(/[-:]/g, '').replace(/\.\d{3}Z$/, 'Z');
}

function formatInTimeZone(epochMillis, tzId) {
  const p = getZonedParts(epochMillis, tzId);
  return `${String(p.year).padStart(4, '0')}${String(p.month).padStart(2, '0')}${String(p.day).padStart(2, '0')}T${String(p.hour).padStart(2, '0')}${String(p.minute).padStart(2, '0')}${String(p.second).padStart(2, '0')}`;
}

function escapeIcsText(str) {
  return String(str || '')
    .replace(/\\/g, '\\\\')
    .replace(/\r?\n/g, '\\n')
    .replace(/,/g, '\\,')
    .replace(/;/g, '\\;');
}

function unescapeIcsText(str) {
  return String(str || '')
    .replace(/\\n/g, '\n')
    .replace(/\\N/g, '\n')
    .replace(/\\,/g, ',')
    .replace(/\\;/g, ';')
    .replace(/\\\\/g, '\\');
}

function foldIcsLine(line) {
  if (line.length <= 75) return line;
  const out = [];
  let i = 0;
  while (i < line.length) {
    const chunkLen = i === 0 ? 75 : 74;
    out.push((i === 0 ? '' : ' ') + line.slice(i, i + chunkLen));
    i += chunkLen;
  }
  return out.join('\r\n');
}

function buildIcsCalendar({
  calendarName = 'ChronoSelf Calendars',
  events = [],
  calendarNameMap = null,
  freeBusyCalIds = null,
  defaultFreeBusy = false,
  hidePrivate = false,
  includeCalendarMeta = false,
  method = 'PUBLISH',
  attendeesByEvent = null,
  exdatesByEvent = null,
  alarmsByEvent = null,
}) {
  const lines = [
    'BEGIN:VCALENDAR',
    'VERSION:2.0',
    'PRODID:-//ChronoSelf//Self-Hosted Calendar//EN',
    'CALSCALE:GREGORIAN',
    `METHOD:${method === 'REQUEST' ? 'REQUEST' : (method === 'CANCEL' ? 'CANCEL' : 'PUBLISH')}`,
    `X-WR-CALNAME:${escapeIcsText(calendarName)}`,
  ];

  for (const e of events) {
    const isFreeBusy = defaultFreeBusy || (freeBusyCalIds && freeBusyCalIds.has(e.calendar_id));
    const isPrivate = hidePrivate && !isFreeBusy && String(e.visibility || '').toLowerCase() === 'private';
    const hideDetails = isFreeBusy || isPrivate;
    const uid = e.uid || `${e.id}@chronoself`;
    const sourceCalName = calendarNameMap ? calendarNameMap.get(e.calendar_id) : null;
    const tzId = e.time_zone_id || e.tzid || '';
    const isAllDay = Boolean(e.is_all_day || e.all_day);

    lines.push('BEGIN:VEVENT');
    lines.push(`UID:${uid.includes('@') ? uid : `${uid}@chronoself`}`);
    lines.push(`DTSTAMP:${formatIcsDate(e.updated_at || Date.now(), false)}`);
    if (Number(e.sequence || 0) > 0) {
      lines.push(`SEQUENCE:${Number(e.sequence)}`);
    }
    if (e.recurrence_id != null) {
      lines.push(`RECURRENCE-ID:${formatIcsDate(Number(e.recurrence_id), isAllDay)}`);
    }

    if (isAllDay) {
      if (e.start_date && e.end_date) {
        lines.push(`DTSTART;VALUE=DATE:${String(e.start_date).replace(/-/g, '')}`);
        lines.push(`DTEND;VALUE=DATE:${String(e.end_date).replace(/-/g, '')}`);
      } else {
        lines.push(`DTSTART;VALUE=DATE:${formatIcsDate(e.start_epoch_millis, true)}`);
        const endMs = Number(e.end_epoch_millis);
        const startMs = Number(e.start_epoch_millis);
        const endExclusive = endMs >= startMs ? endMs + 86_400_000 : startMs + 86_400_000;
        lines.push(`DTEND;VALUE=DATE:${formatIcsDate(endExclusive, true)}`);
      }
    } else if (tzId && tzId !== 'UTC' && isValidTimeZone(tzId)) {
      lines.push(`DTSTART;TZID=${tzId}:${formatInTimeZone(e.start_epoch_millis, tzId)}`);
      lines.push(`DTEND;TZID=${tzId}:${formatInTimeZone(e.end_epoch_millis, tzId)}`);
    } else {
      lines.push(`DTSTART:${formatIcsDate(e.start_epoch_millis, false)}`);
      lines.push(`DTEND:${formatIcsDate(e.end_epoch_millis, false)}`);
    }

    lines.push(`SUMMARY:${escapeIcsText(hideDetails ? 'Busy' : e.title)}`);
    if (!hideDetails && e.description) lines.push(`DESCRIPTION:${escapeIcsText(e.description)}`);
    if (!hideDetails && e.location) lines.push(`LOCATION:${escapeIcsText(e.location)}`);
    if (!hideDetails && e.meeting_url) lines.push(`URL:${e.meeting_url}`);
    if (!hideDetails && e.status) lines.push(`STATUS:${String(e.status).toUpperCase()}`);
    if (!hideDetails && e.transparency) lines.push(`TRANSP:${String(e.transparency).toUpperCase()}`);
    if (!hideDetails && e.visibility && e.visibility !== 'default') lines.push(`CLASS:${String(e.visibility).toUpperCase()}`);

    if (includeCalendarMeta && sourceCalName) {
      lines.push(`CATEGORIES:${escapeIcsText(sourceCalName)}`);
      lines.push(`X-CHRONOSELF-CALENDAR:${escapeIcsText(sourceCalName)}`);
    }

    if (!hideDetails && e.organizer_email) {
      lines.push(`ORGANIZER:mailto:${e.organizer_email}`);
    }
    if (!hideDetails && attendeesByEvent && attendeesByEvent.has(e.id)) {
      for (const att of attendeesByEvent.get(e.id)) {
        const ps = String(att.partstat || 'needs-action').toUpperCase();
        const role = String(att.role || 'REQ-PARTICIPANT').toUpperCase();
        lines.push(`ATTENDEE;ROLE=${role};PARTSTAT=${ps};RSVP=TRUE:mailto:${att.email}`);
      }
    }

    const rruleStr = e.rrule && e.rrule.trim()
      ? e.rrule.replace(/^RRULE:/i, '')
      : buildRRuleString(parseRRule(null, e));
    if (rruleStr) {
      lines.push(`RRULE:${rruleStr}`);
    }

    const exSet = new Set();
    if (e.exception_dates) {
      String(e.exception_dates)
        .split(',')
        .map((d) => d.trim().replace(/-/g, ''))
        .filter((d) => /^\d{8}$/.test(d))
        .forEach((d) => exSet.add(d));
    }
    if (exdatesByEvent && exdatesByEvent.has(e.id)) {
      exdatesByEvent.get(e.id).forEach((utcMs) => {
        exSet.add(formatIcsDate(Number(utcMs), true));
      });
    }
    if (exSet.size > 0) {
      lines.push(`EXDATE;VALUE=DATE:${Array.from(exSet).sort().join(',')}`);
    }

    if (!hideDetails) {
      const alarms = alarmsByEvent && alarmsByEvent.has(e.id)
        ? alarmsByEvent.get(e.id)
        : (Number(e.reminder_minutes || 0) > 0 ? [{ minutes_before: Number(e.reminder_minutes), method: 'push' }] : []);
      for (const al of alarms) {
        if (Number(al.minutes_before) > 0) {
          lines.push('BEGIN:VALARM');
          lines.push('ACTION:DISPLAY');
          lines.push(`TRIGGER:-PT${Number(al.minutes_before)}M`);
          lines.push(`DESCRIPTION:${escapeIcsText(e.title)}`);
          lines.push('END:VALARM');
        }
      }
    }

    lines.push('END:VEVENT');
  }

  lines.push('END:VCALENDAR');
  return lines.map(foldIcsLine).join('\r\n') + '\r\n';
}

function unfoldIcsLines(raw) {
  const normalized = String(raw || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n');
  const lines = normalized.split('\n');
  const unfolded = [];
  for (const line of lines) {
    if ((line.startsWith(' ') || line.startsWith('\t')) && unfolded.length > 0) {
      unfolded[unfolded.length - 1] += line.slice(1);
    } else if (line.trim().length > 0) {
      unfolded.push(line);
    }
  }
  return unfolded;
}

function parseIcsDateTime(value, isDateOnly, tzId) {
  const v = String(value || '').trim();
  if (isDateOnly || /^\d{8}$/.test(v)) {
    const m = /^(\d{4})(\d{2})(\d{2})/.exec(v);
    if (!m) return null;
    const dateStr = `${m[1]}-${m[2]}-${m[3]}`;
    const ms = Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]), 0, 0, 0);
    return { ms, isAllDay: true, dateStr };
  }
  const utcMatch = /^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})Z$/i.exec(v);
  if (utcMatch) {
    const ms = Date.UTC(
      Number(utcMatch[1]), Number(utcMatch[2]) - 1, Number(utcMatch[3]),
      Number(utcMatch[4]), Number(utcMatch[5]), Number(utcMatch[6])
    );
    return { ms, isAllDay: false, dateStr: null };
  }
  const localMatch = /^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})?/.exec(v);
  if (localMatch) {
    const ms = zonedWallTimeToUtc(
      Number(localMatch[1]), Number(localMatch[2]), Number(localMatch[3]),
      Number(localMatch[4]), Number(localMatch[5]), Number(localMatch[6] || 0),
      tzId
    );
    return { ms, isAllDay: false, dateStr: null };
  }
  return null;
}

function parseTriggerMinutes(raw) {
  const cleaned = String(raw || '').trim().toUpperCase().replace(/^-/, '');
  const m = /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?)?/.exec(cleaned);
  if (!m || (!m[1] && !m[2] && !m[3])) return null;
  return Number(m[1] || 0) * 1440 + Number(m[2] || 0) * 60 + Number(m[3] || 0);
}

function parseIcs(rawIcs) {
  const text = String(rawIcs || '');
  if (Buffer.byteLength(text, 'utf8') > MAX_ICS_BYTES) {
    throw new Error('ICS file is too large (max 5 MB).');
  }
  const lines = unfoldIcsLines(text);
  let hasVCalendar = false;
  let calendarName = '';
  let inEvent = false;
  let inAlarm = false;
  let cur = null;
  const events = [];

  const resetEvent = () => ({
    uid: '',
    summary: '',
    description: '',
    location: '',
    meetingUrl: '',
    start: null,
    end: null,
    timeZoneId: '',
    rrule: '',
    recurrenceRule: 'NONE',
    recurrenceInterval: 1,
    recurrenceDaysOfWeek: '',
    byMonthDay: '',
    recurrenceUntilEpochMillis: null,
    recurrenceCount: null,
    exDates: new Set(),
    attendees: [],
    alarms: [],
    reminderMinutes: 15,
    hasAlarm: false,
    status: 'confirmed',
    transparency: 'opaque',
    visibility: 'default',
    sequence: 0,
    organizerEmail: '',
  });

  for (const line of lines) {
    const upper = line.toUpperCase();
    if (upper === 'BEGIN:VCALENDAR') { hasVCalendar = true; continue; }
    if (upper === 'BEGIN:VEVENT') { inEvent = true; inAlarm = false; cur = resetEvent(); continue; }
    if (upper === 'END:VEVENT') {
      if (inEvent && cur && cur.start && events.length < MAX_IMPORT_EVENTS) {
        const startMs = cur.start.ms;
        const isAllDay = cur.start.isAllDay;
        const rawEndMs = cur.end ? cur.end.ms : startMs + (isAllDay ? 86_340_000 : 3_600_000);
        let endMs = rawEndMs;
        let endDate = cur.end && cur.end.dateStr ? cur.end.dateStr : null;
        if (isAllDay && rawEndMs > startMs && (rawEndMs - startMs) % 86_400_000 === 0) {
          endMs = rawEndMs - 60_000;
        } else if (rawEndMs <= startMs) {
          endMs = startMs + 3_600_000;
        }
        events.push({
          uid: cur.uid,
          title: unescapeIcsText(cur.summary).trim() || '(Imported event)',
          description: unescapeIcsText(cur.description).trim(),
          location: unescapeIcsText(cur.location).trim(),
          meetingUrl: cur.meetingUrl,
          startEpochMillis: startMs,
          endEpochMillis: endMs,
          startDate: isAllDay ? cur.start.dateStr : null,
          endDate: isAllDay ? (endDate || cur.start.dateStr) : null,
          isAllDay,
          timeZoneId: isValidTimeZone(cur.timeZoneId) ? cur.timeZoneId : 'UTC',
          rrule: cur.rrule,
          recurrenceRule: cur.recurrenceRule,
          recurrenceInterval: cur.recurrenceInterval,
          recurrenceDaysOfWeek: cur.recurrenceDaysOfWeek,
          byMonthDay: cur.byMonthDay,
          recurrenceUntilEpochMillis: cur.recurrenceUntilEpochMillis,
          recurrenceCount: cur.recurrenceCount,
          exceptionDates: Array.from(cur.exDates).sort().join(','),
          attendees: cur.attendees,
          alarms: cur.alarms,
          reminderMinutes: cur.hasAlarm ? cur.reminderMinutes : 0,
          status: cur.status,
          transparency: cur.transparency,
          visibility: cur.visibility,
          sequence: cur.sequence,
          organizerEmail: cur.organizerEmail,
        });
      }
      inEvent = false;
      inAlarm = false;
      cur = null;
      continue;
    }
    if (upper === 'BEGIN:VALARM') { if (inEvent) inAlarm = true; continue; }
    if (upper === 'END:VALARM') { inAlarm = false; continue; }

    const colonIdx = line.indexOf(':');
    if (colonIdx <= 0) continue;
    const keyPart = line.slice(0, colonIdx);
    const valuePart = line.slice(colonIdx + 1).trim();
    const keySegments = keyPart.split(';');
    const baseKey = keySegments[0].toUpperCase();
    const params = keySegments.slice(1);
    const getParam = (name) => {
      const prefix = name.toUpperCase() + '=';
      const found = params.find((p) => p.toUpperCase().startsWith(prefix));
      return found ? found.slice(prefix.length).replace(/^"|"$/g, '') : '';
    };
    const tzParam = getParam('TZID');
    const isDateOnly = params.some((p) => p.toUpperCase() === 'VALUE=DATE') || /^\d{8}$/.test(valuePart);

    if (!inEvent) {
      if (baseKey === 'X-WR-CALNAME' && !calendarName) {
        calendarName = unescapeIcsText(valuePart).trim().slice(0, 60);
      }
      continue;
    }
    if (inAlarm) {
      if (baseKey === 'TRIGGER') {
        const mins = parseTriggerMinutes(valuePart);
        if (mins != null && Number.isFinite(mins)) {
          cur.reminderMinutes = mins;
          cur.hasAlarm = true;
          cur.alarms.push({ minutesBefore: mins, method: 'push' });
        }
      }
      continue;
    }

    switch (baseKey) {
      case 'UID': cur.uid = valuePart; break;
      case 'SUMMARY': cur.summary = valuePart; break;
      case 'DESCRIPTION': cur.description = valuePart; break;
      case 'LOCATION': cur.location = valuePart; break;
      case 'URL':
        if (/^https?:\/\//i.test(valuePart)) cur.meetingUrl = valuePart;
        break;
      case 'STATUS': cur.status = valuePart.toLowerCase(); break;
      case 'TRANSP': cur.transparency = valuePart.toLowerCase(); break;
      case 'CLASS': cur.visibility = valuePart.toLowerCase(); break;
      case 'SEQUENCE': cur.sequence = Math.max(0, Number(valuePart) || 0); break;
      case 'ORGANIZER': cur.organizerEmail = valuePart.replace(/^mailto:/i, '').trim().toLowerCase(); break;
      case 'ATTENDEE': {
        const email = valuePart.replace(/^mailto:/i, '').trim().toLowerCase();
        if (email.includes('@')) {
          cur.attendees.push({
            email,
            role: getParam('ROLE') || 'REQ-PARTICIPANT',
            partstat: (getParam('PARTSTAT') || 'needs-action').toLowerCase(),
          });
        }
        break;
      }
      case 'DTSTART':
        if (tzParam) cur.timeZoneId = tzParam;
        cur.start = parseIcsDateTime(valuePart, isDateOnly, tzParam || null);
        break;
      case 'DTEND':
        cur.end = parseIcsDateTime(valuePart, isDateOnly, tzParam || cur.timeZoneId || null);
        break;
      case 'RRULE': {
        try {
          const parsed = parseRRule(valuePart);
          if (parsed) {
            cur.rrule = buildRRuleString(parsed);
            cur.recurrenceRule = ['DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY'].includes(parsed.freq) ? parsed.freq : 'NONE';
            cur.recurrenceInterval = parsed.interval;
            cur.recurrenceCount = parsed.count;
            cur.recurrenceUntilEpochMillis = parsed.untilUtc;
            if (parsed.byDay.length) {
              cur.recurrenceDaysOfWeek = Array.from(new Set(parsed.byDay.map((b) => JS_DOW_TO_CAL[b.dow]))).sort().join(',');
            }
            if (parsed.byMonthDay.length) {
              cur.byMonthDay = parsed.byMonthDay.join(',');
            }
          }
        } catch {
          // Skip invalid unbounded sub-daily rule safely
        }
        break;
      }
      case 'EXDATE':
        valuePart.split(',').forEach((token) => {
          const m = /^(\d{4})(\d{2})(\d{2})/.exec(token.trim());
          if (m) cur.exDates.add(`${m[1]}-${m[2]}-${m[3]}`);
        });
        break;
      default: break;
    }
  }

  if (!hasVCalendar) {
    throw new Error('Input does not look like a valid iCalendar (.ics) file.');
  }
  return { calendarName, events };
}

function isBlockedIPv4(ip) {
  const parts = ip.split('.').map(Number);
  if (parts.length !== 4 || parts.some((n) => Number.isNaN(n) || n < 0 || n > 255)) return true;
  const [a, b] = parts;
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 100 && b >= 64 && b <= 127) return true;
  if (a === 169 && b === 254) return true;
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 192 && b === 168) return true;
  if (a === 192 && b === 0 && (parts[2] === 0 || parts[2] === 2)) return true;
  if (a === 198 && (b === 18 || b === 19)) return true;
  if (a >= 224) return true;
  return false;
}

function isBlockedIPv6(ip) {
  const lower = ip.toLowerCase().split('%')[0];
  if (lower === '::' || lower === '::1') return true;
  if (lower.startsWith('::ffff:')) {
    const v4 = lower.slice(7);
    return net.isIPv4(v4) ? isBlockedIPv4(v4) : true;
  }
  if (lower.startsWith('fc') || lower.startsWith('fd')) return true;
  if (/^fe[89ab]/.test(lower)) return true;
  if (lower.startsWith('ff') || lower.startsWith('2001:db8:')) return true;
  return false;
}

function isBlockedIp(ip) {
  const family = net.isIP(ip);
  if (family === 4) return isBlockedIPv4(ip);
  if (family === 6) return isBlockedIPv6(ip);
  return true;
}

function normalizeFeedUrl(rawUrl) {
  let cleaned = String(rawUrl || '').trim();
  if (!cleaned) throw new Error('Feed URL is required.');
  if (/^webcals:\/\//i.test(cleaned)) cleaned = 'https://' + cleaned.slice('webcals://'.length);
  else if (/^webcal:\/\//i.test(cleaned)) cleaned = 'http://' + cleaned.slice('webcal://'.length);
  let parsed;
  try { parsed = new URL(cleaned); } catch { throw new Error('Please enter a valid http(s) or webcal URL.'); }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new Error('Only http://, https://, webcal://, and webcals:// URLs are supported.');
  }
  if (parsed.username || parsed.password) {
    throw new Error('Embedded credentials in feed URLs are not allowed. Use the HTTP Basic Auth fields instead.');
  }
  const hostname = parsed.hostname.toLowerCase().replace(/^\[|\]$/g, '');
  if (!hostname || hostname === 'localhost' || hostname.endsWith('.localhost') || hostname.endsWith('.local')) {
    throw new Error('Private or local network feed URLs are not allowed.');
  }
  return { parsed, hostname };
}

function deriveFeedEncryptionKey(secret) {
  if (!secret || typeof secret !== 'string') {
    throw new Error('Server encryption secret is not configured.');
  }
  return crypto.createHash('sha256').update(`chronoself:feed-auth:v1:${secret}`).digest();
}

function encryptFeedSecret(plain, secret) {
  const key = deriveFeedEncryptionKey(secret);
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
  const ct = Buffer.concat([cipher.update(String(plain), 'utf8'), cipher.final()]);
  const tag = cipher.getAuthTag();
  return `v1:${iv.toString('base64')}:${tag.toString('base64')}:${ct.toString('base64')}`;
}

function decryptFeedSecret(payload, secret) {
  const raw = String(payload || '');
  const parts = raw.split(':');
  if (parts.length !== 4 || parts[0] !== 'v1') {
    throw new Error('Invalid encrypted credential format.');
  }
  const key = deriveFeedEncryptionKey(secret);
  const iv = Buffer.from(parts[1], 'base64');
  const tag = Buffer.from(parts[2], 'base64');
  const ct = Buffer.from(parts[3], 'base64');
  const decipher = crypto.createDecipheriv('aes-256-gcm', key, iv);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(ct), decipher.final()]).toString('utf8');
}

function normalizeBasicAuth(input) {
  if (!input || typeof input !== 'object') return null;
  const untrimmedUser = input.username != null ? String(input.username) : '';
  if (/[\r\n:]/.test(untrimmedUser)) {
    throw new Error('HTTP Basic Auth username cannot contain colons or line breaks.');
  }
  const rawUser = untrimmedUser.trim();
  const rawPass = input.password != null ? String(input.password) : '';
  if (!rawUser && !rawPass) return null;
  if (!rawUser) throw new Error('HTTP Basic Auth username is required when a password is provided.');
  if (!rawPass) throw new Error('HTTP Basic Auth password is required when a username is provided.');
  if (rawUser.length > 256 || rawPass.length > 1024) {
    throw new Error('HTTP Basic Auth credentials exceed maximum allowed length.');
  }
  if (/[\r\n]/.test(rawPass)) {
    throw new Error('HTTP Basic Auth password cannot contain line breaks.');
  }
  return { username: rawUser, password: rawPass };
}

function buildBasicAuthHeader(basicAuth) {
  const auth = normalizeBasicAuth(basicAuth);
  if (!auth) return null;
  return `Basic ${Buffer.from(`${auth.username}:${auth.password}`, 'utf8').toString('base64')}`;
}

function shouldForwardAuthHeader(initialOrigin, nextParsedUrl) {
  if (!initialOrigin || !nextParsedUrl || !nextParsedUrl.origin) return false;
  return nextParsedUrl.origin === initialOrigin;
}

async function resolveAndValidateHost(hostname) {
  if (net.isIP(hostname)) {
    if (isBlockedIp(hostname)) throw new Error('Private or local network IP addresses are not allowed.');
    return { address: hostname, family: net.isIP(hostname) };
  }
  let records;
  try { records = await dns.promises.lookup(hostname, { all: true, verbatim: true }); } catch {
    throw new Error('Could not resolve feed host.');
  }
  if (!records || records.length === 0) throw new Error('Could not resolve feed host.');
  for (const r of records) {
    if (isBlockedIp(r.address)) throw new Error('Private or local network feed URLs are not allowed.');
  }
  return { address: records[0].address, family: records[0].family };
}

function requestOncePinned(parsedUrl: any, resolvedIp: any, authHeader: any = null): Promise<any> {
  return new Promise((resolve, reject) => {
    const client = parsedUrl.protocol === 'https:' ? https : http;
    const headers: Record<string, string> = {
      'User-Agent': 'ChronoSelf-Calendar/3.0',
      Accept: 'text/calendar, text/plain, */*',
    };
    if (authHeader) {
      headers.Authorization = authHeader;
    }
    const req = client.request(
      parsedUrl,
      {
        method: 'GET',
        headers,
        lookup: (_host, opts, cb) => {
          if (opts && opts.all) cb(null, [{ address: resolvedIp.address, family: resolvedIp.family }]);
          else cb(null, resolvedIp.address, resolvedIp.family);
        },
        timeout: FETCH_TIMEOUT_MS,
      },
      (res) => {
        const status = res.statusCode || 0;
        if (status >= 300 && status < 400 && res.headers.location) {
          res.resume();
          resolve({ redirect: res.headers.location, status });
          return;
        }
        if (status === 401) {
          res.resume();
          reject(new Error('Feed authentication failed (HTTP 401). Check your HTTP Basic Auth username and password.'));
          return;
        }
        if (status === 403) {
          res.resume();
          reject(new Error('Feed access denied (HTTP 403). Check your HTTP Basic Auth credentials or feed permissions.'));
          return;
        }
        if (status < 200 || status >= 300) {
          res.resume();
          reject(new Error(`External feed returned HTTP ${status}.`));
          return;
        }
        const chunks = [];
        let total = 0;
        res.on('data', (chunk) => {
          total += chunk.length;
          if (total > MAX_ICS_BYTES) {
            req.destroy(new Error('External feed exceeds 5 MB limit.'));
            return;
          }
          chunks.push(chunk);
        });
        res.on('end', () => resolve({ body: Buffer.concat(chunks).toString('utf8'), status }));
        res.on('error', reject);
      }
    );
    req.on('timeout', () => req.destroy(new Error('External feed request timed out.')));
    req.on('error', reject);
    req.end();
  });
}

async function fetchExternalIcs(rawUrl: any, options: any = {}) {
  const authHeader = buildBasicAuthHeader(options && options.basicAuth);
  let currentRaw = String(rawUrl || '').trim();
  let initialOrigin = null;
  let allowAuth = Boolean(authHeader);
  for (let hop = 0; hop <= MAX_REDIRECTS; hop++) {
    const { parsed, hostname } = normalizeFeedUrl(currentRaw);
    if (hop === 0) {
      initialOrigin = parsed.origin;
    } else if (allowAuth && !shouldForwardAuthHeader(initialOrigin, parsed)) {
      allowAuth = false;
    }
    const resolvedIp = await resolveAndValidateHost(hostname);
    const result = await requestOncePinned(parsed, resolvedIp, allowAuth ? authHeader : null);
    if (result.redirect) {
      if (hop === MAX_REDIRECTS) throw new Error('Too many redirects while fetching external feed.');
      currentRaw = new URL(result.redirect, parsed).toString();
      continue;
    }
    return { body: result.body, finalUrl: parsed.toString() };
  }
  throw new Error('Failed to fetch external feed.');
}

export {
  MAX_ICS_BYTES,
  formatIcsDate,
  escapeIcsText,
  unescapeIcsText,
  buildIcsCalendar,
  parseIcs,
  normalizeFeedUrl,
  normalizeBasicAuth,
  buildBasicAuthHeader,
  shouldForwardAuthHeader,
  encryptFeedSecret,
  decryptFeedSecret,
  fetchExternalIcs,
  isBlockedIp,
};
