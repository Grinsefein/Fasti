package com.lateinlabs.chronoself.ui.views

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DateFormatters
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import com.lateinlabs.chronoself.data.repository.EventOccurrence
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface ScheduleRow {
  data class MonthBanner(val year: Int, val month: Int, val label: String) : ScheduleRow

  data class DayGroup(val day: DayKey, val occurrences: List<EventOccurrence>) : ScheduleRow
}

@Composable
fun ScheduleView(
  selectedDate: DayKey,
  visibleEvents: List<EventEntity>,
  onEventClick: (EventEntity) -> Unit,
  onToggleTask: (EventEntity) -> Unit,
  onDayClick: (DayKey) -> Unit,
  showWeekNumbers: Boolean = true,
  weekStartDay: Int = java.util.Calendar.MONDAY,
  modifier: Modifier = Modifier,
) {
  val today = remember { DayKey.today() }
  val rangeStart = remember(selectedDate) { selectedDate.plusDays(-7) }
  val rangeEnd = remember(selectedDate) { selectedDate.plusDays(45) }

  val rows by
    produceState(initialValue = emptyList<ScheduleRow>(), visibleEvents, rangeStart, rangeEnd, today, selectedDate) {
      value =
        withContext(Dispatchers.Default) {
          val occurrences = CalendarRepository.expandOccurrences(visibleEvents, rangeStart, rangeEnd)
          val byDay = occurrences.groupBy { it.occurrenceDay }
          val built = mutableListOf<ScheduleRow>()
          var lastMonthKey: Pair<Int, Int>? = null

          val totalDays = rangeStart.daysUntil(rangeEnd).coerceAtLeast(1)
          for (offset in 0..totalDays) {
            val day = rangeStart.plusDays(offset)
            val dayEvents = byDay[day].orEmpty()
            val monthPair = day.year to day.month
            val showDay = dayEvents.isNotEmpty() || day == today || day == selectedDate || day.day == 1
            if (showDay) {
              if (lastMonthKey != monthPair) {
                built.add(ScheduleRow.MonthBanner(day.year, day.month, day.monthYearLabel()))
                lastMonthKey = monthPair
              }
              built.add(ScheduleRow.DayGroup(day, dayEvents))
            }
          }
          built
        }
    }

  val listState = rememberLazyListState()

  LaunchedEffect(selectedDate, rows.size) {
    val targetIdx =
      rows.indexOfFirst { it is ScheduleRow.DayGroup && it.day >= selectedDate }.coerceAtLeast(0)
    if (targetIdx > 0) {
      listState.animateScrollToItem(index = (targetIdx - 1).coerceAtLeast(0))
    }
  }

  if (rows.isEmpty()) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
        Icon(
          imageVector = Icons.Filled.EventAvailable,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(56.dp),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
          text = stringResource(R.string.schedule_empty_title),
          style = MaterialTheme.typography.titleLarge,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = stringResource(R.string.schedule_empty_subtitle),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    return
  }

  LazyColumn(
    state = listState,
    contentPadding = PaddingValues(bottom = 112.dp),
    modifier = modifier.fillMaxSize().testTag("schedule_list"),
  ) {
    items(
      items = rows,
      key = { row ->
        when (row) {
          is ScheduleRow.MonthBanner -> "banner_${row.year}_${row.month}"
          is ScheduleRow.DayGroup -> "day_${row.day.year}_${row.day.month}_${row.day.day}"
        }
      },
    ) { row ->
      when (row) {
        is ScheduleRow.MonthBanner -> MonthArtworkBanner(month = row.month, label = row.label)
        is ScheduleRow.DayGroup ->
          ScheduleDayRow(
            day = row.day,
            isToday = row.day == today,
            isSelected = row.day == selectedDate,
            showKwBadge = showWeekNumbers && row.day.dayOfWeek() == weekStartDay,
            kwNumber = row.day.weekOfYear(weekStartDay),
            occurrences = row.occurrences,
            onEventClick = onEventClick,
            onToggleTask = onToggleTask,
            onDayClick = { onDayClick(row.day) },
          )
      }
    }
  }
}

@Composable
private fun MonthArtworkBanner(month: Int, label: String) {
  val drawableRes =
    when (month) {
      12, 1, 2 -> R.drawable.img_month_winter_1797433163716
      9, 10, 11 -> R.drawable.img_month_autumn_1797433165029
      else -> R.drawable.img_month_spring_1797433164065
    }

  Box(
    modifier =
      Modifier.fillMaxWidth()
        .padding(top = 8.dp, bottom = 10.dp)
        .height(132.dp)
  ) {
    Image(
      painter = painterResource(id = drawableRes),
      contentDescription = stringResource(R.string.cd_month_banner),
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize(),
    )
    Box(
      modifier =
        Modifier.fillMaxSize()
          .background(
            Brush.verticalGradient(
              colors = listOf(Color.Black.copy(alpha = 0.25f), Color.Transparent, Color.Black.copy(alpha = 0.42f))
            )
          )
    )
    Text(
      text = label,
      style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
      color = Color.White,
      modifier = Modifier.align(Alignment.BottomStart).padding(start = 74.dp, bottom = 14.dp),
    )
  }
}

@Composable
private fun ScheduleDayRow(
  day: DayKey,
  isToday: Boolean,
  isSelected: Boolean,
  showKwBadge: Boolean,
  kwNumber: Int,
  occurrences: List<EventOccurrence>,
  onEventClick: (EventEntity) -> Unit,
  onToggleTask: (EventEntity) -> Unit,
  onDayClick: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
    verticalAlignment = Alignment.Top,
  ) {
    // Sticky-style Google Calendar Left Date Column
    Column(
      modifier =
        Modifier.width(56.dp)
          .clip(RoundedCornerShape(14.dp))
          .clickable(onClick = onDayClick)
          .padding(vertical = 4.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(
        text = day.shortDayName(),
        style = MaterialTheme.typography.labelSmall,
        color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(2.dp))
      Box(
        modifier =
          Modifier.size(34.dp)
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
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
          color =
            when {
              isToday -> MaterialTheme.colorScheme.onPrimary
              isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
              else -> MaterialTheme.colorScheme.onSurface
            },
        )
      }
      if (showKwBadge) {
        Spacer(modifier = Modifier.height(3.dp))
        Surface(
          shape = RoundedCornerShape(6.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
          Text(
            text = "KW $kwNumber",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
          )
        }
      }
    }

    Spacer(modifier = Modifier.width(6.dp))

    if (occurrences.isEmpty()) {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
          Modifier.weight(1f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onDayClick),
      ) {
        Text(
          text = "No events scheduled • Tap to add",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        )
      }
    } else {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        occurrences.forEach { occ ->
          ScheduleEventCard(
            occurrence = occ,
            onClick = { onEventClick(occ.event) },
            onToggleTask = { onToggleTask(occ.event) },
          )
        }
      }
    }
  }
}

@Composable
private fun ScheduleEventCard(
  occurrence: EventOccurrence,
  onClick: () -> Unit,
  onToggleTask: () -> Unit,
) {
  val event = occurrence.event
  val isDark = isSystemInDarkTheme()
  val palette = EventColorOption.fromKey(event.colorKey)
  val eventType = event.resolvedEventType()

  val bgColor by
    animateColorAsState(
      targetValue =
        when {
          eventType == EventType.OUT_OF_OFFICE -> MaterialTheme.colorScheme.surfaceContainerHigh
          event.isCompleted -> palette.containerColor(isDark).copy(alpha = 0.45f)
          else -> palette.containerColor(isDark)
        },
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "card_bg",
    )
  val contentColor =
    if (eventType == EventType.OUT_OF_OFFICE) MaterialTheme.colorScheme.onSurface
    else palette.onContainerColor(isDark)

  Surface(
    shape = RoundedCornerShape(14.dp),
    color = bgColor,
    border =
      if (eventType == EventType.OUT_OF_OFFICE) {
        BorderStroke(1.dp, palette.accent.copy(alpha = 0.65f))
      } else null,
    modifier =
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(14.dp))
        .clickable(onClick = onClick)
        .testTag("schedule_event_${event.id}"),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (eventType == EventType.TASK) {
        val checkScale by
          animateFloatAsState(
            targetValue = if (event.isCompleted) 1.08f else 0.96f,
            animationSpec =
              spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
              ),
            label = "task_check_scale",
          )
        IconButton(
          onClick = onToggleTask,
          modifier = Modifier.testTag("task_toggle_${event.id}"),
        ) {
          Icon(
            imageVector =
              if (event.isCompleted) Icons.Filled.CheckCircle
              else Icons.Filled.RadioButtonUnchecked,
            contentDescription = "Toggle task completion",
            tint = palette.accent,
            modifier =
              Modifier.size(22.dp).graphicsLayer {
                scaleX = checkScale
                scaleY = checkScale
              },
          )
        }
      } else {
        Box(
          modifier =
            Modifier.width(4.dp)
              .height(34.dp)
              .clip(CircleShape)
              .background(palette.accent)
        )
        Spacer(modifier = Modifier.width(10.dp))
      }

      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (eventType == EventType.OUT_OF_OFFICE) {
            Icon(
              imageVector = Icons.Filled.DoNotDisturbOn,
              contentDescription = null,
              tint = palette.accent,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
          } else if (eventType == EventType.FOCUS) {
            Icon(
              imageVector = Icons.Filled.SelfImprovement,
              contentDescription = null,
              tint = palette.accent,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
          }
          Text(
            text = event.title,
            style =
              MaterialTheme.typography.titleMedium.copy(
                textDecoration = if (event.isCompleted) TextDecoration.LineThrough else null
              ),
            color = contentColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (event.isStarred) {
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
              imageVector = Icons.Filled.Star,
              contentDescription = "Starred",
              tint = palette.accent,
              modifier = Modifier.size(15.dp),
            )
          }
        }

        Spacer(modifier = Modifier.height(2.dp))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text =
              DateFormatters.formatTimeRange(
                occurrence.startEpochMillis,
                occurrence.endEpochMillis,
                event.isAllDay,
              ),
            style = MaterialTheme.typography.bodySmall,
            color = contentColor.copy(alpha = 0.85f),
          )
          if (event.resolvedRecurrence() != RecurrenceRule.NONE) {
            Icon(
              imageVector = Icons.Filled.Repeat,
              contentDescription = null,
              tint = contentColor.copy(alpha = 0.75f),
              modifier = Modifier.size(13.dp),
            )
          }
          if (!event.attachmentUri.isNullOrBlank()) {
            Icon(
              imageVector = Icons.Filled.AttachFile,
              contentDescription = null,
              tint = contentColor.copy(alpha = 0.75f),
              modifier = Modifier.size(13.dp),
            )
          }
        }

        if (event.location.isNotBlank()) {
          Spacer(modifier = Modifier.height(2.dp))
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Filled.LocationOn,
              contentDescription = null,
              tint = contentColor.copy(alpha = 0.75f),
              modifier = Modifier.size(13.dp),
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text(
              text = event.location,
              style = MaterialTheme.typography.bodySmall,
              color = contentColor.copy(alpha = 0.8f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}
