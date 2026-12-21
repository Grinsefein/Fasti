package com.lateinlabs.chronoself.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncDisabled
import androidx.compose.material.icons.filled.ViewWeek
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.AppPreferences
import com.lateinlabs.chronoself.data.model.DateFormatters
import com.lateinlabs.chronoself.data.model.ServerConfig
import com.lateinlabs.chronoself.data.model.SyncStatus
import com.lateinlabs.chronoself.data.model.ThemePreference
import com.lateinlabs.chronoself.data.model.TimeZoneOptions
import com.lateinlabs.chronoself.data.nativecal.ColorDiagnosticReport
import com.lateinlabs.chronoself.data.nativecal.DeviceCalendarTarget
import com.lateinlabs.chronoself.data.nativecal.RecoveryProgressState
import com.lateinlabs.chronoself.ui.components.LocalThemeRevealController
import com.lateinlabs.chronoself.ui.components.RecoverDeviceEventsDialog
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import java.util.Calendar
import kotlinx.coroutines.launch

private val WEEK_DAY_OPTIONS =
  listOf(
    Calendar.SUNDAY to "Sun",
    Calendar.MONDAY to "Mon",
    Calendar.TUESDAY to "Tue",
    Calendar.WEDNESDAY to "Wed",
    Calendar.THURSDAY to "Thu",
    Calendar.FRIDAY to "Fri",
    Calendar.SATURDAY to "Sat",
  )

private fun fullDayName(day: Int): String =
  when (day) {
    Calendar.SUNDAY -> "Sunday"
    Calendar.MONDAY -> "Monday"
    Calendar.TUESDAY -> "Tuesday"
    Calendar.WEDNESDAY -> "Wednesday"
    Calendar.THURSDAY -> "Thursday"
    Calendar.FRIDAY -> "Friday"
    Calendar.SATURDAY -> "Saturday"
    else -> "Sunday"
  }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
  preferences: AppPreferences,
  activeAccount: AccountProfile,
  serverConfig: ServerConfig,
  syncStatus: SyncStatus,
  pendingCount: Int,
  calendars: List<CalendarEntity>,
  hasNativeCalendarPermissions: Boolean,
  nativeSyncSummary: String?,
  isTestingHealth: Boolean,
  healthResult: String?,
  isAuthenticating: Boolean,
  authError: String?,
  onUpdatePreferences: ((AppPreferences) -> AppPreferences) -> Unit,
  onPermissionResult: (Boolean) -> Unit,
  onSyncNativeNow: () -> Unit,
  onRestoreDeviceCalendars: () -> Unit = {},
  recoverableDeviceEventCount: Int = 0,
  recoveryProgress: RecoveryProgressState = RecoveryProgressState(),
  colorDiagnostic: ColorDiagnosticReport? = null,
  isInspectingColors: Boolean = false,
  onInspectColors: (Long?) -> Unit = {},
  onLoadWritableNativeCalendars: suspend () -> List<DeviceCalendarTarget> = { emptyList() },
  onMoveBackToNativeCalendar: (Long?, Boolean, Boolean) -> Unit = { _, _, _ -> },
  onCancelRecovery: () -> Unit = {},
  onClearRecoveryProgress: () -> Unit = {},
  onOpenBookings: () -> Unit = {},
  onTestHealth: (String) -> Unit,
  onConnectServer: (url: String, email: String, password: String, name: String, isRegister: Boolean) -> Unit,
  onDisconnectServer: () -> Unit,
  onSyncNow: () -> Unit,
  onToggleAutoSync: (Boolean) -> Unit,
  onManageCalendar: (CalendarEntity) -> Unit,
  onImportIcs: (uri: Uri, targetCalendarId: String?) -> Unit,
  onExportCalendarIcs: (CalendarEntity?) -> Unit,
  onBack: () -> Unit,
) {
  BackHandler(onBack = onBack)

  val context = LocalContext.current
  var permissionGranted by remember(hasNativeCalendarPermissions) {
    mutableStateOf(hasNativeCalendarPermissions)
  }
  var notifPermissionGranted by remember {
    mutableStateOf(
      Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
    )
  }
  var importTargetCalId by remember(calendars) {
    mutableStateOf(calendars.firstOrNull { it.canCreate }?.id ?: calendars.firstOrNull()?.id)
  }

  var serverUrl by remember(serverConfig.serverUrl) {
    mutableStateOf(serverConfig.serverUrl.ifBlank { "http://10.0.2.2:8080" })
  }
  var email by remember(serverConfig.userEmail) {
    mutableStateOf(if (serverConfig.isConnected) serverConfig.userEmail else "")
  }
  var password by remember { mutableStateOf("") }
  var displayName by remember { mutableStateOf("") }
  var isRegisterMode by remember { mutableStateOf(false) }
  var showPassword by remember { mutableStateOf(false) }
  var showSecondaryTzPicker by remember { mutableStateOf(false) }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
      val granted =
        result[Manifest.permission.READ_CALENDAR] == true &&
          result[Manifest.permission.WRITE_CALENDAR] == true
      permissionGranted = granted
      onPermissionResult(granted)
      if (granted) {
        onUpdatePreferences { it.copy(nativeSyncEnabled = true) }
        onSyncNativeNow()
      }
    }

  val notifPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      notifPermissionGranted = granted
      onUpdatePreferences { it.copy(remindersEnabled = granted) }
    }

  val icsImportLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) {
        onImportIcs(uri, importTargetCalId)
      }
    }

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("Settings", style = MaterialTheme.typography.titleLarge) },
        navigationIcon = {
          IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = stringResource(R.string.cd_back),
            )
          }
        },
      )
    },
    modifier = Modifier.fillMaxSize().testTag("settings_screen"),
  ) { innerPadding ->
    Column(
      modifier =
        Modifier.fillMaxSize()
          .padding(innerPadding)
          .navigationBarsPadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // Temporary recovery card: move previously captured on-device entries back to a real calendar
      val recoveryScope = rememberCoroutineScope()
      var showMoveBackDialog by remember { mutableStateOf(false) }
      var isLoadingMoveBackTargets by remember { mutableStateOf(false) }
      var moveBackTargets by remember { mutableStateOf<List<DeviceCalendarTarget>>(emptyList()) }
      if (showMoveBackDialog) {
        RecoverDeviceEventsDialog(
          recoverableCount = recoverableDeviceEventCount,
          targets = moveBackTargets,
          progress = recoveryProgress,
          colorDiagnostic = colorDiagnostic,
          isInspectingColors = isInspectingColors,
          isLoadingTargets = isLoadingMoveBackTargets,
          onInspectColors = onInspectColors,
          onConfirmMoveBack = onMoveBackToNativeCalendar,
          onCancel = onCancelRecovery,
          onDismiss = {
            showMoveBackDialog = false
            if (!recoveryProgress.isRunning) {
              onClearRecoveryProgress()
            }
          },
        )
      }
      SettingsSectionCard(title = "Temporary Recovery · On-Device Entries") {
        Text(
          text =
            if (recoverableDeviceEventCount > 0) {
              "Found $recoverableDeviceEventCount stored on-device event(s) in ChronoSelf. Copy them back into your real Calendar app in fast batches — nothing is deleted here."
            } else {
              "Restore any previously re-tagged on-device calendar back to your native Calendar app."
            },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!permissionGranted) {
          Button(
            onClick = {
              permissionLauncher.launch(
                arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
              )
            },
            modifier = Modifier.fillMaxWidth().testTag("temp_recovery_grant_permission"),
          ) {
            Text("Grant Calendar Permissions to Recover")
          }
        } else if (recoveryProgress.isRunning) {
          val pct =
            if (recoveryProgress.total > 0) (recoveryProgress.fraction * 100f).toInt().coerceIn(0, 100)
            else 0
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = recoveryProgress.phase.ifBlank { "Recovering…" },
              style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
              modifier = Modifier.weight(1f),
            )
            if (recoveryProgress.total > 0) {
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "${recoveryProgress.processed}/${recoveryProgress.total} ($pct%)",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
              )
            }
          }
          if (recoveryProgress.total == 0) {
            LinearProgressIndicator(
              modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
            )
          } else {
            LinearProgressIndicator(
              progress = { recoveryProgress.fraction },
              modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            )
          }
          Text(
            text =
              "${recoveryProgress.movedEvents} copied · ${recoveryProgress.skippedDuplicates} skipped · ${recoveryProgress.failedEvents} failed",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = { showMoveBackDialog = true },
              modifier = Modifier.weight(1f).testTag("temp_view_recovery_progress_button"),
            ) {
              Text("View Progress")
            }
            TextButton(
              onClick = onCancelRecovery,
              modifier = Modifier.testTag("temp_cancel_recovery_button"),
            ) {
              Text("Cancel")
            }
          }
        } else {
          Button(
            onClick = {
              if (recoverableDeviceEventCount > 0) {
                onClearRecoveryProgress()
                moveBackTargets = emptyList()
                isLoadingMoveBackTargets = true
                showMoveBackDialog = true
                recoveryScope.launch {
                  moveBackTargets = onLoadWritableNativeCalendars()
                  isLoadingMoveBackTargets = false
                }
              } else {
                onRestoreDeviceCalendars()
              }
            },
            modifier = Modifier.fillMaxWidth().testTag("temp_move_back_to_native_button"),
          ) {
            Text(
              if (recoverableDeviceEventCount > 0) {
                "Move $recoverableDeviceEventCount Entries Back to Real Calendar"
              } else {
                "Restore On-Device Calendars"
              }
            )
          }
        }
        if (nativeSyncSummary != null && !recoveryProgress.isRunning) {
          Text(
            text = nativeSyncSummary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      // Section 1: General Calendar Preferences
      SettingsSectionCard(title = "General Calendar") {
        Text("Theme", style = MaterialTheme.typography.labelLarge)
        val themeReveal = LocalThemeRevealController.current
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          ThemePreference.entries.forEach { pref ->
            var chipCenter by remember { mutableStateOf<Offset?>(null) }
            FilterChip(
              selected = preferences.themePreference == pref,
              onClick = {
                if (preferences.themePreference != pref) {
                  themeReveal?.prepareTransition(chipCenter)
                }
                onUpdatePreferences { it.copy(themePreference = pref) }
              },
              label = { Text(pref.label) },
              modifier =
                Modifier.onGloballyPositioned { coords ->
                    chipCenter = coords.boundsInRoot().center
                  }
                  .testTag("theme_chip_${pref.name.lowercase()}"),
            )
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("Start of the week", style = MaterialTheme.typography.labelLarge)
          Text(
            text = "Week & Month views start on ${fullDayName(preferences.weekStartDay)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            WEEK_DAY_OPTIONS.forEach { (calDay, shortLabel) ->
              FilterChip(
                selected = preferences.weekStartDay == calDay,
                onClick = { onUpdatePreferences { it.copy(weekStartDay = calDay) } },
                label = { Text(shortLabel) },
                modifier = Modifier.testTag("week_start_day_$calDay"),
              )
            }
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Text("Default event duration", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(30, 60, 90, 120).forEach { mins ->
            FilterChip(
              selected = preferences.defaultDurationMinutes == mins,
              onClick = { onUpdatePreferences { it.copy(defaultDurationMinutes = mins) } },
              label = { Text("$mins min") },
            )
          }
        }

        Text("Default reminder", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(0 to "None", 10 to "10 min", 15 to "15 min", 30 to "30 min").forEach { (mins, label) ->
            FilterChip(
              selected = preferences.defaultReminderMinutes == mins,
              onClick = { onUpdatePreferences { it.copy(defaultReminderMinutes = mins) } },
              label = { Text(label) },
            )
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(
              imageVector = Icons.Filled.NotificationsActive,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
              Text("Local reminder notifications", style = MaterialTheme.typography.bodyLarge)
              Text(
                text =
                  if (notifPermissionGranted) "Alerts include a 15-minute snooze action"
                  else "Notification permission required on Android 13+",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          Switch(
            checked = preferences.remindersEnabled && notifPermissionGranted,
            onCheckedChange = { enable ->
              if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notifPermissionGranted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
              } else {
                onUpdatePreferences { it.copy(remindersEnabled = enable) }
              }
            },
            modifier = Modifier.testTag("settings_reminders_switch"),
          )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(
              imageVector = Icons.Filled.ViewWeek,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
              Text("Show week numbers (KW)", style = MaterialTheme.typography.bodyLarge)
              Text(
                text = "Display ISO calendar weeks across grids and Schedule view",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          Switch(
            checked = preferences.showWeekNumbers,
            onCheckedChange = { enabled ->
              onUpdatePreferences { it.copy(showWeekNumbers = enabled) }
            },
            modifier = Modifier.testTag("settings_week_numbers_switch"),
          )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(
              imageVector = Icons.Filled.Public,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
              Text("Show secondary time zone", style = MaterialTheme.typography.bodyLarge)
              Text(
                text = "Adds a side-by-side DST-aware time column in Day & Week views",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          Switch(
            checked = preferences.showSecondaryTimeZone,
            onCheckedChange = { enabled ->
              onUpdatePreferences { it.copy(showSecondaryTimeZone = enabled) }
            },
            modifier = Modifier.testTag("settings_secondary_tz_switch"),
          )
        }

        if (preferences.showSecondaryTimeZone) {
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { showSecondaryTzPicker = true }
                .padding(horizontal = 8.dp, vertical = 10.dp)
                .testTag("settings_secondary_tz_picker"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("Secondary time zone", style = MaterialTheme.typography.labelLarge)
              Text(
                text = TimeZoneOptions.displayLabel(preferences.secondaryTimeZoneId),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            Text(
              text = "Change",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Row(
          modifier =
            Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .clickable { onOpenBookings() }
              .padding(horizontal = 8.dp, vertical = 10.dp)
              .testTag("settings_open_bookings_row"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(
              imageVector = Icons.Filled.EventAvailable,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
              Text("Appointment schedules", style = MaterialTheme.typography.bodyLarge)
              Text(
                text = "Configure booking windows, buffers, and shareable links",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          Text(
            text = "Manage",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      // Section 2: Unified Self-Hosted Server & Account Settings
      SettingsSectionCard(title = "Self-Hosted Server & Account") {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surface,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector =
                  when {
                    !activeAccount.isConnected -> Icons.Filled.CloudQueue
                    syncStatus is SyncStatus.Error -> Icons.Filled.CloudOff
                    else -> Icons.Filled.CloudDone
                  },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = if (activeAccount.isConnected) activeAccount.userEmail else "Local offline workspace",
                  style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(
                  text =
                    when {
                      !activeAccount.isConnected -> "Offline-only until you connect a ChronoSelf server"
                      syncStatus is SyncStatus.Synced ->
                        "${activeAccount.serverUrl} • ${DateFormatters.formatRelativeSync(syncStatus.lastSyncMillis)}"
                      syncStatus is SyncStatus.Error -> "${activeAccount.serverUrl} • ${syncStatus.message}"
                      else -> "${activeAccount.serverUrl} • $pendingCount pending changes"
                    },
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }

            if (activeAccount.isConnected) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text("Auto-sync edits", style = MaterialTheme.typography.bodyMedium)
                Switch(
                  checked = activeAccount.autoSyncEnabled,
                  onCheckedChange = onToggleAutoSync,
                  modifier = Modifier.testTag("settings_auto_sync_switch"),
                )
              }
              if (!activeAccount.autoSyncEnabled) {
                Surface(
                  shape = RoundedCornerShape(12.dp),
                  color = MaterialTheme.colorScheme.errorContainer,
                  modifier = Modifier.fillMaxWidth().testTag("auto_sync_deactivated_banner"),
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Filled.SyncDisabled,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.onErrorContainer,
                      modifier = Modifier.size(18.dp),
                    )
                    Text(
                      text = "Auto-sync is deactivated — changes won't sync automatically until you re-enable it or tap Sync Now.",
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                  }
                }
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text("Periodic background sync", style = MaterialTheme.typography.bodyMedium)
                Switch(
                  checked = preferences.backgroundSyncEnabled,
                  onCheckedChange = { enabled ->
                    onUpdatePreferences { it.copy(backgroundSyncEnabled = enabled) }
                  },
                  modifier = Modifier.testTag("settings_bg_sync_switch"),
                )
              }
              if (preferences.backgroundSyncEnabled) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  listOf(15 to "15m", 30 to "30m", 60 to "1h", 360 to "6h").forEach { (mins, label) ->
                    FilterChip(
                      selected = preferences.syncIntervalMinutes == mins,
                      onClick = { onUpdatePreferences { it.copy(syncIntervalMinutes = mins) } },
                      label = { Text(label) },
                    )
                  }
                }
              }
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                  onClick = onSyncNow,
                  modifier = Modifier.weight(1f).testTag("settings_sync_now_button"),
                ) {
                  Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(modifier = Modifier.width(6.dp))
                  Text("Sync Now")
                }
                OutlinedButton(
                  onClick = onDisconnectServer,
                  modifier = Modifier.testTag("settings_disconnect_button"),
                ) {
                  Text("Use Local")
                }
              }
            }
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Text(
          text = if (activeAccount.isConnected) "Connect or switch server account" else "Connect self-hosted server",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        )

        OutlinedTextField(
          value = serverUrl,
          onValueChange = { serverUrl = it },
          label = { Text("Server URL") },
          placeholder = { Text("https://cal.yourdomain.com") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("server_url_input"),
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          TextButton(
            onClick = { onTestHealth(serverUrl) },
            enabled = !isTestingHealth && serverUrl.isNotBlank(),
            modifier = Modifier.testTag("test_health_button"),
          ) {
            if (isTestingHealth) {
              CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              Spacer(modifier = Modifier.width(6.dp))
            }
            Text("Test Connection")
          }
          if (healthResult != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
              Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint =
                  if (healthResult.startsWith("Reachable")) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text = healthResult,
                style = MaterialTheme.typography.bodySmall,
                color =
                  if (healthResult.startsWith("Reachable")) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.error,
              )
            }
          }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = !isRegisterMode,
            onClick = { isRegisterMode = false },
            label = { Text("Sign in") },
          )
          FilterChip(
            selected = isRegisterMode,
            onClick = { isRegisterMode = true },
            label = { Text("Create account") },
          )
        }

        if (isRegisterMode) {
          OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it },
            label = { Text("Display name") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("server_name_input"),
          )
        }

        OutlinedTextField(
          value = email,
          onValueChange = { email = it },
          label = { Text("Email") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("server_email_input"),
        )

        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("Password") },
          singleLine = true,
          visualTransformation =
            if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
          trailingIcon = {
            IconButton(onClick = { showPassword = !showPassword }) {
              Icon(
                imageVector =
                  if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                contentDescription = "Toggle password visibility",
              )
            }
          },
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("server_password_input"),
        )

        if (authError != null) {
          Text(
            text = authError,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }

        Button(
          onClick = { onConnectServer(serverUrl, email, password, displayName, isRegisterMode) },
          enabled = !isAuthenticating && serverUrl.isNotBlank() && email.isNotBlank() && password.length >= (if (isRegisterMode) 8 else 1),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("server_connect_button"),
        ) {
          if (isAuthenticating) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(modifier = Modifier.width(8.dp))
          }
          Text(if (isRegisterMode) "Register & Sync" else "Sign In & Sync")
        }

        Text(
          text =
            "Self-host guide: run ./setup.sh inside /server to launch Docker + the standalone auth-gated browser PWA.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      // Section 3: Native Android Calendar Integration (CalendarContract)
      SettingsSectionCard(title = "Native Android Calendar Sync") {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Filled.CalendarMonth,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
          )
          Spacer(modifier = Modifier.width(10.dp))
          Text(
            text = "Two-way CalendarContract integration",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          )
        }
        Text(
          text =
            "Registers each logged-in ChronoSelf account in Android's Account Manager so its calendars appear natively in the system Calendar app. On-device calendars are mirrored as read-only and never overwritten.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!permissionGranted) {
          Button(
            onClick = {
              permissionLauncher.launch(
                arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
              )
            },
            modifier = Modifier.fillMaxWidth().testTag("grant_native_calendar_permission"),
          ) {
            Text("Grant Calendar Permissions")
          }
        } else {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text("Enable two-way native sync", style = MaterialTheme.typography.bodyLarge)
            Switch(
              checked = preferences.nativeSyncEnabled,
              onCheckedChange = { enabled ->
                onUpdatePreferences { it.copy(nativeSyncEnabled = enabled) }
                if (enabled) onSyncNativeNow()
              },
              modifier = Modifier.testTag("toggle_native_sync"),
            )
          }
          OutlinedButton(
            onClick = onSyncNativeNow,
            modifier = Modifier.fillMaxWidth().testTag("sync_native_now_button"),
          ) {
            Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Sync Native Calendars Now")
          }
          OutlinedButton(
            onClick = onRestoreDeviceCalendars,
            modifier = Modifier.fillMaxWidth().testTag("restore_device_calendars_button"),
          ) {
            Text("Restore On-Device Calendars")
          }
        }

        if (nativeSyncSummary != null) {
          Text(
            text = nativeSyncSummary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      // Section 4: Calendars & Granular Sharing
      SettingsSectionCard(title = "Calendars & Sharing") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Show all accounts' calendars", style = MaterialTheme.typography.bodyLarge)
            Text(
              text = "Display events from every registered sync account in your views",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Spacer(modifier = Modifier.width(8.dp))
          Switch(
            checked = preferences.showAllAccounts,
            onCheckedChange = { enabled ->
              onUpdatePreferences { it.copy(showAllAccounts = enabled) }
            },
            modifier = Modifier.testTag("settings_show_all_accounts_switch"),
          )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(
          text = "Tap any calendar to customize its name, color, permissions, and sharing links.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        calendars.forEach { cal ->
          val accent = EventColorOption.fromKey(cal.colorKey).accent
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { onManageCalendar(cal) }
                .padding(horizontal = 8.dp, vertical = 10.dp)
                .testTag("settings_calendar_${cal.id}"),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(accent))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(cal.name, style = MaterialTheme.typography.bodyLarge)
              Text(
                text =
                  buildString {
                    append(cal.resolvedShareRole().label)
                    if (cal.isDefault) append(" • Default")
                    if (!cal.publicSlug.isNullOrBlank()) append(" • Public link active")
                  },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Icon(
              imageVector = Icons.Filled.ManageAccounts,
              contentDescription = "Manage and share ${cal.name}",
              tint = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }

      // Section 5: Full .ics Import & Export
      SettingsSectionCard(title = "Import & Export (.ics)") {
        Text(
          text = "Import standard iCalendar files into any editable calendar or export your schedule for backup.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val editableCalendars = calendars.filter { it.canCreate }
        if (editableCalendars.isNotEmpty()) {
          Text("Import destination", style = MaterialTheme.typography.labelLarge)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            editableCalendars.forEach { cal ->
              FilterChip(
                selected = importTargetCalId == cal.id,
                onClick = { importTargetCalId = cal.id },
                label = { Text(cal.name) },
              )
            }
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          Button(
            onClick = { icsImportLauncher.launch(arrayOf("text/calendar", "*/*")) },
            enabled = editableCalendars.isNotEmpty(),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).testTag("settings_import_ics_button"),
          ) {
            Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Import .ics")
          }
          OutlinedButton(
            onClick = { onExportCalendarIcs(null) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).testTag("settings_export_ics_button"),
          ) {
            Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Export all")
          }
        }
        if (calendars.isNotEmpty()) {
          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            calendars.filter { it.canExport }.forEach { cal ->
              FilterChip(
                selected = false,
                onClick = { onExportCalendarIcs(cal) },
                label = { Text("Export ${cal.name}") },
                leadingIcon = {
                  Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                },
              )
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(16.dp))
    }
  }

  if (showSecondaryTzPicker) {
    TimeZonePickerDialog(
      selectedZoneId = preferences.secondaryTimeZoneId,
      onSelect = { zoneId ->
        onUpdatePreferences { it.copy(secondaryTimeZoneId = zoneId) }
        showSecondaryTzPicker = false
      },
      onDismiss = { showSecondaryTzPicker = false },
    )
  }
}

@Composable
private fun SettingsSectionCard(
  title: String,
  content: @Composable () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(22.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.primary,
      )
      content()
    }
  }
}
