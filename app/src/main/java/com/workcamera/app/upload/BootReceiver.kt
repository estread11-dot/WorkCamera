package com.workcamera.app.upload

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.workcamera.app.App

/**
 * Продолжает отправку после перезагрузки. WorkManager делает это и сам, но свой приёмник он
 * включает с задержкой: если телефон выключился сразу после съёмки, очередь осталась бы ждать.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as App
        if (app.queue.state.value.waiting.isEmpty()) return
        val result = goAsync()
        app.uploads.kick().invokeOnCompletion { result.finish() }
    }
}
