package com.workcamera.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.workcamera.app.R
import com.workcamera.app.queue.Shot
import kotlinx.coroutines.launch

@Composable
fun CameraScreen(vm: MainViewModel, openQueue: () -> Unit, openSettings: () -> Unit) = CameraTheme {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.has(Manifest.permission.CAMERA)) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    LifecycleResumeEffect(Unit) {
        allowed = context.has(Manifest.permission.CAMERA)
        onPauseOrDispose { }
    }

    DarkStatusIcons(false)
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

    val camera = remember { CameraState(context, vm) }
    DisposableEffect(camera, owner) {
        camera.bind(owner)
        onDispose { camera.unbind() }
    }
    LaunchedEffect(camera.ready, vm.videoMode, vm.quality) {
        if (camera.ready) camera.configure(vm.videoMode, vm.quality)
    }
    LaunchedEffect(vm.flash) { camera.controller.imageCaptureFlashMode = vm.flash }

    val recorded = camera.recorded
    KeepScreenOn(recorded != null)

    val askForSound = rememberLauncherForActivityResult(RequestPermission()) { }
    val setMode = { video: Boolean ->
        if (video != vm.videoMode) {
            vm.switchMode()
            if (video && !context.has(Manifest.permission.RECORD_AUDIO)) {
                askForSound.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val blink = remember { Animatable(0f) }
    val press: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        when {
            recorded != null -> camera.stopRecording()
            vm.videoMode -> camera.startRecording(sound = context.has(Manifest.permission.RECORD_AUDIO))
            else -> {
                camera.shoot()
                scope.launch {
                    blink.snapTo(0.8f)
                    blink.animateTo(0f, tween(220))
                }
            }
        }
    }

    var editingNote by remember { mutableStateOf(false) }
    var viewed by remember { mutableStateOf<Shot?>(null) }
    val send = rememberSender(vm)

    Column(Modifier.fillMaxSize().windowInsetsPadding(cameraInsets)) {
        CameraTopBar(vm, camera, setMode, openSettings)
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f), Alignment.Center) {
            // Видно ровно то, что попадёт в снимок: у фото кадр 3:4, у видео 9:16.
            val shape = if (vm.videoMode) 9f / 16f else 3f / 4f
            Box(Modifier.fillMaxHeight().aspectRatio(shape, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(28.dp))) {
                AndroidView(
                    factory = {
                        PreviewView(it).apply {
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            scaleType = PreviewView.ScaleType.FIT_CENTER
                            controller = camera.controller
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                FocusRing(camera.controller)
                Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = blink.value) })
            }
            if (recorded == null) {
                StatusPill(vm, queue, openQueue, openSettings, Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
            }
        }
    }

    Column(
        Modifier.fillMaxSize().windowInsetsPadding(cameraInsets),
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LensRow(vm, camera)
        // На маленьком экране кнопки ложатся поверх изображения, поэтому под ними затемнение.
        Column(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.18f to Color.Black.copy(alpha = 0.78f)))
                .padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            vm.notice?.let {
                Text(it, Modifier.padding(horizontal = 20.dp), color = tones.bad, style = MaterialTheme.typography.bodyMedium)
            }
            val count = queue.draft.size + pending.size
            if (recorded == null && count > 0) {
                DraftRow(vm, queue.draft, pending.size, onOpen = { viewed = it })
                SendButtons(count, enabled = !vm.finishingDraft, send)
            }
            ShutterRow(
                video = vm.videoMode,
                recording = recorded != null,
                enabled = camera.ready,
                note = queue.note,
                canSwitchCamera = camera.hasFront,
                onNote = { editingNote = true },
                onPress = press,
                onSwitchCamera = camera::switchCamera,
            )
        }
    }

    if (editingNote) {
        NoteDialog(queue.note, onDone = { vm.setNote(it); editingNote = false }, onCancel = { editingNote = false })
    }
    viewed?.let { shot ->
        ShotDialog(vm, shot, onDelete = { vm.deleteShot(shot); viewed = null }, onClose = { viewed = null })
    }
    if (vm.oldDraftFound && queue.draft.isNotEmpty()) {
        OldDraftDialog(queue.draft, send, onKeep = vm::keepOldDraft)
    }
}

/** Без клавиатуры: пока пишут заметку, картинка с камеры не должна прыгать. */
private val cameraInsets: WindowInsets
    @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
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
private fun NoCameraAccess(ask: () -> Unit) {
    val activity = LocalActivity.current
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(cameraInsets).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Badge(R.drawable.ic_photo_camera, Palette.Sky, 96.dp)
        Text(
            "Чтобы снимать, приложению нужен доступ к камере.",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleLarge,
        )
        SkyButton("Разрешить", { if (activity != null) askOrOpenSettings(activity, ask) }, Modifier.fillMaxWidth())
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
