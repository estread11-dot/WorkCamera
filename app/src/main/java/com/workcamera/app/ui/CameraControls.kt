package com.workcamera.app.ui

import androidx.camera.core.ImageCapture
import androidx.camera.view.CameraController
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.workcamera.app.R
import com.workcamera.app.queue.QueueData
import com.workcamera.app.queue.Shot
import com.workcamera.app.queue.durationText
import com.workcamera.app.queue.shotCount
import com.workcamera.app.queue.sizeText
import com.workcamera.app.settings.Secrets
import com.workcamera.app.telegram.SignIn
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Тёмное стекло под кнопками, лежащими поверх изображения. */
private val Glass = Color(0x99101214)
private val GlassLight = Color(0x26FFFFFF)

@Composable
fun CameraTopBar(vm: MainViewModel, camera: CameraState, setMode: (video: Boolean) -> Unit, openSettings: () -> Unit) = Row(
    Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 14.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
) {
    val recorded = camera.recorded
    val (icon, label) = when {
        vm.videoMode && camera.torch -> R.drawable.ic_flash_on to "Свет включён"
        vm.videoMode -> R.drawable.ic_flash_off to "Свет выключен"
        vm.flash == ImageCapture.FLASH_MODE_ON -> R.drawable.ic_flash_on to "Вспышка включена"
        vm.flash == ImageCapture.FLASH_MODE_OFF -> R.drawable.ic_flash_off to "Вспышка выключена"
        else -> R.drawable.ic_flash_auto to "Вспышка: авто"
    }
    val lit = icon == R.drawable.ic_flash_on
    RoundButton(
        icon, label,
        background = if (lit) Palette.Gold else GlassLight,
        tint = if (lit) Palette.Graphite else Color.White,
        onClick = if (vm.videoMode) camera::switchTorch else vm::nextFlash,
    )
    if (recorded == null) {
        ModeSwitch(vm.videoMode, setMode)
        RoundButton(R.drawable.ic_settings, "Настройки", GlassLight, Color.White, openSettings)
    } else {
        RecordingPill(recorded)
        Spacer(Modifier.size(48.dp))
    }
}

@Composable
private fun ModeSwitch(video: Boolean, onChange: (video: Boolean) -> Unit) {
    val cell = 88.dp
    val shift by animateDpAsState(if (video) cell else 0.dp, label = "режим")
    Box(Modifier.background(GlassLight, CircleShape).padding(4.dp)) {
        Box(Modifier.offset(x = shift).size(cell, 40.dp).background(Color.White, CircleShape))
        Row {
            for ((isVideo, title) in listOf(false to "Фото", true to "Видео")) {
                val chosen = isVideo == video
                Box(
                    Modifier.size(cell, 40.dp).clip(CircleShape)
                        .clickable(role = Role.Tab) { onChange(isVideo) }
                        .semantics { selected = chosen },
                    Alignment.Center,
                ) {
                    Text(
                        title,
                        color = if (chosen) Palette.Graphite else Color.White,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordingPill(recorded: Recorded) = Row(
    Modifier.background(Palette.Red, CircleShape).padding(horizontal = 18.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(9.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(10.dp).background(Color.White, CircleShape))
    Text(
        "${durationText(recorded.seconds)} · ${sizeText(recorded.bytes)}",
        color = Color.White,
        style = MaterialTheme.typography.labelLarge,
    )
}

/** Что сейчас с отправкой. Нажатие открывает подробности. */
@Composable
fun StatusPill(
    vm: MainViewModel,
    queue: QueueData,
    openQueue: () -> Unit,
    openSettings: () -> Unit,
    modifier: Modifier,
) {
    val sending by vm.sending.collectAsStateWithLifecycle()
    val signIn by vm.signIn.collectAsStateWithLifecycle()
    val secrets by vm.secrets.collectAsStateWithLifecycle()
    val status = statusOf(queue, sending?.percent, signIn, secrets, tones)
    Row(
        modifier.clip(CircleShape).background(Glass)
            .clickable(role = Role.Button, onClick = if (status.opensSettings) openSettings else openQueue)
            .heightIn(min = 44.dp).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (status.busy) {
            CircularProgressIndicator(Modifier.size(16.dp), Palette.Sky, strokeWidth = 2.5.dp)
        } else if (status.icon != null) {
            Icon(painterResource(status.icon), null, Modifier.size(18.dp), status.color)
        }
        Text(status.text, color = status.color, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
    }
}

private class Status(
    val text: String,
    val color: Color,
    val icon: Int? = null,
    val busy: Boolean = false,
    val opensSettings: Boolean = false,
)

private fun statusOf(queue: QueueData, percent: Int?, signIn: SignIn, secrets: Secrets?, tones: Tones): Status {
    val waiting = queue.waiting.shotCount()
    val failed = queue.failed.shotCount()
    val signedOut = signIn !is SignIn.Ready && signIn !is SignIn.Loading
    return when {
        secrets != null && (!secrets.hasKeys || secrets.chatId == null || signedOut) ->
            Status("Подключите Telegram", tones.warn, R.drawable.ic_warning, opensSettings = true)
        percent != null -> Status("Отправляю: $percent%, осталось $waiting", Color.White, busy = true)
        queue.problem != null && waiting > 0 -> Status("Отправка остановлена", tones.bad, R.drawable.ic_warning)
        failed > 0 -> Status("Не принято: $failed", tones.bad, R.drawable.ic_warning)
        waiting > 0 -> Status("Ждёт связи: $waiting", tones.warn, R.drawable.ic_cloud)
        queue.draft.isNotEmpty() -> Status("Ещё не отправлено: ${queue.draft.size}", Color.White)
        else -> Status("Всё отправлено", tones.good, R.drawable.ic_check)
    }
}

@Composable
fun DraftRow(vm: MainViewModel, draft: List<Shot>, pending: Int, onOpen: (Shot) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(draft.size, pending) { list.animateScrollToItem(draft.size + pending) }
    LazyRow(
        Modifier.fillMaxWidth(),
        state = list,
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(draft, key = { it.id }) { shot ->
            ShotThumbnail(
                vm, shot, 60.dp,
                Modifier.animateItem().border(1.5.dp, Color(0x59FFFFFF), RoundedCornerShape(16.dp)).clickable { onOpen(shot) },
            )
        }
        items(pending) {
            Box(Modifier.size(60.dp).background(GlassLight, RoundedCornerShape(16.dp)), Alignment.Center) {
                CircularProgressIndicator(Modifier.size(22.dp), Palette.Sky, strokeWidth = 2.5.dp)
            }
        }
    }
}

/** Маленькая картинка снимка. На видео написана его длительность. */
@Composable
fun ShotThumbnail(vm: MainViewModel, shot: Shot, side: Dp, modifier: Modifier = Modifier) = Box(
    Modifier.size(side).clip(RoundedCornerShape(16.dp)).then(modifier),
    Alignment.BottomCenter,
) {
    LocalPhoto(
        vm.pictureOf(shot),
        maxSide = 220,
        description = if (shot.video) "Видео. Нажмите, чтобы посмотреть или удалить" else "Фото. Нажмите, чтобы посмотреть или удалить",
        modifier = Modifier.fillMaxSize(),
    )
    if (shot.video) {
        val seconds by produceState(0, shot.id) { value = vm.secondsOf(shot) }
        Row(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))))
                .padding(top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_play), null, Modifier.size(12.dp), Color.White)
            Text(durationText(seconds), color = Color.White, maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun SendButtons(count: Int, enabled: Boolean, send: (together: Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 14.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    if (count == 1) {
        SkyButton("Отправить", { send(true) }, Modifier.weight(1f), R.drawable.ic_send, enabled)
    } else {
        SkyButton("Вместе ($count)", { send(true) }, Modifier.weight(1f), R.drawable.ic_send, enabled)
        SoftButton("По отдельности", { send(false) }, Modifier.weight(1f), enabled = enabled)
    }
}

@Composable
fun ShutterRow(
    video: Boolean,
    recording: Boolean,
    enabled: Boolean,
    note: String,
    canSwitchCamera: Boolean,
    onNote: () -> Unit,
    onPress: () -> Unit,
    onSwitchCamera: () -> Unit,
) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 14.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
) {
    if (recording) {
        Spacer(Modifier.width(96.dp))
    } else {
        SideButton(R.drawable.ic_edit, note.ifBlank { "Заметка" }, onNote, lit = note.isNotBlank())
    }
    Shutter(video, recording, enabled, onPress)
    if (canSwitchCamera && !recording) {
        SideButton(R.drawable.ic_switch_camera, "Камера", onSwitchCamera)
    } else {
        Spacer(Modifier.width(96.dp))
    }
}

/** Кнопка съёмки с золотым кольцом, как на иконке. Во время записи сжимается в квадрат. */
@Composable
private fun Shutter(video: Boolean, recording: Boolean, enabled: Boolean, onPress: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val side by animateDpAsState(if (recording) 32.dp else if (pressed) 56.dp else 64.dp, label = "размер")
    val corner by animateDpAsState(if (recording) 9.dp else 32.dp, label = "форма")
    val color by animateColorAsState(
        if (!enabled) Color.Gray else if (video) Palette.Red else Color.White, label = "цвет",
    )
    Box(
        Modifier.size(84.dp).border(4.5.dp, Palette.goldRing, CircleShape).clip(CircleShape)
            .clickable(touch, indication = null, enabled = enabled, role = Role.Button, onClick = onPress)
            .semantics {
                contentDescription = if (recording) "Остановить запись" else if (video) "Снять видео" else "Снять фото"
            },
        Alignment.Center,
    ) { Box(Modifier.size(side).background(color, RoundedCornerShape(corner))) }
}

@Composable
private fun SideButton(icon: Int, label: String, onClick: () -> Unit, lit: Boolean = false) = Column(
    Modifier.width(96.dp).clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onClick)
        .padding(vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(5.dp),
) {
    Box(Modifier.size(46.dp).background(if (lit) Palette.Sky else GlassLight, CircleShape), Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(23.dp), if (lit) Palette.Graphite else Color.White)
    }
    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
}

/** Приближение, а при съёмке видео ещё и качество. */
@Composable
fun LensRow(vm: MainViewModel, camera: CameraState) = Row(
    Modifier.padding(bottom = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    ZoomSteps(camera.controller)
    if (vm.videoMode && camera.recorded == null && camera.qualities.size > 1) {
        val shown = vm.quality.takeIf { it in camera.qualities } ?: camera.qualities.last()
        Box(
            Modifier.height(48.dp).clip(CircleShape).background(Glass)
                .clickable(role = Role.Button) { vm.nextQuality(camera.qualities) }.padding(horizontal = 18.dp),
            Alignment.Center,
        ) { Text(shown.label, style = MaterialTheme.typography.labelMedium) }
    }
}

@Composable
private fun ZoomSteps(controller: CameraController) {
    val zoom by controller.zoomState.observe()
    val range = zoom ?: return
    val steps = (listOf(range.minZoomRatio) + listOf(1f, 2f, 5f))
        .filter { it >= range.minZoomRatio && it <= range.maxZoomRatio }
        .distinct()
    if (steps.size < 2) return
    val current = steps.lastOrNull { it <= range.zoomRatio + 0.01f } ?: steps.first()
    Row(
        Modifier.background(Glass, CircleShape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (step in steps) {
            val chosen = step == current
            val fill by animateColorAsState(if (chosen) Palette.Sky else Color.Transparent, label = "зум")
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(fill).clickable { controller.setZoomRatio(step) },
                Alignment.Center,
            ) {
                Text(
                    zoomText(if (chosen) range.zoomRatio else step),
                    color = if (chosen) Palette.Graphite else Color.White,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

private fun zoomText(ratio: Float): String {
    val tenths = (ratio * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}×" else "${tenths / 10},${tenths % 10}×"
}

/** Кружок в месте, куда нажали, чтобы навести резкость. */
@Composable
fun FocusRing(controller: CameraController) {
    val focus by controller.tapToFocusInfoState.observe()
    val point = focus?.tapPoint ?: return
    var visible by remember(point) { mutableStateOf(true) }
    LaunchedEffect(point) {
        delay(1200)
        visible = false
    }
    if (!visible) return
    val (x, y) = with(LocalDensity.current) { point.x.toDp() to point.y.toDp() }
    Box(Modifier.offset(x - 34.dp, y - 34.dp).size(68.dp).border(2.5.dp, Palette.goldRing, CircleShape))
}

@Composable
private fun <T> LiveData<T>.observe(): State<T?> {
    val owner = LocalLifecycleOwner.current
    val state = remember(this) { mutableStateOf(value) }
    DisposableEffect(this, owner) {
        val observer = Observer<T> { state.value = it }
        observe(owner, observer)
        onDispose { removeObserver(observer) }
    }
    return state
}
