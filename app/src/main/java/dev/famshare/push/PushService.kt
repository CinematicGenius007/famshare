package dev.famshare.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dev.famshare.app
import dev.famshare.sms.SyncWorker
import org.json.JSONObject

/** Runs on a background thread, so blocking calls are fine here. */
class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        runCatching { app.family.setPushToken(token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        runCatching {
            when {
                data["type"] == "join" -> Notifications.joinRequest(this)
                data["type"] == "message" && "ciphertext" in data -> app.family.receive(JSONObject(data as Map<*, *>))
                else -> app.family.sync()
            }
        }.onFailure { SyncWorker.now(this) }
    }
}
