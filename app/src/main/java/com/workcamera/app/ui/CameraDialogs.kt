package com.workcamera.app.ui

import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.workcamera.app.R
import com.workcamera.app.queue.NOTE_MAX
import com.workcamera.app.queue.Shot
import com.workcamera.app.queue.durationText
import com.workcamera.app.queue.mediaText
import com.workcamera.app.queue.sizeText

/** Окно поверх экрана: заголовок, пояснение и кнопки одна под другой. */
@Composable
fun Sheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) = Dialog(onDismiss) {
    AppTheme {
        Surface(shape = RoundedCornerShape(30.dp), color = Color.White, contentColor = Palette.Graphite) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                content()
            }
        }
    }
}

@Composable
fun NoteDialog(note: String, onDone: (String) -> Unit, onCancel: () -> Unit) = Sheet("Заметка к снимкам", onCancel) {
    var text by remember { mutableStateOf(TextFieldValue(note, TextRange(note.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    SoftField(
        value = text,
        onChange = { if (it.text.length <= NOTE_MAX) text = it },
        label = "Например: участок 12, ряд 3",
        modifier = Modifier.focusRequester(focus),
        options = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        actions = KeyboardActions(onDone = { onDone(text.text) }),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (note.isNotBlank()) SoftButton("Убрать", { onDone("") }, Modifier.weight(1f))
        SkyButton("Готово", { onDone(text.text) }, Modifier.weight(1f))
    }
}

/** Снимок на весь экран. Видео проигрывается по кругу. */
@Composable
fun ShotDialog(vm: MainViewModel, shot: Shot, onDelete: () -> Unit, onClose: () -> Unit) =
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val place = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(28.dp))
            if (shot.video) {
                val file = vm.fileOf(shot)
                Box(place, Alignment.Center) {
                    AndroidView(factory = { context ->
                        VideoView(context).apply {
                            setOnPreparedListener { player ->
                                player.isLooping = true
                                start()
                            }
                            setVideoPath(file.path)
                        }
                    })
                }
                val seconds by produceState(0, shot.id) { value = vm.secondsOf(shot) }
                Text(
                    "${durationText(seconds)} · ${sizeText(file.length())}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                )
            } else {
                LocalPhoto(vm.fileOf(shot), maxSide = 1600, "Фото", place, ContentScale.Fit)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SoftButton("Удалить", onDelete, Modifier.weight(1f), R.drawable.ic_delete, color = tones.bad)
                SkyButton("Оставить", onClose, Modifier.weight(1f), R.drawable.ic_check)
            }
        }
    }

@Composable
fun OldDraftDialog(draft: List<Shot>, send: (together: Boolean) -> Unit, onKeep: () -> Unit) =
    Sheet("Остались снимки с прошлого раза", onKeep) {
        Text(
            "Ещё не в группе: ${mediaText(draft)}. Лучше отправить сейчас, чтобы не смешать с новыми.",
            color = Palette.Slate,
            style = MaterialTheme.typography.bodyLarge,
        )
        val wide = Modifier.fillMaxWidth()
        SkyButton(if (draft.size == 1) "Отправить" else "Отправить вместе", { send(true) }, wide, R.drawable.ic_send)
        if (draft.size > 1) SoftButton("Отправить по отдельности", { send(false) }, wide)
        SoftButton("Оставить и снимать дальше", onKeep, wide)
    }
