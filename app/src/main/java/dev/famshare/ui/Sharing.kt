package dev.famshare.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.famshare.app
import dev.famshare.core.normalizeSender
import dev.famshare.data.Rule
import dev.famshare.data.State
import dev.famshare.sms.SendWorker

private fun State.names(ids: Set<String>) =
    if (ids.isEmpty()) "everyone" else ids.joinToString { nameOf(it) }

@Composable
fun SharingScreen(state: State, onEdit: (String?) -> Unit) {
    val store = LocalContext.current.app.store
    Page(
        title = "Sharing",
        subtitle = "What this phone sends to family",
        actions = { BigButton("Add sender", { onEdit(null) }, Icons.Outlined.Add) },
    ) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Surface).padding(16.dp),
            Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Sharing is ${if (state.sharing) "on" else "off"}", fontWeight = FontWeight.Bold)
                Text("Turn off to stop all forwarding", color = Muted)
            }
            Switch(
                state.sharing, { on -> store.update { it.copy(sharing = on) } },
                colors = SwitchDefaults.colors(checkedThumbColor = Signal, checkedTrackColor = Ink),
            )
        }
        state.rules.forEach { rule ->
            Column(Modifier.fillMaxWidth().clickable { onEdit(rule.sender) }.padding(vertical = 14.dp)) {
                Text(rule.sender, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                Text("To ${state.names(rule.recipients)}", color = Muted)
            }
            HorizontalDivider(color = Surface)
        }
        if (state.sent.isNotEmpty()) Text("Sent from this phone", Modifier.padding(top = 24.dp), color = Muted)
        state.sent.take(20).forEach {
            Text(
                "${it.sender} to ${it.recipients.joinToString { id -> state.nameOf(id) }} · " +
                    ago(it.at),
                Modifier.padding(vertical = 6.dp),
            )
        }
    }
}

/** Ticking everyone and ticking nobody both mean "whoever is in the family". */
@Composable
private fun People(state: State, chosen: Set<String>, onChange: (Set<String>) -> Unit) {
    Text("Who gets it", Modifier.padding(top = 20.dp), color = Muted)
    state.others.forEach { member ->
        val checked = chosen.isEmpty() || member.id in chosen
        fun toggle() {
            val all = state.others.map { it.id }.toSet()
            val current = if (chosen.isEmpty()) all else chosen
            val next = if (member.id in current) current - member.id else current + member.id
            if (next.isNotEmpty()) onChange(if (next == all) emptySet() else next)
        }
        Row(
            Modifier.fillMaxWidth().clickable(onClick = ::toggle).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked, { toggle() })
            Text(member.name)
        }
    }
}

@Composable
fun SenderScreen(state: State, existing: String?, done: () -> Unit) {
    val store = LocalContext.current.app.store
    var sender by rememberSaveable { mutableStateOf(existing.orEmpty()) }
    var chosen by remember { mutableStateOf(state.rules.firstOrNull { it.sender == existing }?.recipients.orEmpty()) }

    fun save(rule: Rule?) {
        store.update { s -> s.copy(rules = s.rules.filter { it.sender != existing && it.sender != rule?.sender } + listOfNotNull(rule)) }
        done()
    }

    Page(
        title = if (existing == null) "Add sender" else "Edit sender",
        subtitle = "Only messages from this exact sender are forwarded",
        actions = {
            BigButton("Save", { save(Rule(normalizeSender(sender), chosen)) }, enabled = normalizeSender(sender).isNotEmpty())
            if (existing != null) BigButton("Stop forwarding this sender", { save(null) }, container = Surface, content = Stop)
        },
    ) {
        OutlinedTextField(
            sender, { sender = it.take(30) }, Modifier.fillMaxWidth(),
            label = { Text("Sender, as your SMS app shows it") },
            placeholder = { Text("VM-HDFCBK-T or a number") }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
        )
        People(state, chosen) { chosen = it }
    }
}

@Composable
fun NoteScreen(state: State, done: () -> Unit) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    Page(
        title = "Send a note",
        subtitle = "Encrypted, kept for up to 7 days until it arrives",
        actions = {
            BigButton(
                "Send", { SendWorker.send(context, "note", "note", null, text.trim(), chosen); done() },
                enabled = text.isNotBlank(),
            )
        },
    ) {
        OutlinedTextField(text, { text = it.take(500) }, Modifier.fillMaxWidth(), label = { Text("Note") }, minLines = 4)
        People(state, chosen) { chosen = it }
    }
}
