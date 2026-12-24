package dev.famshare.ui

import android.app.Activity
import android.graphics.Bitmap
import android.widget.Toast
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import dev.famshare.app
import dev.famshare.core.pairingWords
import dev.famshare.data.State
import dev.famshare.relay.Join
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun FamilyScreen(state: State, actions: Actions, onInvite: () -> Unit, onLog: () -> Unit) {
    val family = LocalContext.current.app.family
    var removing by remember { mutableStateOf<String?>(null) }
    Page(
        title = "Family",
        subtitle = "${phones(state.members.size)}, end-to-end encrypted",
        actions = {
            BigButton("Add a phone", onInvite, Icons.Outlined.QrCode2)
            BigButton("Activity log", onLog, container = Surface)
        },
    ) {
        state.members.forEach { member ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(member.name, fontWeight = FontWeight.Bold)
                    Text(
                        if (member.id == state.deviceId) {
                            "This phone"
                        } else {
                            "Seen ${ago(member.seenAt)}"
                        },
                        color = Muted,
                    )
                }
                if (member.id != state.deviceId) {
                    TextButton({ removing = member.id }) { Text("Remove", color = Stop) }
                }
            }
            HorizontalDivider(color = Surface)
        }
    }
    removing?.let { id ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${state.nameOf(id)}?") },
            text = { Text("It stops receiving anything new. Adding it again needs a new code, in person.") },
            confirmButton = {
                TextButton({ removing = null; actions.run({ family.remove(id) }) }) { Text("Remove", color = Stop) }
            },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
        )
    }
}

private fun qrCode(text: String): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
    val pixels = IntArray(matrix.width * matrix.height) {
        if (matrix[it % matrix.width, it / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}

@Composable
fun InviteScreen(actions: Actions, done: () -> Unit) {
    val app = LocalContext.current.app
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var join by remember { mutableStateOf<Join?>(null) }

    // A pairing code is as good as a key, so keep it out of screenshots and screen sharing.
    val window = (LocalContext.current as? Activity)?.window
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    LaunchedEffect(Unit) {
        var madeAt = 0L
        // A request may already be waiting, if a notification brought the owner here.
        while (join == null) {
            join = withContext(Dispatchers.IO) { runCatching { app.family.joins().firstOrNull() }.getOrNull() }
            // Replace the code shortly before the relay expires it.
            if (join == null && System.currentTimeMillis() - madeAt > 4 * 60_000) {
                withContext(Dispatchers.IO) { runCatching { qrCode(app.family.invite()) } }
                    .onSuccess { qr = it; madeAt = System.currentTimeMillis() }
                    .onFailure {
                        Toast.makeText(app, it.message, Toast.LENGTH_LONG).show()
                        done()
                    }
            }
            delay(3000)
        }
    }

    val request = join ?: return Page(
        title = "Add a phone",
        subtitle = "On the new phone, open famshare and scan this. Each code works once.",
        actions = { BigButton("Close", done, container = Surface) },
    ) {
        qr?.let {
            Image(it.asImageBitmap(), "Pairing QR code", Modifier.fillMaxWidth().aspectRatio(1f), filterQuality = FilterQuality.None)
        } ?: Text("Making a code…", color = Muted)
    }

    val words = remember(request) {
        pairingWords(app.keys.signKey, app.keys.encKey, request.member.signKey, request.member.encKey)
    }
    var name by remember(request) { mutableStateOf(request.member.name) }
    Page(
        title = "Same words?",
        subtitle = "Look at the new phone. Confirm only if it shows exactly these.",
        actions = {
            BigButton("They match, add it", { actions.run({ app.family.approve(request, name.trim()) }, done) }, enabled = name.isNotBlank())
            BigButton("Do not add", { actions.run({ app.family.reject(request) }, done) }, container = Surface, content = Stop)
        },
    ) {
        Text(words, Modifier.padding(vertical = 32.dp), fontSize = 30.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraBold)
        OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Name this phone") }, singleLine = true)
    }
}
