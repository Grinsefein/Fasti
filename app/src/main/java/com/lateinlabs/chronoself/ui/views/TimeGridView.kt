package com.lateinlabs.chronoself.ui.views

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import com.lateinlabs.chronoself.data.layout.CalendarLayoutEngine
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DateFormatters
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.TimeZoneOptions
import com.lateinlabs.chronoself.data.repository.CalendarRepository
import com.lateinlabs.chronoself.data.repository.EventOccurrence
import com.lateinlabs.chronoself.ui.theme.CalNowRed
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.absoluteValue
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val INITIAL_PAGE = 500
private val DEFAULT_HOUR_HEIGHT: Dp = 56.dp
private val MIN_HOUR_HEIGHT_DP = 42f
private val MAX_HOUR_HEIGHT_DP = 96f
private val TIME_RAIL_WIDTH: Dp = 54.dp
private val SECONDARY_RAIL_WIDTH: Dp = 42.dp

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
  onToggleTask: (EventEntity) -> Unit = {},
  showWeekNumbers: Boolean = true,
  showSecondaryTimeZone: Boolean = false,
  secondaryTimeZoneId: String = "UTC",
  modifier: Modifier = Modifier,
) {
  val anchorDate = remember(daysPerPage, weekStartDay) {
    if (daysPerPage == 7) selectedDate.startOfWeek(weekStartDay) else selectedDate
  }
  val pagerState = rememberPagerState(initialPage = INITIAL_PAGE, pageCount = { INITIAL_PAGE * 2 })
  val scrollState = rememberScrollState(initial = 440)
  val haptics = LocalHapticFeedback.current
  val density = LocalDensity.current
  val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

  var hourHeightDpValue by remember { mutableFloatStateOf(DEFAULT_HOUR_HEIGHT.value) }
  val hourHeight: Dp = hourHeightDpValue.dp
  val hourGap: Dp = if (daysPerPage == 7) 3.dp else 4.dp
  val colGap: Dp = if (daysPerPage == 7) 3.dp else 4.dp
  val tileCorner: Dp = if (daysPerPage == 7) 9.dp else 12.dp
  val hourPitch: Dp = hourHeight + hourGap
  val tileShape = remember(tileCorner) { RoundedCornerShape(tileCorner) }

  val gridCanvasColor =
    if (isDark) MaterialTheme.colorScheme.background
    else MaterialTheme.colorScheme.surfaceContainerLow
  val hourTileColor =
    if (isDark) MaterialTheme.colorScheme.surfaceContainer
    else MaterialTheme.colorScheme.surfaceContainerLowest
  val currentHourTint =
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.25f else 0.34f)
  val currentHourBorder = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
  val halfHourGuideColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)
  val halfHourDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 8f)) }
  val overrideDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 7f)) }

  // Live current-time clock updated every 60s
  var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
  LaunchedEffect(Unit) {
    while (true) {
      nowMillis = System.currentTimeMillis()
      delay(60_000L)
    }
  }

  val nowCal = remember(nowMillis) { Calendar.getInstance().apply { timeInMillis = nowMillis } }
  val currentHourOfDay = nowCal.get(Calendar.HOUR_OF_DAY)

  LaunchedEffect(selectedDate, daysPerPage, weekStartDay) {
    val diffDays = anchorDate.daysUntil(selectedDate)
    val targetPage =
      if (daysPerPage == 7) {
        val selectedWeekStart = selectedDate.startOfWeek(weekStartDay)
        INITIAL_PAGE + (anchorDate.daysUntil(selectedWeekStart) / 7)
      } else {
        INITIAL_PAGE + Math.floorDiv(diffDays, daysPerPage)
      }
    if (
      !pagerState.isScrollInProgress &&
        targetPage != pagerState.currentPage &&
        targetPage in 0 until pagerState.pageCount
    ) {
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
    modifier =
      modifier
        .fillMaxSize()
        .background(gridCanvasColor)
        .then(pinchModifier)
        .testTag("time_grid_pager"),
  ) { page ->
    val offsetPages = page - INITIAL_PAGE
    val pageDays =
      remember(anchorDate, offsetPages, daysPerPage) {
        (0 until daysPerPage).map { anchorDate.plusDays(offsetPages * daysPerPage + it) }
      }
    val pageData by
      produceState<Triple<Map<DayKey, List<EventOccurrence>>, Map<DayKey, List<EventOccurrence>>, Boolean>>(
        initialValue = Triple(emptyMap(), emptyMap(), false),
        visibleEvents,
        pageDays,
      ) {
        value =
          withContext(Dispatchers.Default) {
            val occs = CalendarRepository.expandOccurrences(visibleEvents, pageDays.first(), pageDays.last())
            val allDayMap = occs.filter { it.event.isAllDay }.groupBy { it.occurrenceDay }
            val timedMap = occs.filter { !it.event.isAllDay }.groupBy { it.occurrenceDay }
            Triple(allDayMap, timedMap, allDayMap.isNotEmpty())
          }
      }
    val allDayByDay = pageData.first
    val timedByDay = pageData.second
    val hasAllDayEvents = pageData.third

    val totalRailWidth =
      if (showSecondaryTimeZone) TIME_RAIL_WIDTH + SECONDARY_RAIL_WIDTH else TIME_RAIL_WIDTH
    val kwNumber =
      remember(pageDays, weekStartDay) {
        pageDays.first().plusDays(if (daysPerPage == 7 && weekStartDay == Calendar.MONDAY) 3 else 0)
          .weekOfYear(weekStartDay)
      }
    val refMillis = remember(pageDays) { pageDays.first().epochMillisAt(12, 0) }
    val primaryZoneCode = remember(refMillis) { TimeZoneOptions.shortZoneCode("", refMillis) }
    val secondaryZoneCode =
      remember(secondaryTimeZoneId, refMillis) {
        TimeZoneOptions.shortZoneCode(secondaryTimeZoneId, refMillis)
      }
    val secondaryTz =
      remember(secondaryTimeZoneId) { TimeZoneOptions.resolveTimeZone(secondaryTimeZoneId) }
    val localTz = remember { TimeZone.getDefault() }
    val secondaryHours =
      remember(showSecondaryTimeZone, refMillis, secondaryTz, localTz) {
        if (!showSecondaryTimeZone) IntArray(0)
        else {
          val localCal = Calendar.getInstance(localTz)
          val secCal = Calendar.getInstance(secondaryTz)
          val firstDay = pageDays.first()
          IntArray(24) { h ->
            localCal.set(firstDay.year, firstDay.month - 1, firstDay.day, h, 0, 0)
            localCal.set(Calendar.MILLISECOND, 0)
            secCal.timeInMillis = localCal.timeInMillis
            secCal.get(Calendar.HOUR_OF_DAY)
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
            val s = 1f - (pageOffset * 0.03f)
            scaleX = s
            scaleY = s
            alpha = 1f - (pageOffset * 0.2f)
          }
          .background(gridCanvasColor),
    ) {
      // Expressive Day Header Strip
      Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column {
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .padding(top = 6.dp, bottom = if (!hasAllDayEvents) 8.dp else 4.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            // Left header cell showing optional KW badge + dual TZ labels
            Column(
              modifier = Modifier.width(totalRailWidth).padding(horizontal = 4.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              if (showWeekNumbers) {
                Surface(
                  shape = RoundedCornerShape(6.dp),
                  color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                ) {
                  Text(
                    text = "KW $kwNumber",
                    style =
                      MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                      ),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                  )
                }
              }
              if (showSecondaryTimeZone) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                  Text(
                    text = secondaryZoneCode,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                  )
                  Text(
                    text = primaryZoneCode,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                  )
                }
              }
            }
            Row(
              modifier = Modifier.weight(1f),
              horizontalArrangement = Arrangement.spacedBy(colGap),
            ) {
              pageDays.forEach { day ->
                val isToday = day == today
                val isSelected = day == selectedDate
                val headerBg by
                  animateColorAsState(
                    targetValue =
                      when {
                        isToday -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.26f else 0.45f)
                        isSelected -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)
                        else -> Color.Transparent
                      },
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "grid_header_bg",
                  )
                val circleBg by
                  animateColorAsState(
                    targetValue =
                      when {
                        isToday -> MaterialTheme.colorScheme.primary
                        isSelected -> MaterialTheme.colorScheme.primaryContainer
                        else -> Color.Transparent
                      },
                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                    label = "grid_header_circle",
                  )
                val circleScale by
                  animateFloatAsState(
                    targetValue = if (isToday || isSelected) 1f else 0.92f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "grid_header_scale",
                  )
                Column(
                  modifier =
                    Modifier.weight(1f)
                      .clip(RoundedCornerShape(14.dp))
                      .background(headerBg)
                      .clickable { onDateChanged(day) }
                      .padding(vertical = 5.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                  Text(
                    text =
                      if (daysPerPage == 7) day.shortDayName().take(1)
                      else day.shortDayName().uppercase(),
                    style =
                      MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium
                      ),
                    color =
                      if (isToday) MaterialTheme.colorScheme.primary
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  Spacer(modifier = Modifier.height(3.dp))
                  Box(
                    modifier =
                      Modifier.size(if (daysPerPage == 7) 28.dp else 34.dp)
                        .graphicsLayer {
                          scaleX = circleScale
                          scaleY = circleScale
                        }
                        .clip(CircleShape)
                        .background(circleBg),
                    contentAlignment = Alignment.Center,
                  ) {
                    Text(
                      text = day.day.toString(),
                      style =
                        MaterialTheme.typography.titleMedium.copy(
                          fontSize = if (daysPerPage == 7) 13.sp else 16.sp,
                          fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.SemiBold,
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
          }

          if (hasAllDayEvents) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp, end = 6.dp),
              verticalAlignment = Alignment.Top,
            ) {
              Box(
                modifier = Modifier.width(totalRailWidth).padding(top = 4.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "All day",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(colGap),
              ) {
                pageDays.forEach { day ->
                  val dayAllDay = allDayByDay[day].orEmpty()
                  Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                  ) {
                    dayAllDay.forEach { occ ->
                      val palette = EventColorOption.fromKey(occ.event.colorKey)
                      Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.containerColor(isDark),
                        modifier =
                          Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onEventClick(occ.event) },
                      ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                          Box(
                            modifier =
                              Modifier.padding(start = 3.dp, top = 3.dp, bottom = 3.dp)
                                .width(3.dp)
                                .height(16.dp)
                                .clip(CircleShape)
                                .background(palette.accent)
                          )
                          Text(
                            text = occ.event.title,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.onContainerColor(isDark),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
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

      // Scrollable 24-Hour Expressive Rounded-Tile Timeline Grid
      Row(
        modifier =
          Modifier.fillMaxSize()
            .verticalScroll(scrollState)
            .navigationBarsPadding()
            .padding(top = 6.dp, end = 6.dp, bottom = 92.dp),
      ) {
        // Optional Secondary Time Zone Hour Rail (live DST offset aware)
        if (showSecondaryTimeZone) {
          Column(
            modifier = Modifier.width(SECONDARY_RAIL_WIDTH),
            verticalArrangement = Arrangement.spacedBy(hourGap),
          ) {
            for (hour in 0 until 24) {
              val secHour = secondaryHours.getOrElse(hour) { hour }
              Box(
                modifier = Modifier.height(hourHeight).fillMaxWidth().padding(end = 4.dp),
                contentAlignment = Alignment.TopEnd,
              ) {
                if (hour > 0) {
                  Text(
                    text = String.format(java.util.Locale.US, "%02d", secHour),
                    style =
                      MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = if (hour == currentHourOfDay) FontWeight.Bold else FontWeight.Normal,
                      ),
                    color =
                      if (hour == currentHourOfDay) MaterialTheme.colorScheme.primary
                      else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    textAlign = TextAlign.End,
                    modifier = Modifier.offset(y = (-7).dp),
                  )
                }
              }
            }
          }
        }

        // Primary Hour Labels Rail aligned with top edge of each rounded hour tile
        Column(
          modifier = Modifier.width(TIME_RAIL_WIDTH),
          verticalArrangement = Arrangement.spacedBy(hourGap),
        ) {
          for (hour in 0 until 24) {
            Box(
              modifier = Modifier.height(hourHeight).fillMaxWidth().padding(end = 8.dp),
              contentAlignment = Alignment.TopEnd,
            ) {
              if (hour > 0) {
                Text(
                  text = DateFormatters.formatHourLabel(hour),
                  style =
                    MaterialTheme.typography.labelSmall.copy(
                      fontWeight = if (hour == currentHourOfDay) FontWeight.Bold else FontWeight.Medium,
                      fontSize = 10.5.sp,
                    ),
                  color =
                    if (hour == currentHourOfDay) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.End,
                  modifier = Modifier.offset(y = (-7).dp),
                )
              }
            }
          }
        }

        // Day Columns: Distinct rounded hour cards separated by crisp gaps
        Row(
          modifier = Modifier.weight(1f).height(hourPitch * 24 - hourGap),
          horizontalArrangement = Arrangement.spacedBy(colGap),
        ) {
          pageDays.forEach { day ->
            val dayStartMs = remember(day) { day.startEpochMillis() }
            val dayEndMs = remember(day) { day.plusDays(1).startEpochMillis() }
            val dayTimed = timedByDay[day].orEmpty()
            val packed =
              remember(dayTimed, hourPitch) {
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
                  hourHeight = hourPitch.value.toDouble(),
                  minHeight = 24.0,
                )
              }
            val isToday = day == today
            val pitchPx = with(density) { hourPitch.toPx() }
            var ghostStartMin by remember { mutableStateOf<Int?>(null) }

            BoxWithConstraints(
              modifier =
                Modifier.weight(1f)
                  .fillMaxHeight()
                  .pointerInput(day, pitchPx) {
                    detectDragGesturesAfterLongPress(
                      onDragStart = { offset ->
                        val snapped =
                          snapTo15(((offset.y / pitchPx) * 60f).roundToInt()).coerceIn(0, 1380)
                        ghostStartMin = snapped
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                      },
                      onDrag = { change, _ ->
                        val snapped =
                          snapTo15(((change.position.y / pitchPx) * 60f).roundToInt())
                            .coerceIn(0, 1380)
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

              // Rounded Hour Slot Cards separated by visible gaps (Google Calendar M3 Expressive)
              Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(hourGap),
              ) {
                for (h in 0 until 24) {
                  val isCurrentHour = isToday && h == currentHourOfDay
                  Box(
                    modifier =
                      Modifier.fillMaxWidth()
                        .height(hourHeight)
                        .clip(tileShape)
                        .background(if (isCurrentHour) currentHourTint else hourTileColor)
                        .then(
                          if (isCurrentHour) Modifier.border(1.dp, currentHourBorder, tileShape)
                          else Modifier
                        )
                        .then(
                          if (daysPerPage <= 3) {
                            Modifier.drawBehind {
                              val midY = size.height / 2f
                              drawLine(
                                color = halfHourGuideColor,
                                start = Offset(10.dp.toPx(), midY),
                                end = Offset(size.width - 10.dp.toPx(), midY),
                                strokeWidth = 1f,
                                pathEffect = halfHourDashEffect,
                              )
                            }
                          } else Modifier
                        )
                        .clickable { onEmptySlotClick(day, h) }
                  )
                }
              }

              // Event Chips (Tonal Pastel + Rounded Left Accent Pill + Overlap Separation + Recurring Conflict Indicators)
              val conflictColor = Color(0xFFD97706)
              packed.forEach { placed ->
                val occ = placed.payload
                val ev = occ.event
                val palette = EventColorOption.fromKey(ev.colorKey)
                val isDeclined = ev.rsvpStatus.equals("declined", ignoreCase = true)
                val isNeedsAction = ev.rsvpStatus.equals("needs-action", ignoreCase = true)
                val isOverlapping = placed.totalColumns > 1
                val isSeriesOverride = ev.masterId != null || ev.recurrenceIdUtc != null
                val isOverrideConflict = isSeriesOverride && isOverlapping && !isDeclined
                val contBefore = occ.startEpochMillis < dayStartMs
                val contAfter = occ.endEpochMillis > dayEndMs

                var moveDeltaMin by remember(occ) { mutableIntStateOf(0) }
                var resizeDeltaMin by remember(occ) { mutableIntStateOf(0) }

                val baseTopDp = placed.top.dp + (hourPitch * (moveDeltaMin / 60f))
                val gapTrim = if (contAfter) 0.dp else hourGap
                val baseHeightDp =
                  (placed.height.dp - gapTrim + (hourPitch * (resizeDeltaMin / 60f)))
                    .coerceAtLeast(24.dp)
                val horizontalInset = if (isOverlapping) 2.dp else 0.dp
                val blockWidth =
                  (colWidth * placed.width.toFloat()) - (horizontalInset * 2)
                val xOffset = (colWidth * placed.left.toFloat()) + horizontalInset

                val chipShape =
                  RoundedCornerShape(
                    topStart = if (contBefore) 0.dp else tileCorner,
                    topEnd = if (contBefore) 0.dp else tileCorner,
                    bottomStart = if (contAfter) 0.dp else tileCorner,
                    bottomEnd = if (contAfter) 0.dp else tileCorner,
                  )
                val dashColor = if (isOverrideConflict) conflictColor else palette.accent
                val overlapHaloColor =
                  if (isDark) MaterialTheme.colorScheme.background
                  else MaterialTheme.colorScheme.surfaceContainerLowest

                val isDragging = moveDeltaMin != 0 || resizeDeltaMin != 0
                val dragScale by
                  animateFloatAsState(
                    targetValue = if (isDragging) 1.03f else 1f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "chip_drag_scale",
                  )
                val chipElevation by
                  animateDpAsState(
                    targetValue =
                      when {
                        isDragging -> 8.dp
                        isOverrideConflict -> 2.dp
                        isOverlapping -> 1.dp
                        else -> 0.dp
                      },
                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                    label = "chip_drag_elevation",
                  )

                Surface(
                  shape = chipShape,
                  color = if (isDeclined) Color.Transparent else palette.containerColor(isDark),
                  shadowElevation = chipElevation,
                  modifier =
                    Modifier.offset(x = xOffset, y = baseTopDp)
                      .width(blockWidth.coerceAtLeast(18.dp))
                      .height(baseHeightDp)
                      .graphicsLayer {
                        scaleX = dragScale
                        scaleY = dragScale
                      }
                      .then(
                        when {
                          isDeclined -> Modifier.border(1.2.dp, palette.accent, chipShape)
                          isOverrideConflict ->
                            Modifier.border(1.5.dp, conflictColor, chipShape)
                          isNeedsAction || isSeriesOverride ->
                            Modifier.drawBehind {
                              val r = tileCorner.toPx()
                              drawRoundRect(
                                color = dashColor,
                                cornerRadius = CornerRadius(r, r),
                                style =
                                  Stroke(
                                    width = if (isSeriesOverride) 2.2f else 2.5f,
                                    pathEffect = overrideDashEffect,
                                  ),
                              )
                            }
                          isOverlapping ->
                            Modifier.border(1.2.dp, overlapHaloColor, chipShape)
                          else -> Modifier
                        }
                      )
                      .clip(chipShape)
                      .clickable { onEventClick(ev) }
                      .pointerInput(ev.id, pitchPx) {
                        var dragAccumPx = 0f
                        detectDragGesturesAfterLongPress(
                          onDragStart = {
                            dragAccumPx = 0f
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                          },
                          onDrag = { change, dragAmount ->
                            change.consume()
                            dragAccumPx += dragAmount.y
                            val nextDelta = snapTo15(((dragAccumPx / pitchPx) * 60f).roundToInt())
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
                              onEventRescheduled(
                                ev,
                                occ.startEpochMillis + deltaMs,
                                occ.endEpochMillis + deltaMs,
                              )
                            }
                          },
                        )
                      },
                ) {
                  Box(modifier = Modifier.fillMaxSize()) {
                    Row(
                      modifier =
                        Modifier.fillMaxSize()
                          .padding(
                            start = if (daysPerPage == 7) 3.dp else 5.dp,
                            end = if (daysPerPage == 7) 3.dp else 8.dp,
                            top = 4.dp,
                            bottom = 4.dp,
                          ),
                    ) {
                      if (ev.resolvedEventType() == EventType.TASK) {
                        val checkScale by
                          animateFloatAsState(
                            targetValue = if (ev.isCompleted) 1.12f else 0.96f,
                            animationSpec =
                              spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium,
                              ),
                            label = "grid_task_bounce",
                          )
                        Box(
                          contentAlignment = Alignment.Center,
                          modifier =
                            Modifier.minimumInteractiveComponentSize()
                              .size(20.dp)
                              .clip(CircleShape)
                              .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleTask(ev)
                              }
                              .testTag("grid_task_toggle_${ev.id}"),
                        ) {
                          Icon(
                            imageVector =
                              if (ev.isCompleted) Icons.Filled.CheckCircle
                              else Icons.Filled.RadioButtonUnchecked,
                            contentDescription = "Toggle task completion",
                            tint = palette.accent,
                            modifier =
                              Modifier.size(if (daysPerPage == 7) 13.dp else 16.dp)
                                .graphicsLayer {
                                  scaleX = checkScale
                                  scaleY = checkScale
                                },
                          )
                        }
                      } else {
                        Box(
                          modifier =
                            Modifier.width(if (daysPerPage == 7) 3.dp else 4.dp)
                              .fillMaxHeight()
                              .clip(CircleShape)
                              .background(if (isOverrideConflict) conflictColor else palette.accent)
                        )
                      }
                      Spacer(modifier = Modifier.width(if (daysPerPage == 7) 3.dp else 6.dp))
                      Column(modifier = Modifier.weight(1f)) {
                        val prefix = if (contBefore) "↑ " else ""
                        val isTaskDone = ev.resolvedEventType() == EventType.TASK && ev.isCompleted
                        Text(
                          text = prefix + ev.title,
                          style =
                            MaterialTheme.typography.labelMedium.copy(
                              fontWeight = FontWeight.SemiBold,
                              fontSize = if (daysPerPage == 7) 10.sp else 12.5.sp,
                              textDecoration =
                                if (isDeclined || isTaskDone) TextDecoration.LineThrough else null,
                            ),
                          color =
                            when {
                              isDeclined -> palette.accent
                              isTaskDone -> palette.onContainerColor(isDark).copy(alpha = 0.55f)
                              else -> palette.onContainerColor(isDark)
                            },
                          maxLines = if (baseHeightDp > 46.dp && !isOverrideConflict) 2 else 1,
                          overflow = TextOverflow.Ellipsis,
                        )
                        if (baseHeightDp >= 42.dp && daysPerPage < 7) {
                          Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                          ) {
                            Text(
                              text =
                                DateFormatters.formatShortTime(occ.startEpochMillis) +
                                  if (contAfter) " ↓" else "",
                              style = MaterialTheme.typography.labelSmall,
                              color = palette.onContainerColor(isDark).copy(alpha = 0.82f),
                              maxLines = 1,
                            )
                            if (isOverrideConflict) {
                              Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = conflictColor.copy(alpha = if (isDark) 0.28f else 0.16f),
                              ) {
                                Text(
                                  text = "Conflict",
                                  style =
                                    MaterialTheme.typography.labelSmall.copy(
                                      fontSize = 9.sp,
                                      fontWeight = FontWeight.Bold,
                                    ),
                                  color = if (isDark) Color(0xFFFCD34D) else Color(0xFF92400E),
                                  maxLines = 1,
                                  modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                              }
                            } else if (isSeriesOverride) {
                              Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = palette.accent.copy(alpha = 0.16f),
                              ) {
                                Text(
                                  text = "Edited",
                                  style =
                                    MaterialTheme.typography.labelSmall.copy(
                                      fontSize = 9.sp,
                                      fontWeight = FontWeight.SemiBold,
                                    ),
                                  color = palette.onContainerColor(isDark),
                                  maxLines = 1,
                                  modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                              }
                            } else if (ev.isRecurring) {
                              Text(
                                text = "↻",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.onContainerColor(isDark).copy(alpha = 0.72f),
                                maxLines = 1,
                              )
                            }
                          }
                        }
                        if (baseHeightDp >= 68.dp && daysPerPage == 1 && ev.location.isNotBlank()) {
                          Text(
                            text = ev.location,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onContainerColor(isDark).copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                          )
                        }
                      }
                    }

                    if (daysPerPage == 7 && (isOverrideConflict || isSeriesOverride)) {
                      Box(
                        modifier =
                          Modifier.align(Alignment.TopEnd)
                            .padding(3.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isOverrideConflict) conflictColor else palette.accent)
                      )
                    }

                    // Bottom resize drag handle with subtle visual pill grip on taller chips
                    Box(
                      modifier =
                        Modifier.align(Alignment.BottomCenter)
                          .fillMaxWidth()
                          .height(12.dp)
                          .pointerInput(ev.id, pitchPx) {
                            var dragAccumPx = 0f
                            detectVerticalDragGestures(
                              onDragStart = { dragAccumPx = 0f },
                              onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                dragAccumPx += dragAmount
                                val next = snapTo15(((dragAccumPx / pitchPx) * 60f).roundToInt())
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
                                  val newEnd =
                                    (occ.endEpochMillis + d * 60_000L)
                                      .coerceAtLeast(occ.startEpochMillis + 15 * 60_000L)
                                  onEventRescheduled(ev, occ.startEpochMillis, newEnd)
                                }
                              },
                            )
                          },
                      contentAlignment = Alignment.Center,
                    ) {
                      if (baseHeightDp >= 44.dp && daysPerPage < 7) {
                        Box(
                          modifier =
                            Modifier.width(24.dp)
                              .height(3.dp)
                              .clip(CircleShape)
                              .background(palette.accent.copy(alpha = 0.35f))
                        )
                      }
                    }
                  }
                }
              }

              // Ghost chip for long-press creation
              val ghostMin = ghostStartMin
              if (ghostMin != null) {
                Surface(
                  shape = tileShape,
                  color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                  modifier =
                    Modifier.offset(y = hourPitch * (ghostMin / 60f))
                      .fillMaxWidth()
                      .height(hourHeight),
                ) {
                  Text(
                    text =
                      "New event (${ghostMin / 60}:${(ghostMin % 60).toString().padStart(2, '0')})",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(8.dp),
                  )
                }
              }

              // Current-Time Red Pill Indicator Line
              if (isToday) {
                val nowMinutes = minutesOfDay(nowMillis)
                val nowY = hourPitch * (nowMinutes / 60f)
                Row(
                  modifier = Modifier.fillMaxWidth().offset(y = nowY - 5.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Box(
                    modifier =
                      Modifier.size(10.dp)
                        .clip(CircleShape)
                        .background(CalNowRed)
                  )
                  Box(
                    modifier =
                      Modifier.weight(1f)
                        .height(2.5.dp)
                        .clip(CircleShape)
                        .background(CalNowRed)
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

private fun snapTo15(minutes: Int): Int = ((minutes / 15f).roundToInt()) * 15

private fun minutesOfDay(epochMillis: Long): Int {
  val cal = Calendar.getInstance().apply { timeInMillis = epochMillis }
  return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
}
