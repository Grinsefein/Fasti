package com.lateinlabs.chronoself.data.notifications

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import kotlin.math.abs

object ReminderScheduler {
  const val CHANNEL_ID = "chronoself_event_reminders"
  const val CHANNEL_NAME = "Event reminders"

  const val EXTRA_EVENT_ID = "extra_event_id"
  const val EXTRA_TITLE = "extra_title"
  const val EXTRA_LOCATION = "extra_location"
  const val EXTRA_MEETING_URL = "extra_meeting_url"
  const val EXTRA_IS_TASK = "extra_is_task"
  const val EXTRA_START_MILLIS = "extra_start_millis"
  const val EXTRA_IS_ALL_DAY = "extra_is_all_day"
  const val EXTRA_TIME_ZONE_ID = "extra_time_zone_id"
  const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
  const val SNOOZE_MINUTES = 10
  const val MAX_ROLLING_ALARMS = 50

  fun ensureChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      if (manager.getNotificationChannel(CHANNEL_ID) == null) {
        val channel =
          NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Upcoming calendar events, tasks, and snoozed reminders"
          }
        manager.createNotificationChannel(channel)
      }
    }
  }

  /**
   * Schedules a rolling window of up to 50 upcoming policy-safe reminders using
   * [AlarmManager.setAndAllowWhileIdle] (no restricted exact-alarm permission).
   */
  fun rescheduleUpcoming(context: Context, events: List<EventEntity>, enabled: Boolean) {
    ensureChannel(context)
    if (!enabled) return

    val now = System.currentTimeMillis()
    val today = DayKey.today()
    val horizonEnd = today.plusDays(30)
    val occurrences = CalendarRepository.expandOccurrences(events, today, horizonEnd)
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    var scheduled = 0
    for (occ in occurrences) {
      val ev = occ.event
      if (ev.deletedAt != null || ev.isCompleted || ev.reminderMinutes <= 0) continue
      val triggerAt = occ.startEpochMillis - ev.reminderMinutes * 60_000L
      if (triggerAt <= now + 10_000L) continue
      if (scheduled >= MAX_ROLLING_ALARMS) break

      val requestCode = notificationIdFor(ev.id, occ.startEpochMillis)
      val intent =
        Intent(context, ReminderReceiver::class.java).apply {
          putExtra(EXTRA_EVENT_ID, ev.id)
          putExtra(EXTRA_TITLE, ev.title)
          putExtra(EXTRA_LOCATION, ev.location)
          putExtra(EXTRA_MEETING_URL, ev.meetingUrl)
          putExtra(EXTRA_IS_TASK, ev.resolvedEventType() == EventType.TASK)
          putExtra(EXTRA_START_MILLIS, occ.startEpochMillis)
          putExtra(EXTRA_IS_ALL_DAY, ev.isAllDay)
          putExtra(EXTRA_TIME_ZONE_ID, ev.timeZoneId)
          putExtra(EXTRA_NOTIFICATION_ID, requestCode)
        }
      val pending =
        PendingIntent.getBroadcast(
          context,
          requestCode,
          intent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      scheduleAlarm(alarmManager, triggerAt, pending)
      scheduled++
    }
  }

  fun cancelForEvent(context: Context, event: EventEntity) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val today = DayKey.today()
    val occurrences = CalendarRepository.expandOccurrences(listOf(event), today, today.plusDays(30))
    for (occ in occurrences) {
      val requestCode = notificationIdFor(event.id, occ.startEpochMillis)
      val pending =
        PendingIntent.getBroadcast(
          context,
          requestCode,
          Intent(context, ReminderReceiver::class.java),
          PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
      if (pending != null) {
        alarmManager.cancel(pending)
        pending.cancel()
      }
    }
  }

  fun scheduleSnooze(
    context: Context,
    eventId: String,
    title: String,
    location: String,
    meetingUrl: String,
    isTask: Boolean,
    startMillis: Long,
    isAllDay: Boolean,
    timeZoneId: String,
    minutes: Int = SNOOZE_MINUTES,
  ) {
    ensureChannel(context)
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val triggerAt = System.currentTimeMillis() + minutes * 60_000L
    val requestCode = notificationIdFor(eventId, triggerAt)
    val intent =
      Intent(context, ReminderReceiver::class.java).apply {
        putExtra(EXTRA_EVENT_ID, eventId)
        putExtra(EXTRA_TITLE, title)
        putExtra(EXTRA_LOCATION, location)
        putExtra(EXTRA_MEETING_URL, meetingUrl)
        putExtra(EXTRA_IS_TASK, isTask)
        putExtra(EXTRA_START_MILLIS, startMillis)
        putExtra(EXTRA_IS_ALL_DAY, isAllDay)
        putExtra(EXTRA_TIME_ZONE_ID, timeZoneId)
        putExtra(EXTRA_NOTIFICATION_ID, requestCode)
      }
    val pending =
      PendingIntent.getBroadcast(
        context,
        requestCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    scheduleAlarm(alarmManager, triggerAt, pending)
  }

  private fun scheduleAlarm(alarmManager: AlarmManager, triggerAtMillis: Long, pending: PendingIntent) {
    try {
      alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
    } catch (_: SecurityException) {
      alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
    }
  }

  fun notificationIdFor(eventId: String, startMillis: Long): Int =
    abs((eventId + ":" + startMillis).hashCode()).coerceAtLeast(1)
}
