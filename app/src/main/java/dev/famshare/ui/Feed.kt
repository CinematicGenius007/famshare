package dev.famshare.ui

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import java.util.Date

/** One bubble: something this phone received, or something it sent. */
private data class Entry(
    val at: Long,
    val mine: Boolean,
    /** Who and what, left out when the side of the bubble already says it. */
    val label: String?,
    val code: String?,
    val body: String,
    val delivery: Delivery? = null,
)

private fun received(state: State, item: Received, canShow: Boolean, now: Long): Entry {
    // With only one other phone, every received bubble is from it.
    val from = state.nameOf(item.from).takeIf { state.others.size > 1 }
    if (item.kind == "note") return Entry(item.at, false, from, null, item.text)
    val expired = now - item.at >= OTP_LIFE
    return Entry(
        item.at, false,
        label = listOfNotNull(from, item.sender, "expired".takeIf { expired }).joinToString(" · "),
        code = item.code.takeIf { canShow },
        body = when {
            !canShow -> "Code hidden"
            item.code == null -> item.text
            else -> ""
        },
    )
}

private fun sent(state: State, item: Sent, canShow: Boolean): Entry {
    val everyone = item.recipients.toSet() == state.others.map { it.id }.toSet()
    val to = if (everyone) null else "to " + item.recipients.joinToString { state.nameOf(it) }
    val note = item.kind == "note"
    return Entry(
        item.at, true,
        label = listOfNotNull(item.sender.takeUnless { note }, to).joinToString(" ").ifEmpty { null },
        code = item.code.takeIf { canShow && !note },
        body = if (note) item.text.ifEmpty { "Note" } else "",
        delivery = item.delivery,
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
        group.forEach { Bubble(it) }
    }
}

private fun day(at: Long, now: Long) = when {
    DateUtils.isToday(at) -> "Today"
    DateUtils.isToday(at + DateUtils.DAY_IN_MILLIS) -> "Yesterday"
    else -> DateUtils.getRelativeTimeSpanString(at, now, DateUtils.DAY_IN_MILLIS).toString()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Bubble(entry: Entry) {
    val context = LocalContext.current
    val time = DateFormat.getTimeFormat(context).format(Date(entry.at))
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Column(
            Modifier
                .align(if (entry.mine) Alignment.End else Alignment.Start)
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (entry.mine) Mine else Surface)
                .then(if (entry.code != null) Modifier.clickable { copyCode(context, entry.code) } else Modifier)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            entry.label?.let { Text(it, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            // The time sits beside a short message and wraps under a long one.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (entry.code != null) {
                    Text(entry.code, fontSize = 22.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                }
                if (entry.body.isNotEmpty()) Text(entry.body)
                Row(Modifier.align(Alignment.Bottom), verticalAlignment = Alignment.CenterVertically) {
                    Text(time, color = Muted, fontSize = 11.sp)
                    entry.delivery?.let { DeliveryMark(it) }
                }
            }
        }
    }
}

@Composable
private fun DeliveryMark(delivery: Delivery) {
    val (icon, label) = when (delivery) {
        Delivery.SENDING -> Icons.Outlined.Schedule to "Sending"
        Delivery.SENT -> Icons.Outlined.Done to "Sent"
        Delivery.FAILED -> Icons.Outlined.ErrorOutline to "Not sent"
    }
    val tint = if (delivery == Delivery.FAILED) Stop else Muted
    Icon(icon, label, Modifier.padding(start = 3.dp).size(14.dp), tint = tint)
    if (delivery == Delivery.FAILED) Text(" $label", color = tint, fontSize = 11.sp)
}
