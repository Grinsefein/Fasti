package com.lateinlabs.chronoself.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lateinlabs.chronoself.R
import com.lateinlabs.chronoself.data.model.EventType
import kotlinx.coroutines.delay

@Composable
fun ExpressiveSpeedDialFab(
  expanded: Boolean,
  onToggle: () -> Unit,
  onDismiss: () -> Unit,
  onSelectType: (EventType) -> Unit,
  modifier: Modifier = Modifier,
) {
  val fabInteraction = remember { MutableInteractionSource() }
  val isPressed by fabInteraction.collectIsPressedAsState()

  val rotation by
    animateFloatAsState(
      targetValue = if (expanded) 135f else 0f,
      animationSpec =
        spring(
          dampingRatio = Spring.DampingRatioMediumBouncy,
          stiffness = Spring.StiffnessMediumLow,
        ),
      label = "fab_rotation",
    )

  val cornerRadius by
    animateDpAsState(
      targetValue = if (expanded) 30.dp else 18.dp,
      animationSpec =
        spring(
          dampingRatio = Spring.DampingRatioLowBouncy,
          stiffness = Spring.StiffnessMedium,
        ),
      label = "fab_corner_morph",
    )

  val containerColor by
    animateColorAsState(
      targetValue =
        if (expanded) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.primaryContainer,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "fab_bg_morph",
    )

  val contentColor by
    animateColorAsState(
      targetValue =
        if (expanded) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onPrimaryContainer,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "fab_fg_morph",
    )

  val fabScale by
    animateFloatAsState(
      targetValue = when {
        isPressed -> 0.90f
        expanded -> 1.04f
        else -> 1f
      },
      animationSpec =
        spring(
          dampingRatio = Spring.DampingRatioMediumBouncy,
          stiffness = Spring.StiffnessMedium,
        ),
      label = "fab_scale",
    )

  Box(modifier = modifier.fillMaxSize()) {
    // Scrim overlay when menu is open
    AnimatedVisibility(
      visible = expanded,
      enter = fadeIn(animationSpec = tween(220)),
      exit = fadeOut(animationSpec = tween(180)),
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

      items.forEachIndexed { index, (type, label, icon) ->
        // Bottom item (closest to FAB) reveals first with a subtle bouncy cascade
        val reverseIdx = items.lastIndex - index
        var itemVisible by remember { mutableStateOf(false) }
        LaunchedEffect(expanded) {
          if (expanded) {
            delay(reverseIdx * 32L)
            itemVisible = true
          } else {
            delay(index * 18L)
            itemVisible = false
          }
        }

        AnimatedVisibility(
          visible = itemVisible,
          enter =
            fadeIn(animationSpec = tween(170)) +
              slideInVertically(
                initialOffsetY = { it * 2 / 3 },
                animationSpec =
                  spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMedium,
                  ),
              ) +
              scaleIn(
                initialScale = 0.72f,
                animationSpec =
                  spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMedium,
                  ),
              ),
          exit =
            fadeOut(animationSpec = tween(110)) +
              slideOutVertically(targetOffsetY = { it / 2 }) +
              scaleOut(targetScale = 0.82f),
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
        shape = RoundedCornerShape(cornerRadius),
        containerColor = containerColor,
        contentColor = contentColor,
        interactionSource = fabInteraction,
        elevation =
          FloatingActionButtonDefaults.elevation(
            defaultElevation = if (expanded) 8.dp else 4.dp,
            pressedElevation = 2.dp,
          ),
        modifier =
          Modifier.size(60.dp)
            .graphicsLayer {
              scaleX = fabScale
              scaleY = fabScale
            }
            .testTag("create_fab"),
      ) {
        Icon(
          imageVector = Icons.Filled.Add,
          contentDescription = stringResource(R.string.cd_create_menu),
          modifier =
            Modifier.size(28.dp).graphicsLayer {
              rotationZ = rotation
            },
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
  val interaction = remember { MutableInteractionSource() }
  val pressed by interaction.collectIsPressedAsState()
  val scale by
    animateFloatAsState(
      targetValue = if (pressed) 0.94f else 1f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
      label = "dial_item_scale",
    )

  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier.padding(end = 4.dp).graphicsLayer {
        scaleX = scale
        scaleY = scale
      },
  ) {
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 4.dp,
      shadowElevation = 2.dp,
      modifier = Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick),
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
      interactionSource = interaction,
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
