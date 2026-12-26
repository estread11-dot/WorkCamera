package com.workcamera.app.upload

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.workcamera.app.MainActivity
import com.workcamera.app.R
import com.workcamera.app.queue.Problem
import com.workcamera.app.queue.QueueData
import com.workcamera.app.queue.shotCount
import com.workcamera.app.queue.shotsText
import com.workcamera.app.ui.text

class Notifier(private val context: Context) {

    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(PROGRESS, "Ход отправки", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(PROBLEMS, "Ошибки отправки", NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    fun progress(left: Int, percent: Int): Notification = builder(PROGRESS)
        .setContentTitle("Отправляю в Telegram")
        .setContentText("Осталось: ${shotsText(left)}")
        .setProgress(100, percent, percent == 0)
        .setOngoing(true)
        .build()

    /** Сообщает о сбое, который сам не пройдёт. Плохая связь сюда не относится. */
    fun reportProblems(queue: QueueData) {
        val problem = queue.problem?.takeIf { it != Problem.NOT_CONFIGURED }
        val text = when {
            problem != null -> problem.text
            queue.failed.isNotEmpty() -> "Telegram не принял: ${shotsText(queue.failed.shotCount())}. Откройте приложение, чтобы повторить или удалить."
            else -> return manager.cancel(PROBLEM_ID)
        }
        val notification = builder(PROBLEMS)
            .setContentTitle("Снимки не отправлены")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        manager.notify(PROBLEM_ID, notification)
    }

    private fun builder(channel: String): Notification.Builder {
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
    }

    companion object {
        const val PROGRESS_ID = 1
        private const val PROBLEM_ID = 2
        private const val PROGRESS = "progress"
        private const val PROBLEMS = "problems"
    }
}
