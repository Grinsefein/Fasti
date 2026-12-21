package com.lateinlabs.chronoself.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.lateinlabs.chronoself.data.local.ChronoDatabase
import com.lateinlabs.chronoself.data.local.ServerConfigStore
import com.lateinlabs.chronoself.data.nativecal.NativeCalendarBridge
import com.lateinlabs.chronoself.data.notifications.ReminderScheduler
import com.lateinlabs.chronoself.data.remote.ChronoApiService
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import com.lateinlabs.chronoself.widget.AgendaWidgetProvider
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
