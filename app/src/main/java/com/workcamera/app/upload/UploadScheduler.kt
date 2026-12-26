package com.workcamera.app.upload

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/** Поручает отправку системе: она запустит её при появлении сети, даже после перезагрузки телефона. */
class UploadScheduler(private val context: Context, private val scope: CoroutineScope) {

    private val turn = Mutex()

    /** Отправить всё, что ждёт, как можно скорее. */
    fun kick(): Job = scope.launch { turn.withLock { enqueue() } }

    private fun enqueue() {
        val work = WorkManager.getInstance(context)
        val states = work.getWorkInfosForUniqueWork(NAME).get().map { it.state }
        val policy = when {
            // Сейчас ничего не отправляется: запускаем сразу, не дожидаясь паузы между повторами.
            WorkInfo.State.RUNNING !in states -> ExistingWorkPolicy.REPLACE
            // Следующий проход уже заказан.
            WorkInfo.State.BLOCKED in states -> return
            // Идущую отправку не прерываем, а заказываем ещё один проход после неё.
            else -> ExistingWorkPolicy.APPEND_OR_REPLACE
        }
        val request = OneTimeWorkRequest.Builder(UploadWorker::class.java)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        work.enqueueUniqueWork(NAME, policy, request).result.get()
    }

    private companion object {
        const val NAME = "upload"
    }
}
