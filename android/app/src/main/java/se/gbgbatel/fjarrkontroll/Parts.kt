package se.gbgbatel.fjarrkontroll

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* Byggdelar som alla sidor delar, så att de ser likadana ut. */

val Muted: Color @Composable get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)

@Composable
fun Note(t: String) = Text(t, fontSize = 14.sp, lineHeight = 19.sp, color = Muted)

@Composable
fun Chevron() = Icon(painterResource(R.drawable.bk_chevron), null, Modifier.size(24.dp), tint = Muted)

@Composable
fun IconTile(@DrawableRes icon: Int, bg: Color, size: Dp = 40.dp) = Box(Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(bg), contentAlignment = Alignment.Center) {
    Icon(painterResource(icon), null, Modifier.size(size * 0.56f), tint = Color.White)
}

/** Ruta i samma färg som den riktiga knappen, med numret på. */
@Composable
fun KeyTile(n: String, c: Color) = Box(
    Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(c).border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center
) { Text(n, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (c.luminance() > 0.4f) Color(0xFF1A1A1A) else Color.White) }

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Column {
    Text(title, Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Muted)
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), content = content)
}

@Composable
fun RowLine() = HorizontalDivider(Modifier.padding(start = 68.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))

@Composable
fun MenuRow(lead: @Composable () -> Unit, title: String, sub: String?, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        lead()
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, fontSize = 14.sp, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Chevron()
    }

@Composable
fun NoticeRow(@DrawableRes icon: Int, title: String, sub: String, onClick: () -> Unit) =
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(sub, fontSize = 14.sp)
            }
            Chevron()
        }
    }

@Composable
fun Panel(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

/** En undersida med tillbakapil. Meddelanden som kommer medan sidan är öppen visas under rubriken. */
@Composable
fun SubPage(title: String, key: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val before = remember(key) { RemoteLink.status }
    val scroll = remember(key) { androidx.compose.foundation.ScrollState(0) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onBack).semantics { contentDescription = "Tillbaka" }, contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.bk_back), null, Modifier.size(24.dp))
            }
            Text(title, Modifier.padding(start = 6.dp), fontSize = 23.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (RemoteLink.status != before && key != "remote") Text(RemoteLink.status, Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp), fontSize = 14.sp, color = if (RemoteLink.statusIsError) Bad else Muted)
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** Vad ett tryck gör: tryck på raden för att byta, eller prova direkt. */
@Composable
fun ActionCard(title: String, action: String, canTest: Boolean, onPick: () -> Unit, onTest: () -> Unit) = Panel(title) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onPick).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(action, Modifier.weight(1f), fontSize = 16.sp)
        Text("Ändra", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    }
    OutlinedButton(onClick = onTest, enabled = canTest, modifier = Modifier.fillMaxWidth().height(46.dp)) { Text("Testa") }
}

/** Namn och färg på fjärrens skärm (bara skärmfjärren). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LookCard(b: QuickButton, connected: Boolean, onChange: (QuickButton) -> Unit, onSave: () -> Unit) = Panel("På fjärrens skärm") {
    OutlinedTextField(b.label, { onChange(b.copy(label = cleanLabel(it))) }, label = { Text("Namn") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    SwitchRow("Visa på skärmen", !b.hidden) { show -> onChange(b.copy(mod = if (show) b.mod and MOD_HIDDEN.inv() else b.mod or MOD_HIDDEN)) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PALETTE.forEach { c ->
            val sel = (c and 0xFFFFFF) == (b.color and 0xFFFFFF)
            Box(Modifier.size(42.dp).clip(CircleShape).background(rgb(c)).then(if (sel) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier).clickable { onChange(b.copy(color = c)) })
        }
    }
    Button(onClick = onSave, enabled = connected, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text(if (connected) "Spara på fjärrkontrollen" else "Anslut fjärren för att spara") }
}
