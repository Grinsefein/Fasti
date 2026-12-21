package com.lateinlabs.chronoself.data.share

import android.content.Context
import android.net.Uri
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.RecurrenceFormatters
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.SyncState
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

object IcsImporter {

  fun readAndParse(
    context: Context,
    uri: Uri,
    accountId: String,
    targetCalendarId: String,
    defaultColorKey: String,
  ): Result<List<EventEntity>> = runCatching {
    val raw =
      context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        ?: throw IllegalStateException("Could not read selected .ics file")
    parse(
      rawIcs = raw,
      accountId = accountId,
      targetCalendarId = targetCalendarId,
      defaultColorKey = defaultColorKey,
    )
  }

  fun parse(
    rawIcs: String,
    accountId: String,
    targetCalendarId: String,
    defaultColorKey: String = "peacock",
  ): List<EventEntity> {
    val unfolded = unfoldLines(rawIcs)
    val results = mutableListOf<EventEntity>()
    var inEvent = false
    var inAlarm = false
    var uid: String? = null
    var summary = ""
    var description = ""
    var location = ""
    var startPair: Pair<Long, Boolean>? = null
    var endPair: Pair<Long, Boolean>? = null
    var timeZoneId = ""
    var rrule = RecurrenceRule.NONE
    var interval = 1
    var byDays = ""
    var untilMillis: Long? = null
    var count: Int? = null
    val exDates = mutableSetOf<DayKey>()
    var reminderMinutes = 15
    var hasAlarm = false

    fun reset() {
      uid = null
      summary = ""
      description = ""
      location = ""
      startPair = null
      endPair = null
      timeZoneId = ""
      rrule = RecurrenceRule.NONE
      interval = 1
      byDays = ""
      untilMillis = null
      count = null
      exDates.clear()
      reminderMinutes = 15
      hasAlarm = false
      inAlarm = false
    }

    for (line in unfolded) {
      when {
        line.equals("BEGIN:VEVENT", ignoreCase = true) -> {
          inEvent = true
          reset()
        }
        line.equals("END:VEVENT", ignoreCase = true) -> {
          if (inEvent && startPair != null) {
            val (startMs, isAllDay) = startPair!!
            val rawEndMs = endPair?.first ?: (startMs + if (isAllDay) 86_340_000L else 3_600_000L)
            val endMs =
              if (isAllDay && rawEndMs > startMs && (rawEndMs - startMs) % 86_400_000L == 0L) {
                rawEndMs - 60_000L
              } else if (rawEndMs <= startMs) {
                startMs + 3_600_000L
              } else {
                rawEndMs
              }
            val cleanId =
              uid?.substringBefore('@')
                ?.replace(Regex("[^A-Za-z0-9_-]"), "_")
                ?.take(48)
                ?.takeIf { it.isNotBlank() }
                ?: UUID.randomUUID().toString()
            results.add(
              EventEntity(
                id = cleanId,
                accountId = accountId,
                calendarId = targetCalendarId,
                title = unescapeText(summary).ifBlank { "(Imported event)" },
                description = unescapeText(description),
                location = unescapeText(location),
                eventType = EventType.EVENT.name,
                startEpochMillis = startMs,
                endEpochMillis = endMs,
                isAllDay = isAllDay,
                colorKey = defaultColorKey,
                recurrenceRule = rrule.name,
                recurrenceInterval = interval,
                recurrenceDaysOfWeek = byDays,
                recurrenceUntilEpochMillis = untilMillis,
                recurrenceCount = count,
                exceptionDates = RecurrenceFormatters.encodeExceptionDates(exDates),
                timeZoneId = timeZoneId,
                reminderMinutes = if (hasAlarm) reminderMinutes else 0,
                updatedAt = System.currentTimeMillis(),
                syncState = SyncState.PENDING_UPSERT.name,
              )
            )
          }
          inEvent = false
        }
        line.equals("BEGIN:VALARM", ignoreCase = true) -> inAlarm = true
        line.equals("END:VALARM", ignoreCase = true) -> inAlarm = false
        !inEvent -> Unit
        inAlarm -> {
          if (line.startsWith("TRIGGER", ignoreCase = true)) {
            parseTriggerMinutes(line.substringAfter(':', ""))?.let {
              reminderMinutes = it
              hasAlarm = true
            }
          }
        }
        else -> {
          val colonIdx = line.indexOf(':')
          if (colonIdx <= 0) continue
          val keyPart = line.substring(0, colonIdx)
          val valuePart = line.substring(colonIdx + 1).trim()
          val baseKey = keyPart.substringBefore(';').uppercase(Locale.US)
          val params = keyPart.split(';').drop(1)
          val tzParam = params.firstOrNull { it.startsWith("TZID=", ignoreCase = true) }?.substringAfter('=')
          val isDateOnly = params.any { it.equals("VALUE=DATE", ignoreCase = true) } || valuePart.length == 8

          when (baseKey) {
            "UID" -> uid = valuePart
            "SUMMARY" -> summary = valuePart
            "DESCRIPTION" -> description = valuePart
            "LOCATION" -> location = valuePart
            "DTSTART" -> {
              if (!tzParam.isNullOrBlank()) timeZoneId = tzParam
              startPair = parseDateTime(valuePart, isDateOnly, tzParam)
            }
            "DTEND" -> {
              endPair = parseDateTime(valuePart, isDateOnly, tzParam ?: timeZoneId.ifBlank { null })
            }
            "RRULE" -> {
              val tokens = valuePart.split(';').mapNotNull {
                val eq = it.indexOf('=')
                if (eq > 0) it.substring(0, eq).uppercase(Locale.US) to it.substring(eq + 1)
                else null
              }.toMap()
              rrule =
                when (tokens["FREQ"]?.uppercase(Locale.US)) {
                  "DAILY" -> RecurrenceRule.DAILY
                  "WEEKLY" -> RecurrenceRule.WEEKLY
                  "MONTHLY" -> RecurrenceRule.MONTHLY
                  "YEARLY" -> RecurrenceRule.YEARLY
                  else -> RecurrenceRule.NONE
                }
              interval = tokens["INTERVAL"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
              count = tokens["COUNT"]?.toIntOrNull()?.takeIf { it > 0 }
              tokens["UNTIL"]?.let { untilRaw ->
                untilMillis = parseDateTime(untilRaw, untilRaw.length == 8, tzParam)?.first
              }
              tokens["BYDAY"]?.let { rawDays ->
                val mapped =
                  rawDays.split(',').mapNotNull { RecurrenceFormatters.icsDayToCalendar(it.takeLast(2)) }.toSet()
                byDays = RecurrenceFormatters.encodeDaysOfWeek(mapped)
              }
            }
            "EXDATE" -> {
              valuePart.split(',').forEach { token ->
                val clean = token.trim().take(8)
                if (clean.length == 8) {
                  val y = clean.substring(0, 4).toIntOrNull()
                  val m = clean.substring(4, 6).toIntOrNull()
                  val d = clean.substring(6, 8).toIntOrNull()
                  if (y != null && m != null && d != null) exDates.add(DayKey(y, m, d))
                }
              }
            }
          }
        }
      }
    }
    return results
  }

  private fun unfoldLines(raw: String): List<String> {
    val lines = raw.replace("\r\n", "\n").replace("\r", "\n").split('\n')
    val unfolded = mutableListOf<String>()
    for (line in lines) {
      if ((line.startsWith(' ') || line.startsWith('\t')) && unfolded.isNotEmpty()) {
        unfolded[unfolded.lastIndex] = unfolded.last() + line.drop(1)
      } else if (line.isNotBlank()) {
        unfolded.add(line)
      }
    }
    return unfolded
  }

  private fun parseDateTime(value: String, isDateOnly: Boolean, tzId: String?): Pair<Long, Boolean>? =
    runCatching {
      when {
        isDateOnly && value.length >= 8 -> {
          val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)
          val ms = fmt.parse(value.substring(0, 8))?.time ?: return null
          ms to true
        }
        value.endsWith("Z", ignoreCase = true) -> {
          val fmt = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
          }
          val ms = fmt.parse(value)?.time ?: return null
          ms to false
        }
        value.contains('T') -> {
          val fmt = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).apply {
            timeZone = if (!tzId.isNullOrBlank()) TimeZone.getTimeZone(tzId) else TimeZone.getDefault()
          }
          val ms = fmt.parse(value.take(15))?.time ?: return null
          ms to false
        }
        else -> null
      }
    }.getOrNull()

  private fun parseTriggerMinutes(raw: String): Int? {
    val cleaned = raw.trim().uppercase(Locale.US).removePrefix("-")
    val dayMatch = Regex("P(\\d+)D").find(cleaned)
    if (dayMatch != null) return dayMatch.groupValues[1].toIntOrNull()?.times(1440)
    val hourMatch = Regex("PT(\\d+)H").find(cleaned)
    if (hourMatch != null) return hourMatch.groupValues[1].toIntOrNull()?.times(60)
    val minMatch = Regex("PT(\\d+)M").find(cleaned)
    if (minMatch != null) return minMatch.groupValues[1].toIntOrNull()
    return null
  }

  private fun unescapeText(raw: String): String =
    raw
      .replace("\\n", "\n")
      .replace("\\N", "\n")
      .replace("\\,", ",")
      .replace("\\;", ";")
      .replace("\\\\", "\\")
}
