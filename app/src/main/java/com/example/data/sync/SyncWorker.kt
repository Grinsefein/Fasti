package com.example.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.ChronoDatabase
import com.example.data.local.ServerConfigStore
import com.example.data.nativecal.NativeCalendarBridge
import com.example.data.notifications.ReminderScheduler
import com.example.data.remote.ChronoApiService
import com.example.data.repository.CalendarRepository
import com.example.widget.AgendaWidgetProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

class SyncWorker(
  appContext: Context,
  workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

  override suspend fun doWork(): Result {
    val store = ServerConfigStore(applicationContext)
    val prefs = store.preferencesFlow.first()
    val active = store.activeAccountFlow.first()
    if (!prefs.backgroundSyncEnabled || !active.isConnected || !active.autoSyncEnabled) {
      return Result.success()
    }

    val dao = ChronoDatabase.getInstance(applicationContext).calendarDao()
    val repository =
      CalendarRepository(
        dao = dao,
        configStore = store,
        api = ChronoApiService.create(),
        nativeBridge = NativeCalendarBridge(applicationContext),
      )

    return repository.syncNow().fold(
      onSuccess = {
        val events =
          if (prefs.showAllAccounts) dao.getAllEventsAcrossAccountsSnapshot()
          else dao.getEventsSnapshot(active.id)
        ReminderScheduler.rescheduleUpcoming(applicationContext, events, prefs.remindersEnabled)
        AgendaWidgetProvider.refreshAll(applicationContext)
        Result.success()
      },
      onFailure = {
        if (runAttemptCount < 3) Result.retry() else Result.failure()
      },
    )
  }
}

object BackgroundSyncScheduler {
  private const val WORK_NAME = "chronoself_periodic_sync"

  fun updateSchedule(context: Context, enabled: Boolean, intervalMinutes: Int) {
    val wm = WorkManager.getInstance(context)
    if (!enabled) {
      wm.cancelUniqueWork(WORK_NAME)
      return
    }
    val safeMinutes = intervalMinutes.coerceAtLeast(15).toLong()
    val constraints =
      Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    val request =
      PeriodicWorkRequestBuilder<SyncWorker>(safeMinutes, TimeUnit.MINUTES)
        .setConstraints(constraints)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
        .build()

    wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
  }
}
