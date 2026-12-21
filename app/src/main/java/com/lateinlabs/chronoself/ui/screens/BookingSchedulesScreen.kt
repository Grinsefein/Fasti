package com.lateinlabs.chronoself.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.AppointmentSchedule
import com.lateinlabs.chronoself.data.model.AppointmentSlotCalculator
import com.lateinlabs.chronoself.data.model.ServerConfig
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import java.util.Calendar
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BookingSchedulesScreen(
  schedules: List<AppointmentSchedule>,
  calendars: List<CalendarEntity>,
  allEvents: List<EventEntity>,
  serverConfig: ServerConfig,
  onSaveSchedule: (AppointmentSchedule) -> Unit,
  onToggleActive: (String) -> Unit,
  onDeleteSchedule: (String) -> Unit,
  onShowMessage: (String) -> Unit,
  onBack: () -> Unit,
) {
  BackHandler(onBack = onBack)
  val context = LocalContext.current
  var editingSchedule by remember { mutableStateOf<AppointmentSchedule?>(null) }

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("Booking schedules", style = MaterialTheme.typography.titleLarge) },
        navigationIcon = {
          IconButton(onClick = onBack, modifier = Modifier.testTag("bookings_back_button")) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = "Back",
            )
          }
        },
      )
    },
    floatingActionButton = {
      ExtendedFloatingActionButton(
        onClick = {
          val defaultCal = calendars.firstOrNull { it.canCreate } ?: calendars.firstOrNull()
          editingSchedule =
            AppointmentSchedule(
              targetCalendarId = defaultCal?.id ?: "cal-personal",
              colorKey = defaultCal?.colorKey ?: "peacock",
            )
        },
        icon = { Icon(Icons.Filled.Add, contentDescription = null) },
        text = { Text("New schedule") },
        modifier = Modifier.navigationBarsPadding().testTag("new_booking_schedule_fab"),
      )
    },
    modifier = Modifier.fillMaxSize().testTag("booking_schedules_screen"),
  ) { innerPadding ->
    if (schedules.isEmpty()) {
      Box(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(32.dp),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(64.dp),
          ) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                imageVector = Icons.Filled.EventAvailable,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp),
              )
            }
          }
          Text(
            text = "Shareable booking links",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              "Define open time windows, durations, buffer times, and daily caps. Slots automatically respect your Busy vs Free events locally.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    } else {
      LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().padding(innerPadding),
      ) {
        items(schedules, key = { it.id }) { schedule ->
          val upcomingSlots =
            remember(schedule, allEvents) {
              AppointmentSlotCalculator.computeUpcomingSlots(schedule, allEvents, daysAhead = 7)
            }
          val palette = EventColorOption.fromKey(schedule.colorKey)
          val urlPreview = schedule.bookingUrlPreview(serverConfig.serverUrl)
          val targetCalName = calendars.firstOrNull { it.id == schedule.targetCalendarId }?.name ?: "Default"

          Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().testTag("booking_card_${schedule.id}"),
          ) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Box(
                  modifier =
                    Modifier.width(5.dp)
                      .height(38.dp)
                      .clip(CircleShape)
                      .background(if (schedule.isActive) palette.accent else MaterialTheme.colorScheme.outlineVariant)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = schedule.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text =
                      "${schedule.durationMinutes} min • ${schedule.enabledDaysSummary()} • Max ${schedule.maxBookingsPerDay}/day • $targetCalName",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Switch(
                  checked = schedule.isActive,
                  onCheckedChange = { onToggleActive(schedule.id) },
                )
              }

              // Link preview chip
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Icon(
                    imageVector = Icons.Filled.Link,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                  )
                  Text(
                    text = urlPreview,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                  )
                  IconButton(
                    onClick = {
                      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                      cm.setPrimaryClip(ClipData.newPlainText("Booking link", urlPreview))
                      onShowMessage("Booking link copied")
                    },
                  ) {
                    Icon(
                      imageVector = Icons.Filled.ContentCopy,
                      contentDescription = "Copy booking link",
                      modifier = Modifier.size(18.dp),
                    )
                  }
                }
              }

              // Upcoming conflict-free slots preview
              if (schedule.isActive && upcomingSlots.isNotEmpty()) {
                Text(
                  text = "Next open slots (${upcomingSlots.size} in next 7 days)",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  upcomingSlots.take(4).forEach { slot ->
                    Surface(
                      shape = RoundedCornerShape(8.dp),
                      color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    ) {
                      Text(
                        text = "${slot.day.shortDayName()} ${slot.timeLabel()}",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                      )
                    }
                  }
                }
              } else if (schedule.isActive) {
                Text(
                  text = "No open slots in the next 7 days.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                OutlinedButton(
                  onClick = {
                    val shareText =
                      AppointmentSlotCalculator.buildShareText(
                        schedule = schedule,
                        serverUrl = serverConfig.serverUrl,
                        upcomingSlots = upcomingSlots,
                      )
                    val intent =
                      Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, schedule.title)
                        putExtra(Intent.EXTRA_TEXT, shareText)
                      }
                    context.startActivity(Intent.createChooser(intent, "Share booking link"))
                  },
                  modifier = Modifier.weight(1f),
                ) {
                  Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(modifier = Modifier.width(6.dp))
                  Text("Share")
                }
                IconButton(onClick = { editingSchedule = schedule }) {
                  Icon(Icons.Filled.Edit, contentDescription = "Edit schedule")
                }
                IconButton(onClick = { onDeleteSchedule(schedule.id) }) {
                  Icon(
                    Icons.Filled.DeleteOutline,
                    contentDescription = "Delete schedule",
                    tint = MaterialTheme.colorScheme.error,
                  )
                }
              }
            }
          }
        }
      }
    }
  }

  val draft = editingSchedule
  if (draft != null) {
    AppointmentScheduleEditorDialog(
      initial = draft,
      calendars = calendars,
      onSave = {
        onSaveSchedule(it)
        editingSchedule = null
      },
      onDismiss = { editingSchedule = null },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppointmentScheduleEditorDialog(
  initial: AppointmentSchedule,
  calendars: List<CalendarEntity>,
  onSave: (AppointmentSchedule) -> Unit,
  onDismiss: () -> Unit,
) {
  var title by remember { mutableStateOf(initial.title) }
  var duration by remember { mutableIntStateOf(initial.durationMinutes) }
  var bufferAfter by remember { mutableIntStateOf(initial.bufferAfterMinutes) }
  var maxPerDay by remember { mutableIntStateOf(initial.maxBookingsPerDay) }
  var startHour by remember { mutableIntStateOf((initial.windowStartMinute / 60).coerceIn(6, 20)) }
  var endHour by remember { mutableIntStateOf((initial.windowEndMinute / 60).coerceIn(8, 22)) }
  var enabledDays by remember { mutableStateOf(initial.enabledDaysOfWeek.toSet()) }
  var selectedCalId by remember { mutableStateOf(initial.targetCalendarId) }
  var selectedColorKey by remember { mutableStateOf(initial.colorKey) }
  var location by remember { mutableStateOf(initial.location) }
  var meetingUrl by remember { mutableStateOf(initial.meetingUrl) }

  val dayChips =
    listOf(
      Calendar.MONDAY to "M",
      Calendar.TUESDAY to "T",
      Calendar.WEDNESDAY to "W",
      Calendar.THURSDAY to "T",
      Calendar.FRIDAY to "F",
      Calendar.SATURDAY to "S",
      Calendar.SUNDAY to "S",
    )

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Booking schedule") },
    text = {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .heightIn(max = 460.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text("Title") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )

        Text("Duration", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(15, 30, 45, 60, 90).forEach { m ->
            FilterChip(
              selected = duration == m,
              onClick = { duration = m },
              label = { Text("${m}m") },
            )
          }
        }

        Text("Buffer after meeting", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(0, 5, 10, 15, 30).forEach { m ->
            FilterChip(
              selected = bufferAfter == m,
              onClick = { bufferAfter = m },
              label = { Text(if (m == 0) "None" else "${m}m") },
            )
          }
        }

        Text("Max bookings per day", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(2, 4, 6, 8, 12).forEach { cap ->
            FilterChip(
              selected = maxPerDay == cap,
              onClick = { maxPerDay = cap },
              label = { Text("$cap") },
            )
          }
        }

        Text("Available days", style = MaterialTheme.typography.labelLarge)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          dayChips.forEach { (dayConst, label) ->
            val selected = dayConst in enabledDays
            Surface(
              shape = CircleShape,
              color =
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier =
                Modifier.minimumInteractiveComponentSize()
                  .size(34.dp)
                  .clip(CircleShape)
                  .clickable {
                    enabledDays =
                      if (selected && enabledDays.size > 1) enabledDays - dayConst
                      else enabledDays + dayConst
                  },
            ) {
              Box(contentAlignment = Alignment.Center) {
                Text(
                  text = label,
                  style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                  color =
                    if (selected) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }

        Text(
          text = String.format(Locale.US, "Hours: %02d:00 – %02d:00", startHour, endHour),
          style = MaterialTheme.typography.labelLarge,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(8 to 16, 9 to 17, 10 to 18, 9 to 20).forEach { (s, e) ->
            FilterChip(
              selected = startHour == s && endHour == e,
              onClick = {
                startHour = s
                endHour = e
              },
              label = { Text("$s–$e") },
            )
          }
        }

        if (calendars.isNotEmpty()) {
          Text("Target calendar", style = MaterialTheme.typography.labelLarge)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            calendars.filter { it.canCreate }.forEach { cal ->
              FilterChip(
                selected = selectedCalId == cal.id,
                onClick = {
                  selectedCalId = cal.id
                  selectedColorKey = cal.colorKey
                },
                label = { Text(cal.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
              )
            }
          }
        }

        Text("Accent color", style = MaterialTheme.typography.labelLarge)
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          EventColorOption.entries.take(8).forEach { opt ->
            val selected = opt.key == selectedColorKey
            Box(
              modifier =
                Modifier.minimumInteractiveComponentSize()
                  .size(28.dp)
                  .clip(CircleShape)
                  .background(opt.accent)
                  .then(
                    if (selected) {
                      Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    } else Modifier
                  )
                  .clickable { selectedColorKey = opt.key }
            )
          }
        }

        OutlinedTextField(
          value = location,
          onValueChange = { location = it },
          label = { Text("Location (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = meetingUrl,
          onValueChange = { meetingUrl = it },
          label = { Text("Video meeting link (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onSave(
            initial.copy(
              title = title.trim().ifBlank { "Meeting" },
              durationMinutes = duration,
              bufferAfterMinutes = bufferAfter,
              maxBookingsPerDay = maxPerDay,
              enabledDaysOfWeek = enabledDays.toList(),
              windowStartMinute = startHour * 60,
              windowEndMinute = endHour * 60,
              targetCalendarId = selectedCalId,
              colorKey = selectedColorKey,
              location = location.trim(),
              meetingUrl = meetingUrl.trim(),
            )
          )
        },
        modifier = Modifier.testTag("save_booking_schedule_button"),
      ) { Text("Save") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
