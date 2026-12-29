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
private val Ok = Color(0xFF1F9D55)
private val Bad = Color(0xFFD22B2B)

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

    LaunchedEffect(Unit) { link.checkLatest(); AppUpdate.toastIfNewer(ctx) }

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

    LazyColumn(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Fjärrkontroll", fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
            Text(
                "Varje knapp öppnar en app och startar uppspelningen. Play/paus och nästa styr alltid den app som valdes senast.",
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
            )
        }

        item { AudiobookEntryCard(openBooks) }

        // ---- Status och huvudbrytare ----
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(if (link.connected) Ok else Color(0xFFF0A01E)))
                        Text(
                            if (link.connected) "  Ansluten till fjärrkontrollen" else "  Inte ansluten",
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
                        )
                    }
                    if (link.battery >= 0) Text("Batteri: ${link.battery} %" + (if (link.charging) " – laddar ⚡" else ""), fontSize = 14.sp)
                    Text("Senaste knapptryck: ${link.lastEvent.ifBlank { "inget än" }}", fontSize = 14.sp)
                    Text(link.status, fontSize = 14.sp,
                        color = if (link.statusIsError) Bad else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                    Text(link.remoteLabel?.let { "Vald fjärrkontroll: $it" } ?: "Ingen fjärrkontroll vald i appen", fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (link.connected)
                            OutlinedButton(onClick = { link.disconnectNow() }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Koppla från") }
                        else
                            Button(onClick = { serviceOn = true; link.connectNow(ctx) }, enabled = btOk, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Anslut nu") }
                        OutlinedButton(onClick = { serviceOn = true; scope.launch { link.chooseRemote(ctx) } }, enabled = btOk,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(if (link.remoteLabel != null) "Byt fjärrkontroll" else "Välj fjärrkontroll") }
                    }
                    SwitchRow("Anslut automatiskt", autoConnect) {
                        autoConnect = it; link.prefs.autoConnect = it
                        if (it) link.userDisconnected = false
                    }
                    if (!autoConnect && !link.connected) Text("Ansluter bara när du trycker Anslut nu, och tills du trycker Koppla från.", fontSize = 13.sp)
                    if (link.remoteLabel != null && !link.connected)
                        TextButton(onClick = { link.forgetRemote() }) { Text("Glöm vald fjärrkontroll") }
                    SwitchRow("Fjärrkontrollen aktiv", serviceOn, enabled = btOk) {
                        serviceOn = it
                        if (it) link.startService(ctx) else link.stopService(ctx)
                    }
                    if (link.fwInfo?.startsWith("xiao") == true) {
                        Text("Batterimätning: visar den för lågt när batteriet är fullt? Ladda tills laddlampan på XIAO:n slocknar och tryck sedan på Kalibrera.", fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { scope.launch { try { link.ble.write("BATFULL"); link.report("Batteriet kalibrerat som fullt (4,20 V)") } catch (e: Throwable) { link.report("Kunde inte kalibrera: ${e.message}", true) } } },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Kalibrera fullt") }
                            TextButton(onClick = { scope.launch { try { link.ble.write("BATRESET"); link.report("Batterikalibreringen återställd") } catch (e: Throwable) {} } },
                                modifier = Modifier.heightIn(min = 48.dp)) { Text("Återställ") }
                        }
                    }
                    SwitchRow("Läs upp app och titel", speech) { speech = it; link.prefs.speech = it }
                    var wakeScreen by remember { mutableStateOf(link.prefs.wakeScreen) }
                    SwitchRow("Tänd skärmen för alla knappar", wakeScreen) { wakeScreen = it; link.prefs.wakeScreen = it }
                    Text(if (wakeScreen) "Appar kan öppnas även om telefonen är låst med svep eller Smart Lock."
                        else "Skärmen tänds aldrig. Är telefonen låst spelar appen i bakgrunden utan att öppnas.", fontSize = 13.sp)
                }
            }
        }

        // ---- Förbjudna tider ----
        item { CallCard(link.prefs) }
        item { VoiceCard(link.prefs) }
        item { QuietCard(link.prefs) }

        // ---- Engångsinställning ----
        if (!allOk) item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Inställning (görs en gång)", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    CheckRow("Bluetooth", btOk) { permLauncher.launch(btPermissions()) }
                    if (Build.VERSION.SDK_INT >= 33)
                        CheckRow("Notiser", notifOk) { permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
                    CheckRow("Åtkomst till aviseringar (styra uppspelning)", listenerOk) {
                        openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, false)
                    }
                    CheckRow("Visa över andra appar (öppna appar)", overlayOk) {
                        openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
                    }
                    CheckRow("Tillgänglighet: starta spellistor och böcker från länk", clickerOk) {
                        openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS, false)
                    }
                    CheckRow("Batteri: obegränsad", batteryOk) {
                        openSettings(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true)
                    }
                    Text(
                        "Är \"Åtkomst till aviseringar\" gråmarkerad? Gå till Inställningar → Appar → Fjärrkontroll → ⋮ (uppe till höger) → Tillåt begränsade inställningar, och försök igen.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    )
                }
            }
        }

        // ---- Låst telefon ----
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("När telefonen är låst", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(
                        "Play/paus, nästa, volym, klocka och samtal fungerar alltid. Med PIN-lås startar app-knapparna " +
                            "uppspelningen i bakgrunden utan att öppna appen. Vill du att appar och länkar öppnas som vanligt: " +
                            "lägg till fjärrkontrollen som betrodd enhet, så hålls telefonen upplåst medan den är ansluten.",
                        fontSize = 14.sp
                    )
                    Text(
                        "Samsung: Inställningar → Låsskärm och AOD → Extend Unlock (Smart Lock) → Betrodda enheter → Lägg till → Fjärrkontroll.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    )
                    OutlinedButton(onClick = {
                        try { ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (_: Exception) {
                            ctx.startActivity(Intent(Settings.ACTION_SETTINGS))
                        }
                    }) { Text("Öppna låsinställningar") }
                }
            }
        }

        item { AppUpdateCard() }

        item { FirmwareCard(scope) }

        // ---- Felsökning ----
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Felsökning", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("Tryck på knappen på fjärren som inte fungerar, och dela sedan loggen.", fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = {
                            val v = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "?" }
                            val t = "Fjärrkontroll $v – logg\n" + DebugLog.text()
                            ctx.startActivity(Intent.createChooser(
                                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Dela logg"))
                        }, modifier = Modifier.weight(1f)) { Text("Dela logg") }
                        OutlinedButton(onClick = { DebugLog.clear(); link.report("Loggen rensad") }, modifier = Modifier.weight(1f)) { Text("Rensa") }
                    }
                }
            }
        }

        item { DevicePreview(buttons) }

        // ---- Mediaknappar (av/på) ----
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Text("Mediaknappar", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(if (link.fwInfo?.startsWith("xiao") == true) "Stäng av de mediaknappar du inte vill använda. En avstängd knapp gör ingenting." else "Stäng av de du inte använder. Utan mediaknappar får snabbknapparna hela skärmen.", fontSize = 14.sp)
                    listOf("Föregående", "Play/paus", "Nästa", "Volym ner", "Volym upp").forEachIndexed { i, t ->
                        SwitchRow(t, (mediaMask shr i) and 1 == 1, enabled = link.connected) { on ->
                            mediaMask = if (on) mediaMask or (1 shl i) else mediaMask and (1 shl i).inv()
                            val m = mediaMask
                            scope.launch {
                                try { link.ble.write("MEDIA $m"); link.report("Mediaknapparna uppdaterade") }
                                catch (e: Throwable) { link.report("Kunde inte spara: ${e.message}", true) }
                            }
                        }
                    }
                    if (!link.connected) Text("Anslut fjärrkontrollen för att ändra.", fontSize = 13.sp)
                }
            }
        }

        // ---- Vibrator (bara handfjärren) ----
        if (link.fwInfo?.startsWith("xiao") == true) item {
            fun sendVib() { val c = "VIB ${if (vibOn) 1 else 0} ${vibStr.toInt()} ${vibMs.toInt()}"
                scope.launch { try { link.ble.write(c); link.report("Vibratorn sparad") } catch (e: Throwable) { link.report("Kunde inte spara: ${e.message}", true) } } }
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Text("Vibrator", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("Kort vibration vid tryck, längre vid långt tryck och vid anslutning. Fjärren provvibrerar när du släpper reglaget.", fontSize = 14.sp)
                    SwitchRow("Vibrera", vibOn, enabled = link.connected) { vibOn = it; sendVib() }
                    Text("Styrka: ${vibStr.toInt()} %", fontSize = 14.sp)
                    Slider(value = vibStr, onValueChange = { vibStr = it }, valueRange = 30f..100f, enabled = link.connected && vibOn, onValueChangeFinished = { sendVib() })
                    Text("Längd vid tryck: ${vibMs.toInt()} ms (långt tryck ${(vibMs * 4).toInt()} ms)", fontSize = 14.sp)
                    Slider(value = vibMs, onValueChange = { vibMs = it }, valueRange = 10f..150f, enabled = link.connected && vibOn, onValueChangeFinished = { sendVib() })
                    OutlinedButton(onClick = { scope.launch { try { link.ble.write("VIBTEST") } catch (e: Throwable) { link.report("Kunde inte prova: ${e.message}", true) } } }, enabled = link.connected && vibOn) { Text("Prova kort och långt") }
                    if (!link.connected) Text("Anslut fjärrkontrollen för att ändra.", fontSize = 13.sp)
                }
            }
        }

        items(5) { i ->
            ButtonCard(
                index = i,
                b = buttons[i],
                actionText = acts[i].describe(::appName),
                longText = longText(i),
                hasAction = acts[i].type != ActionType.NONE,
                connected = link.connected,
                onChange = { buttons[i] = it },
                onPickAction = { typePickerFor = i },
                onPickLong = { typePickerFor = 5 + i },
                onTest = { scope.launch { link.actions.selectButton(i) } },
                onTestLong = { scope.launch { link.actions.longPress("B${i + 1}") } },
                wakeInit = link.prefs.wake("B${i + 1}"),
                onWake = { link.prefs.setWake("B${i + 1}", it) },
                hasScreen = link.fwInfo?.startsWith("xiao") != true,
                onSave = { saveButton(i) }
            )
        }

        // ---- Långt tryck på mediaknapparna ----
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Långt tryck på play, nästa och föregående", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(
                        "Håll inne knappen i 0,6 s. Handkontrollen vibrerar en längre stund" + (if (link.fwInfo?.startsWith("xiao") == true) ". " else ", på skärmfjärren får knappen en vit ram. ") +
                            "Gäller även knapp 1–5 ovan. Volymknapparna har inget långt tryck.",
                        fontSize = 14.sp
                    )
                    listOf("PLAY", "NEXT", "PREV").forEach { slot ->
                        val k = LONG_SLOTS.indexOf(slot)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(longSlotName(slot).replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { scope.launch { link.actions.longPress(slot) } }) { Text("Testa långt") }
                        }
                        OutlinedButton(onClick = { typePickerFor = 5 + k }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                            Text(longText(k), modifier = Modifier.weight(1f))
                            Text("▾")
                        }
                    }
                }
            }
        }

        item {
            Button(
                onClick = {
                    scope.launch {
                        try {
                            for (i in 0 until 5) link.ble.write("SET ${i + 1};${buttons[i].toLine()}")
                            link.report("Alla knappar sparade på fjärrkontrollen.")
                        } catch (e: Throwable) { link.report("Kunde inte spara: ${e.message}", true) }
                    }
                },
                enabled = link.connected, modifier = Modifier.fillMaxWidth().height(50.dp)
            ) { Text("Spara namn och färger på fjärrkontrollen") }
            Spacer(Modifier.height(8.dp))
            Text(
                "Knapparnas funktion sparas direkt i telefonen. Namn och färger visas på fjärrkontrollens skärm.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
            )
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
                    if (Audiobook.library(ctx).isEmpty()) link.report("Lägg först till en ljudbok under Ljudböcker högst upp, välj sedan funktionen igen.", true)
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
        ChoiceDialog("Vilken ljudbok?", listOf("Senast spelade") + lib.map { it.title }, onDismiss = { bookFor = -1 }) { k ->
            val i = bookFor
            bookFor = -1
            if (k == 0) assign(i, ButtonAction(ActionType.AUDIOBOOK, "", "senast spelade"))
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
        Text(text, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
fun CheckRow(text: String, ok: Boolean, onFix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(if (ok) "✓" else "✗", color = if (ok) Ok else Bad, fontWeight = FontWeight.Bold, fontSize = 18.sp,
            modifier = Modifier.padding(end = 10.dp))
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
fun ButtonCard(
    index: Int,
    b: QuickButton,
    actionText: String,
    longText: String,
    hasAction: Boolean,
    connected: Boolean,
    onChange: (QuickButton) -> Unit,
    onPickAction: () -> Unit,
    onPickLong: () -> Unit,
    onTest: () -> Unit,
    onTestLong: () -> Unit,
    wakeInit: Boolean,
    onWake: (Boolean) -> Unit,
    hasScreen: Boolean,
    onSave: () -> Unit,
) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(if (hasScreen) rgb(b.color) else Color(HAND_COLORS.getOrElse(index) { 0xFF888888 }.toInt())),
                    contentAlignment = Alignment.Center
                ) { Text("${index + 1}", color = Color.White, fontWeight = FontWeight.ExtraBold) }
                if (hasScreen) OutlinedTextField(
                    value = b.label,
                    onValueChange = { onChange(b.copy(label = cleanLabel(it))) },
                    label = { Text("Namn på skärmen") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                ) else Text("Knapp ${index + 1} – ${HAND_COLOR_NAMES.getOrElse(index) { "" }}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }

            if (hasScreen) SwitchRow("Visa på skärmen", !b.hidden) { show ->
                onChange(b.copy(mod = if (show) b.mod and MOD_HIDDEN.inv() else b.mod or MOD_HIDDEN))
            }

            OutlinedButton(onClick = onPickAction, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Text(actionText, modifier = Modifier.weight(1f))
                Text("▾")
            }
            OutlinedButton(onClick = onPickLong, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Text("Långt tryck: $longText", modifier = Modifier.weight(1f))
                Text("▾")
            }

            var wake by remember { mutableStateOf(wakeInit) }
            SwitchRow("Tänd skärmen och lås upp", wake) { wake = it; onWake(it) }
            Text(if (wake) "Gäller kort och långt tryck. Fungerar med svep-lås eller Smart Lock, inte med PIN."
                else "Skärmen tänds inte. Är telefonen låst spelar appen i bakgrunden.", fontSize = 13.sp)

            if (hasScreen) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PALETTE.forEach { c ->
                    val selected = (c and 0xFFFFFF) == (b.color and 0xFFFFFF)
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(rgb(c))
                            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                            .clickable { onChange(b.copy(color = c)) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onTest, enabled = hasAction, modifier = Modifier.weight(1f).height(46.dp)) { Text("Testa") }
                OutlinedButton(onClick = onTestLong, modifier = Modifier.weight(1f).height(46.dp)) { Text("Testa långt") }
                if (hasScreen) Button(onClick = onSave, enabled = connected, modifier = Modifier.weight(1f).height(46.dp)) { Text("Spara") }
            }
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
            Text("Förbjudna tider", fontWeight = FontWeight.Bold, fontSize = 18.sp)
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
            Text("Röst", fontWeight = FontWeight.Bold, fontSize = 18.sp)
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
            Text("Samtal", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            SwitchRow("Svara med play-knappen (långt tryck avvisar eller lägger på)", answer) { answer = it; prefs.callAnswer = it }
            SwitchRow("Läs upp vem som ringer", speak) { speak = it; prefs.callSpeak = it }
            if (miss.isNotEmpty()) {
                Text("Android behöver ditt tillstånd för att appen ska kunna svara och se vem som ringer.", fontSize = 14.sp)
                Button(onClick = { launcher.launch(perms) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Ge tillstånd") }
            } else Text("Tillstånd finns.", fontSize = 14.sp)
        }
    }
}
