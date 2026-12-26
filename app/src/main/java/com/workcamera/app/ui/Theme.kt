package com.workcamera.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Yellow = Color(0xFFFFC83D)
val OnYellow = Color(0xFF241A00)
val Good = Color(0xFF7FD8B5)
val Bad = Color(0xFFFF9A8C)

/** Тема всегда тёмная: экраны не отличаются от камеры и не слепят. */
private val Colors = darkColorScheme(
    primary = Yellow,
    onPrimary = OnYellow,
    primaryContainer = Color(0xFF3A3010),
    onPrimaryContainer = Color(0xFFFFE3A0),
    secondary = Good,
    onSecondary = Color(0xFF00382A),
    background = Color(0xFF0E1312),
    onBackground = Color(0xFFEFF4F1),
    surface = Color(0xFF0E1312),
    onSurface = Color(0xFFEFF4F1),
    onSurfaceVariant = Color(0xFFB4C0BA),
    surfaceContainerLow = Color(0xFF171E1C),
    surfaceContainer = Color(0xFF1B2321),
    surfaceContainerHigh = Color(0xFF242E2B),
    surfaceContainerHighest = Color(0xFF2E3936),
    outline = Color(0xFF7B8983),
    outlineVariant = Color(0xFF3A4642),
    error = Bad,
    onError = Color(0xFF4A0A04),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, content = content)
