package com.lateinlabs.chronoself.data.notifications

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.lateinlabs.chronoself.MainActivity
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.local.ChronoDatabase
import com.lateinlabs.chronoself.data.local.ServerConfigStore
import com.lateinlabs.chronoself.data.model.DateFormatters
import com.lateinlabs.chronoself.data.model.SyncState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ReminderReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    ReminderScheduler.ensureChannel(context)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      if (!granted) return
    }

    val eventId = intent.getStringExtra(ReminderScheduler.EXTRA_EVENT_ID).orEmpty()
    val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: "Upcoming event"
    val location = intent.getStringExtra(ReminderScheduler.EXTRA_LOCATION).orEmpty()
    val meetingUrl = intent.getStringExtra(ReminderScheduler.EXTRA_MEETING_URL).orEmpty()
    val isTask = intent.getBooleanExtra(ReminderScheduler.EXTRA_IS_TASK, false)
    val startMillis = intent.getLongExtra(ReminderScheduler.EXTRA_START_MILLIS, 0L)
    val isAllDay = intent.getBooleanExtra(ReminderScheduler.EXTRA_IS_ALL_DAY, false)
    val timeZoneId = intent.getStringExtra(ReminderScheduler.EXTRA_TIME_ZONE_ID).orEmpty()
    val notificationId =
      intent.getIntExtra(
        ReminderScheduler.EXTRA_NOTIFICATION_ID,
        ReminderScheduler.notificationIdFor(eventId, startMillis),
      )

    val timeLabel =
      when {
        isAllDay -> "All day"
        startMillis > 0L -> DateFormatters.formatTime(startMillis, timeZoneId)
        else -> "Starting soon"
      }
    val subtitle = if (location.isNotBlank()) "$timeLabel • $location" else timeLabel

    val openIntent =
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_OPEN_EVENT_ID, eventId)
      }
    val openPending =
      PendingIntent.getActivity(
        context,
        notificationId,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val snoozeIntent =
      Intent(context, SnoozeReceiver::class.java).apply {
        putExtra(ReminderScheduler.EXTRA_EVENT_ID, eventId)
        putExtra(ReminderScheduler.EXTRA_TITLE, title)
        putExtra(ReminderScheduler.EXTRA_LOCATION, location)
        putExtra(ReminderScheduler.EXTRA_MEETING_URL, meetingUrl)
        putExtra(ReminderScheduler.EXTRA_IS_TASK, isTask)
        putExtra(ReminderScheduler.EXTRA_START_MILLIS, startMillis)
        putExtra(ReminderScheduler.EXTRA_IS_ALL_DAY, isAllDay)
        putExtra(ReminderScheduler.EXTRA_TIME_ZONE_ID, timeZoneId)
        putExtra(ReminderScheduler.EXTRA_NOTIFICATION_ID, notificationId)
      }
    val snoozePending =
      PendingIntent.getBroadcast(
        context,
        notificationId + 100_000,
        snoozeIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val builder =
      NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_calendar)
        .setContentTitle(title)
        .setContentText(subtitle)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .setContentIntent(openPending)
        .addAction(0, "Snooze 10m", snoozePending)

    // Safe Join meeting action (https/http only)
    val safeMeet = runCatching {
      val u = Uri.parse(meetingUrl.trim())
      if (u.scheme == "https" || u.scheme == "http") u else null
    }.getOrNull()
    if (safeMeet != null) {
      val joinIntent = Intent(Intent.ACTION_VIEW, safeMeet)
      val joinPending = PendingIntent.getActivity(
        context,
        notificationId + 200_000,
        joinIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
      builder.addAction(0, "Join", joinPending)
    }

    // Navigate action when location is present
    if (location.isNotBlank()) {
      val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(location)}"))
      val navPending = PendingIntent.getActivity(
        context,
        notificationId + 300_000,
        navIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
      builder.addAction(0, "Navigate", navPending)
    }

    // Mark done action for tasks
    if (isTask && eventId.isNotBlank()) {
      val doneIntent = Intent(context, MarkDoneReceiver::class.java).apply {
        putExtra(ReminderScheduler.EXTRA_EVENT_ID, eventId)
        putExtra(ReminderScheduler.EXTRA_NOTIFICATION_ID, notificationId)
      }
      val donePending = PendingIntent.getBroadcast(
        context,
        notificationId + 400_000,
        doneIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
      builder.addAction(0, "Mark done", donePending)
    }

    NotificationManagerCompat.from(context).notify(notificationId, builder.build())
  }

  companion object {
    const val EXTRA_OPEN_EVENT_ID = "extra_open_event_id"
  }
}

class SnoozeReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val notificationId = intent.getIntExtra(ReminderScheduler.EXTRA_NOTIFICATION_ID, -1)
    if (notificationId > 0) {
      NotificationManagerCompat.from(context).cancel(notificationId)
    }
    ReminderScheduler.scheduleSnooze(
      context = context,
      eventId = intent.getStringExtra(ReminderScheduler.EXTRA_EVENT_ID).orEmpty(),
      title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: "Event reminder",
      location = intent.getStringExtra(ReminderScheduler.EXTRA_LOCATION).orEmpty(),
      meetingUrl = intent.getStringExtra(ReminderScheduler.EXTRA_MEETING_URL).orEmpty(),
      isTask = intent.getBooleanExtra(ReminderScheduler.EXTRA_IS_TASK, false),
      startMillis = intent.getLongExtra(ReminderScheduler.EXTRA_START_MILLIS, 0L),
      isAllDay = intent.getBooleanExtra(ReminderScheduler.EXTRA_IS_ALL_DAY, false),
      timeZoneId = intent.getStringExtra(ReminderScheduler.EXTRA_TIME_ZONE_ID).orEmpty(),
      minutes = ReminderScheduler.SNOOZE_MINUTES,
    )
  }
}

class MarkDoneReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val notificationId = intent.getIntExtra(ReminderScheduler.EXTRA_NOTIFICATION_ID, -1)
    val eventId = intent.getStringExtra(ReminderScheduler.EXTRA_EVENT_ID).orEmpty()
    if (notificationId > 0) {
      NotificationManagerCompat.from(context).cancel(notificationId)
    }
    if (eventId.isBlank()) return
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val dao = ChronoDatabase.getInstance(context).calendarDao()
        val ev = dao.getEventById(eventId) ?: return@launch
        dao.upsertEvent(
          ev.copy(
            isCompleted = true,
            updatedAt = System.currentTimeMillis(),
            syncState = SyncState.PENDING_UPSERT.name,
          )
        )
      } finally {
        pending.finish()
      }
    }
  }
}

class BootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val valid = setOf(
      Intent.ACTION_BOOT_COMPLETED,
      Intent.ACTION_TIMEZONE_CHANGED,
      Intent.ACTION_MY_PACKAGE_REPLACED,
    )
    if (intent.action !in valid) return
    val pendingResult = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val store = ServerConfigStore(context)
        val prefs = store.preferencesFlow.first()
        if (!prefs.remindersEnabled) return@launch
        val active = store.activeAccountFlow.first()
        val events = ChronoDatabase.getInstance(context).calendarDao().getEventsSnapshot(active.id)
        ReminderScheduler.rescheduleUpcoming(context, events, enabled = true)
      } finally {
        pendingResult.finish()
      }
    }
  }
}
