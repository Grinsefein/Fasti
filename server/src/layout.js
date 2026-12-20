'use strict';

const { parseIsoDate, dateToEpochDay, formatIsoDate, addDaysToDate } = require('./time');

/**
 * Exact blueprint day/week column-packing algorithm with rightward span expansion.
 * Input: events [{ id, startMin, endMin, ... }]
 * Output: array of { ...event, column, totalColumns, span, left, width, top, height }
 */
function packDayColumns(events, opts = {}) {
  const hourHeight = Number(opts.hourHeight != null ? opts.hourHeight : 48);
  const minHeight = Number(opts.minHeight != null ? opts.minHeight : 20);
  const pxPerMinute = hourHeight / 60;

  if (!Array.isArray(events) || events.length === 0) return [];

  const sorted = [...events].sort((a, b) => {
    if (a.startMin !== b.startMin) return a.startMin - b.startMin;
    return b.endMin - a.endMin;
  });

  const clusters = [];
  let cluster = [];
  let clusterMaxEnd = -Infinity;

  for (const e of sorted) {
    const start = Number(e.startMin);
    const end = Math.max(start + 1, Number(e.endMin));
    if (cluster.length > 0 && start >= clusterMaxEnd) {
      clusters.push(cluster);
      cluster = [];
      clusterMaxEnd = -Infinity;
    }
    cluster.push({ orig: e, start, end });
    if (end > clusterMaxEnd) clusterMaxEnd = end;
  }
  if (cluster.length > 0) clusters.push(cluster);

  const output = [];

  for (const cl of clusters) {
    const columns = []; // array of arrays of placed events
    const placed = [];

    for (const item of cl) {
      let colIdx = -1;
      for (let c = 0; c < columns.length; c++) {
        const last = columns[c][columns[c].length - 1];
        if (last.end <= item.start) {
          colIdx = c;
          break;
        }
      }
      if (colIdx === -1) {
        colIdx = columns.length;
        columns.push([]);
      }
      columns[colIdx].push(item);
      placed.push({ item, colIdx });
    }

    const totalColumns = Math.max(1, columns.length);

    for (const { item, colIdx } of placed) {
      // Expand rightward until hitting a column with an overlapping event
      let span = 1;
      for (let nextCol = colIdx + 1; nextCol < totalColumns; nextCol++) {
        const collides = columns[nextCol].some(
          (other) => other.start < item.end && other.end > item.start
        );
        if (collides) break;
        span++;
      }

      const rawHeight = (item.end - item.start) * pxPerMinute;
      output.push({
        ...item.orig,
        column: colIdx,
        totalColumns,
        span,
        left: colIdx / totalColumns,
        width: span / totalColumns,
        top: item.start * pxPerMinute,
        height: Math.max(rawHeight, minHeight),
      });
    }
  }

  return output;
}

/**
 * Splits a timed event that crosses midnight into per-day segments with continuation flags.
 */
function splitAcrossMidnight({ startDay, startMin, endDay, endMin }) {
  const s = parseIsoDate(startDay);
  const e = parseIsoDate(endDay);
  if (!s || !e) return [];
  const sIdx = dateToEpochDay(s);
  const eIdx = dateToEpochDay(e);
  if (eIdx < sIdx || (eIdx === sIdx && endMin <= startMin)) {
    return [{
      day: startDay,
      startMin,
      endMin: Math.max(startMin + 15, endMin),
      continuesBefore: false,
      continuesAfter: false,
    }];
  }
  const segments = [];
  for (let d = sIdx; d <= eIdx; d++) {
    const dt = addDaysToDate(s, d - sIdx);
    const segStart = d === sIdx ? startMin : 0;
    const segEnd = d === eIdx ? endMin : 1440;
    if (segEnd <= segStart && d === eIdx && eIdx > sIdx) continue;
    segments.push({
      day: formatIsoDate(dt.year, dt.month, dt.day),
      startMin: segStart,
      endMin: segEnd,
      continuesBefore: d > sIdx,
      continuesAfter: d < eIdx && (d < eIdx - 1 || endMin > 0),
    });
  }
  return segments;
}

/**
 * Exact blueprint month multi-day lane packing algorithm for a single 7-day week row.
 * Input: weekStart (ISO YYYY-MM-DD), events [{ id, startDate, endDateInclusive, ... }], maxLanes
 * Output: { segments: [{ ...event, startCol, span, lane }], overflowByDay: { [col]: count } }
 */
function packMonthWeekLanes(weekStartIso, events, maxLanes = 3) {
  const weekStart = parseIsoDate(weekStartIso);
  if (!weekStart) return { segments: [], overflowByDay: {} };
  const ws = dateToEpochDay(weekStart);
  const we = ws + 6;

  const clipped = [];
  for (const ev of events || []) {
    const s = parseIsoDate(ev.startDate);
    const e = parseIsoDate(ev.endDateInclusive || ev.startDate);
    if (!s || !e) continue;
    const es = dateToEpochDay(s);
    const ee = dateToEpochDay(e);
    if (ee < ws || es > we) continue;
    const startCol = Math.max(0, es - ws);
    const endCol = Math.min(6, ee - ws);
    clipped.push({
      ...ev,
      startCol,
      span: endCol - startCol + 1,
      continuesLeft: es < ws,
      continuesRight: ee > we,
    });
  }

  clipped.sort((a, b) => {
    if (a.startCol !== b.startCol) return a.startCol - b.startCol;
    return b.span - a.span;
  });

  // laneEndCols[lane] = last occupied col index (inclusive)
  const laneEndCols = [];
  const segments = [];
  const overflowByDay = {};

  for (const seg of clipped) {
    let assignedLane = -1;
    for (let lane = 0; lane < laneEndCols.length; lane++) {
      if (laneEndCols[lane] < seg.startCol) {
        assignedLane = lane;
        break;
      }
    }
    if (assignedLane === -1) {
      assignedLane = laneEndCols.length;
      laneEndCols.push(-1);
    }
    laneEndCols[assignedLane] = seg.startCol + seg.span - 1;
    segments.push({ ...seg, lane: assignedLane });

    if (assignedLane >= maxLanes) {
      for (let col = seg.startCol; col < seg.startCol + seg.span; col++) {
        overflowByDay[col] = (overflowByDay[col] || 0) + 1;
      }
    }
  }

  return { segments, overflowByDay };
}

module.exports = {
  packDayColumns,
  splitAcrossMidnight,
  packMonthWeekLanes,
};
