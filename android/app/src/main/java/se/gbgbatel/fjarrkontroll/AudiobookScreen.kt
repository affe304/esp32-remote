@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package se.gbgbatel.fjarrkontroll

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** Ögonblicksbild av spelaren, läses några gånger per sekund så att skärmen följer med. */
private data class Now(val id: String?, val playing: Boolean, val file: Int, val pos: Map<String, Int>, val speed: Float, val sleep: Int)

private fun now(c: Context, lib: List<Audiobook.Book>) = Now(
    if (Audiobook.isLoaded) Audiobook.currentId else null, Audiobook.isPlaying, Audiobook.fileNo - 1,
    lib.associate { it.id to Audiobook.bookPos(c, it) }, Audiobook.speedNow(c), Audiobook.sleepLeftMin()
)

/** Filerna är sparade av appen själv (hämtade eller delade), inte länkade från telefonens mappar. */
private val Audiobook.Book.stored: Boolean get() = uris.all { it.scheme == "file" }

private val muted: Color @Composable get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)

@Composable
private fun Ico(@DrawableRes id: Int, size: Dp = 24.dp, tint: Color = MaterialTheme.colorScheme.onSurface, modifier: Modifier = Modifier) =
    Icon(painterResource(id), null, modifier.size(size), tint = tint)

@Composable
private fun RoundButton(label: String, size: Dp, bg: Color = Color.Transparent, enabled: Boolean = true, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) =
    Box(
        Modifier.size(size).clip(CircleShape).background(bg).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center, content = content
    )

/** Kortet på huvudsidan. */
@Composable
fun AudiobookEntryCard(open: () -> Unit) {
    val ctx = LocalContext.current
    val n = remember(BookFetch.version) { Audiobook.library(ctx).size }
    Card(onClick = open, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Ico(R.drawable.bk_headphones, 26.dp, MaterialTheme.colorScheme.onPrimary)
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text("Ljudböcker", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(BookFetch.status ?: when (n) { 0 -> "Lägg till din första bok"; 1 -> "1 bok"; else -> "$n böcker" }, fontSize = 14.sp, color = muted)
            }
            Chevron()
        }
    }
}

/** Omslag: bilden i ljudfilen, annars en färg som hör till bokens namn. */
@Composable
private fun Cover(b: Audiobook.Book, modifier: Modifier, corner: Dp, big: Boolean = false) {
    val ctx = LocalContext.current
    val bmp by produceState<android.graphics.Bitmap?>(null, b.id) { value = withContext(Dispatchers.IO) { Audiobook.cover(ctx, b) } }
    val hue = ((b.title.hashCode() % 360) + 360) % 360f
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(Brush.linearGradient(listOf(Color.hsl(hue, 0.55f, 0.50f), Color.hsl((hue + 35f) % 360f, 0.60f, 0.30f)))),
        contentAlignment = Alignment.Center
    ) {
        val bm = bmp
        if (bm != null) Image(bm.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Ico(R.drawable.bk_headphones, if (big) 96.dp else 28.dp, Color.White.copy(alpha = 0.92f))
    }
}

@Composable
fun AudiobookScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    var lib by remember { mutableStateOf(Audiobook.sorted(Audiobook.library(ctx))) }
    var state by remember { mutableStateOf(now(ctx, lib)) }
    var openId by remember { mutableStateOf<String?>(null) }
    val busy = BookFetch.status
    var addSheet by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<Audiobook.Book?>(null) }
    var renaming by remember { mutableStateOf<Audiobook.Book?>(null) }
    var deleting by remember { mutableStateOf<Audiobook.Book?>(null) }
    var linkDlg by remember { mutableStateOf(false) }
    var links by remember { mutableStateOf(Audiobook.links(ctx)) }

    fun reload() { lib = Audiobook.sorted(Audiobook.library(ctx)); state = now(ctx, lib) }
    fun say(t: String) { scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(t) } }

    LaunchedEffect(Unit) { while (true) { state = now(ctx, lib); delay(400) } }
    LaunchedEffect(Unit) { while (true) { delay(5000); if (Audiobook.library(ctx).size != lib.size) reload() } }
    BackHandler { if (openId != null) openId = null else onBack() }

    LaunchedEffect(BookFetch.version) { reload(); links = Audiobook.links(ctx) }
    LaunchedEffect(BookFetch.message) { BookFetch.message?.let { say(it); BookFetch.message = null } }

    fun addAll(fromLink: Boolean, work: ((String) -> Unit) -> List<Pair<String, List<Uri>>>) = BookFetch.start(ctx, "Läser in …") { show ->
        val found = work(show).filter { it.second.isNotEmpty() }
        if (found.isEmpty()) throw java.io.IOException("hittade inga ljudfiler")
        show("Läser in …")
        val new = found.flatMap { (title, files) -> Audiobook.addBooks(ctx.applicationContext, title, files, fromLink = fromLink) }
        when (new.size) { 0 -> "Allt fanns redan i biblioteket"; 1 -> "La till ${new[0]}"; else -> "La till ${new.size} böcker" }
    }

    fun add(work: () -> Pair<String, List<Uri>>) = addAll(false) { listOf(work()) }

    LaunchedEffect(sharedBooks, busy) {
        val s = sharedBooks
        if (s.isNotEmpty() && busy == null) { sharedBooks = emptyList(); add { Audiobook.importShared(ctx, s) } }
    }

    fun fetchNew() = BookFetch.start(ctx, "Letar efter nya böcker …") { show ->
        val new = Audiobook.fetchNew(ctx.applicationContext) { mb -> show("Letar efter nya böcker … $mb MB") }
        if (new.isEmpty()) "Inga nya böcker" else "Nytt: " + new.joinToString(", ")
    }

    // En klump från en äldre version är borttagen: hämta sagorna på nytt direkt, annars tar nattsynken det.
    LaunchedEffect(Unit) {
        val again = withContext(Dispatchers.IO) { Audiobook.upgrade(ctx) }
        reload()
        if (again && Audiobook.onWifi(ctx)) fetchNew()
    }

    fun play(b: Audiobook.Book) {
        if (state.id == b.id) { Audiobook.toggle(ctx); state = now(ctx, lib); return }
        scope.launch {
            val (msg, start) = withContext(Dispatchers.IO) { Audiobook.toggleBook(ctx, b.uris) }
            if (start) Audiobook.resume(ctx) else say(msg)
            state = now(ctx, lib)
        }
    }

    fun remove(b: Audiobook.Book) {
        openId = null
        scope.launch {
            withContext(Dispatchers.IO) { Audiobook.removeBook(ctx, b.id) }
            reload()
            say("Tog bort ${b.title}")
        }
    }

    fun keep(u: Uri) = try { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        if (picked.isNotEmpty()) { picked.forEach { keep(it) }; add { val l = Audiobook.naturalSort(ctx, picked); Audiobook.cleanTitle(Audiobook.displayName(ctx, l[0])) to l } }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) { keep(tree); add { Audiobook.folderFiles(ctx, tree) } }
    }

    val open = lib.firstOrNull { it.id == openId }
    Scaffold(snackbarHost = { SnackbarHost(snack) }, containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            val cur = lib.firstOrNull { it.id == state.id }
            if (open == null && cur != null) MiniPlayer(cur, state, onOpen = { openId = cur.id }, onPlay = { play(cur) })
        }
    ) { pad ->
        if (open != null) Player(open, state, Modifier.padding(pad), onBack = { openId = null }, onPlay = { play(open) },
            onRename = { renaming = open }, onDelete = { deleting = open }, onGone = { openId = null; reload() })
        else LazyColumn(Modifier.fillMaxSize().padding(pad), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundButton("Tillbaka", 48.dp, onClick = onBack) { Ico(R.drawable.bk_back) }
                    Text("Ljudböcker", Modifier.weight(1f).padding(start = 6.dp), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    RoundButton("Lägg till bok", 48.dp, MaterialTheme.colorScheme.primary, enabled = busy == null, onClick = { addSheet = true }) {
                        Ico(R.drawable.bk_add, tint = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            }
            busy?.let { t -> item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(t, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Du kan lämna sidan eller släcka skärmen. Hämtningen fortsätter.", fontSize = 13.sp, color = muted)
                    }
                }
            } }
            if (lib.isEmpty() && busy == null) item { Empty { addSheet = true } }
            val last = lib.firstOrNull { it.id == Audiobook.lastId(ctx) }
            val lastPos = last?.let { state.pos[it.id] } ?: 0
            if (last != null && state.id == null && lastPos >= 5000 && lastPos < last.totalMs)
                item { ContinueCard(last, lastPos, onOpen = { openId = last.id }, onPlay = { play(last) }) }
            if (lib.isNotEmpty()) item { Text("Biblioteket", Modifier.padding(top = 10.dp, start = 4.dp), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = muted) }
            items(lib, key = { it.id }) { b -> BookRow(b, state, onOpen = { openId = b.id }, onPlay = { play(b) }, onMore = { options = b }) }
            if (links.isNotEmpty()) item {
                var auto by remember { mutableStateOf(Audiobook.autoFetch(ctx)) }
                Card(Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Delad mapp", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text("Lägg nya böcker i mappen så hamnar de här.", fontSize = 14.sp, color = muted)
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Synka automatiskt på wifi", Modifier.weight(1f), fontSize = 15.sp)
                            Switch(auto, { auto = it; Audiobook.setAutoFetch(ctx, it) })
                        }
                        Button(onClick = { fetchNew() }, enabled = busy == null, modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(48.dp)) { Text("Hämta nya nu") }
                        TextButton(onClick = { Audiobook.setLinks(ctx, emptySet()); links = emptySet() }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Glöm mappen") }
                    }
                }
            }
        }
    }

    options?.let { b -> ModalBottomSheet(onDismissRequest = { options = null }) {
        Text(b.title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        SheetRow(R.drawable.bk_note, "Byt namn", null) { options = null; renaming = b }
        SheetRow(R.drawable.bk_delete, "Ta bort", if (b.stored) "Raderas från telefonen" else "Filerna ligger kvar på telefonen") { options = null; deleting = b }
        Spacer(Modifier.height(24.dp))
    } }
    renaming?.let { b -> TextDialog("Byt namn", "Bokens namn", b.title, "Spara", null, { renaming = null }) { t -> renaming = null; Audiobook.rename(ctx, b.id, t); reload() } }
    deleting?.let { b -> AlertDialog({ deleting = null }, title = { Text("Ta bort boken?") },
        text = { Text(if (b.stored) "${b.title} raderas från telefonen. Originalet i Dropbox ligger kvar, men synken hämtar inte boken igen." else "${b.title} tas bort ur biblioteket. Ljudfilerna ligger kvar på telefonen.") },
        confirmButton = { TextButton({ deleting = null; remove(b) }) { Text("Ta bort boken", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ deleting = null }) { Text("Avbryt") } }) }
    if (addSheet) ModalBottomSheet(onDismissRequest = { addSheet = false }) {
        Text("Lägg till bok", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        SheetRow(R.drawable.bk_link, "Delad länk", "Hämta en fil eller hel mapp från Dropbox") { addSheet = false; linkDlg = true }
        SheetRow(R.drawable.bk_folder, "Mapp på telefonen", "Alla ljudfiler i mappen") { addSheet = false; folderPicker.launch(null) }
        SheetRow(R.drawable.bk_note, "Ljudfiler på telefonen", "Välj en eller flera") { addSheet = false; filePicker.launch(arrayOf("audio/*", "application/octet-stream")) }
        Spacer(Modifier.height(24.dp))
    }
    if (linkDlg) TextDialog("Delad länk", "Klistra in länken", "", "Hämta", "Böckerna sparas på telefonen. Är det en mapp hämtar appen sedan själv nya böcker som läggs i den.", { linkDlg = false }) { t ->
        linkDlg = false
        if (!t.startsWith("http")) say("Länken måste börja med https")
        else addAll(true) { show ->
            Audiobook.download(ctx.applicationContext, t) { mb -> show("Hämtar … $mb MB") }.also {
                // Bara mappar är värda att titta i igen
                if (Audiobook.isFolderLink(t)) Audiobook.setLinks(ctx, Audiobook.links(ctx) + t)
            }
        }
    }
}

@Composable
private fun Empty(onAdd: () -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 72.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Box(Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
        Ico(R.drawable.bk_headphones, 48.dp, MaterialTheme.colorScheme.onSecondaryContainer)
    }
    Text("Inga böcker än", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("Hämta från en delad Dropbox-mapp eller välj filer på telefonen.", fontSize = 15.sp, color = muted, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp))
    Button(onClick = onAdd, modifier = Modifier.height(50.dp)) { Text("Lägg till bok", fontSize = 16.sp) }
}

@Composable
private fun SheetRow(@DrawableRes icon: Int, title: String, sub: String?, selected: Boolean = false, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Ico(icon, tint = if (selected) MaterialTheme.colorScheme.primary else muted)
        Column(Modifier.padding(start = 18.dp)) {
            Text(title, fontSize = 17.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, color = if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified)
            if (sub != null) Text(sub, fontSize = 14.sp, color = muted)
        }
    }

@Composable
private fun TextDialog(title: String, label: String, initial: String, ok: String, note: String?, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(t, { t = it }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (note != null) Text(note, fontSize = 14.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onOk(t.trim()) }, enabled = t.isNotBlank()) { Text(ok) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Avbryt") } })
}

private fun left(b: Audiobook.Book, pos: Int): String = when {
    b.durs.isEmpty() -> "Läser in längd …"
    b.totalMs == 0 -> "Kan inte spelas"
    pos >= b.totalMs -> "Klar"
    pos < 5000 -> Audiobook.fmtHm(b.totalMs)
    else -> "${Audiobook.fmtHm(b.totalMs - pos)} kvar"
}

@Composable
private fun Bar(frac: Float) = Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
    Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
}

@Composable
private fun BookRow(b: Audiobook.Book, s: Now, onOpen: () -> Unit, onPlay: () -> Unit, onMore: () -> Unit) {
    val pos = s.pos[b.id] ?: 0
    val cur = s.id == b.id
    Card(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).combinedClickable(onLongClick = onMore, onClick = onOpen), shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(b, Modifier.size(60.dp), 10.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(b.title, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (cur) MaterialTheme.colorScheme.primary else Color.Unspecified)
                Text(left(b, pos) + if (b.uris.size > 1) " · ${b.uris.size} kapitel" else "", fontSize = 13.sp, color = muted)
                if (pos >= 5000 && pos < b.totalMs) Bar(pos.toFloat() / b.totalMs)
            }
            val on = cur && s.playing
            RoundButton(if (on) "Pausa ${b.title}" else "Spela ${b.title}", 48.dp, MaterialTheme.colorScheme.secondaryContainer, onClick = onPlay) {
                Ico(if (on) R.drawable.bk_pause else R.drawable.bk_play, 26.dp, MaterialTheme.colorScheme.onSecondaryContainer)
            }
            RoundButton("Fler val för ${b.title}", 44.dp, onClick = onMore) { Ico(R.drawable.bk_more, tint = muted) }
        }
    }
}

@Composable
private fun ContinueCard(b: Audiobook.Book, pos: Int, onOpen: () -> Unit, onPlay: () -> Unit) =
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(b, Modifier.size(84.dp), 12.dp)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Fortsätt lyssna", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text(b.title, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(left(b, pos), fontSize = 13.sp, color = muted)
            }
            RoundButton("Fortsätt spela ${b.title}", 56.dp, MaterialTheme.colorScheme.primary, onClick = onPlay) { Ico(R.drawable.bk_play, 32.dp, MaterialTheme.colorScheme.onPrimary) }
        }
    }

@Composable
private fun MiniPlayer(b: Audiobook.Book, s: Now, onOpen: () -> Unit, onPlay: () -> Unit) {
    val pos = s.pos[b.id] ?: 0
    Surface(onClick = onOpen, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 12.dp) {
        Column(Modifier.navigationBarsPadding()) {
            Bar(if (b.totalMs > 0) pos.toFloat() / b.totalMs else 0f)
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(b, Modifier.size(48.dp), 8.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(b.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(left(b, pos), fontSize = 13.sp, color = muted)
                }
                RoundButton(if (s.playing) "Paus" else "Spela", 48.dp, MaterialTheme.colorScheme.primary, onClick = onPlay) {
                    Ico(if (s.playing) R.drawable.bk_pause else R.drawable.bk_play, 28.dp, MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
    }
}

@Composable
private fun Jump(forward: Boolean, enabled: Boolean, onClick: () -> Unit) =
    RoundButton(if (forward) "Framåt 30 sekunder" else "Bakåt 30 sekunder", 64.dp, enabled = enabled, onClick = onClick) {
        val c = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.35f)
        Ico(R.drawable.bk_replay, 48.dp, c, if (forward) Modifier.scale(-1f, 1f) else Modifier)
        Text("30", Modifier.padding(top = 5.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c)
    }

@Composable
private fun Tool(label: String, active: Boolean, onClick: () -> Unit, modifier: Modifier, top: @Composable () -> Unit) =
    Column(modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(28.dp), contentAlignment = Alignment.Center) { top() }
        Text(label, fontSize = 13.sp, color = if (active) MaterialTheme.colorScheme.primary else muted)
    }

private fun speedText(f: Float) = (if (f % 1f == 0f) f.toInt().toString() else f.toString().replace('.', ',')) + "×"

@Composable
private fun Player(b: Audiobook.Book, s: Now, modifier: Modifier, onBack: () -> Unit, onPlay: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit, onGone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var drag by remember(b.id) { mutableStateOf<Float?>(null) }
    var sheet by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val cur = s.id == b.id
    val playing = cur && s.playing
    val multi = b.uris.size > 1
    val total = b.totalMs.coerceAtLeast(1)
    val frac = drag ?: ((s.pos[b.id] ?: 0).toFloat() / total).coerceIn(0f, 1f)
    val shown = (frac * total).toInt()
    // Visa kapitlet för den plats som syns, även medan man drar i reglaget
    var chapter = 0
    run { var r = shown; while (chapter < b.durs.size - 1 && r >= b.durs[chapter]) { r -= b.durs[chapter]; chapter++ } }
    val names = remember(b.id) { b.uris.map { Audiobook.cleanTitle(Audiobook.displayName(ctx, it)) } }
    fun io(f: () -> Unit) { scope.launch(Dispatchers.IO) { f() } }

    Column(modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton("Till biblioteket", 48.dp, onClick = onBack) { Ico(R.drawable.bk_back) }
            Spacer(Modifier.weight(1f))
            Box {
                RoundButton("Fler val", 48.dp, onClick = { menu = true }) { Ico(R.drawable.bk_more) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Byt namn") }, { menu = false; onRename() })
                    if (multi) DropdownMenuItem({ Text("Gör varje fil till en egen bok") }, { menu = false; scope.launch { withContext(Dispatchers.IO) { Audiobook.split(ctx, b.id) }; onGone() } })
                    DropdownMenuItem({ Text("Ta bort") }, { menu = false; onDelete() })
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
            val d = minOf(maxWidth, maxHeight, 340.dp)
            Cover(b, Modifier.shadow(18.dp, RoundedCornerShape(24.dp)).size(d), 24.dp, big = true)
        }
        Text(b.title, Modifier.fillMaxWidth().padding(top = 12.dp), fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (multi) Text("Kapitel ${chapter + 1} av ${b.uris.size} · ${names[chapter]}", Modifier.padding(top = 6.dp), fontSize = 15.sp, color = muted, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)

        Slider(frac, { drag = it }, Modifier.fillMaxWidth().padding(top = 14.dp).semantics { contentDescription = "Plats i boken" }, enabled = b.totalMs > 0,
            onValueChangeFinished = {
                val target = ((drag ?: frac) * total).toInt()
                scope.launch { withContext(Dispatchers.IO) { Audiobook.seekTotal(ctx, b, target) }; delay(450); drag = null }
            },
            thumb = { Box(Modifier.size(20.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)) },
            track = { Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Box(Modifier.fillMaxWidth(it.value).fillMaxHeight().background(MaterialTheme.colorScheme.primary)) } })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(Audiobook.fmt(shown), fontSize = 14.sp, color = muted)
            Text("−" + Audiobook.fmt(total - shown), fontSize = 14.sp, color = muted)
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = if (multi) Arrangement.SpaceBetween else Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            if (multi) RoundButton("Föregående kapitel", 48.dp, enabled = cur, onClick = { io { Audiobook.skipFile(ctx, -1) } }) { Ico(R.drawable.bk_prev, 32.dp, if (cur) MaterialTheme.colorScheme.onSurface else muted) }
            Jump(false, cur) { io { Audiobook.seekBy(-30_000) } }
            RoundButton(if (playing) "Paus" else "Spela", 84.dp, MaterialTheme.colorScheme.primary, onClick = onPlay) {
                Ico(if (playing) R.drawable.bk_pause else R.drawable.bk_play, 48.dp, MaterialTheme.colorScheme.onPrimary)
            }
            Jump(true, cur) { io { Audiobook.seekBy(30_000) } }
            if (multi) RoundButton("Nästa kapitel", 48.dp, enabled = cur, onClick = { io { Audiobook.skipFile(ctx, 1) } }) { Ico(R.drawable.bk_next, 32.dp, if (cur) MaterialTheme.colorScheme.onSurface else muted) }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Tool("Hastighet", s.speed != 1f, { sheet = "speed" }, Modifier.weight(1f)) {
                Text(speedText(s.speed), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (s.speed != 1f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
            Tool(if (s.sleep > 0) "${s.sleep} min kvar" else "Sovtimer", s.sleep > 0, { sheet = "sleep" }, Modifier.weight(1f)) {
                Ico(R.drawable.bk_moon, tint = if (s.sleep > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
            if (multi) Tool("Kapitel", false, { sheet = "chapters" }, Modifier.weight(1f)) { Ico(R.drawable.bk_list) }
        }
    }

    when (sheet) {
        "speed" -> ModalBottomSheet({ sheet = "" }) {
            Text("Hastighet", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            listOf(0.8f, 1f, 1.25f, 1.5f, 1.75f, 2f).chunked(3).forEach { r ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    r.forEach { f -> Choice(speedText(f), f == s.speed, Modifier.weight(1f)) { Audiobook.setSpeed(ctx, f); sheet = "" } }
                }
            }
            Spacer(Modifier.height(28.dp))
        }
        "sleep" -> ModalBottomSheet({ sheet = "" }) {
            Text("Sovtimer", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            listOf(0, 10, 15, 30, 45, 60).chunked(3).forEach { r ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    r.forEach { m -> Choice(if (m == 0) "Av" else "$m min", m == 0 && s.sleep == 0, Modifier.weight(1f)) { Audiobook.setSleep(m); sheet = "" } }
                }
            }
            Spacer(Modifier.height(28.dp))
        }
        "chapters" -> ModalBottomSheet({ sheet = "" }) {
            Text("Kapitel", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            LazyColumn(contentPadding = PaddingValues(bottom = 28.dp)) {
                itemsIndexed(names) { i, n ->
                    SheetRow(if (i == chapter) R.drawable.bk_play else R.drawable.bk_note, n, Audiobook.fmt(b.durs.getOrElse(i) { 0 }), i == chapter) {
                        sheet = ""
                        if (cur) io { Audiobook.goToFile(ctx, i) }
                        else scope.launch { withContext(Dispatchers.IO) { Audiobook.seekTotal(ctx, b, b.durs.take(i).sum()) }; onPlay() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.height(56.dp).clip(RoundedCornerShape(14.dp)).background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
    }
