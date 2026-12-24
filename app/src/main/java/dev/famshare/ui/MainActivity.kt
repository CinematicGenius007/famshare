package dev.famshare.ui

import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.famshare.App
import dev.famshare.R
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

enum class Tab { CHATS, SHARING, FAMILY }

/** A screen opened on top of a tab. */
sealed interface Over {
    /** Null shows every forwarded code. */
    data class Thread(val peers: Set<String>?) : Over
    data object NewChat : Over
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
    var tab by remember { mutableStateOf(Tab.CHATS) }
    var over by remember { mutableStateOf<Over?>(null) }
    BackHandler(over != null) { over = null }

    val active = state.status == Status.ACTIVE
    LaunchedEffect(active) { if (active) app.registerPush() }
    Scaffold(
        bottomBar = {
            if (active && over == null) {
                NavigationBar {
                    listOf(
                        NavItem(Tab.CHATS, R.drawable.ic_chat_circle, R.drawable.ic_chat_circle_fill, "Chats"),
                        NavItem(Tab.SHARING, R.drawable.ic_paper_plane_tilt, R.drawable.ic_paper_plane_tilt_fill, "Sharing"),
                        NavItem(Tab.FAMILY, R.drawable.ic_users_three, R.drawable.ic_users_three_fill, "Family"),
                    ).forEach { item ->
                        val selected = tab == item.tab
                        NavigationBarItem(
                            selected, { tab = item.tab },
                            { Icon(painterResource(if (selected) item.filled else item.icon), null, Modifier.size(24.dp)) },
                            label = { Text(item.label) },
                        )
                    }
                }
            }
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).imePadding()) {
            val close = { over = null }
            if (!active) {
                Onboarding(state, actions)
            } else {
                // Screens opened from a tab slide in over it.
                AnimatedContent(
                    over,
                    transitionSpec = {
                        val from = if (targetState == null) -1 else 1
                        (slideInHorizontally { from * it / 6 } + fadeIn()) togetherWith fadeOut()
                    },
                    label = "screen",
                ) { shown ->
                    when (shown) {
                        is Over.Thread -> ThreadScreen(state, shown.peers, close)
                        Over.NewChat -> NewChatScreen(state) { over = Over.Thread(it) }
                        Over.Invite -> InviteScreen(actions, close)
                        Over.Log -> LogScreen(close)
                        is Over.Sender -> SenderScreen(state, shown.sender, close)
                        null -> when (tab) {
                            Tab.CHATS -> ChatsScreen(
                                state,
                                onChat = { over = Over.Thread(it) },
                                onCodes = { over = Over.Thread(null) },
                                onNew = { over = Over.NewChat },
                            )
                            Tab.SHARING -> SharingScreen(state) { over = Over.Sender(it) }
                            Tab.FAMILY -> FamilyScreen(state, actions, onInvite = { over = Over.Invite }, onLog = { over = Over.Log })
                        }
                    }
                }
            }
        }
    }
}

private class NavItem(val tab: Tab, val icon: Int, val filled: Int, val label: String)
