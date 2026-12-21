package com.example.data.repository

import com.example.data.local.CalendarDao
import com.example.data.local.CalendarEntity
import com.example.data.local.EventEntity
import com.example.data.local.ServerConfigStore
import com.example.data.model.AccountProfile
import com.example.data.model.AppPreferences
import com.example.data.model.DayKey
import com.example.data.model.EventType
import com.example.data.model.RecurrenceFormatters
import com.example.data.model.RecurrenceRule
import com.example.data.model.ServerConfig
import com.example.data.model.SharePermissions
import com.example.data.model.ShareRole
import com.example.data.model.SyncState
import com.example.data.model.TimeZoneOptions
import com.example.data.nativecal.NativeCalendarBridge
import com.example.data.nativecal.NativeSyncResult
import com.example.data.remote.AuthRequest
import com.example.data.remote.CalendarDto
import com.example.data.remote.ChronoApiService
import com.example.data.remote.CreateShareLinkRequest
import com.example.data.remote.EventDto
import com.example.data.remote.HealthResponse
import com.example.data.remote.PublicLinkRequest
import com.example.data.remote.PurgeEventsRequest
import com.example.data.remote.RsvpRequest
import com.example.data.remote.ShareCreateRequest
import com.example.data.remote.ShareListResponse
import com.example.data.remote.ShareUpdateRequest
import com.example.data.remote.SuggestSlotDto
import com.example.data.remote.SyncRequest
import com.example.data.remote.UpdateShareLinkRequest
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
    dao.deleteEventsByAccount(accountId)
    dao.deleteCalendarsByAccount(accountId)
    configStore.removeAccount(accountId)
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
    syncNow().getOrThrow()
  }

  suspend fun setAutoSync(enabled: Boolean) {
    val active = activeAccountFlow.first()
    configStore.setAutoSync(active.id, enabled)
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

  suspend fun syncWithNativeCalendar(): Result<NativeSyncResult> = runCatching {
    withContext(Dispatchers.IO) {
      val active = activeAccountFlow.first()
      nativeBridge.reconcile(active, dao)
    }
  }

  suspend fun syncNow(): Result<Long> = runCatching {
    val active = activeAccountFlow.first()
    require(active.isConnected) { "No self-hosted server connected" }

    // Pull external native changes first so they push cleanly
    if (preferencesFlow.first().nativeSyncEnabled && nativeBridge.hasCalendarPermissions()) {
      withContext(Dispatchers.IO) { nativeBridge.reconcile(active, dao) }
    }

    val pendingCals = dao.getPendingCalendars(active.id)
    val pendingEvents = dao.getPendingEvents(active.id)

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
      withContext(Dispatchers.IO) {
        nativeBridge.reconcile(activeAccountFlow.first(), dao)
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
    const val MAX_EXPANSION_INSTANCES = 5000

    /**
     * Exact Kotlin recurrence expander matching `/server/src/utils/time.ts` and
     * `/fixtures/calendar_fixtures.json`:
     * - Wall-clock DST preservation via `java.time.ZoneId`
     * - `BYMONTHDAY` (incl. negative `-1` and skipping short months for `31`)
     * - `BYSETPOS`
     * - Leap-day-safe `YEARLY` (2024-02-29 emits 2024, 2028 only)
     * - 5,000-instance expansion cap
     * - Single-instance override replacement (`masterId` + `recurrenceIdUtc`)
     */
    fun expandBlueprintOccurrences(
      event: EventEntity,
      rangeFromUtc: Long,
      rangeToUtc: Long,
      overrides: List<EventEntity> = emptyList(),
      maxInstances: Int = MAX_EXPANSION_INSTANCES,
    ): List<Pair<Long, Long>> {
      val ruleStr = event.rrule.ifBlank {
        val r = event.resolvedRecurrence()
        if (r == RecurrenceRule.NONE) "" else buildString {
          append("FREQ=").append(r.name)
          if (event.recurrenceInterval > 1) append(";INTERVAL=").append(event.recurrenceInterval)
          if (event.byMonthDay.isNotBlank()) append(";BYMONTHDAY=").append(event.byMonthDay)
          if (event.bySetPos.isNotBlank()) append(";BYSETPOS=").append(event.bySetPos)
        }
      }
      if (ruleStr.isBlank()) {
        return if (event.endEpochMillis >= rangeFromUtc && event.startEpochMillis <= rangeToUtc) {
          listOf(event.startEpochMillis to event.endEpochMillis)
        } else emptyList()
      }

      val kv = ruleStr.split(";").mapNotNull { part ->
        val idx = part.indexOf('=')
        if (idx <= 0) null else part.substring(0, idx).uppercase() to part.substring(idx + 1)
      }.toMap()

      val freq = kv["FREQ"]?.uppercase() ?: return emptyList()
      val interval = (kv["INTERVAL"]?.toIntOrNull() ?: event.recurrenceInterval).coerceAtLeast(1)
      val count = kv["COUNT"]?.toIntOrNull() ?: event.recurrenceCount
      val untilUtc = event.untilUtc ?: event.recurrenceUntilEpochMillis
      val byMonthDays = kv["BYMONTHDAY"]?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.filter { it != 0 }
        ?: event.byMonthDay.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it != 0 }
      val bySetPos = kv["BYSETPOS"]?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.filter { it != 0 }
        ?: event.bySetPos.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it != 0 }

      val zoneId = runCatching {
        if (event.timeZoneId.isNotBlank()) ZoneId.of(event.timeZoneId) else ZoneOffset.UTC
      }.getOrDefault(ZoneOffset.UTC)
      val startZdt = Instant.ofEpochMilli(event.startEpochMillis).atZone(zoneId)
      val localTime: LocalTime = startZdt.toLocalTime()
      val startDate: LocalDate = startZdt.toLocalDate()
      val duration = (event.endEpochMillis - event.startEpochMillis).coerceAtLeast(0L)
      val exceptions = RecurrenceFormatters.parseExceptionDates(event.exceptionDates)
      val overrideByRecId = overrides.mapNotNull { ov -> ov.recurrenceIdUtc?.let { it to ov } }.toMap()

      val out = mutableListOf<Pair<Long, Long>>()
      var totalEmitted = 0

      fun tryEmit(date: LocalDate): Boolean {
        if (date.isBefore(startDate)) return true
        val occStartUtc =
          if (event.isAllDay) date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
          else LocalDateTime.of(date, localTime).atZone(zoneId).toInstant().toEpochMilli()
        if (untilUtc != null && occStartUtc > untilUtc) return false
        if (count != null && totalEmitted >= count) return false
        totalEmitted++
        val dk = DayKey(date.year, date.monthValue, date.dayOfMonth)
        if (dk in exceptions) return true
        val ov = overrideByRecId[occStartUtc]
        val finalStart = ov?.startEpochMillis ?: occStartUtc
        val finalEnd = ov?.endEpochMillis ?: (occStartUtc + duration)
        if (finalEnd >= rangeFromUtc && finalStart <= rangeToUtc && out.size < maxInstances) {
          out.add(finalStart to finalEnd)
        }
        return out.size < maxInstances
      }

      var guard = 0
      when (freq) {
        "DAILY" -> {
          var d = startDate
          while (guard < 6000 && out.size < maxInstances) {
            val roughMs = d.atStartOfDay(zoneId).toInstant().toEpochMilli()
            if (roughMs > rangeToUtc + 2 * 86_400_000L) break
            if (!tryEmit(d)) break
            d = d.plusDays(interval.toLong())
            guard++
          }
        }
        "WEEKLY" -> {
          var d = startDate
          while (guard < 2000 && out.size < maxInstances) {
            val roughMs = d.atStartOfDay(zoneId).toInstant().toEpochMilli()
            if (roughMs > rangeToUtc + 2 * 86_400_000L) break
            if (!tryEmit(d)) break
            d = d.plusWeeks(interval.toLong())
            guard++
          }
        }
        "MONTHLY" -> {
          var ym = YearMonth.from(startDate)
          while (guard < 600 && out.size < maxInstances) {
            val monthStartMs = ym.atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            if (monthStartMs > rangeToUtc + 2 * 86_400_000L) break
            val candidates =
              if (byMonthDays.isNotEmpty()) {
                byMonthDays.mapNotNull { md ->
                  val resolved = if (md > 0) md else ym.lengthOfMonth() + 1 + md
                  if (resolved in 1..ym.lengthOfMonth()) ym.atDay(resolved) else null
                }.distinct().sorted()
              } else {
                if (startDate.dayOfMonth <= ym.lengthOfMonth()) listOf(ym.atDay(startDate.dayOfMonth))
                else emptyList()
              }
            val selected =
              if (bySetPos.isNotEmpty() && candidates.isNotEmpty()) {
                bySetPos.mapNotNull { pos ->
                  val idx = if (pos > 0) pos - 1 else candidates.size + pos
                  candidates.getOrNull(idx)
                }.distinct().sorted()
              } else candidates
            var stop = false
            for (d in selected) {
              if (!tryEmit(d)) { stop = true; break }
            }
            if (stop) break
            ym = ym.plusMonths(interval.toLong())
            guard++
          }
        }
        "YEARLY" -> {
          var year = startDate.year
          while (guard < 300 && out.size < maxInstances) {
            val ym = YearMonth.of(year, startDate.monthValue)
            if (ym.atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli() > rangeToUtc + 32 * 86_400_000L) break
            // Leap-day safe: Feb 29 only emits on leap years (no silent roll to Feb 28 / Mar 1)
            if (startDate.dayOfMonth <= ym.lengthOfMonth()) {
              if (!tryEmit(ym.atDay(startDate.dayOfMonth))) break
            }
            year += interval
            guard++
          }
        }
      }
      return out
    }

    fun expandAllDayDates(
      startDateStr: String,
      rrule: String,
      rangeFromDateStr: String,
      rangeToDateStr: String,
    ): List<String> {
      val start = LocalDate.parse(startDateStr)
      val fromD = LocalDate.parse(rangeFromDateStr)
      val toD = LocalDate.parse(rangeToDateStr)
      val freq = rrule.split(";").firstOrNull { it.startsWith("FREQ=", ignoreCase = true) }
        ?.substringAfter("=")?.uppercase() ?: "NONE"
      val out = mutableListOf<String>()
      if (freq == "YEARLY") {
        var y = start.year
        while (y <= toD.year && out.size < MAX_EXPANSION_INSTANCES) {
          val ym = YearMonth.of(y, start.monthValue)
          if (start.dayOfMonth <= ym.lengthOfMonth()) {
            val d = ym.atDay(start.dayOfMonth)
            if (!d.isBefore(fromD) && !d.isAfter(toD)) out.add(d.toString())
          }
          y++
        }
      }
      return out
    }

    fun expandOccurrences(
      events: List<EventEntity>,
      rangeStart: DayKey,
      rangeEnd: DayKey,
    ): List<EventOccurrence> {
      val result = mutableListOf<EventOccurrence>()
      val rangeStartMillis = rangeStart.startEpochMillis()
      val rangeEndMillis = rangeEnd.plusDays(1).startEpochMillis() - 1L
      val overridesByMaster = events.filter { it.masterId != null }.groupBy { it.masterId!! }

      for (ev in events) {
        if (ev.masterId != null) continue // rendered through master replacement
        if (result.size >= MAX_EXPANSION_INSTANCES) break
        val rule = ev.resolvedRecurrence()
        val exceptions = RecurrenceFormatters.parseExceptionDates(ev.exceptionDates)
        val tz = TimeZoneOptions.resolveTimeZone(ev.timeZoneId)

        if (rule == RecurrenceRule.NONE && ev.rrule.isBlank()) {
          if (ev.endEpochMillis >= rangeStartMillis && ev.startEpochMillis <= rangeEndMillis) {
            val startDay = DayKey.fromEpochMillis(ev.startEpochMillis, ev.timeZoneId)
            val endDay = DayKey.fromEpochMillis(ev.endEpochMillis, ev.timeZoneId)
            val firstDay = maxOf(startDay, rangeStart)
            val lastDay = minOf(endDay, rangeEnd)
            var d = firstDay
            var spanGuard = 0
            while (d <= lastDay && spanGuard < 60) {
              val occStart =
                when {
                  ev.isAllDay -> d.startEpochMillis()
                  d == startDay -> ev.startEpochMillis
                  else -> d.startEpochMillis()
                }
              val occEnd =
                when {
                  ev.isAllDay -> d.epochMillisAt(23, 59)
                  d == endDay -> ev.endEpochMillis
                  else -> d.epochMillisAt(23, 59)
                }
              result.add(EventOccurrence(ev, d, occStart, occEnd))
              d = d.plusDays(1)
              spanGuard++
            }
          }
          continue
        }

        // If BYMONTHDAY or BYSETPOS or YEARLY (leap-day safe) use blueprint expander directly
        if (ev.byMonthDay.isNotBlank() || ev.bySetPos.isNotBlank() || ev.rrule.contains("BYMONTHDAY") || rule == RecurrenceRule.YEARLY) {
          val pairs = expandBlueprintOccurrences(
            ev, rangeStartMillis, rangeEndMillis, overridesByMaster[ev.id].orEmpty(),
            MAX_EXPANSION_INSTANCES - result.size,
          )
          for ((s, e) in pairs) {
            result.add(EventOccurrence(ev, DayKey.fromEpochMillis(s, ev.timeZoneId), s, e))
          }
          continue
        }

        val duration = (ev.endEpochMillis - ev.startEpochMillis).coerceAtLeast(1_800_000L)
        val interval = ev.recurrenceInterval.coerceAtLeast(1)
        val maxCount = ev.recurrenceCount?.takeIf { it > 0 }
        val untilMillis = ev.untilUtc ?: ev.recurrenceUntilEpochMillis
        val startCal = Calendar.getInstance(tz).apply { timeInMillis = ev.startEpochMillis }
        val hour = startCal.get(Calendar.HOUR_OF_DAY)
        val minute = startCal.get(Calendar.MINUTE)
        val baseDay = DayKey.fromCalendar(startCal)
        val weeklyDays =
          if (rule == RecurrenceRule.WEEKLY) RecurrenceFormatters.parseDaysOfWeek(ev.recurrenceDaysOfWeek)
          else emptySet()
        val ovMap = overridesByMaster[ev.id].orEmpty().mapNotNull { ov -> ov.recurrenceIdUtc?.let { it to ov } }.toMap()

        fun emitOccurrence(occDay: DayKey, emittedSoFar: Int): Boolean {
          val occStart =
            if (ev.isAllDay) occDay.startEpochMillis()
            else TimeZoneOptions.epochMillisInZone(occDay, hour, minute, ev.timeZoneId)
          if (untilMillis != null && occStart > untilMillis) return false
          if (maxCount != null && emittedSoFar >= maxCount) return false
          if (occDay !in exceptions && occDay >= rangeStart && occDay <= rangeEnd && result.size < MAX_EXPANSION_INSTANCES) {
            val ov = ovMap[occStart]
            if (ov != null) result.add(EventOccurrence(ov, occDay, ov.startEpochMillis, ov.endEpochMillis))
            else result.add(EventOccurrence(ev, occDay, occStart, occStart + duration))
          }
          return result.size < MAX_EXPANSION_INSTANCES
        }

        var emittedCount = 0
        var iterations = 0
        if (rule == RecurrenceRule.WEEKLY && weeklyDays.isNotEmpty()) {
          var weekStart = baseDay.startOfWeek(Calendar.SUNDAY)
          while (weekStart <= rangeEnd && iterations < 500) {
            var stop = false
            for (offset in 0..6) {
              val candidate = weekStart.plusDays(offset)
              if (candidate < baseDay) continue
              if (candidate.dayOfWeek() !in weeklyDays) continue
              if (candidate > rangeEnd) { stop = true; break }
              if (!emitOccurrence(candidate, emittedCount)) { stop = true; break }
              emittedCount++
            }
            if (stop) break
            weekStart = weekStart.plusDays(7 * interval)
            iterations++
          }
        } else {
          var cursorDay = baseDay
          while (cursorDay <= rangeEnd && iterations < 1000) {
            if (!emitOccurrence(cursorDay, emittedCount)) break
            emittedCount++
            cursorDay =
              when (rule) {
                RecurrenceRule.DAILY -> cursorDay.plusDays(interval)
                RecurrenceRule.WEEKLY -> cursorDay.plusDays(7 * interval)
                RecurrenceRule.MONTHLY -> cursorDay.plusMonths(interval)
                RecurrenceRule.YEARLY -> cursorDay.plusYears(interval)
                RecurrenceRule.NONE -> break
              }
            iterations++
          }
        }
      }
      return result.sortedBy { it.startEpochMillis }
    }
  }
}
