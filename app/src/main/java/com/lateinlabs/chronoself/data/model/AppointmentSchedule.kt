package com.lateinlabs.chronoself.data.model

import com.lateinlabs.chronoself.data.local.EventEntity
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.util.Calendar
import java.util.Locale
import java.util.UUID

@JsonClass(generateAdapter = true)
data class AppointmentSchedule(
  val id: String = UUID.randomUUID().toString(),
  val title: String = "30-min Meeting",
  val durationMinutes: Int = 30,
  val bufferBeforeMinutes: Int = 0,
  val bufferAfterMinutes: Int = 10,
  val maxBookingsPerDay: Int = 6,
  /** Calendar.SUNDAY (1) .. Calendar.SATURDAY (7) */
  val enabledDaysOfWeek: List<Int> =
    listOf(
      Calendar.MONDAY,
      Calendar.TUESDAY,
      Calendar.WEDNESDAY,
      Calendar.THURSDAY,
      Calendar.FRIDAY,
    ),
  val windowStartMinute: Int = 9 * 60,
  val windowEndMinute: Int = 17 * 60,
  val targetCalendarId: String = "cal-personal",
  val colorKey: String = "peacock",
  val location: String = "",
  val meetingUrl: String = "",
  val publicSlug: String = "",
  val isActive: Boolean = true,
  val updatedAt: Long = System.currentTimeMillis(),
) {
  fun normalizedSlug(): String =
    publicSlug.trim().ifBlank {
      title.lowercase(Locale.US)
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .ifBlank { "meeting" }
        .take(32) + "-" + id.take(6)
    }

  fun bookingUrlPreview(serverUrl: String): String {
    val cleanBase = serverUrl.trimEnd('/').ifBlank { "https://calendar.local" }
    return "$cleanBase/book/${normalizedSlug()}"
  }

  fun enabledDaysSummary(): String {
    val labels =
      mapOf(
        Calendar.MONDAY to "Mon",
        Calendar.TUESDAY to "Tue",
        Calendar.WEDNESDAY to "Wed",
        Calendar.THURSDAY to "Thu",
        Calendar.FRIDAY to "Fri",
        Calendar.SATURDAY to "Sat",
        Calendar.SUNDAY to "Sun",
      )
    val ordered = listOf(
      Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY,
      Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY,
    ).filter { it in enabledDaysOfWeek }
    return if (ordered.size == 5 &&
      Calendar.SATURDAY !in ordered &&
      Calendar.SUNDAY !in ordered
    ) {
      "Weekdays"
    } else if (ordered.size == 7) {
      "Every day"
    } else {
      ordered.mapNotNull { labels[it] }.joinToString(", ").ifBlank { "No days" }
    }
  }
}

data class BookableSlot(
  val day: DayKey,
  val startEpochMillis: Long,
  val endEpochMillis: Long,
  val startMinuteOfDay: Int,
  val endMinuteOfDay: Int,
) {
  fun timeLabel(): String {
    val sh = startMinuteOfDay / 60
    val sm = startMinuteOfDay % 60
    val eh = endMinuteOfDay / 60
    val em = endMinuteOfDay % 60
    return String.format(Locale.US, "%02d:%02d – %02d:%02d", sh, sm, eh, em)
  }
}

object AppointmentScheduleCodec {
  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val listType = Types.newParameterizedType(List::class.java, AppointmentSchedule::class.java)
  private val adapter = moshi.adapter<List<AppointmentSchedule>>(listType)

  fun decode(rawJson: String?): List<AppointmentSchedule> {
    if (rawJson.isNullOrBlank()) return emptyList()
    return runCatching { adapter.fromJson(rawJson) }.getOrNull().orEmpty()
  }

  fun encode(items: List<AppointmentSchedule>): String = adapter.toJson(items)
}

object AppointmentSlotCalculator {
  /**
   * Computes upcoming open bookable slots for [schedule] across [daysAhead] days,
   * skipping events marked busy ("opaque") and honoring buffer before/after and daily caps.
   */
  fun computeUpcomingSlots(
    schedule: AppointmentSchedule,
    allEvents: List<EventEntity>,
    startDay: DayKey = DayKey.today(),
    daysAhead: Int = 7,
  ): List<BookableSlot> {
    if (!schedule.isActive || schedule.durationMinutes <= 0) return emptyList()
    if (schedule.windowEndMinute <= schedule.windowStartMinute) return emptyList()

    val busyRanges =
      allEvents
        .filter {
          it.deletedAt == null &&
            !it.transparency.equals("transparent", ignoreCase = true) &&
            !(it.resolvedEventType() == EventType.TASK && it.isCompleted)
        }
        .map { it.startEpochMillis to it.endEpochMillis }

    val now = System.currentTimeMillis()
    val results = mutableListOf<BookableSlot>()
    val stepMin = schedule.durationMinutes.coerceAtLeast(15)
    val beforeMs = schedule.bufferBeforeMinutes.coerceAtLeast(0) * 60_000L
    val afterMs = schedule.bufferAfterMinutes.coerceAtLeast(0) * 60_000L

    for (offset in 0 until daysAhead) {
      val day = startDay.plusDays(offset)
      if (day.dayOfWeek() !in schedule.enabledDaysOfWeek) continue
      var countToday = 0
      var cursorMin = schedule.windowStartMinute
      while (cursorMin + schedule.durationMinutes <= schedule.windowEndMinute &&
        countToday < schedule.maxBookingsPerDay.coerceAtLeast(1)
      ) {
        val slotStart = day.epochMillisAt(cursorMin / 60, cursorMin % 60)
        val slotEnd = slotStart + schedule.durationMinutes * 60_000L
        if (slotStart > now + 5 * 60_000L) {
          val guardStart = slotStart - beforeMs
          val guardEnd = slotEnd + afterMs
          val conflicts = busyRanges.any { (bStart, bEnd) -> guardStart < bEnd && guardEnd > bStart }
          if (!conflicts) {
            results +=
              BookableSlot(
                day = day,
                startEpochMillis = slotStart,
                endEpochMillis = slotEnd,
                startMinuteOfDay = cursorMin,
                endMinuteOfDay = cursorMin + schedule.durationMinutes,
              )
            countToday++
          }
        }
        cursorMin += stepMin + schedule.bufferAfterMinutes.coerceAtLeast(0)
      }
    }
    return results
  }

  fun buildShareText(
    schedule: AppointmentSchedule,
    serverUrl: String,
    upcomingSlots: List<BookableSlot>,
  ): String =
    buildString {
      appendLine(schedule.title)
      appendLine("Duration: ${schedule.durationMinutes} min • ${schedule.enabledDaysSummary()}")
      if (schedule.location.isNotBlank()) appendLine("Location: ${schedule.location}")
      if (schedule.meetingUrl.isNotBlank()) appendLine("Link: ${schedule.meetingUrl}")
      appendLine("Booking page: ${schedule.bookingUrlPreview(serverUrl)}")
      if (upcomingSlots.isNotEmpty()) {
        appendLine()
        appendLine("Next available slots:")
        upcomingSlots.take(5).forEach { slot ->
          appendLine("• ${slot.day.shortMonthDay()} ${slot.timeLabel()}")
        }
      }
    }
}
