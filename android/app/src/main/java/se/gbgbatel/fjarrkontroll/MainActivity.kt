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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
        setContent { AppTheme { App() } }
    }

    override fun onResume() {
        super.onResume()
        RemoteLink.resumeTick++
    }
}

private val DeviceBg = Color(0xFF111318)
private val Ok = Color(0xFF1F9D55)
private val Bad = Color(0xFFD22B2B)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme())
        darkColorScheme(primary = Color(0xFF5B92FF), background = Color(0xFF0D0F13), surface = Color(0xFF0D0F13))
    else
        lightColorScheme(primary = Color(0xFF0A5CFF), background = Color(0xFFF4F5F7), surface = Color(0xFFF4F5F7))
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
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val link = RemoteLink
    val buttons = remember { mutableStateListOf(*DEFAULTS.toTypedArray()) }
    val pkgs = remember { mutableStateListOf<String?>(*Array(5) { link.prefs.pkg(it) }) }
    var speech by remember { mutableStateOf(link.prefs.speech) }
    var serviceOn by remember { mutableStateOf(link.prefs.serviceOn) }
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
    val allOk = btOk && notifOk && listenerOk && overlayOk && batteryOk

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

    LaunchedEffect(link.connected) {
        if (link.connected) {
            try {
                parseConfig(link.ble.read()).forEachIndexed { i, b -> if (b != null && i < 5) buttons[i] = b }
            } catch (e: Throwable) { link.report("Kunde inte läsa knapparna: ${e.message}", true) }
        }
    }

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
                    if (link.battery >= 0) Text("Batteri: ${link.battery} %", fontSize = 14.sp)
                    Text(link.status, fontSize = 14.sp,
                        color = if (link.statusIsError) Bad else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                    SwitchRow("Fjärrkontrollen aktiv", serviceOn, enabled = btOk) {
                        serviceOn = it
                        if (it) link.startService(ctx) else link.stopService(ctx)
                    }
                    SwitchRow("Läs upp app och titel", speech) { speech = it; link.prefs.speech = it }
                }
            }
        }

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

        item { DevicePreview(buttons) }

        items(5) { i ->
            ButtonCard(
                index = i,
                b = buttons[i],
                appLabel = pkgs[i]?.let { p -> apps.firstOrNull { it.pkg == p }?.label ?: p },
                connected = link.connected,
                onChange = { buttons[i] = it },
                onPickApp = { pickerFor = i },
                onTest = { scope.launch { link.actions.selectButton(i) } },
                onSave = { saveButton(i) }
            )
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
                "Valet av app sparas direkt i telefonen. Namn och färger visas på fjärrkontrollens skärm.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
            )
        }
    }

    if (pickerFor >= 0) {
        AppPicker(apps, onDismiss = { pickerFor = -1 }) { entry ->
            val i = pickerFor
            pkgs[i] = entry.pkg
            link.prefs.setPkg(i, entry.pkg)
            buttons[i] = buttons[i].copy(label = cleanLabel(entry.label))
            pickerFor = -1
            if (link.connected) saveButton(i)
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
        buttons.forEach { b ->
            Box(
                Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(10.dp)).background(rgb(b.color)),
                contentAlignment = Alignment.Center
            ) { Text(b.label, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp) }
        }
    }
}

@Composable
fun ButtonCard(
    index: Int,
    b: QuickButton,
    appLabel: String?,
    connected: Boolean,
    onChange: (QuickButton) -> Unit,
    onPickApp: () -> Unit,
    onTest: () -> Unit,
    onSave: () -> Unit,
) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(rgb(b.color)),
                    contentAlignment = Alignment.Center
                ) { Text("${index + 1}", color = Color.White, fontWeight = FontWeight.ExtraBold) }
                OutlinedTextField(
                    value = b.label,
                    onValueChange = { onChange(b.copy(label = cleanLabel(it))) },
                    label = { Text("Namn på skärmen") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedButton(onClick = onPickApp, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Text("App: ${appLabel ?: "ingen vald"}", modifier = Modifier.weight(1f))
                Text("▾")
            }

            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                OutlinedButton(onClick = onTest, enabled = appLabel != null, modifier = Modifier.weight(1f).height(46.dp)) { Text("Testa") }
                Button(onClick = onSave, enabled = connected, modifier = Modifier.weight(1f).height(46.dp)) { Text("Spara") }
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
