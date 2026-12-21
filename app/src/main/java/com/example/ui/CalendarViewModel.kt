package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.CalendarEntity
import com.example.data.local.ChronoDatabase
import com.example.data.local.EventEntity
import com.example.data.local.ServerConfigStore
import com.example.data.model.AccountProfile
import com.example.data.model.AppPreferences
import com.example.data.model.AppScreen
import com.example.data.model.CalendarViewMode
import com.example.data.model.DayKey
import com.example.data.model.EventType
import com.example.data.model.RecurrenceRule
import com.example.data.model.ServerConfig
import com.example.data.model.SharePermissions
import com.example.data.model.ShareRole
import com.example.data.model.SyncStatus
import com.example.data.model.toServerConfig
import com.example.data.nativecal.NativeCalendarBridge
import com.example.data.remote.ChronoApiService
import com.example.data.remote.CreateShareLinkRequest
import com.example.data.remote.ShareEntryDto
import com.example.data.remote.ShareLinkDto
import com.example.data.remote.UpdateShareLinkRequest
import com.example.data.repository.CalendarRepository
import android.net.Uri
import com.example.data.model.RecurrenceFormatters
import com.example.data.model.TimeZoneOptions
import com.example.data.notifications.ReminderScheduler
import com.example.data.remote.SuggestSlotDto
import com.example.data.share.IcsExporter
import com.example.data.share.IcsImporter
import com.example.data.sync.BackgroundSyncScheduler
import com.example.widget.AgendaWidgetProvider
import com.example.widget.MonthWidgetProvider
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
  val isTestingHealth: Boolean = false,
  val healthCheckResult: String? = null,
  val authError: String? = null,
  val isAuthenticating: Boolean = false,
  val snackbarMessage: String? = null,
)

class CalendarViewModel(application: Application) : AndroidViewModel(application) {

  private val repository: CalendarRepository
  private val nativeBridge = NativeCalendarBridge(application)

  private val _currentScreen = MutableStateFlow(AppScreen.CALENDAR)
  private val _selectedDate = MutableStateFlow(DayKey.today())
  private val _viewMode = MutableStateFlow(CalendarViewMode.SCHEDULE)
  private val _monthPickerExpanded = MutableStateFlow(false)
  private val _searchState = MutableStateFlow(SearchFilterState())
  private val _detailEventId = MutableStateFlow<String?>(null)
  private val _detailOccurrenceDay = MutableStateFlow<DayKey?>(null)
  private val _composerDraft = MutableStateFlow<EventDraft?>(null)
  private val _modalFlags = MutableStateFlow(ModalFlags())
  private val _shareUiState = MutableStateFlow(ShareUiState())
  private val _syncUiState = MutableStateFlow(SyncUiTuple())
  private val _snackbarMessage = MutableStateFlow<String?>(null)

  init {
    val db = ChronoDatabase.getInstance(application)
    repository =
      CalendarRepository(
        dao = db.calendarDao(),
        configStore = ServerConfigStore(application),
        api = ChronoApiService.create(),
        nativeBridge = nativeBridge,
      )

    viewModelScope.launch {
      repository.seedSampleDataIfEmpty()
      val prefs = repository.preferencesFlow.first()
      val active = repository.activeAccountFlow.first()
      val events = repository.getEventsSnapshot()
      ReminderScheduler.rescheduleUpcoming(application, events, prefs.remindersEnabled)
      BackgroundSyncScheduler.updateSchedule(
        context = application,
        enabled = prefs.backgroundSyncEnabled && active.isConnected && active.autoSyncEnabled,
        intervalMinutes = prefs.syncIntervalMinutes,
      )
      AgendaWidgetProvider.refreshAll(application)
      MonthWidgetProvider.refreshAll(application)

      val hasPerm = nativeBridge.hasCalendarPermissions()
      _syncUiState.update { it.copy(hasNativeCalendarPermissions = hasPerm) }
      if (hasPerm) {
        nativeBridge.registerObserver { syncNativeNow() }
        if (prefs.nativeSyncEnabled) {
          repository.syncWithNativeCalendar()
        }
      }
    }
  }

  override fun onCleared() {
    super.onCleared()
    nativeBridge.unregisterObserver()
  }

  private val dataFlow =
    combine(
      repository.accountsFlow,
      repository.activeAccountFlow,
      repository.preferencesFlow,
      repository.calendarsFlow,
      repository.eventsFlow,
    ) { accounts, activeAccount, prefs, calendars, events ->
      DataTuple(accounts, activeAccount, prefs, calendars, events)
    }

  private val navUiFlow =
    combine(_currentScreen, _selectedDate, _viewMode, _monthPickerExpanded, _searchState) {
      screen,
      date,
      mode,
      monthOpen,
      search ->
      NavTuple(screen, date, mode, monthOpen, search)
    }

  private val modalFlow =
    combine(
      _detailEventId,
      _composerDraft,
      _modalFlags,
      _shareUiState,
      _snackbarMessage,
    ) { detailId, draft, flags, shareState, snack ->
      ModalTuple(detailId, draft, flags, shareState, snack)
    }

  private val secondaryDataFlow =
    combine(repository.deletedEventsFlow, repository.pendingCountFlow) { deleted, pending ->
      deleted to pending
    }

  val uiState: StateFlow<CalendarUiState> =
    combine(dataFlow, navUiFlow, modalFlow, _syncUiState, secondaryDataFlow) {
        data,
        nav,
        modal,
        syncUi,
        (deletedEvents, pending) ->
        val visibleCalIds = data.calendars.filter { it.isVisible }.map { it.id }.toSet()
        val visibleEvents = data.events.filter { it.calendarId in visibleCalIds }
        val detailEvent = modal.detailId?.let { id -> data.events.firstOrNull { it.id == id } }
        val config = data.activeAccount.toServerConfig()
        val liveShareTarget =
          modal.shareState.targetCalendar?.let { target ->
            data.calendars.firstOrNull { it.id == target.id } ?: target
          }

        val computedSyncStatus =
          when {
            syncUi.isSyncing -> SyncStatus.Syncing
            syncUi.syncError != null -> SyncStatus.Error(syncUi.syncError)
            !config.isConnected -> SyncStatus.LocalOnly
            pending > 0 -> SyncStatus.PendingChanges(pending)
            else -> SyncStatus.Synced(config.lastSyncEpochMillis)
          }

        CalendarUiState(
          currentScreen = nav.screen,
          selectedDate = nav.selectedDate,
          viewMode = nav.viewMode,
          isMonthPickerExpanded = nav.monthExpanded,
          accounts = data.accounts,
          activeAccount = data.activeAccount,
          preferences = data.preferences,
          calendars = data.calendars,
          allEvents = data.events,
          visibleEvents = visibleEvents,
          deletedEvents = deletedEvents,
          serverConfig = config,
          syncStatus = computedSyncStatus,
          pendingCount = pending,
          searchState = nav.searchState,
          detailEvent = detailEvent,
          detailOccurrenceDay = _detailOccurrenceDay.value,
          composerDraft = modal.draft,
          isAccountDialogOpen = modal.flags.accountDialogOpen,
          isCreateCalendarOpen = modal.flags.createCalendarOpen,
          shareTargetCalendar = liveShareTarget,
          calendarShares = modal.shareState.shares,
          calendarShareLinks = modal.shareState.links,
          sharePublicSlug = modal.shareState.publicSlug,
          shareError = modal.shareState.error,
          hasNativeCalendarPermissions = syncUi.hasNativeCalendarPermissions,
          nativeSyncSummary = syncUi.nativeSyncSummary,
          isTestingHealth = syncUi.isTestingHealth,
          healthCheckResult = syncUi.healthResult,
          authError = syncUi.authError,
          isAuthenticating = syncUi.isAuthenticating,
          snackbarMessage = modal.snack,
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = CalendarUiState(),
      )

  fun navigateTo(screen: AppScreen) {
    _modalFlags.update { it.copy(accountDialogOpen = false) }
    _currentScreen.value = screen
  }

  fun selectDate(day: DayKey) {
    _selectedDate.value = day
  }

  fun jumpToToday() {
    _selectedDate.value = DayKey.today()
    _monthPickerExpanded.value = false
  }

  fun setViewMode(mode: CalendarViewMode) {
    _viewMode.value = mode
    _currentScreen.value = AppScreen.CALENDAR
  }

  fun toggleMonthPicker() {
    _monthPickerExpanded.update { !it }
  }

  fun closeMonthPicker() {
    _monthPickerExpanded.value = false
  }

  fun openSearch() {
    _searchState.update { it.copy(isOpen = true) }
  }

  fun closeSearch() {
    _searchState.value = SearchFilterState()
  }

  fun updateSearchQuery(query: String) {
    _searchState.update { it.copy(query = query) }
  }

  fun setSearchTypeFilter(type: EventType?) {
    _searchState.update { it.copy(eventType = if (it.eventType == type) null else type) }
  }

  fun toggleSearchStarredOnly() {
    _searchState.update { it.copy(starredOnly = !it.starredOnly) }
  }

  fun setSearchCalendarFilter(calendarId: String?) {
    _searchState.update {
      it.copy(calendarId = if (it.calendarId == calendarId) null else calendarId)
    }
  }

  fun openEventDetail(event: EventEntity, occurrenceDay: DayKey? = null) {
    _detailEventId.value = event.id
    _detailOccurrenceDay.value = occurrenceDay ?: DayKey.fromEpochMillis(event.startEpochMillis, event.timeZoneId)
  }

  fun openEventDetailById(eventId: String) {
    _detailEventId.value = eventId
    _detailOccurrenceDay.value = null
  }

  fun closeEventDetail() {
    _detailEventId.value = null
    _detailOccurrenceDay.value = null
  }

  fun openNewDraft(
    type: EventType,
    day: DayKey = _selectedDate.value,
    hour: Int? = null,
  ) {
    val editableCals = uiState.value.calendars.filter { it.canCreate }
    val defaultCal =
      editableCals.firstOrNull {
        if (type == EventType.TASK) it.name.contains("Task", ignoreCase = true) else it.isDefault
      } ?: editableCals.firstOrNull() ?: uiState.value.calendars.firstOrNull()
    val startHour = hour ?: (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) + 1).coerceIn(8, 20)
    val durationHours = (uiState.value.preferences.defaultDurationMinutes / 60).coerceAtLeast(1)
    val endHour = (startHour + durationHours).coerceAtMost(23)
    _composerDraft.value =
      EventDraft(
        eventType = type,
        calendarId = defaultCal?.id ?: "cal-personal",
        colorKey = defaultCal?.colorKey ?: "peacock",
        startDay = day,
        startHour = startHour,
        startMinute = 0,
        endDay = day,
        endHour = endHour,
        endMinute = 0,
        reminderMinutes = uiState.value.preferences.defaultReminderMinutes,
      )
  }

  fun openEditDraft(
    event: EventEntity,
    singleOccurrenceOnly: Boolean = false,
    editFollowingOnly: Boolean = false,
  ) {
    val tz = TimeZoneOptions.resolveTimeZone(event.timeZoneId)
    val occDay = _detailOccurrenceDay.value ?: DayKey.fromEpochMillis(event.startEpochMillis, event.timeZoneId)
    val startCal = Calendar.getInstance(tz).apply { timeInMillis = event.startEpochMillis }
    val endCal = Calendar.getInstance(tz).apply { timeInMillis = event.endEpochMillis }
    val durationDays =
      DayKey.fromCalendar(startCal).daysUntil(DayKey.fromCalendar(endCal)).coerceAtLeast(0)
    val shiftToOccurrence = singleOccurrenceOnly || editFollowingOnly
    val draftStartDay = if (shiftToOccurrence) occDay else DayKey.fromCalendar(startCal)
    val draftEndDay = if (shiftToOccurrence) occDay.plusDays(durationDays) else DayKey.fromCalendar(endCal)
    _detailEventId.value = null
    _detailOccurrenceDay.value = null
    _composerDraft.value =
      EventDraft(
        existingId = event.id,
        editSingleOccurrenceOnly = singleOccurrenceOnly,
        editFollowingOnly = editFollowingOnly,
        editingOccurrenceDay = if (shiftToOccurrence) occDay else null,
        title = event.title,
        description = event.description,
        location = event.location,
        meetingUrl = event.meetingUrl,
        eventType = event.resolvedEventType(),
        calendarId = event.calendarId,
        colorKey = event.colorKey,
        startDay = draftStartDay,
        startHour = startCal.get(Calendar.HOUR_OF_DAY),
        startMinute = startCal.get(Calendar.MINUTE),
        endDay = draftEndDay,
        endHour = endCal.get(Calendar.HOUR_OF_DAY),
        endMinute = endCal.get(Calendar.MINUTE),
        isAllDay = event.isAllDay,
        timeZoneId = event.timeZoneId,
        endTimeZoneId = event.endTimeZoneId,
        recurrenceRule = if (singleOccurrenceOnly) RecurrenceRule.NONE else event.resolvedRecurrence(),
        recurrenceInterval = if (singleOccurrenceOnly) 1 else event.recurrenceInterval.coerceAtLeast(1),
        recurrenceDaysOfWeek =
          if (singleOccurrenceOnly) emptySet()
          else RecurrenceFormatters.parseDaysOfWeek(event.recurrenceDaysOfWeek),
        byMonthDay = if (singleOccurrenceOnly) "" else event.byMonthDay,
        recurrenceUntilDay =
          if (singleOccurrenceOnly) null
          else (event.untilUtc ?: event.recurrenceUntilEpochMillis)?.let { DayKey.fromEpochMillis(it, event.timeZoneId) },
        recurrenceCount = if (singleOccurrenceOnly) null else event.recurrenceCount,
        attendeesText = event.attendeesJson,
        visibility = event.visibility,
        transparency = event.transparency,
        reminderMinutes = event.reminderMinutes,
        isStarred = event.isStarred,
        isCompleted = event.isCompleted,
        attachmentUri = event.attachmentUri,
      )
  }

  fun updateDraft(transform: (EventDraft) -> EventDraft) {
    _composerDraft.update { it?.let(transform) }
  }

  fun closeComposer() {
    _composerDraft.value = null
  }

  fun saveDraft() {
    val draft = _composerDraft.value ?: return
    val cleanTitle =
      draft.title.trim().ifEmpty {
        when (draft.eventType) {
          EventType.TASK -> "Untitled task"
          EventType.OUT_OF_OFFICE -> "Out of office"
          EventType.FOCUS -> "Focus time"
          EventType.EVENT -> "(No title)"
        }
      }
    val safeEndDay = if (draft.endDay < draft.startDay) draft.startDay else draft.endDay
    val startMillis =
      if (draft.isAllDay) draft.startDay.startEpochMillis()
      else TimeZoneOptions.epochMillisInZone(draft.startDay, draft.startHour, draft.startMinute, draft.timeZoneId)
    var endMillis =
      if (draft.isAllDay) safeEndDay.epochMillisAt(23, 59)
      else TimeZoneOptions.epochMillisInZone(safeEndDay, draft.endHour, draft.endMinute, draft.timeZoneId)
    if (endMillis <= startMillis) {
      endMillis = startMillis + 3_600_000L
    }
    val existing = draft.existingId?.let { id -> uiState.value.allEvents.firstOrNull { it.id == id } }
    val untilMillis =
      draft.recurrenceUntilDay?.let { TimeZoneOptions.epochMillisInZone(it, 23, 59, draft.timeZoneId) }

    val builtRrule =
      if (draft.recurrenceRule == RecurrenceRule.NONE) ""
      else buildString {
        append("FREQ=").append(draft.recurrenceRule.name)
        if (draft.recurrenceInterval > 1) append(";INTERVAL=").append(draft.recurrenceInterval)
        if (draft.byMonthDay.isNotBlank()) append(";BYMONTHDAY=").append(draft.byMonthDay.trim())
        if (draft.recurrenceCount != null && draft.recurrenceCount > 0) append(";COUNT=").append(draft.recurrenceCount)
      }

    val targetCalendar = uiState.value.calendars.firstOrNull { it.id == draft.calendarId }
    val resolvedAccountId =
      existing?.accountId?.ifBlank { null }
        ?: targetCalendar?.accountId?.ifBlank { null }
        ?: uiState.value.activeAccount.id

    val entity =
      EventEntity(
        id = draft.existingId.orEmpty(),
        accountId = resolvedAccountId,
        calendarId = draft.calendarId,
        uid = existing?.uid.orEmpty(),
        seriesLinkId = existing?.seriesLinkId,
        title = cleanTitle,
        description = draft.description.trim(),
        location = draft.location.trim(),
        meetingUrl = draft.meetingUrl.trim(),
        eventType = draft.eventType.name,
        startEpochMillis = startMillis,
        endEpochMillis = endMillis,
        startDate = if (draft.isAllDay) draft.startDay.toIsoDate() else null,
        endDate = if (draft.isAllDay) safeEndDay.plusDays(1).toIsoDate() else null,
        isAllDay = draft.isAllDay,
        colorKey = draft.colorKey,
        recurrenceRule = draft.recurrenceRule.name,
        rrule = builtRrule,
        recurrenceInterval = draft.recurrenceInterval.coerceAtLeast(1),
        recurrenceDaysOfWeek =
          if (draft.recurrenceRule == RecurrenceRule.WEEKLY)
            RecurrenceFormatters.encodeDaysOfWeek(draft.recurrenceDaysOfWeek)
          else "",
        byMonthDay = draft.byMonthDay.trim(),
        recurrenceUntilEpochMillis = if (draft.recurrenceCount != null) null else untilMillis,
        untilUtc = if (draft.recurrenceCount != null) null else untilMillis,
        recurrenceCount = draft.recurrenceCount?.takeIf { it > 0 },
        exceptionDates = if (draft.editSingleOccurrenceOnly || draft.editFollowingOnly) "" else existing?.exceptionDates.orEmpty(),
        seriesParentId = existing?.seriesParentId,
        timeZoneId = draft.timeZoneId,
        endTimeZoneId = draft.endTimeZoneId.trim(),
        visibility = draft.visibility,
        transparency = draft.transparency,
        attendeesJson = draft.attendeesText.trim(),
        rsvpStatus = existing?.rsvpStatus.orEmpty(),
        sequence = if (existing != null) existing.sequence + 1 else 0,
        reminderMinutes = draft.reminderMinutes,
        isStarred = draft.isStarred,
        isCompleted = draft.isCompleted,
        attachmentUri = draft.attachmentUri,
      )

    viewModelScope.launch {
      when {
        draft.editSingleOccurrenceOnly && existing != null && draft.editingOccurrenceDay != null ->
          repository.saveDetachedOccurrence(existing, draft.editingOccurrenceDay, entity)
        draft.editFollowingOnly && existing != null && draft.editingOccurrenceDay != null ->
          repository.splitSeriesFollowing(existing, draft.editingOccurrenceDay, entity)
        else -> repository.saveEvent(entity)
      }
      refreshSideEffects()
      _composerDraft.value = null
      _selectedDate.value = draft.startDay
      val activeAcc = uiState.value.activeAccount
      val savedAcc = uiState.value.accounts.firstOrNull { it.id == resolvedAccountId } ?: activeAcc
      val baseMessage =
        when {
          draft.editSingleOccurrenceOnly -> "Updated this occurrence"
          draft.editFollowingOnly -> "Updated this and following events"
          draft.existingId == null -> "${draft.eventType.label} saved"
          else -> "Changes saved"
        }
      _snackbarMessage.value =
        if (savedAcc.isConnected && !savedAcc.autoSyncEnabled) {
          "$baseMessage • Auto-sync is deactivated"
        } else {
          baseMessage
        }
    }
  }

  fun toggleTaskCompleted(event: EventEntity) {
    viewModelScope.launch {
      repository.toggleTaskCompleted(event)
      refreshSideEffects()
    }
  }

  fun toggleStarred(event: EventEntity) {
    viewModelScope.launch { repository.toggleStarred(event) }
  }

  fun deleteEvent(event: EventEntity) {
    viewModelScope.launch {
      _detailEventId.value = null
      _detailOccurrenceDay.value = null
      ReminderScheduler.cancelForEvent(getApplication(), event)
      repository.deleteEvent(event.id)
      refreshSideEffects()
      _snackbarMessage.value = "Moved \"${event.title}\" to Bin"
    }
  }

  fun deleteSingleOccurrence(event: EventEntity, occurrenceDay: DayKey) {
    viewModelScope.launch {
      _detailEventId.value = null
      _detailOccurrenceDay.value = null
      repository.addRecurrenceException(event, occurrenceDay)
      refreshSideEffects()
      _snackbarMessage.value = "Removed occurrence on ${occurrenceDay.shortMonthDay()}"
    }
  }

  fun deleteFollowingOccurrences(event: EventEntity, occurrenceDay: DayKey) {
    viewModelScope.launch {
      _detailEventId.value = null
      _detailOccurrenceDay.value = null
      repository.deleteSeriesFollowing(event, occurrenceDay)
      refreshSideEffects()
      _snackbarMessage.value = "Removed this and following occurrences"
    }
  }

  fun submitRsvp(event: EventEntity, partstat: String) {
    viewModelScope.launch {
      repository.submitRsvp(event, partstat)
        .onSuccess { _snackbarMessage.value = "RSVP updated: ${partstat.replaceFirstChar { it.uppercase() }}" }
        .onFailure { _snackbarMessage.value = it.localizedMessage ?: "Saved RSVP locally" }
    }
  }

  fun findTimeForDraft() {
    val draft = _composerDraft.value ?: return
    val attendees = draft.attendeesText.trim()
    val fromUtc = TimeZoneOptions.epochMillisInZone(draft.startDay, 0, 0, draft.timeZoneId)
    val toUtc = fromUtc + 7 * 86_400_000L
    _composerDraft.update { it?.copy(isFindingTime = true) }
    viewModelScope.launch {
      repository.suggestMeetingTimes(attendees, 30, fromUtc, toUtc)
        .onSuccess { slots ->
          _composerDraft.update { it?.copy(isFindingTime = false, suggestedSlots = slots.take(6)) }
        }
        .onFailure { err ->
          _composerDraft.update { it?.copy(isFindingTime = false) }
          _snackbarMessage.value = err.localizedMessage ?: "Connect a server to find free times"
        }
    }
  }

  fun rescheduleEventTime(event: EventEntity, newStartMillis: Long, newEndMillis: Long) {
    val safeEnd = newEndMillis.coerceAtLeast(newStartMillis + 15 * 60_000L)
    viewModelScope.launch {
      repository.saveEvent(
        event.copy(
          startEpochMillis = newStartMillis,
          endEpochMillis = safeEnd,
          sequence = event.sequence + 1,
        )
      )
      refreshSideEffects()
      _snackbarMessage.value = "Rescheduled \"${event.title}\""
    }
  }

  fun openNewDraftAtTime(day: DayKey, startMinutes: Int, endMinutes: Int) {
    val sH = (startMinutes / 60).coerceIn(0, 23)
    val sM = (startMinutes % 60).coerceIn(0, 59)
    val safeEnd = endMinutes.coerceAtLeast(startMinutes + 30).coerceAtMost(23 * 60 + 59)
    val eH = (safeEnd / 60).coerceIn(0, 23)
    val eM = (safeEnd % 60).coerceIn(0, 59)
    val editableCals = uiState.value.calendars.filter { it.canCreate }
    val defaultCal = editableCals.firstOrNull { it.isDefault } ?: editableCals.firstOrNull()
    _composerDraft.value =
      EventDraft(
        eventType = EventType.EVENT,
        calendarId = defaultCal?.id ?: "cal-personal",
        colorKey = defaultCal?.colorKey ?: "peacock",
        startDay = day,
        startHour = sH,
        startMinute = sM,
        endDay = day,
        endHour = eH,
        endMinute = eM,
        reminderMinutes = uiState.value.preferences.defaultReminderMinutes,
      )
  }

  fun importIcsUri(uri: Uri, targetCalendarId: String?) {
    viewModelScope.launch {
      val cal =
        uiState.value.calendars.firstOrNull { it.id == targetCalendarId }
          ?: uiState.value.calendars.firstOrNull { it.canCreate }
          ?: uiState.value.calendars.firstOrNull()
      if (cal == null) {
        _snackbarMessage.value = "Create a calendar before importing .ics events"
        return@launch
      }
      IcsImporter.readAndParse(
          context = getApplication(),
          uri = uri,
          accountId = uiState.value.activeAccount.id,
          targetCalendarId = cal.id,
          defaultColorKey = cal.colorKey,
        )
        .onSuccess { parsed ->
          if (parsed.isEmpty()) {
            _snackbarMessage.value = "No valid events found in .ics file"
          } else {
            val count = repository.importEvents(parsed)
            refreshSideEffects()
            _snackbarMessage.value = "Imported $count event${if (count == 1) "" else "s"} into ${cal.name}"
          }
        }
        .onFailure { err ->
          _snackbarMessage.value = "Import failed: ${err.localizedMessage ?: "Invalid .ics"}"
        }
    }
  }

  fun exportCalendarIcs(calendar: CalendarEntity?) {
    val events =
      if (calendar == null) uiState.value.allEvents
      else uiState.value.allEvents.filter { it.calendarId == calendar.id }
    val name = calendar?.name ?: "ChronoSelf_All_Calendars"
    if (events.isEmpty()) {
      _snackbarMessage.value = "No events to export from $name"
      return
    }
    IcsExporter.shareCalendarAsIcs(getApplication(), name, events)
  }

  private suspend fun refreshSideEffects() {
    val app = getApplication<Application>()
    val enabled = repository.isRemindersEnabled()
    val events = repository.getEventsSnapshot()
    ReminderScheduler.rescheduleUpcoming(app, events, enabled)
    AgendaWidgetProvider.refreshAll(app)
    MonthWidgetProvider.refreshAll(app)
  }

  fun restoreEvent(event: EventEntity) {
    viewModelScope.launch {
      repository.restoreEvent(event.id)
      refreshSideEffects()
      _snackbarMessage.value = "Restored \"${event.title}\""
    }
  }

  fun permanentlyDeleteEvent(event: EventEntity) {
    viewModelScope.launch {
      repository.permanentlyDeleteEvent(event.id)
      refreshSideEffects()
      _snackbarMessage.value = "Permanently deleted \"${event.title}\""
    }
  }

  fun emptyBin() {
    viewModelScope.launch {
      repository.emptyBin()
      refreshSideEffects()
      _snackbarMessage.value = "Bin emptied"
    }
  }

  fun toggleCalendarVisibility(calendar: CalendarEntity) {
    viewModelScope.launch {
      repository.setCalendarVisibility(calendar.id, !calendar.isVisible)
      AgendaWidgetProvider.refreshAll(getApplication())
    }
  }

  fun openCreateCalendarDialog() {
    _modalFlags.update { it.copy(createCalendarOpen = true) }
  }

  fun closeCreateCalendarDialog() {
    _modalFlags.update { it.copy(createCalendarOpen = false) }
  }

  fun createCalendar(name: String, colorKey: String) {
    if (name.isBlank()) return
    viewModelScope.launch {
      repository.createCalendar(name, colorKey)
      _modalFlags.update { it.copy(createCalendarOpen = false) }
      _snackbarMessage.value = "Calendar \"$name\" created"
    }
  }

  fun updateCalendarDetails(name: String, colorKey: String, isDefault: Boolean) {
    val target = uiState.value.shareTargetCalendar ?: return
    viewModelScope.launch {
      repository.updateCalendarDetails(target, name, colorKey, isDefault)
      _snackbarMessage.value = "Updated \"$name\""
    }
  }

  fun openAccountDialog() {
    _modalFlags.update { it.copy(accountDialogOpen = true) }
  }

  fun closeAccountDialog() {
    _modalFlags.update { it.copy(accountDialogOpen = false) }
  }

  fun switchAccount(accountId: String) {
    viewModelScope.launch {
      repository.switchAccount(accountId)
      val active = repository.activeAccountFlow.first()
      val prefs = repository.preferencesFlow.first()
      BackgroundSyncScheduler.updateSchedule(
        context = getApplication(),
        enabled = prefs.backgroundSyncEnabled && active.isConnected && active.autoSyncEnabled,
        intervalMinutes = prefs.syncIntervalMinutes,
      )
      refreshSideEffects()
      _modalFlags.update { it.copy(accountDialogOpen = false) }
      _snackbarMessage.value =
        if (active.isConnected && !active.autoSyncEnabled) {
          "Switched to ${active.userName} • Auto-sync is deactivated"
        } else {
          "Switched to ${active.userName}"
        }
    }
  }

  fun removeAccount(accountId: String) {
    viewModelScope.launch {
      repository.removeAccount(accountId)
      _snackbarMessage.value = "Account removed"
    }
  }

  fun openShareCalendar(calendar: CalendarEntity) {
    _shareUiState.value =
      ShareUiState(targetCalendar = calendar, publicSlug = calendar.publicSlug)
    if (uiState.value.activeAccount.isConnected && calendar.canManageShares) {
      viewModelScope.launch {
        repository
          .getCalendarShares(calendar.id)
          .onSuccess { resp ->
            _shareUiState.update {
              it.copy(
                shares = resp.shares,
                links = resp.links,
                publicSlug = resp.publicSlug,
                error = null,
              )
            }
          }
          .onFailure { err ->
            _shareUiState.update { it.copy(error = err.localizedMessage) }
          }
      }
    }
  }

  fun closeShareCalendar() {
    _shareUiState.value = ShareUiState()
  }

  fun addCalendarShare(email: String, role: ShareRole, permissions: SharePermissions) {
    val cal = uiState.value.shareTargetCalendar ?: return
    viewModelScope.launch {
      repository
        .addCalendarShare(cal.id, email, role.name, permissions)
        .onSuccess { resp ->
          _shareUiState.update {
            it.copy(
              shares = resp.shares,
              links = resp.links,
              publicSlug = resp.publicSlug,
              error = null,
            )
          }
          _snackbarMessage.value = "Shared with $email"
        }
        .onFailure { err ->
          _shareUiState.update { it.copy(error = err.localizedMessage) }
        }
    }
  }

  fun updateCalendarSharePermissions(
    shareId: String,
    role: ShareRole?,
    permissions: SharePermissions,
  ) {
    val cal = uiState.value.shareTargetCalendar ?: return
    viewModelScope.launch {
      repository
        .updateCalendarSharePermissions(cal.id, shareId, role?.name, permissions)
        .onSuccess { resp ->
          _shareUiState.update {
            it.copy(
              shares = resp.shares,
              links = resp.links,
              publicSlug = resp.publicSlug,
              error = null,
            )
          }
          _snackbarMessage.value = "Share permissions updated"
        }
        .onFailure { err ->
          _shareUiState.update { it.copy(error = err.localizedMessage) }
        }
    }
  }

  fun removeCalendarShare(shareId: String) {
    val cal = uiState.value.shareTargetCalendar ?: return
    viewModelScope.launch {
      repository
        .removeCalendarShare(cal.id, shareId)
        .onSuccess { resp ->
          _shareUiState.update {
            it.copy(
              shares = resp.shares,
              links = resp.links,
              publicSlug = resp.publicSlug,
              error = null,
            )
          }
          _snackbarMessage.value = "Access revoked"
        }
        .onFailure { err ->
          _shareUiState.update { it.copy(error = err.localizedMessage) }
        }
    }
  }

  fun createShareLink(
    label: String,
    detailLevel: String,
    allowIcs: Boolean,
    allowCreate: Boolean,
    allowEdit: Boolean,
    allowDelete: Boolean,
    expiresInDays: Int?,
  ) {
    val cal = uiState.value.shareTargetCalendar ?: return
    viewModelScope.launch {
      repository
        .createShareLink(
          cal.id,
          CreateShareLinkRequest(
            label = label.trim().ifBlank { "Share link" },
            detailLevel = detailLevel,
            allowIcs = allowIcs,
            allowCreate = allowCreate,
            allowEdit = allowEdit,
            allowDelete = allowDelete,
            expiresInDays = expiresInDays,
          ),
        )
        .onSuccess { resp ->
          _shareUiState.update {
            it.copy(
              shares = resp.shares,
              links = resp.links,
              publicSlug = resp.publicSlug,
              error = null,
            )
          }
          _snackbarMessage.value = "Share link created"
        }
        .onFailure { err ->
          _shareUiState.update { it.copy(error = err.localizedMessage) }
        }
    }
  }

  fun updateShareLink(linkId: String, request: UpdateShareLinkRequest) {
    val cal = uiState.value.shareTargetCalendar ?: return
    viewModelScope.launch {
      repository
        .updateShareLink(cal.id, linkId, request)
        .onSuccess { resp ->
          _shareUiState.update {
            it.copy(
              shares = resp.shares,
              links = resp.links,
              publicSlug = resp.publicSlug,
              error = null,
            )
          }
          _snackbarMessage.value = "Link permissions updated"
        }
        .onFailure { err ->
          _shareUiState.update { it.copy(error = err.localizedMessage) }
        }
    }
  }

  fun regenerateShareLink(linkId: String) {
    val cal = uiState.value.shareTargetCalendar ?: return
    viewModelScope.launch {
      repository
        .regenerateShareLink(cal.id, linkId)
        .onSuccess { resp ->
          _shareUiState.update {
            it.copy(
              shares = resp.shares,
              links = resp.links,
              publicSlug = resp.publicSlug,
              error = null,
            )
          }
          _snackbarMessage.value = "Link URL regenerated"
        }
        .onFailure { err ->
          _shareUiState.update { it.copy(error = err.localizedMessage) }
        }
    }
  }

  fun deleteShareLink(linkId: String) {
    val cal = uiState.value.shareTargetCalendar ?: return
    viewModelScope.launch {
      repository
        .deleteShareLink(cal.id, linkId)
        .onSuccess { resp ->
          _shareUiState.update {
            it.copy(
              shares = resp.shares,
              links = resp.links,
              publicSlug = resp.publicSlug,
              error = null,
            )
          }
          _snackbarMessage.value = "Share link revoked"
        }
        .onFailure { err ->
          _shareUiState.update { it.copy(error = err.localizedMessage) }
        }
    }
  }

  fun updatePreferences(transform: (AppPreferences) -> AppPreferences) {
    viewModelScope.launch {
      val oldPrefs = repository.preferencesFlow.first()
      repository.updatePreferences(transform)
      val prefs = repository.preferencesFlow.first()
      val active = repository.activeAccountFlow.first()
      val app = getApplication<Application>()
      BackgroundSyncScheduler.updateSchedule(
        context = app,
        enabled = prefs.backgroundSyncEnabled && active.isConnected && active.autoSyncEnabled,
        intervalMinutes = prefs.syncIntervalMinutes,
      )
      val events = repository.getEventsSnapshot()
      ReminderScheduler.rescheduleUpcoming(app, events, prefs.remindersEnabled)
      when {
        oldPrefs.backgroundSyncEnabled && !prefs.backgroundSyncEnabled ->
          _snackbarMessage.value = "Background auto-sync is deactivated."
        !oldPrefs.backgroundSyncEnabled && prefs.backgroundSyncEnabled ->
          _snackbarMessage.value =
            if (active.isConnected && !active.autoSyncEnabled)
              "Background auto-sync enabled, but account auto-sync is still deactivated."
            else "Background auto-sync enabled."
        oldPrefs.showAllAccounts != prefs.showAllAccounts -> {
          AgendaWidgetProvider.refreshAll(app)
          MonthWidgetProvider.refreshAll(app)
          _snackbarMessage.value =
            if (prefs.showAllAccounts) "Showing calendars from all registered accounts"
            else "Showing only active account's calendars"
        }
      }
    }
  }

  fun onNativePermissionResult(granted: Boolean) {
    _syncUiState.update { it.copy(hasNativeCalendarPermissions = granted) }
    if (granted) {
      nativeBridge.registerObserver { syncNativeNow() }
    }
  }

  fun syncNativeNow() {
    if (!nativeBridge.hasCalendarPermissions()) return
    viewModelScope.launch {
      repository
        .syncWithNativeCalendar()
        .onSuccess { res ->
          val msg = "Native sync: ${res.pushedToNative} pushed, ${res.importedFromNative} imported"
          _syncUiState.update { it.copy(nativeSyncSummary = msg) }
        }
        .onFailure { err ->
          _syncUiState.update { it.copy(nativeSyncSummary = err.localizedMessage) }
        }
    }
  }

  fun testServerHealth(url: String) {
    viewModelScope.launch {
      _syncUiState.update { it.copy(isTestingHealth = true, healthResult = null) }
      repository
        .checkHealth(url)
        .onSuccess { resp ->
          _syncUiState.update {
            it.copy(
              isTestingHealth = false,
              healthResult = "Reachable: ${resp.service} v${resp.version}",
            )
          }
        }
        .onFailure { err ->
          _syncUiState.update {
            it.copy(
              isTestingHealth = false,
              healthResult = "Connection failed: ${err.localizedMessage ?: "Unreachable"}",
            )
          }
        }
    }
  }

  fun connectServer(
    url: String,
    email: String,
    password: String,
    name: String,
    isRegister: Boolean,
  ) {
    viewModelScope.launch {
      _syncUiState.update { it.copy(isAuthenticating = true, authError = null) }
      repository
        .loginOrRegister(url, email, password, name.ifBlank { null }, isRegister)
        .onSuccess {
          _syncUiState.update {
            it.copy(isAuthenticating = false, syncError = null, authError = null)
          }
          _snackbarMessage.value = "Connected and synced with self-hosted server"
        }
        .onFailure { err ->
          _syncUiState.update {
            it.copy(
              isAuthenticating = false,
              authError = err.localizedMessage ?: "Authentication failed",
            )
          }
        }
    }
  }

  fun disconnectServer() {
    viewModelScope.launch {
      repository.switchAccount(AccountProfile.LOCAL_ACCOUNT_ID)
      _syncUiState.update { it.copy(syncError = null) }
      _snackbarMessage.value = "Switched to local offline workspace"
    }
  }

  fun setAutoSync(enabled: Boolean) {
    viewModelScope.launch {
      val active = repository.activeAccountFlow.first()
      val prefs = repository.preferencesFlow.first()
      repository.setAutoSync(enabled)
      BackgroundSyncScheduler.updateSchedule(
        context = getApplication(),
        enabled = prefs.backgroundSyncEnabled && active.isConnected && enabled,
        intervalMinutes = prefs.syncIntervalMinutes,
      )
      _snackbarMessage.value =
        if (enabled) {
          "Auto-sync enabled for ${active.userEmail}."
        } else {
          "Auto-sync is deactivated for ${active.userEmail}. Edits stay local until you sync manually."
        }
    }
  }

  fun syncNow() {
    viewModelScope.launch {
      _syncUiState.update { it.copy(isSyncing = true, syncError = null) }
      repository
        .syncNow()
        .onSuccess {
          refreshSideEffects()
          _syncUiState.update { it.copy(isSyncing = false, syncError = null) }
          _snackbarMessage.value = "Calendar synced with self-hosted server"
        }
        .onFailure { err ->
          _syncUiState.update {
            it.copy(isSyncing = false, syncError = err.localizedMessage ?: "Sync failed")
          }
          _snackbarMessage.value = "Sync failed — changes stay safe locally"
        }
    }
  }

  fun showMessage(message: String) {
    _snackbarMessage.value = message
  }

  fun consumeSnackbar() {
    _snackbarMessage.value = null
  }
}

private data class DataTuple(
  val accounts: List<AccountProfile>,
  val activeAccount: AccountProfile,
  val preferences: AppPreferences,
  val calendars: List<CalendarEntity>,
  val events: List<EventEntity>,
)

private data class NavTuple(
  val screen: AppScreen,
  val selectedDate: DayKey,
  val viewMode: CalendarViewMode,
  val monthExpanded: Boolean,
  val searchState: SearchFilterState,
)

private data class ModalFlags(
  val accountDialogOpen: Boolean = false,
  val createCalendarOpen: Boolean = false,
)

private data class ShareUiState(
  val targetCalendar: CalendarEntity? = null,
  val shares: List<ShareEntryDto> = emptyList(),
  val links: List<ShareLinkDto> = emptyList(),
  val publicSlug: String? = null,
  val error: String? = null,
)

private data class ModalTuple(
  val detailId: String?,
  val draft: EventDraft?,
  val flags: ModalFlags,
  val shareState: ShareUiState,
  val snack: String?,
)

private data class SyncUiTuple(
  val isSyncing: Boolean = false,
  val syncError: String? = null,
  val hasNativeCalendarPermissions: Boolean = false,
  val nativeSyncSummary: String? = null,
  val isTestingHealth: Boolean = false,
  val healthResult: String? = null,
  val authError: String? = null,
  val isAuthenticating: Boolean = false,
)
