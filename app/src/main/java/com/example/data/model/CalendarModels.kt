package com.example.data.model

import com.squareup.moshi.JsonClass
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

enum class AppScreen {
  CALENDAR,
  SETTINGS,
  BIN,
}

enum class CalendarViewMode(val label: String) {
  SCHEDULE("Schedule"),
  DAY("Day"),
  THREE_DAY("3 Day"),
  WEEK("Week"),
  MONTH("Month"),
}

enum class EventType(val label: String) {
  EVENT("Event"),
  TASK("Task"),
  OUT_OF_OFFICE("Out of office"),
  FOCUS("Focus time"),
}

enum class RecurrenceRule(val label: String) {
  NONE("Does not repeat"),
  DAILY("Every day"),
  WEEKLY("Every week"),
  MONTHLY("Every month"),
  YEARLY("Every year"),
}

enum class ShareRole(val label: String) {
  OWNER("Owner"),
  MANAGE("Manage sharing"),
  EDIT("Can edit"),
  VIEW("View only"),
  FREE_BUSY("Free/Busy only"),
}

@JsonClass(generateAdapter = true)
data class SharePermissions(
  val detailLevel: String = "FULL",
  val canCreate: Boolean = false,
  val canEdit: Boolean = false,
  val canDelete: Boolean = false,
  val canExport: Boolean = true,
  val canManageShares: Boolean = false,
) {
  val isFreeBusyOnly: Boolean
    get() = detailLevel == "FREE_BUSY"

  fun summaryLabel(): String =
    buildList {
        add(if (isFreeBusyOnly) "Free/Busy" else "Full details")
        if (canCreate) add("Add")
        if (canEdit) add("Edit")
        if (canDelete) add("Delete")
        if (canManageShares) add("Manage")
        else if (!canCreate && !canEdit && !canDelete && !isFreeBusyOnly) add("Read-only")
        if (canExport) add(".ics")
      }
      .joinToString(" • ")

  companion object {
    fun forRole(role: ShareRole): SharePermissions =
      when (role) {
        ShareRole.OWNER,
        ShareRole.MANAGE ->
          SharePermissions(
            detailLevel = "FULL",
            canCreate = true,
            canEdit = true,
            canDelete = true,
            canExport = true,
            canManageShares = true,
          )
        ShareRole.EDIT ->
          SharePermissions(
            detailLevel = "FULL",
            canCreate = true,
            canEdit = true,
            canDelete = true,
            canExport = true,
            canManageShares = false,
          )
        ShareRole.VIEW ->
          SharePermissions(
            detailLevel = "FULL",
            canCreate = false,
            canEdit = false,
            canDelete = false,
            canExport = true,
            canManageShares = false,
          )
        ShareRole.FREE_BUSY ->
          SharePermissions(
            detailLevel = "FREE_BUSY",
            canCreate = false,
            canEdit = false,
            canDelete = false,
            canExport = false,
            canManageShares = false,
          )
      }
  }
}

enum class ThemePreference(val label: String) {
  SYSTEM("System default"),
  LIGHT("Light"),
  DARK("Dark"),
}

enum class SyncState {
  SYNCED,
  PENDING_UPSERT,
  PENDING_DELETE,
}

sealed interface SyncStatus {
  data object LocalOnly : SyncStatus

  data class Synced(val lastSyncMillis: Long) : SyncStatus

  data object Syncing : SyncStatus

  data class PendingChanges(val count: Int) : SyncStatus

  data class Error(val message: String) : SyncStatus
}

@JsonClass(generateAdapter = true)
data class AccountProfile(
  val id: String = LOCAL_ACCOUNT_ID,
  val serverUrl: String = "",
  val authToken: String = "",
  val userEmail: String = "local@device",
  val userName: String = "Local Workspace",
  val lastSyncEpochMillis: Long = 0L,
  val autoSyncEnabled: Boolean = true,
  val isLocalOnly: Boolean = true,
) {
  val isConnected: Boolean
    get() = !isLocalOnly && serverUrl.isNotBlank() && authToken.isNotBlank()

  companion object {
    const val LOCAL_ACCOUNT_ID = "local"
  }
}

data class AppPreferences(
  val themePreference: ThemePreference = ThemePreference.SYSTEM,
  val weekStartDay: Int = Calendar.SUNDAY,
  val defaultDurationMinutes: Int = 60,
  val defaultReminderMinutes: Int = 15,
  val nativeSyncEnabled: Boolean = false,
  val remindersEnabled: Boolean = true,
  val backgroundSyncEnabled: Boolean = true,
  val syncIntervalMinutes: Int = 60,
  val showAllAccounts: Boolean = true,
)

data class ServerConfig(
  val accountId: String = AccountProfile.LOCAL_ACCOUNT_ID,
  val serverUrl: String = "",
  val authToken: String = "",
  val userEmail: String = "local@device",
  val userName: String = "Local Workspace",
  val lastSyncEpochMillis: Long = 0L,
  val autoSyncEnabled: Boolean = true,
  val isLocalOnly: Boolean = true,
) {
  val isConnected: Boolean
    get() = !isLocalOnly && serverUrl.isNotBlank() && authToken.isNotBlank()
}

fun AccountProfile.toServerConfig(): ServerConfig =
  ServerConfig(
    accountId = id,
    serverUrl = serverUrl,
    authToken = authToken,
    userEmail = userEmail,
    userName = userName,
    lastSyncEpochMillis = lastSyncEpochMillis,
    autoSyncEnabled = autoSyncEnabled,
    isLocalOnly = isLocalOnly,
  )

/**
 * Lightweight, API-24-safe calendar day key (1-indexed month 1..12 and day 1..31).
 */
data class DayKey(val year: Int, val month: Int, val day: Int) : Comparable<DayKey> {

  override fun compareTo(other: DayKey): Int {
    if (year != other.year) return year.compareTo(other.year)
    if (month != other.month) return month.compareTo(other.month)
    return day.compareTo(other.day)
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

  fun startEpochMillis(): Long = toCalendar(0, 0).timeInMillis

  fun epochMillisAt(hour: Int, minute: Int): Long = toCalendar(hour, minute).timeInMillis

  fun plusDays(days: Int): DayKey {
    val cal = toCalendar()
    cal.add(Calendar.DAY_OF_YEAR, days)
    return fromCalendar(cal)
  }

  fun plusMonths(months: Int): DayKey {
    val cal = toCalendar()
    cal.add(Calendar.MONTH, months)
    return fromCalendar(cal)
  }

  fun plusYears(years: Int): DayKey {
    val cal = toCalendar()
    cal.add(Calendar.YEAR, years)
    return fromCalendar(cal)
  }

  fun dayOfWeek(): Int = toCalendar().get(Calendar.DAY_OF_WEEK)

  fun shortDayName(): String =
    SimpleDateFormat("EEE", Locale.getDefault()).format(toCalendar().time)

  fun fullDayName(): String =
    SimpleDateFormat("EEEE", Locale.getDefault()).format(toCalendar().time)

  fun monthYearLabel(): String =
    SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(toCalendar().time)

  fun monthName(): String =
    SimpleDateFormat("MMMM", Locale.getDefault()).format(toCalendar().time)

  fun shortMonthDay(): String =
    SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(toCalendar().time)

  fun daysInMonth(): Int = toCalendar().getActualMaximum(Calendar.DAY_OF_MONTH)

  fun startOfWeek(firstDayOfWeek: Int = Calendar.SUNDAY): DayKey {
    val cal = toCalendar()
    while (cal.get(Calendar.DAY_OF_WEEK) != firstDayOfWeek) {
      cal.add(Calendar.DAY_OF_YEAR, -1)
    }
    return fromCalendar(cal)
  }

  fun daysUntil(other: DayKey): Int {
    val diff = other.startEpochMillis() - startEpochMillis()
    return Math.round(diff / 86_400_000.0).toInt()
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

  fun resolveTimeZone(timeZoneId: String): java.util.TimeZone =
    if (timeZoneId.isBlank()) java.util.TimeZone.getDefault()
    else java.util.TimeZone.getTimeZone(timeZoneId)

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
