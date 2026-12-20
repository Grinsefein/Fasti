package com.example.ui.views

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import com.example.data.layout.CalendarLayoutEngine
import com.example.data.local.EventEntity
import com.example.data.model.DateFormatters
import com.example.data.model.DayKey
import com.example.data.model.EventType
import com.example.data.repository.CalendarRepository
import com.example.data.repository.EventOccurrence
import com.example.ui.theme.CalNowRed
import com.example.ui.theme.EventColorOption
import java.util.Calendar
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val INITIAL_PAGE = 500
private val DEFAULT_HOUR_HEIGHT: Dp = 56.dp
private val MIN_HOUR_HEIGHT_DP = 40f
private val MAX_HOUR_HEIGHT_DP = 96f
private val TIME_RAIL_WIDTH: Dp = 54.dp

@Composable
fun TimeGridView(
  daysPerPage: Int,
  selectedDate: DayKey,
  weekStartDay: Int,
  visibleEvents: List<EventEntity>,
  onDateChanged: (DayKey) -> Unit,
  onEventClick: (EventEntity) -> Unit,
  onEmptySlotClick: (DayKey, Int) -> Unit,
  onEmptySlotCreateRange: (DayKey, Int, Int) -> Unit = { d, s, _ -> onEmptySlotClick(d, s / 60) },
  onEventRescheduled: (EventEntity, Long, Long) -> Unit = { _, _, _ -> },
  modifier: Modifier = Modifier,
) {
  val anchorDate = remember(daysPerPage, weekStartDay) {
    if (daysPerPage == 7) selectedDate.startOfWeek(weekStartDay) else selectedDate
  }
  val pagerState = rememberPagerState(initialPage = INITIAL_PAGE, pageCount = { INITIAL_PAGE * 2 })
  val scrollState = rememberScrollState(initial = 400)
  val haptics = LocalHapticFeedback.current
  val density = LocalDensity.current

  var hourHeightDpValue by remember { mutableFloatStateOf(DEFAULT_HOUR_HEIGHT.value) }
  val hourHeight: Dp = hourHeightDpValue.dp

  // Live current-time clock updated every 60s
  var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
  LaunchedEffect(Unit) {
    while (true) {
      nowMillis = System.currentTimeMillis()
      delay(60_000L)
    }
  }

  LaunchedEffect(selectedDate, daysPerPage, weekStartDay) {
    val diffDays = anchorDate.daysUntil(selectedDate)
    val targetPage =
      if (daysPerPage == 7) {
        val selectedWeekStart = selectedDate.startOfWeek(weekStartDay)
        INITIAL_PAGE + (anchorDate.daysUntil(selectedWeekStart) / 7)
      } else {
        INITIAL_PAGE + Math.floorDiv(diffDays, daysPerPage)
      }
    if (targetPage != pagerState.currentPage && targetPage in 0 until pagerState.pageCount) {
      pagerState.animateScrollToPage(targetPage)
    }
  }

  LaunchedEffect(pagerState.settledPage) {
    val offsetPages = pagerState.settledPage - INITIAL_PAGE
    val pageFirstDay = anchorDate.plusDays(offsetPages * daysPerPage)
    if (selectedDate < pageFirstDay || selectedDate >= pageFirstDay.plusDays(daysPerPage)) {
      onDateChanged(pageFirstDay)
    }
  }

  val today = remember { DayKey.today() }

  // Multi-touch pinch-to-zoom without hijacking normal single-finger scroll
  val pinchModifier = Modifier.pointerInput(Unit) {
    awaitEachGesture {
      awaitFirstDown(requireUnconsumed = false)
      do {
        val event = awaitPointerEvent()
        if (event.changes.size >= 2) {
          val zoom = event.calculateZoom()
          if (zoom != 1f) {
            val next = (hourHeightDpValue * zoom).coerceIn(MIN_HOUR_HEIGHT_DP, MAX_HOUR_HEIGHT_DP)
            hourHeightDpValue = next
            event.changes.forEach { it.consume() }
          }
        }
      } while (event.changes.any { it.pressed })
    }
  }

  HorizontalPager(
    state = pagerState,
    modifier = modifier.fillMaxSize().then(pinchModifier).testTag("time_grid_pager"),
  ) { page ->
    val offsetPages = page - INITIAL_PAGE
    val pageDays =
      remember(anchorDate, offsetPages, daysPerPage) {
        (0 until daysPerPage).map { anchorDate.plusDays(offsetPages * daysPerPage + it) }
      }
    val occurrences =
      remember(visibleEvents, pageDays) {
        CalendarRepository.expandOccurrences(visibleEvents, pageDays.first(), pageDays.last())
      }
    val allDayEvents = remember(occurrences) { occurrences.filter { it.event.isAllDay } }
    val timedEvents = remember(occurrences) { occurrences.filter { !it.event.isAllDay } }

    Column(modifier = Modifier.fillMaxSize()) {
      Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column {
          Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Spacer(modifier = Modifier.width(TIME_RAIL_WIDTH))
            pageDays.forEach { day ->
              val isToday = day == today
              val isSelected = day == selectedDate
              Column(
                modifier =
                  Modifier.weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onDateChanged(day) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Text(
                  text =
                    if (daysPerPage == 7) day.shortDayName().take(1)
                    else day.shortDayName().uppercase(),
                  style = MaterialTheme.typography.labelSmall,
                  color =
                    if (isToday) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                  modifier =
                    Modifier.size(if (daysPerPage == 7) 30.dp else 36.dp)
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
                      MaterialTheme.typography.titleMedium.copy(
                        fontSize = if (daysPerPage == 7) 14.sp else 17.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                      ),
                    color =
                      when {
                        isToday -> MaterialTheme.colorScheme.onPrimary
                        isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                        else -> MaterialTheme.colorScheme.onSurface
                      },
                  )
                }
              }
            }
          }

          if (allDayEvents.isNotEmpty()) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp, end = 6.dp),
              verticalAlignment = Alignment.Top,
            ) {
              Box(
                modifier = Modifier.width(TIME_RAIL_WIDTH).padding(top = 4.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "All day",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              pageDays.forEach { day ->
                val dayAllDay = allDayEvents.filter { it.occurrenceDay == day }
                Column(
                  modifier = Modifier.weight(1f).padding(horizontal = 2.dp),
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  dayAllDay.forEach { occ ->
                    val palette = EventColorOption.fromKey(occ.event.colorKey)
                    val isDark = isSystemInDarkTheme()
                    Surface(
                      shape = RoundedCornerShape(6.dp),
                      color = palette.containerColor(isDark),
                      modifier =
                        Modifier.fillMaxWidth()
                          .clip(RoundedCornerShape(6.dp))
                          .clickable { onEventClick(occ.event) },
                    ) {
                      Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.width(3.dp).height(20.dp).background(palette.accent))
                        Text(
                          text = occ.event.title,
                          style = MaterialTheme.typography.labelSmall,
                          color = palette.onContainerColor(isDark),
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                          modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                      }
                    }
                  }
                }
              }
            }
          }
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
      }

      // Scrollable 24-Hour Timeline Grid
      val lineColor = MaterialTheme.colorScheme.outlineVariant
      Row(
        modifier =
          Modifier.fillMaxSize()
            .verticalScroll(scrollState)
            .padding(bottom = 88.dp),
      ) {
        // Hour Labels Rail
        Column(modifier = Modifier.width(TIME_RAIL_WIDTH)) {
          for (hour in 0 until 24) {
            Box(
              modifier = Modifier.height(hourHeight).fillMaxWidth().padding(end = 8.dp),
              contentAlignment = Alignment.TopEnd,
            ) {
              if (hour > 0) {
                Text(
                  text = DateFormatters.formatHourLabel(hour),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.End,
                  modifier = Modifier.offset(y = (-7).dp),
                )
              }
            }
          }
        }

        // Day Columns with Overlap-Spanning Layout & Gestures
        Box(
          modifier =
            Modifier.weight(1f)
              .height(hourHeight * 24)
              .drawBehind {
                val hourPx = hourHeight.toPx()
                for (h in 1 until 24) {
                  val y = h * hourPx
                  drawLine(
                    color = lineColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f,
                  )
                }
              }
        ) {
          Row(modifier = Modifier.fillMaxSize()) {
            pageDays.forEach { day ->
              val dayStartMs = day.startEpochMillis()
              val dayEndMs = day.plusDays(1).startEpochMillis()
              val dayTimed = timedEvents.filter { it.occurrenceDay == day }
              val packed = remember(dayTimed, hourHeightDpValue) {
                val inputs = dayTimed.map { occ ->
                  val startMin = minutesOfDay(occ.startEpochMillis).toDouble()
                  val endMin = minutesOfDay(occ.endEpochMillis).toDouble().coerceAtLeast(startMin + 5.0)
                  val finalEndMin = if (occ.endEpochMillis >= dayEndMs) 1440.0 else endMin
                  val finalStartMin = if (occ.startEpochMillis < dayStartMs) 0.0 else startMin
                  CalendarLayoutEngine.DayLayoutInput(
                    id = "${occ.event.id}_${occ.startEpochMillis}",
                    startMin = finalStartMin,
                    endMin = finalEndMin.coerceAtLeast(finalStartMin + 5.0),
                    payload = occ,
                  )
                }
                CalendarLayoutEngine.packDayColumns(
                  events = inputs,
                  hourHeight = hourHeightDpValue.toDouble(),
                  minHeight = 22.0,
                )
              }
              val isToday = day == today
              val hourPx = with(density) { hourHeight.toPx() }
              var ghostStartMin by remember { mutableStateOf<Int?>(null) }

              BoxWithConstraints(
                modifier =
                  Modifier.weight(1f)
                    .fillMaxHeight()
                    .drawBehind {
                      drawLine(
                        color = lineColor,
                        start = Offset(0f, 0f),
                        end = Offset(0f, size.height),
                        strokeWidth = 1f,
                      )
                    }
                    .pointerInput(day, hourPx) {
                      detectDragGesturesAfterLongPress(
                        onDragStart = { offset ->
                          val snapped = snapTo15(((offset.y / hourPx) * 60f).roundToInt()).coerceIn(0, 1380)
                          ghostStartMin = snapped
                          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onDrag = { change, _ ->
                          val snapped = snapTo15(((change.position.y / hourPx) * 60f).roundToInt()).coerceIn(0, 1380)
                          if (snapped != ghostStartMin) {
                            ghostStartMin = snapped
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                          }
                        },
                        onDragCancel = { ghostStartMin = null },
                        onDragEnd = {
                          val s = ghostStartMin
                          ghostStartMin = null
                          if (s != null) onEmptySlotCreateRange(day, s, s + 60)
                        },
                      )
                    }
              ) {
                val colWidth = maxWidth

                // Tap targets for quick slot creation
                Column(modifier = Modifier.fillMaxSize()) {
                  for (h in 0 until 24) {
                    Box(
                      modifier =
                        Modifier.fillMaxWidth()
                          .height(hourHeight)
                          .clickable { onEmptySlotClick(day, h) }
                    )
                  }
                }

                // Event Chips (Tonal Pastel + Left Accent Bar + Overlap Span + Move/Resize)
                packed.forEach { placed ->
                  val occ = placed.payload
                  val ev = occ.event
                  val palette = EventColorOption.fromKey(ev.colorKey)
                  val isDark = isSystemInDarkTheme()
                  val isDeclined = ev.rsvpStatus.equals("declined", ignoreCase = true)
                  val isNeedsAction = ev.rsvpStatus.equals("needs-action", ignoreCase = true)
                  val contBefore = occ.startEpochMillis < dayStartMs
                  val contAfter = occ.endEpochMillis > dayEndMs

                  var moveDeltaMin by remember(occ) { mutableIntStateOf(0) }
                  var resizeDeltaMin by remember(occ) { mutableIntStateOf(0) }

                  val baseTopDp = placed.top.dp + (hourHeight * (moveDeltaMin / 60f))
                  val baseHeightDp = (placed.height.dp + (hourHeight * (resizeDeltaMin / 60f))).coerceAtLeast(22.dp)
                  val blockWidth = (colWidth * placed.width.toFloat()) - 2.dp
                  val xOffset = (colWidth * placed.left.toFloat()) + 1.dp

                  val chipShape = RoundedCornerShape(
                    topStart = if (contBefore) 0.dp else 7.dp,
                    topEnd = if (contBefore) 0.dp else 7.dp,
                    bottomStart = if (contAfter) 0.dp else 7.dp,
                    bottomEnd = if (contAfter) 0.dp else 7.dp,
                  )
                  val dashColor = palette.accent

                  Surface(
                    shape = chipShape,
                    color = if (isDeclined) Color.Transparent else palette.containerColor(isDark),
                    modifier =
                      Modifier.offset(x = xOffset, y = baseTopDp)
                        .width(blockWidth)
                        .height(baseHeightDp)
                        .then(
                          if (isDeclined) Modifier.border(1.dp, palette.accent, chipShape)
                          else if (isNeedsAction) Modifier.drawBehind {
                            drawRect(
                              color = dashColor,
                              style = Stroke(width = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))),
                            )
                          }
                          else Modifier
                        )
                        .clip(chipShape)
                        .clickable { onEventClick(ev) }
                        .pointerInput(ev.id, hourPx) {
                          var dragAccumPx = 0f
                          detectDragGesturesAfterLongPress(
                            onDragStart = {
                              dragAccumPx = 0f
                              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDrag = { change, dragAmount ->
                              change.consume()
                              dragAccumPx += dragAmount.y
                              val nextDelta = snapTo15(((dragAccumPx / hourPx) * 60f).roundToInt())
                              if (nextDelta != moveDeltaMin) {
                                moveDeltaMin = nextDelta
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                              }
                            },
                            onDragCancel = { moveDeltaMin = 0 },
                            onDragEnd = {
                              val d = moveDeltaMin
                              moveDeltaMin = 0
                              if (d != 0) {
                                val deltaMs = d * 60_000L
                                onEventRescheduled(ev, occ.startEpochMillis + deltaMs, occ.endEpochMillis + deltaMs)
                              }
                            },
                          )
                        },
                  ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                      Row(modifier = Modifier.fillMaxSize()) {
                        Box(
                          modifier =
                            Modifier.width(3.5.dp)
                              .fillMaxHeight()
                              .background(palette.accent)
                        )
                        Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
                          val prefix =
                            when {
                              ev.resolvedEventType() == EventType.TASK && ev.isCompleted -> "☑ "
                              ev.resolvedEventType() == EventType.TASK -> "○ "
                              contBefore -> "↑ "
                              else -> ""
                            }
                          Text(
                            text = prefix + ev.title,
                            style =
                              MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = if (daysPerPage == 7) 10.sp else 12.sp,
                                textDecoration = if (isDeclined) TextDecoration.LineThrough else null,
                              ),
                            color = if (isDeclined) palette.accent else palette.onContainerColor(isDark),
                            maxLines = if (baseHeightDp > 42.dp) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                          )
                          if (baseHeightDp >= 40.dp && daysPerPage < 7) {
                            Text(
                              text = DateFormatters.formatShortTime(occ.startEpochMillis) + if (contAfter) " ↓" else "",
                              style = MaterialTheme.typography.labelSmall,
                              color = palette.onContainerColor(isDark).copy(alpha = 0.8f),
                              maxLines = 1,
                            )
                          }
                        }
                      }

                      // Bottom resize drag handle
                      Box(
                        modifier =
                          Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(10.dp)
                            .pointerInput(ev.id, hourPx) {
                              var dragAccumPx = 0f
                              detectVerticalDragGestures(
                                onDragStart = { dragAccumPx = 0f },
                                onVerticalDrag = { change, dragAmount ->
                                  change.consume()
                                  dragAccumPx += dragAmount
                                  val next = snapTo15(((dragAccumPx / hourPx) * 60f).roundToInt())
                                  if (next != resizeDeltaMin) {
                                    resizeDeltaMin = next
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                  }
                                },
                                onDragCancel = { resizeDeltaMin = 0 },
                                onDragEnd = {
                                  val d = resizeDeltaMin
                                  resizeDeltaMin = 0
                                  if (d != 0) {
                                    val newEnd = (occ.endEpochMillis + d * 60_000L).coerceAtLeast(occ.startEpochMillis + 15 * 60_000L)
                                    onEventRescheduled(ev, occ.startEpochMillis, newEnd)
                                  }
                                },
                              )
                            }
                      )
                    }
                  }
                }

                // Ghost chip for long-press creation
                val ghostMin = ghostStartMin
                if (ghostMin != null) {
                  Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                    modifier =
                      Modifier.offset(y = hourHeight * (ghostMin / 60f))
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp)
                        .height(hourHeight),
                  ) {
                    Text(
                      text = "New event (${ghostMin / 60}:${(ghostMin % 60).toString().padStart(2, '0')})",
                      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                      color = MaterialTheme.colorScheme.onPrimaryContainer,
                      modifier = Modifier.padding(6.dp),
                    )
                  }
                }

                // Current-Time Red Indicator Line
                if (isToday) {
                  val nowMinutes = minutesOfDay(nowMillis)
                  val nowY = hourHeight * (nowMinutes / 60f)
                  Row(
                    modifier = Modifier.fillMaxWidth().offset(y = nowY - 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(CalNowRed))
                    Box(modifier = Modifier.weight(1f).height(2.dp).background(CalNowRed))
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

private fun snapTo15(minutes: Int): Int = ((minutes / 15f).roundToInt()) * 15

private fun minutesOfDay(epochMillis: Long): Int {
  val cal = Calendar.getInstance().apply { timeInMillis = epochMillis }
  return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
}
