package com.lateinlabs.chronoself.data.nativecal

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import com.lateinlabs.chronoself.data.account.ChronoAccountManager
import com.lateinlabs.chronoself.data.local.CalendarDao
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.ShareRole
import com.lateinlabs.chronoself.data.model.SyncState
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.yield

data class NativeSyncResult(
  val pushedToNative: Int = 0,
  val importedFromNative: Int = 0,
  val restoredDeviceCalendars: Int = 0,
)

data class DeviceCalendarTarget(
  val nativeId: Long,
  val displayName: String,
  val accountName: String,
  val accountType: String,
)

data class ColorDiagnosticReport(
  val sourceEventCount: Int = 0,
  val withEventColor: Int = 0,
  val withDisplayColor: Int = 0,
  val withColorKey: Int = 0,
  val withVendorColor: Int = 0,
  val vendorColorColumns: List<String> = emptyList(),
  val sourceAccountTypes: List<String> = emptyList(),
  val targetCalendarName: String = "",
  val targetAccountType: String = "",
  val targetPaletteCount: Int = 0,
  val storedDeviceEventsCount: Int = 0,
  val storedNonDefaultColorCount: Int = 0,
  val sampleColorsHex: List<String> = emptyList(),
  val summary: String = "",
)

data class MoveBackResult(
  val restoredCalendars: Int = 0,
  val movedEvents: Int = 0,
  val skippedDuplicates: Int = 0,
  val colorsUpdated: Int = 0,
  val colorsAttempted: Int = 0,
  val colorsAlreadyMatched: Int = 0,
  val colorsMissingSource: Int = 0,
  val colorsFailedWrite: Int = 0,
  val syncAdapterUsed: Boolean = false,
  val fallbackCalendarsCreated: Int = 0,
  val failedEvents: Int = 0,
  val targetCalendarName: String = "",
  val cancelled: Boolean = false,
)

data class RecoveryProgressState(
  val isRunning: Boolean = false,
  val isFinished: Boolean = false,
  val isCancelled: Boolean = false,
  val isError: Boolean = false,
  val phase: String = "",
  val processed: Int = 0,
  val total: Int = 0,
  val restoredCalendars: Int = 0,
  val movedEvents: Int = 0,
  val skippedDuplicates: Int = 0,
  val colorsUpdated: Int = 0,
  val colorsAlreadyMatched: Int = 0,
  val colorsMissingSource: Int = 0,
  val colorsFailedWrite: Int = 0,
  val fallbackCalendarsCreated: Int = 0,
  val syncAdapterUsed: Boolean = false,
  val failedEvents: Int = 0,
  val targetCalendarName: String = "",
  val errorMessage: String? = null,
) {
  val fraction: Float
    get() = if (total > 0) (processed.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
}

class NativeCalendarBridge(private val context: Context) {

  private val chronoAccountManager = ChronoAccountManager(context)
  private var observer: ContentObserver? = null
  private val observerSuppressCount = AtomicInteger(0)
  private val reconcileMutex = Mutex()

  fun syncSystemAccounts(allAccounts: List<AccountProfile>, nativeSyncEnabled: Boolean): Int =
    chronoAccountManager.syncAllAccounts(allAccounts, nativeSyncEnabled)

  fun removeSystemAccount(account: AccountProfile, allAccounts: List<AccountProfile>) {
    chronoAccountManager.removeAccount(account, allAccounts)
  }

  fun registeredSystemAccountCount(): Int =
    chronoAccountManager.getRegisteredAccountNames().size

  fun hasCalendarPermissions(): Boolean {
    val readGranted =
      ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
        PackageManager.PERMISSION_GRANTED
    val writeGranted =
      ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
        PackageManager.PERMISSION_GRANTED
    return readGranted && writeGranted
  }

  fun registerObserver(onExternalCalendarChanged: () -> Unit) {
    if (!hasCalendarPermissions() || observer != null) return
    val contentObserver =
      object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
          super.onChange(selfChange)
          if (!selfChange && observerSuppressCount.get() == 0) {
            onExternalCalendarChanged()
          }
        }
      }
    context.contentResolver.registerContentObserver(
      CalendarContract.Events.CONTENT_URI,
      true,
      contentObserver,
    )
    observer = contentObserver
  }

  fun unregisterObserver() {
    observer?.let { context.contentResolver.unregisterContentObserver(it) }
    observer = null
  }

  /**
   * Repairs any on-device calendar that a previous version accidentally re-tagged with
   * [CHRONO_ACCOUNT_TYPE] and a `device_` sync id. Restores it to
   * [CalendarContract.ACCOUNT_TYPE_LOCAL] so it reappears in the native Calendar app
   * without touching or deleting any events.
   */
  suspend fun restoreHijackedDeviceCalendars(account: AccountProfile, dao: CalendarDao): Int {
    if (!hasCalendarPermissions()) return 0
    val resolver = context.contentResolver
    var restored = 0

    // 1. Find any CalendarContract row owned by CHRONO_ACCOUNT_TYPE whose _SYNC_ID starts with "device_"
    val projection =
      arrayOf(
        CalendarContract.Calendars._ID,
        CalendarContract.Calendars.ACCOUNT_NAME,
        CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
        CalendarContract.Calendars._SYNC_ID,
      )
    val selection =
      "${CalendarContract.Calendars.ACCOUNT_TYPE} = ? AND ${CalendarContract.Calendars._SYNC_ID} LIKE ?"

    data class HijackedRow(
      val nativeId: Long,
      val accountName: String,
      val displayName: String,
      val syncId: String,
    )

    val hijacked = mutableListOf<HijackedRow>()
    try {
      resolver
        .query(
          CalendarContract.Calendars.CONTENT_URI,
          projection,
          selection,
          arrayOf(CHRONO_ACCOUNT_TYPE, "device_%"),
          null,
        )
        ?.use { c ->
          while (c.moveToNext()) {
            hijacked +=
              HijackedRow(
                nativeId = c.getLong(0),
                accountName = c.getString(1).orEmpty().ifBlank { account.userEmail.ifBlank { "chronoself.local" } },
                displayName = c.getString(2).orEmpty(),
                syncId = c.getString(3).orEmpty(),
              )
          }
        }
    } catch (_: SecurityException) {
      return 0
    }

    for (row in hijacked) {
      val cleanedName =
        row.displayName
          .removeSuffix(" (ChronoSelf)")
          .removeSuffix(" (Device)")
          .ifBlank { "Device Calendar" }
      val restoreValues =
        ContentValues().apply {
          put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
          put(CalendarContract.Calendars.ACCOUNT_NAME, LOCAL_CALENDAR_ACCOUNT_NAME)
          put(CalendarContract.Calendars.OWNER_ACCOUNT, LOCAL_CALENDAR_ACCOUNT_NAME)
          put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, cleanedName)
          put(CalendarContract.Calendars.VISIBLE, 1)
          put(CalendarContract.Calendars.SYNC_EVENTS, 1)
          put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
          putNull(CalendarContract.Calendars._SYNC_ID)
        }
      val updateUri =
        asSyncAdapter(
          ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, row.nativeId),
          row.accountName,
          CHRONO_ACCOUNT_TYPE,
        )
      val updatedRows =
        try {
          resolver.update(updateUri, restoreValues, null, null)
        } catch (_: Exception) {
          0
        }
      if (updatedRows > 0) {
        restored++
      }
    }

    // 2. Ensure all imported device_* mirrors in Room are read-only & SYNCED (never uploaded or pushed back)
    val localCals = dao.getCalendarsSnapshot(account.id)
    val deviceCalIds = mutableSetOf<String>()
    for (cal in localCals) {
      if (cal.isImportedDeviceCalendar()) {
        deviceCalIds += cal.id
        if (
          cal.kind != DEVICE_CALENDAR_KIND ||
            cal.permCreate ||
            cal.permEdit ||
            cal.permDelete ||
            cal.permManageShares ||
            cal.shareRole != ShareRole.VIEW.name ||
            cal.syncState != SyncState.SYNCED.name
        ) {
          dao.upsertCalendar(
            cal.copy(
              kind = DEVICE_CALENDAR_KIND,
              shareRole = ShareRole.VIEW.name,
              permCreate = false,
              permEdit = false,
              permDelete = false,
              permManageShares = false,
              syncState = SyncState.SYNCED.name,
            )
          )
        }
      }
    }
    if (deviceCalIds.isNotEmpty()) {
      val localEvents = dao.getEventsSnapshot(account.id)
      val fixEvents =
        localEvents.filter { it.calendarId in deviceCalIds && it.syncState != SyncState.SYNCED.name }
      if (fixEvents.isNotEmpty()) {
        dao.upsertEvents(fixEvents.map { it.copy(syncState = SyncState.SYNCED.name) })
      }
    }

    return restored
  }

  /**
   * Lists real, writable non-ChronoSelf calendars on the device so the user can pick
   * where recovered events should be copied back.
   */
  fun listWritableNativeCalendars(): List<DeviceCalendarTarget> {
    if (!hasCalendarPermissions()) return emptyList()
    val resolver = context.contentResolver
    val projection =
      arrayOf(
        CalendarContract.Calendars._ID,
        CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
        CalendarContract.Calendars.ACCOUNT_NAME,
        CalendarContract.Calendars.ACCOUNT_TYPE,
      )
    val selection =
      "${CalendarContract.Calendars.ACCOUNT_TYPE} != ? AND ${CalendarContract.Calendars.DELETED} = 0 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
    val results = mutableListOf<DeviceCalendarTarget>()
    try {
      resolver
        .query(
          CalendarContract.Calendars.CONTENT_URI,
          projection,
          selection,
          arrayOf(CHRONO_ACCOUNT_TYPE, CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
          "${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} ASC",
        )
        ?.use { c ->
          while (c.moveToNext()) {
            results +=
              DeviceCalendarTarget(
                nativeId = c.getLong(0),
                displayName = c.getString(1).orEmpty().ifBlank { "Device Calendar" },
                accountName = c.getString(2).orEmpty(),
                accountType = c.getString(3).orEmpty(),
              )
          }
        }
    } catch (_: Exception) {
      return emptyList()
    }
    return results
  }

  /**
   * Finds or creates a clean local calendar under [CalendarContract.ACCOUNT_TYPE_LOCAL]
   * to receive recovered events if the user doesn't pick an existing native calendar.
   */
  private fun ensureRecoveredLocalCalendar(
    resolver: ContentResolver,
    displayName: String = RECOVERED_CALENDAR_NAME,
    calendarColorArgb: Int = 0xFF1A73E8.toInt(),
  ): Pair<Long, String>? {
    val selection =
      "${CalendarContract.Calendars.ACCOUNT_TYPE} = ? AND ${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} = ? AND ${CalendarContract.Calendars.DELETED} = 0"
    resolver
      .query(
        CalendarContract.Calendars.CONTENT_URI,
        arrayOf(CalendarContract.Calendars._ID),
        selection,
        arrayOf(CalendarContract.ACCOUNT_TYPE_LOCAL, displayName),
        null,
      )
      ?.use { c ->
        if (c.moveToFirst()) return c.getLong(0) to displayName
      }

    val values =
      ContentValues().apply {
        put(CalendarContract.Calendars.ACCOUNT_NAME, LOCAL_CALENDAR_ACCOUNT_NAME)
        put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        put(CalendarContract.Calendars.NAME, displayName)
        put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, displayName)
        put(CalendarContract.Calendars.CALENDAR_COLOR, calendarColorArgb or (0xFF shl 24))
        put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
        put(CalendarContract.Calendars.OWNER_ACCOUNT, LOCAL_CALENDAR_ACCOUNT_NAME)
        put(CalendarContract.Calendars.SYNC_EVENTS, 1)
        put(CalendarContract.Calendars.VISIBLE, 1)
        put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
      }
    val insertUri =
      asSyncAdapter(
        CalendarContract.Calendars.CONTENT_URI,
        LOCAL_CALENDAR_ACCOUNT_NAME,
        CalendarContract.ACCOUNT_TYPE_LOCAL,
      )
    val id = resolver.insert(insertUri, values)?.lastPathSegment?.toLongOrNull() ?: return null
    return id to displayName
  }

  /**
   * Read-only diagnostic query inspecting Samsung/Android CalendarContract color columns,
   * target account type, palette size, and sample colors (no sensitive titles or notes exposed).
   */
  suspend fun inspectEventColors(
    dao: CalendarDao,
    targetNativeCalendarId: Long? = null,
  ): ColorDiagnosticReport {
    if (!hasCalendarPermissions()) {
      return ColorDiagnosticReport(summary = "Calendar permissions are required to run color diagnostics.")
    }
    val resolver = context.contentResolver
    val sourceAccountTypes = linkedSetOf<String>()
    val vendorCols = linkedSetOf<String>()
    val sampleHex = linkedSetOf<String>()
    var sourceEventCount = 0
    var withEventColor = 0
    var withDisplayColor = 0
    var withColorKey = 0
    var withVendorColor = 0

    try {
      resolver
        .query(
          CalendarContract.Calendars.CONTENT_URI,
          arrayOf(CalendarContract.Calendars.ACCOUNT_TYPE),
          "${CalendarContract.Calendars.DELETED} = 0",
          null,
          null,
        )
        ?.use { c ->
          while (c.moveToNext()) {
            c.getString(0)?.takeIf { it.isNotBlank() }?.let { sourceAccountTypes += it }
          }
        }
    } catch (_: Exception) {
      // ignore
    }

    val knownCols =
      setOf(
        CalendarContract.Events.EVENT_COLOR.lowercase(),
        CalendarContract.Events.DISPLAY_COLOR.lowercase(),
        CalendarContract.Events.EVENT_COLOR_KEY.lowercase(),
        CalendarContract.Calendars.CALENDAR_COLOR.lowercase(),
        "calendar_color_key",
      )
    try {
      resolver
        .query(
          CalendarContract.Events.CONTENT_URI,
          null,
          "${CalendarContract.Events.DELETED} = 0",
          null,
          null,
        )
        ?.use { c ->
          val colNames = c.columnNames.orEmpty()
          val detectedVendorCols =
            colNames.filter { name ->
              val lower = name.lowercase()
              lower !in knownCols &&
                (lower.contains("color") || lower.contains("palette") || lower.contains("colour"))
            }
          vendorCols.addAll(detectedVendorCols)
          val idxEvColor = c.getColumnIndex(CalendarContract.Events.EVENT_COLOR)
          val idxDispColor = c.getColumnIndex(CalendarContract.Events.DISPLAY_COLOR)
          val idxColorKey = c.getColumnIndex(CalendarContract.Events.EVENT_COLOR_KEY)
          val vendorIndices = detectedVendorCols.mapNotNull { name ->
            val idx = c.getColumnIndex(name)
            if (idx >= 0) idx else null
          }
          while (c.moveToNext()) {
            sourceEventCount++
            val evCol = if (idxEvColor >= 0 && !c.isNull(idxEvColor)) c.getInt(idxEvColor) else 0
            val dispCol = if (idxDispColor >= 0 && !c.isNull(idxDispColor)) c.getInt(idxDispColor) else 0
            val key = if (idxColorKey >= 0 && !c.isNull(idxColorKey)) c.getString(idxColorKey) else null
            if (evCol != 0) {
              withEventColor++
              if (sampleHex.size < 6) sampleHex += "#%06X".format(evCol and 0x00FFFFFF)
            }
            if (dispCol != 0) withDisplayColor++
            if (!key.isNullOrBlank()) withColorKey++
            var foundVendor = false
            for (vi in vendorIndices) {
              if (!c.isNull(vi)) {
                val raw = runCatching { c.getInt(vi) }.getOrDefault(0)
                if (raw != 0) {
                  foundVendor = true
                  if (sampleHex.size < 6) sampleHex += "#%06X".format(raw and 0x00FFFFFF)
                }
              }
            }
            if (foundVendor) withVendorColor++
          }
        }
    } catch (_: Exception) {
      // Fallback: count via standard projection if SELECT * fails on a strict provider
    }

    val allCals = dao.getAllCalendarsAcrossAccountsSnapshot()
    val deviceCalIds = allCals.filter { it.isImportedDeviceCalendar() }.map { it.id }.toSet()
    val storedEvents =
      dao.getAllEventsAcrossAccountsSnapshot().filter {
        it.deletedAt == null && it.calendarId in deviceCalIds
      }
    val storedNonDefault =
      storedEvents.count { it.colorKey.isNotBlank() && !it.colorKey.equals("graphite", ignoreCase = true) }

    val targetInfo =
      if (targetNativeCalendarId != null) loadTargetCalendarAccountInfo(resolver, targetNativeCalendarId)
      else null
    val targetName =
      if (targetNativeCalendarId != null) {
        listWritableNativeCalendars().firstOrNull { it.nativeId == targetNativeCalendarId }?.displayName
          ?: "Selected calendar"
      } else {
        RECOVERED_CALENDAR_NAME
      }
    val targetAccountType = targetInfo?.accountType ?: CalendarContract.ACCOUNT_TYPE_LOCAL
    val paletteCount =
      if (targetNativeCalendarId != null) loadTargetAccountEventColorPalette(resolver, targetNativeCalendarId).size
      else 0

    val summary =
      buildString {
        append("$withEventColor/$sourceEventCount events expose EVENT_COLOR, ")
        append("$withColorKey have EVENT_COLOR_KEY")
        if (withVendorColor > 0) append(", $withVendorColor have vendor color cols")
        append(". Stored non-default colors: $storedNonDefault/${storedEvents.size}.")
        if (withEventColor == 0 && storedNonDefault == 0) {
          append(" Tip: Try 'Group by color into sub-calendars' if One UI hides per-event colors.")
        }
      }

    return ColorDiagnosticReport(
      sourceEventCount = sourceEventCount,
      withEventColor = withEventColor,
      withDisplayColor = withDisplayColor,
      withColorKey = withColorKey,
      withVendorColor = withVendorColor,
      vendorColorColumns = vendorCols.toList(),
      sourceAccountTypes = sourceAccountTypes.toList(),
      targetCalendarName = targetName,
      targetAccountType = targetAccountType,
      targetPaletteCount = paletteCount,
      storedDeviceEventsCount = storedEvents.size,
      storedNonDefaultColorCount = storedNonDefault,
      sampleColorsHex = sampleHex.toList(),
      summary = summary,
    )
  }

  /**
   * Fast, cancellable, batched recovery helper:
   * 1) Restores any previously re-tagged native calendar rows back to ACCOUNT_TYPE_LOCAL.
   * 2) Loads existing events & colors from the target calendar in ONE single query.
   * 3) Supports force re-applying colors to already-copied events AND an optional
   *    per-color sub-calendar fallback for Samsung One UI builds that ignore EVENT_COLOR.
   * Never deletes any events from ChronoSelf.
   */
  suspend fun moveStoredDeviceEntriesBackToNative(
    account: AccountProfile,
    dao: CalendarDao,
    targetNativeCalendarId: Long? = null,
    forceReapplyColors: Boolean = false,
    groupByColorFallback: Boolean = false,
    onProgress: (RecoveryProgressState) -> Unit = {},
  ): MoveBackResult {
    if (!hasCalendarPermissions()) {
      onProgress(
        RecoveryProgressState(
          isRunning = false,
          isError = true,
          phase = "Permission required",
          errorMessage = "Calendar permissions are required to recover entries.",
        )
      )
      return MoveBackResult()
    }

    // Suppress ContentObserver callbacks while writing batches so we never trigger a sync storm / ANR
    observerSuppressCount.incrementAndGet()
    try {
      val resolver = context.contentResolver

      onProgress(
        RecoveryProgressState(
          isRunning = true,
          phase = "Restoring re-tagged calendars…",
        )
      )
      currentCoroutineContext().ensureActive()
      val restoredCals = restoreHijackedDeviceCalendars(account, dao)

      onProgress(
        RecoveryProgressState(
          isRunning = true,
          phase = "Scanning stored on-device events…",
          restoredCalendars = restoredCals,
        )
      )
      currentCoroutineContext().ensureActive()
      val allCalendars = dao.getAllCalendarsAcrossAccountsSnapshot()
      val deviceCalIds = allCalendars.filter { it.isImportedDeviceCalendar() }.map { it.id }.toSet()
      val eventsToCopy =
        dao.getAllEventsAcrossAccountsSnapshot().filter {
          it.deletedAt == null && it.calendarId in deviceCalIds
        }

      if (eventsToCopy.isEmpty()) {
        onProgress(
          RecoveryProgressState(
            isRunning = false,
            isFinished = true,
            phase = "Recovery complete",
            restoredCalendars = restoredCals,
          )
        )
        return MoveBackResult(restoredCalendars = restoredCals)
      }

      val target: Pair<Long, String>? =
        try {
          if (targetNativeCalendarId != null) {
            val info = listWritableNativeCalendars().firstOrNull { it.nativeId == targetNativeCalendarId }
            if (info != null) info.nativeId to info.displayName
            else ensureRecoveredLocalCalendar(resolver)
          } else {
            ensureRecoveredLocalCalendar(resolver)
          }
        } catch (err: Exception) {
          onProgress(
            RecoveryProgressState(
              isRunning = false,
              isError = true,
              phase = "Failed to open target calendar",
              restoredCalendars = restoredCals,
              errorMessage = err.localizedMessage ?: "Could not access or create target calendar.",
            )
          )
          return MoveBackResult(restoredCalendars = restoredCals)
        }

      if (target == null) {
        onProgress(
          RecoveryProgressState(
            isRunning = false,
            isError = true,
            phase = "No writable target calendar",
            restoredCalendars = restoredCals,
            errorMessage =
              "Could not create a local calendar on this device. Please choose an existing calendar instead.",
          )
        )
        return MoveBackResult(restoredCalendars = restoredCals)
      }

      val total = eventsToCopy.size
      onProgress(
        RecoveryProgressState(
          isRunning = true,
          phase = "Checking existing events & colors in ${target.second}…",
          total = total,
          restoredCalendars = restoredCals,
          targetCalendarName = target.second,
        )
      )
      currentCoroutineContext().ensureActive()

      val sourceCalendarsById = allCalendars.associateBy { it.id }
      val targetInfo = loadTargetCalendarAccountInfo(resolver, target.first)
      val nativeCalendarColors = loadNativeCalendarColors(resolver)
      // Load across ALL non-deleted events (incl. any vendor color columns exposed by Samsung)
      val nativeEventColors = loadNativeEventColors(resolver)

      // Resolve exact target color for EVERY event up front
      val resolvedColors =
        eventsToCopy.map { ev ->
          ev to
            resolveRecoveredColor(
              ev = ev,
              sourceCal = sourceCalendarsById[ev.calendarId],
              nativeEventColors = nativeEventColors,
              nativeCalendarColors = nativeCalendarColors,
            )
        }

      // Build/ensure CalendarContract.Colors palette for local & Samsung-local accounts
      val targetPalette =
        if (targetInfo != null && isPaletteWritableAccountType(targetInfo.accountType)) {
          val distinctColors = resolvedColors.mapNotNull { it.second.colorArgb }.distinct()
          ensureLocalEventColors(resolver, targetInfo, distinctColors)
        } else {
          loadTargetAccountEventColorPalette(resolver, target.first)
        }

      // Optional Samsung fallback: create per-color sub-calendars so One UI displays distinct colors even if EVENT_COLOR is suppressed
      val subCalendarIds = mutableMapOf<String, Long>()
      var fallbackCalendarsCreated = 0
      if (groupByColorFallback) {
        val colorGroups =
          resolvedColors
            .map { (_, spec) ->
              val key =
                spec.colorArgb?.let { nearestEventColorKey(it) }
                  ?: "graphite"
              val argb = spec.colorArgb ?: EventColorOption.fromKey(key).accent.toArgb()
              key to (argb or (0xFF shl 24))
            }
            .distinctBy { it.first }
        for ((colorKey, argb) in colorGroups) {
          val option = EventColorOption.fromKey(colorKey)
          val subName = "$RECOVERED_COLOR_CALENDAR_PREFIX${option.displayName}"
          val created = ensureRecoveredLocalCalendar(resolver, subName, argb)
          if (created != null) {
            subCalendarIds[colorKey] = created.first
            fallbackCalendarsCreated++
          }
        }
      }

      val eventsUriForInsert =
        if (targetInfo != null && targetInfo.accountName.isNotBlank() && targetInfo.accountType.isNotBlank()) {
          asSyncAdapter(CalendarContract.Events.CONTENT_URI, targetInfo.accountName, targetInfo.accountType)
        } else {
          CalendarContract.Events.CONTENT_URI
        }
      val remindersUriForInsert =
        if (targetInfo != null && targetInfo.accountName.isNotBlank() && targetInfo.accountType.isNotBlank()) {
          asSyncAdapter(CalendarContract.Reminders.CONTENT_URI, targetInfo.accountName, targetInfo.accountType)
        } else {
          CalendarContract.Reminders.CONTENT_URI
        }

      // Preload existing events for exact + all-day UTC + nativeEventId matching
      val existingEvents =
        if (groupByColorFallback) HashMap()
        else loadExistingEvents(resolver, target.first)
      val existingByNativeId =
        if (groupByColorFallback) emptyMap()
        else existingEvents.values.associateBy { it.nativeId }
      val existingByDayTitle =
        if (groupByColorFallback) emptyMap()
        else existingEvents.values.associateBy { allDayTitleKey(it.title, it.startEpochMillis) }
      val subExistingEvents =
        if (groupByColorFallback) {
          subCalendarIds.values.distinct().associateWith { calId -> loadExistingEvents(resolver, calId) }
        } else {
          emptyMap()
        }

      var moved = 0
      var skipped = 0
      var colorsAttempted = 0
      var colorsUpdated = 0
      var colorsAlreadyMatched = 0
      var colorsMissingSource = 0
      var colorsFailedWrite = 0
      var failed = 0
      var processed = 0
      var useSyncAdapterForWrites = eventsUriForInsert != CalendarContract.Events.CONTENT_URI
      val chunks = buildSafeRecoveryChunks(resolvedColors)

      for ((chunkIdx, chunk) in chunks.withIndex()) {
        currentCoroutineContext().ensureActive()
        val toInsert = ArrayList<Triple<Long, EventEntity, ResolvedEventColor>>(chunk.size)
        val toUpdateColor = ArrayList<Pair<Long, ResolvedEventColor>>(chunk.size)
        for ((ev, colorSpec) in chunk) {
          val resolvedColorKey =
            colorSpec.colorArgb?.let { nearestEventColorKey(it) } ?: "graphite"
          val destCalendarId =
            if (groupByColorFallback) {
              subCalendarIds[resolvedColorKey] ?: target.first
            } else {
              target.first
            }
          val activeExistingMap =
            if (groupByColorFallback) subExistingEvents[destCalendarId] ?: existingEvents
            else existingEvents
          val key = eventDedupKey(ev.title, ev.startEpochMillis)
          val existing =
            activeExistingMap[key]
              ?: (if (!groupByColorFallback) ev.nativeEventId?.let { existingByNativeId[it] } else null)
              ?: (if (!groupByColorFallback && ev.isAllDay) existingByDayTitle[allDayTitleKey(ev.title, ev.startEpochMillis)] else null)

          if (existing != null) {
            val targetColorArgb = colorSpec.colorArgb
            if (targetColorArgb == null) {
              colorsMissingSource++
            } else {
              val desiredColorKey = chooseColorKey(colorSpec, targetPalette)
              val colorMatches =
                when {
                  desiredColorKey != null ->
                    existing.eventColorKey == desiredColorKey &&
                      sameRgb(existing.effectiveColor, targetColorArgb)
                  else -> sameRgb(existing.effectiveColor, targetColorArgb)
                }
              if ((forceReapplyColors || !colorMatches) && existing.nativeId > 0L) {
                toUpdateColor.add(existing.nativeId to colorSpec)
                colorsAttempted++
              } else {
                colorsAlreadyMatched++
              }
            }
            skipped++
            processed++
          } else {
            if (colorSpec.colorArgb == null) {
              colorsMissingSource++
            }
            // Reserve key so duplicates inside the same recovery run are skipped
            activeExistingMap[key] =
              ExistingNativeEvent(
                nativeId = -1L,
                title = ev.title,
                startEpochMillis = ev.startEpochMillis,
                eventColor = colorSpec.colorArgb,
                displayColor = colorSpec.colorArgb,
                eventColorKey = chooseColorKey(colorSpec, targetPalette),
              )
            toInsert.add(Triple(destCalendarId, ev, colorSpec))
          }
        }

        if (toUpdateColor.isNotEmpty()) {
          val updateOutcome =
            applyColorUpdatesBatch(
              resolver = resolver,
              targetInfo = targetInfo,
              useSyncAdapter = useSyncAdapterForWrites,
              toUpdateColor = toUpdateColor,
              targetPalette = targetPalette,
            )
          if (updateOutcome >= 0) {
            colorsUpdated += updateOutcome
            val zeroRowCount = (toUpdateColor.size - updateOutcome).coerceAtLeast(0)
            colorsFailedWrite += zeroRowCount
          } else if (useSyncAdapterForWrites) {
            // Fallback without CALLER_IS_SYNCADAPTER if vendor/account blocks it
            useSyncAdapterForWrites = false
            val retryOutcome =
              applyColorUpdatesBatch(
                resolver = resolver,
                targetInfo = targetInfo,
                useSyncAdapter = false,
                toUpdateColor = toUpdateColor,
                targetPalette = targetPalette,
              )
            if (retryOutcome > 0) {
              colorsUpdated += retryOutcome
              colorsFailedWrite += (toUpdateColor.size - retryOutcome).coerceAtLeast(0)
            } else {
              colorsFailedWrite += toUpdateColor.size
            }
          } else {
            colorsFailedWrite += toUpdateColor.size
          }
        }

        if (toInsert.isNotEmpty()) {
          val activeEventsUri =
            if (groupByColorFallback) {
              asSyncAdapter(
                CalendarContract.Events.CONTENT_URI,
                LOCAL_CALENDAR_ACCOUNT_NAME,
                CalendarContract.ACCOUNT_TYPE_LOCAL,
              )
            } else if (useSyncAdapterForWrites) {
              eventsUriForInsert
            } else {
              CalendarContract.Events.CONTENT_URI
            }
          val activeRemindersUri =
            if (groupByColorFallback) {
              asSyncAdapter(
                CalendarContract.Reminders.CONTENT_URI,
                LOCAL_CALENDAR_ACCOUNT_NAME,
                CalendarContract.ACCOUNT_TYPE_LOCAL,
              )
            } else if (useSyncAdapterForWrites) {
              remindersUriForInsert
            } else {
              CalendarContract.Reminders.CONTENT_URI
            }
          val opsWithReminders =
            buildBatchOps(
              eventsUri = activeEventsUri,
              remindersUri = activeRemindersUri,
              events = toInsert,
              targetPalette = targetPalette,
              includeReminders = true,
            )
          val hasReminders = opsWithReminders.size > toInsert.size
          var securityDenied = false
          var batchSucceeded =
            try {
              resolver.applyBatch(CalendarContract.AUTHORITY, opsWithReminders)
              moved += toInsert.size
              processed += toInsert.size
              true
            } catch (_: SecurityException) {
              securityDenied = true
              false
            } catch (_: Exception) {
              false
            }

          // If sync-adapter URI was rejected with SecurityException, retry once with standard URI
          if (securityDenied && useSyncAdapterForWrites) {
            useSyncAdapterForWrites = false
            securityDenied = false
            val plainOps =
              buildBatchOps(
                eventsUri = CalendarContract.Events.CONTENT_URI,
                remindersUri = CalendarContract.Reminders.CONTENT_URI,
                events = toInsert,
                targetPalette = targetPalette,
                includeReminders = true,
              )
            batchSucceeded =
              try {
                resolver.applyBatch(CalendarContract.AUTHORITY, plainOps)
                moved += toInsert.size
                processed += toInsert.size
                true
              } catch (_: SecurityException) {
                securityDenied = true
                false
              } catch (_: Exception) {
                false
              }
          }

          if (securityDenied) {
            onProgress(
              RecoveryProgressState(
                isRunning = false,
                isError = true,
                phase = "Permission denied by Calendar app",
                processed = processed,
                total = total,
                restoredCalendars = restoredCals,
                movedEvents = moved,
                skippedDuplicates = skipped,
                colorsUpdated = colorsUpdated,
                colorsAlreadyMatched = colorsAlreadyMatched,
                colorsMissingSource = colorsMissingSource,
                colorsFailedWrite = colorsFailedWrite,
                fallbackCalendarsCreated = fallbackCalendarsCreated,
                syncAdapterUsed = useSyncAdapterForWrites,
                failedEvents = failed + toInsert.size,
                targetCalendarName = target.second,
                errorMessage =
                  "Android denied write access to \"${target.second}\". Try selecting a different calendar.",
              )
            )
            return MoveBackResult(
              restoredCalendars = restoredCals,
              movedEvents = moved,
              skippedDuplicates = skipped,
              colorsUpdated = colorsUpdated,
              colorsAttempted = colorsAttempted,
              colorsAlreadyMatched = colorsAlreadyMatched,
              colorsMissingSource = colorsMissingSource,
              colorsFailedWrite = colorsFailedWrite,
              syncAdapterUsed = useSyncAdapterForWrites,
              fallbackCalendarsCreated = fallbackCalendarsCreated,
              failedEvents = failed + toInsert.size,
              targetCalendarName = target.second,
            )
          }

          // Retry batch WITHOUT reminders if reminder insertion caused the batch to roll back
          if (!batchSucceeded && hasReminders) {
            val activeUriRetry =
              if (useSyncAdapterForWrites) activeEventsUri else CalendarContract.Events.CONTENT_URI
            val opsNoReminders =
              buildBatchOps(
                eventsUri = activeUriRetry,
                remindersUri = CalendarContract.Reminders.CONTENT_URI,
                events = toInsert,
                targetPalette = targetPalette,
                includeReminders = false,
              )
            batchSucceeded =
              try {
                resolver.applyBatch(CalendarContract.AUTHORITY, opsNoReminders)
                moved += toInsert.size
                processed += toInsert.size
                true
              } catch (_: Exception) {
                false
              }
          }

          if (!batchSucceeded) {
            for ((idx, triple) in toInsert.withIndex()) {
              currentCoroutineContext().ensureActive()
              val insertedOk =
                insertRecoveredEventSingle(
                  resolver = resolver,
                  eventsUri = activeEventsUri,
                  remindersUri = activeRemindersUri,
                  nativeCalendarId = triple.first,
                  ev = triple.second,
                  colorSpec = triple.third,
                  targetPalette = targetPalette,
                )
              if (insertedOk) moved++ else failed++
              processed++
              if (idx % 5 == 4) {
                onProgress(
                  RecoveryProgressState(
                    isRunning = true,
                    phase = "Copying batch ${chunkIdx + 1} / ${chunks.size} to ${target.second}…",
                    processed = processed,
                    total = total,
                    restoredCalendars = restoredCals,
                    movedEvents = moved,
                    skippedDuplicates = skipped,
                    colorsUpdated = colorsUpdated,
                    colorsAlreadyMatched = colorsAlreadyMatched,
                    colorsMissingSource = colorsMissingSource,
                    colorsFailedWrite = colorsFailedWrite,
                    fallbackCalendarsCreated = fallbackCalendarsCreated,
                    syncAdapterUsed = useSyncAdapterForWrites,
                    failedEvents = failed,
                    targetCalendarName = target.second,
                  )
                )
                yield()
              }
            }
          }
        }

        onProgress(
          RecoveryProgressState(
            isRunning = true,
            phase = "Copying batch ${chunkIdx + 1} / ${chunks.size} to ${target.second}…",
            processed = processed,
            total = total,
            restoredCalendars = restoredCals,
            movedEvents = moved,
            skippedDuplicates = skipped,
            colorsUpdated = colorsUpdated,
            colorsAlreadyMatched = colorsAlreadyMatched,
            colorsMissingSource = colorsMissingSource,
            colorsFailedWrite = colorsFailedWrite,
            fallbackCalendarsCreated = fallbackCalendarsCreated,
            syncAdapterUsed = useSyncAdapterForWrites,
            failedEvents = failed,
            targetCalendarName = target.second,
          )
        )
        yield()
      }

      onProgress(
        RecoveryProgressState(
          isRunning = false,
          isFinished = true,
          phase = "Recovery complete",
          processed = processed,
          total = total,
          restoredCalendars = restoredCals,
          movedEvents = moved,
          skippedDuplicates = skipped,
          colorsUpdated = colorsUpdated,
          colorsAlreadyMatched = colorsAlreadyMatched,
          colorsMissingSource = colorsMissingSource,
          colorsFailedWrite = colorsFailedWrite,
          fallbackCalendarsCreated = fallbackCalendarsCreated,
          syncAdapterUsed = useSyncAdapterForWrites,
          failedEvents = failed,
          targetCalendarName = target.second,
        )
      )

      return MoveBackResult(
        restoredCalendars = restoredCals,
        movedEvents = moved,
        skippedDuplicates = skipped,
        colorsUpdated = colorsUpdated,
        colorsAttempted = colorsAttempted,
        colorsAlreadyMatched = colorsAlreadyMatched,
        colorsMissingSource = colorsMissingSource,
        colorsFailedWrite = colorsFailedWrite,
        syncAdapterUsed = useSyncAdapterForWrites,
        fallbackCalendarsCreated = fallbackCalendarsCreated,
        failedEvents = failed,
        targetCalendarName = target.second,
      )
    } finally {
      observerSuppressCount.decrementAndGet()
    }
  }

  private data class TargetCalendarAccountInfo(
    val nativeId: Long,
    val accountName: String,
    val accountType: String,
    val calendarColor: Int?,
  )

  private data class NativeEventColorInfo(
    val explicitColor: Int?,
    val displayColor: Int?,
    val colorKey: String?,
  )

  private data class ResolvedEventColor(
    val colorArgb: Int?,
    val exactColorKey: String?,
  )

  private data class ExistingNativeEvent(
    val nativeId: Long,
    val title: String,
    val startEpochMillis: Long,
    val eventColor: Int?,
    val displayColor: Int?,
    val eventColorKey: String?,
  ) {
    val effectiveColor: Int?
      get() =
        when {
          eventColor != null && eventColor != 0 -> eventColor or (0xFF shl 24)
          displayColor != null && displayColor != 0 -> displayColor or (0xFF shl 24)
          else -> null
        }
  }

  private fun isPaletteWritableAccountType(accountType: String): Boolean {
    val lower = accountType.lowercase()
    return accountType == CalendarContract.ACCOUNT_TYPE_LOCAL ||
      lower == "local" ||
      lower == "com.samsung.android.calendar" ||
      lower.contains("phone")
  }

  private fun buildSafeRecoveryChunks(
    events: List<Pair<EventEntity, ResolvedEventColor>>
  ): List<List<Pair<EventEntity, ResolvedEventColor>>> {
    val chunks = mutableListOf<List<Pair<EventEntity, ResolvedEventColor>>>()
    var current = ArrayList<Pair<EventEntity, ResolvedEventColor>>(RECOVERY_BATCH_SIZE)
    var currentBytesEstimate = 0
    for (pair in events) {
      val ev = pair.first
      val est = ev.title.length + ev.description.length + ev.location.length + 256
      if (current.isNotEmpty() && (current.size >= RECOVERY_BATCH_SIZE || currentBytesEstimate + est > RECOVERY_BATCH_MAX_CHARS)) {
        chunks.add(current)
        current = ArrayList(RECOVERY_BATCH_SIZE)
        currentBytesEstimate = 0
      }
      current.add(pair)
      currentBytesEstimate += est
    }
    if (current.isNotEmpty()) chunks.add(current)
    return chunks
  }

  private fun applyColorUpdatesBatch(
    resolver: ContentResolver,
    targetInfo: TargetCalendarAccountInfo?,
    useSyncAdapter: Boolean,
    toUpdateColor: List<Pair<Long, ResolvedEventColor>>,
    targetPalette: List<Pair<String, Int>>,
  ): Int {
    val colorOps = ArrayList<ContentProviderOperation>(toUpdateColor.size)
    val opTargets = ArrayList<Pair<Long, ResolvedEventColor>>(toUpdateColor.size)
    for ((nativeId, colorSpec) in toUpdateColor) {
      val colorValues = ContentValues()
      applyColorValues(colorValues, colorSpec, targetPalette)
      if (colorValues.size() > 0) {
        val baseUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, nativeId)
        val uri =
          if (useSyncAdapter && targetInfo != null && targetInfo.accountName.isNotBlank() && targetInfo.accountType.isNotBlank()) {
            asSyncAdapter(baseUri, targetInfo.accountName, targetInfo.accountType)
          } else {
            baseUri
          }
        colorOps.add(
          ContentProviderOperation.newUpdate(uri)
            .withValues(colorValues)
            .build()
        )
        opTargets.add(nativeId to colorSpec)
      }
    }
    if (colorOps.isEmpty()) return 0
    try {
      val results = resolver.applyBatch(CalendarContract.AUTHORITY, colorOps)
      var realUpdated = 0
      val needsDirectArgbRetry = ArrayList<Pair<Long, ResolvedEventColor>>()
      for (i in results.indices) {
        val count = results[i].count ?: 0
        if (count > 0) {
          realUpdated++
        } else if (opTargets[i].second.colorArgb != null) {
          needsDirectArgbRetry.add(opTargets[i])
        }
      }
      // If EVENT_COLOR_KEY update returned 0 rows on Samsung/vendor provider, try direct EVENT_COLOR ARGB
      for ((nativeId, colorSpec) in needsDirectArgbRetry) {
        val argb = colorSpec.colorArgb ?: continue
        val directValues = ContentValues().apply {
          put(CalendarContract.Events.EVENT_COLOR, argb or (0xFF shl 24))
        }
        val baseUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, nativeId)
        val uri =
          if (useSyncAdapter && targetInfo != null && targetInfo.accountName.isNotBlank() && targetInfo.accountType.isNotBlank()) {
            asSyncAdapter(baseUri, targetInfo.accountName, targetInfo.accountType)
          } else {
            baseUri
          }
        val updated = runCatching { resolver.update(uri, directValues, null, null) }.getOrDefault(0)
        if (updated > 0) realUpdated++
      }
      return realUpdated
    } catch (_: SecurityException) {
      return -1
    } catch (_: Exception) {
      var updatedCount = 0
      for ((nativeId, colorSpec) in toUpdateColor) {
        val colorValues = ContentValues()
        applyColorValues(colorValues, colorSpec, targetPalette)
        if (colorValues.size() == 0) continue
        val baseUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, nativeId)
        val uri =
          if (useSyncAdapter && targetInfo != null && targetInfo.accountName.isNotBlank() && targetInfo.accountType.isNotBlank()) {
            asSyncAdapter(baseUri, targetInfo.accountName, targetInfo.accountType)
          } else {
            baseUri
          }
        val updated =
          runCatching { resolver.update(uri, colorValues, null, null) }.getOrDefault(0)
        if (updated > 0) {
          updatedCount++
        } else {
          val argb = colorSpec.colorArgb
          if (argb != null && colorValues.containsKey(CalendarContract.Events.EVENT_COLOR_KEY)) {
            val directValues = ContentValues().apply {
              put(CalendarContract.Events.EVENT_COLOR, argb or (0xFF shl 24))
            }
            val directUpdated =
              runCatching { resolver.update(uri, directValues, null, null) }.getOrDefault(0)
            if (directUpdated > 0) updatedCount++
          }
        }
      }
      return updatedCount
    }
  }

  private fun buildBatchOps(
    eventsUri: Uri,
    remindersUri: Uri,
    events: List<Triple<Long, EventEntity, ResolvedEventColor>>,
    targetPalette: List<Pair<String, Int>>,
    includeReminders: Boolean,
  ): ArrayList<ContentProviderOperation> {
    val ops = ArrayList<ContentProviderOperation>(events.size * if (includeReminders) 2 else 1)
    for ((nativeCalendarId, ev, colorSpec) in events) {
      val values = buildRecoverEventValues(nativeCalendarId, ev, colorSpec, targetPalette)
      val eventOpIndex = ops.size
      ops.add(
        ContentProviderOperation.newInsert(eventsUri)
          .withValues(values)
          .build()
      )
      if (includeReminders && ev.reminderMinutes > 0) {
        ops.add(
          ContentProviderOperation.newInsert(remindersUri)
            .withValueBackReference(CalendarContract.Reminders.EVENT_ID, eventOpIndex)
            .withValue(CalendarContract.Reminders.MINUTES, ev.reminderMinutes)
            .withValue(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            .build()
        )
      }
    }
    return ops
  }

  private fun eventDedupKey(title: String, startEpochMillis: Long): String =
    "$startEpochMillis\u0000${title.trim()}"

  private fun allDayTitleKey(title: String, startEpochMillis: Long): String {
    val utcDay = startEpochMillis / 86_400_000L
    return "ad\u0000$utcDay\u0000${title.trim()}"
  }

  private fun loadTargetCalendarAccountInfo(
    resolver: ContentResolver,
    nativeCalendarId: Long,
  ): TargetCalendarAccountInfo? {
    return try {
      resolver
        .query(
          ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, nativeCalendarId),
          arrayOf(
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.CALENDAR_COLOR,
          ),
          null,
          null,
          null,
        )
        ?.use { c ->
          if (c.moveToFirst()) {
            val rawColor = if (c.isNull(2)) 0 else c.getInt(2)
            TargetCalendarAccountInfo(
              nativeId = nativeCalendarId,
              accountName = c.getString(0).orEmpty(),
              accountType = c.getString(1).orEmpty(),
              calendarColor = if (rawColor != 0) rawColor or (0xFF shl 24) else null,
            )
          } else null
        }
    } catch (_: Exception) {
      null
    }
  }

  private fun loadExistingEvents(
    resolver: ContentResolver,
    nativeCalendarId: Long,
  ): HashMap<String, ExistingNativeEvent> {
    val map = HashMap<String, ExistingNativeEvent>()
    val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DELETED} = 0"
    try {
      resolver
        .query(
          CalendarContract.Events.CONTENT_URI,
          arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.EVENT_COLOR,
            CalendarContract.Events.DISPLAY_COLOR,
            CalendarContract.Events.EVENT_COLOR_KEY,
          ),
          selection,
          arrayOf(nativeCalendarId.toString()),
          null,
        )
        ?.use { c ->
          while (c.moveToNext()) {
            val id = c.getLong(0)
            val t = c.getString(1).orEmpty()
            val s = c.getLong(2)
            val color = if (c.isNull(3)) null else c.getInt(3)
            val displayColor = if (c.isNull(4)) null else c.getInt(4)
            val colorKey = if (c.isNull(5)) null else c.getString(5)
            map[eventDedupKey(t, s)] = ExistingNativeEvent(id, t, s, color, displayColor, colorKey)
          }
        }
    } catch (_: Exception) {
      // If preload fails, proceed safely without blocking recovery
    }
    return map
  }

  private fun loadNativeCalendarColors(resolver: ContentResolver): Map<Long, Int> {
    val map = HashMap<Long, Int>()
    try {
      resolver
        .query(
          CalendarContract.Calendars.CONTENT_URI,
          arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_COLOR),
          null,
          null,
          null,
        )
        ?.use { c ->
          while (c.moveToNext()) {
            if (!c.isNull(1)) {
              val col = c.getInt(1)
              if (col != 0) map[c.getLong(0)] = col or (0xFF shl 24)
            }
          }
        }
    } catch (_: Exception) {
      // Ignore; fallback to stored colorKey
    }
    return map
  }

  private fun loadNativeEventColors(resolver: ContentResolver): Map<Long, NativeEventColorInfo> {
    val map = HashMap<Long, NativeEventColorInfo>()
    val selection = "${CalendarContract.Events.DELETED} = 0"
    val knownCols =
      setOf(
        CalendarContract.Events.EVENT_COLOR.lowercase(),
        CalendarContract.Events.DISPLAY_COLOR.lowercase(),
        CalendarContract.Events.EVENT_COLOR_KEY.lowercase(),
        CalendarContract.Calendars.CALENDAR_COLOR.lowercase(),
        "calendar_color_key",
      )
    try {
      resolver
        .query(CalendarContract.Events.CONTENT_URI, null, selection, null, null)
        ?.use { c ->
          val idxId = c.getColumnIndex(CalendarContract.Events._ID)
          val idxEvColor = c.getColumnIndex(CalendarContract.Events.EVENT_COLOR)
          val idxDispColor = c.getColumnIndex(CalendarContract.Events.DISPLAY_COLOR)
          val idxColorKey = c.getColumnIndex(CalendarContract.Events.EVENT_COLOR_KEY)
          val vendorIndices =
            c.columnNames.orEmpty()
              .filter { name ->
                val lower = name.lowercase()
                lower !in knownCols &&
                  (lower.contains("color") || lower.contains("palette") || lower.contains("colour"))
              }
              .mapNotNull { name -> c.getColumnIndex(name).takeIf { it >= 0 } }
          while (c.moveToNext()) {
            if (idxId < 0) continue
            val eventColor = if (idxEvColor >= 0 && !c.isNull(idxEvColor)) c.getInt(idxEvColor) else 0
            val displayColor = if (idxDispColor >= 0 && !c.isNull(idxDispColor)) c.getInt(idxDispColor) else 0
            val colorKey =
              if (idxColorKey >= 0 && !c.isNull(idxColorKey)) c.getString(idxColorKey)?.takeIf { it.isNotBlank() }
              else null
            var vendorColor = 0
            if (eventColor == 0) {
              for (vi in vendorIndices) {
                if (!c.isNull(vi)) {
                  val candidate = runCatching { c.getInt(vi) }.getOrDefault(0)
                  if (candidate != 0) {
                    vendorColor = candidate
                    break
                  }
                }
              }
            }
            val effectiveExplicit = if (eventColor != 0) eventColor else vendorColor
            if (effectiveExplicit != 0 || displayColor != 0 || colorKey != null) {
              map[c.getLong(idxId)] =
                NativeEventColorInfo(
                  explicitColor = if (effectiveExplicit != 0) effectiveExplicit or (0xFF shl 24) else null,
                  displayColor = if (displayColor != 0) displayColor or (0xFF shl 24) else null,
                  colorKey = colorKey,
                )
            }
          }
        }
    } catch (_: Exception) {
      // Fallback to calendar color / stored colorKey
    }
    return map
  }

  private fun ensureLocalEventColors(
    resolver: ContentResolver,
    targetInfo: TargetCalendarAccountInfo,
    desiredColors: List<Int>,
  ): List<Pair<String, Int>> {
    val existing = loadTargetAccountEventColorPalette(resolver, targetInfo.nativeId).toMutableList()
    if (desiredColors.isEmpty()) return existing
    val existingByRgb = existing.associate { (it.second and 0x00FFFFFF) to it.first }.toMutableMap()
    val colorsSyncUri =
      asSyncAdapter(CalendarContract.Colors.CONTENT_URI, targetInfo.accountName, targetInfo.accountType)
    val ops = ArrayList<ContentProviderOperation>()
    for (raw in desiredColors) {
      val opaque = raw or (0xFF shl 24)
      val rgb = opaque and 0x00FFFFFF
      if (rgb in existingByRgb) continue
      val key = "chrono_%06x".format(rgb)
      val values =
        ContentValues().apply {
          put(CalendarContract.Colors.ACCOUNT_NAME, targetInfo.accountName)
          put(CalendarContract.Colors.ACCOUNT_TYPE, targetInfo.accountType)
          put(CalendarContract.Colors.COLOR_TYPE, CalendarContract.Colors.TYPE_EVENT)
          put(CalendarContract.Colors.COLOR_KEY, key)
          put(CalendarContract.Colors.COLOR, opaque)
        }
      ops.add(ContentProviderOperation.newInsert(colorsSyncUri).withValues(values).build())
      existingByRgb[rgb] = key
      existing += key to opaque
    }
    if (ops.isNotEmpty()) {
      val inserted =
        try {
          resolver.applyBatch(CalendarContract.AUTHORITY, ops)
          true
        } catch (_: Exception) {
          false
        }
      if (!inserted) {
        // Fallback to returning whatever palette already existed so EVENT_COLOR is used directly
        return loadTargetAccountEventColorPalette(resolver, targetInfo.nativeId)
      }
    }
    return existing
  }

  private fun loadTargetAccountEventColorPalette(
    resolver: ContentResolver,
    nativeCalendarId: Long,
  ): List<Pair<String, Int>> {
    val targetInfo = loadTargetCalendarAccountInfo(resolver, nativeCalendarId) ?: return emptyList()
    if (targetInfo.accountName.isBlank() || targetInfo.accountType.isBlank()) return emptyList()
    val palette = mutableListOf<Pair<String, Int>>()
    try {
      val selection =
        "${CalendarContract.Colors.ACCOUNT_NAME} = ? AND ${CalendarContract.Colors.ACCOUNT_TYPE} = ? AND ${CalendarContract.Colors.COLOR_TYPE} = ?"
      resolver
        .query(
          CalendarContract.Colors.CONTENT_URI,
          arrayOf(CalendarContract.Colors.COLOR_KEY, CalendarContract.Colors.COLOR),
          selection,
          arrayOf(
            targetInfo.accountName,
            targetInfo.accountType,
            CalendarContract.Colors.TYPE_EVENT.toString(),
          ),
          null,
        )
        ?.use { c ->
          while (c.moveToNext()) {
            val key = c.getString(0).orEmpty()
            if (key.isNotBlank() && !c.isNull(1)) {
              palette += key to (c.getInt(1) or (0xFF shl 24))
            }
          }
        }
    } catch (_: Exception) {
      return emptyList()
    }
    return palette
  }

  private fun parseNativeEventIdFromEntityId(entityId: String): Long? {
    if (!entityId.startsWith("dev_ev_")) return null
    return entityId.substringAfterLast('_').toLongOrNull()
  }

  private fun resolveRecoveredColor(
    ev: EventEntity,
    sourceCal: CalendarEntity?,
    nativeEventColors: Map<Long, NativeEventColorInfo>,
    nativeCalendarColors: Map<Long, Int>,
  ): ResolvedEventColor {
    val origNativeId = ev.nativeEventId ?: parseNativeEventIdFromEntityId(ev.id)
    val origInfo = origNativeId?.let { nativeEventColors[it] }
    // 1. Exact original per-event EVENT_COLOR (preserves custom Samsung per-entry colors verbatim!)
    origInfo?.explicitColor?.let {
      return ResolvedEventColor(colorArgb = it, exactColorKey = origInfo.colorKey)
    }
    // 2. Exact original DISPLAY_COLOR if present
    origInfo?.displayColor?.let {
      return ResolvedEventColor(colorArgb = it, exactColorKey = origInfo.colorKey)
    }
    // 3. Exact original source calendar CALENDAR_COLOR
    sourceCal?.nativeCalendarId?.let { nativeCalendarColors[it] }?.let {
      return ResolvedEventColor(colorArgb = it, exactColorKey = null)
    }
    // 4. Stored non-default event colorKey
    if (ev.colorKey.isNotBlank() && !ev.colorKey.equals("graphite", ignoreCase = true)) {
      return ResolvedEventColor(
        colorArgb = EventColorOption.fromKey(ev.colorKey).accent.toArgb() or (0xFF shl 24),
        exactColorKey = null,
      )
    }
    // 5. Stored non-default source calendar colorKey
    val calKey = sourceCal?.colorKey
    if (!calKey.isNullOrBlank() && !calKey.equals("graphite", ignoreCase = true)) {
      return ResolvedEventColor(
        colorArgb = EventColorOption.fromKey(calKey).accent.toArgb() or (0xFF shl 24),
        exactColorKey = null,
      )
    }
    return ResolvedEventColor(colorArgb = null, exactColorKey = origInfo?.colorKey)
  }

  private fun chooseColorKey(
    colorSpec: ResolvedEventColor,
    targetPalette: List<Pair<String, Int>>,
  ): String? {
    if (targetPalette.isEmpty()) return null
    val exact = colorSpec.exactColorKey
    if (!exact.isNullOrBlank() && targetPalette.any { it.first == exact }) {
      return exact
    }
    val argb = colorSpec.colorArgb ?: return null
    val opaque = argb or (0xFF shl 24)
    return targetPalette.minByOrNull { rgbDistanceSq(opaque, it.second) }?.first
  }

  private fun applyColorValues(
    values: ContentValues,
    colorSpec: ResolvedEventColor,
    targetPalette: List<Pair<String, Int>>,
  ) {
    // Android & Samsung CalendarProvider reject setting both EVENT_COLOR and EVENT_COLOR_KEY together
    val key = chooseColorKey(colorSpec, targetPalette)
    if (!key.isNullOrBlank()) {
      values.put(CalendarContract.Events.EVENT_COLOR_KEY, key)
      return
    }
    val colorArgb = colorSpec.colorArgb ?: return
    values.put(CalendarContract.Events.EVENT_COLOR, colorArgb or (0xFF shl 24))
  }

  private fun sameRgb(a: Int?, b: Int?): Boolean {
    if (a == null || b == null) return false
    return (a and 0x00FFFFFF) == (b and 0x00FFFFFF)
  }

  private fun rgbDistanceSq(a: Int, b: Int): Int {
    val dr = ((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)
    val dg = ((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)
    val db = (a and 0xFF) - (b and 0xFF)
    return dr * dr + dg * dg + db * db
  }

  private fun nearestEventColorKey(argb: Int): String {
    val opaque = argb or (0xFF shl 24)
    return EventColorOption.entries
      .minByOrNull { rgbDistanceSq(opaque, it.accent.toArgb()) }
      ?.key ?: "peacock"
  }

  private fun buildRecoverEventValues(
    nativeCalendarId: Long,
    ev: EventEntity,
    colorSpec: ResolvedEventColor,
    targetPalette: List<Pair<String, Int>>,
  ): ContentValues {
    val safeStart = ev.startEpochMillis
    val safeEnd =
      if (ev.endEpochMillis > safeStart) ev.endEpochMillis
      else safeStart + if (ev.isAllDay) 86_400_000L else 3_600_000L
    val tzId =
      if (ev.isAllDay) {
        "UTC"
      } else {
        val candidate = ev.timeZoneId.ifBlank { TimeZone.getDefault().id }
        TimeZone.getTimeZone(candidate).id.ifBlank { TimeZone.getDefault().id }
      }
    val rrule =
      ev.rrule.ifBlank {
        when (ev.resolvedRecurrence()) {
          RecurrenceRule.DAILY -> "FREQ=DAILY"
          RecurrenceRule.WEEKLY -> "FREQ=WEEKLY"
          RecurrenceRule.MONTHLY -> "FREQ=MONTHLY"
          RecurrenceRule.YEARLY -> "FREQ=YEARLY"
          RecurrenceRule.NONE -> null
        }
      }
    return ContentValues().apply {
      put(CalendarContract.Events.CALENDAR_ID, nativeCalendarId)
      put(CalendarContract.Events.TITLE, ev.title)
      put(CalendarContract.Events.DESCRIPTION, ev.description)
      put(CalendarContract.Events.EVENT_LOCATION, ev.location)
      put(CalendarContract.Events.DTSTART, safeStart)
      put(CalendarContract.Events.ALL_DAY, if (ev.isAllDay) 1 else 0)
      put(CalendarContract.Events.EVENT_TIMEZONE, tzId)
      applyColorValues(this, colorSpec, targetPalette)
      if (!rrule.isNullOrBlank()) {
        // Android CalendarProvider requires DURATION instead of DTEND for recurring events
        val durationMillis = (safeEnd - safeStart).coerceAtLeast(60_000L)
        val durationStr =
          if (ev.isAllDay) {
            val days = ((durationMillis + 86_399_999L) / 86_400_000L).coerceAtLeast(1L)
            "P${days}D"
          } else {
            val seconds = (durationMillis / 1000L).coerceAtLeast(60L)
            "PT${seconds}S"
          }
        put(CalendarContract.Events.DURATION, durationStr)
        put(CalendarContract.Events.RRULE, rrule)
      } else {
        put(CalendarContract.Events.DTEND, safeEnd)
      }
    }
  }

  private fun insertRecoveredEventSingle(
    resolver: ContentResolver,
    eventsUri: Uri,
    remindersUri: Uri,
    nativeCalendarId: Long,
    ev: EventEntity,
    colorSpec: ResolvedEventColor,
    targetPalette: List<Pair<String, Int>>,
  ): Boolean {
    return try {
      val values = buildRecoverEventValues(nativeCalendarId, ev, colorSpec, targetPalette)
      val insertedId =
        resolver.insert(eventsUri, values)?.lastPathSegment?.toLongOrNull()
          ?: return false
      if (ev.reminderMinutes > 0) {
        val remValues =
          ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, insertedId)
            put(CalendarContract.Reminders.MINUTES, ev.reminderMinutes)
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
          }
        runCatching { resolver.insert(remindersUri, remValues) }
      }
      true
    } catch (_: Exception) {
      false
    }
  }

  suspend fun reconcile(
    account: AccountProfile,
    dao: CalendarDao,
    allAccounts: List<AccountProfile> = listOf(account),
  ): NativeSyncResult {
    if (!hasCalendarPermissions()) return NativeSyncResult()
    if (!reconcileMutex.tryLock()) return NativeSyncResult()
    observerSuppressCount.incrementAndGet()
    try {
      val resolver = context.contentResolver
      val accountName = chronoAccountManager.accountNameFor(account, allAccounts)
      // Ensure the owning Android Account exists in Device Account Manager before writing calendars
      chronoAccountManager.ensureAccount(
        account = account,
        allAccounts = allAccounts,
        autoSyncWithSystem = account.autoSyncEnabled,
      )
      var pushed = 0
      var imported = 0
      var restored = 0

      // 0. Always repair any previously hijacked device calendars first
      restored = restoreHijackedDeviceCalendars(account, dao)

      val localCalendars = dao.getCalendarsSnapshot(account.id)
      // Strictly exclude read-only imported device calendars from outbound writes
      val chronoCalendars = localCalendars.filter { !it.isImportedDeviceCalendar() }
      val calendarMap = mutableMapOf<String, Long>()

      // 1. Ensure each genuine ChronoSelf calendar exists in Android's CalendarContract.Calendars
      for (cal in chronoCalendars) {
        currentCoroutineContext().ensureActive()
        val nativeId =
          ensureNativeCalendar(
            resolver = resolver,
            accountName = accountName,
            calendar = cal,
          )
        if (nativeId != null) {
          calendarMap[cal.id] = nativeId
          if (cal.nativeCalendarId != nativeId) {
            dao.upsertCalendar(cal.copy(nativeCalendarId = nativeId))
          }
        }
      }

      // 2. Push ONLY ChronoSelf-owned events into ChronoSelf-owned native calendars
      val localEvents = dao.getEventsSnapshot(account.id)
      val eventsToUpdateNativeId = mutableListOf<EventEntity>()
      for (ev in localEvents) {
        currentCoroutineContext().ensureActive()
        val nativeCalId = calendarMap[ev.calendarId] ?: continue
        val updatedNativeId =
          upsertNativeEvent(
            resolver = resolver,
            accountName = accountName,
            nativeCalendarId = nativeCalId,
            event = ev,
          )
        if (updatedNativeId != null && updatedNativeId != ev.nativeEventId) {
          eventsToUpdateNativeId += ev.copy(nativeEventId = updatedNativeId)
          pushed++
        }
      }
      if (eventsToUpdateNativeId.isNotEmpty()) {
        dao.upsertEvents(eventsToUpdateNativeId)
      }

      // 3. Pull events created or modified externally inside ChronoSelf-owned native calendars
      for (cal in chronoCalendars) {
        currentCoroutineContext().ensureActive()
        val nativeCalId = calendarMap[cal.id] ?: continue
        if (!cal.canEdit) continue
        imported +=
          importEventsFromNativeCalendar(
            resolver = resolver,
            accountId = account.id,
            chronoCalendarId = cal.id,
            nativeCalendarId = nativeCalId,
            defaultColorKey = cal.colorKey,
            isExternalDevice = false,
            dao = dao,
          )
      }

      // 4. Read-only mirror of external device calendars (never written back to CalendarContract)
      imported += importExternalDeviceCalendars(resolver, account.id, dao)

      return NativeSyncResult(
        pushedToNative = pushed,
        importedFromNative = imported,
        restoredDeviceCalendars = restored,
      )
    } finally {
      observerSuppressCount.decrementAndGet()
      reconcileMutex.unlock()
    }
  }

  private fun ensureNativeCalendar(
    resolver: ContentResolver,
    accountName: String,
    calendar: CalendarEntity,
  ): Long? {
    // Safety guard: never claim or modify imported device calendars
    if (calendar.isImportedDeviceCalendar()) return null

    // Only reuse calendar.nativeCalendarId if it is provably owned by ChronoSelf (not a user device/Google calendar)
    val existingId =
      calendar.nativeCalendarId?.takeIf { isOwnedChronoNativeCalendar(resolver, it) }
        ?: findNativeCalendarBySyncId(resolver, accountName, calendar.id)

    val colorInt = EventColorOption.fromKey(calendar.colorKey).accent.toArgb()
    val values =
      ContentValues().apply {
        put(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
        put(CalendarContract.Calendars.ACCOUNT_TYPE, CHRONO_ACCOUNT_TYPE)
        put(CalendarContract.Calendars._SYNC_ID, calendar.id)
        put(CalendarContract.Calendars.NAME, calendar.name)
        put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "${calendar.name} (ChronoSelf)")
        put(CalendarContract.Calendars.CALENDAR_COLOR, colorInt)
        put(
          CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
          if (calendar.canEdit) CalendarContract.Calendars.CAL_ACCESS_OWNER
          else CalendarContract.Calendars.CAL_ACCESS_READ,
        )
        put(CalendarContract.Calendars.OWNER_ACCOUNT, accountName)
        put(CalendarContract.Calendars.SYNC_EVENTS, 1)
        put(CalendarContract.Calendars.VISIBLE, if (calendar.isVisible) 1 else 0)
        put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
      }

    return if (existingId != null) {
      val updateUri =
        asSyncAdapter(
          ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, existingId),
          accountName,
          CHRONO_ACCOUNT_TYPE,
        )
      resolver.update(updateUri, values, null, null)
      existingId
    } else {
      val insertUri = asSyncAdapter(CalendarContract.Calendars.CONTENT_URI, accountName, CHRONO_ACCOUNT_TYPE)
      resolver.insert(insertUri, values)?.lastPathSegment?.toLongOrNull()
    }
  }

  private fun isOwnedChronoNativeCalendar(resolver: ContentResolver, nativeId: Long): Boolean {
    val uri = ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, nativeId)
    resolver
      .query(
        uri,
        arrayOf(
          CalendarContract.Calendars._ID,
          CalendarContract.Calendars.ACCOUNT_TYPE,
          CalendarContract.Calendars._SYNC_ID,
          CalendarContract.Calendars.DELETED,
        ),
        null,
        null,
        null,
      )
      ?.use { c ->
        if (c.moveToFirst()) {
          val accountType = c.getString(1).orEmpty()
          val syncId = c.getString(2).orEmpty()
          val deleted = c.getInt(3)
          return deleted == 0 && accountType == CHRONO_ACCOUNT_TYPE && !syncId.startsWith("device_")
        }
      }
    return false
  }

  private fun findNativeCalendarBySyncId(
    resolver: ContentResolver,
    accountName: String,
    syncId: String,
  ): Long? {
    val selection =
      "${CalendarContract.Calendars.ACCOUNT_NAME} = ? AND ${CalendarContract.Calendars.ACCOUNT_TYPE} = ? AND ${CalendarContract.Calendars._SYNC_ID} = ? AND ${CalendarContract.Calendars.DELETED} = 0"
    resolver
      .query(
        CalendarContract.Calendars.CONTENT_URI,
        arrayOf(CalendarContract.Calendars._ID),
        selection,
        arrayOf(accountName, CHRONO_ACCOUNT_TYPE, syncId),
        null,
      )
      ?.use { c -> if (c.moveToFirst()) return c.getLong(0) }
    return null
  }

  private fun upsertNativeEvent(
    resolver: ContentResolver,
    accountName: String,
    nativeCalendarId: Long,
    event: EventEntity,
  ): Long? {
    // Only update if the native event actually lives inside our ChronoSelf-owned nativeCalendarId
    val existingId =
      event.nativeEventId?.takeIf { isOwnedChronoNativeEvent(resolver, it, nativeCalendarId) }
    val values =
      ContentValues().apply {
        put(CalendarContract.Events.CALENDAR_ID, nativeCalendarId)
        put(CalendarContract.Events.TITLE, event.title)
        put(CalendarContract.Events.DESCRIPTION, event.description)
        put(CalendarContract.Events.EVENT_LOCATION, event.location)
        put(CalendarContract.Events.DTSTART, event.startEpochMillis)
        put(CalendarContract.Events.DTEND, event.endEpochMillis)
        put(CalendarContract.Events.ALL_DAY, if (event.isAllDay) 1 else 0)
        put(CalendarContract.Events.EVENT_TIMEZONE, event.timeZoneId.ifBlank { TimeZone.getDefault().id })
        put(CalendarContract.Events._SYNC_ID, event.id)
        val rrule =
          event.rrule.ifBlank {
            when (event.resolvedRecurrence()) {
              RecurrenceRule.DAILY -> "FREQ=DAILY"
              RecurrenceRule.WEEKLY -> "FREQ=WEEKLY"
              RecurrenceRule.MONTHLY -> "FREQ=MONTHLY"
              RecurrenceRule.YEARLY -> "FREQ=YEARLY"
              RecurrenceRule.NONE -> null
            }
          }
        if (rrule != null) put(CalendarContract.Events.RRULE, rrule)
        else putNull(CalendarContract.Events.RRULE)
      }

    return if (existingId != null) {
      val uri =
        asSyncAdapter(
          ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, existingId),
          accountName,
          CHRONO_ACCOUNT_TYPE,
        )
      resolver.update(uri, values, null, null)
      existingId
    } else {
      val insertUri = asSyncAdapter(CalendarContract.Events.CONTENT_URI, accountName, CHRONO_ACCOUNT_TYPE)
      val insertedId = resolver.insert(insertUri, values)?.lastPathSegment?.toLongOrNull()
      if (insertedId != null && event.reminderMinutes > 0) {
        val remValues =
          ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, insertedId)
            put(CalendarContract.Reminders.MINUTES, event.reminderMinutes)
            put(
              CalendarContract.Reminders.METHOD,
              CalendarContract.Reminders.METHOD_ALERT,
            )
          }
        resolver.insert(
          asSyncAdapter(CalendarContract.Reminders.CONTENT_URI, accountName, CHRONO_ACCOUNT_TYPE),
          remValues,
        )
      }
      insertedId
    }
  }

  private fun isOwnedChronoNativeEvent(
    resolver: ContentResolver,
    nativeEventId: Long,
    expectedNativeCalendarId: Long,
  ): Boolean {
    val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, nativeEventId)
    resolver
      .query(
        uri,
        arrayOf(
          CalendarContract.Events._ID,
          CalendarContract.Events.CALENDAR_ID,
          CalendarContract.Events.DELETED,
        ),
        null,
        null,
        null,
      )
      ?.use { c ->
        if (c.moveToFirst()) {
          val calId = c.getLong(1)
          val deleted = c.getInt(2)
          return deleted == 0 && calId == expectedNativeCalendarId
        }
      }
    return false
  }

  private suspend fun importEventsFromNativeCalendar(
    resolver: ContentResolver,
    accountId: String,
    chronoCalendarId: String,
    nativeCalendarId: Long,
    defaultColorKey: String,
    isExternalDevice: Boolean,
    dao: CalendarDao,
  ): Int {
    val toUpsert = mutableListOf<EventEntity>()
    val existingByNativeId =
      dao.getEventsSnapshot(accountId)
        .filter { !isExternalDevice || it.calendarId == chronoCalendarId }
        .mapNotNull { ev -> ev.nativeEventId?.let { it to ev } }
        .toMap()
    val existingById =
      if (isExternalDevice) emptyMap()
      else dao.getEventsSnapshot(accountId).associateBy { it.id }

    val projection =
      arrayOf(
        CalendarContract.Events._ID,
        CalendarContract.Events.TITLE,
        CalendarContract.Events.DESCRIPTION,
        CalendarContract.Events.EVENT_LOCATION,
        CalendarContract.Events.DTSTART,
        CalendarContract.Events.DTEND,
        CalendarContract.Events.ALL_DAY,
        CalendarContract.Events.DIRTY,
        CalendarContract.Events.DELETED,
        CalendarContract.Events._SYNC_ID,
        CalendarContract.Events.EVENT_COLOR,
        CalendarContract.Events.DISPLAY_COLOR,
      )
    val selection = "${CalendarContract.Events.CALENDAR_ID} = ?"
    resolver
      .query(
        CalendarContract.Events.CONTENT_URI,
        projection,
        selection,
        arrayOf(nativeCalendarId.toString()),
        null,
      )
      ?.use { cursor ->
        while (cursor.moveToNext()) {
          val nativeId = cursor.getLong(0)
          val title = cursor.getString(1).orEmpty().ifBlank { "(Untitled)" }
          val desc = cursor.getString(2).orEmpty()
          val loc = cursor.getString(3).orEmpty()
          val dtStart = cursor.getLong(4)
          val rawEnd = if (cursor.isNull(5)) 0L else cursor.getLong(5)
          val dtEnd =
            if (rawEnd > dtStart) rawEnd
            else dtStart + if (cursor.getInt(6) == 1) 86_400_000L else 1_800_000L
          val allDay = cursor.getInt(6) == 1
          val dirty = cursor.getInt(7) == 1
          val deleted = cursor.getInt(8) == 1
          val syncId = cursor.getString(9)
          val eventColor = if (cursor.isNull(10)) 0 else cursor.getInt(10)
          val displayColor = if (cursor.isNull(11)) 0 else cursor.getInt(11)
          val resolvedColorKey =
            when {
              eventColor != 0 -> nearestEventColorKey(eventColor)
              displayColor != 0 -> nearestEventColorKey(displayColor)
              else -> defaultColorKey
            }

          val existing =
            if (isExternalDevice) {
              existingByNativeId[nativeId]
            } else {
              (if (!syncId.isNullOrBlank()) existingById[syncId] else null)
                ?: existingByNativeId[nativeId]
            }

          if (deleted && existing != null && existing.deletedAt == null) {
            val now = System.currentTimeMillis()
            toUpsert +=
              existing.copy(
                deletedAt = now,
                updatedAt = now,
                syncState = if (isExternalDevice) SyncState.SYNCED.name else SyncState.PENDING_DELETE.name,
              )
          } else if (!deleted) {
            val changed =
              existing == null ||
                (!isExternalDevice && dirty) ||
                (isExternalDevice &&
                  (existing.title != title ||
                    existing.description != desc ||
                    existing.location != loc ||
                    existing.startEpochMillis != dtStart ||
                    existing.endEpochMillis != dtEnd ||
                    existing.isAllDay != allDay ||
                    existing.colorKey != resolvedColorKey))
            if (changed) {
              val now = System.currentTimeMillis()
              val merged =
                (existing
                    ?: EventEntity(
                      id =
                        if (isExternalDevice) "dev_ev_${accountId}_${nativeCalendarId}_$nativeId"
                        else syncId?.ifBlank { null } ?: UUID.randomUUID().toString(),
                      accountId = accountId,
                      calendarId = chronoCalendarId,
                      title = title,
                      startEpochMillis = dtStart,
                      endEpochMillis = dtEnd,
                      colorKey = resolvedColorKey,
                      eventType = EventType.EVENT.name,
                    ))
                  .copy(
                    title = title,
                    description = desc,
                    location = loc,
                    startEpochMillis = dtStart,
                    endEpochMillis = dtEnd,
                    isAllDay = allDay,
                    colorKey = if (isExternalDevice) resolvedColorKey else existing?.colorKey ?: resolvedColorKey,
                    nativeEventId = nativeId,
                    updatedAt = now,
                    syncState = if (isExternalDevice) SyncState.SYNCED.name else SyncState.PENDING_UPSERT.name,
                  )
              toUpsert += merged
            }
          }
        }
      }
    if (toUpsert.isNotEmpty()) {
      dao.upsertEvents(toUpsert)
    }
    return toUpsert.size
  }

  private suspend fun importExternalDeviceCalendars(
    resolver: ContentResolver,
    accountId: String,
    dao: CalendarDao,
  ): Int {
    var count = 0
    val calProjection =
      arrayOf(
        CalendarContract.Calendars._ID,
        CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
        CalendarContract.Calendars.ACCOUNT_TYPE,
        CalendarContract.Calendars.CALENDAR_COLOR,
      )
    val selection =
      "${CalendarContract.Calendars.ACCOUNT_TYPE} != ? AND ${CalendarContract.Calendars.VISIBLE} = 1 AND ${CalendarContract.Calendars.DELETED} = 0"
    resolver
      .query(
        CalendarContract.Calendars.CONTENT_URI,
        calProjection,
        selection,
        arrayOf(CHRONO_ACCOUNT_TYPE),
        null,
      )
      ?.use { c ->
        while (c.moveToNext()) {
          val nativeCalId = c.getLong(0)
          val displayName = c.getString(1).orEmpty().ifBlank { "Device Calendar" }
          val accountType = c.getString(2).orEmpty()
          val nativeCalColor = if (c.isNull(3)) 0 else c.getInt(3)
          val calColorKey =
            if (nativeCalColor != 0) nearestEventColorKey(nativeCalColor) else "graphite"
          // Never re-import the temporary "Recovered Events" or "Recovered · *" local calendars as duplicates
          if (
            accountType == CalendarContract.ACCOUNT_TYPE_LOCAL &&
              (displayName == RECOVERED_CALENDAR_NAME || displayName.startsWith(RECOVERED_COLOR_CALENDAR_PREFIX))
          ) {
            continue
          }
          val chronoCalId = "device_${accountId}_$nativeCalId"
          val existingCal = dao.getCalendarByNativeId(accountId, nativeCalId)
          // Never treat a genuine ChronoSelf calendar as an external device mirror
          if (existingCal != null && !existingCal.isImportedDeviceCalendar()) continue

          val targetCalId = existingCal?.id ?: chronoCalId
          if (existingCal == null) {
            dao.upsertCalendar(
              CalendarEntity(
                id = chronoCalId,
                accountId = accountId,
                name = "$displayName (Device)",
                colorKey = calColorKey,
                kind = DEVICE_CALENDAR_KIND,
                shareRole = ShareRole.VIEW.name,
                permCreate = false,
                permEdit = false,
                permDelete = false,
                permManageShares = false,
                isVisible = true,
                isDefault = false,
                nativeCalendarId = nativeCalId,
                syncState = SyncState.SYNCED.name,
              )
            )
          } else if (existingCal.colorKey == "graphite" && calColorKey != "graphite") {
            dao.upsertCalendar(existingCal.copy(colorKey = calColorKey))
          }
          count +=
            importEventsFromNativeCalendar(
              resolver = resolver,
              accountId = accountId,
              chronoCalendarId = targetCalId,
              nativeCalendarId = nativeCalId,
              defaultColorKey = calColorKey,
              isExternalDevice = true,
              dao = dao,
            )
        }
      }
    return count
  }

  private fun CalendarEntity.isImportedDeviceCalendar(): Boolean =
    id.startsWith("device_") || kind == DEVICE_CALENDAR_KIND

  private fun asSyncAdapter(uri: Uri, accountName: String, accountType: String): Uri =
    uri
      .buildUpon()
      .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
      .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
      .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, accountType)
      .build()

  companion object {
    const val CHRONO_ACCOUNT_TYPE = "com.aistudio.chronoself.account"
    const val DEVICE_CALENDAR_KIND = "device"
    const val LOCAL_CALENDAR_ACCOUNT_NAME = "local"
    const val RECOVERED_CALENDAR_NAME = "Recovered Events"
    const val RECOVERED_COLOR_CALENDAR_PREFIX = "Recovered · "
    private const val RECOVERY_BATCH_SIZE = 25
    private const val RECOVERY_BATCH_MAX_CHARS = 200_000
  }
}
