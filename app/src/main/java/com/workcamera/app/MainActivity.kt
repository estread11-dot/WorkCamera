package com.workcamera.app

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.workcamera.app.ui.CameraScreen
import com.workcamera.app.ui.MainViewModel
import com.workcamera.app.ui.QueueScreen
import com.workcamera.app.ui.SettingsScreen
import com.workcamera.app.ui.SetupViewModel

private enum class Screen { CAMERA, QUEUE, SETTINGS }

class MainActivity : ComponentActivity() {

    private val main: MainViewModel by viewModels()
    private val setup: SetupViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        setContent {
            var screen by rememberSaveable { mutableStateOf(Screen.CAMERA) }
            val toCamera = { screen = Screen.CAMERA }
            BackHandler(enabled = screen != Screen.CAMERA, onBack = toCamera)
            AnimatedContent(
                targetState = screen,
                transitionSpec = {
                    (fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.97f)) togetherWith fadeOut(tween(120))
                },
                label = "экран",
            ) { shown ->
                when (shown) {
                    Screen.CAMERA -> CameraScreen(
                        vm = main,
                        openQueue = { screen = Screen.QUEUE },
                        openSettings = { screen = Screen.SETTINGS },
                    )
                    Screen.QUEUE -> QueueScreen(main, back = toCamera, openSettings = { screen = Screen.SETTINGS })
                    Screen.SETTINGS -> SettingsScreen(setup, back = toCamera)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        main.onAppOpened()
    }
}
