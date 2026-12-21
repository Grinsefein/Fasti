package com.lateinlabs.chronoself.data.layout

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.max

/**
 * Shared blueprint layout engine — exact Kotlin port of `/server/src/utils/layout.ts`.
 * Guarantees identical overlap-spanning day columns, midnight splits, and month
 * multi-day lane packing across Android and Web.
 */
object CalendarLayoutEngine {

  data class DayLayoutInput<T>(
    val id: String,
    val startMin: Double,
    val endMin: Double,
    val payload: T,
  )

  data class DayLayoutPlacement<T>(
    val id: String,
    val startMin: Double,
    val endMin: Double,
    val payload: T,
    val column: Int,
    val totalColumns: Int,
    val span: Int,
    val left: Double,
    val width: Double,
    val top: Double,
    val height: Double,
  )

  data class MidnightSplitSegment(
    val day: String,
    val startMin: Double,
    val endMin: Double,
    val continuesBefore: Boolean,
    val continuesAfter: Boolean,
  )

  data class MonthLaneInput<T>(
    val id: String,
    val startDate: String,
    val endDateInclusive: String,
    val payload: T,
  )

  data class MonthLaneSegment<T>(
    val id: String,
    val startCol: Int,
    val span: Int,
    val lane: Int,
    val payload: T,
  )

  data class MonthLaneResult<T>(
    val segments: List<MonthLaneSegment<T>>,
    val overflowByDay: Map<Int, Int>,
    val allClamped: List<MonthLaneSegment<T>>,
  )

  fun <T> packDayColumns(
    events: List<DayLayoutInput<T>>,
    hourHeight: Double,
    minHeight: Double = 22.0,
  ): List<DayLayoutPlacement<T>> {
    if (events.isEmpty()) return emptyList()
    val minDurMin = if (hourHeight > 0.0) (minHeight / hourHeight) * 60.0 else 0.0

    data class Working(
      val input: DayLayoutInput<T>,
      val effStart: Double,
      val effEnd: Double,
      var col: Int = 0,
    )

    val sorted = events
      .map { ev ->
        Working(
          input = ev,
          effStart = ev.startMin,
          effEnd = max(ev.endMin, ev.startMin + minDurMin),
        )
      }
      .sortedWith(
        compareBy<Working> { it.effStart }
          .thenByDescending { it.effEnd - it.effStart }
          .thenBy { it.input.id }
      )

    val clusters = mutableListOf<MutableList<Working>>()
    var current = mutableListOf<Working>()
    var clusterEnd = Double.NEGATIVE_INFINITY
    for (w in sorted) {
      if (current.isEmpty() || w.effStart < clusterEnd) {
        current.add(w)
        clusterEnd = max(clusterEnd, w.effEnd)
      } else {
        clusters.add(current)
        current = mutableListOf(w)
        clusterEnd = w.effEnd
      }
    }
    if (current.isNotEmpty()) clusters.add(current)

    val out = mutableListOf<DayLayoutPlacement<T>>()
    for (cluster in clusters) {
      val colEnds = mutableListOf<Double>()
      for (w in cluster) {
        var placed = -1
        for (c in colEnds.indices) {
          if (colEnds[c] <= w.effStart) {
            placed = c
            break
          }
        }
        if (placed == -1) {
          placed = colEnds.size
          colEnds.add(w.effEnd)
        } else {
          colEnds[placed] = w.effEnd
        }
        w.col = placed
      }
      val totalCols = colEnds.size
      for (w in cluster) {
        var span = 1
        while (w.col + span < totalCols) {
          val targetCol = w.col + span
          val collides = cluster.any { other ->
            other.col == targetCol && other.effStart < w.effEnd && other.effEnd > w.effStart
          }
          if (collides) break
          span++
        }
        val top = (w.input.startMin / 60.0) * hourHeight
        val rawHeight = ((w.input.endMin - w.input.startMin) / 60.0) * hourHeight
        val height = max(minHeight, rawHeight)
        out.add(
          DayLayoutPlacement(
            id = w.input.id,
            startMin = w.input.startMin,
            endMin = w.input.endMin,
            payload = w.input.payload,
            column = w.col,
            totalColumns = totalCols,
            span = span,
            left = w.col.toDouble() / totalCols.toDouble(),
            width = span.toDouble() / totalCols.toDouble(),
            top = top,
            height = height,
          )
        )
      }
    }
    return out
  }

  fun splitAcrossMidnight(
    startDay: String,
    startMin: Double,
    endDay: String,
    endMin: Double,
  ): List<MidnightSplitSegment> {
    if (startDay == endDay) {
      return listOf(
        MidnightSplitSegment(
          day = startDay,
          startMin = startMin,
          endMin = endMin,
          continuesBefore = false,
          continuesAfter = false,
        )
      )
    }
    val start = LocalDate.parse(startDay)
    val end = LocalDate.parse(endDay)
    val totalDays = ChronoUnit.DAYS.between(start, end).toInt().coerceAtLeast(0)
    val segments = mutableListOf<MidnightSplitSegment>()
    for (i in 0..totalDays) {
      val day = start.plusDays(i.toLong()).toString()
      val isFirst = i == 0
      val isLast = i == totalDays
      val s = if (isFirst) startMin else 0.0
      val e = if (isLast) endMin else 1440.0
      if (e <= s && !isFirst) continue
      segments.add(
        MidnightSplitSegment(
          day = day,
          startMin = s,
          endMin = e,
          continuesBefore = !isFirst,
          continuesAfter = !isLast,
        )
      )
    }
    return segments
  }

  fun <T> packMonthWeekLanes(
    weekStart: String,
    events: List<MonthLaneInput<T>>,
    maxLanes: Int = 3,
  ): MonthLaneResult<T> {
    val ws = LocalDate.parse(weekStart)
    val we = ws.plusDays(6)
    val weStr = we.toString()

    data class Clamped<T>(
      val input: MonthLaneInput<T>,
      val startCol: Int,
      val endCol: Int,
      val span: Int,
    )

    val clamped = events.mapNotNull { ev ->
      if (ev.endDateInclusive < weekStart || ev.startDate > weStr) return@mapNotNull null
      val cs = if (ev.startDate < weekStart) weekStart else ev.startDate
      val ce = if (ev.endDateInclusive > weStr) weStr else ev.endDateInclusive
      val startCol = ChronoUnit.DAYS.between(ws, LocalDate.parse(cs)).toInt().coerceIn(0, 6)
      val endCol = ChronoUnit.DAYS.between(ws, LocalDate.parse(ce)).toInt().coerceIn(startCol, 6)
      Clamped(ev, startCol, endCol, endCol - startCol + 1)
    }.sortedWith(
      compareBy<Clamped<T>> { it.startCol }
        .thenByDescending { it.span }
        .thenBy { it.input.id }
    )

    val laneEnds = mutableListOf<Int>()
    val all = mutableListOf<MonthLaneSegment<T>>()
    val visible = mutableListOf<MonthLaneSegment<T>>()
    val overflow = mutableMapOf<Int, Int>()

    for (c in clamped) {
      var lane = -1
      for (l in laneEnds.indices) {
        if (laneEnds[l] < c.startCol) {
          lane = l
          break
        }
      }
      if (lane == -1) {
        lane = laneEnds.size
        laneEnds.add(c.endCol)
      } else {
        laneEnds[lane] = c.endCol
      }
      val seg = MonthLaneSegment(
        id = c.input.id,
        startCol = c.startCol,
        span = c.span,
        lane = lane,
        payload = c.input.payload,
      )
      all.add(seg)
      if (lane >= maxLanes) {
        for (col in c.startCol..c.endCol) {
          overflow[col] = (overflow[col] ?: 0) + 1
        }
      } else {
        visible.add(seg)
      }
    }
    return MonthLaneResult(
      segments = visible,
      overflowByDay = overflow,
      allClamped = all,
    )
  }
}
