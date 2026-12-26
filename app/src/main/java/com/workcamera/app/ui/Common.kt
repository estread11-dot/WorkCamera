package com.workcamera.app.ui

import android.graphics.BitmapFactory
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.workcamera.app.BuildConfig
import com.workcamera.app.R
import com.workcamera.app.camera.sampleSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

val CardShape = RoundedCornerShape(26.dp)
private val ButtonShape = RoundedCornerShape(18.dp)

/** Светлый экран с заголовком и кнопкой возврата к камере. */
@Composable
fun Page(title: String, subtitle: String?, back: () -> Unit, content: @Composable ColumnScope.() -> Unit) = AppTheme {
    DarkStatusIcons(true)
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().background(Palette.morning).windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundButton(R.drawable.ic_back, "Назад к камере", Color.White, Palette.Graphite, back)
                Column(Modifier.weight(1f)) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                    if (subtitle != null) {
                        Text(subtitle, color = Palette.Slate, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            content()
        }
    }
}

/** Цвет часов и значков в строке состояния. */
@Composable
fun DarkStatusIcons(dark: Boolean) {
    val window = LocalActivity.current?.window ?: return
    SideEffect {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = dark
            isAppearanceLightNavigationBars = dark
        }
    }
}

/** Запрещает снимки экрана, пока он открыт. В отладочной сборке снимки нужны для проверки. */
@Composable
fun HideFromScreenshots() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        if (!BuildConfig.DEBUG) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
fun RoundButton(
    @DrawableRes icon: Int,
    label: String,
    background: Color,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = Box(
    modifier.size(48.dp).clip(CircleShape).background(background).clickable(role = Role.Button, onClick = onClick),
    Alignment.Center,
) { Icon(painterResource(icon), label, Modifier.size(24.dp), tint) }

/** Главная кнопка: голубая, с белой надписью. */
@Composable
fun SkyButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
) = ButtonBody(
    modifier.alpha(if (enabled) 1f else 0.45f)
        .shadow(if (enabled) 6.dp else 0.dp, ButtonShape, ambientColor = Palette.SkyDeep, spotColor = Palette.SkyDeep)
        .clip(ButtonShape).background(Palette.skyButton),
    text, onClick, icon, enabled, busy, Color.White,
)

/** Вторая по важности кнопка: светлая подложка без заливки. */
@Composable
fun SoftButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    color: Color = tones.onSoft,
) = ButtonBody(modifier.alpha(if (enabled) 1f else 0.45f).clip(ButtonShape).background(tones.soft), text, onClick, icon, enabled, busy = false, color)

@Composable
private fun ButtonBody(
    modifier: Modifier,
    text: String,
    onClick: () -> Unit,
    icon: Int?,
    enabled: Boolean,
    busy: Boolean,
    color: Color,
) = Row(
    modifier.clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick)
        .heightIn(min = 56.dp).padding(horizontal = 14.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (busy) {
        CircularProgressIndicator(Modifier.size(20.dp), color, strokeWidth = 2.5.dp)
    } else if (icon != null) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), color)
    }
    // При крупном системном шрифте надпись уменьшается, но не обрезается.
    Text(
        text,
        color = color,
        maxLines = 1,
        softWrap = false,
        style = MaterialTheme.typography.labelLarge,
        autoSize = TextAutoSize.StepBased(10.sp, 17.sp),
    )
}

/** Небольшое действие строкой текста. */
@Composable
fun TextAction(text: String, color: Color = tones.onSoft, onClick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 8.dp),
    Alignment.Center,
) { Text(text, color = color, style = MaterialTheme.typography.labelLarge) }

@Composable
fun WhiteCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier.fillMaxWidth()
        .shadow(10.dp, CardShape, ambientColor = Color(0x332A7FB5), spotColor = Color(0x332A7FB5)),
    shape = CardShape,
    color = Color.White,
) {
    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
}

/** Значок в мягком кружке. */
@Composable
fun Badge(@DrawableRes icon: Int, tint: Color, side: Dp = 46.dp) = Box(
    Modifier.size(side).background(tint.copy(alpha = 0.13f), CircleShape),
    Alignment.Center,
) { Icon(painterResource(icon), null, Modifier.size(side * 0.5f), tint) }

/** Снимок из внутренней памяти, прочитанный не крупнее, чем нужно для экрана. */
@Composable
fun LocalPhoto(
    file: File,
    maxSide: Int,
    description: String,
    modifier: Modifier = Modifier,
    scale: ContentScale = ContentScale.Crop,
) {
    val image by produceState<ImageBitmap?>(null, file, maxSide) {
        value = withContext(Dispatchers.IO) { read(file, maxSide) }
    }
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier.background(if (image == null) empty else Color.Transparent)) {
        image?.let { Image(it, description, Modifier.fillMaxSize(), contentScale = scale) }
    }
}

private fun read(file: File, maxSide: Int): ImageBitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    options.inSampleSize = sampleSize(options.outWidth, options.outHeight, maxSide)
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
}
