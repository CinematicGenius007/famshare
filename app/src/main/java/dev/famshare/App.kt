package dev.famshare

import android.app.Application
import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import dev.famshare.crypto.Keys
import dev.famshare.data.Store
import dev.famshare.push.Notifications
import dev.famshare.relay.Family
import dev.famshare.sms.SyncWorker

class App : Application() {
    val store by lazy { Store(this) }
    val keys by lazy { Keys(this) }
    val family by lazy { Family(store, keys) { Notifications.received(this, store.value, it) } }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        SyncWorker.schedule(this)
    }

    /** Tells the relay where to push. Does nothing in a build without Firebase. */
    fun registerPush() {
        if (FirebaseApp.getApps(this).isEmpty()) return
        FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
            Thread { runCatching { family.setPushToken(token) } }.start()
        }
    }
}

val Context.app get() = applicationContext as App
