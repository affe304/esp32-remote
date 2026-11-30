package se.gbgbatel.fjarrkontroll

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var ble: BleClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ble = BleClient(applicationContext)
        setContent { AppTheme { App(ble) } }
    }

    override fun onDestroy() {
        ble.close()
        super.onDestroy()
    }
}

private val Accent = Color(0xFF0A5CFF)
private val DeviceBg = Color(0xFF111318)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme())
        darkColorScheme(primary = Color(0xFF5B92FF), background = Color(0xFF0D0F13), surface = Color(0xFF0D0F13))
    else
        lightColorScheme(primary = Accent, background = Color(0xFFF4F5F7), surface = Color(0xFFF4F5F7))
    MaterialTheme(colorScheme = scheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}

fun rgb(c: Int) = Color(0xFF000000.toInt() or (c and 0xFFFFFF))

private fun neededPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

@Composable
fun App(ble: BleClient) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val buttons = remember { mutableStateListOf(*DEFAULTS.toTypedArray()) }
    var connected by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Inte ansluten") }
    var isError by remember { mutableStateOf(false) }
    var flashIndex by remember { mutableStateOf(-1) }

    DisposableEffect(Unit) {
        ble.onDisconnected = { connected = false; status = "Anslutningen bröts"; isError = true }
        onDispose { ble.onDisconnected = null }
    }

    fun report(msg: String, err: Boolean = false) { status = msg; isError = err }

    fun errorText(e: Throwable) = when (e) {
        is TimeoutCancellationException -> "Fjärrkontrollen svarar inte. Är den på och nära?"
        else -> e.message ?: "Okänt fel"
    }

    fun connect() = scope.launch {
        if (!ble.isEnabled) { report("Slå på Bluetooth först.", true); return@launch }
        busy = true
        try {
            report("Söker fjärrkontrollen…")
            val candidates = ble.bondedRemotes().ifEmpty { listOfNotNull(ble.scan()) }
            if (candidates.isEmpty()) throw java.io.IOException("Hittade ingen ESP32. Är den på och parkopplad?")
            var lastError: Throwable? = null
            var ok = false
            for (dev in candidates) {
                report("Ansluter till ${dev.name ?: "ESP32"}…")
                try { ble.connect(dev); ok = true; break } catch (e: Throwable) { lastError = e }
            }
            if (!ok) throw lastError ?: java.io.IOException("Kunde inte ansluta")
            parseConfig(ble.read()).forEachIndexed { i, b -> if (b != null && i < 5) buttons[i] = b }
            connected = true
            report("Ansluten. Knapparna är inlästa.")
        } catch (e: Throwable) {
            ble.close(); connected = false
            report(errorText(e), true)
        }
        busy = false
    }

    fun send(cmd: String, ok: String) = scope.launch {
        try { ble.write(cmd); report(ok) } catch (e: Throwable) { report("Fel: ${errorText(e)}", true) }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) connect() else report("Appen behöver Bluetooth-behörighet för att hitta kontrollen.", true)
    }

    fun onConnectClick() {
        val missing = neededPermissions().filter {
            ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) connect() else permLauncher.launch(missing.toTypedArray())
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Fjärrkontrollens knappar", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 32.sp)
            Text(
                "Välj namn, färg och genväg för de fem snabbvalsknapparna. Allt sparas i ESP32:an.",
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
            )
        }
        item { DevicePreview(buttons, connected, flashIndex) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { onConnectClick() }, enabled = !busy, modifier = Modifier.weight(1f).height(50.dp)) {
                    Text(if (connected) "Läs in igen" else if (busy) "Ansluter…" else "Anslut")
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            try {
                                for (i in 0 until 5) ble.write("SET ${i + 1};${buttons[i].toLine()}")
                                report("Alla fem knappar sparade.")
                            } catch (e: Throwable) { report("Fel: ${errorText(e)}", true) }
                        }
                    },
                    enabled = connected && !busy, modifier = Modifier.weight(1f).height(50.dp)
                ) { Text("Spara alla") }
            }
            Text(
                status, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp),
                color = if (isError) Color(0xFFD22B2B) else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
            )
        }
        items(5) { i ->
            ButtonCard(
                index = i,
                b = buttons[i],
                enabled = connected,
                onChange = { buttons[i] = it },
                onTest = {
                    flashIndex = i
                    send("TEST ${i + 1}", "Knapp ${i + 1} skickad till telefonen.")
                    scope.launch { kotlinx.coroutines.delay(300); flashIndex = -1 }
                },
                onSave = { send("SET ${i + 1};${buttons[i].toLine()}", "Knapp ${i + 1} sparad.") }
            )
        }
        item {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        try {
                            ble.write("RESET")
                            DEFAULTS.forEachIndexed { i, b -> buttons[i] = b }
                            report("Standardknapparna är återställda.")
                        } catch (e: Throwable) { report("Fel: ${errorText(e)}", true) }
                    }
                },
                enabled = connected, modifier = Modifier.fillMaxWidth().height(48.dp)
            ) { Text("Återställ standardknappar") }
            Spacer(Modifier.height(10.dp))
            Text(
                "Cmd-genvägarna är Androids/Samsungs inbyggda (Cmd+P öppnar standardappen för musik) och kan variera mellan telefoner. F6–F10 används med appen Key Mapper.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
            )
        }
    }
}

@Composable
fun DevicePreview(buttons: List<QuickButton>, connected: Boolean, flashIndex: Int) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(DeviceBg).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Fjarrkontroll", color = Color(0xFFCFD3DA), fontSize = 13.sp, modifier = Modifier.weight(1f))
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (connected) Color(0xFF3DDC84) else Color(0xFFF0A01E)))
            Text(
                if (connected) "  Ansluten" else "  Inte ansluten",
                color = Color(0xFFCFD3DA), fontSize = 13.sp, fontWeight = FontWeight.SemiBold
            )
        }
        buttons.forEachIndexed { i, b ->
            val c = rgb(b.color)
            Box(
                Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (i == flashIndex) c.copy(alpha = 0.5f) else c),
                contentAlignment = Alignment.Center
            ) { Text(b.label, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ButtonCard(
    index: Int,
    b: QuickButton,
    enabled: Boolean,
    onChange: (QuickButton) -> Unit,
    onTest: () -> Unit,
    onSave: () -> Unit,
) {
    val presetIdx = PRESETS.indexOfFirst { it.mod == b.mod && it.key == b.key }
    var custom by remember(index) { mutableStateOf(presetIdx < 0) }
    var presetOpen by remember { mutableStateOf(false) }
    var keyOpen by remember { mutableStateOf(false) }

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
                    label = { Text("Namn") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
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

            Box {
                OutlinedButton(onClick = { presetOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (custom || presetIdx < 0) "Genväg: ${comboName(b.mod, b.key)}" else "Genväg: ${PRESETS[presetIdx].name}",
                        modifier = Modifier.weight(1f)
                    )
                    Text("▾")
                }
                DropdownMenu(expanded = presetOpen, onDismissRequest = { presetOpen = false }) {
                    PRESETS.forEach { p ->
                        DropdownMenuItem(text = { Text(p.name) }, onClick = {
                            presetOpen = false; custom = false
                            onChange(b.copy(mod = p.mod, key = p.key))
                        })
                    }
                    DropdownMenuItem(text = { Text("Egen kombination…") }, onClick = { presetOpen = false; custom = true })
                }
            }

            if (custom) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MODS.forEach { (name, bit) ->
                        FilterChip(
                            selected = (b.mod and bit) != 0,
                            onClick = { onChange(b.copy(mod = b.mod xor bit)) },
                            label = { Text(name) }
                        )
                    }
                }
                Box {
                    OutlinedButton(onClick = { keyOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Tangent: ${keyName(b.key)}", modifier = Modifier.weight(1f))
                        Text("▾")
                    }
                    DropdownMenu(expanded = keyOpen, onDismissRequest = { keyOpen = false }) {
                        KEYS.forEach { (name, code) ->
                            DropdownMenuItem(text = { Text(name) }, onClick = { keyOpen = false; onChange(b.copy(key = code)) })
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onTest, enabled = enabled, modifier = Modifier.weight(1f).height(46.dp)) { Text("Testa") }
                Button(onClick = onSave, enabled = enabled, modifier = Modifier.weight(1f).height(46.dp)) { Text("Spara") }
            }
        }
    }
}
