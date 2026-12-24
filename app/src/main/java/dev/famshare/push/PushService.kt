package dev.famshare.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dev.famshare.app
import dev.famshare.data.Journal
import dev.famshare.sms.SyncWorker
import org.json.JSONObject

/** Runs on a background thread, so blocking calls are fine here. */
class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        runCatching { app.family.setPushToken(token) }.onFailure { Journal.error("new push token", it) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        // A priority lower than the original means Android is throttling this app.
        Journal.info("push received: ${data["type"]}, priority ${message.priority} of ${message.originalPriority}")
        runCatching {
            when {
                data["type"] == "join" -> Notifications.joinRequest(this)
                data["type"] == "message" && "ciphertext" in data -> app.family.receive(JSONObject(data as Map<*, *>))
                else -> app.family.sync()
            }
        }.onFailure {
            Journal.error("push handling", it)
            SyncWorker.now(this)
        }
    }

    override fun onDeletedMessages() {
        Journal.info("pushes were dropped by Firebase, syncing")
        SyncWorker.now(this)
    }
}
