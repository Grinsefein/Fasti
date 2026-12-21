package com.lateinlabs.chronoself.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.local.ChronoDatabase
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.local.ServerConfigStore
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.AppPreferences
import com.lateinlabs.chronoself.data.model.AppScreen
import com.lateinlabs.chronoself.data.model.AppointmentSchedule
import com.lateinlabs.chronoself.data.model.CalendarViewMode
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.ServerConfig
import com.lateinlabs.chronoself.data.model.SharePermissions
import com.lateinlabs.chronoself.data.model.ShareRole
import com.lateinlabs.chronoself.data.model.SyncStatus
import com.lateinlabs.chronoself.data.model.toServerConfig
import com.lateinlabs.chronoself.data.nativecal.ColorDiagnosticReport
import com.lateinlabs.chronoself.data.nativecal.NativeCalendarBridge
import com.lateinlabs.chronoself.data.nativecal.RecoveryProgressState
import com.lateinlabs.chronoself.data.remote.ChronoApiService
import com.lateinlabs.chronoself.data.remote.CreateShareLinkRequest
import com.lateinlabs.chronoself.data.remote.ShareEntryDto
import com.lateinlabs.chronoself.data.remote.ShareLinkDto
import com.lateinlabs.chronoself.data.remote.UpdateShareLinkRequest
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import android.net.Uri
import com.lateinlabs.chronoself.data.model.RecurrenceFormatters
import com.lateinlabs.chronoself.data.model.TimeZoneOptions
import com.lateinlabs.chronoself.data.notifications.ReminderScheduler
import com.lateinlabs.chronoself.data.remote.SuggestSlotDto
import com.lateinlabs.chronoself.data.share.IcsExporter
import com.lateinlabs.chronoself.data.share.IcsImporter
import com.lateinlabs.chronoself.data.sync.BackgroundSyncScheduler
import com.lateinlabs.chronoself.widget.AgendaWidgetProvider
import com.lateinlabs.chronoself.widget.MonthWidgetProvider
import java.util.Calendar
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EventDraft(
  val existingId: String? = null,
  val editSingleOccurrenceOnly: Boolean = false,
  val editFollowingOnly: Boolean = false,
  val editingOccurrenceDay: DayKey? = null,
  val title: String = "",
  val description: String = "",
  val location: String = "",
  val meetingUrl: String = "",
  val eventType: EventType = EventType.EVENT,
  val calendarId: String = "cal-personal",
  val colorKey: String = "peacock",
  val startDay: DayKey = DayKey.today(),
  val startHour: Int = 9,
  val startMinute: Int = 0,
  val endDay: DayKey = DayKey.today(),
  val endHour: Int = 10,
  val endMinute: Int = 0,
  val isAllDay: Boolean = false,
  val timeZoneId: String = "",
  val endTimeZoneId: String = "",
  val recurrenceRule: RecurrenceRule = RecurrenceRule.NONE,
  val recurrenceInterval: Int = 1,
  val recurrenceDaysOfWeek: Set<Int> = emptySet(),
  val byMonthDay: String = "",
  val recurrenceUntilDay: DayKey? = null,
  val recurrenceCount: Int? = null,
  val attendeesText: String = "",
  val visibility: String = "default",
  val transparency: String = "opaque",
  val suggestedSlots: List<SuggestSlotDto> = emptyList(),
  val isFindingTime: Boolean = false,
  val reminderMinutes: Int = 15,
  val isStarred: Boolean = false,
  val isCompleted: Boolean = false,
  val attachmentUri: String? = null,
)

data class SearchFilterState(
  val isOpen: Boolean = false,
  val query: String = "",
  val eventType: EventType? = null,
  val starredOnly: Boolean = false,
  val calendarId: String? = null,
)

data class CalendarUiState(
  val currentScreen: AppScreen = AppScreen.CALENDAR,
  val selectedDate: DayKey = DayKey.today(),
  val viewMode: CalendarViewMode = CalendarViewMode.SCHEDULE,
  val isMonthPickerExpanded: Boolean = false,
  val accounts: List<AccountProfile> = listOf(AccountProfile()),
  val activeAccount: AccountProfile = AccountProfile(),
  val preferences: AppPreferences = AppPreferences(),
  val calendars: List<CalendarEntity> = emptyList(),
  val allEvents: List<EventEntity> = emptyList(),
  val visibleEvents: List<EventEntity> = emptyList(),
  val deletedEvents: List<EventEntity> = emptyList(),
  val serverConfig: ServerConfig = ServerConfig(),
  val syncStatus: SyncStatus = SyncStatus.LocalOnly,
  val pendingCount: Int = 0,
  val searchState: SearchFilterState = SearchFilterState(),
  val detailEvent: EventEntity? = null,
  val detailOccurrenceDay: DayKey? = null,
  val composerDraft: EventDraft? = null,
  val isAccountDialogOpen: Boolean = false,
  val isCreateCalendarOpen: Boolean = false,
  val shareTargetCalendar: CalendarEntity? = null,
  val calendarShares: List<ShareEntryDto> = emptyList(),
  val calendarShareLinks: List<ShareLinkDto> = emptyList(),
  val sharePublicSlug: String? = null,
  val shareError: String? = null,
  val hasNativeCalendarPermissions: Boolean = false,
  val nativeSyncSummary: String? = null,
  val recoveryProgress: RecoveryProgressState = RecoveryProgressState(),
  val colorDiagnostic: ColorDiagnosticReport? = null,
  val isInspectingColors: Boolean = false,
  val appointmentSchedules: List<AppointmentSchedule> = emptyList(),
  val isTestingHealth: Boolean = false,
  val healthCheckResult: String? = null,
  val authError: String? = null,
  val isAuthenticating: Boolean = false,
  val snackbarMessage: String? = null,
)
