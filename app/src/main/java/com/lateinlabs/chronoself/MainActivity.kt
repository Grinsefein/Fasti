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
import androidx.compose.animation.SizeTransform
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
import androidx.compose.animation.slideInVertically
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lateinlabs.chronoself.data.model.AppScreen
import com.lateinlabs.chronoself.data.model.CalendarViewMode
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.ThemePreference
import com.lateinlabs.chronoself.data.notifications.ReminderReceiver
import com.lateinlabs.chronoself.ui.CalendarUiState
import com.lateinlabs.chronoself.ui.CalendarViewModel
import com.lateinlabs.chronoself.ui.components.AccountSwitcherDialog
import com.lateinlabs.chronoself.ui.components.CalendarDrawerContent
import com.lateinlabs.chronoself.ui.components.CalendarDrawerItems
import com.lateinlabs.chronoself.ui.components.CalendarTopBar
import com.lateinlabs.chronoself.ui.components.CreateCalendarDialog
import com.lateinlabs.chronoself.ui.components.ExpressiveSpeedDialFab
import com.lateinlabs.chronoself.ui.components.InlineMonthPicker
import com.lateinlabs.chronoself.ui.components.ThemeRevealHost
import com.lateinlabs.chronoself.ui.screens.BinScreen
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
import com.lateinlabs.chronoself.widget.AgendaWidgetProvider
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val launchEventId = intent?.getStringExtra(ReminderReceiver.EXTRA_OPEN_EVENT_ID)
    val launchQuickAdd = intent?.getBooleanExtra(AgendaWidgetProvider.EXTRA_QUICK_ADD, false) == true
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
      LaunchedEffect(launchEventId, launchQuickAdd) {
        if (!launchEventId.isNullOrBlank()) {
          vm.openEventDetailById(launchEventId)
        } else if (launchQuickAdd) {
          vm.openNewDraft(EventType.EVENT)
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
        AnimatedContent(
          targetState = state.currentScreen,
          transitionSpec = { fadeIn() togetherWith fadeOut() },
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

    // Handle Settings/Bin overlays when on expanded layout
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

    // Full-screen Search & Filter Overlay
    AnimatedVisibility(
      visible = state.searchState.isOpen,
      enter = fadeIn() + slideInVertically { it / 10 },
      exit = fadeOut() + slideOutVertically { it / 10 },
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
      enter = fadeIn() + slideInVertically { it / 4 },
      exit = fadeOut() + slideOutVertically { it / 4 },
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
          onJumpToToday = viewModel::jumpToToday,
          onOpenServerSheet = viewModel::openAccountDialog,
        )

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
              )
            val zoomingOut = (order[targetState] ?: 0) >= (order[initialState] ?: 0)
            val enter =
              fadeIn(animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                scaleIn(
                  initialScale = if (zoomingOut) 0.94f else 1.04f,
                  animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                )
            val exit =
              fadeOut(animationSpec = tween(150, easing = FastOutSlowInEasing)) +
                scaleOut(
                  targetScale = if (zoomingOut) 1.04f else 0.94f,
                  animationSpec = tween(180, easing = FastOutSlowInEasing),
                )
            (enter togetherWith exit).using(SizeTransform(clip = true))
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
                  viewModel.openNewDraft(EventType.EVENT, day = day, hour = hour)
                },
                onEmptySlotCreateRange = viewModel::openNewDraftAtTime,
                onEventRescheduled = viewModel::rescheduleEventTime,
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
                  viewModel.openNewDraft(EventType.EVENT, day = day, hour = hour)
                },
                onEmptySlotCreateRange = viewModel::openNewDraftAtTime,
                onEventRescheduled = viewModel::rescheduleEventTime,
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
                  viewModel.openNewDraft(EventType.EVENT, day = day, hour = hour)
                },
                onEmptySlotCreateRange = viewModel::openNewDraftAtTime,
                onEventRescheduled = viewModel::rescheduleEventTime,
              )
            CalendarViewMode.MONTH ->
              MonthGridView(
                selectedDate = state.selectedDate,
                weekStartDay = state.preferences.weekStartDay,
                visibleEvents = state.visibleEvents,
                onSelectDate = viewModel::selectDate,
                onEventClick = { ev -> viewModel.openEventDetail(ev) },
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
