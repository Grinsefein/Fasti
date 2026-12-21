package com.lateinlabs.chronoself.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.AppPreferences
import com.lateinlabs.chronoself.data.model.ServerConfig
import com.lateinlabs.chronoself.data.model.ThemePreference
import com.lateinlabs.chronoself.data.model.toServerConfig
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.serverDataStore by preferencesDataStore(name = "chronoself_server_prefs")

class ServerConfigStore(private val context: Context) {

  private object Keys {
    val ACCOUNTS_JSON = stringPreferencesKey("accounts_json")
    val ACTIVE_ACCOUNT_ID = stringPreferencesKey("active_account_id")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val WEEK_START_DAY = intPreferencesKey("week_start_day")
    val LEGACY_WEEK_START_SUNDAY = booleanPreferencesKey("week_start_sunday")
    val DEFAULT_DURATION_MIN = intPreferencesKey("default_duration_min")
    val DEFAULT_REMINDER_MIN = intPreferencesKey("default_reminder_min")
    val NATIVE_SYNC_ENABLED = booleanPreferencesKey("native_sync_enabled")
    val REMINDERS_ENABLED = booleanPreferencesKey("reminders_enabled")
    val BACKGROUND_SYNC_ENABLED = booleanPreferencesKey("background_sync_enabled")
    val SYNC_INTERVAL_MINUTES = intPreferencesKey("sync_interval_minutes")
    val SHOW_ALL_ACCOUNTS = booleanPreferencesKey("show_all_accounts")
    val SHOW_WEEK_NUMBERS = booleanPreferencesKey("show_week_numbers")
    val SHOW_SECONDARY_TZ = booleanPreferencesKey("show_secondary_tz")
    val SECONDARY_TZ_ID = stringPreferencesKey("secondary_tz_id")
    val APPOINTMENT_SCHEDULES_JSON = stringPreferencesKey("appointment_schedules_json")

    // Legacy v1 keys for automatic seamless migration
    val LEGACY_SERVER_URL = stringPreferencesKey("server_url")
    val LEGACY_AUTH_TOKEN = stringPreferencesKey("auth_token")
    val LEGACY_USER_EMAIL = stringPreferencesKey("user_email")
    val LEGACY_USER_NAME = stringPreferencesKey("user_name")
    val LEGACY_LAST_SYNC = longPreferencesKey("last_sync_epoch_millis")
    val LEGACY_AUTO_SYNC = booleanPreferencesKey("auto_sync_enabled")
  }

  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val listType = Types.newParameterizedType(List::class.java, AccountProfile::class.java)
  private val accountsAdapter = moshi.adapter<List<AccountProfile>>(listType)

  private fun defaultLocalAccount() = AccountProfile(id = AccountProfile.LOCAL_ACCOUNT_ID)

  private fun parseAccounts(rawJson: String?): List<AccountProfile> {
    val parsed =
      if (rawJson.isNullOrBlank()) emptyList()
      else runCatching { accountsAdapter.fromJson(rawJson) }.getOrNull().orEmpty()
    return if (parsed.any { it.id == AccountProfile.LOCAL_ACCOUNT_ID }) parsed
    else listOf(defaultLocalAccount()) + parsed
  }

  val accountsFlow: Flow<List<AccountProfile>> =
    context.serverDataStore.data.map { prefs ->
      val base = parseAccounts(prefs[Keys.ACCOUNTS_JSON])
      val legacyToken = prefs[Keys.LEGACY_AUTH_TOKEN]
      val legacyUrl = prefs[Keys.LEGACY_SERVER_URL]
      if (!legacyToken.isNullOrBlank() && !legacyUrl.isNullOrBlank() && base.size == 1) {
        val migrated =
          AccountProfile(
            id = "migrated",
            serverUrl = legacyUrl,
            authToken = legacyToken,
            userEmail = prefs[Keys.LEGACY_USER_EMAIL] ?: "",
            userName = prefs[Keys.LEGACY_USER_NAME] ?: "Self-Hosted User",
            lastSyncEpochMillis = prefs[Keys.LEGACY_LAST_SYNC] ?: 0L,
            autoSyncEnabled = prefs[Keys.LEGACY_AUTO_SYNC] ?: true,
            isLocalOnly = false,
          )
        base + migrated
      } else {
        base
      }
    }

  val activeAccountFlow: Flow<AccountProfile> =
    context.serverDataStore.data.map { prefs ->
      val accounts = parseAccounts(prefs[Keys.ACCOUNTS_JSON])
      val activeId = prefs[Keys.ACTIVE_ACCOUNT_ID] ?: AccountProfile.LOCAL_ACCOUNT_ID
      accounts.firstOrNull { it.id == activeId } ?: accounts.first()
    }

  val configFlow: Flow<ServerConfig> = activeAccountFlow.map { it.toServerConfig() }

  private fun resolveWeekStartDay(prefs: androidx.datastore.preferences.core.Preferences): Int {
    val stored = prefs[Keys.WEEK_START_DAY]
    if (stored != null && stored in java.util.Calendar.SUNDAY..java.util.Calendar.SATURDAY) {
      return stored
    }
    val legacySunday = prefs[Keys.LEGACY_WEEK_START_SUNDAY]
    return if (legacySunday == false) java.util.Calendar.MONDAY else java.util.Calendar.SUNDAY
  }

  val preferencesFlow: Flow<AppPreferences> =
    context.serverDataStore.data.map { prefs ->
      AppPreferences(
        themePreference =
          ThemePreference.entries.firstOrNull { it.name == prefs[Keys.THEME_MODE] }
            ?: ThemePreference.SYSTEM,
        weekStartDay = resolveWeekStartDay(prefs),
        defaultDurationMinutes = prefs[Keys.DEFAULT_DURATION_MIN] ?: 60,
        defaultReminderMinutes = prefs[Keys.DEFAULT_REMINDER_MIN] ?: 15,
        nativeSyncEnabled = prefs[Keys.NATIVE_SYNC_ENABLED] ?: false,
        remindersEnabled = prefs[Keys.REMINDERS_ENABLED] ?: true,
        backgroundSyncEnabled = prefs[Keys.BACKGROUND_SYNC_ENABLED] ?: true,
        syncIntervalMinutes = prefs[Keys.SYNC_INTERVAL_MINUTES] ?: 60,
        showAllAccounts = prefs[Keys.SHOW_ALL_ACCOUNTS] ?: true,
        showWeekNumbers = prefs[Keys.SHOW_WEEK_NUMBERS] ?: true,
        showSecondaryTimeZone = prefs[Keys.SHOW_SECONDARY_TZ] ?: false,
        secondaryTimeZoneId = prefs[Keys.SECONDARY_TZ_ID]?.takeIf { it.isNotBlank() } ?: "UTC",
      )
    }

  val appointmentSchedulesJsonFlow: Flow<String?> =
    context.serverDataStore.data.map { prefs -> prefs[Keys.APPOINTMENT_SCHEDULES_JSON] }

  suspend fun saveAppointmentSchedulesJson(json: String) {
    context.serverDataStore.edit { prefs -> prefs[Keys.APPOINTMENT_SCHEDULES_JSON] = json }
  }

  suspend fun saveOrSwitchServerAccount(
    accountId: String,
    serverUrl: String,
    authToken: String,
    userEmail: String,
    userName: String,
  ) {
    context.serverDataStore.edit { prefs ->
      val list = parseAccounts(prefs[Keys.ACCOUNTS_JSON]).toMutableList()
      val cleanUrl = serverUrl.trimEnd('/')
      val existingIdx =
        list.indexOfFirst {
          it.id == accountId ||
            (!it.isLocalOnly &&
              it.serverUrl.equals(cleanUrl, ignoreCase = true) &&
              it.userEmail.equals(userEmail, ignoreCase = true))
        }
      val profile =
        AccountProfile(
          id = if (existingIdx >= 0) list[existingIdx].id else accountId,
          serverUrl = cleanUrl,
          authToken = authToken,
          userEmail = userEmail,
          userName = userName,
          lastSyncEpochMillis = if (existingIdx >= 0) list[existingIdx].lastSyncEpochMillis else 0L,
          autoSyncEnabled = if (existingIdx >= 0) list[existingIdx].autoSyncEnabled else true,
          isLocalOnly = false,
        )
      if (existingIdx >= 0) list[existingIdx] = profile else list.add(profile)
      prefs[Keys.ACCOUNTS_JSON] = accountsAdapter.toJson(list)
      prefs[Keys.ACTIVE_ACCOUNT_ID] = profile.id
    }
  }

  suspend fun switchAccount(accountId: String) {
    context.serverDataStore.edit { prefs ->
      val list = parseAccounts(prefs[Keys.ACCOUNTS_JSON])
      if (list.any { it.id == accountId }) {
        prefs[Keys.ACTIVE_ACCOUNT_ID] = accountId
      }
    }
  }

  suspend fun removeAccount(accountId: String) {
    if (accountId == AccountProfile.LOCAL_ACCOUNT_ID) return
    context.serverDataStore.edit { prefs ->
      val list = parseAccounts(prefs[Keys.ACCOUNTS_JSON]).filterNot { it.id == accountId }
      prefs[Keys.ACCOUNTS_JSON] = accountsAdapter.toJson(list)
      if (prefs[Keys.ACTIVE_ACCOUNT_ID] == accountId) {
        prefs[Keys.ACTIVE_ACCOUNT_ID] = AccountProfile.LOCAL_ACCOUNT_ID
      }
    }
  }

  suspend fun updateLastSync(accountId: String, epochMillis: Long) {
    context.serverDataStore.edit { prefs ->
      val list =
        parseAccounts(prefs[Keys.ACCOUNTS_JSON]).map {
          if (it.id == accountId) it.copy(lastSyncEpochMillis = epochMillis) else it
        }
      prefs[Keys.ACCOUNTS_JSON] = accountsAdapter.toJson(list)
    }
  }

  suspend fun setAutoSync(accountId: String, enabled: Boolean) {
    context.serverDataStore.edit { prefs ->
      val list =
        parseAccounts(prefs[Keys.ACCOUNTS_JSON]).map {
          if (it.id == accountId) it.copy(autoSyncEnabled = enabled) else it
        }
      prefs[Keys.ACCOUNTS_JSON] = accountsAdapter.toJson(list)
    }
  }

  suspend fun updatePreferences(transform: (AppPreferences) -> AppPreferences) {
    context.serverDataStore.edit { prefs ->
      val current =
        AppPreferences(
          themePreference =
            ThemePreference.entries.firstOrNull { it.name == prefs[Keys.THEME_MODE] }
              ?: ThemePreference.SYSTEM,
          weekStartDay = resolveWeekStartDay(prefs),
          defaultDurationMinutes = prefs[Keys.DEFAULT_DURATION_MIN] ?: 60,
          defaultReminderMinutes = prefs[Keys.DEFAULT_REMINDER_MIN] ?: 15,
          nativeSyncEnabled = prefs[Keys.NATIVE_SYNC_ENABLED] ?: false,
          remindersEnabled = prefs[Keys.REMINDERS_ENABLED] ?: true,
          backgroundSyncEnabled = prefs[Keys.BACKGROUND_SYNC_ENABLED] ?: true,
          syncIntervalMinutes = prefs[Keys.SYNC_INTERVAL_MINUTES] ?: 60,
          showAllAccounts = prefs[Keys.SHOW_ALL_ACCOUNTS] ?: true,
          showWeekNumbers = prefs[Keys.SHOW_WEEK_NUMBERS] ?: true,
          showSecondaryTimeZone = prefs[Keys.SHOW_SECONDARY_TZ] ?: false,
          secondaryTimeZoneId = prefs[Keys.SECONDARY_TZ_ID]?.takeIf { it.isNotBlank() } ?: "UTC",
        )
      val next = transform(current)
      prefs[Keys.THEME_MODE] = next.themePreference.name
      prefs[Keys.WEEK_START_DAY] =
        next.weekStartDay.coerceIn(java.util.Calendar.SUNDAY, java.util.Calendar.SATURDAY)
      prefs[Keys.DEFAULT_DURATION_MIN] = next.defaultDurationMinutes
      prefs[Keys.DEFAULT_REMINDER_MIN] = next.defaultReminderMinutes
      prefs[Keys.NATIVE_SYNC_ENABLED] = next.nativeSyncEnabled
      prefs[Keys.REMINDERS_ENABLED] = next.remindersEnabled
      prefs[Keys.BACKGROUND_SYNC_ENABLED] = next.backgroundSyncEnabled
      prefs[Keys.SYNC_INTERVAL_MINUTES] = next.syncIntervalMinutes.coerceAtLeast(15)
      prefs[Keys.SHOW_ALL_ACCOUNTS] = next.showAllAccounts
      prefs[Keys.SHOW_WEEK_NUMBERS] = next.showWeekNumbers
      prefs[Keys.SHOW_SECONDARY_TZ] = next.showSecondaryTimeZone
      prefs[Keys.SECONDARY_TZ_ID] = next.secondaryTimeZoneId.ifBlank { "UTC" }
    }
  }
}
