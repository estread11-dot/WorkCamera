package com.workcamera.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.workcamera.app.ui.AppTheme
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
        setContent {
            AppTheme {
                var screen by rememberSaveable { mutableStateOf(Screen.CAMERA) }
                val toCamera = { screen = Screen.CAMERA }
                BackHandler(enabled = screen != Screen.CAMERA, onBack = toCamera)
                when (screen) {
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
