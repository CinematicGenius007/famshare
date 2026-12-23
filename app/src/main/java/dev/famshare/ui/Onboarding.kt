package dev.famshare.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dev.famshare.BuildConfig
import dev.famshare.app
import dev.famshare.core.pairingWords
import dev.famshare.data.State
import dev.famshare.data.Status
import dev.famshare.relay.isRelayUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun Onboarding(state: State, actions: Actions) {
    if (state.status == Status.PENDING) return Waiting(state, actions)

    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(Build.MODEL.take(40)) }
    var relayUrl by rememberSaveable { mutableStateOf(BuildConfig.RELAY_URL) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val family = context.app.family

    fun submit(block: () -> Unit) {
        busy = true
        actions.run({ try { block() } finally { busy = false } })
    }

    fun scan() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { code -> code.rawValue?.let { submit { family.join(it, name.trim()) } } }
            .addOnFailureListener { actions.run({ throw it }) }
    }

    BackHandler(creating) { creating = false }
    Page(
        title = if (creating) "Start a new family" else "Codes, shared at home.",
        subtitle = if (state.status == Status.REMOVED) {
            "This phone is not in a family any more."
        } else {
            "Only phones you add in person can read them."
        },
        actions = {
            val ready = !busy && name.isNotBlank()
            if (creating) {
                BigButton(
                    "Create family", { submit { family.create(relayUrl.trim(), name.trim()) } },
                    enabled = ready && isRelayUrl(relayUrl),
                )
                BigButton("Back", { creating = false }, container = Surface)
            } else {
                BigButton("Scan a family code", ::scan, Icons.Outlined.QrCodeScanner, enabled = ready)
                BigButton("Start a new family", { creating = true }, container = Surface)
            }
        },
    ) {
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            name, { name = it.take(40) }, Modifier.fillMaxWidth(),
            label = { Text("Name for this phone") }, singleLine = true,
        )
        if (creating) {
            OutlinedTextField(
                relayUrl, { relayUrl = it }, Modifier.fillMaxWidth().padding(top = 12.dp),
                label = { Text("Your relay address") }, placeholder = { Text("https://…") }, singleLine = true,
            )
        }
    }
}

@Composable
private fun Waiting(state: State, actions: Actions) {
    val app = LocalContext.current.app
    val inviter = state.inviter ?: return
    val words = remember(inviter) {
        pairingWords(inviter.signKey, inviter.encKey, app.keys.signKey, app.keys.encKey)
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3000)
            withContext(Dispatchers.IO) { runCatching { app.family.checkApproval() } }
        }
    }
    Page(
        title = "Check the words",
        subtitle = "${inviter.name}'s phone must show the same three.",
        actions = { BigButton("Cancel", { actions.run({ app.store.update { State() } }) }, container = Surface) },
    ) {
        Text(words, Modifier.padding(vertical = 32.dp), fontSize = 30.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraBold)
        Text("Waiting for ${inviter.name} to confirm…", color = Muted)
    }
}
