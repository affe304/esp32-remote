package se.gbgbatel.fjarrkontroll

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Litet kort på huvudsidan som öppnar ljudboksbiblioteket. */
@Composable
fun AudiobookEntryCard(open: () -> Unit) {
    val ctx = LocalContext.current
    val n = remember { Audiobook.library(ctx).size }
    Card(Modifier.fillMaxWidth().clickable { open() }, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ljudböcker", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(
                if (n == 0) "Spela ljudböcker som ligger på telefonen eller i en delad Dropbox-mapp." else "$n ${if (n == 1) "bok" else "böcker"} i biblioteket.",
                fontSize = 14.sp
            )
            Button(onClick = open, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Öppna ljudböcker") }
        }
    }
}

@Composable
private fun TransportIcon(kind: String, size: Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        fun tri(x0: Float, x1: Float): Path = Path().apply {
            moveTo(w * x0, h * 0.15f); lineTo(w * x1, h * 0.5f); lineTo(w * x0, h * 0.85f)
            close()
        }
        when (kind) {
            "play" -> drawPath(tri(0.28f, 0.86f), color)
            "pause" -> {
                drawRect(color, Offset(w * 0.22f, h * 0.15f), Size(w * 0.21f, h * 0.7f))
                drawRect(color, Offset(w * 0.57f, h * 0.15f), Size(w * 0.21f, h * 0.7f))
            }
            "next" -> {
                drawPath(tri(0.15f, 0.68f), color)
                drawRect(color, Offset(w * 0.72f, h * 0.15f), Size(w * 0.13f, h * 0.7f))
            }
            "prev" -> {
                drawPath(tri(0.85f, 0.32f), color)
                drawRect(color, Offset(w * 0.15f, h * 0.15f), Size(w * 0.13f, h * 0.7f))
            }
        }
    }
}

@Composable
private fun CoverImage(b: Audiobook.Book, size: Dp) {
    val ctx = LocalContext.current
    val bmp by produceState<android.graphics.Bitmap?>(null, b.id) { value = withContext(Dispatchers.IO) { Audiobook.cover(ctx, b) } }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        val bm = bmp
        if (bm != null) Image(bm.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(b.title.take(1).uppercase(), fontSize = (size.value / 2).sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@Composable
fun AudiobookScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var lib by remember { mutableStateOf(Audiobook.library(ctx)) }
    var openId by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    var dlStatus by remember { mutableStateOf<String?>(null) }
    var linkDlg by remember { mutableStateOf(false) }
    var linkText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { while (true) { delay(500); tick++ } }
    LaunchedEffect(lib.size) {
        if (lib.any { it.durs.size != it.uris.size }) {
            withContext(Dispatchers.IO) { lib.forEach { Audiobook.ensureDurations(ctx, it) } }
            lib = Audiobook.library(ctx)
        }
    }
    BackHandler { if (openId != null) openId = null else onBack() }

    fun addBook(title: String, uris: List<Uri>) {
        if (uris.isEmpty()) { RemoteLink.report("Hittade inga ljudfiler.", true); return }
        scope.launch {
            withContext(Dispatchers.IO) { Audiobook.addBook(ctx, title, uris) }
            lib = Audiobook.library(ctx)
            RemoteLink.report("La till \"$title\" (${uris.size} ${if (uris.size == 1) "fil" else "filer"}).")
        }
    }

    fun fetch(url: String) {
        dlStatus = "Hämtar… 0 MB"
        scope.launch {
            try {
                val (title, files) = withContext(Dispatchers.IO) { Audiobook.download(ctx, url) { mb -> dlStatus = "Hämtar… $mb MB" } }
                dlStatus = "Läser in…"
                addBook(title, files)
            } catch (e: Exception) {
                RemoteLink.report("Kunde inte hämta: ${e.message}", true)
            }
            dlStatus = null
        }
    }

    fun startBook(b: Audiobook.Book) {
        scope.launch {
            val (msg, start) = withContext(Dispatchers.IO) { Audiobook.toggleBook(ctx, b.uris) }
            if (start) Audiobook.resume(ctx) else if (msg.startsWith("Kunde")) RemoteLink.report(msg, true)
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        if (picked.isNullOrEmpty()) return@rememberLauncherForActivityResult
        for (u in picked) try { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        val list = Audiobook.naturalSort(ctx, picked)
        addBook(Audiobook.cleanTitle(Audiobook.displayName(ctx, list[0])) + if (list.size > 1) " m.fl." else "", list)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        try { ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        scope.launch {
            val (name, files) = withContext(Dispatchers.IO) { Audiobook.folderFiles(ctx, tree) }
            addBook(name, files)
        }
    }

    @Suppress("UNUSED_EXPRESSION") tick
    val open = lib.firstOrNull { it.id == openId }
    val current = lib.firstOrNull { it.id == Audiobook.currentId && Audiobook.isLoaded }

    if (open != null) {
        PlayerView(open, tick, onBack = { openId = null }, onDeleted = { openId = null; lib = Audiobook.library(ctx) })
    } else Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                TextButton(onClick = onBack) { Text("‹ Tillbaka") }
                Text("Ljudböcker", fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
            }
            if (lib.isEmpty()) item { Text("Inga böcker än. Lägg till en med knapparna längst ner.", fontSize = 15.sp) }
            items(lib, key = { it.id }) { b ->
                BookRow(b, tick) {
                    openId = b.id
                    if (!(b.id == Audiobook.currentId && Audiobook.isLoaded)) startBook(b)
                }
            }
            item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Lägg till bok", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        dlStatus?.let { Text(it, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { filePicker.launch(arrayOf("audio/*", "application/octet-stream")) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Filer") }
                            OutlinedButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Mapp") }
                        }
                        OutlinedButton(onClick = { linkDlg = true }, enabled = dlStatus == null, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Hämta från länk (Dropbox m.fl.)") }
                        Text(
                            "Filerna spelas från telefonen. Vill du starta en bok med en knapp på fjärren: välj funktionen \"Ljudbok från telefonen\" på knappen.",
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                        )
                    }
                }
            }
        }
        if (current != null) {
            Surface(Modifier.fillMaxWidth().clickable { openId = current.id }, tonalElevation = 4.dp) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CoverImage(current, 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(current.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Audiobook.title(ctx), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                    }
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { Audiobook.toggle(ctx) },
                        contentAlignment = Alignment.Center
                    ) { TransportIcon(if (Audiobook.isPlaying) "pause" else "play", 24.dp, MaterialTheme.colorScheme.onPrimary) }
                }
            }
        }
    }

    if (linkDlg) androidx.compose.ui.window.Dialog(onDismissRequest = { linkDlg = false }) {
        Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Hämta från länk", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Klistra in en delad länk till en ljudfil eller en delad mapp i Dropbox. Filerna hämtas till telefonen en gång, sedan behövs inget internet.", fontSize = 14.sp)
                androidx.compose.material3.OutlinedTextField(value = linkText, onValueChange = { linkText = it }, label = { Text("Länk") }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { linkDlg = false }) { Text("Avbryt") }
                    Button(onClick = {
                        val u = linkText.trim(); linkDlg = false
                        if (u.startsWith("http")) { linkText = ""; fetch(u) } else RemoteLink.report("Länken måste börja med https", true)
                    }) { Text("Hämta") }
                }
            }
        }
    }
}

@Composable
private fun BookRow(b: Audiobook.Book, tick: Int, onClick: () -> Unit) {
    @Suppress("UNUSED_EXPRESSION") tick
    val ctx = LocalContext.current
    val total = b.totalMs
    val pos = Audiobook.bookPos(ctx, b)
    val isCur = b.id == Audiobook.currentId && Audiobook.isLoaded
    Card(Modifier.fillMaxWidth().clickable { onClick() }, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverImage(b, 72.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text((if (isCur && Audiobook.isPlaying) "▶ " else "") + b.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "${b.uris.size} ${if (b.uris.size == 1) "fil" else "filer"}" + if (total > 0) " · ${Audiobook.fmtHm(total)}" else "",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                )
                if (total > 0) {
                    LinearProgressIndicator(progress = { (pos.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    Text(
                        when {
                            pos >= total -> "Klar"
                            pos < 5000 -> "Inte påbörjad"
                            else -> "${Audiobook.fmtHm(total - pos)} kvar"
                        },
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerView(book: Audiobook.Book, tick: Int, onBack: () -> Unit, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var drag by remember { mutableStateOf<Float?>(null) }
    var speedDlg by remember { mutableStateOf(false) }
    var sleepDlg by remember { mutableStateOf(false) }
    var delDlg by remember { mutableStateOf(false) }
    @Suppress("UNUSED_EXPRESSION") tick
    val loaded = book.id == Audiobook.currentId && Audiobook.isLoaded
    val useBook = book.totalMs > 0
    val dur = (if (useBook) book.totalMs else Audiobook.durationMs).coerceAtLeast(1)
    val pos = if (useBook) Audiobook.bookPos(ctx, book) else Audiobook.positionMs
    val frac = drag ?: (pos.toFloat() / dur).coerceIn(0f, 1f)
    val shown = (frac * dur).toInt()
    val speed = Audiobook.speedNow(ctx)

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.fillMaxWidth()) { TextButton(onClick = onBack) { Text("‹ Biblioteket") } }
        CoverImage(book, 240.dp)
        Text(book.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (loaded) Text(
            (if (Audiobook.fileCount > 1) "Fil ${Audiobook.fileNo} av ${Audiobook.fileCount}: " else "") + Audiobook.title(ctx),
            fontSize = 14.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
        )
        Slider(
            value = frac, onValueChange = { drag = it },
            onValueChangeFinished = {
                val target = ((drag ?: frac) * dur).toInt()
                drag = null
                scope.launch(Dispatchers.IO) { if (useBook) Audiobook.seekTotal(ctx, book, target) else Audiobook.seekTo(target) }
            }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(Audiobook.fmt(shown), fontSize = 13.sp)
            Text("−" + Audiobook.fmt((dur - shown).coerceAtLeast(0)), fontSize = 13.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(CircleShape).clickable { scope.launch(Dispatchers.IO) { Audiobook.skipFile(ctx, -1) } }, contentAlignment = Alignment.Center) {
                TransportIcon("prev", 30.dp, MaterialTheme.colorScheme.onSurface)
            }
            Box(Modifier.size(56.dp).clip(CircleShape).border(1.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f), CircleShape).clickable { Audiobook.seekBy(-30_000) }, contentAlignment = Alignment.Center) {
                Text("−30", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Box(Modifier.size(76.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable {
                if (loaded) Audiobook.toggle(ctx)
                else scope.launch {
                    val (_, start) = withContext(Dispatchers.IO) { Audiobook.toggleBook(ctx, book.uris) }
                    if (start) Audiobook.resume(ctx)
                }
            }, contentAlignment = Alignment.Center) {
                TransportIcon(if (loaded && Audiobook.isPlaying) "pause" else "play", 40.dp, MaterialTheme.colorScheme.onPrimary)
            }
            Box(Modifier.size(56.dp).clip(CircleShape).border(1.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f), CircleShape).clickable { Audiobook.seekBy(30_000) }, contentAlignment = Alignment.Center) {
                Text("+30", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Box(Modifier.size(52.dp).clip(CircleShape).clickable { scope.launch(Dispatchers.IO) { Audiobook.skipFile(ctx, 1) } }, contentAlignment = Alignment.Center) {
                TransportIcon("next", 30.dp, MaterialTheme.colorScheme.onSurface)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { speedDlg = true }, modifier = Modifier.weight(1f).height(48.dp)) {
                Text("Hastighet ${speed.toString().replace('.', ',')}×")
            }
            OutlinedButton(onClick = { sleepDlg = true }, modifier = Modifier.weight(1f).height(48.dp)) {
                val left = Audiobook.sleepLeftMin()
                Text(if (left > 0) "Sovtimer $left min" else "Sovtimer")
            }
        }
        TextButton(onClick = { delDlg = true }) { Text("Ta bort ur biblioteket") }
    }

    if (speedDlg) {
        val opts = listOf(0.8f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        ChoiceDialog("Hastighet", opts.map { it.toString().replace('.', ',') + "×" }, onDismiss = { speedDlg = false }) { k ->
            Audiobook.setSpeed(ctx, opts[k]); speedDlg = false
        }
    }
    if (sleepDlg) {
        val opts = listOf(0, 15, 30, 45, 60, 90)
        ChoiceDialog("Sovtimer", opts.map { if (it == 0) "Av" else "$it minuter" }, onDismiss = { sleepDlg = false }) { k ->
            Audiobook.setSleep(opts[k]); sleepDlg = false
        }
    }
    if (delDlg) ChoiceDialog("Ta bort \"${book.title}\" ur biblioteket? Filerna i Dropbox och på telefonen påverkas inte.", listOf("Ta bort"), onDismiss = { delDlg = false }) {
        delDlg = false
        Audiobook.removeBook(ctx, book.id)
        onDeleted()
    }
}
