package com.lateinlabs.chronoself

import com.lateinlabs.chronoself.data.layout.CalendarLayoutEngine
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies Kotlin recurrence and layout engines against the EXACT shared JSON
 * fixtures tested by the Node.js server (`fixtures/calendar_fixtures.json`).
 */
class CalendarBlueprintFixturesTest {

  @Suppress("UNCHECKED_CAST")
  private fun loadFixtures(): Map<String, Any?> {
    val stream = javaClass.classLoader!!.getResourceAsStream("calendar_fixtures.json")
      ?: error("Missing calendar_fixtures.json in test resources")
    val json = stream.bufferedReader().readText()
    val moshi = Moshi.Builder().build()
    val type = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    return moshi.adapter<Map<String, Any?>>(type).fromJson(json) ?: emptyMap()
  }

  @Suppress("UNCHECKED_CAST")
  @Test
  fun sharedRecurrenceFixturesMatchBlueprint() {
    val fixtures = loadFixtures()["recurrenceFixtures"] as List<Map<String, Any?>>
    for (fx in fixtures) {
      val name = fx["name"] as String
      val evMap = fx["event"] as Map<String, Any?>
      val isAllDay = evMap["allDay"] as Boolean
      val rrule = evMap["rrule"] as String

      if (isAllDay) {
        val dates = CalendarRepository.expandAllDayDates(
          startDateStr = evMap["startDate"] as String,
          rrule = rrule,
          rangeFromDateStr = fx["rangeFromDate"] as String,
          rangeToDateStr = fx["rangeToDate"] as String,
        )
        val expected = fx["expectedDates"] as List<String>
        assertEquals("Fixture failed: $name", expected, dates)
      } else {
        val ev = EventEntity(
          id = evMap["id"] as String,
          calendarId = "c1",
          title = name,
          startEpochMillis = Instant.parse(evMap["startUtc"] as String).toEpochMilli(),
          endEpochMillis = Instant.parse(evMap["endUtc"] as String).toEpochMilli(),
          timeZoneId = evMap["tzid"] as String,
          rrule = rrule,
        )
        val occs = CalendarRepository.expandBlueprintOccurrences(
          event = ev,
          rangeFromUtc = Instant.parse(fx["rangeFromUtc"] as String).toEpochMilli(),
          rangeToUtc = Instant.parse(fx["rangeToUtc"] as String).toEpochMilli(),
        )
        val got = occs.map { Instant.ofEpochMilli(it.first).toString().replace(".000Z", "Z") }
        val expected = fx["expectedStartsUtc"] as List<String>
        assertEquals("Fixture failed: $name", expected, got)
      }
    }
  }

  @Test
  fun expansionCapsAtFiveThousandInstances() {
    val ev = EventEntity(
      id = "cap-test",
      calendarId = "c1",
      title = "Daily Forever",
      startEpochMillis = Instant.parse("2020-01-01T09:00:00Z").toEpochMilli(),
      endEpochMillis = Instant.parse("2020-01-01T10:00:00Z").toEpochMilli(),
      timeZoneId = "UTC",
      rrule = "FREQ=DAILY",
    )
    val occs = CalendarRepository.expandBlueprintOccurrences(
      event = ev,
      rangeFromUtc = Instant.parse("2020-01-01T00:00:00Z").toEpochMilli(),
      rangeToUtc = Instant.parse("2040-01-01T00:00:00Z").toEpochMilli(),
    )
    assertTrue("Expected <= 5000 occurrences, got ${occs.size}", occs.size <= 5000)
    assertEquals(5000, occs.size)
  }

  @Suppress("UNCHECKED_CAST")
  @Test
  fun sharedDayColumnAndMidnightSplitFixturesMatchBlueprint() {
    val fixtures = loadFixtures()["dayColumnFixtures"] as List<Map<String, Any?>>
    for (fx in fixtures) {
      val name = fx["name"] as String
      if (name == "midnight_crossing_split") {
        val ev = fx["event"] as Map<String, Any?>
        val segs = CalendarLayoutEngine.splitAcrossMidnight(
          startDay = ev["startDay"] as String,
          startMin = (ev["startMin"] as Number).toDouble(),
          endDay = ev["endDay"] as String,
          endMin = (ev["endMin"] as Number).toDouble(),
        )
        val expArr = fx["expectedSegments"] as List<Map<String, Any?>>
        assertEquals(expArr.size, segs.size)
        for (j in expArr.indices) {
          val e = expArr[j]
          assertEquals(e["day"] as String, segs[j].day)
          assertEquals((e["startMin"] as Number).toDouble(), segs[j].startMin, 0.001)
          assertEquals((e["endMin"] as Number).toDouble(), segs[j].endMin, 0.001)
          assertEquals(e["continuesBefore"] as Boolean, segs[j].continuesBefore)
          assertEquals(e["continuesAfter"] as Boolean, segs[j].continuesAfter)
        }
        continue
      }
      val evArr = fx["events"] as List<Map<String, Any?>>
      val inputs = evArr.map { obj ->
        CalendarLayoutEngine.DayLayoutInput(
          id = obj["id"] as String,
          startMin = (obj["startMin"] as Number).toDouble(),
          endMin = (obj["endMin"] as Number).toDouble(),
          payload = obj["id"] as String,
        )
      }
      val packed = CalendarLayoutEngine.packDayColumns(
        events = inputs,
        hourHeight = (fx["hourHeight"] as Number).toDouble(),
        minHeight = (fx["minHeight"] as Number).toDouble(),
      )
      if (fx.containsKey("expectedTotalColumns")) {
        val expCols = (fx["expectedTotalColumns"] as Number).toInt()
        assertTrue(name, packed.all { it.totalColumns == expCols })
        assertEquals(expCols, packed.map { it.column }.toSet().size)
      } else {
        val expArr = fx["expected"] as List<Map<String, Any?>>
        for (exp in expArr) {
          val id = exp["id"] as String
          val got = packed.first { it.id == id }
          assertEquals("$name $id column", (exp["column"] as Number).toInt(), got.column)
          assertEquals("$name $id totalColumns", (exp["totalColumns"] as Number).toInt(), got.totalColumns)
          if (exp.containsKey("span")) assertEquals("$name $id span", (exp["span"] as Number).toInt(), got.span)
          if (exp.containsKey("left")) assertEquals((exp["left"] as Number).toDouble(), got.left, 0.001)
          if (exp.containsKey("width")) assertEquals((exp["width"] as Number).toDouble(), got.width, 0.001)
          if (exp.containsKey("top")) assertEquals((exp["top"] as Number).toDouble(), got.top, 0.001)
          if (exp.containsKey("height")) assertEquals((exp["height"] as Number).toDouble(), got.height, 0.001)
        }
      }
    }
  }

  @Suppress("UNCHECKED_CAST")
  @Test
  fun sharedMonthLaneFixturesMatchBlueprint() {
    val fixtures = loadFixtures()["monthLaneFixtures"] as List<Map<String, Any?>>
    for (fx in fixtures) {
      val evArr = fx["events"] as List<Map<String, Any?>>
      val inputs = evArr.map { obj ->
        CalendarLayoutEngine.MonthLaneInput(
          id = obj["id"] as String,
          startDate = obj["startDate"] as String,
          endDateInclusive = obj["endDateInclusive"] as String,
          payload = obj["id"] as String,
        )
      }
      val res = CalendarLayoutEngine.packMonthWeekLanes(
        weekStart = fx["weekStart"] as String,
        events = inputs,
        maxLanes = (fx["maxLanes"] as Number).toInt(),
      )
      val expArr = fx["expectedSegments"] as List<Map<String, Any?>>
      for (exp in expArr) {
        val got = res.allClamped.first { it.id == exp["id"] as String }
        assertEquals((exp["startCol"] as Number).toInt(), got.startCol)
        assertEquals((exp["span"] as Number).toInt(), got.span)
        assertEquals((exp["lane"] as Number).toInt(), got.lane)
      }
      val expOverflow = fx["expectedOverflowByDay"] as Map<String, Any?>
      for ((key, value) in expOverflow) {
        assertEquals((value as Number).toInt(), res.overflowByDay[key.toInt()])
      }
    }
  }
}
