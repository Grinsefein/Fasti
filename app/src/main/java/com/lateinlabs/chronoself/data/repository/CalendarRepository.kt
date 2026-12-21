package com.lateinlabs.chronoself.data.repository

import com.lateinlabs.chronoself.data.local.CalendarDao
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.local.ServerConfigStore
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.AppPreferences
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.RecurrenceFormatters
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.ServerConfig
import com.lateinlabs.chronoself.data.model.SharePermissions
import com.lateinlabs.chronoself.data.model.ShareRole
import com.lateinlabs.chronoself.data.model.SyncState
import com.lateinlabs.chronoself.data.model.TimeZoneOptions
import com.lateinlabs.chronoself.data.nativecal.DeviceCalendarTarget
import com.lateinlabs.chronoself.data.nativecal.MoveBackResult
import com.lateinlabs.chronoself.data.nativecal.NativeCalendarBridge
import com.lateinlabs.chronoself.data.nativecal.NativeSyncResult
import com.lateinlabs.chronoself.data.nativecal.RecoveryProgressState
import com.lateinlabs.chronoself.data.remote.AuthRequest
import com.lateinlabs.chronoself.data.remote.CalendarDto
import com.lateinlabs.chronoself.data.remote.ChronoApiService
import com.lateinlabs.chronoself.data.remote.CreateShareLinkRequest
import com.lateinlabs.chronoself.data.remote.EventDto
import com.lateinlabs.chronoself.data.remote.HealthResponse
import com.lateinlabs.chronoself.data.remote.PublicLinkRequest
import com.lateinlabs.chronoself.data.remote.PurgeEventsRequest
import com.lateinlabs.chronoself.data.remote.RsvpRequest
import com.lateinlabs.chronoself.data.remote.ShareCreateRequest
import com.lateinlabs.chronoself.data.remote.ShareListResponse
import com.lateinlabs.chronoself.data.remote.ShareUpdateRequest
import com.lateinlabs.chronoself.data.remote.SuggestSlotDto
import com.lateinlabs.chronoself.data.remote.SyncRequest
import com.lateinlabs.chronoself.data.remote.UpdateShareLinkRequest
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Calendar
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext

data class EventOccurrence(
  val event: EventEntity,
  val occurrenceDay: DayKey,
  val startEpochMillis: Long,
  val endEpochMillis: Long,
)

@OptIn(ExperimentalCoroutinesApi::class)
class CalendarRepository(
  private val dao: CalendarDao,
  private val configStore: ServerConfigStore,
  private val api: ChronoApiService,
  private val nativeBridge: NativeCalendarBridge,
) {
  val accountsFlow: Flow<List<AccountProfile>> = configStore.accountsFlow
  val activeAccountFlow: Flow<AccountProfile> = configStore.activeAccountFlow
  val serverConfigFlow: Flow<ServerConfig> = configStore.configFlow
  val preferencesFlow: Flow<AppPreferences> = configStore.preferencesFlow
  val appointmentSchedulesJsonFlow: Flow<String?> = configStore.appointmentSchedulesJsonFlow

  suspend fun saveAppointmentSchedulesJson(json: String) {
    configStore.saveAppointmentSchedulesJson(json)
  }

  val calendarsFlow: Flow<List<CalendarEntity>> =
    combine(preferencesFlow, activeAccountFlow) { prefs, account ->
        prefs.showAllAccounts to account.id
      }
      .flatMapLatest { (showAll, accountId) ->
        if (showAll) dao.observeAllCalendarsAcrossAccounts()
        else dao.observeCalendars(accountId)
      }

  val eventsFlow: Flow<List<EventEntity>> =
    combine(preferencesFlow, activeAccountFlow) { prefs, account ->
        prefs.showAllAccounts to account.id
      }
      .flatMapLatest { (showAll, accountId) ->
        if (showAll) dao.observeAllEventsAcrossAccounts()
        else dao.observeAllEvents(accountId)
      }

  val deletedEventsFlow: Flow<List<EventEntity>> =
    combine(preferencesFlow, activeAccountFlow) { prefs, account ->
        prefs.showAllAccounts to account.id
      }
      .flatMapLatest { (showAll, accountId) ->
        if (showAll) dao.observeAllDeletedEventsAcrossAccounts()
        else dao.observeDeletedEvents(accountId)
      }

  val pendingCountFlow: Flow<Int> =
    activeAccountFlow.flatMapLatest { account -> dao.observePendingCount(account.id) }

  suspend fun seedSampleDataIfEmpty(accountId: String = AccountProfile.LOCAL_ACCOUNT_ID) {
    if (dao.getCalendarCount(accountId) > 0) return
    val now = System.currentTimeMillis()
    val today = DayKey.today()
    val prefix = if (accountId == AccountProfile.LOCAL_ACCOUNT_ID) "" else "${accountId}_"

    val calendars =
      listOf(
        CalendarEntity(
          id = "${prefix}cal-personal",
          accountId = accountId,
          name = "Personal",
          colorKey = "peacock",
          isVisible = true,
          isDefault = true,
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
        CalendarEntity(
          id = "${prefix}cal-work",
          accountId = accountId,
          name = "Work & Studio",
          colorKey = "blueberry",
          isVisible = true,
          isDefault = false,
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
        CalendarEntity(
          id = "${prefix}cal-tasks",
          accountId = accountId,
          name = "Tasks",
          colorKey = "sage",
          isVisible = true,
          isDefault = false,
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
        CalendarEntity(
          id = "${prefix}cal-milestones",
          accountId = accountId,
          name = "Birthdays & Holidays",
          colorKey = "flamingo",
          isVisible = true,
          isDefault = false,
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
      )
    dao.upsertCalendars(calendars)

    val events =
      listOf(
        EventEntity(
          id = "${prefix}ev-standup",
          accountId = accountId,
          calendarId = "${prefix}cal-work",
          title = "Morning Design Sync",
          description = "Review Material 3 Expressive motion specs & self-hosted REST delta sync.",
          location = "Studio Room B / Meet",
          eventType = EventType.EVENT.name,
          startEpochMillis = today.epochMillisAt(9, 30),
          endEpochMillis = today.epochMillisAt(10, 15),
          colorKey = "blueberry",
          recurrenceRule = RecurrenceRule.WEEKLY.name,
          isStarred = true,
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
        EventEntity(
          id = "${prefix}ev-focus",
          accountId = accountId,
          calendarId = "${prefix}cal-work",
          title = "Deep Focus: Server API",
          description = "Heads-down Docker deployment and SQLite WAL tuning.",
          eventType = EventType.FOCUS.name,
          startEpochMillis = today.epochMillisAt(11, 0),
          endEpochMillis = today.epochMillisAt(12, 30),
          colorKey = "lavender",
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
        EventEntity(
          id = "${prefix}ev-lunch",
          accountId = accountId,
          calendarId = "${prefix}cal-personal",
          title = "Coffee & Walk with Alex",
          location = "Roastery on 4th",
          eventType = EventType.EVENT.name,
          startEpochMillis = today.epochMillisAt(12, 45),
          endEpochMillis = today.epochMillisAt(13, 30),
          colorKey = "tangerine",
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
        EventEntity(
          id = "${prefix}ev-task-backup",
          accountId = accountId,
          calendarId = "${prefix}cal-tasks",
          title = "Verify nightly server backup",
          description = "Check Docker volume snapshot on homelab NAS.",
          eventType = EventType.TASK.name,
          startEpochMillis = today.epochMillisAt(17, 0),
          endEpochMillis = today.epochMillisAt(17, 30),
          colorKey = "sage",
          isStarred = true,
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
        EventEntity(
          id = "${prefix}ev-tomorrow-sprint",
          accountId = accountId,
          calendarId = "${prefix}cal-work",
          title = "Product Roadmap Review",
          location = "Main Boardroom",
          eventType = EventType.EVENT.name,
          startEpochMillis = today.plusDays(1).epochMillisAt(10, 0),
          endEpochMillis = today.plusDays(1).epochMillisAt(11, 30),
          colorKey = "blueberry",
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
        EventEntity(
          id = "${prefix}ev-tomorrow-gym",
          accountId = accountId,
          calendarId = "${prefix}cal-personal",
          title = "Evening Climbing Session",
          location = "Boulder Loft",
          eventType = EventType.EVENT.name,
          startEpochMillis = today.plusDays(1).epochMillisAt(18, 30),
          endEpochMillis = today.plusDays(1).epochMillisAt(20, 0),
          colorKey = "peacock",
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
        EventEntity(
          id = "${prefix}ev-allday-holiday",
          accountId = accountId,
          calendarId = "${prefix}cal-milestones",
          title = "Self-Host Launch Day",
          description = "Celebrating local-first privacy and fast calendar sync.",
          eventType = EventType.EVENT.name,
          startEpochMillis = today.plusDays(2).startEpochMillis(),
          endEpochMillis = today.plusDays(2).epochMillisAt(23, 59),
          isAllDay = true,
          colorKey = "flamingo",
          isStarred = true,
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        ),
      )
    dao.upsertEvents(events)
  }

  suspend fun saveEvent(event: EventEntity) {
    val active = activeAccountFlow.first()
    val updated =
      event.copy(
        id = event.id.ifBlank { UUID.randomUUID().toString() },
        accountId = event.accountId.ifBlank { active.id },
        updatedAt = System.currentTimeMillis(),
        syncState = SyncState.PENDING_UPSERT.name,
      )
    dao.upsertEvent(updated)
    triggerPostMutationSync()
  }

  suspend fun importEvents(events: List<EventEntity>): Int {
    if (events.isEmpty()) return 0
    val active = activeAccountFlow.first()
    val now = System.currentTimeMillis()
    val normalized =
      events.map {
        it.copy(
          id = it.id.ifBlank { UUID.randomUUID().toString() },
          accountId = active.id,
          updatedAt = now,
          syncState = SyncState.PENDING_UPSERT.name,
        )
      }
    dao.upsertEvents(normalized)
    triggerPostMutationSync()
    return normalized.size
  }

  suspend fun addRecurrenceException(parentEvent: EventEntity, excludedDay: DayKey) {
    val updatedDates = RecurrenceFormatters.parseExceptionDates(parentEvent.exceptionDates) + excludedDay
    dao.upsertEvent(
      parentEvent.copy(
        exceptionDates = RecurrenceFormatters.encodeExceptionDates(updatedDates),
        updatedAt = System.currentTimeMillis(),
        syncState = SyncState.PENDING_UPSERT.name,
      )
    )
    triggerPostMutationSync()
  }

  suspend fun saveDetachedOccurrence(
    parentEvent: EventEntity,
    excludedDay: DayKey,
    overrideEvent: EventEntity,
  ) {
    val active = activeAccountFlow.first()
    val now = System.currentTimeMillis()
    val updatedDates = RecurrenceFormatters.parseExceptionDates(parentEvent.exceptionDates) + excludedDay
    dao.upsertEvent(
      parentEvent.copy(
        exceptionDates = RecurrenceFormatters.encodeExceptionDates(updatedDates),
        updatedAt = now,
        syncState = SyncState.PENDING_UPSERT.name,
      )
    )
    dao.upsertEvent(
      overrideEvent.copy(
        id = UUID.randomUUID().toString(),
        accountId = parentEvent.accountId.ifBlank { active.id },
        recurrenceRule = RecurrenceRule.NONE.name,
        recurrenceInterval = 1,
        recurrenceDaysOfWeek = "",
        recurrenceUntilEpochMillis = null,
        recurrenceCount = null,
        exceptionDates = "",
        seriesParentId = parentEvent.id,
        masterId = parentEvent.id,
        recurrenceIdUtc = overrideEvent.recurrenceIdUtc ?: excludedDay.startEpochMillis(),
        updatedAt = now,
        syncState = SyncState.PENDING_UPSERT.name,
      )
    )
    triggerPostMutationSync()
  }

  suspend fun splitSeriesFollowing(
    parentEvent: EventEntity,
    instanceDay: DayKey,
    newEvent: EventEntity,
  ) {
    val active = activeAccountFlow.first()
    val now = System.currentTimeMillis()
    val prevDay = instanceDay.plusDays(-1)
    val cutUntilMillis = prevDay.epochMillisAt(23, 59) + 59_999L
    val linkId = parentEvent.seriesLinkId ?: parentEvent.id

    // Cut old series at the end of the previous day
    val cutParent = parentEvent.copy(
      recurrenceUntilEpochMillis = cutUntilMillis,
      untilUtc = cutUntilMillis,
      seriesLinkId = linkId,
      sequence = parentEvent.sequence + 1,
      updatedAt = now,
      syncState = SyncState.PENDING_UPSERT.name,
    )
    dao.upsertEvent(cutParent)

    // Create new master starting at the chosen instance
    val splitMaster = newEvent.copy(
      id = UUID.randomUUID().toString(),
      uid = UUID.randomUUID().toString(),
      accountId = parentEvent.accountId.ifBlank { active.id },
      seriesLinkId = linkId,
      seriesParentId = null,
      masterId = null,
      recurrenceIdUtc = null,
      sequence = 0,
      updatedAt = now,
      syncState = SyncState.PENDING_UPSERT.name,
    )
    dao.upsertEvent(splitMaster)
    triggerPostMutationSync()
  }

  suspend fun deleteSeriesFollowing(parentEvent: EventEntity, instanceDay: DayKey) {
    val now = System.currentTimeMillis()
    val prevDay = instanceDay.plusDays(-1)
    val cutUntilMillis = prevDay.epochMillisAt(23, 59) + 59_999L
    val startDay = DayKey.fromEpochMillis(parentEvent.startEpochMillis, parentEvent.timeZoneId)
    if (instanceDay <= startDay) {
      deleteEvent(parentEvent.id)
      return
    }
    dao.upsertEvent(
      parentEvent.copy(
        recurrenceUntilEpochMillis = cutUntilMillis,
        untilUtc = cutUntilMillis,
        sequence = parentEvent.sequence + 1,
        updatedAt = now,
        syncState = SyncState.PENDING_UPSERT.name,
      )
    )
    triggerPostMutationSync()
  }

  suspend fun submitRsvp(event: EventEntity, partstat: String): Result<Unit> = runCatching {
    val active = activeAccountFlow.first()
    dao.upsertEvent(
      event.copy(
        rsvpStatus = partstat,
        updatedAt = System.currentTimeMillis(),
        syncState = SyncState.PENDING_UPSERT.name,
      )
    )
    if (active.isConnected) {
      api.submitRsvp(
        url = "${active.serverUrl}/api/calendar/events/${event.id}/rsvp",
        bearerToken = "Bearer ${active.authToken}",
        body = RsvpRequest(partstat = partstat),
      )
    }
  }

  suspend fun suggestMeetingTimes(
    attendeesCsv: String,
    durationMinutes: Int,
    fromUtc: Long,
    toUtc: Long,
  ): Result<List<SuggestSlotDto>> = runCatching {
    val active = activeAccountFlow.first()
    require(active.isConnected) { "Connect a self-hosted server to use Find a time" }
    val encoded = URLEncoder.encode(attendeesCsv, "UTF-8")
    api.suggestSlots(
      url = "${active.serverUrl}/api/calendar/suggest?users=$encoded&duration=$durationMinutes&from=$fromUtc&to=$toUtc",
      bearerToken = "Bearer ${active.authToken}",
    ).slots
  }

  suspend fun getEventsSnapshot(): List<EventEntity> {
    val prefs = preferencesFlow.first()
    return if (prefs.showAllAccounts) dao.getAllEventsAcrossAccountsSnapshot()
    else dao.getEventsSnapshot(activeAccountFlow.first().id)
  }

  suspend fun getCalendarsSnapshot(): List<CalendarEntity> {
    val prefs = preferencesFlow.first()
    return if (prefs.showAllAccounts) dao.getAllCalendarsAcrossAccountsSnapshot()
    else dao.getCalendarsSnapshot(activeAccountFlow.first().id)
  }

  suspend fun isRemindersEnabled(): Boolean = preferencesFlow.first().remindersEnabled

  suspend fun toggleTaskCompleted(event: EventEntity) {
    dao.upsertEvent(
      event.copy(
        isCompleted = !event.isCompleted,
        updatedAt = System.currentTimeMillis(),
        syncState = SyncState.PENDING_UPSERT.name,
      )
    )
    triggerPostMutationSync()
  }

  suspend fun toggleStarred(event: EventEntity) {
    dao.upsertEvent(
      event.copy(
        isStarred = !event.isStarred,
        updatedAt = System.currentTimeMillis(),
        syncState = SyncState.PENDING_UPSERT.name,
      )
    )
    triggerPostMutationSync()
  }

  suspend fun deleteEvent(eventId: String) {
    val existing = dao.getEventById(eventId) ?: return
    val now = System.currentTimeMillis()
    dao.upsertEvent(
      existing.copy(
        deletedAt = now,
        updatedAt = now,
        syncState = SyncState.PENDING_DELETE.name,
      )
    )
    triggerPostMutationSync()
  }

  suspend fun restoreEvent(eventId: String) {
    dao.restoreEvent(eventId, System.currentTimeMillis())
    triggerPostMutationSync()
  }

  suspend fun permanentlyDeleteEvent(eventId: String) {
    val active = activeAccountFlow.first()
    dao.hardDeleteEvent(eventId)
    if (active.isConnected) {
      runCatching {
        api.purgeEvents(
          "${active.serverUrl}/api/v1/events/purge",
          "Bearer ${active.authToken}",
          PurgeEventsRequest(listOf(eventId)),
        )
      }
    }
    triggerNativeSyncIfEnabled()
  }

  suspend fun emptyBin() {
    val active = activeAccountFlow.first()
    val ids = dao.getDeletedEventIds(active.id)
    if (ids.isEmpty()) return
    dao.hardDeleteEvents(ids)
    if (active.isConnected) {
      runCatching {
        api.purgeEvents(
          "${active.serverUrl}/api/v1/events/purge",
          "Bearer ${active.authToken}",
          PurgeEventsRequest(ids),
        )
      }
    }
    triggerNativeSyncIfEnabled()
  }

  suspend fun createCalendar(name: String, colorKey: String) {
    val active = activeAccountFlow.first()
    val now = System.currentTimeMillis()
    dao.upsertCalendar(
      CalendarEntity(
        id = UUID.randomUUID().toString(),
        accountId = active.id,
        name = name.trim(),
        colorKey = colorKey,
        isVisible = true,
        isDefault = false,
        updatedAt = now,
        syncState = SyncState.PENDING_UPSERT.name,
      )
    )
    triggerPostMutationSync()
  }

  suspend fun updateCalendarDetails(
    calendar: CalendarEntity,
    name: String,
    colorKey: String,
    isDefault: Boolean,
  ) {
    val now = System.currentTimeMillis()
    if (isDefault && !calendar.isDefault) {
      dao.clearDefaultCalendar(calendar.accountId, now)
    }
    dao.upsertCalendar(
      calendar.copy(
        name = name.trim().ifBlank { calendar.name },
        colorKey = colorKey,
        isDefault = isDefault,
        updatedAt = now,
        syncState = SyncState.PENDING_UPSERT.name,
      )
    )
    triggerPostMutationSync()
  }

  suspend fun setCalendarVisibility(calendarId: String, isVisible: Boolean) {
    dao.setCalendarVisibility(calendarId, isVisible)
  }

  suspend fun switchAccount(accountId: String) {
    configStore.switchAccount(accountId)
    seedSampleDataIfEmpty(accountId)
    val active = activeAccountFlow.first()
    if (active.isConnected && active.autoSyncEnabled) {
      syncNow()
    } else {
      triggerNativeSyncIfEnabled()
    }
  }

  suspend fun removeAccount(accountId: String) {
    val allBefore = accountsFlow.first()
    val target = allBefore.firstOrNull { it.id == accountId }
    if (target != null) {
      nativeBridge.removeSystemAccount(target, allBefore)
    }
    dao.deleteEventsByAccount(accountId)
    dao.deleteCalendarsByAccount(accountId)
    configStore.removeAccount(accountId)
    syncSystemAccounts()
  }

  suspend fun checkHealth(rawUrl: String): Result<HealthResponse> = runCatching {
    val base = normalizeUrl(rawUrl)
    api.checkHealth("$base/api/v1/health")
  }

  suspend fun loginOrRegister(
    rawUrl: String,
    email: String,
    password: String,
    name: String?,
    isRegister: Boolean,
  ): Result<Unit> = runCatching {
    val base = normalizeUrl(rawUrl)
    val resp =
      if (isRegister) {
        api.register("$base/api/v1/auth/register", AuthRequest(email, password, name))
      } else {
        api.login("$base/api/v1/auth/login", AuthRequest(email, password))
      }
    val accountId = "${resp.user.id}@${base.hashCode()}"
    configStore.saveOrSwitchServerAccount(
      accountId = accountId,
      serverUrl = base,
      authToken = resp.token,
      userEmail = resp.user.email ?: resp.user.username ?: email.trim(),
      userName = resp.user.name.ifBlank { resp.user.username ?: email.trim().substringBefore("@") },
    )
    syncSystemAccounts()
    syncNow().getOrThrow()
  }

  suspend fun setAutoSync(enabled: Boolean) {
    val active = activeAccountFlow.first()
    configStore.setAutoSync(active.id, enabled)
    syncSystemAccounts()
  }

  suspend fun syncSystemAccounts(): Int {
    val accounts = accountsFlow.first()
    val prefs = preferencesFlow.first()
    return nativeBridge.syncSystemAccounts(accounts, prefs.nativeSyncEnabled)
  }

  suspend fun updatePreferences(transform: (AppPreferences) -> AppPreferences) {
    configStore.updatePreferences(transform)
  }

  suspend fun getCalendarShares(calendarId: String): Result<ShareListResponse> = runCatching {
    val active = activeAccountFlow.first()
    require(active.isConnected) { "Connect a self-hosted server to manage sharing" }
    api.getShares("${active.serverUrl}/api/v1/calendars/$calendarId/shares", "Bearer ${active.authToken}")
  }

  suspend fun addCalendarShare(
    calendarId: String,
    email: String,
    role: String,
    permissions: SharePermissions? = null,
  ): Result<ShareListResponse> = runCatching {
    val active = activeAccountFlow.first()
    require(active.isConnected) { "Connect a self-hosted server to share calendars" }
    api.addShare(
      "${active.serverUrl}/api/v1/calendars/$calendarId/shares",
      "Bearer ${active.authToken}",
      ShareCreateRequest(email.trim(), role, permissions),
    )
  }

  suspend fun updateCalendarSharePermissions(
    calendarId: String,
    shareId: String,
    role: String?,
    permissions: SharePermissions,
  ): Result<ShareListResponse> = runCatching {
    val active = activeAccountFlow.first()
    require(active.isConnected) { "Connect a self-hosted server to update share permissions" }
    api.updateShare(
      "${active.serverUrl}/api/v1/calendars/$calendarId/shares/$shareId",
      "Bearer ${active.authToken}",
      ShareUpdateRequest(role = role, permissions = permissions),
    )
  }

  suspend fun removeCalendarShare(calendarId: String, shareId: String): Result<ShareListResponse> =
    runCatching {
      val active = activeAccountFlow.first()
      require(active.isConnected) { "Server connection required" }
      api.deleteShare(
        "${active.serverUrl}/api/v1/calendars/$calendarId/shares/$shareId",
        "Bearer ${active.authToken}",
      )
    }

  suspend fun createShareLink(
    calendarId: String,
    request: CreateShareLinkRequest,
  ): Result<ShareListResponse> = runCatching {
    val active = activeAccountFlow.first()
    require(active.isConnected) { "Connect a self-hosted server to create share links" }
    val resp =
      api.createShareLink(
        "${active.serverUrl}/api/v1/calendars/$calendarId/links",
        "Bearer ${active.authToken}",
        request,
      )
    dao.updatePublicSlug(calendarId, resp.publicSlug, System.currentTimeMillis())
    resp
  }

  suspend fun updateShareLink(
    calendarId: String,
    linkId: String,
    request: UpdateShareLinkRequest,
  ): Result<ShareListResponse> = runCatching {
    val active = activeAccountFlow.first()
    require(active.isConnected) { "Connect a self-hosted server to update share links" }
    val resp =
      api.updateShareLink(
        "${active.serverUrl}/api/v1/calendars/$calendarId/links/$linkId",
        "Bearer ${active.authToken}",
        request,
      )
    dao.updatePublicSlug(calendarId, resp.publicSlug, System.currentTimeMillis())
    resp
  }

  suspend fun regenerateShareLink(calendarId: String, linkId: String): Result<ShareListResponse> =
    runCatching {
      val active = activeAccountFlow.first()
      require(active.isConnected) { "Connect a self-hosted server to regenerate share links" }
      val resp =
        api.regenerateShareLink(
          "${active.serverUrl}/api/v1/calendars/$calendarId/links/$linkId/regenerate",
          "Bearer ${active.authToken}",
        )
      dao.updatePublicSlug(calendarId, resp.publicSlug, System.currentTimeMillis())
      resp
    }

  suspend fun deleteShareLink(calendarId: String, linkId: String): Result<ShareListResponse> =
    runCatching {
      val active = activeAccountFlow.first()
      require(active.isConnected) { "Connect a self-hosted server to remove share links" }
      val resp =
        api.deleteShareLink(
          "${active.serverUrl}/api/v1/calendars/$calendarId/links/$linkId",
          "Bearer ${active.authToken}",
        )
      dao.updatePublicSlug(calendarId, resp.publicSlug, System.currentTimeMillis())
      resp
    }

  suspend fun toggleOrRegeneratePublicLink(
    calendarId: String,
    enabled: Boolean,
    regenerate: Boolean = false,
  ): Result<String?> = runCatching {
    val active = activeAccountFlow.first()
    require(active.isConnected) { "Connect a self-hosted server to manage public links" }
    val resp =
      api.togglePublicLink(
        "${active.serverUrl}/api/v1/calendars/$calendarId/public-link",
        "Bearer ${active.authToken}",
        PublicLinkRequest(enabled = enabled, regenerate = regenerate),
      )
    dao.updatePublicSlug(calendarId, resp.publicSlug, System.currentTimeMillis())
    resp.publicSlug
  }

  suspend fun restoreHijackedNativeCalendars(): Int =
    withContext(Dispatchers.IO) {
      val active = activeAccountFlow.first()
      nativeBridge.restoreHijackedDeviceCalendars(active, dao)
    }

  suspend fun listWritableNativeCalendars(): List<DeviceCalendarTarget> =
    withContext(Dispatchers.IO) { runCatching { nativeBridge.listWritableNativeCalendars() }.getOrDefault(emptyList()) }

  suspend fun inspectDeviceEventColors(
    targetNativeCalendarId: Long? = null,
  ): com.lateinlabs.chronoself.data.nativecal.ColorDiagnosticReport =
    withContext(Dispatchers.IO) {
      runCatching { nativeBridge.inspectEventColors(dao, targetNativeCalendarId) }
        .getOrElse {
          com.lateinlabs.chronoself.data.nativecal.ColorDiagnosticReport(
            summary = "Color check failed: ${it.localizedMessage ?: "unknown error"}"
          )
        }
    }

  suspend fun moveStoredDeviceEntriesBackToNative(
    targetNativeCalendarId: Long? = null,
    forceReapplyColors: Boolean = false,
    groupByColorFallback: Boolean = false,
    onProgress: (RecoveryProgressState) -> Unit = {},
  ): MoveBackResult =
    withContext(Dispatchers.IO) {
      val active = activeAccountFlow.first()
      nativeBridge.moveStoredDeviceEntriesBackToNative(
        account = active,
        dao = dao,
        targetNativeCalendarId = targetNativeCalendarId,
        forceReapplyColors = forceReapplyColors,
        groupByColorFallback = groupByColorFallback,
        onProgress = onProgress,
      )
    }

  suspend fun syncWithNativeCalendar(): Result<NativeSyncResult> = runCatching {
    withContext(Dispatchers.IO) {
      val active = activeAccountFlow.first()
      val allAccounts = accountsFlow.first()
      val prefs = preferencesFlow.first()
      nativeBridge.syncSystemAccounts(allAccounts, prefs.nativeSyncEnabled)
      nativeBridge.reconcile(active, dao, allAccounts)
    }
  }

  suspend fun syncNow(): Result<Long> = runCatching {
    val active = activeAccountFlow.first()
    require(active.isConnected) { "No self-hosted server connected" }

    // Pull external native changes first so they push cleanly
    if (preferencesFlow.first().nativeSyncEnabled && nativeBridge.hasCalendarPermissions()) {
      val allAccounts = accountsFlow.first()
      withContext(Dispatchers.IO) { nativeBridge.reconcile(active, dao, allAccounts) }
    }

    val pendingCals =
      dao.getPendingCalendars(active.id).filter { !it.id.startsWith("device_") && it.kind != "device" }
    val pendingEvents =
      dao.getPendingEvents(active.id).filter { !it.calendarId.startsWith("device_") }

    val response =
      api.sync(
        url = "${active.serverUrl}/api/v1/sync",
        bearerToken = "Bearer ${active.authToken}",
        body =
          SyncRequest(
            since = active.lastSyncEpochMillis,
            calendars =
              pendingCals.map {
                CalendarDto(
                  id = it.id,
                  name = it.name,
                  colorKey = it.colorKey,
                  isDefault = it.isDefault,
                  tzid = it.tzid,
                  kind = it.kind,
                  sourceUrl = it.sourceUrl,
                  shareRole = it.shareRole,
                  publicSlug = it.publicSlug,
                  updatedAt = it.updatedAt,
                  deletedAt = it.deletedAt,
                )
              },
            events =
              pendingEvents.map {
                EventDto(
                  id = it.id,
                  calendarId = it.calendarId,
                  uid = it.uid,
                  masterId = it.masterId,
                  recurrenceId = it.recurrenceIdUtc,
                  seriesLinkId = it.seriesLinkId,
                  title = it.title,
                  description = it.description,
                  location = it.location,
                  meetingUrl = it.meetingUrl,
                  eventType = it.eventType,
                  startEpochMillis = it.startEpochMillis,
                  endEpochMillis = it.endEpochMillis,
                  startDate = it.startDate,
                  endDate = it.endDate,
                  isAllDay = it.isAllDay,
                  colorKey = it.colorKey,
                  recurrenceRule = it.recurrenceRule,
                  rrule = it.rrule,
                  recurrenceInterval = it.recurrenceInterval,
                  recurrenceDaysOfWeek = it.recurrenceDaysOfWeek,
                  byMonthDay = it.byMonthDay,
                  recurrenceUntilEpochMillis = it.recurrenceUntilEpochMillis,
                  untilUtc = it.untilUtc,
                  recurrenceCount = it.recurrenceCount,
                  exceptionDates = it.exceptionDates,
                  seriesParentId = it.seriesParentId,
                  timeZoneId = it.timeZoneId,
                  endTimeZoneId = it.endTimeZoneId,
                  status = it.status,
                  transparency = it.transparency,
                  visibility = it.visibility,
                  organizerEmail = it.organizerEmail,
                  sequence = it.sequence,
                  reminderMinutes = it.reminderMinutes,
                  isStarred = it.isStarred,
                  isCompleted = it.isCompleted,
                  attachmentUri = it.attachmentUri,
                  updatedAt = it.updatedAt,
                  deletedAt = it.deletedAt,
                )
              },
          ),
      )

    if (pendingCals.isNotEmpty()) dao.markCalendarsSynced(pendingCals.map { it.id })
    if (pendingEvents.isNotEmpty()) dao.markEventsSynced(pendingEvents.map { it.id })

    val existingCals = dao.getCalendarsSnapshot(active.id).associateBy { it.id }
    val mergedCals =
      response.calendars.map { dto ->
        val resolvedRole = ShareRole.entries.firstOrNull { it.name == dto.shareRole } ?: ShareRole.OWNER
        val perms = dto.sharePermissions ?: SharePermissions.forRole(resolvedRole)
        CalendarEntity(
          id = dto.id,
          accountId = active.id,
          name = dto.name,
          colorKey = dto.colorKey,
          isVisible = existingCals[dto.id]?.isVisible ?: true,
          isDefault = dto.isDefault,
          tzid = dto.tzid,
          kind = dto.kind,
          sourceUrl = dto.sourceUrl,
          shareRole = dto.shareRole,
          detailLevel = perms.detailLevel,
          permCreate = perms.canCreate,
          permEdit = perms.canEdit,
          permDelete = perms.canDelete,
          permManageShares = perms.canManageShares,
          permExport = perms.canExport,
          publicSlug = dto.publicSlug,
          nativeCalendarId = existingCals[dto.id]?.nativeCalendarId,
          updatedAt = dto.updatedAt,
          deletedAt = dto.deletedAt,
          syncState = SyncState.SYNCED.name,
        )
      }
    if (mergedCals.isNotEmpty()) dao.upsertCalendars(mergedCals)

    val existingEvs = dao.getEventsSnapshot(active.id).associateBy { it.id }
    val mergedEvents =
      response.events.map { dto ->
        EventEntity(
          id = dto.id,
          accountId = active.id,
          calendarId = dto.calendarId,
          uid = dto.uid,
          masterId = dto.masterId,
          recurrenceIdUtc = dto.recurrenceId,
          seriesLinkId = dto.seriesLinkId,
          title = dto.title,
          description = dto.description,
          location = dto.location,
          meetingUrl = dto.meetingUrl,
          eventType = dto.eventType,
          startEpochMillis = dto.startEpochMillis,
          endEpochMillis = dto.endEpochMillis,
          startDate = dto.startDate,
          endDate = dto.endDate,
          isAllDay = dto.isAllDay,
          colorKey = dto.colorKey,
          recurrenceRule = dto.recurrenceRule,
          rrule = dto.rrule,
          recurrenceInterval = dto.recurrenceInterval.coerceAtLeast(1),
          recurrenceDaysOfWeek = dto.recurrenceDaysOfWeek,
          byMonthDay = dto.byMonthDay,
          recurrenceUntilEpochMillis = dto.recurrenceUntilEpochMillis ?: dto.untilUtc,
          untilUtc = dto.untilUtc ?: dto.recurrenceUntilEpochMillis,
          recurrenceCount = dto.recurrenceCount,
          exceptionDates = dto.exceptionDates,
          seriesParentId = dto.seriesParentId,
          timeZoneId = dto.timeZoneId,
          endTimeZoneId = dto.endTimeZoneId,
          status = dto.status,
          transparency = dto.transparency,
          visibility = dto.visibility,
          organizerEmail = dto.organizerEmail,
          sequence = dto.sequence,
          attendeesJson = existingEvs[dto.id]?.attendeesJson ?: "",
          alarmsJson = existingEvs[dto.id]?.alarmsJson ?: "",
          rsvpStatus = existingEvs[dto.id]?.rsvpStatus ?: "",
          reminderMinutes = dto.reminderMinutes,
          isStarred = dto.isStarred,
          isCompleted = dto.isCompleted,
          attachmentUri = dto.attachmentUri,
          nativeEventId = existingEvs[dto.id]?.nativeEventId,
          updatedAt = dto.updatedAt,
          deletedAt = dto.deletedAt,
          syncState = SyncState.SYNCED.name,
        )
      }
    if (mergedEvents.isNotEmpty()) dao.upsertEvents(mergedEvents)

    configStore.updateLastSync(active.id, response.serverTime)
    triggerNativeSyncIfEnabled()
    response.serverTime
  }

  private suspend fun triggerPostMutationSync() {
    val active = activeAccountFlow.first()
    if (active.isConnected && active.autoSyncEnabled) {
      syncNow()
    } else {
      triggerNativeSyncIfEnabled()
    }
  }

  private suspend fun triggerNativeSyncIfEnabled() {
    if (preferencesFlow.first().nativeSyncEnabled && nativeBridge.hasCalendarPermissions()) {
      val active = activeAccountFlow.first()
      val allAccounts = accountsFlow.first()
      withContext(Dispatchers.IO) {
        nativeBridge.reconcile(active, dao, allAccounts)
      }
    }
  }

  private fun normalizeUrl(raw: String): String {
    val trimmed = raw.trim().trimEnd('/')
    return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
      trimmed
    } else {
      "http://$trimmed"
    }
  }

  companion object {
    const val MAX_EXPANSION_INSTANCES = RecurrenceExpander.MAX_EXPANSION_INSTANCES

    fun expandBlueprintOccurrences(
      event: EventEntity,
      rangeFromUtc: Long,
      rangeToUtc: Long,
      overrides: List<EventEntity> = emptyList(),
      maxInstances: Int = MAX_EXPANSION_INSTANCES,
    ): List<Pair<Long, Long>> =
      RecurrenceExpander.expandBlueprintOccurrences(event, rangeFromUtc, rangeToUtc, overrides, maxInstances)

    fun expandAllDayDates(
      startDateStr: String,
      rrule: String,
      rangeFromDateStr: String,
      rangeToDateStr: String,
    ): List<String> =
      RecurrenceExpander.expandAllDayDates(startDateStr, rrule, rangeFromDateStr, rangeToDateStr)

    fun expandOccurrences(
      events: List<EventEntity>,
      rangeStart: DayKey,
      rangeEnd: DayKey,
    ): List<EventOccurrence> =
      RecurrenceExpander.expandOccurrences(events, rangeStart, rangeEnd)
  }
}
