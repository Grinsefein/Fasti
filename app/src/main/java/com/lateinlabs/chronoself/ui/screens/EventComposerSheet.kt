package com.lateinlabs.chronoself.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.TimeZoneOptions
import com.lateinlabs.chronoself.ui.EventDraft
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventComposerScreen(
  draft: EventDraft,
  calendars: List<CalendarEntity>,
  onUpdate: ((EventDraft) -> EventDraft) -> Unit,
  onSave: () -> Unit,
  onClose: () -> Unit,
  onFindTime: () -> Unit = {},
) {
  BackHandler(onBack = onClose)

  val context = LocalContext.current
  var showStartDatePicker by remember { mutableStateOf(false) }
  var showEndDatePicker by remember { mutableStateOf(false) }
  var showStartTimePicker by remember { mutableStateOf(false) }
  var showEndTimePicker by remember { mutableStateOf(false) }
  var showTimeZonePicker by remember { mutableStateOf(false) }

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
      onSave()
    }

  val photoPickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      if (uri != null) {
        onUpdate { it.copy(attachmentUri = uri.toString()) }
      }
    }

  val saveWithPermissionCheck = {
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        draft.reminderMinutes > 0 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      onSave()
    }
  }

  Surface(
    color = MaterialTheme.colorScheme.background,
    modifier = Modifier.fillMaxSize().testTag("event_composer_screen"),
  ) {
    Column(
      modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
    ) {
      // Top Composer Action Header
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(onClick = onClose, modifier = Modifier.testTag("composer_close_button")) {
          Icon(
            imageVector = Icons.Filled.Close,
            contentDescription = stringResource(R.string.cd_close),
          )
        }
        if (draft.editSingleOccurrenceOnly || draft.editFollowingOnly) {
          Text(
            text = if (draft.editSingleOccurrenceOnly) "Editing this event only" else "Editing this & following",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
          )
        }
        Spacer(modifier = Modifier.weight(1f))
        IconButton(
          onClick = { onUpdate { it.copy(isStarred = !it.isStarred) } },
          modifier = Modifier.testTag("composer_star_toggle"),
        ) {
          Icon(
            imageVector = if (draft.isStarred) Icons.Filled.Star else Icons.Filled.StarBorder,
            contentDescription = stringResource(R.string.cd_star_event),
            tint =
              if (draft.isStarred) EventColorOption.fromKey(draft.colorKey).accent
              else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Button(
          onClick = saveWithPermissionCheck,
          shape = RoundedCornerShape(20.dp),
          modifier = Modifier.padding(end = 8.dp).testTag("composer_save_button"),
        ) {
          Text("Save")
        }
      }

      Column(
        modifier =
          Modifier.weight(1f)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(EventType.entries) { type ->
            FilterChip(
              selected = draft.eventType == type,
              onClick = { onUpdate { it.copy(eventType = type) } },
              label = { Text(type.label) },
            )
          }
        }

        OutlinedTextField(
          value = draft.title,
          onValueChange = { title -> onUpdate { it.copy(title = title) } },
          placeholder = { Text("Add title") },
          textStyle = MaterialTheme.typography.headlineSmall,
          singleLine = true,
          shape = RoundedCornerShape(16.dp),
          modifier = Modifier.fillMaxWidth().testTag("composer_title_input"),
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // All-day toggle
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Filled.Schedule,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text("All-day", style = MaterialTheme.typography.bodyLarge)
          }
          Switch(
            checked = draft.isAllDay,
            onCheckedChange = { allDay -> onUpdate { it.copy(isAllDay = allDay) } },
            modifier = Modifier.testTag("composer_allday_switch"),
          )
        }

        // Start row (supports separate Start & End dates for multi-day events!)
        Row(
          modifier = Modifier.fillMaxWidth().padding(start = 36.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedButton(
            onClick = { showStartDatePicker = true },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f).testTag("composer_start_date_button"),
          ) {
            Text(draft.startDay.shortMonthDay())
          }
          if (!draft.isAllDay) {
            OutlinedButton(
              onClick = { showStartTimePicker = true },
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.testTag("composer_start_time_button"),
            ) {
              Text(formatClock(draft.startHour, draft.startMinute))
            }
          }
        }

        // End row
        Row(
          modifier = Modifier.fillMaxWidth().padding(start = 36.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedButton(
            onClick = { showEndDatePicker = true },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f).testTag("composer_end_date_button"),
          ) {
            Text(draft.endDay.shortMonthDay())
          }
          if (!draft.isAllDay) {
            OutlinedButton(
              onClick = { showEndTimePicker = true },
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier.testTag("composer_end_time_button"),
            ) {
              Text(formatClock(draft.endHour, draft.endMinute))
            }
          }
        }

        // Timezone picker trigger
        if (!draft.isAllDay) {
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { showTimeZonePicker = true }
                .padding(vertical = 8.dp)
                .testTag("composer_timezone_button"),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Filled.Public,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
              text = TimeZoneOptions.displayLabel(draft.timeZoneId),
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Text(
          text = "Calendar",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(calendars, key = { it.id }) { cal ->
            val dot = EventColorOption.fromKey(cal.colorKey).accent
            FilterChip(
              selected = draft.calendarId == cal.id,
              onClick = { onUpdate { it.copy(calendarId = cal.id, colorKey = cal.colorKey) } },
              label = { Text(cal.name) },
              leadingIcon = {
                Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(dot))
              },
            )
          }
        }

        val selectedColorOption = remember(draft.colorKey) { EventColorOption.fromKey(draft.colorKey) }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "Event color",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Box(
              modifier = Modifier.size(10.dp).clip(CircleShape).background(selectedColorOption.accent)
            )
            Text(
              text = selectedColorOption.displayName,
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
        LazyRow(
          contentPadding = PaddingValues(vertical = 2.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          items(EventColorOption.entries) { opt ->
            val selected = draft.colorKey == opt.key
            Box(
              modifier =
                Modifier.size(34.dp)
                  .clip(CircleShape)
                  .background(opt.accent)
                  .then(
                    if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    else Modifier
                  )
                  .clickable { onUpdate { it.copy(colorKey = opt.key) } },
              contentAlignment = Alignment.Center,
            ) {
              if (selected) {
                Icon(
                  imageVector = Icons.Filled.Check,
                  contentDescription = opt.displayName,
                  tint = MaterialTheme.colorScheme.onPrimary,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Recurrence options (hidden when editing a detached single occurrence)
        if (!draft.editSingleOccurrenceOnly) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Filled.Repeat,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text("Repeat", style = MaterialTheme.typography.bodyLarge)
          }
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(RecurrenceRule.entries) { rule ->
              FilterChip(
                selected = draft.recurrenceRule == rule,
                onClick = {
                  onUpdate { cur ->
                    val defaultDays =
                      if (rule == RecurrenceRule.WEEKLY && cur.recurrenceDaysOfWeek.isEmpty()) {
                        setOf(cur.startDay.dayOfWeek())
                      } else {
                        cur.recurrenceDaysOfWeek
                      }
                    cur.copy(recurrenceRule = rule, recurrenceDaysOfWeek = defaultDays)
                  }
                },
                label = { Text(rule.label) },
              )
            }
          }
          if (draft.recurrenceRule == RecurrenceRule.MONTHLY) {
            val ordinalLabel =
              remember(draft.startDay) {
                val cal = draft.startDay.toCalendar()
                val weekInMonth = cal.get(Calendar.DAY_OF_WEEK_IN_MONTH)
                val ord =
                  when (weekInMonth) {
                    1 -> "1st"
                    2 -> "2nd"
                    3 -> "3rd"
                    4 -> "4th"
                    else -> "${weekInMonth}th"
                  }
                val dayName =
                  cal.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.getDefault())
                    ?: "day"
                "Tip: ${draft.startDay.shortMonthDay()} is the $ord $dayName of the month."
              }
            Text(
              text = ordinalLabel,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              item {
                FilterChip(
                  selected = draft.byMonthDay == "-1",
                  onClick = {
                    onUpdate { it.copy(byMonthDay = if (it.byMonthDay == "-1") "" else "-1") }
                  },
                  label = { Text("Last day of month") },
                  modifier = Modifier.testTag("composer_last_day_chip"),
                )
              }
              item {
                FilterChip(
                  selected = draft.byMonthDay == "31",
                  onClick = {
                    onUpdate { it.copy(byMonthDay = if (it.byMonthDay == "31") "" else "31") }
                  },
                  label = { Text("31st (skip short)") },
                )
              }
            }
          }
          CustomRecurrenceSection(draft = draft, onUpdate = onUpdate)
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Filled.NotificationsNone,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.width(12.dp))
          Text("Notification", style = MaterialTheme.typography.bodyLarge)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(
            listOf(
              0 to "None",
              5 to "5 min",
              10 to "10 min",
              15 to "15 min",
              30 to "30 min",
              60 to "1 hour",
              120 to "2 hours",
              1440 to "1 day",
              2880 to "2 days",
              10080 to "1 week",
            )
          ) { (mins, label) ->
            FilterChip(
              selected = draft.reminderMinutes == mins,
              onClick = { onUpdate { it.copy(reminderMinutes = mins) } },
              label = { Text(label) },
            )
          }
        }

        OutlinedTextField(
          value = draft.location,
          onValueChange = { loc -> onUpdate { it.copy(location = loc) } },
          label = { Text("Add location") },
          leadingIcon = { Icon(Icons.Filled.LocationOn, contentDescription = null) },
          trailingIcon =
            if (draft.location.isNotBlank()) {
              {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  IconButton(
                    onClick = {
                      val geoUri = Uri.parse("geo:0,0?q=${Uri.encode(draft.location.trim())}")
                      val mapIntent = Intent(Intent.ACTION_VIEW, geoUri)
                      runCatching { context.startActivity(mapIntent) }
                    },
                    modifier = Modifier.testTag("composer_open_maps_button"),
                  ) {
                    Icon(
                      imageVector = Icons.Filled.OpenInNew,
                      contentDescription = "Open location in Maps",
                    )
                  }
                  IconButton(
                    onClick = { onUpdate { it.copy(location = "") } },
                    modifier = Modifier.testTag("composer_clear_location_button"),
                  ) {
                    Icon(
                      imageVector = Icons.Filled.Close,
                      contentDescription = "Clear location",
                    )
                  }
                }
              }
            } else null,
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("composer_location_input"),
        )

        OutlinedTextField(
          value = draft.meetingUrl,
          onValueChange = { url -> onUpdate { it.copy(meetingUrl = url) } },
          label = { Text("Meeting link (https://...)") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("composer_meeting_url_input"),
        )

        OutlinedTextField(
          value = draft.attendeesText,
          onValueChange = { att -> onUpdate { it.copy(attendeesText = att) } },
          label = { Text("Guests (comma-separated emails)") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("composer_attendees_input"),
        )
        OutlinedButton(
          onClick = onFindTime,
          enabled = !draft.isFindingTime,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("composer_find_time_button"),
        ) {
          Text(if (draft.isFindingTime) "Finding open times…" else "Find a free time slot")
        }
        if (draft.suggestedSlots.isNotEmpty()) {
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(draft.suggestedSlots) { slot ->
              val calS = Calendar.getInstance().apply { timeInMillis = slot.startUtc }
              val calE = Calendar.getInstance().apply { timeInMillis = slot.endUtc }
              val dk = DayKey.fromCalendar(calS)
              val label = "${dk.shortMonthDay()} ${formatClock(calS.get(Calendar.HOUR_OF_DAY), calS.get(Calendar.MINUTE))}"
              FilterChip(
                selected = false,
                onClick = {
                  onUpdate { cur ->
                    cur.copy(
                      isAllDay = false,
                      startDay = dk,
                      startHour = calS.get(Calendar.HOUR_OF_DAY),
                      startMinute = calS.get(Calendar.MINUTE),
                      endDay = DayKey.fromCalendar(calE),
                      endHour = calE.get(Calendar.HOUR_OF_DAY),
                      endMinute = calE.get(Calendar.MINUTE),
                    )
                  }
                },
                label = { Text(label) },
              )
            }
          }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Filled.Visibility,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "Visibility",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf("default" to "Default", "private" to "Private", "public" to "Public")) {
              (value, label) ->
              FilterChip(
                selected = draft.visibility == value,
                onClick = { onUpdate { it.copy(visibility = value) } },
                label = { Text(label) },
                leadingIcon =
                  if (value == "private") {
                    { Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp)) }
                  } else null,
                modifier = Modifier.testTag("composer_visibility_$value"),
              )
            }
          }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = "Availability",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("opaque" to "Busy", "transparent" to "Free").forEach { (value, label) ->
              FilterChip(
                selected = draft.transparency == value,
                onClick = { onUpdate { it.copy(transparency = value) } },
                label = { Text(label) },
                modifier = Modifier.testTag("composer_availability_$value"),
              )
            }
          }
        }

        OutlinedTextField(
          value = draft.description,
          onValueChange = { desc -> onUpdate { it.copy(description = desc) } },
          label = { Text("Add description or agenda") },
          leadingIcon = { Icon(Icons.Filled.Notes, contentDescription = null) },
          minLines = 2,
          maxLines = 5,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("composer_description_input"),
        )

        OutlinedButton(
          onClick = {
            photoPickerLauncher.launch(
              PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
          },
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Icon(Icons.Filled.AttachFile, contentDescription = null)
          Spacer(modifier = Modifier.width(8.dp))
          Text(if (draft.attachmentUri == null) "Attach image preview" else "Replace image attachment")
        }

        if (!draft.attachmentUri.isNullOrBlank()) {
          Box(modifier = Modifier.fillMaxWidth()) {
            val coilContext = LocalContext.current
            val attachmentRequest =
              remember(draft.attachmentUri) {
                ImageRequest.Builder(coilContext)
                  .data(draft.attachmentUri?.let { Uri.parse(it) })
                  .size(1024)
                  .crossfade(true)
                  .build()
              }
            AsyncImage(
              model = attachmentRequest,
              contentDescription = stringResource(R.string.cd_event_attachment),
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(16.dp)),
            )
            IconButton(
              onClick = { onUpdate { it.copy(attachmentUri = null) } },
              modifier =
                Modifier.align(Alignment.TopEnd)
                  .padding(6.dp)
                  .clip(CircleShape)
                  .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)),
            ) {
              Icon(Icons.Filled.Close, contentDescription = "Remove attachment")
            }
          }
        }

        Spacer(modifier = Modifier.height(24.dp))
      }
    }
  }

  if (showStartDatePicker) {
    SimpleDatePickerDialog(
      initialDay = draft.startDay,
      onPick = { pickedDay ->
        onUpdate { cur ->
          val span = cur.startDay.daysUntil(cur.endDay).coerceAtLeast(0)
          cur.copy(startDay = pickedDay, endDay = pickedDay.plusDays(span))
        }
      },
      onDismiss = { showStartDatePicker = false },
    )
  }

  if (showEndDatePicker) {
    SimpleDatePickerDialog(
      initialDay = draft.endDay,
      onPick = { pickedDay ->
        onUpdate { cur ->
          cur.copy(endDay = if (pickedDay < cur.startDay) cur.startDay else pickedDay)
        }
      },
      onDismiss = { showEndDatePicker = false },
    )
  }

  if (showStartTimePicker) {
    val timeState = rememberTimePickerState(draft.startHour, draft.startMinute)
    AlertDialog(
      onDismissRequest = { showStartTimePicker = false },
      title = { Text("Start time") },
      text = { TimePicker(state = timeState) },
      confirmButton = {
        TextButton(
          onClick = {
            onUpdate {
              val sameDay = it.startDay == it.endDay
              val newEndHour =
                if (sameDay && timeState.hour >= it.endHour) (timeState.hour + 1).coerceAtMost(23)
                else it.endHour
              it.copy(
                startHour = timeState.hour,
                startMinute = timeState.minute,
                endHour = newEndHour,
              )
            }
            showStartTimePicker = false
          }
        ) {
          Text("OK")
        }
      },
      dismissButton = {
        TextButton(onClick = { showStartTimePicker = false }) { Text("Cancel") }
      },
    )
  }

  if (showEndTimePicker) {
    val timeState = rememberTimePickerState(draft.endHour, draft.endMinute)
    AlertDialog(
      onDismissRequest = { showEndTimePicker = false },
      title = { Text("End time") },
      text = { TimePicker(state = timeState) },
      confirmButton = {
        TextButton(
          onClick = {
            onUpdate { it.copy(endHour = timeState.hour, endMinute = timeState.minute) }
            showEndTimePicker = false
          }
        ) {
          Text("OK")
        }
      },
      dismissButton = {
        TextButton(onClick = { showEndTimePicker = false }) { Text("Cancel") }
      },
    )
  }

  if (showTimeZonePicker) {
    TimeZonePickerDialog(
      selectedZoneId = draft.timeZoneId,
      onSelect = { zoneId -> onUpdate { it.copy(timeZoneId = zoneId) } },
      onDismiss = { showTimeZonePicker = false },
    )
  }
}

