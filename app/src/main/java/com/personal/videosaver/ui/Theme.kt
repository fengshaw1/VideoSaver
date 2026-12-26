package com.personal.videosaver.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

internal val Leaf = Color(0xFFA7E752)

private val Day = lightColorScheme(
    primary = Color(0xFF007562),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCF6EC),
    onPrimaryContainer = Color(0xFF005545),
    secondary = Color(0xFF416919),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4F7C9),
    onSecondaryContainer = Color(0xFF264609),
    tertiary = Color(0xFF215FC0),
    background = Color(0xFFF2F9F6),
    onBackground = Color(0xFF102F2B),
    surface = Color.White,
    onSurface = Color(0xFF102F2B),
    surfaceVariant = Color(0xFFF5FAF8),
    onSurfaceVariant = Color(0xFF516C65),
    outline = Color(0xFF59746E),
    outlineVariant = Color(0xFFD6E8E1),
    error = Color(0xFFB53539),
    onError = Color.White,
)

private val Night = darkColorScheme(
    primary = Color(0xFF58DFBB),
    onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF16493D),
    onPrimaryContainer = Color(0xFF9CF6DA),
    secondary = Leaf,
    onSecondary = Color(0xFF223B09),
    secondaryContainer = Color(0xFF2D4928),
    onSecondaryContainer = Color(0xFFE2F9C3),
    tertiary = Color(0xFF94BCFF),
    background = Color(0xFF0C1E1C),
    onBackground = Color(0xFFE9FBF4),
    surface = Color(0xFF162F2A),
    onSurface = Color(0xFFE9FBF4),
    surfaceVariant = Color(0xFF0F2622),
    onSurfaceVariant = Color(0xFFAAC8BF),
    outline = Color(0xFF98B6AD),
    outlineVariant = Color(0xFF2E4B45),
    error = Color(0xFFFFAAA6),
    onError = Color(0xFF610B17),
)

@Composable
fun SaverTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Night else Day,
        content = content,
    )
}
