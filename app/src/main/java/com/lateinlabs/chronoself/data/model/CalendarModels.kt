package com.lateinlabs.chronoself.data.model

import com.squareup.moshi.JsonClass
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

enum class AppScreen {
  CALENDAR,
  SETTINGS,
  BIN,
  BOOKINGS,
}

enum class CalendarViewMode(val label: String) {
  SCHEDULE("Schedule"),
  DAY("Day"),
  THREE_DAY("3 Day"),
  WEEK("Week"),
  MONTH("Month"),
  YEAR("Year"),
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
