package com.lateinlabs.chronoself.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.local.EventEntity
import com.lateinlabs.chronoself.data.model.DateFormatters
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.ui.theme.EventColorOption

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BinScreen(
  deletedEvents: List<EventEntity>,
  calendars: List<CalendarEntity>,
  onRestoreEvent: (EventEntity) -> Unit,
  onPermanentlyDeleteEvent: (EventEntity) -> Unit,
  onEmptyBin: () -> Unit,
  onBack: () -> Unit,
) {
  BackHandler(onBack = onBack)

  val calendarNames = remember(calendars) { calendars.associate { it.id to it.name } }
  var confirmEmptyBin by remember { mutableStateOf(false) }
  var pendingPurgeEvent by remember { mutableStateOf<EventEntity?>(null) }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("Bin", style = MaterialTheme.typography.titleLarge)
            Text(
              text =
                if (deletedEvents.isEmpty()) "No deleted items"
                else "${deletedEvents.size} item${if (deletedEvents.size == 1) "" else "s"} in bin",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        navigationIcon = {
          IconButton(onClick = onBack, modifier = Modifier.testTag("bin_back_button")) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = stringResource(R.string.cd_back),
            )
          }
        },
        actions = {
          if (deletedEvents.isNotEmpty()) {
            TextButton(
              onClick = { confirmEmptyBin = true },
              modifier = Modifier.testTag("empty_bin_button"),
            ) {
              Text("Empty bin", color = MaterialTheme.colorScheme.error)
            }
          }
        },
      )
    },
    modifier = Modifier.fillMaxSize().testTag("bin_screen"),
  ) { innerPadding ->
    if (deletedEvents.isEmpty()) {
      Column(
        modifier =
          Modifier.fillMaxSize()
            .padding(innerPadding)
            .navigationBarsPadding()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Icon(
          imageVector = Icons.Filled.DeleteSweep,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
          modifier = Modifier.size(64.dp),
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
          text = "Your bin is empty",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          text = "Deleted events, tasks, and focus blocks appear here so you can restore or permanently remove them.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize().padding(innerPadding).navigationBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(deletedEvents, key = { it.id }) { event ->
          val palette = EventColorOption.fromKey(event.colorKey)
          val day = DayKey.fromEpochMillis(event.startEpochMillis)
          val calName = calendarNames[event.calendarId] ?: "Calendar"

          Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().testTag("bin_event_${event.id}"),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(14.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Box(
                modifier =
                  Modifier.width(4.dp)
                    .height(52.dp)
                    .background(palette.accent, RoundedCornerShape(4.dp))
              )
              Spacer(modifier = Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                  text = event.title,
                  style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text =
                    "${day.shortMonthDay()} • ${
                      DateFormatters.formatTimeRange(
                        event.startEpochMillis,
                        event.endEpochMillis,
                        event.isAllDay,
                      )
                    }",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                  text = calName,
                  style = MaterialTheme.typography.labelSmall,
                  color = palette.accent,
                )
              }
              OutlinedButton(
                onClick = { onRestoreEvent(event) },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("restore_event_${event.id}"),
              ) {
                Icon(
                  imageVector = Icons.Filled.RestoreFromTrash,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Restore")
              }
              IconButton(
                onClick = { pendingPurgeEvent = event },
                modifier = Modifier.testTag("purge_event_${event.id}"),
              ) {
                Icon(
                  imageVector = Icons.Filled.DeleteForever,
                  contentDescription = "Delete permanently",
                  tint = MaterialTheme.colorScheme.error,
                )
              }
            }
          }
        }
      }
    }
  }

  if (confirmEmptyBin) {
    AlertDialog(
      onDismissRequest = { confirmEmptyBin = false },
      title = { Text("Empty bin?") },
      text = {
        Text(
          "All ${deletedEvents.size} item(s) in the bin will be permanently deleted from this device and your connected server."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            confirmEmptyBin = false
            onEmptyBin()
          },
          modifier = Modifier.testTag("confirm_empty_bin_button"),
        ) {
          Text("Delete all", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { confirmEmptyBin = false }) { Text("Cancel") }
      },
    )
  }

  val targetPurge = pendingPurgeEvent
  if (targetPurge != null) {
    AlertDialog(
      onDismissRequest = { pendingPurgeEvent = null },
      title = { Text("Delete forever?") },
      text = {
        Text("\"${targetPurge.title}\" will be permanently deleted and cannot be restored.")
      },
      confirmButton = {
        TextButton(
          onClick = {
            pendingPurgeEvent = null
            onPermanentlyDeleteEvent(targetPurge)
          }
        ) {
          Text("Delete forever", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingPurgeEvent = null }) { Text("Cancel") }
      },
    )
  }
}
