package dev.famshare.push

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.core.app.NotificationCompat
import dev.famshare.R
import dev.famshare.data.Received
import dev.famshare.data.State
import dev.famshare.ui.MainActivity

object Notifications {
    private const val MESSAGES = "messages"
    const val BACKGROUND = "background"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(MESSAGES, "Codes and notes", NotificationManager.IMPORTANCE_HIGH),
        )
        manager.createNotificationChannel(
            NotificationChannel(BACKGROUND, "Sending", NotificationManager.IMPORTANCE_MIN),
        )
    }

    /** Codes are only shown on a phone that has a screen lock. */
    fun canShowCodes(context: Context) = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    fun received(context: Context, state: State, item: Received) {
        val from = state.nameOf(item.from)
        val code = item.code.takeIf { canShowCodes(context) }
        val title = when {
            item.kind == "note" -> "$from sent a note"
            code != null -> "$code · $from · ${item.sender}"
            else -> "Code from $from · ${item.sender}"
        }
        val text = if (canShowCodes(context)) item.text else "Set a screen lock to see codes"
        val builder = builder(context, title, text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        if (code != null) {
            val copy = PendingIntent.getBroadcast(
                context, item.uid.hashCode(),
                Intent(context, CopyReceiver::class.java).setAction(item.uid).putExtra("code", code),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, "Copy code", copy)
        }
        if (item.kind == "otp") builder.setTimeoutAfter(10 * 60_000)
        post(context, item.uid.hashCode(), builder)
    }

    fun joinRequest(context: Context) =
        post(context, 1, builder(context, "A phone wants to join", "Open famshare and compare the words"))

    private fun builder(context: Context, title: String, text: String): NotificationCompat.Builder {
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, MESSAGES)
            .setSmallIcon(R.drawable.ic_mark)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
    }

    private fun post(context: Context, id: Int, builder: NotificationCompat.Builder) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.areNotificationsEnabled()) manager.notify(id, builder.build())
    }
}

fun copyCode(context: Context, code: String) {
    val clip = ClipData.newPlainText("code", code)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

class CopyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        copyCode(context, intent.getStringExtra("code") ?: return)
    }
}
