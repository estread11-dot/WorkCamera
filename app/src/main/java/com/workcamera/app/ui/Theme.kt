package com.workcamera.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.workcamera.app.R

/** Цвета иконки: голубой, графит, золотое кольцо и красная точка. На них держится всё оформление. */
object Palette {
    val Sky = Color(0xFF41B9F5)
    val SkyLight = Color(0xFF8FDCFF)
    val SkyDeep = Color(0xFF1787CF)
    val SkyText = Color(0xFF0B70AD)
    val Mist = Color(0xFFEDF7FE)
    val Graphite = Color(0xFF1E2226)
    val Slate = Color(0xFF5A6670)
    val Gold = Color(0xFFFFC145)
    val Red = Color(0xFFFF3B30)

    val skyButton = Brush.verticalGradient(listOf(Color(0xFF2FA4EA), Color(0xFF1682CB)))
    val goldRing = Brush.linearGradient(listOf(Color(0xFFFFE07A), Color(0xFFFFA51F)))

    /** Фон светлых экранов: небо, которое книзу светлеет. */
    val morning = Brush.verticalGradient(
        0f to Color(0xFFB9E6FF),
        0.35f to Color(0xFFE3F4FE),
        1f to Color(0xFFF6FBFF),
    )
}

/** Цвета сообщений: на светлых экранах темнее, поверх камеры — светлее. */
class Tones(val good: Color, val warn: Color, val bad: Color, val soft: Color, val onSoft: Color)

private val LightTones = Tones(
    good = Color(0xFF0C8A5B),
    warn = Color(0xFFA85F00),
    bad = Color(0xFFD12B1F),
    soft = Color(0xFFE1F2FD),
    onSoft = Palette.SkyText,
)

private val CameraTones = Tones(
    good = Color(0xFF7FE3B8),
    warn = Palette.Gold,
    bad = Color(0xFFFF9A8C),
    soft = Color(0x2EFFFFFF),
    onSoft = Color.White,
)

private val LocalTones = staticCompositionLocalOf { LightTones }
val tones: Tones @Composable get() = LocalTones.current

private val LightColors = lightColorScheme(
    primary = Palette.SkyDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3EEFF),
    onPrimaryContainer = Palette.SkyText,
    background = Palette.Mist,
    onBackground = Palette.Graphite,
    surface = Color.White,
    onSurface = Palette.Graphite,
    onSurfaceVariant = Palette.Slate,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Palette.Mist,
    outline = Color(0xFFB8CBD8),
    outlineVariant = Color(0xFFDCE8F0),
    error = LightTones.bad,
)

private val CameraColors = darkColorScheme(
    primary = Palette.Sky,
    onPrimary = Color(0xFF00263B),
    background = Color.Black,
    onBackground = Color.White,
    surface = Color(0xFF1C1F23),
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFB9C2CA),
    surfaceContainerHigh = Color(0xFF24282D),
    surfaceContainerHighest = Color(0xFF30353B),
    outline = Color(0xFF6B747C),
    outlineVariant = Color(0xFF3A4047),
    error = CameraTones.bad,
)

@OptIn(ExperimentalTextApi::class)
private fun manrope(weight: FontWeight) =
    Font(R.font.manrope, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

private val Manrope = FontFamily(
    manrope(FontWeight.Normal),
    manrope(FontWeight.Medium),
    manrope(FontWeight.SemiBold),
    manrope(FontWeight.Bold),
    manrope(FontWeight.ExtraBold),
)

private fun style(size: Int, line: Int, weight: FontWeight) =
    TextStyle(fontFamily = Manrope, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

private val Letters = Typography(
    headlineMedium = style(30, 36, FontWeight.ExtraBold),
    headlineSmall = style(24, 30, FontWeight.Bold),
    titleLarge = style(20, 26, FontWeight.Bold),
    titleMedium = style(17, 23, FontWeight.Bold),
    bodyLarge = style(16, 24, FontWeight.Medium),
    bodyMedium = style(15, 21, FontWeight.Medium),
    bodySmall = style(13, 18, FontWeight.Medium),
    labelLarge = style(16, 20, FontWeight.Bold),
    labelMedium = style(13, 16, FontWeight.SemiBold),
    labelSmall = style(11, 14, FontWeight.SemiBold),
)

/** Светлые экраны: подключение и отправка. */
@Composable
fun AppTheme(content: @Composable () -> Unit) = CompositionLocalProvider(LocalTones provides LightTones) {
    MaterialTheme(colorScheme = LightColors, typography = Letters, content = content)
}

/** Экран камеры всегда тёмный: ничто не отвлекает от кадра и не слепит. */
@Composable
fun CameraTheme(content: @Composable () -> Unit) = CompositionLocalProvider(LocalTones provides CameraTones) {
    MaterialTheme(colorScheme = CameraColors, typography = Letters, content = content)
}
