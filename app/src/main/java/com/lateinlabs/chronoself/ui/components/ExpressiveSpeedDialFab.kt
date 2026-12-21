package com.lateinlabs.chronoself.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.model.EventType

@Composable
fun ExpressiveSpeedDialFab(
  expanded: Boolean,
  onToggle: () -> Unit,
  onDismiss: () -> Unit,
  onSelectType: (EventType) -> Unit,
  modifier: Modifier = Modifier,
) {
  val rotation by
    animateFloatAsState(
      targetValue = if (expanded) 45f else 0f,
      animationSpec =
        spring(
          dampingRatio = Spring.DampingRatioMediumBouncy,
          stiffness = Spring.StiffnessMedium,
        ),
      label = "fab_rotation",
    )

  Box(modifier = modifier.fillMaxSize()) {
    // Scrim overlay when menu is open
    AnimatedVisibility(
      visible = expanded,
      enter = fadeIn(),
      exit = fadeOut(),
    ) {
      Box(
        modifier =
          Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.36f))
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              onClick = onDismiss,
            )
      )
    }

    Column(
      horizontalAlignment = Alignment.End,
      verticalArrangement = Arrangement.spacedBy(12.dp),
      modifier =
        Modifier.align(Alignment.BottomEnd)
          .navigationBarsPadding()
          .padding(end = 18.dp, bottom = 18.dp),
    ) {
      val items =
        listOf(
          Triple(EventType.OUT_OF_OFFICE, stringResource(R.string.action_new_ooo), Icons.Filled.DoNotDisturbOn),
          Triple(EventType.FOCUS, stringResource(R.string.action_new_focus), Icons.Filled.SelfImprovement),
          Triple(EventType.TASK, stringResource(R.string.action_new_task), Icons.Filled.CheckCircleOutline),
          Triple(EventType.EVENT, stringResource(R.string.action_new_event), Icons.Filled.Event),
        )

      items.forEach { (type, label, icon) ->
        AnimatedVisibility(
          visible = expanded,
          enter =
            fadeIn() +
              slideInVertically(
                initialOffsetY = { it / 2 },
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
              ) +
              scaleIn(initialScale = 0.8f),
          exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }) + scaleOut(targetScale = 0.85f),
        ) {
          SpeedDialItem(
            label = label,
            icon = icon,
            testTag = "fab_option_${type.name.lowercase()}",
            onClick = {
              onDismiss()
              onSelectType(type)
            },
          )
        }
      }

      FloatingActionButton(
        onClick = onToggle,
        shape = RoundedCornerShape(if (expanded) 28.dp else 18.dp),
        containerColor =
          if (expanded) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.primaryContainer,
        contentColor =
          if (expanded) MaterialTheme.colorScheme.onPrimary
          else MaterialTheme.colorScheme.onPrimaryContainer,
        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
        modifier = Modifier.size(60.dp).testTag("create_fab"),
      ) {
        Icon(
          imageVector = Icons.Filled.Add,
          contentDescription = stringResource(R.string.cd_create_menu),
          modifier = Modifier.size(28.dp).rotate(rotation),
        )
      }
    }
  }
}

@Composable
private fun SpeedDialItem(
  label: String,
  icon: ImageVector,
  testTag: String,
  onClick: () -> Unit,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.padding(end = 4.dp),
  ) {
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 4.dp,
      shadowElevation = 2.dp,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
      )
    }
    Spacer(modifier = Modifier.width(12.dp))
    SmallFloatingActionButton(
      onClick = onClick,
      shape = RoundedCornerShape(16.dp),
      containerColor = MaterialTheme.colorScheme.secondaryContainer,
      contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
      modifier = Modifier.size(48.dp).testTag(testTag),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        modifier = Modifier.size(22.dp),
      )
    }
  }
}
