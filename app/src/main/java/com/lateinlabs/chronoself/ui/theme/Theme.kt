package com.lateinlabs.chronoself.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val DarkColorScheme =
  darkColorScheme(
    primary = CalDarkPrimary,
    onPrimary = CalDarkOnPrimary,
    primaryContainer = CalDarkPrimaryContainer,
    onPrimaryContainer = CalDarkOnPrimaryContainer,
    secondary = CalDarkSecondary,
    onSecondary = CalDarkOnSecondary,
    secondaryContainer = CalDarkSecondaryContainer,
    onSecondaryContainer = CalDarkOnSecondaryContainer,
    tertiary = CalDarkTertiary,
    onTertiary = CalDarkOnTertiary,
    tertiaryContainer = CalDarkTertiaryContainer,
    onTertiaryContainer = CalDarkOnTertiaryContainer,
    background = CalDarkBackground,
    onBackground = CalDarkOnSurface,
    surface = CalDarkSurface,
    onSurface = CalDarkOnSurface,
    surfaceVariant = CalDarkSurfaceContainerHigh,
    onSurfaceVariant = CalDarkOnSurfaceVariant,
    surfaceContainerLowest = CalDarkBackground,
    surfaceContainerLow = CalDarkSurfaceContainerLow,
    surfaceContainer = CalDarkSurfaceContainer,
    surfaceContainerHigh = CalDarkSurfaceContainerHigh,
    outline = CalDarkOutline,
    outlineVariant = CalDarkOutlineVariant,
  )

private val LightColorScheme =
  lightColorScheme(
    primary = CalBluePrimary,
    onPrimary = CalBlueOnPrimary,
    primaryContainer = CalBluePrimaryContainer,
    onPrimaryContainer = CalBlueOnPrimaryContainer,
    secondary = CalSecondary,
    onSecondary = CalOnSecondary,
    secondaryContainer = CalSecondaryContainer,
    onSecondaryContainer = CalOnSecondaryContainer,
    tertiary = CalTertiary,
    onTertiary = CalOnTertiary,
    tertiaryContainer = CalTertiaryContainer,
    onTertiaryContainer = CalOnTertiaryContainer,
    background = CalLightBackground,
    onBackground = CalLightOnSurface,
    surface = CalLightSurface,
    onSurface = CalLightOnSurface,
    surfaceVariant = CalLightSurfaceContainerHigh,
    onSurfaceVariant = CalLightOnSurfaceVariant,
    surfaceContainerLowest = CalLightBackground,
    surfaceContainerLow = CalLightSurfaceContainerLow,
    surfaceContainer = CalLightSurfaceContainer,
    surfaceContainerHigh = CalLightSurfaceContainerHigh,
    outline = CalLightOutline,
    outlineVariant = CalLightOutlineVariant,
    error = CalError,
  )

val ChronoShapes =
  Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
  )

@Composable
fun ChronoSelfTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme =
    when {
      dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      }
      darkTheme -> DarkColorScheme
      else -> LightColorScheme
    }

  MaterialTheme(
    colorScheme = colorScheme,
    typography = ChronoTypography,
    shapes = ChronoShapes,
    content = content,
  )
}
