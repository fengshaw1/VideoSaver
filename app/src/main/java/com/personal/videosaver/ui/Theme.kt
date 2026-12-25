package com.personal.videosaver.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AppColors {
    val Background = Color(0xFF0B1017)
    val BackgroundSoft = Color(0xFF0D1820)
    val Panel = Color(0xFF141D28)
    val PanelRaised = Color(0xFF1B2735)
    val Stroke = Color(0xFF263545)
    val Mint = Color(0xFF2DD4BF)
    val MintSoft = Color(0xFF143D3A)
    val Blue = Color(0xFF60A5FA)
    val Coral = Color(0xFFFB7185)
    val Text = Color(0xFFF4F8FB)
    val Muted = Color(0xFF93A5B7)
    val Dim = Color(0xFF647587)
    val Success = Color(0xFF34D399)
    val Error = Color(0xFFF87171)
    val Warning = Color(0xFFFBBF24)
}

private val SaverColors = darkColorScheme(
    primary = AppColors.Mint,
    onPrimary = AppColors.Background,
    primaryContainer = AppColors.MintSoft,
    onPrimaryContainer = AppColors.Text,
    secondary = AppColors.Coral,
    onSecondary = AppColors.Background,
    background = AppColors.Background,
    onBackground = AppColors.Text,
    surface = AppColors.Panel,
    onSurface = AppColors.Text,
    surfaceVariant = AppColors.PanelRaised,
    onSurfaceVariant = AppColors.Muted,
    outline = AppColors.Stroke,
    error = AppColors.Error,
    onError = AppColors.Background,
)

@Composable
fun SaverTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SaverColors,
        content = content,
    )
}
