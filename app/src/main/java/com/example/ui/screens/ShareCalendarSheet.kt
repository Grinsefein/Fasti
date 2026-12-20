package com.example.ui.screens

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
import com.example.data.local.CalendarEntity
import com.example.data.model.AccountProfile
import com.example.data.model.SharePermissions
import com.example.data.model.ShareRole
import com.example.data.remote.ShareEntryDto
import com.example.data.remote.ShareLinkDto
import com.example.data.remote.UpdateShareLinkRequest
import com.example.ui.theme.EventColorOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ShareCalendarSheet(
  calendar: CalendarEntity,
  activeAccount: AccountProfile,
  shares: List<ShareEntryDto>,
  links: List<ShareLinkDto>,
  shareError: String?,
  onUpdateCalendarDetails: (name: String, colorKey: String, isDefault: Boolean) -> Unit,
  onAddShare: (email: String, role: ShareRole, permissions: SharePermissions) -> Unit,
  onUpdateSharePermissions: (shareId: String, role: ShareRole?, permissions: SharePermissions) -> Unit,
  onRemoveShare: (shareId: String) -> Unit,
  onCreateShareLink: (
    label: String,
    detailLevel: String,
    allowIcs: Boolean,
    allowCreate: Boolean,
    allowEdit: Boolean,
    allowDelete: Boolean,
    expiresInDays: Int?,
  ) -> Unit,
  onUpdateShareLink: (linkId: String, request: UpdateShareLinkRequest) -> Unit,
  onRegenerateShareLink: (linkId: String) -> Unit,
  onDeleteShareLink: (linkId: String) -> Unit,
  onShowMessage: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current

  var editedName by remember(calendar.id, calendar.name) { mutableStateOf(calendar.name) }
  var editedColorKey by remember(calendar.id, calendar.colorKey) { mutableStateOf(calendar.colorKey) }
  var editedDefault by remember(calendar.id, calendar.isDefault) { mutableStateOf(calendar.isDefault) }

  // New Share Link builder state
  var showLinkBuilder by remember { mutableStateOf(false) }
  var newLinkLabel by remember { mutableStateOf("") }
  var newLinkDetailLevel by remember { mutableStateOf("FULL") }
  var newLinkAllowIcs by remember { mutableStateOf(true) }
  var newLinkAllowCreate by remember { mutableStateOf(false) }
  var newLinkAllowEdit by remember { mutableStateOf(false) }
  var newLinkAllowDelete by remember { mutableStateOf(false) }
  var newLinkExpiryDays by remember { mutableStateOf<Int?>(null) }

  // Collaborator invite state
  var inviteEmail by remember { mutableStateOf("") }
  var inviteRolePreset by remember { mutableStateOf(ShareRole.VIEW) }
  var invitePermissions by remember { mutableStateOf(SharePermissions.forRole(ShareRole.VIEW)) }
  var showInviteCustomPerms by remember { mutableStateOf(false) }

  val canManage = calendar.canManageShares

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surface,
  ) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .navigationBarsPadding()
          .padding(horizontal = 20.dp, vertical = 8.dp)
          .padding(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = calendar.name,
          style = MaterialTheme.typography.titleLarge,
          modifier = Modifier.weight(1f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Surface(
          shape = RoundedCornerShape(999.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
          Text(
            text = calendar.resolvedShareRole().label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
          )
        }
      }

      // 1. Calendar Appearance & Details Customization
      Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            text = "Calendar customization",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          )
          OutlinedTextField(
            value = editedName,
            onValueChange = { editedName = it },
            label = { Text("Calendar name") },
            enabled = canManage,
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("calendar_rename_input"),
          )

          Text("Color", style = MaterialTheme.typography.labelMedium)
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            EventColorOption.entries.forEach { option ->
              val selected = option.key == editedColorKey
              Box(
                modifier =
                  Modifier.minimumInteractiveComponentSize()
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(option.accent)
                    .border(
                      width = if (selected) 2.5.dp else 0.dp,
                      color =
                        if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                      shape = CircleShape,
                    )
                    .clickable(enabled = canManage) { editedColorKey = option.key },
                contentAlignment = Alignment.Center,
              ) {
                if (selected) {
                  Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = option.displayName,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                  )
                }
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("Default calendar", style = MaterialTheme.typography.bodyMedium)
              Text(
                text = "Used automatically for new events",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = editedDefault,
              onCheckedChange = { editedDefault = it },
              enabled = canManage,
            )
          }

          if (canManage) {
            Button(
              onClick = { onUpdateCalendarDetails(editedName, editedColorKey, editedDefault) },
              enabled = editedName.isNotBlank(),
              shape = RoundedCornerShape(14.dp),
              modifier = Modifier.fillMaxWidth().testTag("save_calendar_details_button"),
            ) {
              Text("Save calendar changes")
            }
          }
        }
      }

      if (!activeAccount.isConnected) {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text =
              "Connect a self-hosted ChronoSelf server in Settings to invite collaborators with fine-grained permissions or create multiple share links with custom access rules.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(14.dp),
          )
        }
      } else if (!canManage) {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier.fillMaxWidth(),
        ) {
          val capText =
            buildList {
                add(if (calendar.isFreeBusyOnly) "Free/Busy only" else "Full details")
                if (calendar.canCreate) add("Add events")
                if (calendar.canEdit) add("Edit events")
                if (calendar.canDelete) add("Delete events")
                if (calendar.canExport) add(".ics export")
              }
              .joinToString(" • ")
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = "Shared access: ${calendar.resolvedShareRole().label}",
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            )
            Text(
              text = capText,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
            Text(
              text = "Only the owner or co-managers can modify sharing links and collaborator permissions.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      } else {
        // 2. Multiple Share Links with Individual Permission Options
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "Share links (${links.size})",
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            )
          }
          OutlinedButton(
            onClick = { showLinkBuilder = !showLinkBuilder },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.testTag("toggle_new_link_builder"),
          ) {
            Icon(Icons.Filled.AddLink, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(if (showLinkBuilder) "Close" else "New link")
          }
        }

        AnimatedVisibility(visible = showLinkBuilder) {
          Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Text(
                text = "Create custom share link",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
              )
              OutlinedTextField(
                value = newLinkLabel,
                onValueChange = { newLinkLabel = it },
                label = { Text("Link name (e.g. Client Availability, Family Edit)") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("new_link_label_input"),
              )
              Text("Detail visibility", style = MaterialTheme.typography.labelMedium)
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                  selected = newLinkDetailLevel == "FULL",
                  onClick = { newLinkDetailLevel = "FULL" },
                  label = { Text("Full details") },
                )
                FilterChip(
                  selected = newLinkDetailLevel == "FREE_BUSY",
                  onClick = {
                    newLinkDetailLevel = "FREE_BUSY"
                    newLinkAllowCreate = false
                    newLinkAllowEdit = false
                    newLinkAllowDelete = false
                  },
                  label = { Text("Free / Busy only") },
                )
              }

              Text("Allowed actions on this link", style = MaterialTheme.typography.labelMedium)
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                FilterChip(
                  selected = newLinkAllowIcs,
                  onClick = { newLinkAllowIcs = !newLinkAllowIcs },
                  label = { Text(".ics feed") },
                )
                FilterChip(
                  selected = newLinkAllowCreate,
                  enabled = newLinkDetailLevel == "FULL",
                  onClick = { newLinkAllowCreate = !newLinkAllowCreate },
                  label = { Text("Add events") },
                )
                FilterChip(
                  selected = newLinkAllowEdit,
                  enabled = newLinkDetailLevel == "FULL",
                  onClick = { newLinkAllowEdit = !newLinkAllowEdit },
                  label = { Text("Edit events") },
                )
                FilterChip(
                  selected = newLinkAllowDelete,
                  enabled = newLinkDetailLevel == "FULL",
                  onClick = { newLinkAllowDelete = !newLinkAllowDelete },
                  label = { Text("Delete events") },
                )
              }

              Text("Link expiration", style = MaterialTheme.typography.labelMedium)
              FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null to "Never", 1 to "24 hours", 7 to "7 days", 30 to "30 days").forEach { (days, label) ->
                  FilterChip(
                    selected = newLinkExpiryDays == days,
                    onClick = { newLinkExpiryDays = days },
                    label = { Text(label) },
                  )
                }
              }

              Button(
                onClick = {
                  onCreateShareLink(
                    newLinkLabel,
                    newLinkDetailLevel,
                    newLinkAllowIcs,
                    newLinkAllowCreate,
                    newLinkAllowEdit,
                    newLinkAllowDelete,
                    newLinkExpiryDays,
                  )
                  newLinkLabel = ""
                  showLinkBuilder = false
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("create_share_link_button"),
              ) {
                Text("Generate Share Link")
              }
            }
          }
        }

        if (links.isEmpty() && !showLinkBuilder) {
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = "No share links yet. Tap \"New link\" to create separate Free/Busy, Read-Only, or Collaborative links.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(12.dp),
            )
          }
        }

        links.forEach { link ->
          ShareLinkCard(
            link = link,
            serverUrl = activeAccount.serverUrl,
            onUpdate = { req -> onUpdateShareLink(link.id, req) },
            onRegenerate = { onRegenerateShareLink(link.id) },
            onDelete = { onDeleteShareLink(link.id) },
            onCopy = { url, label ->
              clipboard.setText(AnnotatedString(url))
              onShowMessage("$label copied")
            },
            onShare = { publicUrl, icsUrl ->
              val msg =
                if (link.allowIcs) "$publicUrl\niCal feed: $icsUrl"
                else publicUrl
              val intent =
                Intent(Intent.ACTION_SEND).apply {
                  type = "text/plain"
                  putExtra(Intent.EXTRA_TEXT, msg)
                }
              context.startActivity(Intent.createChooser(intent, "Share calendar link"))
            },
          )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // 3. Internal Server Sharing & Fine-Grained Collaborator Permissions
        Text(
          text = "Share with server accounts",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        )
        OutlinedTextField(
          value = inviteEmail,
          onValueChange = { inviteEmail = it },
          label = { Text("Collaborator email") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("share_email_input"),
        )

        Text("Role preset", style = MaterialTheme.typography.labelMedium)
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          listOf(ShareRole.FREE_BUSY, ShareRole.VIEW, ShareRole.EDIT, ShareRole.MANAGE).forEach { role ->
            FilterChip(
              selected = inviteRolePreset == role,
              onClick = {
                inviteRolePreset = role
                invitePermissions = SharePermissions.forRole(role)
              },
              label = { Text(role.label) },
              modifier = Modifier.testTag("invite_role_${role.name.lowercase()}"),
            )
          }
        }

        Row(
          modifier =
            Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .clickable { showInviteCustomPerms = !showInviteCustomPerms }
              .padding(vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Filled.Tune,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = if (showInviteCustomPerms) "Hide fine-grained permissions" else "Customize fine-grained permissions",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }

        AnimatedVisibility(visible = showInviteCustomPerms) {
          FineGrainedPermissionsEditor(
            permissions = invitePermissions,
            onChange = { next -> invitePermissions = next },
          )
        }

        Button(
          onClick = {
            onAddShare(inviteEmail, inviteRolePreset, invitePermissions)
            inviteEmail = ""
          },
          enabled = inviteEmail.contains("@"),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("share_invite_button"),
        ) {
          Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Grant access (${invitePermissions.summaryLabel()})")
        }

        if (shareError != null) {
          Text(
            text = shareError,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }

        if (shares.isNotEmpty()) {
          Text(
            text = "People with access (${shares.size})",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        shares.forEach { entry ->
          CollaboratorShareCard(
            entry = entry,
            onUpdatePermissions = { role, perms -> onUpdateSharePermissions(entry.id, role, perms) },
            onRemove = { onRemoveShare(entry.id) },
          )
        }
      }
      Spacer(modifier = Modifier.height(8.dp))
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShareLinkCard(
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
private fun CollaboratorShareCard(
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
private fun FineGrainedPermissionsEditor(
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
