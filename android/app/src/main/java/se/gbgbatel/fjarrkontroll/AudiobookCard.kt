package se.gbgbatel.fjarrkontroll

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bibliotek och spelare för ljudböcker som ligger på telefonen. */
@Composable
fun AudiobookCard() {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var lib by remember { mutableStateOf(Audiobook.library(ctx)) }
    var tick by remember { mutableStateOf(0) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var confirmDel by remember { mutableStateOf<Audiobook.Book?>(null) }
    var linkDlg by remember { mutableStateOf(false) }
    var linkText by remember { mutableStateOf("") }
    var dlStatus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (true) { delay(500); tick++ } }

    fun add(title: String, uris: List<android.net.Uri>) {
        if (uris.isEmpty()) { RemoteLink.report("Hittade inga ljudfiler.", true); return }
        lib = Audiobook.library(ctx).let { Audiobook.addBook(ctx, title, uris); Audiobook.library(ctx) }
        RemoteLink.report("La till \"$title\" (${uris.size} ${if (uris.size == 1) "fil" else "filer"}).")
    }

    fun fetch(url: String) {
        dlStatus = "Hämtar… 0 MB"
        scope.launch {
            try {
                val (title, files) = withContext(Dispatchers.IO) { Audiobook.download(ctx, url) { mb -> dlStatus = "Hämtar… $mb MB" } }
                dlStatus = null
                add(title + if (files.size > 1) " (${files.size} filer)" else "", files)
            } catch (e: Exception) {
                dlStatus = null
                RemoteLink.report("Kunde inte hämta: ${e.message}", true)
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        if (picked.isNullOrEmpty()) return@rememberLauncherForActivityResult
        for (u in picked) try { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        val list = Audiobook.naturalSort(ctx, picked)
        add(Audiobook.cleanTitle(Audiobook.displayName(ctx, list[0])) + if (list.size > 1) " (${list.size} filer)" else "", list)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        try { ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        scope.launch {
            val (name, files) = withContext(Dispatchers.IO) { Audiobook.folderFiles(ctx, tree) }
            add(name, files)
        }
    }

    fun play(b: Audiobook.Book) {
        scope.launch {
            val (msg, start) = withContext(Dispatchers.IO) { Audiobook.toggleBook(ctx, b.uris) }
            if (start) Audiobook.resume(ctx) else if (msg.startsWith("Kunde")) RemoteLink.report(msg, true)
            tick++
        }
    }

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ljudböcker", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            @Suppress("UNUSED_EXPRESSION") tick
            val cur = lib.firstOrNull { it.id == Audiobook.currentId }
            if (cur != null && Audiobook.isLoaded) {
                val dur = Audiobook.durationMs.coerceAtLeast(1)
                val pos = Audiobook.positionMs
                Text(cur.title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text((if (Audiobook.fileCount > 1) "Fil ${Audiobook.fileNo} av ${Audiobook.fileCount}: " else "") + Audiobook.title(ctx), fontSize = 14.sp)
                Slider(
                    value = drag ?: (pos.toFloat() / dur), onValueChange = { drag = it },
                    onValueChangeFinished = { drag?.let { Audiobook.seekTo((it * dur).toInt()) }; drag = null }
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(Audiobook.fmt(((drag ?: (pos.toFloat() / dur)) * dur).toInt()), fontSize = 13.sp)
                    Text(Audiobook.fmt(dur), fontSize = 13.sp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { Audiobook.seekBy(-30_000) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("−30 s") }
                    Button(onClick = { Audiobook.toggle(ctx); tick++ }, modifier = Modifier.weight(1.4f).height(48.dp)) {
                        Text(if (Audiobook.isPlaying) "Paus" else "Spela")
                    }
                    OutlinedButton(onClick = { Audiobook.seekBy(30_000) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("+30 s") }
                }
            }
            dlStatus?.let { Text(it, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
            if (lib.isEmpty()) Text("Inga böcker än. Lägg till ljudfiler eller en mapp med ljudfiler från telefonen.", fontSize = 14.sp)
            lib.forEach { b ->
                Column(Modifier.fillMaxWidth().clickable { play(b) }.padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val playingNow = b.id == Audiobook.currentId && Audiobook.isPlaying
                            Text((if (playingNow) "▶ " else "") + b.title, fontSize = 16.sp, fontWeight = if (b.id == Audiobook.currentId) FontWeight.Bold else FontWeight.Normal)
                            Text(Audiobook.progressText(ctx, b), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                        }
                        TextButton(onClick = { confirmDel = b }) { Text("Ta bort") }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { filePicker.launch(arrayOf("audio/*", "application/octet-stream")) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Lägg till filer") }
                OutlinedButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Lägg till mapp") }
            }
            OutlinedButton(onClick = { linkDlg = true }, enabled = dlStatus == null, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Hämta från länk (Dropbox m.fl.)") }
            Text(
                "Filerna ligger kvar på telefonen och spelas därifrån. Tryck på en bok för att spela eller pausa. " +
                    "Vill du starta den med en knapp på fjärren: välj funktionen \"Ljudbok från telefonen\" på knappen.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
            )
        }
    }
    if (linkDlg) androidx.compose.ui.window.Dialog(onDismissRequest = { linkDlg = false }) {
        androidx.compose.material3.Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Hämta från länk", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Klistra in en delad länk till en ljudfil eller en delad mapp i Dropbox. Filerna hämtas till telefonen en gång, sedan behövs inget internet.", fontSize = 14.sp)
                androidx.compose.material3.OutlinedTextField(value = linkText, onValueChange = { linkText = it }, label = { Text("Länk") }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { linkDlg = false }) { Text("Avbryt") }
                    Button(onClick = { val u = linkText.trim(); linkDlg = false; if (u.startsWith("http")) { linkText = ""; fetch(u) } else RemoteLink.report("Länken måste börja med https", true) }) { Text("Hämta") }
                }
            }
        }
    }
    confirmDel?.let { b ->
        ChoiceDialog("Ta bort \"${b.title}\" ur listan? Filerna raderas inte.", listOf("Ta bort"), onDismiss = { confirmDel = null }) {
            Audiobook.removeBook(ctx, b.id)
            lib = Audiobook.library(ctx)
            confirmDel = null
        }
    }
}
