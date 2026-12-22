package com.lateinlabs.chronoself.ui.views

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.lateinlabs.chronoself.data.layout.CalendarLayoutEngine
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DateFormatters
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import com.lateinlabs.chronoself.data.repository.EventOccurrence
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import java.util.Calendar
import kotlin.math.absoluteValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MONTH_ANCHOR_PAGE = 240
private const val MAX_MONTH_LANES = 3

/**
 * Splits expanded occurrences into contiguous day runs per event/override so that
 * true multi-day events span smoothly across columns while discrete recurring
 * occurrences render only on their own dates instead of stretching across the month.
 */
internal fun buildContiguousMonthLanes(
  occurrences: List<EventOccurrence>
): List<CalendarLayoutEngine.MonthLaneInput<EventEntity>> {
  if (occurrences.isEmpty()) return emptyList()
  val result = mutableListOf<CalendarLayoutEngine.MonthLaneInput<EventEntity>>()
  val grouped = occurrences.groupBy { it.event.id to (it.event.seriesParentId ?: "") }

  grouped.values.forEach { group ->
    val sortedByDay =
      group
        .distinctBy { it.occurrenceDay }
        .sortedBy { it.occurrenceDay }
    if (sortedByDay.isEmpty()) return@forEach

    var runStart = sortedByDay.first()
    var runEnd = sortedByDay.first()

    for (idx in 1 until sortedByDay.size) {
      val current = sortedByDay[idx]
      if (current.occurrenceDay == runEnd.occurrenceDay.plusDays(1)) {
        runEnd = current
      } else {
        result.add(
          CalendarLayoutEngine.MonthLaneInput(
            id = "${runStart.event.id}_${runStart.occurrenceDay.toIsoDate()}",
            startDate = runStart.occurrenceDay.toIsoDate(),
            endDateInclusive = runEnd.occurrenceDay.toIsoDate(),
            payload = runStart.event,
          )
        )
        runStart = current
        runEnd = current
      }
    }

    result.add(
      CalendarLayoutEngine.MonthLaneInput(
        id = "${runStart.event.id}_${runStart.occurrenceDay.toIsoDate()}",
        startDate = runStart.occurrenceDay.toIsoDate(),
        endDateInclusive = runEnd.occurrenceDay.toIsoDate(),
        payload = runStart.event,
      )
    )
  }

  return result
}

@Composable
fun MonthGridView(
  selectedDate: DayKey,
  weekStartDay: Int,
  visibleEvents: List<EventEntity>,
  onSelectDate: (DayKey) -> Unit,
  onEventClick: (EventEntity) -> Unit,
  showWeekNumbers: Boolean = true,
  onToggleTask: (EventEntity) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val anchorMonth = remember { DayKey(DayKey.today().year, DayKey.today().month, 1) }
  val pagerState =
    rememberPagerState(initialPage = MONTH_ANCHOR_PAGE, pageCount = { MONTH_ANCHOR_PAGE * 2 })
  val today = remember { DayKey.today() }
  val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

  val gridCanvasColor =
    if (isDark) MaterialTheme.colorScheme.background
    else MaterialTheme.colorScheme.surfaceContainerLow
  val tileSurfaceColor =
    if (isDark) MaterialTheme.colorScheme.surfaceContainer
    else MaterialTheme.colorScheme.surfaceContainerLowest
  val outOfMonthTileColor =
    if (isDark) MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.45f)
    else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f)

  LaunchedEffect(selectedDate.year, selectedDate.month) {
    val monthsDiff =
      (selectedDate.year - anchorMonth.year) * 12 + (selectedDate.month - anchorMonth.month)
    val targetPage = MONTH_ANCHOR_PAGE + monthsDiff
    if (
      !pagerState.isScrollInProgress &&
        targetPage != pagerState.currentPage &&
        targetPage in 0 until pagerState.pageCount
    ) {
      pagerState.animateScrollToPage(targetPage)
    }
  }

  LaunchedEffect(pagerState.settledPage) {
    val offset = pagerState.settledPage - MONTH_ANCHOR_PAGE
    val pageMonth = anchorMonth.plusMonths(offset)
    if (selectedDate.year != pageMonth.year || selectedDate.month != pageMonth.month) {
      val keepDay =
        if (pageMonth.year == today.year && pageMonth.month == today.month) today
        else pageMonth
      onSelectDate(keepDay)
    }
  }

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .background(gridCanvasColor)
        .testTag("month_grid_view")
  ) {
    // Weekday headers strip
    val baseLetters = listOf("S", "M", "T", "W", "T", "F", "S")
    val offset = (weekStartDay - Calendar.SUNDAY).coerceIn(0, 6)
    val orderedLetters = (0 until 7).map { baseLetters[(offset + it) % 7] }
    val kwRailWidth = if (showWeekNumbers) 22.dp else 0.dp
    Surface(
      color = MaterialTheme.colorScheme.surface,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (showWeekNumbers) {
          Text(
            text = "KW",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
            textAlign = TextAlign.Center,
            modifier = Modifier.width(kwRailWidth),
          )
        }
        orderedLetters.forEach { d ->
          Text(
            text = d,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
          )
        }
      }
    }

    Spacer(modifier = Modifier.height(4.dp))

    val tileShape = remember { RoundedCornerShape(10.dp) }
    val barShape = remember { RoundedCornerShape(5.dp) }

    HorizontalPager(
      state = pagerState,
      modifier = Modifier.weight(1f).fillMaxWidth(),
    ) { page ->
      val monthFirst = remember(anchorMonth, page) { anchorMonth.plusMonths(page - MONTH_ANCHOR_PAGE) }
      val gridStart = remember(monthFirst, weekStartDay) { monthFirst.startOfWeek(weekStartDay) }
      val gridEnd = remember(gridStart) { gridStart.plusDays(41) }
      val packedWeeks by
        produceState<List<CalendarLayoutEngine.MonthLaneResult<EventEntity>>?>(
          initialValue = null,
          visibleEvents,
          gridStart,
          gridEnd,
        ) {
          value =
            withContext(Dispatchers.Default) {
              val occs = CalendarRepository.expandOccurrences(visibleEvents, gridStart, gridEnd)
              val lanes = buildContiguousMonthLanes(occs)
              (0 until 6).map { w ->
                CalendarLayoutEngine.packMonthWeekLanes(
                  weekStart = gridStart.plusDays(w * 7).toIsoDate(),
                  events = lanes,
                  maxLanes = MAX_MONTH_LANES,
                )
              }
            }
        }

      Column(
        modifier =
          Modifier.fillMaxSize()
            .graphicsLayer {
              val pageOffset =
                ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                  .absoluteValue
                  .coerceIn(0f, 1f)
              val scale = 1f - (pageOffset * 0.035f)
              scaleX = scale
              scaleY = scale
              alpha = 1f - (pageOffset * 0.22f)
            }
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        for (week in 0 until 6) {
          val weekStartDayKey = remember(gridStart, week) { gridStart.plusDays(week * 7) }
          val packedWeek = packedWeeks?.getOrNull(week)

          val kwNumber =
            remember(weekStartDayKey, weekStartDay) {
              weekStartDayKey.plusDays(if (weekStartDay == Calendar.MONDAY) 3 else 0).weekOfYear(weekStartDay)
            }
          BoxWithConstraints(
            modifier = Modifier.weight(1f).fillMaxWidth(),
          ) {
            val colWidth = (maxWidth - kwRailWidth) / 7f

            // Rounded Expressive Day Tiles separated by clean gaps
            Row(
              modifier = Modifier.fillMaxSize(),
              horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
              if (showWeekNumbers) {
                Box(
                  modifier =
                    Modifier.width(kwRailWidth)
                      .fillMaxHeight()
                      .padding(top = 6.dp),
                  contentAlignment = Alignment.TopCenter,
                ) {
                  Text(
                    text = kwNumber.toString(),
                    style =
                      MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                      ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                  )
                }
              }
              for (col in 0 until 7) {
                val day = remember(weekStartDayKey, col) { weekStartDayKey.plusDays(col) }
                val inMonth = day.month == monthFirst.month
                val isToday = day == today
                val isSelected = day == selectedDate

                val dayCircleBg by
                  animateColorAsState(
                    targetValue =
                      when {
                        isToday -> MaterialTheme.colorScheme.primary
                        isSelected -> MaterialTheme.colorScheme.primaryContainer
                        else -> Color.Transparent
                      },
                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                    label = "month_day_circle",
                  )
                val dayCircleScale by
                  animateFloatAsState(
                    targetValue = if (isSelected || isToday) 1f else 0.94f,
                    animationSpec =
                      spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium,
                      ),
                    label = "month_day_scale",
                  )

                Box(
                  modifier =
                    Modifier.weight(1f)
                      .fillMaxHeight()
                      .clip(tileShape)
                      .background(
                        when {
                          isToday -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.25f else 0.42f)
                          inMonth -> tileSurfaceColor
                          else -> outOfMonthTileColor
                        }
                      )
                      .then(
                        when {
                          isSelected -> Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, tileShape)
                          isToday -> Modifier.border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), tileShape)
                          else -> Modifier
                        }
                      )
                      .clickable { onSelectDate(day) }
                      .padding(top = 4.dp),
                  contentAlignment = Alignment.TopCenter,
                ) {
                  Box(
                    modifier =
                      Modifier.size(22.dp)
                        .graphicsLayer {
                          scaleX = dayCircleScale
                          scaleY = dayCircleScale
                        }
                        .clip(CircleShape)
                        .background(dayCircleBg),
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
                          else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f)
                        },
                    )
                  }
                }
              }
            }

            // Lane-packed tonal event bars with rounded left accent pills
            packedWeek?.segments?.forEach { seg ->
              val ev = seg.payload
              val palette = EventColorOption.fromKey(ev.colorKey)
              val isDeclined = ev.rsvpStatus.equals("declined", ignoreCase = true)
              val barX = kwRailWidth + colWidth * seg.startCol + 3.dp
              val barW = (colWidth * seg.span) - 6.dp
              val barY = 29.dp + (seg.lane * 17).dp

              Row(
                modifier =
                  Modifier.offset(x = barX, y = barY)
                    .width(barW.coerceAtLeast(12.dp))
                    .height(15.dp)
                    .clip(barShape)
                    .background(
                      palette.containerColor(isDark).copy(alpha = if (isDeclined) 0.52f else 1f)
                    )
                    .clickable { onEventClick(ev) },
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Box(
                  modifier =
                    Modifier.padding(start = 2.dp, top = 2.dp, bottom = 2.dp)
                      .width(3.dp)
                      .fillMaxHeight()
                      .clip(CircleShape)
                      .background(palette.accent)
                )
                Text(
                  text = ev.title,
                  style =
                    MaterialTheme.typography.labelSmall.copy(
                      fontSize = 9.5.sp,
                      fontWeight = FontWeight.SemiBold,
                      textDecoration = if (isDeclined) TextDecoration.LineThrough else null,
                    ),
                  color = palette.onContainerColor(isDark),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.padding(horizontal = 4.dp),
                )
              }
            }

            // Overflow "+n" indicators styled as soft rounded pills
            packedWeek?.overflowByDay?.forEach { (colIdx, count) ->
              Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier =
                  Modifier.offset(
                      x = kwRailWidth + colWidth * colIdx + 4.dp,
                      y = 29.dp + (MAX_MONTH_LANES * 17).dp,
                    )
                    .clickable { onSelectDate(weekStartDayKey.plusDays(colIdx)) },
              ) {
                Text(
                  text = "+$count",
                  style =
                    MaterialTheme.typography.labelSmall.copy(
                      fontSize = 9.sp,
                      fontWeight = FontWeight.Bold,
                    ),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
              }
            }
          }
        }
      }
    }

    // Selected Day Quick Agenda Sheet (Expressive rounded top panel with nav bar insets)
    val dayOccurrences by
      produceState<List<EventOccurrence>>(initialValue = emptyList(), visibleEvents, selectedDate) {
        value =
          withContext(Dispatchers.Default) {
            CalendarRepository.expandOccurrences(visibleEvents, selectedDate, selectedDate)
          }
      }
    Surface(
      shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
      color = MaterialTheme.colorScheme.surface,
      tonalElevation = 2.dp,
      shadowElevation = 4.dp,
      modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    ) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 76.dp)
      ) {
        Box(
          modifier =
            Modifier.align(Alignment.CenterHorizontally)
              .width(34.dp)
              .height(4.dp)
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.outlineVariant)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          AnimatedContent(
            targetState = selectedDate,
            transitionSpec = {
              val forward = targetState >= initialState
              (fadeIn(tween(150)) + slideInVertically { if (forward) it / 2 else -it / 2 }) togetherWith
                (fadeOut(tween(110)) + slideOutVertically { if (forward) -it / 2 else it / 2 })
            },
            label = "agenda_date_title",
          ) { d ->
            Text(
              text = d.shortMonthDay(),
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
          AnimatedContent(
            targetState = dayOccurrences.size,
            transitionSpec = {
              (fadeIn(tween(150)) + scaleIn(initialScale = 0.7f)) togetherWith
                (fadeOut(tween(100)) + scaleOut(targetScale = 0.7f))
            },
            label = "agenda_count_badge",
          ) { cnt ->
            if (cnt > 0) {
              Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
              ) {
                Text(
                  text = "$cnt",
                  style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
              }
            }
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
        AnimatedContent(
          targetState = selectedDate to dayOccurrences,
          transitionSpec = {
            (fadeIn(tween(180)) + slideInVertically { it / 5 }) togetherWith
              (fadeOut(tween(120)) + slideOutVertically { -it / 6 })
          },
          label = "agenda_cards_swap",
        ) { (_, occList) ->
          if (occList.isEmpty()) {
            Text(
              text = "No events on this day",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              items(occList, key = { "${it.event.id}_${it.startEpochMillis}" }) { occ ->
                val palette = EventColorOption.fromKey(occ.event.colorKey)
                val checkScale by
                  animateFloatAsState(
                    targetValue = if (occ.event.isCompleted) 1.08f else 0.96f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "month_task_bounce",
                  )
                Surface(
                  shape = RoundedCornerShape(14.dp),
                  color = palette.containerColor(isDark),
                  modifier =
                    Modifier.width(184.dp)
                      .clip(RoundedCornerShape(14.dp))
                      .clickable { onEventClick(occ.event) },
                ) {
                  Row(
                    modifier = Modifier.height(60.dp).padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    if (occ.event.resolvedEventType() == EventType.TASK) {
                      IconButton(
                        onClick = { onToggleTask(occ.event) },
                        modifier = Modifier.testTag("month_task_toggle_${occ.event.id}"),
                      ) {
                        Icon(
                          imageVector =
                            if (occ.event.isCompleted) Icons.Filled.CheckCircle
                            else Icons.Filled.RadioButtonUnchecked,
                          contentDescription = "Toggle task completion",
                          tint = palette.accent,
                          modifier =
                            Modifier.size(20.dp).graphicsLayer {
                              scaleX = checkScale
                              scaleY = checkScale
                            },
                        )
                      }
                    } else {
                      Box(
                        modifier =
                          Modifier.width(4.dp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(palette.accent)
                      )
                      Spacer(modifier = Modifier.width(8.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = occ.event.title,
                        style =
                          MaterialTheme.typography.labelLarge.copy(
                            textDecoration =
                              if (occ.event.isCompleted) TextDecoration.LineThrough else null
                          ),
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
                        color = palette.onContainerColor(isDark).copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
}
