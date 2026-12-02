package com.attoai.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AttoTokens {
    // Exact ATTOAI_SAPPHIRE_HANDOFF.md + ATTOAI_GLANCE_HANDOFF.md tokens
    val BgCanvas = Color(0xFF080911)
    val SurfaceCard = Color(0xFF14182B)
    val SurfaceElevated = Color(0xFF1D233D)
    val SurfaceNav = Color(0xFF0E1222)

    val BorderHair = Color(0x24F2F3FF)
    val BorderStrong = Color(0x54ABB4FF)

    val TextPrimary = Color(0xFFF2F3FF)
    val TextSecondary = Color(0xFFB2B6CF)
    val TextMuted = Color(0xFF777E9E)

    // Sapphire optical accent
    val AccentPrimary = Color(0xFFABB4FF)
    val AccentDeep = Color(0xFF4F5BFF)
    val AccentCyan = Color(0xFF67E8F9)
    val OnAccentDark = Color(0xFF080911)

    // Semantic cockpit states
    val StatusOk = Color(0xFF8CE5D4)
    val StatusWarn = Color(0xFFFFD39A)
    val StatusDanger = Color(0xFFF2727B)
}

private val AttoDarkScheme = darkColorScheme(
    primary = AttoTokens.AccentPrimary,
    onPrimary = AttoTokens.OnAccentDark,
    secondary = AttoTokens.StatusOk,
    onSecondary = AttoTokens.OnAccentDark,
    background = AttoTokens.BgCanvas,
    onBackground = AttoTokens.TextPrimary,
    surface = AttoTokens.SurfaceCard,
    onSurface = AttoTokens.TextPrimary,
    surfaceVariant = AttoTokens.SurfaceElevated,
    onSurfaceVariant = AttoTokens.TextSecondary,
    error = AttoTokens.StatusDanger
)

@Composable
fun AttoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AttoDarkScheme,
        content = content
    )
}
