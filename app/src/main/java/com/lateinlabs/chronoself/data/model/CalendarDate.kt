package com.lateinlabs.chronoself.data.model

import com.squareup.moshi.JsonClass
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

private val localCalThreadLocal = ThreadLocal.withInitial { Calendar.getInstance() }
private val shortDayFmt = ThreadLocal.withInitial { SimpleDateFormat("EEE", Locale.getDefault()) }
private val fullDayFmt = ThreadLocal.withInitial { SimpleDateFormat("EEEE", Locale.getDefault()) }
private val monthYearFmt = ThreadLocal.withInitial { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }
private val monthNameFmt = ThreadLocal.withInitial { SimpleDateFormat("MMMM", Locale.getDefault()) }
private val shortMonthDayFmt = ThreadLocal.withInitial { SimpleDateFormat("EEE, MMM d", Locale.getDefault()) }

/**
 * Lightweight, API-24-safe calendar day key (1-indexed month 1..12 and day 1..31).
 */
data class DayKey(val year: Int, val month: Int, val day: Int) : Comparable<DayKey> {

  override fun compareTo(other: DayKey): Int {
    if (year != other.year) return year.compareTo(other.year)
    if (month != other.month) return month.compareTo(other.month)
    return day.compareTo(other.day)
  }

  private inline fun <T> withScratchCalendar(
    hour: Int = 0,
    minute: Int = 0,
    block: (Calendar) -> T,
  ): T {
    val cal = localCalThreadLocal.get()!!
    cal.firstDayOfWeek = Calendar.SUNDAY
    cal.minimalDaysInFirstWeek = 1
    cal.set(Calendar.YEAR, year)
    cal.set(Calendar.MONTH, month - 1)
    cal.set(Calendar.DAY_OF_MONTH, day)
    cal.set(Calendar.HOUR_OF_DAY, hour)
    cal.set(Calendar.MINUTE, minute)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    return block(cal)
  }

  fun toCalendar(hour: Int = 0, minute: Int = 0): Calendar =
    Calendar.getInstance().apply {
      set(Calendar.YEAR, year)
      set(Calendar.MONTH, month - 1)
      set(Calendar.DAY_OF_MONTH, day)
      set(Calendar.HOUR_OF_DAY, hour)
      set(Calendar.MINUTE, minute)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }

  fun startEpochMillis(): Long = withScratchCalendar(0, 0) { it.timeInMillis }

  fun epochMillisAt(hour: Int, minute: Int): Long = withScratchCalendar(hour, minute) { it.timeInMillis }

  fun plusDays(days: Int): DayKey {
    if (days == 0) return this
    return withScratchCalendar { cal ->
      cal.add(Calendar.DAY_OF_YEAR, days)
      fromCalendar(cal)
    }
  }

  fun plusMonths(months: Int): DayKey {
    if (months == 0) return this
    return withScratchCalendar { cal ->
      cal.add(Calendar.MONTH, months)
      fromCalendar(cal)
    }
  }

  fun plusYears(years: Int): DayKey {
    if (years == 0) return this
    return withScratchCalendar { cal ->
      cal.add(Calendar.YEAR, years)
      fromCalendar(cal)
    }
  }

  fun dayOfWeek(): Int = withScratchCalendar { it.get(Calendar.DAY_OF_WEEK) }

  fun shortDayName(): String = withScratchCalendar { shortDayFmt.get()!!.format(it.time) }

  fun fullDayName(): String = withScratchCalendar { fullDayFmt.get()!!.format(it.time) }

  fun monthYearLabel(): String = withScratchCalendar { monthYearFmt.get()!!.format(it.time) }

  fun monthName(): String = withScratchCalendar { monthNameFmt.get()!!.format(it.time) }

  fun shortMonthDay(): String = withScratchCalendar { shortMonthDayFmt.get()!!.format(it.time) }

  fun daysInMonth(): Int = withScratchCalendar { it.getActualMaximum(Calendar.DAY_OF_MONTH) }

  fun startOfWeek(firstDayOfWeek: Int = Calendar.SUNDAY): DayKey =
    withScratchCalendar { cal ->
      val currentDow = cal.get(Calendar.DAY_OF_WEEK)
      val delta = (currentDow - firstDayOfWeek + 7) % 7
      if (delta != 0) cal.add(Calendar.DAY_OF_YEAR, -delta)
      fromCalendar(cal)
    }

  fun daysUntil(other: DayKey): Int {
    if (this == other) return 0
    val diff = other.startEpochMillis() - startEpochMillis()
    return Math.round(diff / 86_400_000.0).toInt()
  }

  /**
   * Week-of-year number aligned to [firstDayOfWeek].
   * Uses ISO-8601 rules (minimal 4 days in first week) when week starts on Monday.
   */
  fun weekOfYear(firstDayOfWeek: Int = Calendar.MONDAY): Int =
    withScratchCalendar { cal ->
      cal.firstDayOfWeek = firstDayOfWeek
      cal.minimalDaysInFirstWeek = if (firstDayOfWeek == Calendar.MONDAY) 4 else 1
      cal.get(Calendar.WEEK_OF_YEAR)
    }

  fun toIsoDate(): String = String.format(Locale.US, "%04d-%02d-%02d", year, month, day)

  companion object {
    fun today(): DayKey = fromCalendar(Calendar.getInstance())

    fun parseIsoDate(raw: String): DayKey? {
      val parts = raw.trim().split("-")
      if (parts.size != 3) return null
      val y = parts[0].toIntOrNull() ?: return null
      val m = parts[1].toIntOrNull() ?: return null
      val d = parts[2].toIntOrNull() ?: return null
      if (m !in 1..12 || d !in 1..31) return null
      return DayKey(y, m, d)
    }

    fun fromCalendar(cal: Calendar): DayKey =
      DayKey(
        year = cal.get(Calendar.YEAR),
        month = cal.get(Calendar.MONTH) + 1,
        day = cal.get(Calendar.DAY_OF_MONTH),
      )

    fun fromEpochMillis(epochMillis: Long): DayKey =
      fromCalendar(Calendar.getInstance().apply { timeInMillis = epochMillis })

    fun fromEpochMillis(epochMillis: Long, timeZoneId: String): DayKey {
      val tz = TimeZoneOptions.resolveTimeZone(timeZoneId)
      return fromCalendar(Calendar.getInstance(tz).apply { timeInMillis = epochMillis })
    }
  }
}

object TimeZoneOptions {
  val commonIds: List<String> =
    listOf(
      "UTC",
      "America/Los_Angeles",
      "America/Denver",
      "America/Chicago",
      "America/New_York",
      "America/Toronto",
      "America/Sao_Paulo",
      "Europe/London",
      "Europe/Berlin",
      "Europe/Paris",
      "Europe/Zurich",
      "Europe/Madrid",
      "Europe/Rome",
      "Europe/Amsterdam",
      "Europe/Stockholm",
      "Europe/Warsaw",
      "Europe/Athens",
      "Africa/Cairo",
      "Africa/Johannesburg",
      "Asia/Dubai",
      "Asia/Kolkata",
      "Asia/Bangkok",
      "Asia/Singapore",
      "Asia/Shanghai",
      "Asia/Tokyo",
      "Asia/Seoul",
      "Australia/Sydney",
      "Pacific/Auckland",
    )

  private val zoneCache = ConcurrentHashMap<String, TimeZone>()

  fun resolveTimeZone(timeZoneId: String): TimeZone {
    if (timeZoneId.isBlank()) return TimeZone.getDefault()
    return zoneCache.getOrPut(timeZoneId) { TimeZone.getTimeZone(timeZoneId) }
  }

  fun displayLabel(timeZoneId: String): String {
    if (timeZoneId.isBlank()) {
      val def = java.util.TimeZone.getDefault()
      return "Device default (${shortOffset(def)})"
    }
    val tz = java.util.TimeZone.getTimeZone(timeZoneId)
    val city = timeZoneId.substringAfterLast('/').replace('_', ' ')
    return "$city (${shortOffset(tz)})"
  }

  fun shortOffset(tz: java.util.TimeZone, atMillis: Long = System.currentTimeMillis()): String {
    val offsetMs = tz.getOffset(atMillis)
    val sign = if (offsetMs >= 0) "+" else "-"
    val totalMin = kotlin.math.abs(offsetMs) / 60_000
    val hours = totalMin / 60
    val mins = totalMin % 60
    return if (mins == 0) "GMT$sign$hours" else String.format(Locale.US, "GMT%s%d:%02d", sign, hours, mins)
  }

  fun shortZoneCode(timeZoneId: String, atMillis: Long = System.currentTimeMillis()): String {
    val tz = resolveTimeZone(timeZoneId)
    val abbr = tz.getDisplayName(tz.inDaylightTime(java.util.Date(atMillis)), java.util.TimeZone.SHORT, Locale.US)
    if (!abbr.isNullOrBlank() && abbr.length <= 5 && !abbr.startsWith("GMT")) {
      return abbr.uppercase(Locale.US)
    }
    return shortOffset(tz, atMillis).replace("GMT", "")
      .ifBlank { "UTC" }
  }

  fun epochMillisInZone(
    day: DayKey,
    hour: Int,
    minute: Int,
    timeZoneId: String,
  ): Long {
    val tz = resolveTimeZone(timeZoneId)
    return Calendar.getInstance(tz).apply {
      set(Calendar.YEAR, day.year)
      set(Calendar.MONTH, day.month - 1)
      set(Calendar.DAY_OF_MONTH, day.day)
      set(Calendar.HOUR_OF_DAY, hour)
      set(Calendar.MINUTE, minute)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }.timeInMillis
  }
}
