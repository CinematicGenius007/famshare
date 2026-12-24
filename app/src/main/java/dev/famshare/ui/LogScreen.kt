package dev.famshare.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.famshare.data.Journal

@Composable
fun LogScreen(done: () -> Unit) {
    val context = LocalContext.current
    val lines = remember { Journal.lines() }
    Page(
        title = "Activity log",
        subtitle = "Stays on this phone. No messages or codes are written here.",
        actions = {
            BigButton(
                "Copy log",
                {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("famshare log", lines.joinToString("\n")))
                },
                Icons.Outlined.ContentCopy,
            )
            BigButton("Close", done, container = Surface)
        },
    ) {
        if (lines.isEmpty()) Text("Nothing yet.", color = Muted)
        lines.forEach { Text(it, Modifier.padding(vertical = 3.dp), fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
    }
}
