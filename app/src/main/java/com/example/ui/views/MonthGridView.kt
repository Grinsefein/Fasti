package com.example.ui.views

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.layout.CalendarLayoutEngine
import com.example.data.local.EventEntity
import com.example.data.model.DateFormatters
import com.example.data.model.DayKey
import com.example.data.repository.CalendarRepository
import com.example.ui.theme.EventColorOption
import java.util.Calendar

private const val MONTH_ANCHOR_PAGE = 240
private const val MAX_MONTH_LANES = 3

@Composable
fun MonthGridView(
  selectedDate: DayKey,
  weekStartDay: Int,
  visibleEvents: List<EventEntity>,
  onSelectDate: (DayKey) -> Unit,
  onEventClick: (EventEntity) -> Unit,
  modifier: Modifier = Modifier,
) {
  val anchorMonth = remember { DayKey(DayKey.today().year, DayKey.today().month, 1) }
  val pagerState =
    rememberPagerState(initialPage = MONTH_ANCHOR_PAGE, pageCount = { MONTH_ANCHOR_PAGE * 2 })
  val today = remember { DayKey.today() }

  LaunchedEffect(selectedDate.year, selectedDate.month) {
    val monthsDiff =
      (selectedDate.year - anchorMonth.year) * 12 + (selectedDate.month - anchorMonth.month)
    val targetPage = MONTH_ANCHOR_PAGE + monthsDiff
    if (targetPage != pagerState.currentPage && targetPage in 0 until pagerState.pageCount) {
      pagerState.animateScrollToPage(targetPage)
    }
  }

  LaunchedEffect(pagerState.settledPage) {
    val offset = pagerState.settledPage - MONTH_ANCHOR_PAGE
    val pageMonth = anchorMonth.plusMonths(offset)
    if (selectedDate.year != pageMonth.year || selectedDate.month != pageMonth.month) {
      onSelectDate(pageMonth)
    }
  }

  Column(modifier = modifier.fillMaxSize().testTag("month_grid_view")) {
    val baseLetters = listOf("S", "M", "T", "W", "T", "F", "S")
    val offset = (weekStartDay - Calendar.SUNDAY).coerceIn(0, 6)
    val orderedLetters = (0 until 7).map { baseLetters[(offset + it) % 7] }
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
      orderedLetters.forEach { d ->
        Text(
          text = d,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.weight(1f),
        )
      }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    HorizontalPager(
      state = pagerState,
      modifier = Modifier.weight(1f).fillMaxWidth(),
    ) { page ->
      val monthFirst = anchorMonth.plusMonths(page - MONTH_ANCHOR_PAGE)
      val gridStart = monthFirst.startOfWeek(weekStartDay)
      val gridEnd = gridStart.plusDays(41)
      val laneInputs = remember(visibleEvents, gridStart) {
        val occs = CalendarRepository.expandOccurrences(visibleEvents, gridStart, gridEnd)
        occs.groupBy { it.event.id to (it.event.seriesParentId ?: "") }.mapNotNull { (_, group) ->
          val first = group.minByOrNull { it.occurrenceDay } ?: return@mapNotNull null
          val last = group.maxByOrNull { it.occurrenceDay } ?: return@mapNotNull null
          val s = first.occurrenceDay
          val e = last.occurrenceDay
          CalendarLayoutEngine.MonthLaneInput(
            id = "${first.event.id}_${s.year}-${s.month}-${s.day}",
            startDate = formatIso(s),
            endDateInclusive = formatIso(e),
            payload = first.event,
          )
        }
      }
      val isDark = isSystemInDarkTheme()

      Column(modifier = Modifier.fillMaxSize()) {
        for (week in 0 until 6) {
          val weekStartDayKey = gridStart.plusDays(week * 7)
          val packedWeek = remember(weekStartDayKey, laneInputs) {
            CalendarLayoutEngine.packMonthWeekLanes(
              weekStart = formatIso(weekStartDayKey),
              events = laneInputs,
              maxLanes = MAX_MONTH_LANES,
            )
          }

          BoxWithConstraints(
            modifier = Modifier.weight(1f).fillMaxWidth(),
          ) {
            val colWidth = maxWidth / 7f

            // Background day cells + date numbers
            Row(modifier = Modifier.fillMaxSize()) {
              for (col in 0 until 7) {
                val day = weekStartDayKey.plusDays(col)
                val inMonth = day.month == monthFirst.month
                val isToday = day == today
                val isSelected = day == selectedDate

                Box(
                  modifier =
                    Modifier.weight(1f)
                      .fillMaxHeight()
                      .border(0.4.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                      .background(
                        if (isSelected && !isToday) {
                          MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                        } else Color.Transparent
                      )
                      .clickable { onSelectDate(day) }
                      .padding(top = 3.dp),
                  contentAlignment = Alignment.TopCenter,
                ) {
                  Box(
                    modifier =
                      Modifier.size(22.dp)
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
                        MaterialTheme.typography.labelSmall.copy(
                          fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Medium,
                          fontSize = 11.sp,
                        ),
                      color =
                        when {
                          isToday -> MaterialTheme.colorScheme.onPrimary
                          isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                          inMonth -> MaterialTheme.colorScheme.onSurface
                          else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        },
                    )
                  }
                }
              }
            }

            // Lane-packed continuous spanning event bars (Tonal pastel + left accent bar)
            packedWeek.segments.forEach { seg ->
              val ev = seg.payload
              val palette = EventColorOption.fromKey(ev.colorKey)
              val isDeclined = ev.rsvpStatus.equals("declined", ignoreCase = true)
              val barX = colWidth * seg.startCol + 1.5.dp
              val barW = (colWidth * seg.span) - 3.dp
              val barY = 27.dp + (seg.lane * 17).dp

              Row(
                modifier =
                  Modifier.offset(x = barX, y = barY)
                    .width(barW)
                    .height(15.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.containerColor(isDark).copy(alpha = if (isDeclined) 0.55f else 1f))
                    .clickable { onEventClick(ev) },
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Box(modifier = Modifier.width(2.5.dp).fillMaxHeight().background(palette.accent))
                Text(
                  text = ev.title,
                  style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    textDecoration = if (isDeclined) TextDecoration.LineThrough else null,
                  ),
                  color = palette.onContainerColor(isDark),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.padding(horizontal = 3.dp),
                )
              }
            }

            // Overflow "+n" indicators
            packedWeek.overflowByDay.forEach { (colIdx, count) ->
              Text(
                text = "+$count",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier =
                  Modifier.offset(x = colWidth * colIdx + 4.dp, y = 27.dp + (MAX_MONTH_LANES * 17).dp)
                    .clickable { onSelectDate(weekStartDayKey.plusDays(colIdx)) },
              )
            }
          }
        }
      }
    }

    // Selected Day Quick Agenda Peek Strip at Bottom
    val dayOccurrences =
      remember(visibleEvents, selectedDate) {
        CalendarRepository.expandOccurrences(visibleEvents, selectedDate, selectedDate)
      }
    Surface(
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      tonalElevation = 2.dp,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 88.dp)) {
        Text(
          text = selectedDate.shortMonthDay(),
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (dayOccurrences.isEmpty()) {
          Text(
            text = "No events on this day",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(dayOccurrences, key = { "${it.event.id}_${it.startEpochMillis}" }) { occ ->
              val palette = EventColorOption.fromKey(occ.event.colorKey)
              val isDark = isSystemInDarkTheme()
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.containerColor(isDark),
                modifier =
                  Modifier.width(170.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onEventClick(occ.event) },
              ) {
                Row(modifier = Modifier.height(54.dp), verticalAlignment = Alignment.CenterVertically) {
                  Box(modifier = Modifier.width(3.5.dp).fillMaxHeight().background(palette.accent))
                  Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(
                      text = occ.event.title,
                      style = MaterialTheme.typography.labelLarge,
                      color = palette.onContainerColor(isDark),
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                      text =
                        DateFormatters.formatTimeRange(
                          occ.startEpochMillis,
                          occ.endEpochMillis,
                          occ.event.isAllDay,
                        ),
                      style = MaterialTheme.typography.bodySmall,
                      color = palette.onContainerColor(isDark).copy(alpha = 0.8f),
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

private fun formatIso(dk: DayKey): String =
  String.format("%04d-%02d-%02d", dk.year, dk.month + 1, dk.day)
