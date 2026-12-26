package com.workcamera.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.workcamera.app.queue.Batch
import com.workcamera.app.queue.BatchStatus
import com.workcamera.app.queue.QueueData
import com.workcamera.app.queue.shotCount
import com.workcamera.app.queue.shotsText
import com.workcamera.app.queue.takenText

@Composable
fun QueueScreen(vm: MainViewModel, back: () -> Unit, openSettings: () -> Unit) = Page("Отправка", back) { modifier ->
    val queue by vm.queue.collectAsStateWithLifecycle()
    val sending by vm.sending.collectAsStateWithLifecycle()
    var toDelete by remember { mutableStateOf<Batch?>(null) }

    if (queue.batches.isEmpty()) {
        Empty(queue, modifier)
    } else {
        LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Summary(queue, sending != null, vm::sendNow, openSettings) }
            items(queue.batches, key = { it.id }) { batch ->
                BatchCard(
                    vm = vm,
                    batch = batch,
                    percent = sending?.takeIf { it.batchId == batch.id }?.percent,
                    onDelete = { toDelete = batch },
                )
            }
        }
    }

    toDelete?.let { batch ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Удалить ${shotsText(batch.shots.size)}?") },
            text = { Text("В группу это не попало, и других копий на телефоне нет. Вернуть удалённое будет нельзя.") },
            confirmButton = {
                TextButton(onClick = { vm.delete(batch); toDelete = null }) { Text("Удалить", color = Bad) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Не удалять") } },
        )
    }
}

@Composable
private fun Empty(queue: QueueData, modifier: Modifier) = Column(
    modifier.padding(32.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val left = queue.draft.size
    Text(
        if (left == 0) "Всё отправлено" else "Очередь пуста",
        style = MaterialTheme.typography.headlineSmall,
    )
    Text(
        if (left == 0) {
            "Снимков на телефоне не осталось."
        } else {
            "На экране камеры ещё не отправлено: ${shotsText(left)}. Нажмите там кнопку отправки."
        },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Summary(queue: QueueData, sending: Boolean, sendNow: () -> Unit, openSettings: () -> Unit) {
    val waiting = queue.waiting.shotCount()
    val problem = queue.problem
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            sending -> Text("Отправляю. Осталось: ${shotsText(waiting)}.")
            waiting == 0 -> Text("Telegram не принял: ${shotsText(queue.failed.shotCount())}. Попробуйте ещё раз или удалите.")
            problem != null -> {
                Text(problem.text, color = Bad)
                Button(openSettings, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Открыть настройки") }
            }
            else -> {
                Text("Ждёт отправки: ${shotsText(waiting)}. Отправка начнётся сама, как только появится связь. Приложение можно закрыть.")
                Button(sendNow, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Отправить сейчас") }
            }
        }
    }
}

@Composable
private fun BatchCard(vm: MainViewModel, batch: Batch, percent: Int?, onDelete: () -> Unit) = Card(
    Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    val failed = batch.status == BatchStatus.FAILED
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                LocalPhoto(
                    vm.fileOf(batch.shots.first()),
                    maxSide = 200,
                    description = "Снимок",
                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)),
                )
            }
            Column(Modifier.weight(1f)) {
                if (batch.note.isNotBlank()) {
                    Text(batch.note, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                }
                Text(if (batch.shots.size == 1) "1 снимок" else "Вместе: ${shotsText(batch.shots.size)}")
                Text(
                    takenText(batch.shots),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        when {
            percent != null -> {
                LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
                Text(if (percent < 100) "Отправлено $percent%" else "Жду ответа Telegram")
            }
            failed -> {
                Text("Telegram не принял: ${batch.error}", color = Bad)
                Row {
                    TextButton(onClick = { vm.retry(batch) }) { Text("Повторить") }
                    TextButton(onDelete) { Text("Удалить", color = Bad) }
                }
            }
            else -> TextButton(onDelete) { Text("Удалить", color = Bad) }
        }
    }
}
