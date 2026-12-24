package dev.famshare.ui

import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.famshare.App
import dev.famshare.app
import dev.famshare.data.Journal
import dev.famshare.data.Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setContent { FamshareTheme { Root() } }
    }

    override fun onResume() {
        super.onResume()
        app.registerPush()
        Thread { runCatching { app.family.sync() }.onFailure { Journal.error("sync", it) } }.start()
    }
}

/** Runs relay calls off the main thread and reports failures as a toast. */
class Actions(private val app: App, private val scope: CoroutineScope) {
    fun run(block: () -> Unit, done: () -> Unit = {}) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { block() } }
                .onSuccess { done() }
                .onFailure { Journal.error("action", it) }
                .onFailure { Toast.makeText(app, it.message ?: "Something went wrong", Toast.LENGTH_LONG).show() }
        }
    }
}

enum class Tab { INBOX, SHARING, FAMILY }

/** A screen opened on top of a tab. */
sealed interface Over {
    data object Note : Over
    data object Invite : Over
    data object Log : Over
    data class Sender(val sender: String?) : Over
}

@Composable
private fun Root() {
    val app = LocalContext.current.app
    val state by app.store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val actions = remember { Actions(app, scope) }
    var tab by remember { mutableStateOf(Tab.INBOX) }
    var over by remember { mutableStateOf<Over?>(null) }
    BackHandler(over != null) { over = null }

    val active = state.status == Status.ACTIVE
    LaunchedEffect(active) { if (active) app.registerPush() }
    Scaffold(
        bottomBar = {
            if (active && over == null) {
                NavigationBar {
                    listOf(
                        Triple(Tab.INBOX, Icons.Outlined.Inbox, "Inbox"),
                        Triple(Tab.SHARING, Icons.AutoMirrored.Outlined.Send, "Sharing"),
                        Triple(Tab.FAMILY, Icons.Outlined.Group, "Family"),
                    ).forEach { (item, icon, label) ->
                        NavigationBarItem(tab == item, { tab = item }, { Icon(icon, null) }, label = { Text(label) })
                    }
                }
            }
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).imePadding()) {
            val close = { over = null }
            when {
                !active -> Onboarding(state, actions)
                over is Over.Note -> NoteScreen(state, close)
                over is Over.Invite -> InviteScreen(actions, close)
                over is Over.Log -> LogScreen(close)
                over is Over.Sender -> SenderScreen(state, (over as Over.Sender).sender, close)
                tab == Tab.INBOX -> InboxScreen(state) { over = Over.Note }
                tab == Tab.SHARING -> SharingScreen(state) { over = Over.Sender(it) }
                else -> FamilyScreen(state, actions, onInvite = { over = Over.Invite }, onLog = { over = Over.Log })
            }
        }
    }
}
