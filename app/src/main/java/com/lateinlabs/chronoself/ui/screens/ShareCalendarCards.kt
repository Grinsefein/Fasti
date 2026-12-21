package com.lateinlabs.chronoself.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lateinlabs.chronoself.data.local.CalendarEntity
import com.lateinlabs.chronoself.data.model.AccountProfile
import com.lateinlabs.chronoself.data.model.SharePermissions
import com.lateinlabs.chronoself.data.model.ShareRole
import com.lateinlabs.chronoself.data.remote.ShareEntryDto
import com.lateinlabs.chronoself.data.remote.ShareLinkDto
import com.lateinlabs.chronoself.data.remote.UpdateShareLinkRequest
import com.lateinlabs.chronoself.ui.theme.EventColorOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ShareLinkCard(
  link: ShareLinkDto,
  serverUrl: String,
  onUpdate: (UpdateShareLinkRequest) -> Unit,
  onRegenerate: () -> Unit,
  onDelete: () -> Unit,
  onCopy: (url: String, label: String) -> Unit,
  onShare: (publicUrl: String, icsUrl: String) -> Unit,
) {
  var editingPerms by remember(link.id) { mutableStateOf(false) }
  val publicUrl = "$serverUrl/public/${link.slug}"
  val icsUrl = "$publicUrl.ics"
  val isExpired = link.expiresAt != null && link.expiresAt <= System.currentTimeMillis()

  Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth().testTag("share_link_card_${link.id}"),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = link.label,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text =
              buildString {
                append(link.permissionSummary())
                if (!link.isActive) append(" • Paused")
                else if (isExpired) append(" • Expired")
                else if (link.expiresAt != null) {
                  val fmt = SimpleDateFormat("MMM d", Locale.getDefault())
                  append(" • Exp ${fmt.format(Date(link.expiresAt))}")
                }
              },
            style = MaterialTheme.typography.bodySmall,
            color =
              if (!link.isActive || isExpired) MaterialTheme.colorScheme.error
              else MaterialTheme.colorScheme.primary,
          )
        }
        Switch(
          checked = link.isActive,
          onCheckedChange = { active -> onUpdate(UpdateShareLinkRequest(isActive = active)) },
          modifier = Modifier.testTag("toggle_link_active_${link.id}"),
        )
      }

      Text(
        text = publicUrl,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        OutlinedButton(
          onClick = { onCopy(publicUrl, "Link URL") },
          shape = RoundedCornerShape(10.dp),
        ) {
          Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text("Copy", style = MaterialTheme.typography.labelSmall)
        }
        if (link.allowIcs) {
          OutlinedButton(
            onClick = { onCopy(icsUrl, ".ics feed URL") },
            shape = RoundedCornerShape(10.dp),
          ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(".ics", style = MaterialTheme.typography.labelSmall)
          }
        }
        OutlinedButton(
          onClick = { onShare(publicUrl, icsUrl) },
          shape = RoundedCornerShape(10.dp),
        ) {
          Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(14.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text("Share", style = MaterialTheme.typography.labelSmall)
        }
        TextButton(onClick = { editingPerms = !editingPerms }) {
          Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(14.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text(if (editingPerms) "Done" else "Permissions", style = MaterialTheme.typography.labelSmall)
        }
        IconButton(onClick = onRegenerate) {
          Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = "Regenerate ${link.label}",
            modifier = Modifier.size(18.dp),
          )
        }
        IconButton(onClick = onDelete) {
          Icon(
            imageVector = Icons.Filled.DeleteOutline,
            contentDescription = "Revoke ${link.label}",
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(18.dp),
          )
        }
      }

      AnimatedVisibility(visible = editingPerms) {
        Column(
          modifier =
            Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.colorScheme.surface)
              .padding(10.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text("Link permissions", style = MaterialTheme.typography.labelLarge)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
              selected = !link.isFreeBusyOnly,
              onClick = { onUpdate(UpdateShareLinkRequest(detailLevel = "FULL")) },
              label = { Text("Full details") },
            )
            FilterChip(
              selected = link.isFreeBusyOnly,
              onClick = {
                onUpdate(
                  UpdateShareLinkRequest(
                    detailLevel = "FREE_BUSY",
                    allowCreate = false,
                    allowEdit = false,
                    allowDelete = false,
                  )
                )
              },
              label = { Text("Free / Busy only") },
            )
          }
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            FilterChip(
              selected = link.allowIcs,
              onClick = { onUpdate(UpdateShareLinkRequest(allowIcs = !link.allowIcs)) },
              label = { Text(".ics feed") },
            )
            FilterChip(
              selected = link.allowCreate,
              enabled = !link.isFreeBusyOnly,
              onClick = { onUpdate(UpdateShareLinkRequest(allowCreate = !link.allowCreate)) },
              label = { Text("Add events") },
            )
            FilterChip(
              selected = link.allowEdit,
              enabled = !link.isFreeBusyOnly,
              onClick = { onUpdate(UpdateShareLinkRequest(allowEdit = !link.allowEdit)) },
              label = { Text("Edit events") },
            )
            FilterChip(
              selected = link.allowDelete,
              enabled = !link.isFreeBusyOnly,
              onClick = { onUpdate(UpdateShareLinkRequest(allowDelete = !link.allowDelete)) },
              label = { Text("Delete events") },
            )
          }
          Text("Update expiration", style = MaterialTheme.typography.labelMedium)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
              selected = link.expiresAt == null,
              onClick = { onUpdate(UpdateShareLinkRequest(clearExpiry = true)) },
              label = { Text("Never") },
            )
            FilterChip(
              selected = false,
              onClick = { onUpdate(UpdateShareLinkRequest(expiresInDays = 1)) },
              label = { Text("+24h") },
            )
            FilterChip(
              selected = false,
              onClick = { onUpdate(UpdateShareLinkRequest(expiresInDays = 7)) },
              label = { Text("+7d") },
            )
            FilterChip(
              selected = false,
              onClick = { onUpdate(UpdateShareLinkRequest(expiresInDays = 30)) },
              label = { Text("+30d") },
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CollaboratorShareCard(
  entry: ShareEntryDto,
  onUpdatePermissions: (ShareRole?, SharePermissions) -> Unit,
  onRemove: () -> Unit,
) {
  val perms = entry.resolvedPermissions()
  var expanded by remember(entry.id) { mutableStateOf(false) }

  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = entry.email,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
          )
          Text(
            text = perms.summaryLabel(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
        IconButton(onClick = { expanded = !expanded }) {
          Icon(
            imageVector = Icons.Filled.Tune,
            contentDescription = "Customize permissions for ${entry.email}",
            tint = MaterialTheme.colorScheme.primary,
          )
        }
        IconButton(
          onClick = onRemove,
          modifier = Modifier.testTag("revoke_share_${entry.id}"),
        ) {
          Icon(
            imageVector = Icons.Filled.DeleteOutline,
            contentDescription = "Revoke access for ${entry.email}",
            tint = MaterialTheme.colorScheme.error,
          )
        }
      }

      FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(ShareRole.FREE_BUSY, ShareRole.VIEW, ShareRole.EDIT, ShareRole.MANAGE).forEach { role ->
          FilterChip(
            selected = entry.role == role.name,
            onClick = {
              onUpdatePermissions(role, SharePermissions.forRole(role))
            },
            label = { Text(role.label) },
          )
        }
      }

      AnimatedVisibility(visible = expanded) {
        FineGrainedPermissionsEditor(
          permissions = perms,
          onChange = { next -> onUpdatePermissions(null, next) },
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FineGrainedPermissionsEditor(
  permissions: SharePermissions,
  onChange: (SharePermissions) -> Unit,
) {
  Column(
    modifier =
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surface)
        .padding(10.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text("Visibility level", style = MaterialTheme.typography.labelMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      FilterChip(
        selected = !permissions.isFreeBusyOnly,
        onClick = { onChange(permissions.copy(detailLevel = "FULL")) },
        label = { Text("Full details") },
      )
      FilterChip(
        selected = permissions.isFreeBusyOnly,
        onClick = {
          onChange(
            permissions.copy(
              detailLevel = "FREE_BUSY",
              canCreate = false,
              canEdit = false,
              canDelete = false,
              canManageShares = false,
            )
          )
        },
        label = { Text("Free / Busy only") },
      )
    }

    Text("Granular capabilities", style = MaterialTheme.typography.labelMedium)
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      FilterChip(
        selected = permissions.canCreate,
        enabled = !permissions.isFreeBusyOnly,
        onClick = { onChange(permissions.copy(canCreate = !permissions.canCreate)) },
        label = { Text("Add events") },
      )
      FilterChip(
        selected = permissions.canEdit,
        enabled = !permissions.isFreeBusyOnly,
        onClick = { onChange(permissions.copy(canEdit = !permissions.canEdit)) },
        label = { Text("Edit events") },
      )
      FilterChip(
        selected = permissions.canDelete,
        enabled = !permissions.isFreeBusyOnly,
        onClick = { onChange(permissions.copy(canDelete = !permissions.canDelete)) },
        label = { Text("Delete events") },
      )
      FilterChip(
        selected = permissions.canExport,
        onClick = { onChange(permissions.copy(canExport = !permissions.canExport)) },
        label = { Text("Export .ics") },
      )
      FilterChip(
        selected = permissions.canManageShares,
        enabled = !permissions.isFreeBusyOnly,
        onClick = {
          val nextManage = !permissions.canManageShares
          onChange(
            if (nextManage) {
              permissions.copy(
                detailLevel = "FULL",
                canCreate = true,
                canEdit = true,
                canDelete = true,
                canExport = true,
                canManageShares = true,
              )
            } else {
              permissions.copy(canManageShares = false)
            }
          )
        },
        label = { Text("Manage sharing") },
      )
    }
  }
}
