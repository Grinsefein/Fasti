package com.lateinlabs.chronoself.data.model

import com.squareup.moshi.JsonClass
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

enum class ThemePreference(val label: String) {
  SYSTEM("System default"),
  LIGHT("Light"),
  DARK("Dark"),
}

enum class SyncState {
  SYNCED,
  PENDING_UPSERT,
  PENDING_DELETE,
}

sealed interface SyncStatus {
  data object LocalOnly : SyncStatus

  data class Synced(val lastSyncMillis: Long) : SyncStatus

  data object Syncing : SyncStatus

  data class PendingChanges(val count: Int) : SyncStatus

  data class Error(val message: String) : SyncStatus
}

@JsonClass(generateAdapter = true)
data class AccountProfile(
  val id: String = LOCAL_ACCOUNT_ID,
  val serverUrl: String = "",
  val authToken: String = "",
  val userEmail: String = "local@device",
  val userName: String = "Local Workspace",
  val lastSyncEpochMillis: Long = 0L,
  val autoSyncEnabled: Boolean = true,
  val isLocalOnly: Boolean = true,
) {
  val isConnected: Boolean
    get() = !isLocalOnly && serverUrl.isNotBlank() && authToken.isNotBlank()

  companion object {
    const val LOCAL_ACCOUNT_ID = "local"
  }
}

data class AppPreferences(
  val themePreference: ThemePreference = ThemePreference.SYSTEM,
  val weekStartDay: Int = Calendar.SUNDAY,
  val defaultDurationMinutes: Int = 60,
  val defaultReminderMinutes: Int = 15,
  val nativeSyncEnabled: Boolean = false,
  val remindersEnabled: Boolean = true,
  val backgroundSyncEnabled: Boolean = true,
  val syncIntervalMinutes: Int = 60,
  val showAllAccounts: Boolean = true,
  val showWeekNumbers: Boolean = true,
  val showSecondaryTimeZone: Boolean = false,
  val secondaryTimeZoneId: String = "UTC",
)

data class ServerConfig(
  val accountId: String = AccountProfile.LOCAL_ACCOUNT_ID,
  val serverUrl: String = "",
  val authToken: String = "",
  val userEmail: String = "local@device",
  val userName: String = "Local Workspace",
  val lastSyncEpochMillis: Long = 0L,
  val autoSyncEnabled: Boolean = true,
  val isLocalOnly: Boolean = true,
) {
  val isConnected: Boolean
    get() = !isLocalOnly && serverUrl.isNotBlank() && authToken.isNotBlank()
}

fun AccountProfile.toServerConfig(): ServerConfig =
  ServerConfig(
    accountId = id,
    serverUrl = serverUrl,
    authToken = authToken,
    userEmail = userEmail,
    userName = userName,
    lastSyncEpochMillis = lastSyncEpochMillis,
    autoSyncEnabled = autoSyncEnabled,
    isLocalOnly = isLocalOnly,
  )
