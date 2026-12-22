package com.lateinlabs.chronoself.data.repository

import com.lateinlabs.chronoself.data.local.CalendarDao
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.local.ServerConfigStore
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.AppPreferences
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.RecurrenceFormatters
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.ServerConfig
import com.lateinlabs.chronoself.data.model.SharePermissions
import com.lateinlabs.chronoself.data.model.ShareRole
import com.lateinlabs.chronoself.data.model.SyncState
import com.lateinlabs.chronoself.data.model.TimeZoneOptions
import com.lateinlabs.chronoself.data.nativecal.NativeCalendarBridge
import com.lateinlabs.chronoself.data.nativecal.NativeSyncResult
import com.lateinlabs.chronoself.data.remote.AuthRequest
import com.lateinlabs.chronoself.data.remote.CalendarDto
import com.lateinlabs.chronoself.data.remote.ChronoApiService
import com.lateinlabs.chronoself.data.remote.CreateShareLinkRequest
import com.lateinlabs.chronoself.data.remote.EventDto
import com.lateinlabs.chronoself.data.remote.HealthResponse
import com.lateinlabs.chronoself.data.remote.PublicLinkRequest
import com.lateinlabs.chronoself.data.remote.PurgeEventsRequest
import com.lateinlabs.chronoself.data.remote.RsvpRequest
import com.lateinlabs.chronoself.data.remote.ShareCreateRequest
import com.lateinlabs.chronoself.data.remote.ShareListResponse
import com.lateinlabs.chronoself.data.remote.ShareUpdateRequest
import com.lateinlabs.chronoself.data.remote.SuggestSlotDto
import com.lateinlabs.chronoself.data.remote.SyncRequest
import com.lateinlabs.chronoself.data.remote.UpdateShareLinkRequest
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Calendar
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext

/** Pure recurrence-expansion logic extracted from [CalendarRepository]; see companion delegators there. */
object RecurrenceExpander {
  const val MAX_EXPANSION_INSTANCES = 5000

  /**
   * Exact Kotlin recurrence expander matching `/server/src/utils/time.ts` and
   * `/fixtures/calendar_fixtures.json`:
   * - Wall-clock DST preservation via `java.time.ZoneId`
   * - `BYMONTHDAY` (incl. negative `-1` and skipping short months for `31`)
   * - `BYSETPOS`
   * - Leap-day-safe `YEARLY` (2024-02-29 emits 2024, 2028 only)
   * - 5,000-instance expansion cap
   * - Single-instance override replacement (`masterId` + `recurrenceIdUtc`)
   */
  fun expandBlueprintOccurrences(
    event: EventEntity,
    rangeFromUtc: Long,
    rangeToUtc: Long,
    overrides: List<EventEntity> = emptyList(),
    maxInstances: Int = MAX_EXPANSION_INSTANCES,
  ): List<Pair<Long, Long>> {
    val ruleStr = event.rrule.ifBlank {
      val r = event.resolvedRecurrence()
      if (r == RecurrenceRule.NONE) "" else buildString {
        append("FREQ=").append(r.name)
        if (event.recurrenceInterval > 1) append(";INTERVAL=").append(event.recurrenceInterval)
        if (event.byMonthDay.isNotBlank()) append(";BYMONTHDAY=").append(event.byMonthDay)
        if (event.bySetPos.isNotBlank()) append(";BYSETPOS=").append(event.bySetPos)
      }
    }
    if (ruleStr.isBlank()) {
      return if (event.endEpochMillis >= rangeFromUtc && event.startEpochMillis <= rangeToUtc) {
        listOf(event.startEpochMillis to event.endEpochMillis)
      } else emptyList()
    }

    val kv = ruleStr.split(";").mapNotNull { part ->
      val idx = part.indexOf('=')
      if (idx <= 0) null else part.substring(0, idx).uppercase() to part.substring(idx + 1)
    }.toMap()

    val freq = kv["FREQ"]?.uppercase() ?: return emptyList()
    val interval = (kv["INTERVAL"]?.toIntOrNull() ?: event.recurrenceInterval).coerceAtLeast(1)
    val count = kv["COUNT"]?.toIntOrNull() ?: event.recurrenceCount
    val untilUtc = event.untilUtc ?: event.recurrenceUntilEpochMillis
    val byMonthDays = kv["BYMONTHDAY"]?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.filter { it != 0 }
      ?: event.byMonthDay.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it != 0 }
    val bySetPos = kv["BYSETPOS"]?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.filter { it != 0 }
      ?: event.bySetPos.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it != 0 }

    val zoneId = runCatching {
      if (event.timeZoneId.isNotBlank()) ZoneId.of(event.timeZoneId) else ZoneOffset.UTC
    }.getOrDefault(ZoneOffset.UTC)
    val startZdt = Instant.ofEpochMilli(event.startEpochMillis).atZone(zoneId)
    val localTime: LocalTime = startZdt.toLocalTime()
    val startDate: LocalDate = startZdt.toLocalDate()
    val duration = (event.endEpochMillis - event.startEpochMillis).coerceAtLeast(0L)
    val exceptions = RecurrenceFormatters.parseExceptionDates(event.exceptionDates)
    val overrideByRecId = overrides.mapNotNull { ov -> ov.recurrenceIdUtc?.let { it to ov } }.toMap()

    val out = mutableListOf<Pair<Long, Long>>()
    var totalEmitted = 0

    fun tryEmit(date: LocalDate): Boolean {
      if (date.isBefore(startDate)) return true
      val occStartUtc =
        if (event.isAllDay) date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        else LocalDateTime.of(date, localTime).atZone(zoneId).toInstant().toEpochMilli()
      if (untilUtc != null && occStartUtc > untilUtc) return false
      if (count != null && totalEmitted >= count) return false
      totalEmitted++
      val dk = DayKey(date.year, date.monthValue, date.dayOfMonth)
      if (dk in exceptions) return true
      val ov = overrideByRecId[occStartUtc]
      val finalStart = ov?.startEpochMillis ?: occStartUtc
      val finalEnd = ov?.endEpochMillis ?: (occStartUtc + duration)
      if (finalEnd >= rangeFromUtc && finalStart <= rangeToUtc && out.size < maxInstances) {
        out.add(finalStart to finalEnd)
      }
      return out.size < maxInstances
    }

    var guard = 0
    when (freq) {
      "DAILY" -> {
        var d = startDate
        while (guard < 6000 && out.size < maxInstances) {
          val roughMs = d.atStartOfDay(zoneId).toInstant().toEpochMilli()
          if (roughMs > rangeToUtc + 2 * 86_400_000L) break
          if (!tryEmit(d)) break
          d = d.plusDays(interval.toLong())
          guard++
        }
      }
      "WEEKLY" -> {
        var d = startDate
        while (guard < 2000 && out.size < maxInstances) {
          val roughMs = d.atStartOfDay(zoneId).toInstant().toEpochMilli()
          if (roughMs > rangeToUtc + 2 * 86_400_000L) break
          if (!tryEmit(d)) break
          d = d.plusWeeks(interval.toLong())
          guard++
        }
      }
      "MONTHLY" -> {
        var ym = YearMonth.from(startDate)
        while (guard < 600 && out.size < maxInstances) {
          val monthStartMs = ym.atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
          if (monthStartMs > rangeToUtc + 2 * 86_400_000L) break
          val candidates =
            if (byMonthDays.isNotEmpty()) {
              byMonthDays.mapNotNull { md ->
                val resolved = if (md > 0) md else ym.lengthOfMonth() + 1 + md
                if (resolved in 1..ym.lengthOfMonth()) ym.atDay(resolved) else null
              }.distinct().sorted()
            } else {
              if (startDate.dayOfMonth <= ym.lengthOfMonth()) listOf(ym.atDay(startDate.dayOfMonth))
              else emptyList()
            }
          val selected =
            if (bySetPos.isNotEmpty() && candidates.isNotEmpty()) {
              bySetPos.mapNotNull { pos ->
                val idx = if (pos > 0) pos - 1 else candidates.size + pos
                candidates.getOrNull(idx)
              }.distinct().sorted()
            } else candidates
          var stop = false
          for (d in selected) {
            if (!tryEmit(d)) { stop = true; break }
          }
          if (stop) break
          ym = ym.plusMonths(interval.toLong())
          guard++
        }
      }
      "YEARLY" -> {
        var year = startDate.year
        while (guard < 300 && out.size < maxInstances) {
          val ym = YearMonth.of(year, startDate.monthValue)
          if (ym.atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli() > rangeToUtc + 32 * 86_400_000L) break
          // Leap-day safe: Feb 29 only emits on leap years (no silent roll to Feb 28 / Mar 1)
          if (startDate.dayOfMonth <= ym.lengthOfMonth()) {
            if (!tryEmit(ym.atDay(startDate.dayOfMonth))) break
          }
          year += interval
          guard++
        }
      }
    }
    return out
  }

  fun expandAllDayDates(
    startDateStr: String,
    rrule: String,
    rangeFromDateStr: String,
    rangeToDateStr: String,
  ): List<String> {
    val start = LocalDate.parse(startDateStr)
    val fromD = LocalDate.parse(rangeFromDateStr)
    val toD = LocalDate.parse(rangeToDateStr)
    val freq = rrule.split(";").firstOrNull { it.startsWith("FREQ=", ignoreCase = true) }
      ?.substringAfter("=")?.uppercase() ?: "NONE"
    val out = mutableListOf<String>()
    if (freq == "YEARLY") {
      var y = start.year
      while (y <= toD.year && out.size < MAX_EXPANSION_INSTANCES) {
        val ym = YearMonth.of(y, start.monthValue)
        if (start.dayOfMonth <= ym.lengthOfMonth()) {
          val d = ym.atDay(start.dayOfMonth)
          if (!d.isBefore(fromD) && !d.isAfter(toD)) out.add(d.toString())
        }
        y++
      }
    }
    return out
  }

  private class EventIndex(
    val sourceRef: List<EventEntity>,
    val sourceSize: Int,
    val sortedNonRecurring: List<EventEntity>,
    val maxEndPrefix: LongArray,
    val recurring: List<EventEntity>,
    val overridesByMaster: Map<String, List<EventEntity>>,
  )

  @Volatile private var cachedIndex: EventIndex? = null

  private fun getOrBuildIndex(events: List<EventEntity>): EventIndex {
    val cur = cachedIndex
    if (cur != null && cur.sourceRef === events && cur.sourceSize == events.size) {
      return cur
    }
    val nonRec = ArrayList<EventEntity>(events.size)
    val rec = ArrayList<EventEntity>()
    var overrides: MutableMap<String, MutableList<EventEntity>>? = null

    for (ev in events) {
      val mId = ev.masterId
      if (mId != null) {
        val map = overrides ?: HashMap<String, MutableList<EventEntity>>().also { overrides = it }
        map.getOrPut(mId) { ArrayList() }.add(ev)
        continue
      }
      if (ev.rrule.isBlank() && (ev.recurrenceRule.isBlank() || ev.recurrenceRule.equals("NONE", ignoreCase = true))) {
        nonRec.add(ev)
      } else {
        rec.add(ev)
      }
    }
    nonRec.sortBy { it.startEpochMillis }
    val maxEnd = LongArray(nonRec.size)
    var runningMax = Long.MIN_VALUE
    for (i in nonRec.indices) {
      val e = nonRec[i].endEpochMillis
      if (e > runningMax) runningMax = e
      maxEnd[i] = runningMax
    }
    val built = EventIndex(
      sourceRef = events,
      sourceSize = events.size,
      sortedNonRecurring = nonRec,
      maxEndPrefix = maxEnd,
      recurring = rec,
      overridesByMaster = overrides ?: emptyMap(),
    )
    cachedIndex = built
    return built
  }

  fun expandOccurrences(
    events: List<EventEntity>,
    rangeStart: DayKey,
    rangeEnd: DayKey,
  ): List<EventOccurrence> {
    if (events.isEmpty()) return emptyList()
    val result = mutableListOf<EventOccurrence>()
    val rangeStartMillis = rangeStart.startEpochMillis()
    val rangeEndMillis = rangeEnd.plusDays(1).startEpochMillis() - 1L
    val index = getOrBuildIndex(events)

    // 1. Fast indexed scan of non-recurring events: stop at startEpochMillis > rangeEndMillis,
    //    and skip ahead using maxEndPrefix binary search when endEpochMillis < rangeStartMillis.
    val nonRec = index.sortedNonRecurring
    val maxEnd = index.maxEndPrefix
    var lo = 0
    var hi = nonRec.size
    while (lo < hi) {
      val mid = (lo + hi) ushr 1
      if (maxEnd[mid] < rangeStartMillis) lo = mid + 1 else hi = mid
    }
    var i = lo
    while (i < nonRec.size && result.size < MAX_EXPANSION_INSTANCES) {
      val ev = nonRec[i]
      if (ev.startEpochMillis > rangeEndMillis) break
      if (ev.endEpochMillis >= rangeStartMillis) {
        val startDay = DayKey.fromEpochMillis(ev.startEpochMillis, ev.timeZoneId)
        val endDay = DayKey.fromEpochMillis(ev.endEpochMillis, ev.timeZoneId)
        val firstDay = maxOf(startDay, rangeStart)
        val lastDay = minOf(endDay, rangeEnd)
        var d = firstDay
        var spanGuard = 0
        while (d <= lastDay && spanGuard < 60 && result.size < MAX_EXPANSION_INSTANCES) {
          val occStart =
            when {
              ev.isAllDay -> d.startEpochMillis()
              d == startDay -> ev.startEpochMillis
              else -> d.startEpochMillis()
            }
          val occEnd =
            when {
              ev.isAllDay -> d.epochMillisAt(23, 59)
              d == endDay -> ev.endEpochMillis
              else -> d.epochMillisAt(23, 59)
            }
          result.add(EventOccurrence(ev, d, occStart, occEnd))
          d = d.plusDays(1)
          spanGuard++
        }
      }
      i++
    }

    val overridesByMaster = index.overridesByMaster
    for (ev in index.recurring) {
      if (result.size >= MAX_EXPANSION_INSTANCES) break
      val rule = ev.resolvedRecurrence()
      val exceptions =
        if (ev.exceptionDates.isBlank()) emptySet()
        else RecurrenceFormatters.parseExceptionDates(ev.exceptionDates)
      val tz = TimeZoneOptions.resolveTimeZone(ev.timeZoneId)

      if (rule == RecurrenceRule.NONE && ev.rrule.isBlank()) {
        if (ev.endEpochMillis >= rangeStartMillis && ev.startEpochMillis <= rangeEndMillis) {
          val startDay = DayKey.fromEpochMillis(ev.startEpochMillis, ev.timeZoneId)
          val endDay = DayKey.fromEpochMillis(ev.endEpochMillis, ev.timeZoneId)
          val firstDay = maxOf(startDay, rangeStart)
          val lastDay = minOf(endDay, rangeEnd)
          var d = firstDay
          var spanGuard = 0
          while (d <= lastDay && spanGuard < 60) {
            val occStart =
              when {
                ev.isAllDay -> d.startEpochMillis()
                d == startDay -> ev.startEpochMillis
                else -> d.startEpochMillis()
              }
            val occEnd =
              when {
                ev.isAllDay -> d.epochMillisAt(23, 59)
                d == endDay -> ev.endEpochMillis
                else -> d.epochMillisAt(23, 59)
              }
            result.add(EventOccurrence(ev, d, occStart, occEnd))
            d = d.plusDays(1)
            spanGuard++
          }
        }
        continue
      }

      // If BYMONTHDAY or BYSETPOS or YEARLY (leap-day safe) use blueprint expander directly
      if (ev.byMonthDay.isNotBlank() || ev.bySetPos.isNotBlank() || ev.rrule.contains("BYMONTHDAY") || rule == RecurrenceRule.YEARLY) {
        val pairs = expandBlueprintOccurrences(
          ev, rangeStartMillis, rangeEndMillis, overridesByMaster[ev.id].orEmpty(),
          MAX_EXPANSION_INSTANCES - result.size,
        )
        for ((s, e) in pairs) {
          result.add(EventOccurrence(ev, DayKey.fromEpochMillis(s, ev.timeZoneId), s, e))
        }
        continue
      }

      val duration = (ev.endEpochMillis - ev.startEpochMillis).coerceAtLeast(1_800_000L)
      val interval = ev.recurrenceInterval.coerceAtLeast(1)
      val maxCount = ev.recurrenceCount?.takeIf { it > 0 }
      val untilMillis = ev.untilUtc ?: ev.recurrenceUntilEpochMillis
      if (untilMillis != null && untilMillis < rangeStartMillis) continue
      val startCal = Calendar.getInstance(tz).apply { timeInMillis = ev.startEpochMillis }
      val hour = startCal.get(Calendar.HOUR_OF_DAY)
      val minute = startCal.get(Calendar.MINUTE)
      val baseDay = DayKey.fromCalendar(startCal)
      val weeklyDays =
        if (rule == RecurrenceRule.WEEKLY) RecurrenceFormatters.parseDaysOfWeek(ev.recurrenceDaysOfWeek)
        else emptySet()
      val ovMap = overridesByMaster[ev.id].orEmpty().mapNotNull { ov -> ov.recurrenceIdUtc?.let { it to ov } }.toMap()

      fun emitOccurrence(occDay: DayKey, emittedSoFar: Int): Boolean {
        val occStart =
          if (ev.isAllDay) occDay.startEpochMillis()
          else TimeZoneOptions.epochMillisInZone(occDay, hour, minute, ev.timeZoneId)
        if (untilMillis != null && occStart > untilMillis) return false
        if (maxCount != null && emittedSoFar >= maxCount) return false
        if (occDay !in exceptions && occDay >= rangeStart && occDay <= rangeEnd && result.size < MAX_EXPANSION_INSTANCES) {
          val ov = ovMap[occStart]
          if (ov != null) result.add(EventOccurrence(ov, occDay, ov.startEpochMillis, ov.endEpochMillis))
          else result.add(EventOccurrence(ev, occDay, occStart, occStart + duration))
        }
        return result.size < MAX_EXPANSION_INSTANCES
      }

      var emittedCount = 0
      var iterations = 0
      if (rule == RecurrenceRule.WEEKLY && weeklyDays.isNotEmpty()) {
        var weekStart = baseDay.startOfWeek(Calendar.SUNDAY)
        while (weekStart <= rangeEnd && iterations < 500) {
          var stop = false
          for (offset in 0..6) {
            val candidate = weekStart.plusDays(offset)
            if (candidate < baseDay) continue
            if (candidate.dayOfWeek() !in weeklyDays) continue
            if (candidate > rangeEnd) { stop = true; break }
            if (!emitOccurrence(candidate, emittedCount)) { stop = true; break }
            emittedCount++
          }
          if (stop) break
          weekStart = weekStart.plusDays(7 * interval)
          iterations++
        }
      } else {
        var cursorDay = baseDay
        while (cursorDay <= rangeEnd && iterations < 1000) {
          if (!emitOccurrence(cursorDay, emittedCount)) break
          emittedCount++
          cursorDay =
            when (rule) {
              RecurrenceRule.DAILY -> cursorDay.plusDays(interval)
              RecurrenceRule.WEEKLY -> cursorDay.plusDays(7 * interval)
              RecurrenceRule.MONTHLY -> cursorDay.plusMonths(interval)
              RecurrenceRule.YEARLY -> cursorDay.plusYears(interval)
              RecurrenceRule.NONE -> break
            }
          iterations++
        }
      }
    }
    return result.sortedBy { it.startEpochMillis }
  }
}
