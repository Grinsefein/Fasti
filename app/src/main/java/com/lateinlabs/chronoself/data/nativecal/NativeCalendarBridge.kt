package com.lateinlabs.chronoself.data.nativecal

import android.Manifest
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
import com.lateinlabs.chronoself.data.local.CalendarDao
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.SyncState
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import java.util.TimeZone
import java.util.UUID

data class NativeSyncResult(
  val pushedToNative: Int = 0,
  val importedFromNative: Int = 0,
)

class NativeCalendarBridge(private val context: Context) {

  private var observer: ContentObserver? = null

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
          if (!selfChange) onExternalCalendarChanged()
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

  fun reconcile(account: AccountProfile, dao: CalendarDao): NativeSyncResult {
    if (!hasCalendarPermissions()) return NativeSyncResult()
    val resolver = context.contentResolver
    val accountName = account.userEmail.ifBlank { "chronoself.local" }
    var pushed = 0
    var imported = 0

    // Run inside synchronized/blocking helper from IO dispatcher
    kotlinx.coroutines.runBlocking {
      val localCalendars = dao.getCalendarsSnapshot(account.id)
      val calendarMap = mutableMapOf<String, Long>()

      // 1. Ensure each ChronoSelf calendar exists in Android's CalendarContract.Calendars
      for (cal in localCalendars) {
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

      // 2. Push ChronoSelf events to CalendarContract.Events
      val localEvents = dao.getEventsSnapshot(account.id)
      for (ev in localEvents) {
        val nativeCalId = calendarMap[ev.calendarId] ?: continue
        val updatedNativeId =
          upsertNativeEvent(
            resolver = resolver,
            accountName = accountName,
            nativeCalendarId = nativeCalId,
            event = ev,
          )
        if (updatedNativeId != null && updatedNativeId != ev.nativeEventId) {
          dao.upsertEvent(ev.copy(nativeEventId = updatedNativeId))
          pushed++
        }
      }

      // 3. Pull events created or modified externally in native Android Calendar apps
      for (cal in localCalendars) {
        val nativeCalId = calendarMap[cal.id] ?: continue
        if (!cal.canEdit) continue
        imported +=
          importEventsFromNativeCalendar(
            resolver = resolver,
            accountId = account.id,
            chronoCalendarId = cal.id,
            nativeCalendarId = nativeCalId,
            defaultColorKey = cal.colorKey,
            dao = dao,
          )
      }

      // 4. Import external device calendars (non-ChronoSelf) as read-visible device calendars
      imported += importExternalDeviceCalendars(resolver, account.id, dao)
    }

    return NativeSyncResult(pushedToNative = pushed, importedFromNative = imported)
  }

  private fun ensureNativeCalendar(
    resolver: ContentResolver,
    accountName: String,
    calendar: CalendarEntity,
  ): Long? {
    val existingId =
      calendar.nativeCalendarId?.takeIf { nativeCalendarExists(resolver, it) }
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
        )
      resolver.update(updateUri, values, null, null)
      existingId
    } else {
      val insertUri = asSyncAdapter(CalendarContract.Calendars.CONTENT_URI, accountName)
      resolver.insert(insertUri, values)?.lastPathSegment?.toLongOrNull()
    }
  }

  private fun nativeCalendarExists(resolver: ContentResolver, nativeId: Long): Boolean {
    val uri = ContentUris.withAppendedId(CalendarContract.Calendars.CONTENT_URI, nativeId)
    resolver.query(uri, arrayOf(CalendarContract.Calendars._ID), null, null, null)?.use { c ->
      return c.moveToFirst()
    }
    return false
  }

  private fun findNativeCalendarBySyncId(
    resolver: ContentResolver,
    accountName: String,
    syncId: String,
  ): Long? {
    val selection =
      "${CalendarContract.Calendars.ACCOUNT_NAME} = ? AND ${CalendarContract.Calendars.ACCOUNT_TYPE} = ? AND ${CalendarContract.Calendars._SYNC_ID} = ?"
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
    val existingId = event.nativeEventId?.takeIf { nativeEventExists(resolver, it) }
    val values =
      ContentValues().apply {
        put(CalendarContract.Events.CALENDAR_ID, nativeCalendarId)
        put(CalendarContract.Events.TITLE, event.title)
        put(CalendarContract.Events.DESCRIPTION, event.description)
        put(CalendarContract.Events.EVENT_LOCATION, event.location)
        put(CalendarContract.Events.DTSTART, event.startEpochMillis)
        put(CalendarContract.Events.DTEND, event.endEpochMillis)
        put(CalendarContract.Events.ALL_DAY, if (event.isAllDay) 1 else 0)
        put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        put(CalendarContract.Events._SYNC_ID, event.id)
        val rrule =
          when (event.resolvedRecurrence()) {
            RecurrenceRule.DAILY -> "FREQ=DAILY"
            RecurrenceRule.WEEKLY -> "FREQ=WEEKLY"
            RecurrenceRule.MONTHLY -> "FREQ=MONTHLY"
            RecurrenceRule.YEARLY -> "FREQ=YEARLY"
            RecurrenceRule.NONE -> null
          }
        if (rrule != null) put(CalendarContract.Events.RRULE, rrule)
        else putNull(CalendarContract.Events.RRULE)
      }

    return if (existingId != null) {
      val uri =
        asSyncAdapter(
          ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, existingId),
          accountName,
        )
      resolver.update(uri, values, null, null)
      existingId
    } else {
      val insertUri = asSyncAdapter(CalendarContract.Events.CONTENT_URI, accountName)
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
          asSyncAdapter(CalendarContract.Reminders.CONTENT_URI, accountName),
          remValues,
        )
      }
      insertedId
    }
  }

  private fun nativeEventExists(resolver: ContentResolver, nativeEventId: Long): Boolean {
    val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, nativeEventId)
    resolver
      .query(
        uri,
        arrayOf(CalendarContract.Events._ID, CalendarContract.Events.DELETED),
        null,
        null,
        null,
      )
      ?.use { c ->
        if (c.moveToFirst()) {
          return c.getInt(1) == 0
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
    dao: CalendarDao,
  ): Int {
    var importedCount = 0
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
          val dtEnd = cursor.getLong(5).coerceAtLeast(dtStart + 1_800_000L)
          val allDay = cursor.getInt(6) == 1
          val dirty = cursor.getInt(7) == 1
          val deleted = cursor.getInt(8) == 1
          val syncId = cursor.getString(9)

          val existing =
            (if (!syncId.isNullOrBlank()) dao.getEventById(syncId) else null)
              ?: dao.getEventByNativeId(accountId, nativeId)

          if (deleted && existing != null && existing.deletedAt == null) {
            val now = System.currentTimeMillis()
            dao.upsertEvent(
              existing.copy(
                deletedAt = now,
                updatedAt = now,
                syncState = SyncState.PENDING_DELETE.name,
              )
            )
            importedCount++
          } else if (!deleted && (existing == null || dirty)) {
            val now = System.currentTimeMillis()
            val merged =
              (existing
                  ?: EventEntity(
                    id = syncId?.ifBlank { null } ?: UUID.randomUUID().toString(),
                    accountId = accountId,
                    calendarId = chronoCalendarId,
                    title = title,
                    startEpochMillis = dtStart,
                    endEpochMillis = dtEnd,
                    colorKey = defaultColorKey,
                    eventType = EventType.EVENT.name,
                  ))
                .copy(
                  title = title,
                  description = desc,
                  location = loc,
                  startEpochMillis = dtStart,
                  endEpochMillis = dtEnd,
                  isAllDay = allDay,
                  nativeEventId = nativeId,
                  updatedAt = now,
                  syncState = SyncState.PENDING_UPSERT.name,
                )
            dao.upsertEvent(merged)
            importedCount++
          }
        }
      }
    return importedCount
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
      )
    val selection = "${CalendarContract.Calendars.ACCOUNT_TYPE} != ? AND ${CalendarContract.Calendars.VISIBLE} = 1"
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
          val chronoCalId = "device_${accountId}_$nativeCalId"
          val existingCal = dao.getCalendarByNativeId(accountId, nativeCalId)
          if (existingCal == null) {
            dao.upsertCalendar(
              CalendarEntity(
                id = chronoCalId,
                accountId = accountId,
                name = "$displayName (Device)",
                colorKey = "graphite",
                isVisible = true,
                isDefault = false,
                nativeCalendarId = nativeCalId,
                syncState = SyncState.SYNCED.name,
              )
            )
          }
          count +=
            importEventsFromNativeCalendar(
              resolver = resolver,
              accountId = accountId,
              chronoCalendarId = existingCal?.id ?: chronoCalId,
              nativeCalendarId = nativeCalId,
              defaultColorKey = existingCal?.colorKey ?: "graphite",
              dao = dao,
            )
        }
      }
    return count
  }

  private fun asSyncAdapter(uri: Uri, accountName: String): Uri =
    uri
      .buildUpon()
      .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
      .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
      .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CHRONO_ACCOUNT_TYPE)
      .build()

  companion object {
    const val CHRONO_ACCOUNT_TYPE = "com.aistudio.chronoself.account"
  }
}
