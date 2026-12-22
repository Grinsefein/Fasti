package com.lateinlabs.chronoself

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lateinlabs.chronoself.data.model.AppScreen
import com.lateinlabs.chronoself.data.model.CalendarViewMode
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.ThemePreference
import com.lateinlabs.chronoself.data.notifications.ReminderReceiver
import com.lateinlabs.chronoself.data.account.ChronoAuthenticatorService
import com.lateinlabs.chronoself.ui.CalendarUiState
import com.lateinlabs.chronoself.ui.CalendarViewModel
import com.lateinlabs.chronoself.ui.components.AccountSwitcherDialog
import com.lateinlabs.chronoself.ui.components.CalendarDrawerContent
import com.lateinlabs.chronoself.ui.components.CalendarDrawerItems
import com.lateinlabs.chronoself.ui.components.CalendarTopBar
import com.lateinlabs.chronoself.ui.components.CreateCalendarDialog
import com.lateinlabs.chronoself.ui.components.ExpressiveSpeedDialFab
import com.lateinlabs.chronoself.data.nativecal.DeviceCalendarTarget
import com.lateinlabs.chronoself.ui.components.InlineMonthPicker
import com.lateinlabs.chronoself.ui.components.QuickSlotActionDialog
import com.lateinlabs.chronoself.ui.components.RecoverDeviceEventsDialog
import com.lateinlabs.chronoself.ui.components.ThemeRevealHost
import com.lateinlabs.chronoself.ui.screens.BinScreen
import com.lateinlabs.chronoself.ui.screens.BookingSchedulesScreen
import com.lateinlabs.chronoself.ui.screens.EventComposerScreen
import com.lateinlabs.chronoself.ui.screens.EventDetailContent
import com.lateinlabs.chronoself.ui.screens.EventDetailSheet
import com.lateinlabs.chronoself.ui.screens.SearchOverlay
import com.lateinlabs.chronoself.ui.screens.SettingsScreen
import com.lateinlabs.chronoself.ui.screens.ShareCalendarSheet
import com.lateinlabs.chronoself.ui.theme.ChronoSelfTheme
import com.lateinlabs.chronoself.ui.views.MonthGridView
import com.lateinlabs.chronoself.ui.views.ScheduleView
import com.lateinlabs.chronoself.ui.views.TimeGridView
import com.lateinlabs.chronoself.ui.views.YearGridView
import com.lateinlabs.chronoself.widget.AgendaWidgetProvider
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val launchEventId = intent?.getStringExtra(ReminderReceiver.EXTRA_OPEN_EVENT_ID)
    val launchQuickAdd = intent?.getBooleanExtra(AgendaWidgetProvider.EXTRA_QUICK_ADD, false) == true
    val launchAccountDialog =
      intent?.getBooleanExtra(ChronoAuthenticatorService.EXTRA_OPEN_ACCOUNT_DIALOG, false) == true
    val incomingIcsUri: Uri? =
      when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND ->
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
          } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
          }
        else -> null
      }

    setContent {
      val vm: CalendarViewModel = viewModel()
      val state by vm.uiState.collectAsStateWithLifecycle()
      var pendingIcsImport by remember(incomingIcsUri) { mutableStateOf(incomingIcsUri) }
      LaunchedEffect(launchEventId, launchQuickAdd, launchAccountDialog) {
        if (!launchEventId.isNullOrBlank()) {
          vm.openEventDetailById(launchEventId)
        } else if (launchQuickAdd) {
          vm.openNewDraft(EventType.EVENT)
        } else if (launchAccountDialog) {
          vm.openAccountDialog()
        }
      }
      val darkTheme =
        when (state.preferences.themePreference) {
          ThemePreference.SYSTEM -> isSystemInDarkTheme()
          ThemePreference.LIGHT -> false
          ThemePreference.DARK -> true
        }
      ThemeRevealHost(darkTheme = darkTheme) {
        ChronoSelfTheme(darkTheme = darkTheme) {
          ChronoSelfApp(viewModel = vm)
          val icsUri = pendingIcsImport
          if (icsUri != null) {
            AlertDialog(
              onDismissRequest = { pendingIcsImport = null },
              title = { Text("Import calendar (.ics)?") },
              text = { Text("Import events from the opened calendar file into your default calendar?") },
              confirmButton = {
                TextButton(
                  onClick = {
                    vm.importIcsUri(icsUri, state.calendars.firstOrNull { it.isDefault }?.id)
                    pendingIcsImport = null
                  }
                ) { Text("Import") }
              },
              dismissButton = {
                TextButton(onClick = { pendingIcsImport = null }) { Text("Cancel") }
              },
            )
          }
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
  }
}

@Composable
fun ChronoSelfApp(viewModel: CalendarViewModel = viewModel()) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val drawerState = rememberDrawerState(DrawerValue.Closed)
  val scope = rememberCoroutineScope()
  val snackbarHostState = remember { SnackbarHostState() }
  var fabExpanded by remember { mutableStateOf(false) }

  LaunchedEffect(state.snackbarMessage) {
    val msg = state.snackbarMessage
    if (msg != null) {
      snackbarHostState.showSnackbar(msg)
      viewModel.consumeSnackbar()
    }
  }

  BackHandler(enabled = drawerState.isOpen || fabExpanded || state.isMonthPickerExpanded) {
    when {
      fabExpanded -> fabExpanded = false
      drawerState.isOpen -> scope.launch { drawerState.close() }
      state.isMonthPickerExpanded -> viewModel.closeMonthPicker()
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val isExpandedLayout = maxWidth >= 840.dp

    if (isExpandedLayout && state.currentScreen == AppScreen.CALENDAR) {
      // Tablet / Expanded Split-Pane Layout: Persistent Sidebar + Calendar + Supporting Detail Pane
      Row(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Surface(
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier.width(304.dp).fillMaxHeight(),
        ) {
          Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()),
          ) {
            InlineMonthPicker(
              selectedDate = state.selectedDate,
              weekStartDay = state.preferences.weekStartDay,
              visibleEvents = state.visibleEvents,
              serverConfig = state.serverConfig,
              syncStatus = state.syncStatus,
              onSelectDate = viewModel::selectDate,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            CalendarDrawerItems(
              activeScreen = state.currentScreen,
              activeViewMode = state.viewMode,
              binCount = state.deletedEvents.size,
              calendars = state.calendars,
              serverConfig = state.serverConfig,
              accounts = state.accounts,
              activeAccount = state.activeAccount,
              showAllAccounts = state.preferences.showAllAccounts,
              onSelectViewMode = viewModel::setViewMode,
              onOpenBookings = { viewModel.navigateTo(AppScreen.BOOKINGS) },
              onOpenBin = { viewModel.navigateTo(AppScreen.BIN) },
              onToggleCalendar = viewModel::toggleCalendarVisibility,
              onManageCalendar = viewModel::openShareCalendar,
              onOpenCreateCalendar = viewModel::openCreateCalendarDialog,
            )
          }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
          CalendarWorkspaceScaffold(
            state = state,
            snackbarHostState = snackbarHostState,
            fabExpanded = fabExpanded,
            isExpandedLayout = true,
            onToggleFab = { fabExpanded = !fabExpanded },
            onDismissFab = { fabExpanded = false },
            onOpenDrawer = {},
            viewModel = viewModel,
          )
        }

        AnimatedVisibility(
          visible = state.detailEvent != null,
          enter = expandHorizontally() + fadeIn(),
          exit = shrinkHorizontally() + fadeOut(),
        ) {
          val ev = state.detailEvent
          if (ev != null) {
            Row(modifier = Modifier.fillMaxHeight()) {
              VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
              Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.width(340.dp).fillMaxHeight().statusBarsPadding(),
              ) {
                EventDetailContent(
                  event = ev,
                  occurrenceDay = state.detailOccurrenceDay,
                  calendars = state.calendars,
                  showCloseButton = true,
                  onDismiss = viewModel::closeEventDetail,
                  onEdit = { singleOnly -> viewModel.openEditDraft(ev, singleOnly) },
                  onEditFollowing = { viewModel.openEditDraft(ev, singleOccurrenceOnly = false, editFollowingOnly = true) },
                  onToggleStar = { viewModel.toggleStarred(ev) },
                  onToggleTask = { viewModel.toggleTaskCompleted(ev) },
                  onDeleteAll = { viewModel.deleteEvent(ev) },
                  onDeleteSingleOccurrence = { day -> viewModel.deleteSingleOccurrence(ev, day) },
                  onDeleteFollowing = { day -> viewModel.deleteFollowingOccurrences(ev, day) },
                  onRsvp = { status -> viewModel.submitRsvp(ev, status) },
                )
              }
            }
          }
        }
      }
    } else {
      // Compact / Phone Layout with Modal Drawer
      ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = state.currentScreen == AppScreen.CALENDAR || state.currentScreen == AppScreen.BIN,
        drawerContent = {
          CalendarDrawerContent(
            activeScreen = state.currentScreen,
            activeViewMode = state.viewMode,
            binCount = state.deletedEvents.size,
            calendars = state.calendars,
            serverConfig = state.serverConfig,
            accounts = state.accounts,
            activeAccount = state.activeAccount,
            showAllAccounts = state.preferences.showAllAccounts,
            onSelectViewMode = { mode ->
              viewModel.setViewMode(mode)
              scope.launch { drawerState.close() }
            },
            onOpenBookings = {
              scope.launch { drawerState.close() }
              viewModel.navigateTo(AppScreen.BOOKINGS)
            },
            onOpenBin = {
              scope.launch { drawerState.close() }
              viewModel.navigateTo(AppScreen.BIN)
            },
            onToggleCalendar = viewModel::toggleCalendarVisibility,
            onManageCalendar = { cal ->
              scope.launch { drawerState.close() }
              viewModel.openShareCalendar(cal)
            },
            onOpenCreateCalendar = {
              scope.launch { drawerState.close() }
              viewModel.openCreateCalendarDialog()
            },
          )
        },
      ) {
        val emphasizedEasing = remember { CubicBezierEasing(0.2f, 0f, 0f, 1f) }
        AnimatedContent(
          targetState = state.currentScreen,
          transitionSpec = {
            val enteringCalendar = targetState == AppScreen.CALENDAR
            val enter =
              fadeIn(tween(240, easing = emphasizedEasing)) +
                slideInHorizontally(
                  animationSpec = tween(280, easing = emphasizedEasing),
                  initialOffsetX = { if (enteringCalendar) -it / 6 else it / 5 },
                ) +
                scaleIn(
                  initialScale = 0.97f,
                  animationSpec = tween(280, easing = emphasizedEasing),
                )
            val exit =
              fadeOut(tween(170, easing = emphasizedEasing)) +
                slideOutHorizontally(
                  animationSpec = tween(240, easing = emphasizedEasing),
                  targetOffsetX = { if (enteringCalendar) it / 5 else -it / 6 },
                )
            enter togetherWith exit
          },
          label = "top_level_screen",
        ) { screen ->
          when (screen) {
            AppScreen.CALENDAR ->
              CalendarWorkspaceScaffold(
                state = state,
                snackbarHostState = snackbarHostState,
                fabExpanded = fabExpanded,
                isExpandedLayout = false,
                onToggleFab = { fabExpanded = !fabExpanded },
                onDismissFab = { fabExpanded = false },
                onOpenDrawer = { scope.launch { drawerState.open() } },
                viewModel = viewModel,
              )

            AppScreen.SETTINGS ->
              SettingsScreen(
                preferences = state.preferences,
                activeAccount = state.activeAccount,
                serverConfig = state.serverConfig,
                syncStatus = state.syncStatus,
                pendingCount = state.pendingCount,
                calendars = state.calendars,
                hasNativeCalendarPermissions = state.hasNativeCalendarPermissions,
                nativeSyncSummary = state.nativeSyncSummary,
                isTestingHealth = state.isTestingHealth,
                healthResult = state.healthCheckResult,
                isAuthenticating = state.isAuthenticating,
                authError = state.authError,
                onUpdatePreferences = viewModel::updatePreferences,
                onPermissionResult = viewModel::onNativePermissionResult,
                onSyncNativeNow = viewModel::syncNativeNow,
                onRestoreDeviceCalendars = viewModel::restoreDeviceCalendarsNow,
                recoverableDeviceEventCount =
                  remember(state.calendars, state.allEvents) {
                    val devIds =
                      state.calendars
                        .filter { it.id.startsWith("device_") || it.kind == "device" }
                        .map { it.id }
                        .toSet()
                    state.allEvents.count { it.deletedAt == null && it.calendarId in devIds }
                  },
                recoveryProgress = viewModel.recoveryProgress.collectAsStateWithLifecycle().value,
                colorDiagnostic = state.colorDiagnostic,
                isInspectingColors = state.isInspectingColors,
                onInspectColors = viewModel::inspectDeviceColors,
                onLoadWritableNativeCalendars = viewModel::loadWritableNativeCalendars,
                onMoveBackToNativeCalendar = viewModel::moveEntriesBackToNativeCalendar,
                onCancelRecovery = viewModel::cancelRecovery,
                onClearRecoveryProgress = viewModel::clearRecoveryProgress,
                onOpenBookings = { viewModel.navigateTo(AppScreen.BOOKINGS) },
                onTestHealth = viewModel::testServerHealth,
                onConnectServer = viewModel::connectServer,
                onDisconnectServer = viewModel::disconnectServer,
                onSyncNow = viewModel::syncNow,
                onToggleAutoSync = viewModel::setAutoSync,
                onManageCalendar = viewModel::openShareCalendar,
                onImportIcs = viewModel::importIcsUri,
                onExportCalendarIcs = viewModel::exportCalendarIcs,
                onBack = { viewModel.navigateTo(AppScreen.CALENDAR) },
              )

            AppScreen.BOOKINGS ->
              BookingSchedulesScreen(
                schedules = state.appointmentSchedules,
                calendars = state.calendars,
                allEvents = state.allEvents,
                serverConfig = state.serverConfig,
                onSaveSchedule = viewModel::saveAppointmentSchedule,
                onToggleActive = viewModel::toggleAppointmentScheduleActive,
                onDeleteSchedule = viewModel::deleteAppointmentSchedule,
                onShowMessage = viewModel::showMessage,
                onBack = { viewModel.navigateTo(AppScreen.CALENDAR) },
              )

            AppScreen.BIN ->
              BinScreen(
                deletedEvents = state.deletedEvents,
                calendars = state.calendars,
                onRestoreEvent = viewModel::restoreEvent,
                onPermanentlyDeleteEvent = viewModel::permanentlyDeleteEvent,
                onEmptyBin = viewModel::emptyBin,
                onBack = { viewModel.navigateTo(AppScreen.CALENDAR) },
              )
          }
        }
      }
    }

    // Handle Settings/Bookings/Bin overlays when on expanded layout
    if (isExpandedLayout && state.currentScreen == AppScreen.SETTINGS) {
      SettingsScreen(
        preferences = state.preferences,
        activeAccount = state.activeAccount,
        serverConfig = state.serverConfig,
        syncStatus = state.syncStatus,
        pendingCount = state.pendingCount,
        calendars = state.calendars,
        hasNativeCalendarPermissions = state.hasNativeCalendarPermissions,
        nativeSyncSummary = state.nativeSyncSummary,
        isTestingHealth = state.isTestingHealth,
        healthResult = state.healthCheckResult,
        isAuthenticating = state.isAuthenticating,
        authError = state.authError,
        onUpdatePreferences = viewModel::updatePreferences,
        onPermissionResult = viewModel::onNativePermissionResult,
        onSyncNativeNow = viewModel::syncNativeNow,
        onRestoreDeviceCalendars = viewModel::restoreDeviceCalendarsNow,
        recoverableDeviceEventCount =
          remember(state.calendars, state.allEvents) {
            val devIds =
              state.calendars
                .filter { it.id.startsWith("device_") || it.kind == "device" }
                .map { it.id }
                .toSet()
            state.allEvents.count { it.deletedAt == null && it.calendarId in devIds }
          },
        recoveryProgress = viewModel.recoveryProgress.collectAsStateWithLifecycle().value,
        colorDiagnostic = state.colorDiagnostic,
        isInspectingColors = state.isInspectingColors,
        onInspectColors = viewModel::inspectDeviceColors,
        onLoadWritableNativeCalendars = viewModel::loadWritableNativeCalendars,
        onMoveBackToNativeCalendar = viewModel::moveEntriesBackToNativeCalendar,
        onCancelRecovery = viewModel::cancelRecovery,
        onClearRecoveryProgress = viewModel::clearRecoveryProgress,
        onOpenBookings = { viewModel.navigateTo(AppScreen.BOOKINGS) },
        onTestHealth = viewModel::testServerHealth,
        onConnectServer = viewModel::connectServer,
        onDisconnectServer = viewModel::disconnectServer,
        onSyncNow = viewModel::syncNow,
        onToggleAutoSync = viewModel::setAutoSync,
        onManageCalendar = viewModel::openShareCalendar,
        onImportIcs = viewModel::importIcsUri,
        onExportCalendarIcs = viewModel::exportCalendarIcs,
        onBack = { viewModel.navigateTo(AppScreen.CALENDAR) },
      )
    } else if (isExpandedLayout && state.currentScreen == AppScreen.BOOKINGS) {
      BookingSchedulesScreen(
        schedules = state.appointmentSchedules,
        calendars = state.calendars,
        allEvents = state.allEvents,
        serverConfig = state.serverConfig,
        onSaveSchedule = viewModel::saveAppointmentSchedule,
        onToggleActive = viewModel::toggleAppointmentScheduleActive,
        onDeleteSchedule = viewModel::deleteAppointmentSchedule,
        onShowMessage = viewModel::showMessage,
        onBack = { viewModel.navigateTo(AppScreen.CALENDAR) },
      )
    } else if (isExpandedLayout && state.currentScreen == AppScreen.BIN) {
      BinScreen(
        deletedEvents = state.deletedEvents,
        calendars = state.calendars,
        onRestoreEvent = viewModel::restoreEvent,
        onPermanentlyDeleteEvent = viewModel::permanentlyDeleteEvent,
        onEmptyBin = viewModel::emptyBin,
        onBack = { viewModel.navigateTo(AppScreen.CALENDAR) },
      )
    }

    val overlayEasing = remember { CubicBezierEasing(0.2f, 0f, 0f, 1f) }
    // Full-screen Search & Filter Overlay
    AnimatedVisibility(
      visible = state.searchState.isOpen,
      enter =
        fadeIn(tween(200, easing = overlayEasing)) +
          slideInVertically(tween(260, easing = overlayEasing)) { it / 14 } +
          scaleIn(initialScale = 0.96f, animationSpec = tween(260, easing = overlayEasing)),
      exit =
        fadeOut(tween(150, easing = overlayEasing)) +
          slideOutVertically(tween(200, easing = overlayEasing)) { it / 14 } +
          scaleOut(targetScale = 0.97f, animationSpec = tween(200, easing = overlayEasing)),
    ) {
      SearchOverlay(
        searchState = state.searchState,
        allEvents = state.allEvents,
        calendars = state.calendars,
        onQueryChange = viewModel::updateSearchQuery,
        onToggleType = viewModel::setSearchTypeFilter,
        onToggleStarred = viewModel::toggleSearchStarredOnly,
        onToggleCalendar = viewModel::setSearchCalendarFilter,
        onSelectEvent = { ev ->
          viewModel.closeSearch()
          viewModel.openEventDetail(ev)
        },
        onClose = viewModel::closeSearch,
      )
    }

    // Full-screen Event/Task/Focus Composer
    val draft = state.composerDraft
    AnimatedVisibility(
      visible = draft != null,
      enter =
        fadeIn(tween(220, easing = overlayEasing)) +
          slideInVertically(tween(300, easing = overlayEasing)) { it / 5 } +
          scaleIn(initialScale = 0.96f, animationSpec = tween(300, easing = overlayEasing)),
      exit =
        fadeOut(tween(160, easing = overlayEasing)) +
          slideOutVertically(tween(240, easing = overlayEasing)) { it / 5 },
    ) {
      if (draft != null) {
        EventComposerScreen(
          draft = draft,
          calendars =
            state.calendars
              .filter { if (draft.existingId == null) it.canCreate else it.canEdit }
              .ifEmpty { state.calendars },
          onUpdate = viewModel::updateDraft,
          onSave = viewModel::saveDraft,
          onClose = viewModel::closeComposer,
          onFindTime = viewModel::findTimeForDraft,
        )
      }
    }

    // Compact layout modal bottom sheet for Event Detail
    val detailEvent = state.detailEvent
    if (!isExpandedLayout && detailEvent != null) {
      EventDetailSheet(
        event = detailEvent,
        occurrenceDay = state.detailOccurrenceDay,
        calendars = state.calendars,
        onDismiss = viewModel::closeEventDetail,
        onEdit = { singleOnly -> viewModel.openEditDraft(detailEvent, singleOnly) },
        onEditFollowing = { viewModel.openEditDraft(detailEvent, singleOccurrenceOnly = false, editFollowingOnly = true) },
        onToggleStar = { viewModel.toggleStarred(detailEvent) },
        onToggleTask = { viewModel.toggleTaskCompleted(detailEvent) },
        onDeleteAll = { viewModel.deleteEvent(detailEvent) },
        onDeleteSingleOccurrence = { day -> viewModel.deleteSingleOccurrence(detailEvent, day) },
        onDeleteFollowing = { day -> viewModel.deleteFollowingOccurrences(detailEvent, day) },
        onRsvp = { status -> viewModel.submitRsvp(detailEvent, status) },
      )
    }
  }

  if (state.isAccountDialogOpen) {
    AccountSwitcherDialog(
      accounts = state.accounts,
      activeAccount = state.activeAccount,
      syncStatus = state.syncStatus,
      showAllAccounts = state.preferences.showAllAccounts,
      onToggleShowAllAccounts = { enabled ->
        viewModel.updatePreferences { it.copy(showAllAccounts = enabled) }
      },
      onSwitchAccount = viewModel::switchAccount,
      onRemoveAccount = viewModel::removeAccount,
      onOpenSettings = { viewModel.navigateTo(AppScreen.SETTINGS) },
      onSyncNow = viewModel::syncNow,
      onDismiss = viewModel::closeAccountDialog,
    )
  }

  val shareCal = state.shareTargetCalendar
  if (shareCal != null) {
    ShareCalendarSheet(
      calendar = shareCal,
      activeAccount = state.activeAccount,
      shares = state.calendarShares,
      links = state.calendarShareLinks,
      shareError = state.shareError,
      onUpdateCalendarDetails = viewModel::updateCalendarDetails,
      onAddShare = viewModel::addCalendarShare,
      onUpdateSharePermissions = viewModel::updateCalendarSharePermissions,
      onRemoveShare = viewModel::removeCalendarShare,
      onCreateShareLink = viewModel::createShareLink,
      onUpdateShareLink = viewModel::updateShareLink,
      onRegenerateShareLink = viewModel::regenerateShareLink,
      onDeleteShareLink = viewModel::deleteShareLink,
      onShowMessage = viewModel::showMessage,
      onDismiss = viewModel::closeShareCalendar,
    )
  }

  if (state.isCreateCalendarOpen) {
    CreateCalendarDialog(
      onCreate = viewModel::createCalendar,
      onDismiss = viewModel::closeCreateCalendarDialog,
    )
  }
}

@Composable
private fun CalendarWorkspaceScaffold(
  state: CalendarUiState,
  snackbarHostState: SnackbarHostState,
  fabExpanded: Boolean,
  isExpandedLayout: Boolean,
  onToggleFab: () -> Unit,
  onDismissFab: () -> Unit,
  onOpenDrawer: () -> Unit,
  viewModel: CalendarViewModel,
) {
  Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
      contentWindowInsets = WindowInsets(0, 0, 0, 0),
      snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
      Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        CalendarTopBar(
          selectedDate = state.selectedDate,
          weekStartDay = state.preferences.weekStartDay,
          isMonthPickerExpanded = !isExpandedLayout && state.isMonthPickerExpanded,
          visibleEvents = state.visibleEvents,
          serverConfig = state.serverConfig,
          syncStatus = state.syncStatus,
          onOpenDrawer = onOpenDrawer,
          onToggleMonthPicker = { if (!isExpandedLayout) viewModel.toggleMonthPicker() },
          onSelectDate = { day ->
            viewModel.selectDate(day)
            viewModel.closeMonthPicker()
          },
          onOpenSearch = viewModel::openSearch,
          onQuickExportIcs = { viewModel.exportCalendarIcs(null) },
          onJumpToToday = viewModel::jumpToToday,
          onOpenServerSheet = viewModel::openAccountDialog,
        )

        val recoverableDeviceCount =
          remember(state.calendars, state.allEvents) {
            val devIds =
              state.calendars
                .filter { it.id.startsWith("device_") || it.kind == "device" }
                .map { it.id }
                .toSet()
            state.allEvents.count { it.deletedAt == null && it.calendarId in devIds }
          }
        val bannerScope = rememberCoroutineScope()
        var recoveryBannerDismissed by remember { mutableStateOf(false) }
        var showRecoveryDialog by remember { mutableStateOf(false) }
        var isLoadingRecoveryTargets by remember { mutableStateOf(false) }
        var recoveryTargets by remember { mutableStateOf<List<DeviceCalendarTarget>>(emptyList()) }
        var pendingSlotAction by remember { mutableStateOf<Pair<DayKey, Int>?>(null) }
        val recoveryProgress by viewModel.recoveryProgress.collectAsStateWithLifecycle()
        val activeSlot = pendingSlotAction
        if (activeSlot != null) {
          val pendingTasks =
            remember(state.allEvents) {
              state.allEvents.filter {
                it.deletedAt == null && it.resolvedEventType() == EventType.TASK && !it.isCompleted
              }
            }
          QuickSlotActionDialog(
            day = activeSlot.first,
            startMinutes = activeSlot.second,
            pendingTasks = pendingTasks,
            onCreateEvent = {
              val dur = state.preferences.defaultDurationMinutes.coerceAtLeast(30)
              pendingSlotAction = null
              viewModel.openNewDraftAtTime(activeSlot.first, activeSlot.second, activeSlot.second + dur, EventType.EVENT)
            },
            onCreateTask = {
              pendingSlotAction = null
              viewModel.openNewDraftAtTime(activeSlot.first, activeSlot.second, activeSlot.second + 30, EventType.TASK)
            },
            onScheduleTask = { task ->
              pendingSlotAction = null
              viewModel.scheduleTaskIntoSlot(task, activeSlot.first, activeSlot.second)
            },
            onDismiss = { pendingSlotAction = null },
          )
        }
        if (showRecoveryDialog) {
          RecoverDeviceEventsDialog(
            recoverableCount = recoverableDeviceCount,
            targets = recoveryTargets,
            progress = recoveryProgress,
            colorDiagnostic = state.colorDiagnostic,
            isInspectingColors = state.isInspectingColors,
            isLoadingTargets = isLoadingRecoveryTargets,
            onInspectColors = viewModel::inspectDeviceColors,
            onConfirmMoveBack = viewModel::moveEntriesBackToNativeCalendar,
            onCancel = viewModel::cancelRecovery,
            onDismiss = {
              showRecoveryDialog = false
              if (!recoveryProgress.isRunning) {
                viewModel.clearRecoveryProgress()
              }
            },
          )
        }
        if (recoveryProgress.isRunning) {
          Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth().testTag("temp_recovery_running_banner"),
          ) {
            Column(modifier = Modifier.fillMaxWidth()) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                val progressText =
                  if (recoveryProgress.total > 0) {
                    val pct = (recoveryProgress.fraction * 100f).toInt().coerceIn(0, 100)
                    "Recovering ${recoveryProgress.processed}/${recoveryProgress.total} ($pct%)"
                  } else {
                    recoveryProgress.phase.ifBlank { "Preparing recovery…" }
                  }
                Text(
                  text = progressText,
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                  modifier = Modifier.weight(1f),
                )
                TextButton(
                  onClick = { showRecoveryDialog = true },
                  modifier = Modifier.testTag("temp_recovery_banner_view"),
                ) {
                  Text("View")
                }
                TextButton(
                  onClick = viewModel::cancelRecovery,
                  modifier = Modifier.testTag("temp_recovery_banner_cancel"),
                ) {
                  Text("Cancel")
                }
              }
              if (recoveryProgress.total == 0) {
                LinearProgressIndicator(
                  modifier = Modifier.fillMaxWidth().height(3.dp)
                )
              } else {
                LinearProgressIndicator(
                  progress = { recoveryProgress.fraction },
                  modifier = Modifier.fillMaxWidth().height(3.dp),
                )
              }
            }
          }
        } else if (recoverableDeviceCount > 0 && !recoveryBannerDismissed && state.hasNativeCalendarPermissions) {
          Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.fillMaxWidth().testTag("temp_recovery_banner"),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "$recoverableDeviceCount on-device event(s) can be moved back to Calendar.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
              )
              TextButton(
                onClick = {
                  viewModel.clearRecoveryProgress()
                  recoveryTargets = emptyList()
                  isLoadingRecoveryTargets = true
                  showRecoveryDialog = true
                  bannerScope.launch {
                    recoveryTargets = viewModel.loadWritableNativeCalendars()
                    isLoadingRecoveryTargets = false
                  }
                },
                modifier = Modifier.testTag("temp_recovery_banner_action"),
              ) {
                Text("Move back")
              }
              TextButton(
                onClick = { recoveryBannerDismissed = true },
                modifier = Modifier.testTag("temp_recovery_banner_dismiss"),
              ) {
                Text("Hide")
              }
            }
          }
        }

        AnimatedContent(
          targetState = state.viewMode,
          transitionSpec = {
            val order =
              mapOf(
                CalendarViewMode.SCHEDULE to 0,
                CalendarViewMode.DAY to 1,
                CalendarViewMode.THREE_DAY to 2,
                CalendarViewMode.WEEK to 3,
                CalendarViewMode.MONTH to 4,
                CalendarViewMode.YEAR to 5,
              )
            val zoomingOut = (order[targetState] ?: 0) >= (order[initialState] ?: 0)
            val enter =
              fadeIn(animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                scaleIn(
                  initialScale = if (zoomingOut) 0.95f else 1.035f,
                  animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                )
            val exit =
              fadeOut(animationSpec = tween(130, easing = FastOutSlowInEasing)) +
                scaleOut(
                  targetScale = if (zoomingOut) 1.03f else 0.95f,
                  animationSpec = tween(160, easing = FastOutSlowInEasing),
                )
            enter togetherWith exit
          },
          label = "calendar_view_switch",
          modifier = Modifier.weight(1f),
        ) { mode ->
          when (mode) {
            CalendarViewMode.SCHEDULE ->
              ScheduleView(
                selectedDate = state.selectedDate,
                visibleEvents = state.visibleEvents,
                onEventClick = { ev -> viewModel.openEventDetail(ev) },
                onToggleTask = viewModel::toggleTaskCompleted,
                onDayClick = { day ->
                  viewModel.selectDate(day)
                  viewModel.openNewDraft(EventType.EVENT, day = day)
                },
                showWeekNumbers = state.preferences.showWeekNumbers,
                weekStartDay = state.preferences.weekStartDay,
              )
            CalendarViewMode.DAY ->
              TimeGridView(
                daysPerPage = 1,
                selectedDate = state.selectedDate,
                weekStartDay = state.preferences.weekStartDay,
                visibleEvents = state.visibleEvents,
                onDateChanged = viewModel::selectDate,
                onEventClick = { ev -> viewModel.openEventDetail(ev) },
                onEmptySlotClick = { day, hour ->
                  pendingSlotAction = day to (hour * 60)
                },
                onEmptySlotCreateRange = { d, s, e ->
                  viewModel.openNewDraftAtTime(d, s, e, EventType.EVENT)
                },
                onEventRescheduled = viewModel::rescheduleEventTime,
                onToggleTask = viewModel::toggleTaskCompleted,
                showWeekNumbers = state.preferences.showWeekNumbers,
                showSecondaryTimeZone = state.preferences.showSecondaryTimeZone,
                secondaryTimeZoneId = state.preferences.secondaryTimeZoneId,
              )
            CalendarViewMode.THREE_DAY ->
              TimeGridView(
                daysPerPage = 3,
                selectedDate = state.selectedDate,
                weekStartDay = state.preferences.weekStartDay,
                visibleEvents = state.visibleEvents,
                onDateChanged = viewModel::selectDate,
                onEventClick = { ev -> viewModel.openEventDetail(ev) },
                onEmptySlotClick = { day, hour ->
                  pendingSlotAction = day to (hour * 60)
                },
                onEmptySlotCreateRange = { d, s, e ->
                  viewModel.openNewDraftAtTime(d, s, e, EventType.EVENT)
                },
                onEventRescheduled = viewModel::rescheduleEventTime,
                onToggleTask = viewModel::toggleTaskCompleted,
                showWeekNumbers = state.preferences.showWeekNumbers,
                showSecondaryTimeZone = state.preferences.showSecondaryTimeZone,
                secondaryTimeZoneId = state.preferences.secondaryTimeZoneId,
              )
            CalendarViewMode.WEEK ->
              TimeGridView(
                daysPerPage = 7,
                selectedDate = state.selectedDate,
                weekStartDay = state.preferences.weekStartDay,
                visibleEvents = state.visibleEvents,
                onDateChanged = viewModel::selectDate,
                onEventClick = { ev -> viewModel.openEventDetail(ev) },
                onEmptySlotClick = { day, hour ->
                  pendingSlotAction = day to (hour * 60)
                },
                onEmptySlotCreateRange = { d, s, e ->
                  viewModel.openNewDraftAtTime(d, s, e, EventType.EVENT)
                },
                onEventRescheduled = viewModel::rescheduleEventTime,
                onToggleTask = viewModel::toggleTaskCompleted,
                showWeekNumbers = state.preferences.showWeekNumbers,
                showSecondaryTimeZone = state.preferences.showSecondaryTimeZone,
                secondaryTimeZoneId = state.preferences.secondaryTimeZoneId,
              )
            CalendarViewMode.MONTH ->
              MonthGridView(
                selectedDate = state.selectedDate,
                weekStartDay = state.preferences.weekStartDay,
                visibleEvents = state.visibleEvents,
                onSelectDate = viewModel::selectDate,
                onEventClick = { ev -> viewModel.openEventDetail(ev) },
                showWeekNumbers = state.preferences.showWeekNumbers,
                onToggleTask = viewModel::toggleTaskCompleted,
              )
            CalendarViewMode.YEAR ->
              YearGridView(
                selectedDate = state.selectedDate,
                events = state.visibleEvents,
                weekStartDay = state.preferences.weekStartDay,
                showWeekNumbers = state.preferences.showWeekNumbers,
                onSelectYear = { newYear ->
                  viewModel.selectDate(DayKey(newYear, state.selectedDate.month, state.selectedDate.day.coerceAtMost(28)))
                },
                onOpenMonth = { monthDay ->
                  viewModel.selectDate(monthDay)
                  viewModel.setViewMode(CalendarViewMode.MONTH)
                },
                onOpenDay = { day ->
                  viewModel.selectDate(day)
                  viewModel.setViewMode(CalendarViewMode.DAY)
                },
              )
          }
        }
      }
    }

    ExpressiveSpeedDialFab(
      expanded = fabExpanded,
      onToggle = onToggleFab,
      onDismiss = onDismissFab,
      onSelectType = { type -> viewModel.openNewDraft(type) },
    )
  }
}
