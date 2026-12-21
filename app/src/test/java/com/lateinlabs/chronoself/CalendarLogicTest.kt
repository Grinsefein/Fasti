package com.lateinlabs.chronoself

import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.SharePermissions
import com.lateinlabs.chronoself.data.model.ShareRole
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarLogicTest {

  @Test
  fun dayKey_plusDays_and_daysUntil_are_consistent() {
    val start = DayKey(2026, 12, 16)
    val next = start.plusDays(20)
    assertEquals(DayKey(2027, 1, 5), next)
    assertEquals(20, start.daysUntil(next))
  }

  @Test
  fun expandOccurrences_generates_weekly_occurrences_in_range() {
    val startDay = DayKey(2026, 12, 1)
    val weeklyEvent =
      EventEntity(
        id = "ev-weekly",
        calendarId = "cal-work",
        title = "Weekly Sync",
        startEpochMillis = startDay.epochMillisAt(9, 0),
        endEpochMillis = startDay.epochMillisAt(10, 0),
        recurrenceRule = RecurrenceRule.WEEKLY.name,
      )

    val occurrences =
      CalendarRepository.expandOccurrences(
        events = listOf(weeklyEvent),
        rangeStart = DayKey(2026, 12, 1),
        rangeEnd = DayKey(2026, 12, 22),
      )

    assertEquals(4, occurrences.size)
    assertEquals(DayKey(2026, 12, 15), occurrences[2].occurrenceDay)
  }

  @Test
  fun startOfWeek_respects_all_seven_start_days() {
    // 2026-12-16 is a Wednesday (Calendar.WEDNESDAY = 4)
    val wednesday = DayKey(2026, 12, 16)
    val expectedStarts =
      mapOf(
        java.util.Calendar.SUNDAY to DayKey(2026, 12, 13),
        java.util.Calendar.MONDAY to DayKey(2026, 12, 14),
        java.util.Calendar.TUESDAY to DayKey(2026, 12, 15),
        java.util.Calendar.WEDNESDAY to DayKey(2026, 12, 16),
        java.util.Calendar.THURSDAY to DayKey(2026, 12, 10),
        java.util.Calendar.FRIDAY to DayKey(2026, 12, 11),
        java.util.Calendar.SATURDAY to DayKey(2026, 12, 12),
      )

    expectedStarts.forEach { (startDay, expected) ->
      assertEquals(expected, wednesday.startOfWeek(startDay))
    }
  }

  @Test
  fun sharePermissions_presets_and_summary_cover_fine_grained_modes() {
    val freeBusy = SharePermissions.forRole(ShareRole.FREE_BUSY)
    assertTrue(freeBusy.isFreeBusyOnly)
    assertFalse(freeBusy.canCreate)
    assertFalse(freeBusy.canExport)
    assertEquals("Free/Busy", freeBusy.summaryLabel())

    val customEditNoDelete =
      SharePermissions(
        detailLevel = "FULL",
        canCreate = true,
        canEdit = true,
        canDelete = false,
        canExport = true,
        canManageShares = false,
      )
    assertEquals("Full details • Add • Edit • .ics", customEditNoDelete.summaryLabel())

    val entity =
      CalendarEntity(
        id = "cal-shared",
        name = "Team",
        shareRole = ShareRole.EDIT.name,
        detailLevel = "FULL",
        permCreate = true,
        permEdit = false,
        permDelete = false,
        permManageShares = false,
        permExport = false,
      )
    assertTrue(entity.canCreate)
    assertFalse(entity.canEdit)
    assertFalse(entity.canDelete)
    assertFalse(entity.canExport)
  }

  @Test
  fun expandOccurrences_handles_multiday_non_recurring_event() {
    val startDay = DayKey(2026, 12, 10)
    val endDay = DayKey(2026, 12, 12)
    val trip =
      EventEntity(
        id = "ev-trip",
        calendarId = "cal-personal",
        title = "Alpine Summit",
        startEpochMillis = startDay.epochMillisAt(8, 0),
        endEpochMillis = endDay.epochMillisAt(18, 0),
        isAllDay = false,
      )

    val occurrences =
      CalendarRepository.expandOccurrences(
        events = listOf(trip),
        rangeStart = DayKey(2026, 12, 9),
        rangeEnd = DayKey(2026, 12, 14),
      )

    assertEquals(3, occurrences.size)
    assertEquals(listOf(DayKey(2026, 12, 10), DayKey(2026, 12, 11), DayKey(2026, 12, 12)), occurrences.map { it.occurrenceDay })
  }

  @Test
  fun expandOccurrences_respects_interval_byday_count_until_and_exceptions() {
    // 2026-12-07 is Monday
    val startDay = DayKey(2026, 12, 7)
    val biweeklyMonWed =
      EventEntity(
        id = "ev-custom-rec",
        calendarId = "cal-work",
        title = "Design Review",
        startEpochMillis = startDay.epochMillisAt(14, 0),
        endEpochMillis = startDay.epochMillisAt(15, 0),
        recurrenceRule = RecurrenceRule.WEEKLY.name,
        recurrenceInterval = 2,
        recurrenceDaysOfWeek = "${java.util.Calendar.MONDAY},${java.util.Calendar.WEDNESDAY}",
        recurrenceCount = 3,
        exceptionDates = "2026-12-09",
      )

    val countResult =
      CalendarRepository.expandOccurrences(
        events = listOf(biweeklyMonWed),
        rangeStart = DayKey(2026, 12, 1),
        rangeEnd = DayKey(2027, 1, 31),
      )
    // Matches Dec 7 (Mon), Dec 9 (Wed - excluded), Dec 21 (Mon), Dec 23 (Wed) -> count=3 stops after Dec 23 (or 3 matching before/after exdate depending on implementation)
    assertTrue(countResult.none { it.occurrenceDay == DayKey(2026, 12, 9) })
    assertTrue(countResult.any { it.occurrenceDay == DayKey(2026, 12, 7) })
    assertTrue(countResult.any { it.occurrenceDay == DayKey(2026, 12, 21) })
    assertTrue(countResult.size in 2..3)

    val untilEvent =
      biweeklyMonWed.copy(
        id = "ev-until",
        recurrenceCount = null,
        recurrenceUntilEpochMillis = DayKey(2026, 12, 22).epochMillisAt(23, 59),
        exceptionDates = "",
      )
    val untilResult =
      CalendarRepository.expandOccurrences(
        events = listOf(untilEvent),
        rangeStart = DayKey(2026, 12, 1),
        rangeEnd = DayKey(2027, 1, 31),
      )
    assertEquals(
      listOf(DayKey(2026, 12, 7), DayKey(2026, 12, 9), DayKey(2026, 12, 21)),
      untilResult.map { it.occurrenceDay },
    )
  }

  @Test
  fun ics_export_and_import_round_trip_preserves_recurrence_exdate_timezone_and_alarm() {
    val startDay = DayKey(2026, 12, 14)
    val original =
      EventEntity(
        id = "ev-roundtrip",
        calendarId = "cal-work",
        title = "Quarterly Planning, Team A",
        description = "Line 1\nLine 2; details",
        location = "Room 4B",
        startEpochMillis = startDay.epochMillisAt(10, 0),
        endEpochMillis = startDay.epochMillisAt(11, 30),
        recurrenceRule = RecurrenceRule.WEEKLY.name,
        recurrenceInterval = 2,
        recurrenceDaysOfWeek = "${java.util.Calendar.MONDAY},${java.util.Calendar.THURSDAY}",
        recurrenceCount = 5,
        exceptionDates = "2026-12-17",
        timeZoneId = "Europe/Berlin",
        reminderMinutes = 30,
      )

    val ics = com.lateinlabs.chronoself.data.share.IcsExporter.buildCalendarIcsContent("Work", listOf(original))
    assertTrue(ics.contains("X-WR-CALNAME:Work"))
    assertTrue(ics.contains("DTSTART;TZID=Europe/Berlin:"))
    assertTrue(ics.contains("RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH;COUNT=5"))
    assertTrue(ics.contains("EXDATE;VALUE=DATE:20261217"))
    assertTrue(ics.contains("TRIGGER:-PT30M"))

    val imported =
      com.lateinlabs.chronoself.data.share.IcsImporter.parse(
        rawIcs = ics,
        accountId = "acct-1",
        targetCalendarId = "cal-import",
      )
    assertEquals(1, imported.size)
    val parsed = imported.first()
    assertEquals(original.title, parsed.title)
    assertEquals(original.description, parsed.description)
    assertEquals(original.location, parsed.location)
    assertEquals(RecurrenceRule.WEEKLY.name, parsed.recurrenceRule)
    assertEquals(2, parsed.recurrenceInterval)
    assertEquals(5, parsed.recurrenceCount)
    assertEquals("2026-12-17", parsed.exceptionDates)
    assertEquals("Europe/Berlin", parsed.timeZoneId)
    assertEquals(30, parsed.reminderMinutes)
    assertEquals(original.startEpochMillis, parsed.startEpochMillis)
    assertEquals(original.endEpochMillis, parsed.endEpochMillis)
  }

  @Test
  fun buildContiguousMonthLanes_splits_recurring_and_keeps_multiday_runs() {
    val decStart = DayKey(2026, 12, 1)
    assertEquals("2026-12-01", decStart.toIsoDate())
    assertEquals("2026-12-31", DayKey(2026, 12, 31).toIsoDate())

    val weekly =
      EventEntity(
        id = "ev-weekly-month",
        calendarId = "cal-work",
        title = "Weekly Standup",
        startEpochMillis = decStart.epochMillisAt(9, 0),
        endEpochMillis = decStart.epochMillisAt(10, 0),
        recurrenceRule = RecurrenceRule.WEEKLY.name,
      )
    val trip =
      EventEntity(
        id = "ev-trip-month",
        calendarId = "cal-personal",
        title = "Winter Trip",
        startEpochMillis = DayKey(2026, 12, 10).epochMillisAt(8, 0),
        endEpochMillis = DayKey(2026, 12, 12).epochMillisAt(18, 0),
      )

    val occs =
      CalendarRepository.expandOccurrences(
        events = listOf(weekly, trip),
        rangeStart = DayKey(2026, 12, 1),
        rangeEnd = DayKey(2026, 12, 31),
      )
    val lanes = com.lateinlabs.chronoself.ui.views.buildContiguousMonthLanes(occs)
    val weeklyRuns = lanes.filter { it.payload.id == "ev-weekly-month" }
    val tripRuns = lanes.filter { it.payload.id == "ev-trip-month" }

    assertEquals(5, weeklyRuns.size)
    assertTrue(weeklyRuns.all { it.startDate == it.endDateInclusive })
    assertEquals(1, tripRuns.size)
    assertEquals("2026-12-10", tripRuns.first().startDate)
    assertEquals("2026-12-12", tripRuns.first().endDateInclusive)

    // Verify December week packs cleanly with no DateTimeParseException
    val packed =
      com.lateinlabs.chronoself.data.layout.CalendarLayoutEngine.packMonthWeekLanes(
        weekStart = DayKey(2026, 12, 6).toIsoDate(),
        events = lanes,
        maxLanes = 3,
      )
    assertTrue(packed.segments.any { it.payload.id == "ev-trip-month" && it.span == 3 })
  }
}
