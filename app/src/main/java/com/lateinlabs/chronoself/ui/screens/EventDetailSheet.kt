package com.lateinlabs.chronoself.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DateFormatters
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.EventType
import com.lateinlabs.chronoself.data.model.RecurrenceFormatters
import com.lateinlabs.chronoself.data.model.SyncState
import com.lateinlabs.chronoself.data.model.TimeZoneOptions
import com.lateinlabs.chronoself.data.share.IcsExporter
import com.lateinlabs.chronoself.ui.theme.EventColorOption

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventDetailSheet(
  event: EventEntity,
  occurrenceDay: DayKey? = null,
  calendars: List<CalendarEntity>,
  onDismiss: () -> Unit,
  onEdit: (singleOccurrenceOnly: Boolean) -> Unit,
  onEditFollowing: () -> Unit = { onEdit(false) },
  onToggleStar: () -> Unit,
  onToggleTask: () -> Unit,
  onDeleteAll: () -> Unit,
  onDeleteSingleOccurrence: (DayKey) -> Unit,
  onDeleteFollowing: (DayKey) -> Unit = { onDeleteAll() },
  onRsvp: (String) -> Unit = {},
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surface,
  ) {
    EventDetailContent(
      event = event,
      occurrenceDay = occurrenceDay,
      calendars = calendars,
      showCloseButton = false,
      onDismiss = onDismiss,
      onEdit = onEdit,
      onEditFollowing = onEditFollowing,
      onToggleStar = onToggleStar,
      onToggleTask = onToggleTask,
      onDeleteAll = onDeleteAll,
      onDeleteSingleOccurrence = onDeleteSingleOccurrence,
      onDeleteFollowing = onDeleteFollowing,
      onRsvp = onRsvp,
      modifier = Modifier.navigationBarsPadding(),
    )
  }
}

@Composable
fun EventDetailContent(
  event: EventEntity,
  occurrenceDay: DayKey? = null,
  calendars: List<CalendarEntity>,
  showCloseButton: Boolean,
  onDismiss: () -> Unit,
  onEdit: (singleOccurrenceOnly: Boolean) -> Unit,
  onEditFollowing: () -> Unit = { onEdit(false) },
  onToggleStar: () -> Unit,
  onToggleTask: () -> Unit,
  onDeleteAll: () -> Unit,
  onDeleteSingleOccurrence: (DayKey) -> Unit,
  onDeleteFollowing: (DayKey) -> Unit = { onDeleteAll() },
  onRsvp: (String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val palette = EventColorOption.fromKey(event.colorKey)
  val parentCal = calendars.firstOrNull { it.id == event.calendarId }
  val calendarName = parentCal?.name ?: "Personal"
  val canEdit = parentCal?.canEdit ?: true
  val canDelete = parentCal?.canDelete ?: true
  val canExport = parentCal?.canExport ?: true
  val isFreeBusy = parentCal?.isFreeBusyOnly ?: false
  val isRecurring = event.isRecurring
  val day = occurrenceDay ?: DayKey.fromEpochMillis(event.startEpochMillis, event.timeZoneId)
  val attendees = remember(event.attendeesJson) { event.attendeeEmails() }
  val safeMeetUri = remember(event.meetingUrl) {
    runCatching {
      val u = Uri.parse(event.meetingUrl.trim())
      if (u.scheme == "https" || u.scheme == "http") u else null
    }.getOrNull()
  }

  var showEditScopeDialog by remember { mutableStateOf(false) }
  var showDeleteScopeDialog by remember { mutableStateOf(false) }

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 8.dp)
        .padding(bottom = 24.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.End,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (showCloseButton) {
        IconButton(onClick = onDismiss, modifier = Modifier.testTag("detail_close_button")) {
          Icon(imageVector = Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close))
        }
        Spacer(modifier = Modifier.weight(1f))
      }
      if (canExport && !isFreeBusy) {
        IconButton(
          onClick = { IcsExporter.shareEventAsIcs(context, event) },
          modifier = Modifier.testTag("detail_share_ics_button"),
        ) {
          Icon(imageVector = Icons.Filled.Share, contentDescription = "Share .ics invite")
        }
      }
      IconButton(onClick = onToggleStar, modifier = Modifier.testTag("detail_star_button")) {
        Icon(
          imageVector = if (event.isStarred) Icons.Filled.Star else Icons.Filled.StarBorder,
          contentDescription = stringResource(R.string.cd_star_event),
          tint = if (event.isStarred) palette.accent else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (canEdit) {
        IconButton(
          onClick = {
            if (isRecurring) showEditScopeDialog = true else onEdit(false)
          },
          modifier = Modifier.testTag("detail_edit_button"),
        ) {
          Icon(imageVector = Icons.Filled.Edit, contentDescription = stringResource(R.string.cd_edit_event))
        }
      }
      if (canDelete) {
        IconButton(
          onClick = {
            if (isRecurring) showDeleteScopeDialog = true else onDeleteAll()
          },
          modifier = Modifier.testTag("detail_delete_button"),
        ) {
          Icon(
            imageVector = Icons.Filled.DeleteOutline,
            contentDescription = stringResource(R.string.cd_delete_event),
            tint = MaterialTheme.colorScheme.error,
          )
        }
      }
    }

    Row(verticalAlignment = Alignment.Top) {
      Box(
        modifier =
          Modifier.padding(top = 6.dp)
            .size(16.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(palette.accent)
      )
      Spacer(modifier = Modifier.width(16.dp))
      Column {
        Text(
          text = event.title,
          style = MaterialTheme.typography.headlineSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text =
            "${day.fullDayName()}, ${day.shortMonthDay()} • ${
              DateFormatters.formatTimeRange(
                event.startEpochMillis,
                event.endEpochMillis,
                event.isAllDay,
                event.timeZoneId,
              )
            }",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    if (safeMeetUri != null) {
      Spacer(modifier = Modifier.height(14.dp))
      Button(
        onClick = {
          runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, safeMeetUri))
          }
        },
        modifier = Modifier.fillMaxWidth().testTag("detail_join_meeting_button"),
      ) {
        Icon(Icons.Filled.Videocam, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text("Join meeting")
      }
    }

    if (attendees.isNotEmpty() || event.rsvpStatus.isNotBlank()) {
      Spacer(modifier = Modifier.height(14.dp))
      Text(
        text = "Going?",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(6.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("accepted" to "Yes", "tentative" to "Maybe", "declined" to "No").forEach { (status, label) ->
          FilterChip(
            selected = event.rsvpStatus.equals(status, ignoreCase = true),
            onClick = { onRsvp(status) },
            label = { Text(label) },
            modifier = Modifier.testTag("rsvp_$status"),
          )
        }
      }
    }

    Spacer(modifier = Modifier.height(14.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(modifier = Modifier.height(14.dp))

    if (event.timeZoneId.isNotBlank()) {
      DetailInfoRow(Icons.Filled.Public, TimeZoneOptions.displayLabel(event.timeZoneId))
    }
    if (isRecurring) {
      val extra = if (event.byMonthDay.isNotBlank()) " (day ${event.byMonthDay})" else ""
      DetailInfoRow(
        Icons.Filled.Repeat,
        RecurrenceFormatters.describe(
          rule = event.resolvedRecurrence(),
          interval = event.recurrenceInterval,
          daysOfWeekRaw = event.recurrenceDaysOfWeek,
          untilEpochMillis = event.untilUtc ?: event.recurrenceUntilEpochMillis,
          count = event.recurrenceCount,
        ) + extra,
      )
    }
    if (attendees.isNotEmpty()) {
      DetailInfoRow(Icons.Filled.Group, attendees.joinToString(", "))
    }
    if (event.location.isNotBlank()) {
      DetailInfoRow(Icons.Filled.LocationOn, event.location)
    }
    DetailInfoRow(
      Icons.Filled.NotificationsNone,
      if (event.reminderMinutes <= 0) "No reminder" else "${event.reminderMinutes} minutes before",
    )
    val permissionNote =
      when {
        isFreeBusy -> " • Free/Busy only"
        !canEdit && !canDelete -> " • Read-only shared"
        !canEdit -> " • No edit access"
        !canDelete -> " • No delete access"
        else -> ""
      }
    val metaExtra =
      buildList {
        if (event.visibility == "private") add("Private")
        if (event.transparency == "transparent") add("Free")
      }.joinToString(" • ")
    DetailInfoRow(
      Icons.Filled.CalendarMonth,
      "$calendarName (${event.resolvedEventType().label})$permissionNote${if (metaExtra.isNotEmpty()) " • $metaExtra" else ""}",
    )
    if (event.description.isNotBlank()) {
      DetailInfoRow(Icons.Filled.Notes, event.description)
    }

    val isSynced = event.syncState == SyncState.SYNCED.name
    DetailInfoRow(
      icon = if (isSynced) Icons.Filled.CloudDone else Icons.Filled.CloudUpload,
      text = if (isSynced) "Synced with self-hosted server" else "Saved offline (pending sync)",
    )

    if (!event.attachmentUri.isNullOrBlank()) {
      Spacer(modifier = Modifier.height(12.dp))
      val coilContext = LocalContext.current
      val attachmentRequest =
        remember(event.attachmentUri) {
          ImageRequest.Builder(coilContext)
            .data(Uri.parse(event.attachmentUri))
            .size(1024)
            .crossfade(true)
            .build()
        }
      AsyncImage(
        model = attachmentRequest,
        contentDescription = stringResource(R.string.cd_event_attachment),
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(16.dp)),
      )
    }

    if (event.resolvedEventType() == EventType.TASK && canEdit) {
      Spacer(modifier = Modifier.height(18.dp))
      if (event.isCompleted) {
        OutlinedButton(
          onClick = onToggleTask,
          modifier = Modifier.fillMaxWidth().testTag("detail_task_toggle"),
        ) {
          Icon(Icons.Filled.Schedule, contentDescription = null)
          Spacer(modifier = Modifier.width(8.dp))
          Text("Mark as incomplete")
        }
      } else {
        Button(
          onClick = onToggleTask,
          modifier = Modifier.fillMaxWidth().testTag("detail_task_toggle"),
        ) {
          Icon(Icons.Filled.CheckCircle, contentDescription = null)
          Spacer(modifier = Modifier.width(8.dp))
          Text("Mark completed")
        }
      }
    }
  }

  if (showEditScopeDialog) {
    AlertDialog(
      onDismissRequest = { showEditScopeDialog = false },
      title = { Text("Edit recurring event") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text("Choose which occurrences to update starting ${day.shortMonthDay()}:")
          Spacer(modifier = Modifier.height(8.dp))
          TextButton(
            onClick = { showEditScopeDialog = false; onEdit(true) },
            modifier = Modifier.fillMaxWidth().testTag("edit_scope_single"),
          ) { Text("This event") }
          TextButton(
            onClick = { showEditScopeDialog = false; onEditFollowing() },
            modifier = Modifier.fillMaxWidth().testTag("edit_scope_following"),
          ) { Text("This and following events") }
          TextButton(
            onClick = { showEditScopeDialog = false; onEdit(false) },
            modifier = Modifier.fillMaxWidth().testTag("edit_scope_all"),
          ) { Text("All events") }
        }
      },
      confirmButton = {},
      dismissButton = {
        TextButton(onClick = { showEditScopeDialog = false }) { Text("Cancel") }
      },
    )
  }

  if (showDeleteScopeDialog) {
    AlertDialog(
      onDismissRequest = { showDeleteScopeDialog = false },
      title = { Text("Delete recurring event") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text("Choose which occurrences to remove starting ${day.shortMonthDay()}:")
          Spacer(modifier = Modifier.height(8.dp))
          TextButton(
            onClick = { showDeleteScopeDialog = false; onDeleteSingleOccurrence(day) },
            modifier = Modifier.fillMaxWidth().testTag("delete_scope_single"),
          ) { Text("This event") }
          TextButton(
            onClick = { showDeleteScopeDialog = false; onDeleteFollowing(day) },
            modifier = Modifier.fillMaxWidth().testTag("delete_scope_following"),
          ) { Text("This and following events") }
          TextButton(
            onClick = { showDeleteScopeDialog = false; onDeleteAll() },
            modifier = Modifier.fillMaxWidth().testTag("delete_scope_all"),
          ) { Text("All events", color = MaterialTheme.colorScheme.error) }
        }
      },
      confirmButton = {},
      dismissButton = {
        TextButton(onClick = { showDeleteScopeDialog = false }) { Text("Cancel") }
      },
    )
  }
}

@Composable
private fun DetailInfoRow(icon: ImageVector, text: String) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
    Spacer(modifier = Modifier.width(16.dp))
    Text(
      text = text,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}
