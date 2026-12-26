package com.workcamera.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.workcamera.app.R
import com.workcamera.app.queue.Batch
import com.workcamera.app.queue.BatchStatus
import com.workcamera.app.queue.QueueData
import com.workcamera.app.queue.mediaText
import com.workcamera.app.queue.shotCount
import com.workcamera.app.queue.shotsText
import com.workcamera.app.queue.sizeText
import com.workcamera.app.queue.takenText

@Composable
fun QueueScreen(vm: MainViewModel, back: () -> Unit, openSettings: () -> Unit) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val shots = remember(queue) { queue.draft + queue.batches.flatMap { it.shots } }
    val bytes by produceState(0L, shots) { value = vm.bytesOnPhone(shots) }
    val onPhone = if (shots.isEmpty()) "На телефоне ничего не осталось" else "На телефоне сейчас: ${mediaText(shots)}, ${sizeText(bytes)}"
    Page("Отправка", onPhone, back) { Batches(vm, queue, openSettings) }
}

@Composable
private fun Batches(vm: MainViewModel, queue: QueueData, openSettings: () -> Unit) {
    val sending by vm.sending.collectAsStateWithLifecycle()
    var toDelete by remember { mutableStateOf<Batch?>(null) }

    if (queue.batches.isEmpty()) {
        Empty(queue)
    } else {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { Summary(queue, sending?.percent, vm::sendNow, openSettings) }
            items(queue.batches, key = { it.id }) { batch ->
                BatchCard(
                    vm = vm,
                    batch = batch,
                    percent = sending?.takeIf { it.batchId == batch.id }?.percent,
                    modifier = Modifier.animateItem(),
                    onDelete = { toDelete = batch },
                )
            }
        }
    }

    toDelete?.let { batch ->
        Sheet("Удалить ${mediaText(batch.shots)}?", { toDelete = null }) {
            Text(
                "В группу это не попало, и других копий на телефоне нет. Вернуть удалённое будет нельзя.",
                color = Palette.Slate,
                style = MaterialTheme.typography.bodyLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SoftButton("Удалить", { vm.delete(batch); toDelete = null }, Modifier.weight(1f), color = tones.bad)
                SkyButton("Не удалять", { toDelete = null }, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Empty(queue: QueueData) = Column(
    Modifier.fillMaxSize().padding(horizontal = 36.dp).padding(bottom = 80.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val left = queue.draft.size
    Box(Modifier.size(132.dp).background(Palette.skyButton, CircleShape), Alignment.Center) {
        Icon(painterResource(if (left == 0) R.drawable.ic_check else R.drawable.ic_send), null, Modifier.size(68.dp), Color.White)
    }
    Text(
        if (left == 0) "Всё отправлено" else "Очередь пуста",
        Modifier.padding(top = 10.dp),
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        if (left == 0) {
            "Все снимки в группе, с телефона они стёрты. В галерею и Google Фото они не попадали."
        } else {
            "На экране камеры ещё не отправлено: ${shotsText(left)}. Нажмите там кнопку отправки."
        },
        color = Palette.Slate,
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodyLarge,
    )
}

@Composable
private fun Summary(queue: QueueData, percent: Int?, sendNow: () -> Unit, openSettings: () -> Unit) = WhiteCard {
    val waiting = queue.waiting.shotCount()
    val problem = queue.problem
    val wide = Modifier.fillMaxWidth()
    when {
        percent != null -> Headline({ Ring(percent) }, "Отправляю", "Осталось: ${shotsText(waiting)}. Приложение можно закрыть.")
        waiting == 0 -> Headline(
            { Badge(R.drawable.ic_warning, tones.bad, 64.dp) },
            "Telegram не принял",
            "Попробуйте ещё раз или удалите.",
        )
        problem != null -> {
            Headline({ Badge(R.drawable.ic_warning, tones.bad, 64.dp) }, "Отправка остановлена", problem.text)
            SkyButton("Открыть настройки", openSettings, wide, R.drawable.ic_settings)
        }
        else -> {
            Headline(
                { Badge(R.drawable.ic_cloud, Palette.SkyDeep, 64.dp) },
                "Ждёт связи: ${shotsText(waiting)}",
                "Отправка начнётся сама, как только появится связь. Приложение можно закрыть.",
            )
            SkyButton("Отправить сейчас", sendNow, wide, R.drawable.ic_send)
        }
    }
}

@Composable
private fun Headline(picture: @Composable () -> Unit, title: String, text: String) = Row(
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    picture()
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(text, color = Palette.Slate, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Ring(percent: Int) = Box(Modifier.size(72.dp), Alignment.Center) {
    val shown by animateFloatAsState(percent / 100f, label = "ход отправки")
    CircularProgressIndicator(
        progress = { shown },
        modifier = Modifier.fillMaxSize(),
        color = Palette.SkyDeep,
        strokeWidth = 7.dp,
        trackColor = Color(0xFFDDF0FC),
        strokeCap = StrokeCap.Round,
        gapSize = 0.dp,
    )
    Text("$percent%", style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun BatchCard(vm: MainViewModel, batch: Batch, percent: Int?, modifier: Modifier, onDelete: () -> Unit) = WhiteCard(modifier) {
    val failed = batch.status == BatchStatus.FAILED
    val bytes = remember(batch.shots) { batch.shots.sumOf { vm.fileOf(it).length() } }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        ShotThumbnail(vm, batch.shots.first(), 76.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                batch.note.ifBlank { mediaText(batch.shots) },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            val about = if (batch.note.isBlank()) sizeText(bytes) else "${mediaText(batch.shots)}, ${sizeText(bytes)}"
            Text(if (batch.shots.size > 1) "Вместе, $about" else about, color = Palette.Slate, style = MaterialTheme.typography.bodyMedium)
            Text(takenText(batch.shots), color = Palette.Slate, style = MaterialTheme.typography.bodySmall)
        }
        if (percent == null) RoundButton(R.drawable.ic_delete, "Удалить", Color(0xFFFDECEA), tones.bad, onDelete)
    }
    if (percent != null) {
        Bar(percent)
        Text(
            if (percent < 100) "Отправлено $percent%" else "Жду ответа Telegram",
            color = Palette.SkyText,
            style = MaterialTheme.typography.labelMedium,
        )
    }
    if (failed) {
        Text("Telegram не принял: ${batch.error}", color = tones.bad, style = MaterialTheme.typography.bodyMedium)
        SoftButton("Повторить", { vm.retry(batch) }, Modifier.fillMaxWidth(), R.drawable.ic_switch_camera)
    }
}

@Composable
private fun Bar(percent: Int) = Box(Modifier.fillMaxWidth().height(9.dp).background(Color(0xFFDDF0FC), CircleShape)) {
    val shown by animateFloatAsState(percent / 100f, label = "ход отправки")
    Box(Modifier.fillMaxWidth(shown.coerceIn(0.02f, 1f)).fillMaxHeight().background(Palette.skyButton, CircleShape))
}
