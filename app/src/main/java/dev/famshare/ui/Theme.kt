package dev.famshare.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.annotation.DrawableRes
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF111111)
val Muted = Color(0xFF55554F)
val Surface = Color(0xFFF2F2F0)
val Signal = Color(0xFFFFD100)
/** A pale [Signal], behind what this phone sent. */
val Mine = Color(0xFFFFF0B0)
val Stop = Color(0xFFB3261E)

@Composable
fun FamshareTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(
        primary = Ink,
        onPrimary = Color.White,
        secondaryContainer = Ink,
        onSecondaryContainer = Signal,
        primaryContainer = Signal,
        onPrimaryContainer = Ink,
        background = Color.White,
        onBackground = Ink,
        surface = Color.White,
        onSurface = Ink,
        onSurfaceVariant = Muted,
        surfaceContainer = Surface,
        surfaceContainerHigh = Surface,
        surfaceContainerHighest = Surface,
        error = Stop,
    ),
    content = content,
)

fun phones(count: Int) = if (count == 1) "1 phone" else "$count phones"

fun ago(at: Long, now: Long = System.currentTimeMillis()): String =
    if (now - at < DateUtils.MINUTE_IN_MILLIS) "just now"
    else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()

/** A scrolling page with its actions pinned in thumb reach. */
@Composable
fun Page(
    title: String,
    subtitle: String? = null,
    actions: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text(title, Modifier.padding(top = 20.dp), fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold)
            if (subtitle != null) Text(subtitle, color = Muted)
            Spacer(Modifier.height(16.dp))
            content()
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(10.dp), content = actions)
    }
}

@Composable
fun BigButton(
    label: String,
    onClick: () -> Unit,
    @DrawableRes icon: Int? = null,
    container: Color = Signal,
    content: Color = Ink,
    enabled: Boolean = true,
) {
    Button(
        onClick,
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}
