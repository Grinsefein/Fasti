package com.lateinlabs.chronoself.data.account

import android.accounts.Account
import android.accounts.AccountManager
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import com.lateinlabs.chronoself.data.model.AccountProfile

/**
 * Registers ChronoSelf accounts in Android's [AccountManager] without storing
 * passwords or bearer tokens, so Android's [CalendarContract] recognizes each
 * account and displays its ChronoSelf calendars natively in other calendar apps.
 */
class ChronoAccountManager(context: Context) {

  private val appContext = context.applicationContext
  private val accountManager: AccountManager = AccountManager.get(appContext)

  fun accountNameFor(account: AccountProfile, allAccounts: List<AccountProfile>): String {
    if (account.isLocalOnly) return LOCAL_ACCOUNT_NAME
    val baseEmail = account.userEmail.trim().ifBlank { account.userName.trim().ifBlank { account.id } }
    val duplicates =
      allAccounts.count {
        it.isConnected &&
          it.userEmail.trim().equals(baseEmail, ignoreCase = true)
      }
    if (duplicates <= 1) return baseEmail
    val host =
      runCatching { Uri.parse(account.serverUrl).host.orEmpty() }
        .getOrDefault("")
        .ifBlank { account.id.take(8) }
    return "$baseEmail ($host)"
  }

  fun ensureAccount(
    account: AccountProfile,
    allAccounts: List<AccountProfile>,
    autoSyncWithSystem: Boolean,
  ): Account? {
    val name = accountNameFor(account, allAccounts)
    val androidAccount = Account(name, ACCOUNT_TYPE)
    val userData =
      Bundle().apply {
        putString(KEY_ACCOUNT_ID, account.id)
        if (account.serverUrl.isNotBlank()) {
          putString(KEY_SERVER_URL, account.serverUrl)
        }
      }
    return runCatching {
      val existing = accountManager.getAccountsByType(ACCOUNT_TYPE).firstOrNull { it.name == name }
      if (existing == null) {
        // Store no password or token in AccountManager; only non-secret account reference metadata.
        accountManager.addAccountExplicitly(androidAccount, null, userData)
      } else {
        accountManager.setUserData(existing, KEY_ACCOUNT_ID, account.id)
        if (account.serverUrl.isNotBlank()) {
          accountManager.setUserData(existing, KEY_SERVER_URL, account.serverUrl)
        }
      }
      ContentResolver.setIsSyncable(androidAccount, CalendarContract.AUTHORITY, 1)
      ContentResolver.setSyncAutomatically(
        androidAccount,
        CalendarContract.AUTHORITY,
        autoSyncWithSystem,
      )
      androidAccount
    }.getOrNull()
  }

  fun syncAllAccounts(
    allAccounts: List<AccountProfile>,
    nativeSyncEnabled: Boolean,
  ): Int {
    val desiredProfiles =
      allAccounts.filter { it.isConnected || (it.isLocalOnly && nativeSyncEnabled) }
    val desiredByName = desiredProfiles.associateBy { accountNameFor(it, allAccounts) }

    for ((_, profile) in desiredByName) {
      ensureAccount(
        account = profile,
        allAccounts = allAccounts,
        autoSyncWithSystem = nativeSyncEnabled && profile.autoSyncEnabled,
      )
    }

    runCatching {
      val existingAccounts = accountManager.getAccountsByType(ACCOUNT_TYPE)
      for (acc in existingAccounts) {
        if (!desiredByName.containsKey(acc.name)) {
          accountManager.removeAccountExplicitly(acc)
        }
      }
    }

    return desiredByName.size
  }

  fun removeAccount(account: AccountProfile, allAccounts: List<AccountProfile>) {
    val expectedName = accountNameFor(account, allAccounts)
    runCatching {
      val matches =
        accountManager.getAccountsByType(ACCOUNT_TYPE).filter { acc ->
          val storedId = accountManager.getUserData(acc, KEY_ACCOUNT_ID)
          storedId == account.id || acc.name == expectedName
        }
      for (acc in matches) {
        accountManager.removeAccountExplicitly(acc)
      }
    }
  }

  fun findProfileForAndroidAccount(
    androidAccount: Account,
    allAccounts: List<AccountProfile>,
  ): AccountProfile? {
    val storedId =
      runCatching { accountManager.getUserData(androidAccount, KEY_ACCOUNT_ID) }.getOrNull()
    if (!storedId.isNullOrBlank()) {
      allAccounts.firstOrNull { it.id == storedId }?.let { return it }
    }
    return allAccounts.firstOrNull { accountNameFor(it, allAccounts) == androidAccount.name }
      ?: allAccounts.firstOrNull { it.userEmail.equals(androidAccount.name, ignoreCase = true) }
  }

  fun getRegisteredAccountNames(): List<String> =
    runCatching { accountManager.getAccountsByType(ACCOUNT_TYPE).map { it.name } }
      .getOrDefault(emptyList())

  fun requestImmediateCalendarSync(
    account: AccountProfile,
    allAccounts: List<AccountProfile>,
  ) {
    val name = accountNameFor(account, allAccounts)
    val androidAccount = Account(name, ACCOUNT_TYPE)
    val extras =
      Bundle().apply {
        putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
        putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
      }
    runCatching {
      ContentResolver.requestSync(androidAccount, CalendarContract.AUTHORITY, extras)
    }
  }

  companion object {
    const val ACCOUNT_TYPE = "com.aistudio.chronoself.account"
    const val LOCAL_ACCOUNT_NAME = "ChronoSelf Local"
    const val KEY_ACCOUNT_ID = "chronoself_account_id"
    const val KEY_SERVER_URL = "chronoself_server_url"
  }
}
