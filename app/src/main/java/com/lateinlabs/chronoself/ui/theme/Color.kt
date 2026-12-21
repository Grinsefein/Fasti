package com.lateinlabs.chronoself.ui.theme

import androidx.compose.ui.graphics.Color

// Google Calendar Material 3 Expressive Cobalt Palette
val CalBluePrimary = Color(0xFF0B57D0)
val CalBlueOnPrimary = Color(0xFFFFFFFF)
val CalBluePrimaryContainer = Color(0xFFD3E3FD)
val CalBlueOnPrimaryContainer = Color(0xFF041E49)

val CalSecondary = Color(0xFF00639B)
val CalOnSecondary = Color(0xFFFFFFFF)
val CalSecondaryContainer = Color(0xFFC2E7FF)
val CalOnSecondaryContainer = Color(0xFF001D35)

val CalTertiary = Color(0xFF146C2E)
val CalOnTertiary = Color(0xFFFFFFFF)
val CalTertiaryContainer = Color(0xFFC4EED0)
val CalOnTertiaryContainer = Color(0xFF072711)

val CalError = Color(0xFFB3261E)
val CalNowRed = Color(0xFFD93025)

val CalLightBackground = Color(0xFFFFFFFF)
val CalLightSurface = Color(0xFFF3F6FC)
val CalLightSurfaceContainerLow = Color(0xFFEDF2FA)
val CalLightSurfaceContainer = Color(0xFFE4ECF7)
val CalLightSurfaceContainerHigh = Color(0xFFD9E3F3)
val CalLightOnSurface = Color(0xFF1A1C1E)
val CalLightOnSurfaceVariant = Color(0xFF44474E)
val CalLightOutline = Color(0xFF74777F)
val CalLightOutlineVariant = Color(0xFFD6DEEC)

// Dark Mode Palette
val CalDarkPrimary = Color(0xFFA8C7FA)
val CalDarkOnPrimary = Color(0xFF062E6F)
val CalDarkPrimaryContainer = Color(0xFF0842A0)
val CalDarkOnPrimaryContainer = Color(0xFFD3E3FD)

val CalDarkSecondary = Color(0xFF7FCFFF)
val CalDarkOnSecondary = Color(0xFF003355)
val CalDarkSecondaryContainer = Color(0xFF004A77)
val CalDarkOnSecondaryContainer = Color(0xFFC2E7FF)

val CalDarkTertiary = Color(0xFF6DD58C)
val CalDarkOnTertiary = Color(0xFF0A3818)
val CalDarkTertiaryContainer = Color(0xFF0F5223)
val CalDarkOnTertiaryContainer = Color(0xFFC4EED0)

val CalDarkBackground = Color(0xFF0F1115)
val CalDarkSurface = Color(0xFF15181E)
val CalDarkSurfaceContainerLow = Color(0xFF181C23)
val CalDarkSurfaceContainer = Color(0xFF1F242D)
val CalDarkSurfaceContainerHigh = Color(0xFF282E3A)
val CalDarkOnSurface = Color(0xFFE4E6EB)
val CalDarkOnSurfaceVariant = Color(0xFFC1C5CD)
val CalDarkOutline = Color(0xFF8C919B)
val CalDarkOutlineVariant = Color(0xFF39404D)

enum class EventColorOption(
  val key: String,
  val displayName: String,
  val accent: Color,
  val lightContainer: Color,
  val lightOnContainer: Color,
  val darkContainer: Color,
  val darkOnContainer: Color,
) {
  PEACOCK(
    key = "peacock",
    displayName = "Peacock",
    accent = Color(0xFF039BE5),
    lightContainer = Color(0xFFD7EEFC),
    lightOnContainer = Color(0xFF003554),
    darkContainer = Color(0xFF004B73),
    darkOnContainer = Color(0xFFCDEAFF),
  ),
  BLUEBERRY(
    key = "blueberry",
    displayName = "Blueberry",
    accent = Color(0xFF3F51B5),
    lightContainer = Color(0xFFDFE3FA),
    lightOnContainer = Color(0xFF182266),
    darkContainer = Color(0xFF28357E),
    darkOnContainer = Color(0xFFE0E5FF),
  ),
  LAVENDER(
    key = "lavender",
    displayName = "Lavender",
    accent = Color(0xFF7986CB),
    lightContainer = Color(0xFFE8EAF6),
    lightOnContainer = Color(0xFF262D59),
    darkContainer = Color(0xFF363F78),
    darkOnContainer = Color(0xFFE8EBFF),
  ),
  SAGE(
    key = "sage",
    displayName = "Sage",
    accent = Color(0xFF33B679),
    lightContainer = Color(0xFFD6F2E4),
    lightOnContainer = Color(0xFF084228),
    darkContainer = Color(0xFF135E3C),
    darkOnContainer = Color(0xFFC9F5DF),
  ),
  BASIL(
    key = "basil",
    displayName = "Basil",
    accent = Color(0xFF0B8043),
    lightContainer = Color(0xFFD2EEDB),
    lightOnContainer = Color(0xFF05381D),
    darkContainer = Color(0xFF0E532D),
    darkOnContainer = Color(0xFFC6F4D7),
  ),
  TOMATO(
    key = "tomato",
    displayName = "Tomato",
    accent = Color(0xFFD50000),
    lightContainer = Color(0xFFFCDAD8),
    lightOnContainer = Color(0xFF5E0806),
    darkContainer = Color(0xFF7A1916),
    darkOnContainer = Color(0xFFFFDAD7),
  ),
  FLAMINGO(
    key = "flamingo",
    displayName = "Flamingo",
    accent = Color(0xFFE67C73),
    lightContainer = Color(0xFFFCE4E1),
    lightOnContainer = Color(0xFF5D221D),
    darkContainer = Color(0xFF6B2D28),
    darkOnContainer = Color(0xFFFFDFDC),
  ),
  TANGERINE(
    key = "tangerine",
    displayName = "Tangerine",
    accent = Color(0xFFF4511E),
    lightContainer = Color(0xFFFEE0D5),
    lightOnContainer = Color(0xFF5E1B06),
    darkContainer = Color(0xFF73260D),
    darkOnContainer = Color(0xFFFFDDD2),
  ),
  BANANA(
    key = "banana",
    displayName = "Banana",
    accent = Color(0xFFF6BF26),
    lightContainer = Color(0xFFFEF1C7),
    lightOnContainer = Color(0xFF4D3800),
    darkContainer = Color(0xFF5C4403),
    darkOnContainer = Color(0xFFFFEFA8),
  ),
  GRAPE(
    key = "grape",
    displayName = "Grape",
    accent = Color(0xFF8E24AA),
    lightContainer = Color(0xFFF1DDF6),
    lightOnContainer = Color(0xFF440B54),
    darkContainer = Color(0xFF59166B),
    darkOnContainer = Color(0xFFF7D8FF),
  ),
  GRAPHITE(
    key = "graphite",
    displayName = "Graphite",
    accent = Color(0xFF616161),
    lightContainer = Color(0xFFE8EAED),
    lightOnContainer = Color(0xFF202124),
    darkContainer = Color(0xFF3C4043),
    darkOnContainer = Color(0xFFE8EAED),
  );

  fun containerColor(isDark: Boolean): Color = if (isDark) darkContainer else lightContainer
  fun onContainerColor(isDark: Boolean): Color = if (isDark) darkOnContainer else lightOnContainer

  companion object {
    fun fromKey(key: String?): EventColorOption =
      entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: PEACOCK
  }
}
