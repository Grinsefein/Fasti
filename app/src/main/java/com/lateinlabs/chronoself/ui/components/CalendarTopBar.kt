package com.lateinlabs.chronoself.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncDisabled
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.ServerConfig
import com.lateinlabs.chronoself.data.model.SyncStatus
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import com.lateinlabs.chronoself.data.repository.EventOccurrence
import com.lateinlabs.chronoself.ui.theme.CalNowRed
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun CalendarTopBar(
  selectedDate: DayKey,
  weekStartDay: Int,
  isMonthPickerExpanded: Boolean,
  visibleEvents: List<EventEntity>,
  serverConfig: ServerConfig,
  syncStatus: SyncStatus,
  onOpenDrawer: () -> Unit,
  onToggleMonthPicker: () -> Unit,
  onSelectDate: (DayKey) -> Unit,
  onOpenSearch: () -> Unit,
  onQuickExportIcs: () -> Unit = {},
  onJumpToToday: () -> Unit,
  onOpenServerSheet: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val chevronRotation by
    animateFloatAsState(
      targetValue = if (isMonthPickerExpanded) 180f else 0f,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "month_chevron",
    )

  Surface(
    color = MaterialTheme.colorScheme.surface,
    tonalElevation = 1.dp,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.statusBarsPadding()) {
      Row(
        modifier = Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onOpenDrawer,
          modifier = Modifier.testTag("drawer_menu_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.Menu,
            contentDescription = stringResource(R.string.cd_open_drawer),
            tint = MaterialTheme.colorScheme.onSurface,
          )
        }

        // Google Calendar signature Month Dropdown trigger
        Row(
          modifier =
            Modifier.weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(20.dp))
              .clickable(onClick = onToggleMonthPicker)
              .padding(horizontal = 8.dp, vertical = 10.dp)
              .testTag("month_picker_toggle"),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          val today = remember { DayKey.today() }
          val monthKey = selectedDate.year * 12 + selectedDate.month
          AnimatedContent(
            targetState = monthKey,
            transitionSpec = {
              val forward = targetState >= initialState
              val enter =
                fadeIn(tween(180)) +
                  slideInVertically(
                    animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
                    initialOffsetY = { if (forward) it / 2 else -it / 2 },
                  )
              val exit =
                fadeOut(tween(130)) +
                  slideOutVertically(
                    animationSpec = tween(160),
                    targetOffsetY = { if (forward) -it / 2 else it / 2 },
                  )
              enter togetherWith exit
            },
            label = "topbar_month_roll",
          ) { mk ->
            val y = (mk - 1) / 12
            val m = ((mk - 1) % 12) + 1
            val dk = remember(y, m) { DayKey(y, m, 1) }
            val label = if (y == today.year) dk.monthName() else "${dk.monthName()} $y"
            Text(
              text = label,
              style = MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Spacer(modifier = Modifier.width(2.dp))
          Icon(
            imageVector = Icons.Filled.ArrowDropDown,
            contentDescription = stringResource(R.string.cd_toggle_month_picker),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = chevronRotation },
          )
        }

        IconButton(
          onClick = onOpenSearch,
          modifier = Modifier.testTag("search_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = stringResource(R.string.cd_search_events),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        IconButton(
          onClick = onQuickExportIcs,
          modifier = Modifier.testTag("quick_export_ics_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.FileDownload,
            contentDescription = stringResource(R.string.cd_quick_export_ics),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        // Google Calendar signature "Today" rounded square badge showing today's day number
        IconButton(
          onClick = onJumpToToday,
          modifier = Modifier.testTag("today_button"),
        ) {
          val todayNum = remember { DayKey.today().day }
          Box(
            modifier =
              Modifier.size(22.dp)
                .border(
                  width = 1.8.dp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  shape = RoundedCornerShape(5.dp),
                ),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = todayNum.toString(),
              style =
                MaterialTheme.typography.labelSmall.copy(
                  fontWeight = FontWeight.Bold,
                  fontSize = 10.sp,
                ),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        // Top-right Account & Self-Hosted Sync Pill Avatar
        Box(
          modifier =
            Modifier.minimumInteractiveComponentSize()
              .clip(CircleShape)
              .clickable(onClick = onOpenServerSheet)
              .padding(8.dp)
              .testTag("server_account_button"),
          contentAlignment = Alignment.Center,
        ) {
          val initial =
            serverConfig.userName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "C"
          Box(
            modifier =
              Modifier.size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = initial,
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
          }

          val dotColor by
            animateColorAsState(
              targetValue =
                when {
                  serverConfig.isConnected && !serverConfig.autoSyncEnabled -> CalNowRed
                  syncStatus is SyncStatus.Synced -> Color(0xFF1E8E3E)
                  syncStatus is SyncStatus.Syncing -> MaterialTheme.colorScheme.primary
                  syncStatus is SyncStatus.PendingChanges -> Color(0xFFF9AB00)
                  syncStatus is SyncStatus.Error -> CalNowRed
                  else -> MaterialTheme.colorScheme.outline
                },
              animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
              label = "sync_dot_color",
            )
          val syncPulseAlpha =
            if (syncStatus is SyncStatus.Syncing) {
              val inf = rememberInfiniteTransition(label = "sync_pulse")
              inf.animateFloat(
                initialValue = 0.45f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
                label = "sync_pulse_alpha",
              ).value
            } else 1f
          Box(
            modifier =
              Modifier.align(Alignment.BottomEnd)
                .size(11.dp)
                .graphicsLayer { alpha = syncPulseAlpha }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .padding(1.5.dp)
                .clip(CircleShape)
                .background(dotColor)
          )
        }
      }

      // Inline animated expandable Month Picker (exact Google Calendar behavior)
      AnimatedVisibility(
        visible = isMonthPickerExpanded,
        enter =
          expandVertically(
            animationSpec =
              spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMediumLow,
              )
          ) + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
      ) {
        InlineMonthPicker(
          selectedDate = selectedDate,
          weekStartDay = weekStartDay,
          visibleEvents = visibleEvents,
          serverConfig = serverConfig,
          syncStatus = syncStatus,
          onSelectDate = onSelectDate,
        )
      }
    }
  }
}

@Composable
fun InlineMonthPicker(
  selectedDate: DayKey,
  weekStartDay: Int,
  visibleEvents: List<EventEntity>,
  serverConfig: ServerConfig,
  syncStatus: SyncStatus,
  onSelectDate: (DayKey) -> Unit,
) {
  var displayMonth by remember(selectedDate.year, selectedDate.month) {
    mutableStateOf(DayKey(selectedDate.year, selectedDate.month, 1))
  }
  val today = remember { DayKey.today() }
  val gridStart = remember(displayMonth, weekStartDay) { displayMonth.startOfWeek(weekStartDay) }
  val gridEnd = remember(gridStart) { gridStart.plusDays(41) }
  val occurrencesByDay by
    produceState<Map<DayKey, List<EventOccurrence>>>(
      initialValue = emptyMap(),
      visibleEvents,
      gridStart,
      gridEnd,
    ) {
      value =
        withContext(Dispatchers.Default) {
          CalendarRepository.expandOccurrences(visibleEvents, gridStart, gridEnd).groupBy {
            it.occurrenceDay
          }
        }
    }

  Column(
    modifier =
      Modifier.fillMaxWidth()
        .background(MaterialTheme.colorScheme.surfaceContainerLow)
        .padding(horizontal = 12.dp, vertical = 8.dp)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 6.dp),
      ) {
        val autoSyncOff = serverConfig.isConnected && !serverConfig.autoSyncEnabled
        val syncIcon =
          when {
            autoSyncOff -> Icons.Filled.SyncDisabled
            syncStatus is SyncStatus.Synced -> Icons.Filled.CloudDone
            syncStatus is SyncStatus.Syncing -> Icons.Filled.Sync
            syncStatus is SyncStatus.Error -> Icons.Filled.CloudOff
            else -> Icons.Filled.CloudQueue
          }
        Icon(
          imageVector = syncIcon,
          contentDescription = null,
          tint = if (autoSyncOff) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text =
            when {
              autoSyncOff -> "Auto-sync deactivated"
              serverConfig.isConnected ->
                serverConfig.serverUrl.removePrefix("https://").removePrefix("http://")
              else -> stringResource(R.string.sync_status_local)
            },
          style = MaterialTheme.typography.labelMedium,
          color =
            if (autoSyncOff) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { displayMonth = displayMonth.plusMonths(-1) }) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
            contentDescription = "Previous month",
          )
        }
        AnimatedContent(
          targetState = displayMonth,
          transitionSpec = {
            val forward = targetState >= initialState
            (fadeIn(tween(150)) + slideInVertically { if (forward) it / 2 else -it / 2 }) togetherWith
              (fadeOut(tween(110)) + slideOutVertically { if (forward) -it / 2 else it / 2 })
          },
          label = "inline_month_title",
        ) { dm ->
          Text(
            text = dm.monthYearLabel(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
        IconButton(onClick = { displayMonth = displayMonth.plusMonths(1) }) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = "Next month",
          )
        }
      }
    }

    Spacer(modifier = Modifier.height(4.dp))

    // Weekday initials rotated from weekStartDay
    val baseLetters = listOf("S", "M", "T", "W", "T", "F", "S")
    val offset = (weekStartDay - Calendar.SUNDAY).coerceIn(0, 6)
    val orderedLetters = (0 until 7).map { baseLetters[(offset + it) % 7] }
    Row(modifier = Modifier.fillMaxWidth()) {
      orderedLetters.forEach { letter ->
        Text(
          text = letter,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.weight(1f),
        )
      }
    }

    Spacer(modifier = Modifier.height(4.dp))

    for (week in 0 until 6) {
      Row(modifier = Modifier.fillMaxWidth()) {
        for (col in 0 until 7) {
          val day = gridStart.plusDays(week * 7 + col)
          val inMonth = day.month == displayMonth.month
          val isSelected = day == selectedDate
          val isToday = day == today
          val dayEvents = occurrencesByDay[day].orEmpty()

          Column(
            modifier =
              Modifier.weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(14.dp))
                .clickable { onSelectDate(day) }
                .padding(vertical = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Box(
              modifier =
                Modifier.size(30.dp)
                  .clip(CircleShape)
                  .background(
                    when {
                      isToday -> MaterialTheme.colorScheme.primary
                      isSelected -> MaterialTheme.colorScheme.primaryContainer
                      else -> Color.Transparent
                    }
                  ),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = day.day.toString(),
                style =
                  MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal
                  ),
                color =
                  when {
                    isToday -> MaterialTheme.colorScheme.onPrimary
                    isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                    inMonth -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                  },
              )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Row(
              horizontalArrangement = Arrangement.spacedBy(2.dp),
              modifier = Modifier.height(5.dp),
            ) {
              dayEvents.take(3).forEach { occ ->
                Box(
                  modifier =
                    Modifier.size(4.dp)
                      .clip(CircleShape)
                      .background(EventColorOption.fromKey(occ.event.colorKey).accent)
                )
              }
            }
          }
        }
      }
    }
  }
}
