package com.workcamera.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.workcamera.app.R
import com.workcamera.app.camera.PhotoIntake
import com.workcamera.app.queue.NOTE_MAX
import com.workcamera.app.queue.QueueData
import com.workcamera.app.queue.Shot
import com.workcamera.app.queue.shotCount
import com.workcamera.app.queue.shotsText
import com.workcamera.app.settings.SettingsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val Panel = Color.Black.copy(alpha = 0.72f)

@Composable
fun CameraScreen(vm: MainViewModel, openQueue: () -> Unit, openSettings: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.has(Manifest.permission.CAMERA)) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    LifecycleResumeEffect(Unit) {
        allowed = context.has(Manifest.permission.CAMERA)
        onPauseOrDispose { }
    }

    Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
        if (allowed) {
            Camera(vm, openQueue, openSettings)
        } else {
            NoCameraAccess(ask = { ask.launch(Manifest.permission.CAMERA) })
        }
    }
}

@Composable
private fun Camera(vm: MainViewModel, openQueue: () -> Unit, openSettings: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val queue by vm.queue.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()

    val controller = remember { newController(context) }
    var ready by remember { mutableStateOf(false) }
    var hasFront by remember { mutableStateOf(false) }
    var front by remember { mutableStateOf(false) }
    DisposableEffect(controller, owner) {
        controller.bindToLifecycle(owner)
        controller.initializationFuture.addListener({
            ready = true
            hasFront = controller.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
        }, ContextCompat.getMainExecutor(context))
        onDispose { controller.unbind() }
    }
    LaunchedEffect(vm.flash) { controller.imageCaptureFlashMode = vm.flash }

    val blink = remember { Animatable(0f) }
    val shoot = {
        val frame = vm.beginCapture()
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            blink.snapTo(0.8f)
            blink.animateTo(0f, tween(220))
        }
        val callback = object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(results: ImageCapture.OutputFileResults) = vm.captured(frame)
            override fun onError(exception: ImageCaptureException) = vm.captureFailed(frame)
        }
        try {
            val output = ImageCapture.OutputFileOptions.Builder(frame.file).build()
            controller.takePicture(output, Dispatchers.IO.asExecutor(), callback)
        } catch (_: IllegalStateException) {
            vm.captureFailed(frame)
        }
    }

    var editingNote by remember { mutableStateOf(false) }
    var viewed by remember { mutableStateOf<Shot?>(null) }
    val send = rememberSender(vm)

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar(vm, queue, openQueue, openSettings)
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
            AndroidView(
                factory = {
                    PreviewView(it).apply {
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        this.controller = controller
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            FocusRing(controller)
            Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = blink.value) })
        }
    }

    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ZoomSteps(controller)
        Column(
            Modifier.fillMaxWidth().background(Panel).padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            vm.captureError?.let {
                Text(it, Modifier.padding(horizontal = 16.dp), color = Bad, style = MaterialTheme.typography.bodyMedium)
            }
            DraftRow(vm, queue, pending.size, onNote = { editingNote = true }, onOpen = { viewed = it })
            val count = queue.draft.size + pending.size
            if (count > 0) SendButtons(count, enabled = !vm.finishingDraft, send)
            ShutterRow(
                flash = vm.flash,
                onFlash = vm::nextFlash,
                shutterEnabled = ready,
                onShutter = shoot,
                canSwitch = hasFront,
                onSwitch = {
                    front = !front
                    controller.cameraSelector =
                        if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                },
            )
        }
    }

    if (editingNote) {
        NoteDialog(queue.note, onDone = { vm.setNote(it); editingNote = false }, onCancel = { editingNote = false })
    }
    viewed?.let { shot ->
        PhotoDialog(vm, shot, onDelete = { vm.deleteShot(shot); viewed = null }, onClose = { viewed = null })
    }
    if (vm.oldDraftFound && queue.draft.isNotEmpty()) {
        OldDraftDialog(queue.draft.size, send, onKeep = vm::keepOldDraft)
    }
}

private fun newController(context: Context) = LifecycleCameraController(context).apply {
    setEnabledUseCases(CameraController.IMAGE_CAPTURE)
    // Важнее чёткость надписей, чем доли секунды: камера успевает навестись на резкость.
    imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
    val shape = AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)
    previewResolutionSelector = ResolutionSelector.Builder().setAspectRatioStrategy(shape).build()
    imageCaptureResolutionSelector = ResolutionSelector.Builder()
        .setAspectRatioStrategy(shape)
        .setResolutionStrategy(
            ResolutionStrategy(
                Size(PhotoIntake.MAX_SIDE, PhotoIntake.MAX_SIDE * 3 / 4),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
            ),
        )
        .build()
}

/** Отправка; при первой из них спрашивает разрешение показывать её ход в уведомлениях. */
@Composable
private fun rememberSender(vm: MainViewModel): (Boolean) -> Unit {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val ask = rememberLauncherForActivityResult(RequestPermission()) { }
    return { together ->
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        vm.send(together)
        if (Build.VERSION.SDK_INT >= 33 && !context.has(Manifest.permission.POST_NOTIFICATIONS)) {
            // После двух отказов Android сам перестаёт показывать этот вопрос.
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun TopBar(vm: MainViewModel, queue: QueueData, openQueue: () -> Unit, openSettings: () -> Unit) {
    val sending by vm.sending.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val status = statusOf(queue, sending != null, settings)
    Row(
        Modifier.fillMaxWidth().height(52.dp).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = if (status.opensSettings) openSettings else openQueue,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = status.color,
        ) {
            Row(
                Modifier.heightIn(min = 40.dp).padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    status.busy -> CircularProgressIndicator(Modifier.size(16.dp), color = status.color, strokeWidth = 2.dp)
                    status.icon != null -> Icon(painterResource(status.icon), null, Modifier.size(18.dp))
                }
                Text(status.text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.weight(1f))
        ActionIcon(R.drawable.ic_settings, "Настройки", openSettings)
    }
}

private class Status(
    val text: String,
    val color: Color,
    val icon: Int? = null,
    val busy: Boolean = false,
    val opensSettings: Boolean = false,
)

private fun statusOf(queue: QueueData, sending: Boolean, settings: SettingsState): Status {
    val waiting = queue.waiting.shotCount()
    val failed = queue.failed.shotCount()
    return when {
        settings.loaded && !settings.ready ->
            Status("Подключите Telegram", Yellow, R.drawable.ic_warning, opensSettings = true)
        sending -> Status("Отправляю, осталось $waiting", Color.White, busy = true)
        queue.problem != null && waiting > 0 -> Status("Отправка остановлена", Bad, R.drawable.ic_warning)
        failed > 0 -> Status("Не принято: $failed", Bad, R.drawable.ic_warning)
        waiting > 0 -> Status("Ждёт связи: $waiting", Yellow)
        queue.draft.isNotEmpty() -> Status("Ещё не отправлено: ${queue.draft.size}", Color.White)
        else -> Status("Всё отправлено", Good, R.drawable.ic_check)
    }
}

@Composable
private fun DraftRow(
    vm: MainViewModel,
    queue: QueueData,
    pending: Int,
    onNote: () -> Unit,
    onOpen: (Shot) -> Unit,
) {
    val hasPhotos = queue.draft.isNotEmpty() || pending > 0
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(56.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasPhotos) {
            val list = rememberLazyListState()
            LaunchedEffect(queue.draft.size, pending) { list.animateScrollToItem(queue.draft.size + pending) }
            LazyRow(
                Modifier.weight(1f),
                state = list,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(queue.draft, key = { it.id }) { shot ->
                    LocalPhoto(
                        vm.fileOf(shot),
                        maxSide = 160,
                        description = "Снимок. Нажмите, чтобы посмотреть или удалить",
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).clickable { onOpen(shot) },
                    )
                }
                items(pending) {
                    Box(
                        Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        Alignment.Center,
                    ) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
                }
            }
        }
        NoteButton(queue.note, onNote, if (hasPhotos) Modifier.widthIn(max = 150.dp) else Modifier.fillMaxWidth())
    }
}

@Composable
private fun NoteButton(note: String, onClick: () -> Unit, modifier: Modifier) = Surface(
    onClick = onClick,
    modifier = modifier,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor = if (note.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
) {
    Row(
        Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp))
        Text(note.ifBlank { "Заметка" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SendButtons(count: Int, enabled: Boolean, send: (together: Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    val padding = PaddingValues(horizontal = 12.dp)
    Button({ send(true) }, Modifier.weight(1f).heightIn(min = 52.dp), enabled, contentPadding = padding) {
        FittingText(if (count == 1) "Отправить" else "Вместе ($count)")
    }
    if (count > 1) {
        SecondaryButton({ send(false) }, Modifier.weight(1f), enabled, contentPadding = padding) {
            FittingText("По отдельности")
        }
    }
}

/** Одна строка, которая при крупном системном шрифте уменьшается, но не обрезается. */
@Composable
private fun FittingText(text: String) =
    Text(text, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(10.sp, 17.sp))

@Composable
private fun ShutterRow(
    flash: Int,
    onFlash: () -> Unit,
    shutterEnabled: Boolean,
    onShutter: () -> Unit,
    canSwitch: Boolean,
    onSwitch: () -> Unit,
) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 12.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
) {
    val (icon, label) = when (flash) {
        ImageCapture.FLASH_MODE_ON -> R.drawable.ic_flash_on to "Вспышка"
        ImageCapture.FLASH_MODE_OFF -> R.drawable.ic_flash_off to "Без вспышки"
        else -> R.drawable.ic_flash_auto to "Авто"
    }
    SideButton(icon, label, onFlash)

    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    Box(
        Modifier.size(80.dp)
            .border(4.dp, Color.White, CircleShape)
            .padding(8.dp)
            .scale(if (pressed) 0.88f else 1f)
            .background(if (shutterEnabled) Color.White else Color.Gray, CircleShape)
            .clickable(press, indication = null, enabled = shutterEnabled, role = Role.Button, onClick = onShutter)
            .semantics { contentDescription = "Снять фото" },
    )

    if (canSwitch) SideButton(R.drawable.ic_switch_camera, "Камера", onSwitch) else Spacer(Modifier.size(88.dp))
}

@Composable
private fun SideButton(icon: Int, label: String, onClick: () -> Unit) = Column(
    Modifier.widthIn(min = 88.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)
        .padding(vertical = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Icon(painterResource(icon), null, Modifier.size(28.dp), tint = Color.White)
    Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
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
        Modifier.padding(bottom = 8.dp).background(Panel, CircleShape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (step in steps) {
            val selected = step == current
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .background(if (selected) Color.White else Color.Transparent)
                    .clickable { controller.setZoomRatio(step) },
                Alignment.Center,
            ) {
                Text(
                    zoomText(if (selected) range.zoomRatio else step),
                    color = if (selected) Color.Black else Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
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
private fun FocusRing(controller: CameraController) {
    val focus by controller.tapToFocusInfoState.observe()
    val point = focus?.tapPoint ?: return
    var visible by remember(point) { mutableStateOf(true) }
    LaunchedEffect(point) {
        delay(1200)
        visible = false
    }
    if (!visible) return
    val (x, y) = with(LocalDensity.current) { point.x.toDp() to point.y.toDp() }
    Box(Modifier.offset(x - 32.dp, y - 32.dp).size(64.dp).border(2.dp, Yellow, CircleShape))
}

@Composable
private fun NoteDialog(note: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(note, TextRange(note.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Заметка к снимкам") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.text.length <= NOTE_MAX) text = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text("Например: участок 12, ряд 3") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onDone(text.text) }),
            )
        },
        confirmButton = { TextButton(onClick = { onDone(text.text) }) { Text("Готово") } },
        dismissButton = { if (note.isNotBlank()) TextButton(onClick = { onDone("") }) { Text("Убрать") } },
    )
}

@Composable
private fun PhotoDialog(vm: MainViewModel, shot: Shot, onDelete: () -> Unit, onClose: () -> Unit) =
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
            LocalPhoto(
                vm.fileOf(shot),
                maxSide = 1600,
                description = "Снимок",
                modifier = Modifier.fillMaxWidth().weight(1f),
                scale = ContentScale.Fit,
            )
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val size = Modifier.weight(1f).heightIn(min = 52.dp)
                SecondaryButton(onDelete, size, color = Bad) { Text("Удалить") }
                Button(onClose, size) { Text("Оставить") }
            }
        }
    }

@Composable
private fun OldDraftDialog(count: Int, send: (together: Boolean) -> Unit, onKeep: () -> Unit) = AlertDialog(
    onDismissRequest = onKeep,
    title = { Text("Остались снимки с прошлого раза") },
    text = { Text("Ещё не в группе: ${shotsText(count)}. Лучше отправить сейчас, чтобы не смешать с новыми.") },
    confirmButton = {
        Column(horizontalAlignment = Alignment.End) {
            TextButton(onClick = { send(true) }) { Text(if (count == 1) "Отправить" else "Отправить вместе") }
            if (count > 1) TextButton(onClick = { send(false) }) { Text("Отправить по отдельности") }
            TextButton(onClick = onKeep) { Text("Оставить и снимать дальше") }
        }
    },
)

@Composable
private fun NoCameraAccess(ask: () -> Unit) {
    val activity = LocalActivity.current
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Чтобы снимать, приложению нужен доступ к камере.",
            color = Color.White,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleLarge,
        )
        Button(
            onClick = { if (activity != null) askOrOpenSettings(activity, ask) },
            modifier = Modifier.heightIn(min = 52.dp),
        ) { Text("Разрешить", fontSize = 17.sp) }
    }
}

/** После отказа Android больше не показывает вопрос, остаётся открыть настройки приложения. */
private fun askOrOpenSettings(activity: Activity, ask: () -> Unit) {
    if (ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)) {
        ask()
    } else {
        val app = Uri.fromParts("package", activity.packageName, null)
        activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
    }
}

private fun Context.has(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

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
