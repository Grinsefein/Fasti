package com.lateinlabs.chronoself.data.share

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.RecurrenceFormatters
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.TimeZoneOptions
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object IcsExporter {

  fun buildIcsContent(event: EventEntity): String =
    buildCalendarIcsContent(calendarName = event.title, events = listOf(event))

  fun buildCalendarIcsContent(calendarName: String, events: List<EventEntity>): String {
    val utcFmt = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
      timeZone = TimeZone.getTimeZone("UTC")
    }
    val dateFmt = SimpleDateFormat("yyyyMMdd", Locale.US)

    val sb = StringBuilder()
    sb.appendLine("BEGIN:VCALENDAR")
    sb.appendLine("VERSION:2.0")
    sb.appendLine("PRODID:-//ChronoSelf//Android Calendar//EN")
    sb.appendLine("METHOD:PUBLISH")
    if (calendarName.isNotBlank()) {
      sb.appendLine("X-WR-CALNAME:${escapeText(calendarName)}")
    }
    for (event in events) {
      sb.appendLine("BEGIN:VEVENT")
      sb.appendLine("UID:${event.id}@chronoself")
      sb.appendLine("DTSTAMP:${utcFmt.format(Date(event.updatedAt))}")
      if (event.isAllDay) {
        val startDay = DayKey.fromEpochMillis(event.startEpochMillis, event.timeZoneId)
        val endExclusive = DayKey.fromEpochMillis(event.endEpochMillis, event.timeZoneId).plusDays(1)
        sb.appendLine("DTSTART;VALUE=DATE:${dateFmt.format(startDay.toCalendar().time)}")
        sb.appendLine("DTEND;VALUE=DATE:${dateFmt.format(endExclusive.toCalendar().time)}")
      } else if (event.timeZoneId.isNotBlank() && event.timeZoneId != "UTC") {
        val localFmt = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).apply {
          timeZone = TimeZoneOptions.resolveTimeZone(event.timeZoneId)
        }
        sb.appendLine("DTSTART;TZID=${event.timeZoneId}:${localFmt.format(Date(event.startEpochMillis))}")
        sb.appendLine("DTEND;TZID=${event.timeZoneId}:${localFmt.format(Date(event.endEpochMillis))}")
      } else {
        sb.appendLine("DTSTART:${utcFmt.format(Date(event.startEpochMillis))}")
        sb.appendLine("DTEND:${utcFmt.format(Date(event.endEpochMillis))}")
      }
      sb.appendLine("SUMMARY:${escapeText(event.title)}")
      if (event.description.isNotBlank()) {
        sb.appendLine("DESCRIPTION:${escapeText(event.description)}")
      }
      if (event.location.isNotBlank()) {
        sb.appendLine("LOCATION:${escapeText(event.location)}")
      }
      val rule = event.resolvedRecurrence()
      if (rule != RecurrenceRule.NONE) {
        val parts = mutableListOf("FREQ=${rule.name}")
        if (event.recurrenceInterval > 1) parts.add("INTERVAL=${event.recurrenceInterval}")
        if (rule == RecurrenceRule.WEEKLY) {
          val days = RecurrenceFormatters.parseDaysOfWeek(event.recurrenceDaysOfWeek)
          if (days.isNotEmpty()) {
            parts.add("BYDAY=" + days.sorted().joinToString(",") { RecurrenceFormatters.calendarDayToIcs(it) })
          }
        }
        when {
          event.recurrenceCount != null && event.recurrenceCount > 0 ->
            parts.add("COUNT=${event.recurrenceCount}")
          event.recurrenceUntilEpochMillis != null ->
            parts.add("UNTIL=${utcFmt.format(Date(event.recurrenceUntilEpochMillis))}")
        }
        sb.appendLine("RRULE:${parts.joinToString(";")}")
      }
      val exceptions = RecurrenceFormatters.parseExceptionDates(event.exceptionDates)
      if (exceptions.isNotEmpty()) {
        val exStr =
          exceptions.sorted().joinToString(",") {
            String.format(Locale.US, "%04d%02d%02d", it.year, it.month, it.day)
          }
        sb.appendLine("EXDATE;VALUE=DATE:$exStr")
      }
      if (event.reminderMinutes > 0) {
        sb.appendLine("BEGIN:VALARM")
        sb.appendLine("ACTION:DISPLAY")
        sb.appendLine("TRIGGER:-PT${event.reminderMinutes}M")
        sb.appendLine("DESCRIPTION:${escapeText(event.title)}")
        sb.appendLine("END:VALARM")
      }
      sb.appendLine("END:VEVENT")
    }
    sb.appendLine("END:VCALENDAR")
    return sb.toString()
  }

  fun shareEventAsIcs(context: Context, event: EventEntity) {
    val safeName = event.title.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifBlank { "invite" }
    shareFile(
      context = context,
      fileName = "$safeName.ics",
      content = buildIcsContent(event),
      mimeType = "text/calendar",
      chooserTitle = "Share event invite (.ics)",
    )
  }

  fun shareCalendarAsIcs(context: Context, calendarName: String, events: List<EventEntity>) {
    val safeName = calendarName.replace(Regex("[^A-Za-z0-9_-]"), "_").take(28).ifBlank { "calendar" }
    shareFile(
      context = context,
      fileName = "$safeName.ics",
      content = buildCalendarIcsContent(calendarName, events),
      mimeType = "text/calendar",
      chooserTitle = "Export $calendarName (.ics)",
    )
  }

  fun shareTextFile(context: Context, fileName: String, content: String) {
    shareFile(
      context = context,
      fileName = fileName,
      content = content,
      mimeType = "text/plain",
      chooserTitle = "Export $fileName",
    )
  }

  private fun shareFile(
    context: Context,
    fileName: String,
    content: String,
    mimeType: String,
    chooserTitle: String,
  ) {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val outFile = File(dir, fileName)
    outFile.writeText(content)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
    val intent =
      Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, fileName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    context.startActivity(Intent.createChooser(intent, chooserTitle))
  }

  private fun escapeText(raw: String): String =
    raw
      .replace("\\", "\\\\")
      .replace("\n", "\\n")
      .replace(",", "\\,")
      .replace(";", "\\;")
}
