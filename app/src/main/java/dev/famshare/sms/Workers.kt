package dev.famshare.sms

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.famshare.R
import dev.famshare.app
import dev.famshare.data.Journal
import dev.famshare.push.Notifications
import dev.famshare.relay.Family
import dev.famshare.relay.RelayException
import java.io.IOException
import java.util.concurrent.TimeUnit

private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

class SendWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val kind = inputData.getString("kind") ?: return Result.failure()
        val sentAt = inputData.getLong("at", 0)
        // A code is useless after ten minutes, so stop trying.
        if (kind == "otp" && System.currentTimeMillis() - sentAt > 10 * 60_000) {
            Journal.info("gave up on a code older than ten minutes")
            return giveUp()
        }
        return try {
            applicationContext.app.family.send(
                kind,
                inputData.getString("sender").orEmpty(),
                inputData.getString("code"),
                inputData.getString("text").orEmpty(),
                inputData.getStringArray("to").orEmpty().toSet(),
                sentAt,
            )
            Result.success()
        } catch (error: RelayException) {
            Journal.error("sending a $kind", error)
            if (error.status >= 500) Result.retry() else giveUp()
        } catch (error: IOException) {
            Journal.error("sending a $kind", error)
            Result.retry()
        }
    }

    private fun giveUp(): Result {
        val text = inputData.getString("text").orEmpty()
        applicationContext.app.family.giveUp(text, inputData.getLong("at", 0))
        return Result.failure()
    }

    // Android 11 and older run expedited work as a foreground service.
    override fun getForegroundInfo() = ForegroundInfo(
        2,
        NotificationCompat.Builder(applicationContext, Notifications.BACKGROUND)
            .setSmallIcon(R.drawable.ic_mark)
            .setContentTitle("Sending to family")
            .build(),
    )

    companion object {
        fun send(context: Context, kind: String, sender: String, code: String?, text: String, to: Set<String>) {
            val short = text.take(Family.MAX_TEXT)
            val at = System.currentTimeMillis()
            context.app.family.queue(kind, sender, code, short, to, at)
            val data = workDataOf(
                "kind" to kind,
                "sender" to sender,
                "code" to code,
                "text" to short,
                "to" to to.toTypedArray(),
                "at" to at,
            )
            val request = OneTimeWorkRequestBuilder<SendWorker>()
                .setInputData(data)
                .setConstraints(online)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}

/** The fallback when a push is missed. */
class SyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result =
        runCatching { applicationContext.app.family.sync() }
            .onFailure { Journal.error("background sync", it) }
            .fold({ Result.success() }, { Result.failure() })

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun now(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online).build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
