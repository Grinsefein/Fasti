package com.lateinlabs.chronoself.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lateinlabs.chronoself.data.model.DayKey
import com.lateinlabs.chronoself.data.model.RecurrenceFormatters
import com.lateinlabs.chronoself.data.model.RecurrenceRule
import com.lateinlabs.chronoself.data.model.TimeZoneOptions
import com.lateinlabs.chronoself.ui.EventDraft
import java.util.Calendar
import java.util.TimeZone

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CustomRecurrenceSection(
  draft: EventDraft,
  onUpdate: ((EventDraft) -> EventDraft) -> Unit,
) {
  var showUntilDatePicker by remember { mutableStateOf(false) }

  AnimatedVisibility(visible = draft.recurrenceRule != RecurrenceRule.NONE) {
    Surface(
      shape = RoundedCornerShape(16.dp),
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      modifier = Modifier.fillMaxWidth().animateContentSize(),
    ) {
      Column(
        modifier = Modifier.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        val unitLabel =
          when (draft.recurrenceRule) {
            RecurrenceRule.DAILY -> if (draft.recurrenceInterval == 1) "day" else "days"
            RecurrenceRule.WEEKLY -> if (draft.recurrenceInterval == 1) "week" else "weeks"
            RecurrenceRule.MONTHLY -> if (draft.recurrenceInterval == 1) "month" else "months"
            RecurrenceRule.YEARLY -> if (draft.recurrenceInterval == 1) "year" else "years"
            RecurrenceRule.NONE -> ""
          }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "Repeat every ${draft.recurrenceInterval} $unitLabel",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
          )
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = {
                onUpdate { it.copy(recurrenceInterval = (it.recurrenceInterval - 1).coerceAtLeast(1)) }
              },
              modifier = Modifier.testTag("recurrence_interval_minus"),
            ) {
              Icon(Icons.Filled.Remove, contentDescription = "Decrease repeat interval", modifier = Modifier.size(18.dp))
            }
            Text(
              text = draft.recurrenceInterval.toString(),
              style = MaterialTheme.typography.titleSmall,
            )
            IconButton(
              onClick = {
                onUpdate { it.copy(recurrenceInterval = (it.recurrenceInterval + 1).coerceAtMost(30)) }
              },
              modifier = Modifier.testTag("recurrence_interval_plus"),
            ) {
              Icon(Icons.Filled.Add, contentDescription = "Increase repeat interval", modifier = Modifier.size(18.dp))
            }
          }
        }

        if (draft.recurrenceRule == RecurrenceRule.WEEKLY) {
          Text(
            text = "Repeat on",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            RecurrenceFormatters.weekDays.forEach { (calDay, label) ->
              val selected = calDay in draft.recurrenceDaysOfWeek
              FilterChip(
                selected = selected,
                onClick = {
                  onUpdate { cur ->
                    val next =
                      if (calDay in cur.recurrenceDaysOfWeek) cur.recurrenceDaysOfWeek - calDay
                      else cur.recurrenceDaysOfWeek + calDay
                    cur.copy(recurrenceDaysOfWeek = next)
                  }
                },
                label = { Text(label) },
                modifier = Modifier.testTag("recurrence_day_$calDay"),
              )
            }
          }
        }

        Text(
          text = "Ends",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          val isNever = draft.recurrenceUntilDay == null && draft.recurrenceCount == null
          val isUntil = draft.recurrenceUntilDay != null
          val isCount = draft.recurrenceCount != null
          FilterChip(
            selected = isNever,
            onClick = { onUpdate { it.copy(recurrenceUntilDay = null, recurrenceCount = null) } },
            label = { Text("Never") },
          )
          FilterChip(
            selected = isUntil,
            onClick = {
              onUpdate {
                it.copy(
                  recurrenceUntilDay = it.recurrenceUntilDay ?: it.startDay.plusMonths(1),
                  recurrenceCount = null,
                )
              }
            },
            label = { Text("On date") },
          )
          FilterChip(
            selected = isCount,
            onClick = {
              onUpdate {
                it.copy(
                  recurrenceCount = it.recurrenceCount ?: 10,
                  recurrenceUntilDay = null,
                )
              }
            },
            label = { Text("After count") },
          )
        }

        if (draft.recurrenceUntilDay != null) {
          OutlinedButton(
            onClick = { showUntilDatePicker = true },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().testTag("recurrence_until_button"),
          ) {
            Text("Ends on ${draft.recurrenceUntilDay.shortMonthDay()}")
          }
        }

        if (draft.recurrenceCount != null) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text("Occurrences", style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(
                onClick = {
                  onUpdate { it.copy(recurrenceCount = ((it.recurrenceCount ?: 1) - 1).coerceAtLeast(1)) }
                },
              ) {
                Icon(Icons.Filled.Remove, contentDescription = "Fewer occurrences", modifier = Modifier.size(18.dp))
              }
              Text("${draft.recurrenceCount}", style = MaterialTheme.typography.titleSmall)
              IconButton(
                onClick = {
                  onUpdate { it.copy(recurrenceCount = ((it.recurrenceCount ?: 1) + 1).coerceAtMost(365)) }
                },
              ) {
                Icon(Icons.Filled.Add, contentDescription = "More occurrences", modifier = Modifier.size(18.dp))
              }
            }
          }
        }

        Text(
          text =
            RecurrenceFormatters.describe(
              rule = draft.recurrenceRule,
              interval = draft.recurrenceInterval,
              daysOfWeekRaw = RecurrenceFormatters.encodeDaysOfWeek(draft.recurrenceDaysOfWeek),
              untilEpochMillis = draft.recurrenceUntilDay?.startEpochMillis(),
              count = draft.recurrenceCount,
            ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }

  if (showUntilDatePicker) {
    val base = draft.recurrenceUntilDay ?: draft.startDay.plusMonths(1)
    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
      set(base.year, base.month - 1, base.day, 12, 0, 0)
    }
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = utcCal.timeInMillis)
    DatePickerDialog(
      onDismissRequest = { showUntilDatePicker = false },
      confirmButton = {
        TextButton(
          onClick = {
            pickerState.selectedDateMillis?.let { ms ->
              val picked = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = ms }
              val day =
                DayKey(
                  picked.get(Calendar.YEAR),
                  picked.get(Calendar.MONTH) + 1,
                  picked.get(Calendar.DAY_OF_MONTH),
                )
              onUpdate { it.copy(recurrenceUntilDay = if (day < it.startDay) it.startDay else day) }
            }
            showUntilDatePicker = false
          },
        ) {
          Text("OK")
        }
      },
      dismissButton = {
        TextButton(onClick = { showUntilDatePicker = false }) { Text("Cancel") }
      },
    ) {
      DatePicker(state = pickerState)
    }
  }
}

@Composable
fun TimeZonePickerDialog(
  selectedZoneId: String,
  onSelect: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var query by remember { mutableStateOf("") }
  val allZones = remember { listOf("") + TimeZoneOptions.commonIds }
  val filtered =
    remember(query) {
      if (query.isBlank()) allZones
      else allZones.filter {
        val label = TimeZoneOptions.displayLabel(it)
        label.contains(query, ignoreCase = true) || it.contains(query, ignoreCase = true)
      }
    }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Select time zone") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          placeholder = { Text("Search city or UTC...") },
          singleLine = true,
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier.fillMaxWidth().testTag("timezone_search_input"),
        )
        LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
          items(filtered, key = { it.ifBlank { "device_default" } }) { tzId ->
            val selected = tzId == selectedZoneId
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .clickable {
                    onSelect(tzId)
                    onDismiss()
                  }
                  .padding(horizontal = 8.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.Filled.Public,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(10.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = TimeZoneOptions.displayLabel(tzId),
                  style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                  ),
                )
                if (tzId.isNotBlank()) {
                  Text(
                    text = tzId,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
              if (selected) {
                Icon(
                  imageVector = Icons.Filled.Check,
                  contentDescription = "Selected",
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
        Spacer(modifier = Modifier.height(2.dp))
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
  )
}
