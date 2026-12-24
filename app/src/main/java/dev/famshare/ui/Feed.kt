package dev.famshare.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.famshare.data.Delivery
import dev.famshare.data.Received
import dev.famshare.data.Sent
import dev.famshare.data.State
import dev.famshare.push.copyCode

/** One bubble: something this phone received, or something it sent. */
private data class Entry(
    val at: Long,
    val mine: Boolean,
    val who: String,
    val code: String?,
    val body: String,
    val status: String? = null,
    val failed: Boolean = false,
)

private fun received(state: State, item: Received, canShow: Boolean, now: Long): Entry {
    val from = state.nameOf(item.from)
    if (item.kind == "note") return Entry(item.at, false, from, null, item.text)
    val expired = now - item.at >= OTP_LIFE
    return Entry(
        item.at, false, "$from · ${item.sender}",
        code = item.code.takeIf { canShow },
        body = when {
            !canShow -> "Code hidden"
            item.code == null -> item.text
            else -> ""
        },
        status = "expired".takeIf { expired },
    )
}

private fun sent(state: State, item: Sent, canShow: Boolean): Entry {
    val to = if (item.recipients.toSet() == state.others.map { it.id }.toSet() && item.recipients.size > 1) {
        "everyone"
    } else {
        item.recipients.joinToString { state.nameOf(it) }
    }
    val note = item.kind == "note"
    return Entry(
        item.at, true, if (note) "You to $to" else "${item.sender} forwarded to $to",
        code = item.code.takeIf { canShow && !note },
        body = if (note) item.text.ifEmpty { "Note" } else "",
        status = when (item.delivery) {
            Delivery.SENDING -> "sending…"
            Delivery.SENT -> "sent"
            Delivery.FAILED -> "not sent"
        },
        failed = item.delivery == Delivery.FAILED,
    )
}

/** Newest first, grouped by day. [featured] is already shown in the code card. */
@Composable
fun Feed(state: State, featured: Received?, canShow: Boolean, now: Long) {
    val entries = (
        state.inbox.filter { it != featured }.map { received(state, it, canShow, now) } +
            state.sent.map { sent(state, it, canShow) }
        ).sortedByDescending { it.at }
    if (entries.isEmpty() && featured == null) {
        Text("Notes and codes you send or receive show up here.", Modifier.padding(vertical = 24.dp), color = Muted)
    }
    entries.groupBy { day(it.at, now) }.forEach { (day, group) ->
        Text(day, Modifier.padding(top = 12.dp, bottom = 4.dp), color = Muted, fontSize = 13.sp)
        group.forEach { Bubble(it, now) }
    }
}

private fun day(at: Long, now: Long) = when {
    DateUtils.isToday(at) -> "Today"
    DateUtils.isToday(at + DateUtils.DAY_IN_MILLIS) -> "Yesterday"
    else -> DateUtils.getRelativeTimeSpanString(at, now, DateUtils.DAY_IN_MILLIS).toString()
}

@Composable
private fun Bubble(entry: Entry, now: Long) {
    val context = LocalContext.current
    val text = if (entry.mine) Color.White else Ink
    val quiet = if (entry.mine) Color(0xFFC4C4BE) else Muted
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(
            Modifier
                .align(if (entry.mine) Alignment.End else Alignment.Start)
                .widthIn(min = 160.dp, max = 300.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (entry.mine) Ink else Surface)
                .then(if (entry.code != null) Modifier.clickable { copyCode(context, entry.code) } else Modifier)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            Arrangement.spacedBy(2.dp),
        ) {
            Text(entry.who, color = quiet, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            if (entry.code != null) {
                Text(entry.code, color = text, fontSize = 24.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            }
            if (entry.body.isNotEmpty()) Text(entry.body, color = text)
            Text(
                listOfNotNull(ago(entry.at, now), entry.status).joinToString(" · "),
                color = if (entry.failed) Signal else quiet,
                fontSize = 12.sp,
            )
        }
    }
}
