package dev.famshare.ui

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.famshare.R
import dev.famshare.app
import dev.famshare.data.Delivery
import dev.famshare.data.Message
import dev.famshare.data.State
import dev.famshare.data.isEveryone
import dev.famshare.data.messages
import dev.famshare.data.title
import dev.famshare.push.Notifications
import dev.famshare.push.copyCode
import dev.famshare.sms.SendWorker
import java.util.Date

/** One chat, or every forwarded code when [peers] is null. */
@Composable
fun ThreadScreen(state: State, peers: Set<String>?, back: () -> Unit) {
    val context = LocalContext.current
    val now = now()
    val canShow = Notifications.canShowCodes(context)
    // Newest first, because the list is laid out from the bottom.
    val messages = state.messages().filter { if (peers == null) it.kind == "otp" else it.peers == peers }
    val list = rememberLazyListState()
    LaunchedEffect(messages.firstOrNull()?.id) { list.animateScrollToItem(0) }
    MarkRead(state, messages)

    Column(Modifier.fillMaxSize()) {
        Header(state, peers, back)
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            state = list,
            reverseLayout = true,
        ) {
            items(messages.size, key = { messages[it].let { m -> "${m.mine}-${m.id}" } }) { index ->
                val message = messages[index]
                val older = messages.getOrNull(index + 1)
                val newDay = older == null || day(older.at, now) != day(message.at, now)
                // A name and face once for a run of messages from the same phone.
                val first = newDay || older?.from != message.from
                Column(Modifier.animateItem()) {
                    if (newDay) {
                        Text(
                            day(message.at, now), Modifier.align(Alignment.CenterHorizontally).padding(vertical = 10.dp),
                            color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.height(if (first) 10.dp else 3.dp))
                    Bubble(state, message, showFace = peers == null || peers.size > 1, first, canShow, now)
                }
            }
        }
        if (peers == null) Spacer(Modifier.height(12.dp)) else Composer(state, peers)
    }
}

/** Only while the screen is in front of the owner. */
@Composable
private fun MarkRead(state: State, messages: List<Message>) {
    val store = LocalContext.current.app.store
    val seen = messages.filter { !it.mine && it.id in state.unread }.map { it.id }.toSet()
    LifecycleResumeEffect(seen) {
        if (seen.isNotEmpty()) store.update { it.copy(unread = it.unread - seen) }
        onPauseOrDispose {}
    }
}

@Composable
private fun Header(state: State, peers: Set<String>?, back: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        IconButton(back) { Icon(painterResource(R.drawable.ic_arrow_left), "Back", Modifier.size(24.dp)) }
        if (peers == null) Avatar("#", Signal, 40, RoundedCornerShape(14.dp)) else ChatAvatar(state, peers, 40)
        Column {
            Text(
                if (peers == null) "Codes" else state.title(peers), fontSize = 20.sp, lineHeight = 24.sp,
                fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (peers != null && state.isEveryone(peers)) {
                Text(
                    peers.map { state.nameOf(it) }.sorted().joinToString(), color = Muted, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    HorizontalDivider(color = Surface)
}

private fun day(at: Long, now: Long) = when {
    DateUtils.isToday(at) -> "Today"
    DateUtils.isToday(at + DateUtils.DAY_IN_MILLIS) -> "Yesterday"
    else -> DateUtils.getRelativeTimeSpanString(at, now, DateUtils.DAY_IN_MILLIS).toString()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Bubble(state: State, message: Message, showFace: Boolean, first: Boolean, canShow: Boolean, now: Long) {
    val context = LocalContext.current
    val mine = message.mine
    val otp = message.kind == "otp"
    val code = message.code.takeIf { otp && canShow }
    val time = DateFormat.getTimeFormat(context).format(Date(message.at))
    val label = if (!otp) null else listOfNotNull(
        "Code from ${message.sender}",
        "expired".takeIf { now - message.at >= OTP_LIFE },
    ).joinToString(" · ")
    val body = when {
        !otp -> message.text.ifEmpty { "Note" }
        !canShow -> "Code hidden"
        message.code == null -> message.text
        else -> null
    }
    // The corner nearest its owner is squared off on the first of a run.
    val corner = if (first) 4.dp else 18.dp
    val shape = RoundedCornerShape(
        topStart = if (mine) 18.dp else corner,
        topEnd = if (mine) corner else 18.dp,
        bottomEnd = 18.dp,
        bottomStart = 18.dp,
    )

    Row(Modifier.fillMaxWidth(), if (mine) Arrangement.End else Arrangement.Start) {
        if (!mine && showFace) {
            Box(Modifier.width(40.dp)) {
                if (first) Avatar(state.nameOf(message.from).take(1).uppercase(), size = 32, shape = CircleShape)
            }
        }
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            if (!mine && showFace && first) {
                Text(
                    state.nameOf(message.from), Modifier.padding(start = 4.dp, bottom = 4.dp),
                    fontSize = 13.sp, fontWeight = FontWeight.Bold,
                )
            }
            Column(
                Modifier
                    .widthIn(max = 280.dp)
                    .clip(shape)
                    .background(if (mine) Mine else Surface)
                    .then(if (code != null) Modifier.clickable { copyCode(context, code) } else Modifier)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                label?.let { Text(it, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                // The time sits beside a short message and wraps under a long one.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (code != null) {
                        Text(code, fontSize = 22.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    }
                    if (body != null) Text(body)
                    Row(Modifier.align(Alignment.Bottom), verticalAlignment = Alignment.CenterVertically) {
                        Text(time, color = Muted, fontSize = 11.sp)
                        message.delivery?.let { DeliveryMark(it) }
                    }
                }
            }
            if (message.delivery == Delivery.FAILED) {
                Text("Not sent", color = Stop, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun DeliveryMark(delivery: Delivery) {
    val (icon, label) = when (delivery) {
        Delivery.SENDING -> R.drawable.ic_clock to "Sending"
        Delivery.SENT -> R.drawable.ic_check to "Sent"
        Delivery.FAILED -> R.drawable.ic_warning_circle to "Not sent"
    }
    val tint = if (delivery == Delivery.FAILED) Stop else Muted
    Icon(painterResource(icon), label, Modifier.padding(start = 3.dp).size(13.dp), tint = tint)
}

@Composable
private fun Composer(state: State, peers: Set<String>) {
    val context = LocalContext.current
    var text by rememberSaveable(peers.sorted().joinToString()) { mutableStateOf("") }
    // Never an empty set: to the sender that would mean the whole family.
    val to = peers intersect state.others.map { it.id }.toSet()
    if (to.isEmpty()) {
        Text("This phone was removed from the family.", Modifier.padding(20.dp), color = Muted)
        return
    }
    val ready = text.isNotBlank()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp), Alignment.Bottom,
    ) {
        TextField(
            text, { text = it.take(500) }, Modifier.weight(1f), maxLines = 5,
            placeholder = { Text("Message") },
            shape = RoundedCornerShape(24.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Surface, unfocusedContainerColor = Surface,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        IconButton(
            { SendWorker.send(context, "note", "note", null, text.trim(), to); text = "" },
            Modifier.padding(bottom = 4.dp).size(48.dp).clip(CircleShape).background(if (ready) Signal else Surface),
            enabled = ready,
        ) {
            Icon(
                painterResource(R.drawable.ic_paper_plane_right_fill), "Send",
                Modifier.size(22.dp), tint = if (ready) Ink else Muted,
            )
        }
    }
}
