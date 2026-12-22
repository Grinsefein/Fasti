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
import com.lateinlabs.chronoself.data.model.AppointmentScheduleCodec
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
import com.lateinlabs.chronoself.data.nativecal.DeviceCalendarTarget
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CalendarViewModel(application: Application) : AndroidViewModel(application) {

  private val repository: CalendarRepository
  private val nativeBridge = NativeCalendarBridge(application)
  private var recoveryJob: Job? = null
  private var nativeSyncDebounceJob: Job? = null
  private val _recoveryProgress = MutableStateFlow(RecoveryProgressState())
  val recoveryProgress: StateFlow<RecoveryProgressState> = _recoveryProgress.asStateFlow()
  private val _colorDiagnostic = MutableStateFlow<ColorDiagnosticReport?>(null)
  private val _isInspectingColors = MutableStateFlow(false)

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

      repository.syncSystemAccounts()
      val hasPerm = nativeBridge.hasCalendarPermissions()
      _syncUiState.update { it.copy(hasNativeCalendarPermissions = hasPerm) }
      if (hasPerm) {
        val restored = repository.restoreHijackedNativeCalendars()
        if (restored > 0) {
          _snackbarMessage.value =
            "Restored $restored on-device calendar(s) back to your local Calendar app."
          _syncUiState.update {
            it.copy(
              nativeSyncSummary =
                "Restored $restored on-device calendar(s) back to your local Calendar app."
            )
          }
        }
        if (prefs.nativeSyncEnabled) {
          nativeBridge.registerObserver { scheduleDebouncedNativeSync() }
          repository.syncWithNativeCalendar()
        } else {
          nativeBridge.unregisterObserver()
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
      val visibleCalIds = calendars.asSequence().filter { it.isVisible }.map { it.id }.toSet()
      val visibleEvents = events.filter { it.calendarId in visibleCalIds }
      DataTuple(accounts, activeAccount, prefs, calendars, events, visibleEvents)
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
    combine(
      repository.deletedEventsFlow,
      repository.pendingCountFlow,
      repository.appointmentSchedulesJsonFlow,
      _colorDiagnostic,
      _isInspectingColors,
    ) { deleted, pending, schedulesJson, diag, inspecting ->
      SecondaryTuple(
        deletedEvents = deleted,
        pendingCount = pending,
        schedules = AppointmentScheduleCodec.decode(schedulesJson),
        colorDiagnostic = diag,
        isInspectingColors = inspecting,
      )
    }

  val uiState: StateFlow<CalendarUiState> =
    combine(dataFlow, navUiFlow, modalFlow, _syncUiState, secondaryDataFlow) {
        data,
        nav,
        modal,
        syncUi,
        secondary ->
        val deletedEvents = secondary.deletedEvents
        val pending = secondary.pendingCount
        val visibleEvents = data.visibleEvents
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
          recoveryProgress = syncUi.recoveryProgress,
          colorDiagnostic = secondary.colorDiagnostic,
          isInspectingColors = secondary.isInspectingColors,
          appointmentSchedules = secondary.schedules,
          isTestingHealth = syncUi.isTestingHealth,
          healthCheckResult = syncUi.healthResult,
          authError = syncUi.authError,
          isAuthenticating = syncUi.isAuthenticating,
          snackbarMessage = modal.snack,
        )
      }
      .flowOn(Dispatchers.Default)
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

  fun openNewDraftAtTime(
    day: DayKey,
    startMinutes: Int,
    endMinutes: Int,
    type: EventType = EventType.EVENT,
  ) {
    val sH = (startMinutes / 60).coerceIn(0, 23)
    val sM = (startMinutes % 60).coerceIn(0, 59)
    val safeEnd = endMinutes.coerceAtLeast(startMinutes + 30).coerceAtMost(23 * 60 + 59)
    val eH = (safeEnd / 60).coerceIn(0, 23)
    val eM = (safeEnd % 60).coerceIn(0, 59)
    val editableCals = uiState.value.calendars.filter { it.canCreate }
    val defaultCal =
      editableCals.firstOrNull {
        if (type == EventType.TASK) it.name.contains("Task", ignoreCase = true) else it.isDefault
      } ?: editableCals.firstOrNull()
    _composerDraft.value =
      EventDraft(
        eventType = type,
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

  fun scheduleTaskIntoSlot(
    task: EventEntity,
    day: DayKey,
    startMinutes: Int,
    durationMinutes: Int = 30,
  ) {
    val startMillis = day.epochMillisAt((startMinutes / 60).coerceIn(0, 23), (startMinutes % 60).coerceIn(0, 59))
    val endMillis = startMillis + durationMinutes.coerceAtLeast(15) * 60_000L
    viewModelScope.launch {
      repository.saveEvent(
        task.copy(
          isAllDay = false,
          startEpochMillis = startMillis,
          endEpochMillis = endMillis,
          startDate = null,
          endDate = null,
          sequence = task.sequence + 1,
        )
      )
      refreshSideEffects()
      _snackbarMessage.value = "Scheduled \"${task.title}\" for ${day.shortMonthDay()}"
    }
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
        oldPrefs.nativeSyncEnabled != prefs.nativeSyncEnabled -> {
          repository.syncSystemAccounts()
          if (prefs.nativeSyncEnabled && nativeBridge.hasCalendarPermissions()) {
            nativeBridge.registerObserver { scheduleDebouncedNativeSync() }
          } else {
            nativeBridge.unregisterObserver()
          }
        }
      }
    }
  }

  fun onNativePermissionResult(granted: Boolean) {
    _syncUiState.update { it.copy(hasNativeCalendarPermissions = granted) }
    if (granted) {
      viewModelScope.launch {
        val restored = repository.restoreHijackedNativeCalendars()
        if (restored > 0) {
          val msg = "Restored $restored on-device calendar(s) back to your local Calendar app."
          _snackbarMessage.value = msg
          _syncUiState.update { it.copy(nativeSyncSummary = msg) }
        }
        if (repository.preferencesFlow.first().nativeSyncEnabled) {
          nativeBridge.registerObserver { scheduleDebouncedNativeSync() }
        }
      }
    } else {
      nativeBridge.unregisterObserver()
    }
  }

  suspend fun loadWritableNativeCalendars(): List<DeviceCalendarTarget> =
    repository.listWritableNativeCalendars()

  private fun scheduleDebouncedNativeSync() {
    if (recoveryJob?.isActive == true) return
    nativeSyncDebounceJob?.cancel()
    nativeSyncDebounceJob =
      viewModelScope.launch {
        delay(2500L)
        if (recoveryJob?.isActive != true) {
          syncNativeNow()
        }
      }
  }

  fun inspectDeviceColors(targetNativeCalendarId: Long? = null) {
    if (!nativeBridge.hasCalendarPermissions()) {
      _snackbarMessage.value = "Grant calendar permissions in Settings first."
      return
    }
    if (_isInspectingColors.value) return
    viewModelScope.launch {
      _isInspectingColors.value = true
      try {
        _colorDiagnostic.value = repository.inspectDeviceEventColors(targetNativeCalendarId)
      } finally {
        _isInspectingColors.value = false
      }
    }
  }

  fun moveEntriesBackToNativeCalendar(
    targetNativeCalendarId: Long? = null,
    forceReapplyColors: Boolean = true,
    groupByColorFallback: Boolean = false,
  ) {
    if (!nativeBridge.hasCalendarPermissions()) {
      _snackbarMessage.value = "Grant calendar permissions in Settings first."
      return
    }
    if (recoveryJob?.isActive == true) return
    nativeSyncDebounceJob?.cancel()
    _recoveryProgress.value =
      RecoveryProgressState(isRunning = true, phase = "Starting recovery…")
    recoveryJob =
      viewModelScope.launch {
        try {
          val res =
            repository.moveStoredDeviceEntriesBackToNative(
              targetNativeCalendarId = targetNativeCalendarId,
              forceReapplyColors = forceReapplyColors,
              groupByColorFallback = groupByColorFallback,
            ) { progress ->
              _recoveryProgress.value = progress
            }
          val latest = _recoveryProgress.value
          if (latest.isError) {
            val msg = latest.errorMessage ?: "Recovery failed."
            _syncUiState.update { it.copy(nativeSyncSummary = msg) }
            _snackbarMessage.value = msg
          } else {
            val parts = mutableListOf<String>()
            if (res.restoredCalendars > 0) parts += "restored ${res.restoredCalendars} calendar(s)"
            if (res.fallbackCalendarsCreated > 0) {
              parts += "created ${res.fallbackCalendarsCreated} color sub-calendar(s)"
            }
            if (res.movedEvents > 0) {
              parts += "copied ${res.movedEvents} event(s) to ${res.targetCalendarName}"
            }
            if (res.colorsUpdated > 0) parts += "updated colors on ${res.colorsUpdated}"
            if (res.colorsFailedWrite > 0) parts += "${res.colorsFailedWrite} color write(s) rejected"
            if (res.skippedDuplicates > 0) parts += "${res.skippedDuplicates} already present"
            if (res.failedEvents > 0) parts += "${res.failedEvents} failed"
            val msg =
              if (parts.isEmpty()) "No stored on-device events needed recovery."
              else "Recovery complete: ${parts.joinToString(", ")}."
            if (latest.isRunning) {
              _recoveryProgress.value =
                latest.copy(isRunning = false, isFinished = true, phase = "Recovery complete")
            }
            _syncUiState.update { it.copy(nativeSyncSummary = msg) }
            _snackbarMessage.value = msg
          }
        } catch (_: CancellationException) {
          val prev = _recoveryProgress.value
          val msg =
            "Recovery cancelled after ${prev.processed} / ${prev.total} (${prev.movedEvents} copied)."
          _recoveryProgress.value =
            prev.copy(
              isRunning = false,
              isCancelled = true,
              isFinished = false,
              isError = false,
              phase = "Cancelled",
            )
          _syncUiState.update { it.copy(nativeSyncSummary = msg) }
          _snackbarMessage.value = msg
        } catch (err: Exception) {
          val prev = _recoveryProgress.value
          val detail = err.localizedMessage ?: "Unknown error"
          val msg = "Recovery failed: $detail"
          _recoveryProgress.value =
            prev.copy(
              isRunning = false,
              isError = true,
              phase = "Failed",
              errorMessage = detail,
            )
          _syncUiState.update { it.copy(nativeSyncSummary = msg) }
          _snackbarMessage.value = msg
        }
      }
  }

  fun cancelRecovery() {
    recoveryJob?.cancel()
  }

  fun clearRecoveryProgress() {
    if (recoveryJob?.isActive != true) {
      _recoveryProgress.value = RecoveryProgressState()
    }
  }

  fun restoreDeviceCalendarsNow() {
    if (!nativeBridge.hasCalendarPermissions()) return
    viewModelScope.launch {
      val restored = repository.restoreHijackedNativeCalendars()
      val msg =
        if (restored > 0) {
          "Restored $restored on-device calendar(s) back to your local Calendar app."
        } else {
          "All on-device calendars are intact (none needed restoration)."
        }
      _syncUiState.update { it.copy(nativeSyncSummary = msg) }
      _snackbarMessage.value = msg
    }
  }

  fun syncNativeNow() {
    if (!nativeBridge.hasCalendarPermissions() || recoveryJob?.isActive == true) return
    viewModelScope.launch {
      repository
        .syncWithNativeCalendar()
        .onSuccess { res ->
          val restoredSuffix =
            if (res.restoredDeviceCalendars > 0) ", ${res.restoredDeviceCalendars} restored"
            else ""
          val msg =
            "Native sync: ${res.pushedToNative} pushed, ${res.importedFromNative} imported$restoredSuffix"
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

  fun saveAppointmentSchedule(schedule: AppointmentSchedule) {
    viewModelScope.launch {
      val current =
        AppointmentScheduleCodec.decode(repository.appointmentSchedulesJsonFlow.first()).toMutableList()
      val updated = schedule.copy(updatedAt = System.currentTimeMillis())
      val idx = current.indexOfFirst { it.id == updated.id }
      if (idx >= 0) current[idx] = updated else current.add(0, updated)
      repository.saveAppointmentSchedulesJson(AppointmentScheduleCodec.encode(current))
      _snackbarMessage.value = "Saved booking schedule \"${updated.title}\""
    }
  }

  fun toggleAppointmentScheduleActive(scheduleId: String) {
    viewModelScope.launch {
      val current =
        AppointmentScheduleCodec.decode(repository.appointmentSchedulesJsonFlow.first()).map {
          if (it.id == scheduleId) it.copy(isActive = !it.isActive, updatedAt = System.currentTimeMillis())
          else it
        }
      repository.saveAppointmentSchedulesJson(AppointmentScheduleCodec.encode(current))
    }
  }

  fun deleteAppointmentSchedule(scheduleId: String) {
    viewModelScope.launch {
      val current =
        AppointmentScheduleCodec.decode(repository.appointmentSchedulesJsonFlow.first())
          .filterNot { it.id == scheduleId }
      repository.saveAppointmentSchedulesJson(AppointmentScheduleCodec.encode(current))
      _snackbarMessage.value = "Booking schedule deleted"
    }
  }

  fun showMessage(message: String) {
    _snackbarMessage.value = message
  }

  fun consumeSnackbar() {
    _snackbarMessage.value = null
  }
}

private data class SecondaryTuple(
  val deletedEvents: List<EventEntity>,
  val pendingCount: Int,
  val schedules: List<AppointmentSchedule>,
  val colorDiagnostic: ColorDiagnosticReport?,
  val isInspectingColors: Boolean,
)

private data class DataTuple(
  val accounts: List<AccountProfile>,
  val activeAccount: AccountProfile,
  val preferences: AppPreferences,
  val calendars: List<CalendarEntity>,
  val events: List<EventEntity>,
  val visibleEvents: List<EventEntity>,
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
  val recoveryProgress: RecoveryProgressState = RecoveryProgressState(),
  val isTestingHealth: Boolean = false,
  val healthResult: String? = null,
  val authError: String? = null,
  val isAuthenticating: Boolean = false,
)
