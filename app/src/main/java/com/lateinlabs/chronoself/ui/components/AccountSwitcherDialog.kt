package com.lateinlabs.chronoself.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncDisabled
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.DateFormatters
import com.lateinlabs.chronoself.data.model.SyncStatus

@Composable
fun AccountSwitcherDialog(
  accounts: List<AccountProfile>,
  activeAccount: AccountProfile,
  syncStatus: SyncStatus,
  showAllAccounts: Boolean = true,
  onToggleShowAllAccounts: (Boolean) -> Unit = {},
  onSwitchAccount: (String) -> Unit,
  onRemoveAccount: (String) -> Unit,
  onOpenSettings: () -> Unit,
  onSyncNow: () -> Unit,
  onDismiss: () -> Unit,
) {
  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 6.dp,
      modifier = Modifier.fillMaxWidth().testTag("account_switcher_dialog"),
    ) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
      ) {
        // Google-style centered header with close X
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
          IconButton(
            onClick = onDismiss,
            modifier = Modifier.align(Alignment.CenterStart).testTag("account_dialog_close"),
          ) {
            Icon(
              imageVector = Icons.Filled.Close,
              contentDescription = stringResource(R.string.cd_close),
            )
          }
          Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.Center),
          )
        }

        // Active Account Card
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = MaterialTheme.colorScheme.surface,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              AccountAvatar(name = activeAccount.userName, sizeDp = 44)
              Spacer(modifier = Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = activeAccount.userName,
                  style = MaterialTheme.typography.titleMedium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text =
                    if (activeAccount.isConnected)
                      "${activeAccount.userEmail} • ${
                        activeAccount.serverUrl.removePrefix("https://").removePrefix("http://")
                      }"
                    else "Local offline workspace",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Icon(
                imageVector =
                  when {
                    activeAccount.isConnected && !activeAccount.autoSyncEnabled ->
                      Icons.Filled.SyncDisabled
                    activeAccount.isConnected -> Icons.Filled.CloudDone
                    else -> Icons.Filled.CloudQueue
                  },
                contentDescription = null,
                tint =
                  if (activeAccount.isConnected && !activeAccount.autoSyncEnabled)
                    MaterialTheme.colorScheme.error
                  else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
              )
            }

            if (activeAccount.isConnected && !activeAccount.autoSyncEnabled) {
              Spacer(modifier = Modifier.height(8.dp))
              Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Icon(
                    imageVector = Icons.Filled.SyncDisabled,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(15.dp),
                  )
                  Text(
                    text = "Auto-sync is deactivated",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                  )
                }
              }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              if (activeAccount.isConnected) {
                OutlinedButton(
                  onClick = onSyncNow,
                  shape = RoundedCornerShape(14.dp),
                  modifier = Modifier.testTag("account_dialog_sync_btn"),
                ) {
                  Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(modifier = Modifier.width(6.dp))
                  Text(
                    text =
                      if (syncStatus is SyncStatus.Synced)
                        DateFormatters.formatRelativeSync(syncStatus.lastSyncMillis)
                      else "Sync now",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              } else {
                OutlinedButton(
                  onClick = onOpenSettings,
                  shape = RoundedCornerShape(14.dp),
                  modifier = Modifier.testTag("account_dialog_connect_btn"),
                ) {
                  Text("Connect self-hosted server", style = MaterialTheme.typography.labelMedium)
                }
              }
            }

            val otherAccounts = accounts.filter { it.id != activeAccount.id }
            if (otherAccounts.isNotEmpty()) {
              Spacer(modifier = Modifier.height(12.dp))
              HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
              Spacer(modifier = Modifier.height(6.dp))
              otherAccounts.forEach { acc ->
                Row(
                  modifier =
                    Modifier.fillMaxWidth()
                      .clip(RoundedCornerShape(14.dp))
                      .clickable { onSwitchAccount(acc.id) }
                      .padding(vertical = 8.dp, horizontal = 4.dp)
                      .testTag("switch_account_${acc.id}"),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  AccountAvatar(name = acc.userName, sizeDp = 34)
                  Spacer(modifier = Modifier.width(10.dp))
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = acc.userName,
                      style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                      text =
                        when {
                          acc.isConnected && !acc.autoSyncEnabled ->
                            "${acc.userEmail} • Auto-sync off"
                          acc.isConnected -> acc.userEmail
                          else -> "Local offline workspace"
                        },
                      style = MaterialTheme.typography.bodySmall,
                      color =
                        if (acc.isConnected && !acc.autoSyncEnabled)
                          MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                  if (!acc.isLocalOnly) {
                    IconButton(onClick = { onRemoveAccount(acc.id) }) {
                      Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Remove account",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                      )
                    }
                  }
                }
              }

              Spacer(modifier = Modifier.height(6.dp))
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onToggleShowAllAccounts(!showAllAccounts) }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "Show all accounts' calendars",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  Text(
                    text = "Display events from every registered account together",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                  checked = showAllAccounts,
                  onCheckedChange = onToggleShowAllAccounts,
                  modifier = Modifier.testTag("account_show_all_switch"),
                )
              }
            }

            Spacer(modifier = Modifier.height(4.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AccountActionRow(
              icon = Icons.Filled.PersonAdd,
              label = "Add another account",
              testTag = "account_add_another",
              onClick = onOpenSettings,
            )
          }
        }

        Spacer(modifier = Modifier.height(8.dp))

        AccountActionRow(
          icon = Icons.Filled.Settings,
          label = "Settings",
          testTag = "account_open_settings",
          onClick = onOpenSettings,
          modifier = Modifier.padding(horizontal = 12.dp),
        )
      }
    }
  }
}

@Composable
private fun AccountAvatar(name: String, sizeDp: Int) {
  val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "C"
  Box(
    modifier =
      Modifier.size(sizeDp.dp)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.primaryContainer),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = initial,
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onPrimaryContainer,
    )
  }
}

@Composable
private fun AccountActionRow(
  icon: ImageVector,
  label: String,
  testTag: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(14.dp))
        .clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 12.dp)
        .testTag(testTag),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
    Spacer(modifier = Modifier.width(14.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}
