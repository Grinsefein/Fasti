package com.lateinlabs.chronoself.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.lateinlabs.chronoself.data.nativecal.ColorDiagnosticReport
import com.lateinlabs.chronoself.data.nativecal.DeviceCalendarTarget
import com.lateinlabs.chronoself.data.nativecal.RecoveryProgressState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecoverDeviceEventsDialog(
  recoverableCount: Int,
  targets: List<DeviceCalendarTarget>,
  progress: RecoveryProgressState = RecoveryProgressState(),
  colorDiagnostic: ColorDiagnosticReport? = null,
  isInspectingColors: Boolean = false,
  isLoadingTargets: Boolean = false,
  onInspectColors: (targetNativeCalendarId: Long?) -> Unit = {},
  onConfirmMoveBack: (targetNativeCalendarId: Long?, forceReapplyColors: Boolean, groupByColorFallback: Boolean) -> Unit,
  onCancel: () -> Unit = {},
  onDismiss: () -> Unit,
) {
  var selectedTargetId by remember { mutableStateOf<Long?>(null) }
  var forceReapplyColors by remember { mutableStateOf(true) }
  var groupByColorFallback by remember { mutableStateOf(false) }
  val isResultMode =
    !progress.isRunning && (progress.isFinished || progress.isCancelled || progress.isError)

  AlertDialog(
    onDismissRequest = { if (!progress.isRunning) onDismiss() },
    properties =
      DialogProperties(
        dismissOnBackPress = !progress.isRunning,
        dismissOnClickOutside = !progress.isRunning,
      ),
    title = {
      Text(
        text =
          when {
            progress.isRunning -> "Recovering Calendar Entries…"
            progress.isError -> "Recovery Failed"
            progress.isCancelled -> "Recovery Cancelled"
            progress.isFinished -> "Recovery Complete"
            else -> "Move Entries Back to Calendar"
          }
      )
    },
    text = {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .heightIn(max = 460.dp)
            .animateContentSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        when {
          progress.isRunning -> {
            RecoveryProgressBody(progress = progress, showDoneState = false)
          }

          isResultMode -> {
            RecoveryProgressBody(progress = progress, showDoneState = true)
          }

          else -> {
            Text(
              text =
                "Restores re-tagged device calendars and copies $recoverableCount stored on-device event(s) back in safe batches. Nothing is deleted from ChronoSelf.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // On-device Samsung / Android Color Diagnostics Card
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Filled.Palette,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(18.dp),
                    )
                    Text(
                      text = "Samsung Color Check",
                      style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                      color = MaterialTheme.colorScheme.onSurface,
                    )
                  }
                  OutlinedButton(
                    onClick = { onInspectColors(selectedTargetId) },
                    enabled = !isInspectingColors,
                    modifier = Modifier.testTag("run_color_diagnostic_button"),
                  ) {
                    if (isInspectingColors) {
                      CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                      Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(if (colorDiagnostic == null) "Inspect" else "Re-check")
                  }
                }
                if (colorDiagnostic != null) {
                  Text(
                    text = colorDiagnostic.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  Text(
                    text =
                      "Target type: ${colorDiagnostic.targetAccountType.ifBlank { "local" }} • Palette rows: ${colorDiagnostic.targetPaletteCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  if (colorDiagnostic.vendorColorColumns.isNotEmpty()) {
                    Text(
                      text = "Extra vendor cols: ${colorDiagnostic.vendorColorColumns.joinToString(", ")}",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.primary,
                    )
                  }
                  if (colorDiagnostic.sampleColorsHex.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                      colorDiagnostic.sampleColorsHex.forEach { hex ->
                        val parsed = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
                        if (parsed != null) {
                          Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surface,
                          ) {
                            Row(
                              modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                              verticalAlignment = Alignment.CenterVertically,
                              horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                              Box(
                                modifier = Modifier.size(10.dp).clip(CircleShape).background(parsed)
                              )
                              Text(hex, style = MaterialTheme.typography.labelSmall)
                            }
                          }
                        }
                      }
                    }
                  }
                } else {
                  Text(
                    text = "Check which per-event color columns Samsung exposes before re-applying colors.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }

            // Recovery color options
            CheckboxOptionRow(
              title = "Re-apply colors to existing entries",
              subtitle = "Force-updates matching events in place instead of skipping them",
              checked = forceReapplyColors,
              onToggle = { forceReapplyColors = it },
              tag = "recovery_force_reapply_colors",
            )
            CheckboxOptionRow(
              title = "Group by color into sub-calendars",
              subtitle = "Samsung One UI fallback: creates 'Recovered · Color' calendars",
              checked = groupByColorFallback,
              onToggle = { groupByColorFallback = it },
              tag = "recovery_group_by_color",
            )

            if (isLoadingTargets) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                  text = "Loading writable calendars…",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            } else {
              TargetRadioRow(
                title = "Recovered Events (new local calendar)",
                subtitle = "Safe default · visible in your native Calendar app",
                selected = selectedTargetId == null,
                onClick = { selectedTargetId = null },
              )
              targets.forEach { target ->
                TargetRadioRow(
                  title = target.displayName,
                  subtitle = target.accountName.ifBlank { target.accountType },
                  selected = selectedTargetId == target.nativeId,
                  onClick = { selectedTargetId = target.nativeId },
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      when {
        progress.isRunning -> {
          OutlinedButton(
            onClick = onCancel,
            modifier = Modifier.testTag("cancel_recovery_button"),
          ) { Text("Cancel") }
        }

        isResultMode -> {
          Button(
            onClick = onDismiss,
            modifier = Modifier.testTag("done_recovery_button"),
          ) { Text("Done") }
        }

        else -> {
          Button(
            onClick = {
              onConfirmMoveBack(selectedTargetId, forceReapplyColors, groupByColorFallback)
            },
            enabled = !isLoadingTargets,
            modifier = Modifier.testTag("confirm_move_back_button"),
          ) { Text("Move Back Now") }
        }
      }
    },
    dismissButton = {
      when {
        progress.isRunning -> {
          TextButton(
            onClick = onDismiss,
            modifier = Modifier.testTag("run_recovery_in_background_button"),
          ) { Text("Hide") }
        }

        isResultMode -> Unit

        else -> {
          TextButton(onClick = onDismiss) { Text("Cancel") }
        }
      }
    },
  )
}

@Composable
private fun CheckboxOptionRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onToggle: (Boolean) -> Unit,
  tag: String,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier =
      Modifier.fillMaxWidth()
        .minimumInteractiveComponentSize()
        .clip(RoundedCornerShape(12.dp))
        .clickable { onToggle(!checked) }
        .testTag(tag),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Checkbox(checked = checked, onCheckedChange = onToggle)
      Spacer(modifier = Modifier.width(4.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun RecoveryProgressBody(
  progress: RecoveryProgressState,
  showDoneState: Boolean,
) {
  val percent =
    if (progress.total > 0) (progress.fraction * 100f).toInt().coerceIn(0, 100) else 0

  if (showDoneState) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector =
          if (progress.isCancelled || progress.isError) Icons.Filled.Close else Icons.Filled.CheckCircle,
        contentDescription = null,
        tint =
          when {
            progress.isError -> MaterialTheme.colorScheme.error
            progress.isCancelled -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.primary
          },
        modifier = Modifier.size(20.dp),
      )
      Text(
        text =
          when {
            progress.isError ->
              progress.errorMessage?.takeIf { it.isNotBlank() } ?: "Could not complete recovery."
            progress.isCancelled ->
              "Stopped after ${progress.processed} of ${progress.total} entries."
            progress.fallbackCalendarsCreated > 0 ->
              "Grouped into ${progress.fallbackCalendarsCreated} color sub-calendar(s)."
            progress.targetCalendarName.isNotBlank() ->
              "Processed inside \"${progress.targetCalendarName}\"."
            else ->
              "Finished restoring on-device entries."
          },
        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurface,
      )
    }
  } else {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = progress.phase.ifBlank { "Preparing recovery…" },
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f),
      )
      if (progress.total > 0) {
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = "$percent%",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }

  if (progress.isRunning && progress.total == 0) {
    LinearProgressIndicator(
      modifier =
        Modifier.fillMaxWidth()
          .height(8.dp)
          .clip(RoundedCornerShape(4.dp))
          .testTag("recovery_progress_bar")
    )
  } else {
    val barValue = if (progress.isFinished) 1f else progress.fraction
    LinearProgressIndicator(
      progress = { barValue },
      modifier =
        Modifier.fillMaxWidth()
          .height(8.dp)
          .clip(RoundedCornerShape(4.dp))
          .testTag("recovery_progress_bar"),
    )
  }

  if (progress.total > 0) {
    Text(
      text = "${progress.processed} / ${progress.total} events processed",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.testTag("recovery_progress_count"),
    )
  }

  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    RecoveryStatChip(label = "Copied", value = progress.movedEvents, modifier = Modifier.weight(1f), emphasized = true)
    RecoveryStatChip(label = "Skipped", value = progress.skippedDuplicates, modifier = Modifier.weight(1f))
    RecoveryStatChip(label = "Failed", value = progress.failedEvents, modifier = Modifier.weight(1f), isError = progress.failedEvents > 0)
  }

  // Exact color recovery diagnostic breakdown
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    RecoveryStatChip(label = "Colors Set", value = progress.colorsUpdated, modifier = Modifier.weight(1f), emphasized = progress.colorsUpdated > 0)
    RecoveryStatChip(label = "Matched", value = progress.colorsAlreadyMatched, modifier = Modifier.weight(1f))
    RecoveryStatChip(label = "No Color", value = progress.colorsMissingSource, modifier = Modifier.weight(1f))
    RecoveryStatChip(label = "0-Row Rej", value = progress.colorsFailedWrite, modifier = Modifier.weight(1f), isError = progress.colorsFailedWrite > 0)
  }

  if (progress.colorsFailedWrite > 0 && showDoneState) {
    Text(
      text = "The device provider rejected ${progress.colorsFailedWrite} color update(s). Enable 'Group by color into sub-calendars' for a Samsung-safe fix.",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.error,
    )
  }

  if (progress.restoredCalendars > 0) {
    Text(
      text = "Restored ${progress.restoredCalendars} calendar(s) back to local Calendar app.",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }

  if (!showDoneState) {
    Text(
      text = "Running in the background — you can safely hide this dialog and keep using the app.",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun RecoveryStatChip(
  label: String,
  value: Int,
  modifier: Modifier = Modifier,
  emphasized: Boolean = false,
  isError: Boolean = false,
) {
  val bg =
    when {
      isError -> MaterialTheme.colorScheme.errorContainer
      emphasized -> MaterialTheme.colorScheme.primaryContainer
      else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
  val fg =
    when {
      isError -> MaterialTheme.colorScheme.onErrorContainer
      emphasized -> MaterialTheme.colorScheme.onPrimaryContainer
      else -> MaterialTheme.colorScheme.onSurface
    }
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = bg,
    modifier = modifier,
  ) {
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
    ) {
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
          text = value.toString(),
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = fg,
        )
        Text(
          text = label,
          style = MaterialTheme.typography.labelSmall,
          color = fg.copy(alpha = 0.85f),
          maxLines = 1,
        )
      }
    }
  }
}

@Composable
private fun TargetRadioRow(
  title: String,
  subtitle: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color =
      if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
      else MaterialTheme.colorScheme.surfaceContainerLow,
    modifier =
      Modifier.fillMaxWidth()
        .minimumInteractiveComponentSize()
        .clip(RoundedCornerShape(12.dp))
        .clickable(onClick = onClick),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      RadioButton(selected = selected, onClick = onClick)
      Spacer(modifier = Modifier.width(6.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
          color = MaterialTheme.colorScheme.onSurface,
        )
        if (subtitle.isNotBlank()) {
          Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}
