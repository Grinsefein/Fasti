const MAX_EXPANSION_INSTANCES = 5000;
const DAY_MS = 86_400_000;

const ICS_TO_JS_DOW = { SU: 0, MO: 1, TU: 2, WE: 3, TH: 4, FR: 5, SA: 6 };
const JS_DOW_TO_ICS = ['SU', 'MO', 'TU', 'WE', 'TH', 'FR', 'SA'];
const CAL_DOW_TO_JS = { '1': 0, '2': 1, '3': 2, '4': 3, '5': 4, '6': 5, '7': 6 };
const JS_DOW_TO_CAL = { 0: '1', 1: '2', 2: '3', 3: '4', 4: '5', 5: '6', 6: '7' };

function isValidTimeZone(tzId) {
  if (!tzId || typeof tzId !== 'string') return false;
  try {
    Intl.DateTimeFormat('en-US', { timeZone: tzId });
    return true;
  } catch {
    return false;
  }
}

function getZonedParts(epochMillis, tzId) {
  const safeTz = isValidTimeZone(tzId) ? tzId : 'UTC';
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: safeTz,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(new Date(Number(epochMillis)));
  const num = (t) => Number((parts.find((p) => p.type === t) || {}).value || 0);
  return {
    year: num('year'),
    month: num('month'),
    day: num('day'),
    hour: num('hour') === 24 ? 0 : num('hour'),
    minute: num('minute'),
    second: num('second'),
  };
}

function offsetAtMillis(epochMillis, tzId) {
  const p = getZonedParts(epochMillis, tzId);
  const asUtc = Date.UTC(p.year, p.month - 1, p.day, p.hour, p.minute, p.second);
  return asUtc - epochMillis;
}

function zonedWallTimeToUtc(year, month, day, hour, minute, second, tzId) {
  const utcGuess = Date.UTC(year, month - 1, day, hour, minute, second);
  if (!tzId || tzId.toUpperCase() === 'UTC' || !isValidTimeZone(tzId)) {
    return utcGuess;
  }
  const firstOffset = offsetAtMillis(utcGuess, tzId);
  const refined = utcGuess - firstOffset;
  const secondOffset = offsetAtMillis(refined, tzId);
  return utcGuess - secondOffset;
}

function isLeapYear(year) {
  return (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0;
}

function daysInMonth(year, month) {
  return [31, isLeapYear(year) ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31][month - 1];
}

function parseIsoDate(str) {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(str || '').trim());
  if (!m) return null;
  return { year: Number(m[1]), month: Number(m[2]), day: Number(m[3]) };
}

function formatIsoDate(year, month, day) {
  return `${String(year).padStart(4, '0')}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
}

function dateToEpochDay(d) {
  return Math.floor(Date.UTC(d.year, d.month - 1, d.day) / DAY_MS);
}

function epochDayToDate(epochDay) {
  const dt = new Date(epochDay * DAY_MS);
  return { year: dt.getUTCFullYear(), month: dt.getUTCMonth() + 1, day: dt.getUTCDate() };
}

function addDaysToDate(d, delta) {
  return epochDayToDate(dateToEpochDay(d) + delta);
}

function dateDayOfWeek(d) {
  return new Date(Date.UTC(d.year, d.month - 1, d.day)).getUTCDay(); // 0=Sun..6=Sat
}

function compareDates(a, b) {
  return dateToEpochDay(a) - dateToEpochDay(b);
}

function parseRRule(rawRrule: any, eventFallback: any = null) {
  const tokens: Record<string, string> = {};
  if (rawRrule && typeof rawRrule === 'string') {
    rawRrule.replace(/^RRULE:/i, '').split(';').forEach((part) => {
      const eq = part.indexOf('=');
      if (eq > 0) {
        tokens[part.slice(0, eq).trim().toUpperCase()] = part.slice(eq + 1).trim();
      }
    });
  }
  let freq = (tokens.FREQ || '').toUpperCase();
  if (!freq && eventFallback && eventFallback.recurrence_rule && eventFallback.recurrence_rule !== 'NONE') {
    freq = String(eventFallback.recurrence_rule).toUpperCase();
  }
  if (!freq || freq === 'NONE') return null;

  const interval = Math.max(1, Number(tokens.INTERVAL || (eventFallback && eventFallback.recurrence_interval) || 1));
  const count = tokens.COUNT
    ? Number(tokens.COUNT)
    : (eventFallback && eventFallback.recurrence_count ? Number(eventFallback.recurrence_count) : null);

  let untilUtc = null;
  if (tokens.UNTIL) {
    const u = tokens.UNTIL;
    if (/^\d{8}$/.test(u)) {
      untilUtc = Date.UTC(Number(u.slice(0, 4)), Number(u.slice(4, 6)) - 1, Number(u.slice(6, 8)), 23, 59, 59, 999);
    } else if (/^\d{8}T\d{6}Z$/i.test(u)) {
      untilUtc = Date.UTC(
        Number(u.slice(0, 4)), Number(u.slice(4, 6)) - 1, Number(u.slice(6, 8)),
        Number(u.slice(9, 11)), Number(u.slice(11, 13)), Number(u.slice(13, 15))
      );
    } else if (/^\d{8}T\d{6}$/.test(u)) {
      untilUtc = Date.UTC(
        Number(u.slice(0, 4)), Number(u.slice(4, 6)) - 1, Number(u.slice(6, 8)),
        Number(u.slice(9, 11)), Number(u.slice(11, 13)), Number(u.slice(13, 15))
      );
    }
  } else if (eventFallback && (eventFallback.until_utc != null || eventFallback.recurrence_until_epoch_millis != null)) {
    const raw = eventFallback.until_utc != null ? eventFallback.until_utc : eventFallback.recurrence_until_epoch_millis;
    if (raw != null) untilUtc = Number(raw);
  }

  // Guard: reject unbounded sub-daily rules
  if (['HOURLY', 'MINUTELY', 'SECONDLY'].includes(freq) && !untilUtc && !count) {
    throw new Error('Sub-daily recurrence rules must specify UNTIL or COUNT.');
  }

  let byDay = [];
  if (tokens.BYDAY) {
    byDay = tokens.BYDAY.split(',').map((item) => {
      const m = /^([+-]?\d+)?(SU|MO|TU|WE|TH|FR|SA)$/i.exec(item.trim());
      if (!m) return null;
      return { ord: m[1] ? Number(m[1]) : null, dow: ICS_TO_JS_DOW[m[2].toUpperCase()] };
    }).filter(Boolean);
  } else if (freq === 'WEEKLY' && eventFallback && eventFallback.recurrence_days_of_week) {
    byDay = String(eventFallback.recurrence_days_of_week)
      .split(',')
      .map((c) => CAL_DOW_TO_JS[c.trim()])
      .filter((n) => n !== undefined)
      .map((dow) => ({ ord: null, dow }));
  }

  let byMonthDay = [];
  if (tokens.BYMONTHDAY) {
    byMonthDay = tokens.BYMONTHDAY.split(',')
      .map((x) => Number(x.trim()))
      .filter((n) => Number.isInteger(n) && n !== 0 && n >= -31 && n <= 31);
  } else if (eventFallback && eventFallback.by_month_day) {
    byMonthDay = String(eventFallback.by_month_day)
      .split(',')
      .map((x) => Number(x.trim()))
      .filter((n) => Number.isInteger(n) && n !== 0 && n >= -31 && n <= 31);
  }

  let bySetPos = [];
  if (tokens.BYSETPOS) {
    bySetPos = tokens.BYSETPOS.split(',')
      .map((x) => Number(x.trim()))
      .filter((n) => Number.isInteger(n) && n !== 0);
  }

  return {
    freq,
    interval,
    count: Number.isInteger(count) && count > 0 ? count : null,
    untilUtc,
    byDay,
    byMonthDay,
    bySetPos,
  };
}

function buildRRuleString(parsed) {
  if (!parsed || !parsed.freq || parsed.freq === 'NONE') return '';
  const parts = [`FREQ=${parsed.freq}`];
  if (parsed.interval && parsed.interval > 1) parts.push(`INTERVAL=${parsed.interval}`);
  if (parsed.byDay && parsed.byDay.length) {
    parts.push('BYDAY=' + parsed.byDay.map((d) => `${d.ord || ''}${JS_DOW_TO_ICS[d.dow]}`).join(','));
  }
  if (parsed.byMonthDay && parsed.byMonthDay.length) {
    parts.push('BYMONTHDAY=' + parsed.byMonthDay.join(','));
  }
  if (parsed.bySetPos && parsed.bySetPos.length) {
    parts.push('BYSETPOS=' + parsed.bySetPos.join(','));
  }
  if (parsed.count && parsed.count > 0) {
    parts.push(`COUNT=${parsed.count}`);
  } else if (parsed.untilUtc != null) {
    const iso = new Date(Number(parsed.untilUtc)).toISOString().replace(/[-:]/g, '').replace(/\.\d{3}Z$/, 'Z');
    parts.push(`UNTIL=${iso}`);
  }
  return parts.join(';');
}

function applyBySetPos(candidates, bySetPos) {
  if (!bySetPos || !bySetPos.length) return candidates;
  const out = [];
  for (const pos of bySetPos) {
    const idx = pos > 0 ? pos - 1 : candidates.length + pos;
    if (idx >= 0 && idx < candidates.length) out.push(candidates[idx]);
  }
  return Array.from(new Map(out.map((d) => [dateToEpochDay(d), d])).values())
    .sort(compareDates);
}

function monthCandidates(year, month, rule, baseDay) {
  const maxDay = daysInMonth(year, month);
  let candidates: any[] = [];

  if (rule.byMonthDay && rule.byMonthDay.length) {
    const days = new Set<number>();
    for (const md of rule.byMonthDay) {
      const target = Number(md) > 0 ? Number(md) : maxDay + Number(md) + 1;
      if (target >= 1 && target <= maxDay) days.add(target);
    }
    candidates = Array.from(days).sort((a, b) => a - b).map((day) => ({ year, month, day }));
  } else if (rule.byDay && rule.byDay.length) {
    const matched = [];
    for (let day = 1; day <= maxDay; day++) {
      const d = { year, month, day };
      const dow = dateDayOfWeek(d);
      for (const spec of rule.byDay) {
        if (spec.dow !== dow) continue;
        if (spec.ord == null) {
          matched.push(d);
        } else if (spec.ord > 0) {
          const nth = Math.floor((day - 1) / 7) + 1;
          if (nth === spec.ord) matched.push(d);
        } else {
          const revNth = Math.floor((maxDay - day) / 7) + 1;
          if (-revNth === spec.ord) matched.push(d);
        }
      }
    }
    candidates = matched.sort(compareDates);
  } else {
    if (baseDay <= maxDay) {
      candidates = [{ year, month, day: baseDay }];
    }
  }
  return applyBySetPos(candidates, rule.bySetPos);
}

/**
 * Expands a master event into concrete occurrences inside [fromUtc, toUtc].
 * Supports:
 * - UTC instants + IANA tzid (wall-clock preserved across EU/US DST transitions)
 * - Plain zone-less all-day start_date / end_date (exclusive end)
 * - EXDATE exclusions (epoch millis OR ISO date strings)
 * - Single-instance overrides keyed by recurrence_id (UTC) or original start date
 * - Guards: MAX_EXPANSION_INSTANCES (5000) and bounded loops
 */
function expandEventOccurrences(master: any, fromUtc: number, toUtc: number, options: any = {}) {
  const exdateSet = new Set();
  for (const ex of (options.exdates || [])) {
    if (ex != null && ex !== '') exdateSet.add(String(ex));
  }
  const overrides = options.overrides || [];
  const cap = Math.min(options.maxInstances || MAX_EXPANSION_INSTANCES, MAX_EXPANSION_INSTANCES);

  if (master.exception_dates) {
    String(master.exception_dates).split(',').map((s) => s.trim()).filter(Boolean).forEach((s) => exdateSet.add(s));
  }

  const overrideByRecId = new Map<number, any>();
  for (const ov of overrides) {
    if (ov.recurrence_id != null) overrideByRecId.set(Number(ov.recurrence_id), ov);
  }
  const handledOverrideRecIds = new Set<number>();

  const isAllDay = Boolean(master.all_day || master.is_all_day);
  const tzId = isValidTimeZone(master.tzid || master.time_zone_id)
    ? (master.tzid || master.time_zone_id)
    : 'UTC';

  const rule = parseRRule(master.rrule, master);

  // Determine base start/end
  let baseStartDate = parseIsoDate(master.start_date);
  let baseEndDate = parseIsoDate(master.end_date);
  let startUtc = Number(master.start_utc != null ? master.start_utc : master.start_epoch_millis);
  let endUtc = Number(master.end_utc != null ? master.end_utc : master.end_epoch_millis);

  if (isAllDay) {
    if (!baseStartDate) {
      const p = getZonedParts(startUtc, tzId);
      baseStartDate = { year: p.year, month: p.month, day: p.day };
    }
    if (!baseEndDate) {
      const ep = getZonedParts(endUtc, tzId);
      const inclusiveEnd = { year: ep.year, month: ep.month, day: ep.day };
      baseEndDate = addDaysToDate(inclusiveEnd, compareDates(inclusiveEnd, baseStartDate) >= 0 ? 1 : 0);
      if (compareDates(baseEndDate, baseStartDate) <= 0) {
        baseEndDate = addDaysToDate(baseStartDate, 1);
      }
    }
    startUtc = Date.UTC(baseStartDate.year, baseStartDate.month - 1, baseStartDate.day);
    endUtc = Date.UTC(baseEndDate.year, baseEndDate.month - 1, baseEndDate.day);
  }

  const durationMs = Math.max(isAllDay ? DAY_MS : 60_000, endUtc - startUtc);
  const allDaySpanDays = isAllDay ? Math.max(1, dateToEpochDay(baseEndDate) - dateToEpochDay(baseStartDate)) : 1;

  const isExcluded = (occStartUtc, occDateStr) => {
    if (exdateSet.has(String(occStartUtc))) return true;
    if (occDateStr && exdateSet.has(occDateStr)) return true;
    return false;
  };

  const getOverrideRange = (ov) => {
    const ovAllDay = Boolean(ov.all_day || ov.is_all_day);
    let ovStart = Number(ov.start_utc != null ? ov.start_utc : ov.start_epoch_millis);
    let ovEnd = Number(ov.end_utc != null ? ov.end_utc : ov.end_epoch_millis);
    let ovStartDate = ov.start_date || null;
    let ovEndDate = ov.end_date || null;
    if (ovAllDay && ovStartDate) {
      const sd = parseIsoDate(ovStartDate);
      if (sd) ovStart = Date.UTC(sd.year, sd.month - 1, sd.day);
      if (ovEndDate) {
        const ed = parseIsoDate(ovEndDate);
        if (ed) ovEnd = Date.UTC(ed.year, ed.month - 1, ed.day);
      } else if (sd) {
        ovEnd = ovStart + DAY_MS;
        const ed = addDaysToDate(sd, 1);
        ovEndDate = formatIsoDate(ed.year, ed.month, ed.day);
      }
    }
    return { ovAllDay, ovStart, ovEnd, ovStartDate, ovEndDate };
  };

  const makeOverrideInstance = (ov, occStartUtc, fallbackDateStr, fallbackEndDateStr) => {
    if (ov.deleted_at != null || ov.status === 'cancelled') return null;
    const { ovStart, ovEnd, ovStartDate, ovEndDate } = getOverrideRange(ov);
    return {
      ...ov,
      master_id: master.id,
      recurrence_id: occStartUtc,
      is_override: true,
      instance_start_utc: ovStart,
      instance_end_utc: ovEnd,
      instance_start_date: ovStartDate || fallbackDateStr,
      instance_end_date: ovEndDate || fallbackEndDateStr,
    };
  };

  const makeInstance = (occStartUtc, occEndUtc, occDate, endDateExclusive) => {
    const dateStr = formatIsoDate(occDate.year, occDate.month, occDate.day);
    const endDateStr = formatIsoDate(endDateExclusive.year, endDateExclusive.month, endDateExclusive.day);
    const ov = overrideByRecId.get(occStartUtc);
    if (ov) {
      handledOverrideRecIds.add(occStartUtc);
      return makeOverrideInstance(ov, occStartUtc, dateStr, endDateStr);
    }
    if (isExcluded(occStartUtc, dateStr)) return null;
    return {
      ...master,
      master_id: master.master_id || master.id,
      recurrence_id: occStartUtc,
      is_override: false,
      instance_start_utc: occStartUtc,
      instance_end_utc: occEndUtc,
      instance_start_date: dateStr,
      instance_end_date: endDateStr,
    };
  };

  const flushMovedOverrides = (outList) => {
    for (const [recId, ov] of overrideByRecId.entries()) {
      if (handledOverrideRecIds.has(recId)) continue;
      if (outList.length >= cap) break;
      if (ov.deleted_at != null || ov.status === 'cancelled') continue;
      const { ovStart, ovEnd, ovStartDate, ovEndDate } = getOverrideRange(ov);
      if (ovEnd >= fromUtc && ovStart <= toUtc) {
        const p = getZonedParts(ovStart, ov.tzid || ov.time_zone_id || tzId);
        const fbStart = ovStartDate || formatIsoDate(p.year, p.month, p.day);
        const fbEndD = addDaysToDate({ year: p.year, month: p.month, day: p.day }, 1);
        const fbEnd = ovEndDate || formatIsoDate(fbEndD.year, fbEndD.month, fbEndD.day);
        const inst = makeOverrideInstance(ov, recId, fbStart, fbEnd);
        if (inst) {
          handledOverrideRecIds.add(recId);
          outList.push(inst);
        }
      }
    }
  };

  if (!rule) {
    const outSingle = [];
    const ov = overrideByRecId.get(startUtc);
    const checkStart = ov ? getOverrideRange(ov).ovStart : startUtc;
    const checkEnd = ov ? getOverrideRange(ov).ovEnd : endUtc;
    if (checkEnd >= fromUtc && checkStart <= toUtc) {
      const sd = isAllDay ? baseStartDate : (() => {
        const p = getZonedParts(startUtc, tzId);
        return { year: p.year, month: p.month, day: p.day };
      })();
      const ed = isAllDay ? baseEndDate : addDaysToDate(sd, 1);
      const inst = makeInstance(startUtc, endUtc, sd, ed);
      if (inst) outSingle.push(inst);
    }
    flushMovedOverrides(outSingle);
    return outSingle;
  }

  const startParts = isAllDay
    ? { year: baseStartDate.year, month: baseStartDate.month, day: baseStartDate.day, hour: 0, minute: 0, second: 0 }
    : getZonedParts(startUtc, tzId);
  const startDateObj = { year: startParts.year, month: startParts.month, day: startParts.day };
  const rangeEndParts = getZonedParts(toUtc, 'UTC');
  const rangeEndDate = { year: rangeEndParts.year, month: rangeEndParts.month, day: rangeEndParts.day };

  const out = [];
  let emittedCount = 0;

  const tryEmitDate = (occDate) => {
    const occStartUtc = isAllDay
      ? Date.UTC(occDate.year, occDate.month - 1, occDate.day)
      : zonedWallTimeToUtc(
          occDate.year, occDate.month, occDate.day,
          startParts.hour, startParts.minute, startParts.second, tzId
        );
    if (rule.untilUtc != null && occStartUtc > rule.untilUtc) return 'stop';
    if (rule.count != null && emittedCount >= rule.count) return 'stop';
    const occEndUtc = isAllDay ? occStartUtc + allDaySpanDays * DAY_MS : occStartUtc + durationMs;
    const endDateExcl = addDaysToDate(occDate, allDaySpanDays);
    emittedCount++;

    const ov = overrideByRecId.get(occStartUtc);
    const effectiveStart = ov ? getOverrideRange(ov).ovStart : occStartUtc;
    const effectiveEnd = ov ? getOverrideRange(ov).ovEnd : occEndUtc;

    if (effectiveEnd >= fromUtc && effectiveStart <= toUtc) {
      const inst = makeInstance(occStartUtc, occEndUtc, occDate, endDateExcl);
      if (inst) {
        out.push(inst);
        if (out.length >= cap) return 'cap';
      }
    }
    return occStartUtc > toUtc ? 'stop' : 'continue';
  };

  if (rule.freq === 'DAILY') {
    let cur = startDateObj;
    let guard = 0;
    while (compareDates(cur, rangeEndDate) <= 1 && guard < MAX_EXPANSION_INSTANCES) {
      const status = tryEmitDate(cur);
      if (status === 'stop' || status === 'cap') break;
      cur = addDaysToDate(cur, rule.interval);
      guard++;
    }
  } else if (rule.freq === 'WEEKLY') {
    const dows = rule.byDay && rule.byDay.length
      ? Array.from(new Set(rule.byDay.map((b) => b.dow))).sort((a, b) => a - b)
      : [dateDayOfWeek(startDateObj)];
    // Align to Sunday of start week
    let weekStart = addDaysToDate(startDateObj, -dateDayOfWeek(startDateObj));
    let guard = 0;
    while (compareDates(weekStart, rangeEndDate) <= 1 && guard < 2000) {
      let stop = false;
      for (let i = 0; i < 7; i++) {
        const cand = addDaysToDate(weekStart, i);
        if (compareDates(cand, startDateObj) < 0) continue;
        if (!dows.includes(dateDayOfWeek(cand))) continue;
        const status = tryEmitDate(cand);
        if (status === 'stop' || status === 'cap') { stop = true; break; }
      }
      if (stop) break;
      weekStart = addDaysToDate(weekStart, 7 * rule.interval);
      guard++;
    }
  } else if (rule.freq === 'MONTHLY') {
    let year = startDateObj.year;
    let month = startDateObj.month;
    let guard = 0;
    while (guard < 600) {
      const firstOfMonth = { year, month, day: 1 };
      if (compareDates(firstOfMonth, rangeEndDate) > 1) break;
      const cands = monthCandidates(year, month, rule, startDateObj.day);
      let stop = false;
      for (const cand of cands) {
        if (compareDates(cand, startDateObj) < 0) continue;
        const status = tryEmitDate(cand);
        if (status === 'stop' || status === 'cap') { stop = true; break; }
      }
      if (stop) break;
      const totalMonths = (year * 12 + (month - 1)) + rule.interval;
      year = Math.floor(totalMonths / 12);
      month = (totalMonths % 12) + 1;
      guard++;
    }
  } else if (rule.freq === 'YEARLY') {
    let year = startDateObj.year;
    let guard = 0;
    while (year <= rangeEndDate.year + 1 && guard < 200) {
      const month = startDateObj.month;
      const maxD = daysInMonth(year, month);
      // Leap-day safe: Feb 29 only occurs in leap years (never shifts to Feb 28/Mar 1)
      if (startDateObj.day <= maxD) {
        const cand = { year, month, day: startDateObj.day };
        if (compareDates(cand, startDateObj) >= 0) {
          const status = tryEmitDate(cand);
          if (status === 'stop' || status === 'cap') break;
        }
      }
      year += rule.interval;
      guard++;
    }
  }

  flushMovedOverrides(out);
  return out;
}

/**
 * Computes the UNTIL timestamp (end of day before instanceStartUtc in master's zone)
 * for a "This and following" recurrence split.
 */
function computeCutUntilUtc(instanceStartUtc, tzId, isAllDay) {
  if (isAllDay) {
    return Number(instanceStartUtc) - DAY_MS;
  }
  const p = getZonedParts(instanceStartUtc, tzId);
  const prevDate = addDaysToDate({ year: p.year, month: p.month, day: p.day }, -1);
  return zonedWallTimeToUtc(prevDate.year, prevDate.month, prevDate.day, 23, 59, 59, tzId);
}

export {
  MAX_EXPANSION_INSTANCES,
  DAY_MS,
  JS_DOW_TO_ICS,
  JS_DOW_TO_CAL,
  CAL_DOW_TO_JS,
  ICS_TO_JS_DOW,
  isValidTimeZone,
  getZonedParts,
  zonedWallTimeToUtc,
  isLeapYear,
  daysInMonth,
  parseIsoDate,
  formatIsoDate,
  dateToEpochDay,
  epochDayToDate,
  addDaysToDate,
  dateDayOfWeek,
  compareDates,
  parseRRule,
  buildRRuleString,
  expandEventOccurrences,
  computeCutUntilUtc,
};
