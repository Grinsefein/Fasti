package com.lateinlabs.chronoself.ui.components

import android.graphics.Bitmap
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import kotlin.math.hypot
import kotlin.math.max

/**
 * Controller exposed via [LocalThemeRevealController] so theme toggles/chips can
 * capture the outgoing frame and origin point before updating the theme state.
 */
class ThemeRevealController(private val viewProvider: () -> View) {
  internal var pendingBitmap: ImageBitmap? = null
  internal var pendingOrigin: Offset? = null

  fun prepareTransition(originInRoot: Offset?) {
    pendingOrigin = originInRoot
    pendingBitmap =
      runCatching {
        val v = viewProvider()
        if (v.width > 0 && v.height > 0 && v.isAttachedToWindow) {
          v.drawToBitmap(Bitmap.Config.ARGB_8888).asImageBitmap()
        } else {
          null
        }
      }.getOrNull()
  }

  internal fun consume(): Pair<ImageBitmap?, Offset?> {
    val result = pendingBitmap to pendingOrigin
    pendingBitmap = null
    pendingOrigin = null
    return result
  }
}

val LocalThemeRevealController = compositionLocalOf<ThemeRevealController?> { null }

private val EmphasizedDecelerate = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Wraps the root app content and performs a smooth circular ripple clipping reveal
 * when [darkTheme] flips between light and dark modes.
 *
 * The outgoing theme snapshot is held above the live incoming theme and clipped away
 * using an expanding circular cutout ([ClipOp.Difference]) centered on the user's tap
 * (or the screen center if triggered by a system theme change).
 */
@Composable
fun ThemeRevealHost(
  darkTheme: Boolean,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  val view = LocalView.current
  val controller = remember(view) { ThemeRevealController { view } }

  var lastDarkTheme by remember { mutableStateOf(darkTheme) }
  var revealBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
  var revealOrigin by remember { mutableStateOf<Offset?>(null) }
  var rootSize by remember { mutableStateOf(IntSize.Zero) }
  val progress = remember { Animatable(1f) }
  val ringColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)

  LaunchedEffect(darkTheme) {
    if (darkTheme != lastDarkTheme) {
      lastDarkTheme = darkTheme
      val (captured, origin) = controller.consume()
      if (captured != null) {
        revealBitmap = captured
        revealOrigin = origin
        progress.snapTo(0f)
        progress.animateTo(
          targetValue = 1f,
          animationSpec = tween(durationMillis = 520, easing = EmphasizedDecelerate),
        )
        revealBitmap = null
        revealOrigin = null
      }
    } else {
      // Discard any unused snapshot if user tapped the already-active theme mode
      controller.consume()
    }
  }

  CompositionLocalProvider(LocalThemeRevealController provides controller) {
    Box(
      modifier =
        modifier
          .fillMaxSize()
          .onSizeChanged { rootSize = it }
    ) {
      content()

      val snapshot = revealBitmap
      if (snapshot != null && progress.value < 1f && rootSize.width > 0 && rootSize.height > 0) {
        val center =
          revealOrigin ?: Offset(rootSize.width / 2f, rootSize.height / 2f)
        val maxRadius =
          hypot(
            max(center.x, rootSize.width - center.x),
            max(center.y, rootSize.height - center.y),
          )
        val radius = maxRadius * progress.value
        val circlePath = remember { Path() }

        Canvas(modifier = Modifier.fillMaxSize()) {
          circlePath.reset()
          circlePath.addOval(
            Rect(
              left = center.x - radius,
              top = center.y - radius,
              right = center.x + radius,
              bottom = center.y + radius,
            )
          )
          // Clip away the expanding circle to reveal the new theme underneath
          clipPath(circlePath, clipOp = ClipOp.Difference) {
            drawImage(
              image = snapshot,
              dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            )
          }
          // Subtle soft leading edge ripple ring
          if (progress.value in 0.02f..0.95f) {
            val edgeAlpha = (1f - progress.value).coerceIn(0f, 1f)
            drawCircle(
              color = ringColor.copy(alpha = edgeAlpha * 0.45f),
              radius = radius,
              center = center,
              style = Stroke(width = 3.dp.toPx()),
            )
          }
        }
      }
    }
  }
}
