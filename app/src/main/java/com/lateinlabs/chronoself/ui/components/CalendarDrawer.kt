package com.lateinlabs.chronoself.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CalendarViewDay
import androidx.compose.material.icons.filled.CalendarViewWeek
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lateinlabs.chronoself.R
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.SyncDisabled
import androidx.compose.material3.Surface
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.AppScreen
import com.lateinlabs.chronoself.data.model.CalendarViewMode
import com.lateinlabs.chronoself.data.model.ServerConfig
import com.lateinlabs.chronoself.data.model.ShareRole
import com.lateinlabs.chronoself.ui.theme.EventColorOption

@Composable
fun CalendarDrawerContent(
  activeScreen: AppScreen,
  activeViewMode: CalendarViewMode,
  binCount: Int,
  calendars: List<CalendarEntity>,
  serverConfig: ServerConfig,
  accounts: List<AccountProfile> = emptyList(),
  activeAccount: AccountProfile? = null,
  showAllAccounts: Boolean = true,
  onSelectViewMode: (CalendarViewMode) -> Unit,
  onOpenBookings: () -> Unit = {},
  onOpenBin: () -> Unit,
  onToggleCalendar: (CalendarEntity) -> Unit,
  onManageCalendar: (CalendarEntity) -> Unit,
  onOpenCreateCalendar: () -> Unit,
) {
  ModalDrawerSheet(
    drawerShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
    drawerContainerColor = MaterialTheme.colorScheme.surface,
    modifier = Modifier.width(312.dp),
  ) {
    Column(
      modifier =
        Modifier.fillMaxHeight()
          .statusBarsPadding()
          .verticalScroll(rememberScrollState())
          .padding(bottom = 24.dp)
    ) {
      // Google Calendar–style brand wordmark header
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier =
            Modifier.size(34.dp)
              .clip(RoundedCornerShape(10.dp))
              .background(MaterialTheme.colorScheme.primaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Filled.CalendarMonth,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column {
          Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              when {
                serverConfig.isConnected && !serverConfig.autoSyncEnabled ->
                  "${serverConfig.userEmail} • Auto-sync off"
                serverConfig.isConnected -> serverConfig.userEmail
                else -> "Offline-first"
              },
            style = MaterialTheme.typography.labelSmall,
            color =
              if (serverConfig.isConnected && !serverConfig.autoSyncEnabled)
                MaterialTheme.colorScheme.error
              else MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      Spacer(modifier = Modifier.height(8.dp))

      CalendarDrawerItems(
        activeScreen = activeScreen,
        activeViewMode = activeViewMode,
        binCount = binCount,
        calendars = calendars,
        serverConfig = serverConfig,
        accounts = accounts,
        activeAccount = activeAccount,
        showAllAccounts = showAllAccounts,
        onSelectViewMode = onSelectViewMode,
        onOpenBookings = onOpenBookings,
        onOpenBin = onOpenBin,
        onToggleCalendar = onToggleCalendar,
        onManageCalendar = onManageCalendar,
        onOpenCreateCalendar = onOpenCreateCalendar,
      )
    }
  }
}

@Composable
fun CalendarDrawerItems(
  activeScreen: AppScreen,
  activeViewMode: CalendarViewMode,
  binCount: Int,
  calendars: List<CalendarEntity>,
  @Suppress("UNUSED_PARAMETER") serverConfig: ServerConfig,
  accounts: List<AccountProfile> = emptyList(),
  activeAccount: AccountProfile? = null,
  showAllAccounts: Boolean = true,
  onSelectViewMode: (CalendarViewMode) -> Unit,
  onOpenBookings: () -> Unit = {},
  onOpenBin: () -> Unit,
  onToggleCalendar: (CalendarEntity) -> Unit,
  onManageCalendar: (CalendarEntity) -> Unit,
  onOpenCreateCalendar: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {

      val viewItems =
        listOf(
          CalendarViewMode.SCHEDULE to Icons.Filled.ViewAgenda,
          CalendarViewMode.DAY to Icons.Filled.CalendarViewDay,
          CalendarViewMode.THREE_DAY to Icons.Filled.ViewColumn,
          CalendarViewMode.WEEK to Icons.Filled.CalendarViewWeek,
          CalendarViewMode.MONTH to Icons.Filled.CalendarMonth,
          CalendarViewMode.YEAR to Icons.Filled.GridView,
        )

      viewItems.forEach { (mode, icon) ->
        NavigationDrawerItem(
          selected = activeScreen == AppScreen.CALENDAR && activeViewMode == mode,
          onClick = { onSelectViewMode(mode) },
          icon = { Icon(imageVector = icon, contentDescription = null) },
          label = { Text(text = mode.label, style = MaterialTheme.typography.labelLarge) },
          colors =
            NavigationDrawerItemDefaults.colors(
              selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
              selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
              selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
          modifier =
            Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
              .testTag("drawer_view_${mode.name.lowercase()}"),
        )
      }

      Spacer(modifier = Modifier.height(8.dp))
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      Spacer(modifier = Modifier.height(8.dp))

      NavigationDrawerItem(
        selected = activeScreen == AppScreen.BOOKINGS,
        onClick = onOpenBookings,
        icon = { Icon(imageVector = Icons.Filled.EventAvailable, contentDescription = null) },
        label = { Text("Booking links", style = MaterialTheme.typography.labelLarge) },
        colors =
          NavigationDrawerItemDefaults.colors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
          ),
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp).testTag("drawer_open_bookings"),
      )

      NavigationDrawerItem(
        selected = activeScreen == AppScreen.BIN,
        onClick = onOpenBin,
        icon = { Icon(imageVector = Icons.Filled.DeleteOutline, contentDescription = null) },
        label = { Text("Bin", style = MaterialTheme.typography.labelLarge) },
        badge =
          if (binCount > 0) {
            {
              AnimatedContent(
                targetState = binCount,
                transitionSpec = {
                  (fadeIn(tween(150)) + scaleIn(initialScale = 0.7f)) togetherWith
                    (fadeOut(tween(100)) + scaleOut(targetScale = 0.7f))
                },
                label = "bin_badge_pop",
              ) { count ->
                Text(
                  text = count.toString(),
                  style = MaterialTheme.typography.labelMedium,
                )
              }
            }
          } else null,
        colors =
          NavigationDrawerItemDefaults.colors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
          ),
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp).testTag("drawer_open_bin"),
      )

      Spacer(modifier = Modifier.height(8.dp))
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      Spacer(modifier = Modifier.height(10.dp))

      Row(
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.drawer_my_calendars),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        IconButton(
          onClick = onOpenCreateCalendar,
          modifier = Modifier.testTag("create_calendar_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = stringResource(R.string.drawer_add_calendar),
            tint = MaterialTheme.colorScheme.primary,
          )
        }
      }

      val calendarsByAccount = calendars.groupBy { it.accountId }
      val distinctAccountIds = calendarsByAccount.keys.toList()
      val showAccountHeaders = showAllAccounts && (accounts.size > 1 || distinctAccountIds.size > 1)

      if (showAccountHeaders) {
        val orderedAccounts =
          accounts.sortedByDescending { it.id == (activeAccount?.id ?: "") }
        val knownIds = orderedAccounts.map { it.id }.toSet()
        val extraIds = distinctAccountIds.filterNot { it in knownIds }

        orderedAccounts.forEach { acc ->
          val accCals = calendarsByAccount[acc.id].orEmpty()
          if (accCals.isNotEmpty()) {
            DrawerAccountSectionHeader(account = acc, isActive = acc.id == activeAccount?.id)
            accCals.forEach { cal ->
              DrawerCalendarRow(
                cal = cal,
                onToggleCalendar = onToggleCalendar,
                onManageCalendar = onManageCalendar,
              )
            }
          }
        }
        extraIds.forEach { accId ->
          val accCals = calendarsByAccount[accId].orEmpty()
          if (accCals.isNotEmpty()) {
            Text(
              text = accId,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(start = 24.dp, top = 8.dp, bottom = 2.dp),
            )
            accCals.forEach { cal ->
              DrawerCalendarRow(
                cal = cal,
                onToggleCalendar = onToggleCalendar,
                onManageCalendar = onManageCalendar,
              )
            }
          }
        }
      } else {
        calendars.forEach { cal ->
          DrawerCalendarRow(
            cal = cal,
            onToggleCalendar = onToggleCalendar,
            onManageCalendar = onManageCalendar,
          )
        }
      }
  }
}

@Composable
private fun DrawerAccountSectionHeader(
  account: AccountProfile,
  isActive: Boolean,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(start = 24.dp, end = 14.dp, top = 10.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(
      imageVector =
        when {
          !account.isConnected -> Icons.Filled.CloudQueue
          !account.autoSyncEnabled -> Icons.Filled.SyncDisabled
          else -> Icons.Filled.CloudDone
        },
      contentDescription = null,
      tint =
        when {
          account.isConnected && !account.autoSyncEnabled -> MaterialTheme.colorScheme.error
          isActive -> MaterialTheme.colorScheme.primary
          else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
      modifier = Modifier.size(14.dp),
    )
    Text(
      text = if (account.isConnected) account.userEmail else account.userName,
      style = MaterialTheme.typography.labelMedium,
      color =
        if (isActive) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (account.isConnected && !account.autoSyncEnabled) {
      Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.errorContainer,
      ) {
        Text(
          text = "Auto-sync off",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onErrorContainer,
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
      }
    }
  }
}

@Composable
private fun DrawerCalendarRow(
  cal: CalendarEntity,
  onToggleCalendar: (CalendarEntity) -> Unit,
  onManageCalendar: (CalendarEntity) -> Unit,
) {
  val accent = EventColorOption.fromKey(cal.colorKey).accent
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable { onToggleCalendar(cal) }
        .padding(start = 12.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)
        .testTag("drawer_calendar_${cal.id}"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Checkbox(
      checked = cal.isVisible,
      onCheckedChange = { onToggleCalendar(cal) },
      colors = CheckboxDefaults.colors(checkedColor = accent, uncheckedColor = accent),
    )
    Spacer(modifier = Modifier.width(6.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = cal.name,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (cal.resolvedShareRole() != ShareRole.OWNER) {
        Text(
          text = "Shared • ${cal.resolvedShareRole().label}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    IconButton(
      onClick = { onManageCalendar(cal) },
      modifier = Modifier.testTag("manage_calendar_${cal.id}"),
    ) {
      Icon(
        imageVector = Icons.Filled.Tune,
        contentDescription = "Manage and share ${cal.name}",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}
