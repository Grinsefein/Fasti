package com.lateinlabs.chronoself.ui.views

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class MonthDensitySnapshot(
  val month: Int,
  val eventCount: Int,
  val countsByDay: Map<DayKey, Int>,
  val primaryColorByDay: Map<DayKey, Color>,
)

@Composable
fun YearGridView(
  selectedDate: DayKey,
  events: List<EventEntity>,
  weekStartDay: Int,
  showWeekNumbers: Boolean,
  onSelectYear: (Int) -> Unit,
  onOpenMonth: (DayKey) -> Unit,
  onOpenDay: (DayKey) -> Unit,
  modifier: Modifier = Modifier,
) {
  val year = selectedDate.year
  val today = remember { DayKey.today() }
  val monthNames = remember { DateFormatSymbols(Locale.getDefault()).months }
  val weekdayLetters =
    remember(weekStartDay) {
      val symbols = DateFormatSymbols(Locale.getDefault()).shortWeekdays
      (0 until 7).map { offset ->
        val dayConst = ((weekStartDay - 1 + offset) % 7) + 1
        symbols[dayConst].take(1).uppercase(Locale.getDefault())
      }
    }

  val emptyYearDensity =
    remember {
      (1..12).map { m -> MonthDensitySnapshot(m, 0, emptyMap(), emptyMap()) }
    }
  val yearDensity by
    produceState(initialValue = emptyYearDensity, year, events) {
      value =
        withContext(Dispatchers.Default) {
          val start = DayKey(year, 1, 1)
          val end = DayKey(year, 12, 31)
          val expanded = CalendarRepository.expandOccurrences(events, start, end)
          val countsByMonth = Array(13) { HashMap<DayKey, Int>() }
          val colorsByMonth = Array(13) { HashMap<DayKey, Color>() }
          val monthTotals = IntArray(13)
          for (occ in expanded) {
            val d = occ.occurrenceDay
            if (d.year == year && d.month in 1..12) {
              val mCounts = countsByMonth[d.month]
              mCounts[d] = (mCounts[d] ?: 0) + 1
              monthTotals[d.month]++
              val mColors = colorsByMonth[d.month]
              if (d !in mColors) {
                mColors[d] = EventColorOption.fromKey(occ.event.colorKey).accent
              }
            }
          }
          (1..12).map { m ->
            MonthDensitySnapshot(
              month = m,
              eventCount = monthTotals[m],
              countsByDay = countsByMonth[m],
              primaryColorByDay = colorsByMonth[m],
            )
          }
        }
    }

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)
        .testTag("year_grid_view"),
  ) {
    // Expressive Year Switcher Header
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .padding(horizontal = 12.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      IconButton(
        onClick = { onSelectYear(year - 1) },
        modifier = Modifier.testTag("year_prev_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
          contentDescription = "Previous year",
        )
      }
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
      ) {
        AnimatedContent(
          targetState = year,
          transitionSpec = {
            val forward = targetState >= initialState
            (fadeIn(tween(170)) + slideInHorizontally { if (forward) it / 3 else -it / 3 }) togetherWith
              (fadeOut(tween(120)) + slideOutHorizontally { if (forward) -it / 3 else it / 3 })
          },
          label = "year_header_roll",
        ) { y ->
          Text(
            text = y.toString(),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
          )
        }
      }
      IconButton(
        onClick = { onSelectYear(year + 1) },
        modifier = Modifier.testTag("year_next_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
          contentDescription = "Next year",
        )
      }
    }

    AnimatedContent(
      targetState = year,
      transitionSpec = {
        val forward = targetState >= initialState
        val enter =
          fadeIn(tween(220)) +
            slideInHorizontally(
              animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
              initialOffsetX = { if (forward) it / 5 else -it / 5 },
            )
        val exit =
          fadeOut(tween(140)) +
            slideOutHorizontally(
              animationSpec = tween(180),
              targetOffsetX = { if (forward) -it / 5 else it / 5 },
            )
        enter togetherWith exit
      },
      label = "year_grid_switch",
      modifier = Modifier.fillMaxSize(),
    ) { targetYear ->
      LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 166.dp),
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
      ) {
        items(yearDensity, key = { it.month }) { snapshot ->
          val monthFirst = remember(targetYear, snapshot.month) { DayKey(targetYear, snapshot.month, 1) }
          val isCurrentMonth = targetYear == today.year && snapshot.month == today.month

          MiniMonthCard(
            title = monthNames.getOrElse(snapshot.month - 1) { "M${snapshot.month}" },
            monthFirst = monthFirst,
            today = today,
            selectedDate = selectedDate,
            isCurrentMonth = isCurrentMonth,
            eventCount = snapshot.eventCount,
            countsByDay = snapshot.countsByDay,
            primaryColorByDay = snapshot.primaryColorByDay,
            weekdayLetters = weekdayLetters,
            weekStartDay = weekStartDay,
            showWeekNumbers = showWeekNumbers,
            onOpenMonth = { onOpenMonth(monthFirst) },
            onOpenDay = onOpenDay,
          )
        }
      }
    }
  }
}

@Composable
private fun MiniMonthCard(
  title: String,
  monthFirst: DayKey,
  today: DayKey,
  selectedDate: DayKey,
  isCurrentMonth: Boolean,
  eventCount: Int,
  countsByDay: Map<DayKey, Int>,
  primaryColorByDay: Map<DayKey, Color>,
  weekdayLetters: List<String>,
  weekStartDay: Int,
  showWeekNumbers: Boolean,
  onOpenMonth: () -> Unit,
  onOpenDay: (DayKey) -> Unit,
) {
  val firstGridDay = remember(monthFirst, weekStartDay) { monthFirst.startOfWeek(weekStartDay) }
  val daysInMonth = remember(monthFirst) { monthFirst.daysInMonth() }
  val leadBlanks = remember(firstGridDay, monthFirst) { firstGridDay.daysUntil(monthFirst).coerceIn(0, 6) }
  val rowCount = remember(leadBlanks, daysInMonth) { ((leadBlanks + daysInMonth + 6) / 7).coerceIn(4, 6) }

  Surface(
    shape = RoundedCornerShape(18.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier =
      Modifier.fillMaxWidth()
        .then(
          if (isCurrentMonth) {
            Modifier.border(
              width = 1.dp,
              color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
              shape = RoundedCornerShape(18.dp),
            )
          } else Modifier
        )
        .clip(RoundedCornerShape(18.dp))
        .clickable(onClick = onOpenMonth)
        .testTag("year_month_${monthFirst.month}"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
          color =
            if (isCurrentMonth) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface,
        )
        if (eventCount > 0) {
          Text(
            text = eventCount.toString(),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Spacer(modifier = Modifier.height(1.dp))

      // Weekday header row
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (showWeekNumbers) {
          Text(
            text = "KW",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            modifier = Modifier.width(18.dp),
          )
        }
        weekdayLetters.forEach { letter ->
          Text(
            text = letter,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
          )
        }
      }

      // Week rows
      for (row in 0 until rowCount) {
        val rowStart = firstGridDay.plusDays(row * 7)
        val kw = rowStart.plusDays(if (weekStartDay == Calendar.MONDAY) 3 else 0).weekOfYear(weekStartDay)
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (showWeekNumbers) {
            Text(
              text = kw.toString(),
              style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
              color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
              textAlign = TextAlign.Center,
              modifier = Modifier.width(18.dp),
            )
          }
          for (col in 0 until 7) {
            val day = rowStart.plusDays(col)
            val inMonth = day.month == monthFirst.month && day.year == monthFirst.year
            val isToday = day == today
            val isSelected = day == selectedDate
            val count = if (inMonth) countsByDay[day] ?: 0 else 0
            val dotColor = primaryColorByDay[day] ?: MaterialTheme.colorScheme.primary

            Box(
              contentAlignment = Alignment.Center,
              modifier =
                Modifier.weight(1f)
                  .height(22.dp)
                  .clip(CircleShape)
                  .then(
                    if (inMonth) Modifier.clickable { onOpenDay(day) } else Modifier
                  ),
            ) {
              if (inMonth) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                  Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                      Modifier.size(16.dp)
                        .clip(CircleShape)
                        .background(
                          when {
                            isToday -> MaterialTheme.colorScheme.primary
                            isSelected -> MaterialTheme.colorScheme.primaryContainer
                            count >= 3 -> dotColor.copy(alpha = 0.24f)
                            count > 0 -> dotColor.copy(alpha = 0.14f)
                            else -> Color.Transparent
                          }
                        ),
                  ) {
                    Text(
                      text = day.day.toString(),
                      style =
                        MaterialTheme.typography.labelSmall.copy(
                          fontSize = 9.sp,
                          fontWeight = if (isToday || count > 0) FontWeight.Bold else FontWeight.Normal,
                        ),
                      color =
                        when {
                          isToday -> MaterialTheme.colorScheme.onPrimary
                          isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                          else -> MaterialTheme.colorScheme.onSurface
                        },
                      textAlign = TextAlign.Center,
                    )
                  }
                  if (count > 0 && !isToday) {
                    Box(
                      modifier =
                        Modifier.padding(top = 1.dp)
                          .size(if (count >= 2) 4.dp else 3.dp)
                          .clip(CircleShape)
                          .background(dotColor)
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}
