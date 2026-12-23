package dev.famshare.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.famshare.data.Received
import dev.famshare.data.State
import dev.famshare.push.Notifications
import dev.famshare.push.copyCode
import kotlinx.coroutines.delay

private const val OTP_LIFE = 10 * 60_000L

@Composable
fun InboxScreen(state: State, onNote: () -> Unit) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000)
            now = System.currentTimeMillis()
        }
    }
    val canShow = Notifications.canShowCodes(context)
    val latest = state.inbox.firstOrNull { it.code != null && now - it.at < OTP_LIFE }
    Page(
        title = "Inbox",
        subtitle = "${phones(state.members.size)} · sharing is ${if (state.sharing) "on" else "off"}",
        actions = { BigButton("Send a note", onNote, Icons.Outlined.Edit, enabled = state.others.isNotEmpty()) },
    ) {
        Setup()
        if (!canShow) Text("Codes stay hidden until this phone has a screen lock.", color = Stop)
        if (latest != null && canShow) CodeCard(state, latest, now)
        if (state.inbox.isEmpty()) Text("Nothing yet.", Modifier.padding(vertical = 24.dp), color = Muted)
        state.inbox.filter { it != latest || !canShow }.forEach { item ->
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                val label = if (item.kind == "note") "note" else item.sender
                Text("${state.nameOf(item.from)} · $label", fontWeight = FontWeight.Bold)
                val detail = when {
                    item.kind == "note" -> item.text
                    !canShow -> "Code hidden"
                    now - item.at < OTP_LIFE -> "Code ${item.code ?: "in message: ${item.text}"}"
                    else -> "Code ${item.code.orEmpty()} · expired"
                }
                Text(detail, color = Muted)
                Text(ago(item.at, now), color = Muted, fontSize = 12.sp)
            }
            HorizontalDivider(color = Surface)
        }
    }
}

@Composable
private fun CodeCard(state: State, item: Received, now: Long) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Signal).padding(20.dp),
        Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text("${state.nameOf(item.from)} · ${item.sender}", fontWeight = FontWeight.Bold)
            Text(ago(item.at, now))
        }
        Text(item.code.orEmpty(), fontSize = 46.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        Text(item.text, fontSize = 13.sp)
        BigButton(
            "Copy code", { copyCode(context, item.code.orEmpty()) }, Icons.Outlined.ContentCopy,
            container = Ink, content = Color.White,
        )
    }
    Spacer(Modifier.height(12.dp))
}

/** Permissions still missing. Disappears once everything is granted. */
@SuppressLint("BatteryLife") // Forwarding must work while the phone sleeps.
@Composable
private fun Setup() {
    val context = LocalContext.current
    var checked by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checked++ }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { checked++ }

    fun missing(permission: String) =
        checked >= 0 && context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED

    val steps = buildList<Pair<String, () -> Unit>> {
        if (Build.VERSION.SDK_INT >= 33 && missing(Manifest.permission.POST_NOTIFICATIONS)) {
            add("Allow notifications" to { request.launch(Manifest.permission.POST_NOTIFICATIONS) })
        }
        if (missing(Manifest.permission.RECEIVE_SMS)) {
            add("Allow SMS, to forward codes" to { request.launch(Manifest.permission.RECEIVE_SMS) })
        }
        if (!context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)) {
            add(
                "Allow background activity" to {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${context.packageName}"),
                        ),
                    )
                },
            )
        }
    }
    if (steps.isEmpty()) return
    Column(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(8.dp)) {
        steps.forEach { (label, action) -> BigButton(label, action, container = Surface) }
    }
}
