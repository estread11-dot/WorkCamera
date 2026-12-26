package com.workcamera.app.upload

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.workcamera.app.App
import com.workcamera.app.queue.UploadEngine.Outcome
import com.workcamera.app.queue.shotCount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val app = context.applicationContext as App

    override suspend fun doWork(): Result = coroutineScope {
        app.connect()
        val notification = launch { showProgress() }
        val outcome = app.engine.drain()
        if (outcome == Outcome.DONE) app.account.eraseCache()
        notification.cancel()
        app.notifier.reportProblems(app.queue.state.value)
        if (outcome == Outcome.RETRY) Result.retry() else Result.success()
    }

    override suspend fun getForegroundInfo() = ForegroundInfo(
        Notifier.PROGRESS_ID,
        app.notifier.progress(app.queue.state.value.waiting.shotCount(), app.engine.sending.value?.percent ?: 0),
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
    )

    /** Пока видно уведомление, Android не прерывает отправку, даже если приложение закрыли. */
    private suspend fun showProgress() {
        try {
            combine(app.queue.state, app.engine.sending) { queue, sending ->
                queue.waiting.shotCount() to sending?.percent
            }.distinctUntilChanged().conflate().collect { (left, _) ->
                if (left > 0) setForeground(getForegroundInfo())
                // Чаще Android обновлять уведомление не даёт.
                delay(1000)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalStateException) {
            // Из фона Android не даёт показать такое уведомление. Отправка идёт обычным заданием.
        }
    }
}
