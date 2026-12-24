package dev.famshare.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.famshare.R
import dev.famshare.data.Chat
import dev.famshare.data.Message
import dev.famshare.data.State
import dev.famshare.data.chats
import dev.famshare.data.isEveryone
import dev.famshare.data.messages
import dev.famshare.data.title
import dev.famshare.push.Notifications
import dev.famshare.push.copyCode
import java.util.Date
import kotlinx.coroutines.delay

const val OTP_LIFE = 10 * 60_000L

/** The time, refreshed often enough to expire codes on screen. */
@Composable
fun now(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(10_000)
        }
    }
    return now
}

@Composable
fun ChatsScreen(state: State, onChat: (Set<String>) -> Unit, onCodes: () -> Unit, onNew: () -> Unit) {
    val context = LocalContext.current
    val now = now()
    val canShow = Notifications.canShowCodes(context)
    val messages = state.messages()
    val latest = messages.firstOrNull { !it.mine && it.code != null && now - it.at < OTP_LIFE }
    val codes = messages.filter { it.kind == "otp" }
    Page(
        title = "Chats",
        subtitle = "${phones(state.members.size)} · sharing is ${if (state.sharing) "on" else "off"}",
        actions = { BigButton("New chat", onNew, R.drawable.ic_note_pencil, enabled = state.others.isNotEmpty()) },
    ) {
        Setup()
        if (!canShow) Text("Codes stay hidden until this phone has a screen lock.", color = Stop)
        if (latest != null && canShow) CodeCard(state, latest, now)

        // The codes row sits among the chats, by time of the last code.
        val chats = state.chats()
        val codesAt = codes.firstOrNull()?.at
        val above = if (codesAt == null) chats.size else chats.count { (it.latest?.at ?: 0) > codesAt }
        chats.take(above).forEach { ChatRow(state, it, canShow, onChat) }
        if (codesAt != null) {
            ListRow(
                title = "Codes",
                preview = "All forwarded codes, in one place",
                time = stamp(codesAt),
                unread = codes.count { !it.mine && it.id in state.unread },
                onClick = onCodes,
            ) { Avatar("#", Signal, shape = RoundedCornerShape(16.dp)) }
        }
        chats.drop(above).forEach { ChatRow(state, it, canShow, onChat) }
        if (chats.isEmpty() && codesAt == null) {
            Text("Notes and codes you send or receive show up here.", Modifier.padding(vertical = 24.dp), color = Muted)
        }
    }
}

@Composable
private fun ChatRow(state: State, chat: Chat, canShow: Boolean, onChat: (Set<String>) -> Unit) {
    ListRow(
        title = state.title(chat.peers),
        preview = chat.latest?.let { preview(state, chat, it, canShow) } ?: "Say something to everyone",
        time = chat.latest?.let { stamp(it.at) }.orEmpty(),
        unread = chat.unread,
        onClick = { onChat(chat.peers) },
    ) { ChatAvatar(state, chat.peers) }
}

private fun preview(state: State, chat: Chat, message: Message, canShow: Boolean): String {
    val who = when {
        message.mine -> "You: "
        chat.peers.size > 1 -> "${state.nameOf(message.from)}: "
        else -> ""
    }
    return who + when {
        message.kind == "note" -> message.text.ifEmpty { "Note" }
        !canShow -> "Code hidden"
        else -> "Code from ${message.sender}"
    }
}

/** A time today, a day otherwise. */
@Composable
private fun stamp(at: Long): String {
    val context = LocalContext.current
    return when {
        DateUtils.isToday(at) -> DateFormat.getTimeFormat(context).format(Date(at))
        else -> DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)
    }
}

@Composable
private fun ListRow(
    title: String,
    preview: String,
    time: String,
    unread: Int,
    onClick: () -> Unit,
    avatar: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).heightIn(min = 72.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        avatar()
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                preview, color = if (unread > 0) Ink else Muted, fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(time, color = if (unread > 0) Ink else Muted, fontSize = 12.sp)
            if (unread > 0) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(Signal), Alignment.Center) {
                    Text("$unread", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun Avatar(letter: String, color: Color = Surface, size: Int = 48, shape: Shape = CircleShape) {
    Box(Modifier.size(size.dp).clip(shape).background(color), Alignment.Center) {
        Text(letter, fontSize = (size * 0.4f).sp, fontWeight = FontWeight.ExtraBold)
    }
}

/** A letter for a person, a dark circle for everyone, a rounded square for a group. */
@Composable
fun ChatAvatar(state: State, peers: Set<String>, size: Int = 48) {
    val everyone = state.isEveryone(peers)
    if (peers.size == 1) {
        Avatar(state.nameOf(peers.first()).take(1).uppercase(), size = size)
        return
    }
    val shape = if (everyone) CircleShape else RoundedCornerShape((size / 3).dp)
    Box(Modifier.size(size.dp).clip(shape).background(if (everyone) Ink else Surface), Alignment.Center) {
        Icon(
            painterResource(if (everyone) R.drawable.ic_users_three_fill else R.drawable.ic_users),
            null, Modifier.size((size / 2).dp), tint = if (everyone) Signal else Ink,
        )
    }
}

@Composable
private fun CodeCard(state: State, item: Message, now: Long) {
    Column(
        Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Signal).padding(20.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "${state.nameOf(item.from)} · ${item.sender} · ${ago(item.at, now)}",
            fontSize = 13.sp, fontWeight = FontWeight.Bold,
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(item.code.orEmpty(), fontSize = 34.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            CopyButton(item.code.orEmpty())
        }
        Text(item.text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The icon pops into a tick once the code is on the clipboard. */
@Composable
private fun CopyButton(code: String) {
    val context = LocalContext.current
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }
    Box(
        Modifier.width(116.dp).height(48.dp).clip(RoundedCornerShape(12.dp)).background(Ink)
            .clickable {
                copyCode(context, code)
                copied = true
            },
        Alignment.Center,
    ) {
        AnimatedContent(
            copied,
            transitionSpec = {
                (scaleIn(spring(Spring.DampingRatioMediumBouncy), initialScale = 0.4f) + fadeIn()) togetherWith
                    (scaleOut(targetScale = 0.4f) + fadeOut())
            },
            label = "copy",
        ) { done ->
            Row(Modifier.width(116.dp), Arrangement.Center, Alignment.CenterVertically) {
                Icon(
                    painterResource(if (done) R.drawable.ic_check else R.drawable.ic_copy),
                    null, Modifier.size(20.dp), tint = if (done) Signal else Color.White,
                )
                Text(
                    if (done) "Copied" else "Copy", Modifier.padding(start = 8.dp),
                    color = Color.White, fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun NewChatScreen(state: State, onOpen: (Set<String>) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    val all = state.others.map { it.id }.toSet()
    // Someone removed while this screen is open drops out of the choice.
    val picked = chosen intersect all
    val label = when {
        picked.isEmpty() -> "Choose someone"
        picked.size == 1 -> "Open chat · ${state.title(picked)}"
        else -> "Start group · ${state.title(picked)}"
    }
    Page(
        title = "New chat",
        subtitle = "Pick one person, or several for a group",
        actions = { BigButton(label, { onOpen(picked) }, enabled = picked.isNotEmpty()) },
    ) {
        OutlinedTextField(
            search, { search = it }, Modifier.fillMaxWidth().padding(bottom = 8.dp),
            placeholder = { Text("Search family") }, singleLine = true, shape = RoundedCornerShape(24.dp),
            leadingIcon = { Icon(painterResource(R.drawable.ic_magnifying_glass), null, Modifier.size(20.dp)) },
        )
        if (all.size > 1 && search.isBlank()) {
            PickRow("Everyone", picked == all, { chosen = if (picked == all) emptySet() else all }) {
                ChatAvatar(state, all, 40)
            }
        }
        state.others.filter { it.name.contains(search.trim(), ignoreCase = true) }.forEach { member ->
            PickRow(
                member.name, member.id in picked,
                { chosen = if (member.id in picked) picked - member.id else picked + member.id },
            ) { Avatar(member.name.take(1).uppercase(), size = 40) }
        }
    }
}

@Composable
private fun PickRow(name: String, checked: Boolean, onToggle: () -> Unit, avatar: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).heightIn(min = 64.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        avatar()
        Text(name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
        Checkbox(checked, { onToggle() })
    }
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
