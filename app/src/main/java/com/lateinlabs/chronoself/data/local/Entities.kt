package com.lateinlabs.chronoself.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.ShareRole
import com.lateinlabs.chronoself.data.model.SyncState

@Entity(tableName = "calendars")
data class CalendarEntity(
  @PrimaryKey val id: String,
  val accountId: String = AccountProfile.LOCAL_ACCOUNT_ID,
  val name: String,
  val colorKey: String = "peacock",
  val isVisible: Boolean = true,
  val isDefault: Boolean = false,
  val tzid: String = "",
  val kind: String = "primary",
  val sourceUrl: String? = null,
  val shareRole: String = ShareRole.OWNER.name,
  val detailLevel: String = "FULL",
  val permCreate: Boolean = true,
  val permEdit: Boolean = true,
  val permDelete: Boolean = true,
  val permManageShares: Boolean = true,
  val permExport: Boolean = true,
  val publicSlug: String? = null,
  val nativeCalendarId: Long? = null,
  val updatedAt: Long = System.currentTimeMillis(),
  val deletedAt: Long? = null,
  val syncState: String = SyncState.SYNCED.name,
) {
  fun resolvedShareRole(): ShareRole =
    ShareRole.entries.firstOrNull { it.name == shareRole } ?: ShareRole.OWNER

  val isOwner: Boolean
    get() = resolvedShareRole() == ShareRole.OWNER

  val isFreeBusyOnly: Boolean
    get() = !isOwner && detailLevel == "FREE_BUSY"

  val canCreate: Boolean
    get() = isOwner || (!isFreeBusyOnly && permCreate)

  val canEdit: Boolean
    get() = isOwner || (!isFreeBusyOnly && permEdit)

  val canDelete: Boolean
    get() = isOwner || (!isFreeBusyOnly && permDelete)

  val canExport: Boolean
    get() = isOwner || permExport

  val canManageShares: Boolean
    get() = isOwner || resolvedShareRole() == ShareRole.MANAGE || permManageShares
}

@Entity(tableName = "events")
data class EventEntity(
  @PrimaryKey val id: String,
  val accountId: String = AccountProfile.LOCAL_ACCOUNT_ID,
  val calendarId: String,
  val uid: String = "",
  val masterId: String? = null,
  val recurrenceIdUtc: Long? = null,
  val seriesLinkId: String? = null,
  val title: String,
  val description: String = "",
  val location: String = "",
  val meetingUrl: String = "",
  val eventType: String = EventType.EVENT.name,
  val startEpochMillis: Long,
  val endEpochMillis: Long,
  val startDate: String? = null,
  val endDate: String? = null,
  val isAllDay: Boolean = false,
  val colorKey: String = "peacock",
  val recurrenceRule: String = RecurrenceRule.NONE.name,
  val rrule: String = "",
  val recurrenceInterval: Int = 1,
  val recurrenceDaysOfWeek: String = "",
  val byMonthDay: String = "",
  val bySetPos: String = "",
  val recurrenceUntilEpochMillis: Long? = null,
  val untilUtc: Long? = null,
  val recurrenceCount: Int? = null,
  val exceptionDates: String = "",
  val seriesParentId: String? = null,
  val timeZoneId: String = "",
  val endTimeZoneId: String = "",
  val status: String = "confirmed",
  val transparency: String = "opaque",
  val visibility: String = "default",
  val organizerEmail: String = "",
  val sequence: Int = 0,
  val attendeesJson: String = "",
  val alarmsJson: String = "",
  val rsvpStatus: String = "",
  val reminderMinutes: Int = 15,
  val isStarred: Boolean = false,
  val isCompleted: Boolean = false,
  val attachmentUri: String? = null,
  val nativeEventId: Long? = null,
  val updatedAt: Long = System.currentTimeMillis(),
  val deletedAt: Long? = null,
  val syncState: String = SyncState.SYNCED.name,
) {
  fun resolvedEventType(): EventType =
    EventType.entries.firstOrNull { it.name == eventType } ?: EventType.EVENT

  fun resolvedRecurrence(): RecurrenceRule =
    RecurrenceRule.entries.firstOrNull { it.name == recurrenceRule } ?: RecurrenceRule.NONE

  val isRecurring: Boolean
    get() = resolvedRecurrence() != RecurrenceRule.NONE || rrule.isNotBlank()

  fun attendeeEmails(): List<String> =
    attendeesJson
      .split(",", ";", "\n")
      .map { it.trim() }
      .filter { it.contains("@") }
      .distinct()
}

@Entity(tableName = "pending_mutations")
data class PendingMutationEntity(
  @PrimaryKey val idempotencyKey: String,
  val accountId: String,
  val action: String,
  val payloadJson: String,
  val createdAt: Long = System.currentTimeMillis(),
)
