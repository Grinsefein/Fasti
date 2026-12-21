package com.lateinlabs.chronoself.data.model

import com.squareup.moshi.JsonClass
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

object RecurrenceFormatters {
  val weekDays: List<Pair<Int, String>> =
    listOf(
      Calendar.MONDAY to "Mon",
      Calendar.TUESDAY to "Tue",
      Calendar.WEDNESDAY to "Wed",
      Calendar.THURSDAY to "Thu",
      Calendar.FRIDAY to "Fri",
      Calendar.SATURDAY to "Sat",
      Calendar.SUNDAY to "Sun",
    )

  fun parseDaysOfWeek(raw: String): Set<Int> =
    raw.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..7 }.toSet()

  fun encodeDaysOfWeek(days: Set<Int>): String = days.sorted().joinToString(",")

  fun parseExceptionDates(raw: String): Set<DayKey> =
    raw.split(",").mapNotNull { DayKey.parseIsoDate(it) }.toSet()

  fun encodeExceptionDates(dates: Set<DayKey>): String =
    dates.sorted().joinToString(",") { it.toIsoDate() }

  fun calendarDayToIcs(day: Int): String =
    when (day) {
      Calendar.SUNDAY -> "SU"
      Calendar.MONDAY -> "MO"
      Calendar.TUESDAY -> "TU"
      Calendar.WEDNESDAY -> "WE"
      Calendar.THURSDAY -> "TH"
      Calendar.FRIDAY -> "FR"
      Calendar.SATURDAY -> "SA"
      else -> "MO"
    }

  fun icsDayToCalendar(code: String): Int? =
    when (code.trim().uppercase(Locale.US)) {
      "SU" -> Calendar.SUNDAY
      "MO" -> Calendar.MONDAY
      "TU" -> Calendar.TUESDAY
      "WE" -> Calendar.WEDNESDAY
      "TH" -> Calendar.THURSDAY
      "FR" -> Calendar.FRIDAY
      "SA" -> Calendar.SATURDAY
      else -> null
    }

  fun describe(
    rule: RecurrenceRule,
    interval: Int,
    daysOfWeekRaw: String,
    untilEpochMillis: Long?,
    count: Int?,
  ): String {
    if (rule == RecurrenceRule.NONE) return "Does not repeat"
    val safeInterval = interval.coerceAtLeast(1)
    val base =
      when (rule) {
        RecurrenceRule.DAILY -> if (safeInterval == 1) "Daily" else "Every $safeInterval days"
        RecurrenceRule.WEEKLY -> {
          val days = parseDaysOfWeek(daysOfWeekRaw)
          val dayText =
            if (days.isNotEmpty()) {
              " on " + weekDays.filter { it.first in days }.joinToString(", ") { it.second }
            } else ""
          (if (safeInterval == 1) "Weekly" else "Every $safeInterval weeks") + dayText
        }
        RecurrenceRule.MONTHLY ->
          if (safeInterval == 1) "Monthly" else "Every $safeInterval months"
        RecurrenceRule.YEARLY -> if (safeInterval == 1) "Yearly" else "Every $safeInterval years"
        RecurrenceRule.NONE -> "Does not repeat"
      }
    val ending =
      when {
        count != null && count > 0 -> ", $count times"
        untilEpochMillis != null -> ", until ${DayKey.fromEpochMillis(untilEpochMillis).shortMonthDay()}"
        else -> ""
      }
    return base + ending
  }
}

object DateFormatters {
  fun formatTime(epochMillis: Long, timeZoneId: String = ""): String {
    val fmt = SimpleDateFormat("h:mm a", Locale.getDefault())
    if (timeZoneId.isNotBlank()) fmt.timeZone = TimeZoneOptions.resolveTimeZone(timeZoneId)
    return fmt.format(epochMillis)
  }

  fun formatShortTime(epochMillis: Long): String {
    val cal = Calendar.getInstance().apply { timeInMillis = epochMillis }
    val min = cal.get(Calendar.MINUTE)
    val pattern = if (min == 0) "h a" else "h:mm a"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(cal.time)
  }

  fun formatTimeRange(startMillis: Long, endMillis: Long, isAllDay: Boolean, timeZoneId: String = ""): String {
    val startDay = DayKey.fromEpochMillis(startMillis, timeZoneId)
    val endDay = DayKey.fromEpochMillis(endMillis, timeZoneId)
    val isMultiDay = startDay != endDay
    if (isAllDay) {
      return if (isMultiDay) "${startDay.shortMonthDay()} – ${endDay.shortMonthDay()} (All day)"
      else "All day"
    }
    val zoneSuffix =
      if (timeZoneId.isNotBlank() && timeZoneId != java.util.TimeZone.getDefault().id) {
        " ${TimeZoneOptions.shortOffset(TimeZoneOptions.resolveTimeZone(timeZoneId), startMillis)}"
      } else ""
    return if (isMultiDay) {
      "${startDay.shortMonthDay()} ${formatTime(startMillis, timeZoneId)} – ${endDay.shortMonthDay()} ${formatTime(endMillis, timeZoneId)}$zoneSuffix"
    } else {
      "${formatTime(startMillis, timeZoneId)} – ${formatTime(endMillis, timeZoneId)}$zoneSuffix"
    }
  }

  fun formatHourLabel(hour24: Int): String {
    if (hour24 == 0) return ""
    val h = if (hour24 % 12 == 0) 12 else hour24 % 12
    val suffix = if (hour24 < 12) "AM" else "PM"
    return "$h $suffix"
  }

  fun formatRelativeSync(epochMillis: Long): String {
    if (epochMillis <= 0L) return "Never synced"
    val fmt = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
    return "Last synced ${fmt.format(epochMillis)}"
  }
}
