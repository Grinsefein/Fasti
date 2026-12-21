package com.lateinlabs.chronoself.data.account

import android.accounts.Account
import android.app.Service
import android.content.AbstractThreadedSyncAdapter
import android.content.ContentProviderClient
import android.content.Context
import android.content.Intent
import android.content.SyncResult
import android.os.Bundle
import android.os.IBinder
import com.lateinlabs.chronoself.data.local.ChronoDatabase
import com.lateinlabs.chronoself.data.local.ServerConfigStore
import com.lateinlabs.chronoself.data.nativecal.NativeCalendarBridge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class ChronoCalendarSyncService : Service() {

  override fun onCreate() {
    super.onCreate()
    synchronized(LOCK) {
      if (syncAdapter == null) {
        syncAdapter = ChronoCalendarSyncAdapter(applicationContext)
      }
    }
  }

  override fun onBind(intent: Intent?): IBinder? = syncAdapter?.syncAdapterBinder

  private class ChronoCalendarSyncAdapter(context: Context) :
    AbstractThreadedSyncAdapter(context, true) {

    override fun onPerformSync(
      account: Account,
      extras: Bundle,
      authority: String,
      provider: ContentProviderClient,
      syncResult: SyncResult,
    ) {
      val bridge = NativeCalendarBridge(context)
      if (!bridge.hasCalendarPermissions()) return

      val configStore = ServerConfigStore(context)
      val dao = ChronoDatabase.getInstance(context).calendarDao()
      val chronoAccounts = ChronoAccountManager(context)

      runBlocking {
        val accounts = configStore.accountsFlow.first()
        val prefs = configStore.preferencesFlow.first()
        val matched = chronoAccounts.findProfileForAndroidAccount(account, accounts) ?: return@runBlocking
        if (!prefs.nativeSyncEnabled && !matched.isConnected) return@runBlocking
        val res = bridge.reconcile(account = matched, dao = dao, allAccounts = accounts)
        syncResult.stats.numInserts += res.pushedToNative.toLong()
        syncResult.stats.numUpdates += (res.importedFromNative + res.restoredDeviceCalendars).toLong()
      }
    }
  }

  companion object {
    private val LOCK = Any()
    @Volatile private var syncAdapter: ChronoCalendarSyncAdapter? = null
  }
}
