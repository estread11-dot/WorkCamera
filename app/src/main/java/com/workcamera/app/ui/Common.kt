package com.workcamera.app.ui

import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.workcamera.app.R
import com.workcamera.app.camera.sampleSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, back: () -> Unit, content: @Composable (Modifier) -> Unit) = Scaffold(
    topBar = {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = { ActionIcon(R.drawable.ic_back, "Назад к камере", back) },
        )
    },
    contentWindowInsets = WindowInsets.safeDrawing,
) { padding -> content(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()) }

@Composable
fun ActionIcon(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    IconButton(onClick) { Icon(painterResource(icon), contentDescription = label) }
}

/** Вторая по важности кнопка: контур и подпись должны быть видны и на солнце. */
@Composable
fun SecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Yellow,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) = OutlinedButton(
    onClick = onClick,
    modifier = modifier.heightIn(min = 52.dp),
    enabled = enabled,
    colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
    border = BorderStroke(1.dp, if (enabled) color else MaterialTheme.colorScheme.outlineVariant),
    contentPadding = contentPadding,
    content = content,
)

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
    val empty = MaterialTheme.colorScheme.surfaceContainerHigh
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
