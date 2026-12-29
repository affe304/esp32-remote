package se.gbgbatel.fjarrkontroll

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        RemoteLink.init(this)
        if (savedInstanceState == null) bookIntent(intent)
        setContent { AppTheme { App() } }
    }

    private fun bookIntent(i: android.content.Intent?) {
        if (i?.getStringExtra("open") == "books") openBooks = true
        @Suppress("DEPRECATION")
        val shared: List<Uri> = when (i?.action) {
            android.content.Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra(android.content.Intent.EXTRA_STREAM))
            android.content.Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(android.content.Intent.EXTRA_STREAM) ?: emptyList()
            else -> emptyList()
        }
        if (shared.isNotEmpty()) { sharedBooks = shared; openBooks = true }
    }

    override fun onResume() {
        super.onResume()
        RemoteLink.resumeTick++
        AppUpdate.resume(this)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        bookIntent(intent)
        AppUpdate.onInstallIntent(this, intent)
    }
}

/** Ljudbokssidan visas i stället för huvudsidan (sätts också från låsskärmens spelare). */
/** Ljudfiler som delats till appen och väntar på att läsas in. */
var sharedBooks by mutableStateOf<List<Uri>>(emptyList())
private var openBooks by mutableStateOf(false)

private val DeviceBg = Color(0xFF111318)
val Ok = Color(0xFF1F9D55)
val Bad = Color(0xFFD22B2B)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme())
        darkColorScheme(primary = Color(0xFF6C9DFF), onPrimary = Color(0xFF06142E), background = Color(0xFF0D0F13), surface = Color(0xFF0D0F13),
            surfaceContainerHighest = Color(0xFF1B1F27), surfaceContainerHigh = Color(0xFF1B1F27), surfaceContainer = Color(0xFF1B1F27), surfaceContainerLow = Color(0xFF161A21),
            secondaryContainer = Color(0xFF2A3345), onSecondaryContainer = Color(0xFFE3EAFB), surfaceVariant = Color(0xFF2A303B))
    else
        lightColorScheme(primary = Color(0xFF0A5CFF), onPrimary = Color.White, background = Color(0xFFF4F5F7), surface = Color(0xFFF4F5F7),
            surfaceContainerHighest = Color.White, surfaceContainerHigh = Color.White, surfaceContainer = Color.White, surfaceContainerLow = Color.White,
            secondaryContainer = Color(0xFFE1EAFF), onSecondaryContainer = Color(0xFF0B2A66), surfaceVariant = Color(0xFFE4E7EC))
    MaterialTheme(colorScheme = scheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}

fun rgb(c: Int) = Color(0xFF000000.toInt() or (c and 0xFFFFFF))

private fun btPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

data class AppEntry(val label: String, val pkg: String, val icon: ImageBitmap?)

@Composable
fun App() {
    if (openBooks) AudiobookScreen { openBooks = false } else MainScreen { openBooks = true }
}

@Composable
fun MainScreen(openBooks: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val link = RemoteLink
    val buttons = remember { mutableStateListOf(*DEFAULTS.toTypedArray()) }
    val acts = remember { mutableStateListOf(*Array(5) { link.prefs.action(it) }) }
    // Långt tryck: index 0–7 = LONG_SLOTS. I dialogerna nedan betyder knappnummer 0–4 kort tryck och 5–12 långt tryck.
    val longActs = remember { mutableStateListOf<ButtonAction?>(*Array(LONG_SLOTS.size) { link.prefs.longAction(LONG_SLOTS[it]) }) }
    var typePickerFor by remember { mutableStateOf(-1) }
    var linkFor by remember { mutableStateOf(-1) }
    var choiceFor by remember { mutableStateOf<Pair<Int, ActionType>?>(null) }
    var contactFor by remember { mutableStateOf(-1) }
    var bookFor by remember { mutableStateOf(-1) }
    var speech by remember { mutableStateOf(link.prefs.speech) }
    var serviceOn by remember { mutableStateOf(link.prefs.serviceOn) }
    var autoConnect by remember { mutableStateOf(link.prefs.autoConnect) }
    var pickerFor by remember { mutableStateOf(-1) }
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }

    // Behörigheter (räknas om varje gång appen visas igen)
    @Suppress("UNUSED_VARIABLE") val tick = link.resumeTick
    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    val btOk = btPermissions().all { granted(it) }
    val notifOk = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
    val listenerOk = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    val overlayOk = Settings.canDrawOverlays(ctx)
    val batteryOk = (ctx.getSystemService(PowerManager::class.java)).isIgnoringBatteryOptimizations(ctx.packageName)
    val clickerOk = PlayClicker.isEnabled(ctx)
    val allOk = btOk && notifOk && listenerOk && overlayOk && batteryOk && clickerOk

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        link.resumeTick++
    }

    fun openSettings(action: String, withPackage: Boolean) {
        val i = Intent(action)
        if (withPackage) i.data = Uri.parse("package:${ctx.packageName}")
        try { ctx.startActivity(i) } catch (_: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
        }
    }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(q, 0)
                .map { ri ->
                    val icon = runCatching { ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                    AppEntry(ri.loadLabel(pm).toString(), ri.activityInfo.packageName, icon)
                }
                .filter { it.pkg != ctx.packageName }
                .distinctBy { it.pkg }
                .sortedBy { it.label.lowercase() }
        }
    }

    var mediaMask by remember { mutableStateOf(0x1F) }
    var vibOn by remember { mutableStateOf(true) }
    var vibStr by remember { mutableStateOf(100f) }
    var vibMs by remember { mutableStateOf(35f) }

    LaunchedEffect(Unit) { link.checkLatest() }

    LaunchedEffect(link.connected) {
        if (link.connected) {
            try {
                val txt = link.ble.read()
                parseConfig(txt).forEachIndexed { i, b -> if (b != null && i < 5) buttons[i] = b }
                txt.lines().firstOrNull { it.startsWith("M;") }?.substring(2)?.trim()?.toIntOrNull()?.let { mediaMask = it }
                txt.lines().firstOrNull { it.startsWith("V;") }?.split(";")?.let { v ->
                    if (v.size >= 4) { vibOn = v[1].trim() == "1"; v[2].trim().toFloatOrNull()?.let { vibStr = it }; v[3].trim().toFloatOrNull()?.let { vibMs = it } }
                }
            } catch (e: Throwable) { link.report("Kunde inte läsa knapparna: ${e.message}", true) }
        }
    }

    fun appName(pkg: String) = apps.firstOrNull { it.pkg == pkg }?.label ?: link.actions.appName(pkg)
    fun longText(k: Int) = longActs[k]?.describe(::appName) ?: "samma som kort tryck"

    fun saveButton(i: Int) = scope.launch {
        try { link.ble.write("SET ${i + 1};${buttons[i].toLine()}"); link.report("Knapp ${i + 1} sparad.") }
        catch (e: Throwable) { link.report("Kunde inte spara: ${e.message}", true) }
    }

    val hand = link.fwInfo?.startsWith("xiao") ?: link.prefs.lastHand
    LaunchedEffect(link.fwInfo) { link.fwInfo?.let { link.prefs.lastHand = it.startsWith("xiao") } }
    var page by rememberSaveable { mutableStateOf("") }
    val home = rememberScrollState()
    BackHandler(page.isNotEmpty()) { page = "" }
    fun write(cmd: String, ok: String) { scope.launch { try { link.ble.write(cmd); link.report(ok) } catch (e: Throwable) { link.report("Det gick inte: ${e.message}", true) } } }

    if (page.isEmpty()) Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(home).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Fjärrkontroll", Modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp), fontSize = 30.sp, fontWeight = FontWeight.Bold)

        // ---- Läget just nu ----
        Card(onClick = { page = "remote" }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(R.drawable.bk_remote, if (link.connected) Ok else Color(0xFFE08A00), 48.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(if (link.connected) "Ansluten" else "Inte ansluten", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text(
                            when {
                                link.connected && link.battery >= 0 -> "Batteri ${link.battery} %" + if (link.charging) ", laddar" else ""
                                link.connected -> "Klar att använda"
                                link.remoteLabel == null -> "Ingen fjärrkontroll vald"
                                !autoConnect -> "Ansluter när du trycker Anslut"
                                else -> "Ansluter när en knapp trycks"
                            }, fontSize = 14.sp, color = Muted)
                    }
                    Chevron()
                }
                if (!link.connected && btOk) Button(
                    onClick = { serviceOn = true; if (link.remoteLabel == null) scope.launch { link.chooseRemote(ctx) } else link.connectNow(ctx) },
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) { Text(if (link.remoteLabel == null) "Välj fjärrkontroll" else "Anslut", fontSize = 16.sp) }
                if (link.statusIsError) Text(link.status, fontSize = 14.sp, color = Bad)
            }
        }

        val missing = listOf(btOk, notifOk, listenerOk, overlayOk, clickerOk, batteryOk).count { !it }
        if (missing > 0) NoticeRow(R.drawable.bk_warning, if (missing == 1) "En behörighet saknas" else "$missing behörigheter saknas", "Behövs för att fjärren ska fungera fullt ut") { page = "perm" }
        val mine = remember { AppUpdate.installed(ctx) }
        if (link.latestFw > mine) NoticeRow(R.drawable.bk_info, "Ny version av appen", "Version ${link.latestFw} finns att hämta") { page = "update" }

        AudiobookEntryCard(openBooks)

        // ---- Knapparna ----
        Section("Knappar") {
            for (i in 0 until 5) {
                val c = if (hand) Color(HAND_COLORS[i].toInt()) else rgb(buttons[i].color)
                MenuRow({ KeyTile("${i + 1}", c) }, acts[i].describe(::appName), longActs[i]?.let { "Långt: ${it.describe(::appName)}" }) { page = "btn$i" }
                RowLine()
            }
            MenuRow({ IconTile(R.drawable.bk_play, Color(0xFF5E6675)) }, "Play, nästa, föregående", "Långt tryck och avstängning") { page = "media" }
            if (!hand) { RowLine(); MenuRow({ IconTile(R.drawable.bk_list, Color(0xFF5E6675)) }, "Fjärrens skärm", "Namn och färger") { page = "look" } }
        }

        Section("Aktivitet") {
            val first = remember(link.lastEvent, link.resumeTick) { PressLog.firstToday(ctx) }
            MenuRow({ IconTile(R.drawable.bk_clock, Color(0xFF7A4FD0)) }, "Knapptryck", first?.let { "Första i dag klockan $it" } ?: "Inga i dag") { page = "log" }
        }

        Section("Inställningar") {
            MenuRow({ IconTile(R.drawable.bk_remote, Color(0xFF0A5CFF)) }, "Fjärrkontrollen", if (hand) "Anslutning, vibration, batteri" else "Anslutning") { page = "remote" }
            RowLine()
            MenuRow({ IconTile(R.drawable.bk_voice, Color(0xFF12898F)) }, "Röst och uppläsning", if (speech) "Läser upp app och titel" else "Läser inte upp app och titel") { page = "voice" }
            RowLine()
            MenuRow({ IconTile(R.drawable.bk_phone, Color(0xFF1F9D55)) }, "Samtal", if (link.prefs.callAnswer) "Svara med play-knappen" else "Av") { page = "calls" }
            RowLine()
            MenuRow({ IconTile(R.drawable.bk_moon, Color(0xFF3B4A9E)) }, "Förbjudna tider",
                if (link.prefs.quietOn) "%02d:%02d till %02d:%02d".format(link.prefs.quietFrom / 60, link.prefs.quietFrom % 60, link.prefs.quietTo / 60, link.prefs.quietTo % 60) else "Av") { page = "quiet" }
            RowLine()
            MenuRow({ IconTile(R.drawable.bk_lock, Color(0xFFB4541A)) }, "Låst telefon", "Vad som händer när skärmen är låst") { page = "lock" }
            RowLine()
            MenuRow({ IconTile(R.drawable.bk_shield, if (missing == 0) Color(0xFF1F9D55) else Bad) }, "Behörigheter", if (missing == 0) "Allt är klart" else "$missing saknas") { page = "perm" }
            RowLine()
            MenuRow({ IconTile(R.drawable.bk_info, Color(0xFF5E6675)) }, "Uppdatering och felsökning", "Version $mine") { page = "update" }
        }
        Spacer(Modifier.height(20.dp))
    }
    else SubPage(when {
        page.startsWith("btn") -> "Knapp ${page.drop(3).toInt() + 1}" + if (hand) ", ${HAND_COLOR_NAMES[page.drop(3).toInt()]}" else ""
        page == "media" -> "Play, nästa, föregående"
        page == "look" -> "Fjärrens skärm"
        page == "log" -> "Knapptryck"
        page == "remote" -> "Fjärrkontrollen"
        page == "voice" -> "Röst och uppläsning"
        page == "calls" -> "Samtal"
        page == "quiet" -> "Förbjudna tider"
        page == "lock" -> "Låst telefon"
        page == "perm" -> "Behörigheter"
        else -> "Uppdatering och felsökning"
    }, page, onBack = { page = "" }) {
        when {
            page.startsWith("btn") -> {
                val i = page.drop(3).toInt()
                ActionCard("Kort tryck", acts[i].describe(::appName), acts[i].type != ActionType.NONE, { typePickerFor = i }) { scope.launch { link.actions.selectButton(i) } }
                ActionCard("Långt tryck", longText(i).replaceFirstChar { it.uppercase() }, true, { typePickerFor = 5 + i }) { scope.launch { link.actions.longPress("B${i + 1}") } }
                Panel {
                    var wake by remember(i) { mutableStateOf(link.prefs.wake("B${i + 1}")) }
                    SwitchRow("Tänd skärmen och lås upp", wake) { wake = it; link.prefs.setWake("B${i + 1}", it) }
                    Note(if (wake) "Fungerar med svep-lås eller Smart Lock, inte med PIN." else "Är telefonen låst spelar appen i bakgrunden.")
                }
                if (!hand) LookCard(buttons[i], link.connected, { buttons[i] = it }) { saveButton(i) }
            }
            page == "media" -> {
                listOf("PLAY", "NEXT", "PREV").forEach { slot ->
                    val k = LONG_SLOTS.indexOf(slot)
                    ActionCard("Långt tryck på ${longSlotName(slot)}", longText(k).replaceFirstChar { it.uppercase() }, true, { typePickerFor = 5 + k }) { scope.launch { link.actions.longPress(slot) } }
                }
                Panel("Stäng av knappar") {
                    listOf("Föregående", "Play/paus", "Nästa", "Volym ner", "Volym upp").forEachIndexed { i, t ->
                        SwitchRow(t, (mediaMask shr i) and 1 == 1, enabled = link.connected) { on ->
                            mediaMask = if (on) mediaMask or (1 shl i) else mediaMask and (1 shl i).inv()
                            write("MEDIA $mediaMask", "Knapparna uppdaterade")
                        }
                    }
                    Note(if (link.connected) "En avstängd knapp gör ingenting." else "Anslut fjärrkontrollen för att ändra.")
                }
            }
            page == "look" -> {
                DevicePreview(buttons)
                Button(onClick = {
                    scope.launch {
                        try { for (i in 0 until 5) link.ble.write("SET ${i + 1};${buttons[i].toLine()}"); link.report("Alla knappar sparade på fjärrkontrollen.") }
                        catch (e: Throwable) { link.report("Kunde inte spara: ${e.message}", true) }
                    }
                }, enabled = link.connected, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Spara på fjärrkontrollen") }
                Note("Namn och färg ändrar du under varje knapp.")
            }
            page == "log" -> PressLogView()
            page == "remote" -> {
                Panel("Anslutning") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(if (link.connected) Ok else Color(0xFFE08A00)))
                        Text(link.remoteLabel ?: "Ingen fjärrkontroll vald", Modifier.padding(start = 10.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(link.status, fontSize = 14.sp, color = if (link.statusIsError) Bad else Muted)
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (link.connected) OutlinedButton(onClick = { link.disconnectNow() }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Koppla från") }
                        else Button(onClick = { serviceOn = true; link.connectNow(ctx) }, enabled = btOk, modifier = Modifier.weight(1f).height(48.dp)) { Text("Anslut") }
                        OutlinedButton(onClick = { serviceOn = true; scope.launch { link.chooseRemote(ctx) } }, enabled = btOk, modifier = Modifier.weight(1f).height(48.dp)) { Text(if (link.remoteLabel != null) "Byt fjärr" else "Välj fjärr") }
                    }
                    SwitchRow("Fjärrkontrollen aktiv", serviceOn, enabled = btOk) { serviceOn = it; if (it) link.startService(ctx) else link.stopService(ctx) }
                    SwitchRow("Anslut automatiskt", autoConnect) { autoConnect = it; link.prefs.autoConnect = it; if (it) link.userDisconnected = false }
                    if (link.remoteLabel != null && !link.connected) TextButton(onClick = { link.forgetRemote() }) { Text("Glöm vald fjärrkontroll") }
                }
                if (hand) {
                    Panel("Vibration") {
                        fun sendVib() = write("VIB ${if (vibOn) 1 else 0} ${vibStr.toInt()} ${vibMs.toInt()}", "Vibrationen sparad")
                        SwitchRow("Vibrera vid tryck", vibOn, enabled = link.connected) { vibOn = it; sendVib() }
                        Text("Styrka ${vibStr.toInt()} %", fontSize = 14.sp, color = Muted)
                        Slider(value = vibStr, onValueChange = { vibStr = it }, valueRange = 30f..100f, enabled = link.connected && vibOn, onValueChangeFinished = { sendVib() })
                        Text("Längd ${vibMs.toInt()} ms", fontSize = 14.sp, color = Muted)
                        Slider(value = vibMs, onValueChange = { vibMs = it }, valueRange = 10f..150f, enabled = link.connected && vibOn, onValueChangeFinished = { sendVib() })
                        OutlinedButton(onClick = { write("VIBTEST", "Provar vibrationen") }, enabled = link.connected && vibOn, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Prova") }
                        if (!link.connected) Note("Anslut fjärrkontrollen för att ändra.")
                    }
                    Panel("Batteri") {
                        Text(if (link.battery >= 0) "${link.battery} %" + (if (link.charging) ", laddar" else "") else "Okänt tills fjärren är ansluten", fontSize = 16.sp)
                        Note("Visar den för lågt när batteriet är fullt? Ladda tills lampan på fjärrens kretskort slocknar och tryck Kalibrera.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { write("BATFULL", "Batteriet kalibrerat som fullt") }, enabled = link.connected, modifier = Modifier.weight(1f).height(48.dp)) { Text("Kalibrera") }
                            OutlinedButton(onClick = { write("BATRESET", "Kalibreringen återställd") }, enabled = link.connected, modifier = Modifier.weight(1f).height(48.dp)) { Text("Återställ") }
                        }
                    }
                }
            }
            page == "voice" -> {
                Panel { SwitchRow("Läs upp app och titel", speech) { speech = it; link.prefs.speech = it } }
                VoiceCard(link.prefs)
            }
            page == "calls" -> CallCard(link.prefs)
            page == "quiet" -> QuietCard(link.prefs)
            page == "lock" -> {
                Panel {
                    var wakeScreen by remember { mutableStateOf(link.prefs.wakeScreen) }
                    SwitchRow("Tänd skärmen för alla knappar", wakeScreen) { wakeScreen = it; link.prefs.wakeScreen = it }
                    Note(if (wakeScreen) "Appar kan öppnas även om telefonen är låst med svep eller Smart Lock." else "Skärmen tänds aldrig. Är telefonen låst spelar appen i bakgrunden.")
                }
                Panel("Håll telefonen upplåst") {
                    Text("Play/paus, nästa, volym, klocka och samtal fungerar alltid. Med PIN-lås startar app-knapparna i bakgrunden utan att öppna appen. Gör fjärren till en betrodd enhet om du vill att appar ska öppnas.", fontSize = 15.sp)
                    Note("Samsung: Låsskärm och AOD → Extend Unlock → Betrodda enheter → Lägg till → Fjärrkontroll.")
                    OutlinedButton(onClick = {
                        try { ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (_: Exception) { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Öppna låsinställningar") }
                }
            }
            page == "perm" -> Panel {
                CheckRow("Bluetooth", btOk) { permLauncher.launch(btPermissions()) }
                if (Build.VERSION.SDK_INT >= 33) CheckRow("Notiser", notifOk) { permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
                CheckRow("Styra uppspelning (åtkomst till aviseringar)", listenerOk) { openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, false) }
                CheckRow("Öppna appar (visa över andra appar)", overlayOk) { openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true) }
                CheckRow("Starta spellistor och böcker (tillgänglighet)", clickerOk) { openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS, false) }
                CheckRow("Köra i bakgrunden (batteri obegränsad)", batteryOk) { openSettings(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true) }
                if (!listenerOk || !clickerOk) Note("Är valet gråmarkerat? Gå till Inställningar → Appar → Fjärrkontroll → ⋮ → Tillåt begränsade inställningar, och försök igen.")
            }
            else -> {
                AppUpdateCard()
                FirmwareCard(scope)
                Panel("Felsökning") {
                    Text("Tryck på knappen som inte fungerar och dela sedan loggen.", fontSize = 15.sp)
                    Note("Senaste knapptryck: ${link.lastEvent.ifBlank { "inget än" }}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val v = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "?" }
                            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Fjärrkontroll $v – logg\n" + DebugLog.text()), "Dela logg"))
                        }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Dela logg") }
                        OutlinedButton(onClick = { DebugLog.clear(); link.report("Loggen rensad") }, modifier = Modifier.weight(1f).height(48.dp)) { Text("Rensa") }
                    }
                }
            }
        }
    }

    fun assign(i: Int, a: ButtonAction?) {
        if (i >= 5) {                                   // långt tryck
            val slot = LONG_SLOTS[i - 5]
            longActs[i - 5] = a
            link.prefs.setLongAction(slot, a)
            if (a?.type == ActionType.PLANE) permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            link.report("Långt tryck på ${longSlotName(slot)}: ${a?.describe(::appName) ?: "samma som kort tryck"}")
            return
        }
        if (a == null) return
        if (a.type == ActionType.PLANE) permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        acts[i] = a
        link.prefs.setAction(i, a)
        buttons[i] = buttons[i].copy(label = a.suggestedLabel(::appName))
        if (link.connected) saveButton(i)
    }

    val callPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) link.report("Utan behörighet att ringa fungerar inte knappen.", true)
    }
    val contactLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val i = contactFor
        contactFor = -1
        val uri = res.data?.data ?: return@rememberLauncherForActivityResult
        if (i < 0) return@rememberLauncherForActivityResult
        val proj = arrayOf(
            android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER,
            android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        )
        ctx.contentResolver.query(uri, proj, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                assign(i, ButtonAction(ActionType.CALL, c.getString(0) ?: "", c.getString(1) ?: ""))
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED)
                    callPermLauncher.launch(Manifest.permission.CALL_PHONE)
            }
        }
    }

    if (typePickerFor >= 0) {
        val isLong = typePickerFor >= 5
        ActionTypePicker(
            title = if (isLong) "Långt tryck på ${longSlotName(LONG_SLOTS[typePickerFor - 5])}" else "Vad ska knappen göra?",
            onSame = if (isLong) ({ val t = typePickerFor; typePickerFor = -1; assign(t, null) }) else null,
            onDismiss = { typePickerFor = -1 }
        ) { type ->
            val i = typePickerFor
            typePickerFor = -1
            when (type) {
                ActionType.APP -> pickerFor = i
                ActionType.LINK -> linkFor = i
                ActionType.AUDIOBOOK ->
                    if (Audiobook.library(ctx).isEmpty()) link.report("Lägg först till en ljudbok under Ljudböcker, välj sedan funktionen igen.", true)
                    else bookFor = i
                ActionType.SLEEP, ActionType.SEEK_FWD, ActionType.SEEK_BACK -> choiceFor = i to type
                ActionType.CALL -> {
                    contactFor = i
                    contactLauncher.launch(
                        Intent(Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
                    )
                }
                else -> assign(i, ButtonAction(type))
            }
        }
    }

    if (bookFor >= 0) {
        val lib = remember(bookFor) { Audiobook.library(ctx) }
        ChoiceDialog("Vilken ljudbok?", listOf("Den du lyssnar på (följer med till nästa bok)") + lib.map { "Alltid: ${it.title}" }, onDismiss = { bookFor = -1 }) { k ->
            val i = bookFor
            bookFor = -1
            if (k == 0) assign(i, ButtonAction(ActionType.AUDIOBOOK, "", Audiobook.CURRENT))
            else assign(i, ButtonAction(ActionType.AUDIOBOOK, Audiobook.serialize(lib[k - 1].uris), lib[k - 1].title))
        }
    }

    if (pickerFor >= 0) {
        AppPicker(apps, onDismiss = { pickerFor = -1 }) { entry ->
            val i = pickerFor
            pickerFor = -1
            assign(i, ButtonAction(ActionType.APP, entry.pkg))
        }
    }

    if (linkFor >= 0) {
        val cur = (if (linkFor < 5) acts[linkFor] else longActs[linkFor - 5])?.takeIf { it.type == ActionType.LINK }
        LinkDialog(cur?.param ?: "", cur?.name ?: "", onDismiss = { linkFor = -1 }) { url, name ->
            val i = linkFor
            linkFor = -1
            assign(i, ButtonAction(ActionType.LINK, url, name))
        }
    }

    choiceFor?.let { (i, type) ->
        val opts = if (type == ActionType.SLEEP) listOf(10, 15, 30, 45, 60, 90) else listOf(10, 15, 30, 60)
        val unit = if (type == ActionType.SLEEP) "minuter" else "sekunder"
        ChoiceDialog(type.title, opts.map { "$it $unit" }, onDismiss = { choiceFor = null }) { k ->
            choiceFor = null
            assign(i, ButtonAction(type, opts[k].toString()))
        }
    }
}

@Composable
fun SwitchRow(text: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(text, modifier = Modifier.weight(1f).padding(end = 12.dp), fontSize = 16.sp)
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
fun CheckRow(text: String, ok: Boolean, onFix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(if (ok) R.drawable.bk_shield else R.drawable.bk_warning), if (ok) "Klart" else "Saknas",
            Modifier.padding(end = 12.dp).size(22.dp), tint = if (ok) Ok else Bad)
        Text(text, modifier = Modifier.weight(1f), fontSize = 15.sp)
        if (!ok) TextButton(onClick = onFix) { Text("Fixa") }
    }
}

@Composable
fun DevicePreview(buttons: List<QuickButton>) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(DeviceBg).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        val shown = buttons.filter { !it.hidden }
        val h = if (shown.isEmpty()) 0f else (5 * 44f + 4 * 7f - 7f * (shown.size - 1)) / shown.size
        if (shown.isEmpty()) Text("Alla knappar är dolda", color = Color.White)
        shown.forEach { b ->
            Box(
                Modifier.fillMaxWidth().height(h.dp).clip(RoundedCornerShape(10.dp)).background(rgb(b.color)),
                contentAlignment = Alignment.Center
            ) { Text(b.label, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp) }
        }
    }
}

@Composable
fun AppPicker(apps: List<AppEntry>, onDismiss: () -> Unit, onPick: (AppEntry) -> Unit) {
    var query by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("Välj app", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    label = { Text("Sök") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                val shown = apps.filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }
                if (apps.isEmpty()) Text("Läser in appar…")
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(shown, key = { it.pkg }) { a ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onPick(a) }.padding(vertical = 4.dp)
                        ) {
                            if (a.icon != null) Image(a.icon, contentDescription = null, modifier = Modifier.size(36.dp))
                            else Spacer(Modifier.size(36.dp))
                            Text(a.label, fontSize = 17.sp, modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Avbryt") }
            }
        }
    }
}

@Composable
fun ActionTypePicker(
    title: String = "Vad ska knappen göra?",
    onSame: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onPick: (ActionType) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    if (onSame != null) item {
                        Column(Modifier.fillMaxWidth().clickable { onSame() }.padding(vertical = 10.dp)) {
                            Text("Samma som kort tryck", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text("Ingen egen funktion för långt tryck", fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                        }
                    }
                    items(ActionType.values().toList()) { t ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(t) }.padding(vertical = 10.dp)) {
                            Text(t.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(t.hint, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Avbryt") }
            }
        }
    }
}

@Composable
fun LinkDialog(url0: String, name0: String, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var url by remember { mutableStateOf(url0) }
    var name by remember { mutableStateOf(name0) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Bok, spellista eller länk", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    "I Storytel eller Spotify: tryck Dela → Kopiera länk, och klistra in här.",
                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
                OutlinedTextField(value = url, onValueChange = { url = it.trim() }, label = { Text("Länk") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Namn som läses upp") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.align(Alignment.End)) {
                    TextButton(onClick = onDismiss) { Text("Avbryt") }
                    Button(onClick = { onSave(url, name.trim()) }, enabled = url.isNotBlank()) { Text("Spara") }
                }
            }
        }
    }
}

@Composable
fun ChoiceDialog(title: String, options: List<String>, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                options.forEachIndexed { k, o ->
                    Text(o, fontSize = 17.sp, modifier = Modifier.fillMaxWidth().clickable { onPick(k) }.padding(vertical = 12.dp))
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Avbryt") }
            }
        }
    }
}

@Composable
fun FirmwareCard(scope: kotlinx.coroutines.CoroutineScope) {
    val link = RemoteLink
    val info = link.fwInfo
    val type = info?.substringBefore(';')
    val ver = info?.substringAfter(';')?.toIntOrNull()
    val typeName = when (type) {
        "fnk0104s" -> "Skärmversion (FNK0104S)"
        "xiao" -> "Handkontroll (XIAO)"
        null -> "okänd"
        else -> type
    }
    val updating = link.otaProgress >= 0f
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Fjärrkontrollens programvara", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            when {
                !link.connected -> Text("Anslut för att se versionen.", fontSize = 14.sp)
                info == null -> Text(
                    "Den här firmwaren kan inte uppdateras från appen. Flasha den senaste med sladd en gång, sedan går det härifrån.",
                    fontSize = 14.sp
                )
                else -> Text("$typeName, version ${ver ?: "?"}", fontSize = 14.sp)
            }
            if (link.latestFw > 0) Text("Senaste på GitHub: version ${link.latestFw}", fontSize = 14.sp)
            if (updating) {
                LinearProgressIndicator(progress = { link.otaProgress }, modifier = Modifier.fillMaxWidth().height(8.dp))
                Text("${(link.otaProgress * 100).toInt()} %  – håll telefonen nära och appen öppen", fontSize = 13.sp)
            }
            Button(
                onClick = { scope.launch { link.updateFirmware() } },
                enabled = link.connected && info != null && !updating,
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text(
                    if (ver != null && link.latestFw > 0 && ver >= link.latestFw) "Senaste versionen – installera igen"
                    else "Uppdatera fjärrkontrollen"
                )
            }
        }
    }
}


@Composable
fun AppUpdateCard() {
    val ctx = LocalContext.current
    val link = RemoteLink
    val mine = remember { AppUpdate.installed(ctx) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { link.checkLatest() }
    val newer = link.latestFw > mine
    val act = ctx as? android.app.Activity
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Appen", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Den här appen: version $mine", fontSize = 14.sp)
            if (link.latestFw > 0) Text(
                if (newer) "Ny version ${link.latestFw} finns" else "Du har den senaste versionen",
                fontSize = 14.sp, fontWeight = if (newer) FontWeight.Bold else FontWeight.Normal
            )
            if (AppUpdate.busy && AppUpdate.progress >= 0)
                androidx.compose.material3.LinearProgressIndicator(progress = { AppUpdate.progress / 100f }, modifier = Modifier.fillMaxWidth())
            AppUpdate.msg?.let { Text(it, fontSize = 14.sp) }
            if (newer) Button(onClick = { act?.let { AppUpdate.start(it) } }, enabled = !AppUpdate.busy && act != null,
                modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Uppdatera appen till ${link.latestFw}") }
            TextButton(onClick = { scope.launch { link.checkLatest(); AppUpdate.msg = null } }, enabled = !AppUpdate.busy) { Text("Sök efter ny version") }
            Text("Appen hämtar uppdateringen själv och Android frågar sedan om du vill installera.", fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
        }
    }
}


@Composable
fun QuietCard(prefs: AppPrefs) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var on by remember { mutableStateOf(prefs.quietOn) }
    var from by remember { mutableStateOf(prefs.quietFrom) }
    var to by remember { mutableStateOf(prefs.quietTo) }
    var days by remember { mutableStateOf(prefs.quietDays) }
    var speak by remember { mutableStateOf(prefs.quietSpeak) }
    var mode by remember { mutableStateOf(prefs.quietMode) }
    var preset by remember { mutableStateOf(prefs.quietPreset) }
    var text by remember { mutableStateOf(prefs.quietText) }
    var recording by remember { mutableStateOf<android.media.MediaRecorder?>(null) }
    var hasRec by remember { mutableStateOf(java.io.File(ctx.filesDir, "quiet.m4a").exists()) }
    val file = java.io.File(ctx.filesDir, "quiet.m4a")
    fun fmt(m: Int) = "%02d:%02d".format(m / 60, m % 60)
    fun pick(cur: Int, set: (Int) -> Unit) {
        android.app.TimePickerDialog(ctx, { _, h, mi -> set(h * 60 + mi) }, cur / 60, cur % 60, true).show()
    }
    fun startRec() {
        try {
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(ctx) else android.media.MediaRecorder()
            r.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
            r.setOutputFile(file.absolutePath)
            r.prepare(); r.start(); recording = r
        } catch (e: Exception) { DebugLog.log("Inspelning misslyckades: ${e.message}") }
    }
    fun stopRec() {
        try { recording?.stop() } catch (_: Exception) {}
        try { recording?.release() } catch (_: Exception) {}
        recording = null; hasRec = file.exists() && file.length() > 0
        prefs.quietMode = 2; mode = 2
    }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) startRec() }
    fun playTest() {
        if (mode == 2 && hasRec) {
            try { val mp = android.media.MediaPlayer(); mp.setDataSource(file.absolutePath)
                mp.setOnCompletionListener { it.release() }; mp.prepare(); mp.start() } catch (_: Exception) {}
        } else {
            lateinit var t: android.speech.tts.TextToSpeech
            t = android.speech.tts.TextToSpeech(ctx) { st ->
                if (st == android.speech.tts.TextToSpeech.SUCCESS) {
                    t.language = java.util.Locale("sv", "SE"); applyTts(t, prefs); t.speak(prefs.quietMsg, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "t")
                }
            }
        }
    }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SwitchRow("Ignorera knapptryck vissa tider", on) { on = it; prefs.quietOn = it }
            if (on) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pick(from) { from = it; prefs.quietFrom = it } },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Från ${fmt(from)}") }
                    OutlinedButton(onClick = { pick(to) { to = it; prefs.quietTo = it } },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Till ${fmt(to)}") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("M", "T", "O", "T", "F", "L", "S").forEachIndexed { i, n ->
                        val sel = days and (1 shl i) != 0
                        (if (sel) Button(onClick = { days = days xor (1 shl i); prefs.quietDays = days },
                            contentPadding = PaddingValues(0.dp), modifier = Modifier.weight(1f).heightIn(min = 44.dp)) { Text(n) }
                        else OutlinedButton(onClick = { days = days xor (1 shl i); prefs.quietDays = days },
                            contentPadding = PaddingValues(0.dp), modifier = Modifier.weight(1f).heightIn(min = 44.dp)) { Text(n) })
                    }
                }
                var quarter by remember { mutableStateOf(prefs.quietQuarter) }
                SwitchRow("Säg klockan var 15:e minut under tiden", quarter) { quarter = it; prefs.quietQuarter = it }
                SwitchRow("Säg något när någon trycker", speak) { speak = it; prefs.quietSpeak = it }
                if (speak) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Färdig fras", "Egen text", "Inspelad").forEachIndexed { i, n ->
                            (if (mode == i) Button(onClick = { mode = i; prefs.quietMode = i },
                                contentPadding = PaddingValues(4.dp), modifier = Modifier.weight(1f).heightIn(min = 44.dp)) { Text(n, fontSize = 13.sp) }
                            else OutlinedButton(onClick = { mode = i; prefs.quietMode = i },
                                contentPadding = PaddingValues(4.dp), modifier = Modifier.weight(1f).heightIn(min = 44.dp)) { Text(n, fontSize = 13.sp) })
                        }
                    }
                    when (mode) {
                        0 -> QUIET_PRESETS.forEachIndexed { i, s ->
                            Row(verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                                    .clickable { preset = i; prefs.quietPreset = i }) {
                                Text(if (preset == i) "●" else "○", modifier = Modifier.padding(end = 8.dp))
                                Text(s, fontSize = 15.sp)
                            }
                        }
                        1 -> Text("Skriv {tid} där klockslaget ska sägas och {till} där sluttiden ska sägas.", fontSize = 13.sp)
                        else -> {}
                    }
                    when (mode) {
                        0 -> {}
                        1 -> OutlinedTextField(value = text, onValueChange = { text = it; prefs.quietText = it },
                            label = { Text("Text som sägs") }, modifier = Modifier.fillMaxWidth())
                        else -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (recording == null)
                                    Button(onClick = {
                                        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRec()
                                        else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(if (hasRec) "Spela in igen" else "Spela in") }
                                else
                                    Button(onClick = { stopRec() }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Stoppa ● spelar in") }
                            }
                            if (!hasRec && recording == null) Text("Ingen inspelning ännu. Då används den färdiga frasen.", fontSize = 13.sp)
                        }
                    }
                    OutlinedButton(onClick = { playTest() }, enabled = recording == null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Provlyssna") }
                }
                Text("Gäller bara den här telefonen. Tider som går över midnatt räknas från dagen de börjar.", fontSize = 13.sp)
            }
        }
    }
}


/** Färgerna på de utskrivna knapparna på handfjärren (knapp 1–5), så appen visar samma färg som knappen. */
val HAND_COLORS = listOf(0xFFC0C0C0, 0xFF5B6CC8, 0xFFF2C230, 0xFFE03030, 0xFF1E1E1E)
val HAND_COLOR_NAMES = listOf("grå", "blå", "gul", "röd", "svart")


/** Val av röst och talhastighet för all uppläsning (tid, batteri, flygplan, låttitlar). */
@Composable
fun VoiceCard(prefs: AppPrefs) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var voices by remember { mutableStateOf<List<android.speech.tts.Voice>>(emptyList()) }
    var sel by remember { mutableStateOf(prefs.ttsVoice) }
    var rate by remember { mutableStateOf(prefs.ttsRate) }
    var open by remember { mutableStateOf(false) }
    val tts = remember { arrayOfNulls<android.speech.tts.TextToSpeech>(1) }
    DisposableEffect(Unit) {
        val t = android.speech.tts.TextToSpeech(ctx) { st ->
            if (st == android.speech.tts.TextToSpeech.SUCCESS) {
                val list = try { tts[0]?.voices?.filter { it.locale.language == "sv" }?.sortedBy { it.name } ?: emptyList() } catch (_: Exception) { emptyList() }
                voices = list
            }
        }
        tts[0] = t
        onDispose { t.shutdown() }
    }
    fun say(text: String) {
        val t = tts[0] ?: return
        t.language = java.util.Locale("sv", "SE")
        applyTts(t, prefs)
        t.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "voicecard")
    }
    fun label(v: android.speech.tts.Voice, i: Int): String {
        val q = if (v.quality >= android.speech.tts.Voice.QUALITY_HIGH) " (hög kvalitet)" else ""
        val net = if (v.isNetworkConnectionRequired) " (kräver nät)" else ""
        return "Röst ${i + 1}$q$net"
    }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hastighet: ${"%.1f".format(rate)}×", fontSize = 15.sp)
            Slider(value = rate, onValueChange = { rate = it; prefs.ttsRate = it }, valueRange = 0.6f..1.5f)
            OutlinedButton(onClick = { open = !open }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                val idx = voices.indexOfFirst { it.name == sel }
                Text(if (idx >= 0) label(voices[idx], idx) else "Telefonens standardröst")
            }
            if (open) {
                OutlinedButton(onClick = { sel = null; prefs.ttsVoice = null; open = false; say("Det här är telefonens standardröst.") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Telefonens standardröst") }
                voices.forEachIndexed { i, v ->
                    OutlinedButton(onClick = { sel = v.name; prefs.ttsVoice = v.name; open = false; say("Hej, så här låter den här rösten.") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(label(v, i)) }
                }
                if (voices.isEmpty()) Text("Hittade inga svenska röster. Installera fler under telefonens röstinställningar.", fontSize = 14.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { say("Närmaste flygplan är ett flygplan från SAS, Airbus A320. Klockan är halv tre.") },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Prova") }
                OutlinedButton(onClick = {
                    try { ctx.startActivity(android.content.Intent("com.android.settings.TTS_SETTINGS").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {
                        try { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
                    }
                }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Fler röster") }
            }
        }
    }
}


/** Samtal: svara med play-knappen och läs upp vem som ringer. Kräver några tillstånd en gång. */
@Composable
fun CallCard(prefs: AppPrefs) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val perms = arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS,
        Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
    fun missing() = perms.filter { ctx.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
    var miss by remember { mutableStateOf(missing()) }
    var answer by remember { mutableStateOf(prefs.callAnswer) }
    var speak by remember { mutableStateOf(prefs.callSpeak) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { miss = missing() }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SwitchRow("Svara med play-knappen", answer) { answer = it; prefs.callAnswer = it }
            SwitchRow("Läs upp vem som ringer", speak) { speak = it; prefs.callSpeak = it }
            Note("Kort tryck svarar. Långt tryck avvisar eller lägger på.")
            if (miss.isNotEmpty()) {
                Text("Android behöver ditt tillstånd för att appen ska kunna svara och se vem som ringer.", fontSize = 14.sp)
                Button(onClick = { launcher.launch(perms) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Ge tillstånd") }
            } 
        }
    }
}
