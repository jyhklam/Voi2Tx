package com.jyhklam.voi2tx.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Colours from the approved interface draft (deep indigo accent, UI/UX spec §1). */
object Voi2TxColors {
    val Indigo = Color(0xFF3949AB)
    val IndigoDark = Color(0xFF2D3A8C)
    val IndigoSoft = Color(0xFFE8EAF6)
    val Ground = Color(0xFFF6F7FB)
    val Ink = Color(0xFF151A30)
    val Muted = Color(0xFF5A6178)
    val Line = Color(0xFFD5D9E6)
    val RecordRed = Color(0xFFD0462A)
    val Warn = Color(0xFFB3401E)
    val WarnSoft = Color(0xFFFBEADF)
    val Ok = Color(0xFF1E6B45)
    val OkSoft = Color(0xFFE3F4EA)
}

private val Light = lightColorScheme(
    primary = Voi2TxColors.Indigo,
    onPrimary = Color.White,
    primaryContainer = Voi2TxColors.IndigoSoft,
    onPrimaryContainer = Voi2TxColors.IndigoDark,
    background = Voi2TxColors.Ground,
    onBackground = Voi2TxColors.Ink,
    surface = Color.White,
    onSurface = Voi2TxColors.Ink,
    surfaceVariant = Color(0xFFF0F1F6),
    onSurfaceVariant = Voi2TxColors.Muted,
    outline = Voi2TxColors.Line,
    error = Voi2TxColors.Warn,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9FA8DA),
    onPrimary = Color(0xFF151A30),
    primaryContainer = Color(0xFF2D3A8C),
    onPrimaryContainer = Color(0xFFE8EAF6),
    background = Color(0xFF11131F),
    onBackground = Color(0xFFE6E8F2),
    surface = Color(0xFF1B1E2E),
    onSurface = Color(0xFFE6E8F2),
    surfaceVariant = Color(0xFF262A3D),
    onSurfaceVariant = Color(0xFFB8BDD3),
    outline = Color(0xFF3B4058),
)

@Composable
fun Voi2TxTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
