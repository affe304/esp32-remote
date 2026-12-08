package se.gbgbatel.fjarrkontroll

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Sparade inställningar i telefonen: vilken app varje knapp startar m.m. */
class AppPrefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("fjarrkontroll", Context.MODE_PRIVATE)

    fun pkg(i: Int): String? = p.getString("pkg$i", null)
    fun setPkg(i: Int, pkg: String?) = p.edit().putString("pkg$i", pkg).apply()

    /** Knappens funktion. Äldre inställningar (bara app) räknas som "Öppna app". */
    fun action(i: Int): ButtonAction =
        ButtonAction.parse(p.getString("act$i", null))
            ?: pkg(i)?.let { ButtonAction(ActionType.APP, it) }
            ?: ButtonAction(ActionType.NONE)

    fun setAction(i: Int, a: ButtonAction) {
        p.edit().putString("act$i", a.serialize()).apply()
        if (a.type == ActionType.APP) setPkg(i, a.param)
    }

    /** Långt tryck på en knapp (LONG_SLOTS). null = samma som kort tryck. */
    fun longAction(slot: String): ButtonAction? = ButtonAction.parse(p.getString("long_$slot", null))

    fun setLongAction(slot: String, a: ButtonAction?) {
        if (a == null) p.edit().remove("long_$slot").apply() else p.edit().putString("long_$slot", a.serialize()).apply()
    }

    var speech: Boolean
        get() = p.getBoolean("speech", true)
        set(v) = p.edit().putBoolean("speech", v).apply()

    var serviceOn: Boolean
        get() = p.getBoolean("serviceOn", false)
        set(v) = p.edit().putBoolean("serviceOn", v).apply()

    var currentPkg: String?
        get() = p.getString("current", null)
        set(v) = p.edit().putString("current", v).apply()
}

/** Gemensamt tillstånd för appen och bakgrundstjänsten (en enda Bluetooth-anslutning). */
object RemoteLink {
    lateinit var ble: BleClient
        private set
    lateinit var prefs: AppPrefs
        private set
    lateinit var actions: MediaActions
        private set

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var connected by mutableStateOf(false)
    var status by mutableStateOf("Inte ansluten")
    var statusIsError by mutableStateOf(false)
    var resumeTick by mutableStateOf(0)
    var battery by mutableStateOf(-1)
    var lastEvent by mutableStateOf("")

    // Firmware i fjärrkontrollen
    var fwInfo by mutableStateOf<String?>(null)      // "fnk0104s;8" eller null (äldre firmware)
    var latestFw by mutableStateOf(-1)
    var otaProgress by mutableStateOf(-1f)            // 0..1 under uppdatering
    private var otaEvent: CompletableDeferred<String>? = null
    private const val RELEASE = "https://github.com/affe304/esp32-remote/releases/latest/download/"

    fun init(ctx: Context) {
        if (::ble.isInitialized) return
        val app = ctx.applicationContext
        ble = BleClient(app)
        prefs = AppPrefs(app)
        actions = MediaActions(app, prefs)
        ble.onDisconnected = { connected = false; report("Fjärrkontrollen sover eller är utom räckhåll – ansluter när en knapp trycks.") }
        ble.onEvent = { evt ->
            if (evt.startsWith("OTA ")) {
                otaEvent?.complete(evt)
            } else {
                lastEvent = evt + "  (" + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale("sv", "SE")).format(java.util.Date()) + ")"
                scope.launch { actions.handle(evt) }
            }
        }
    }

    /** Söker efter en fjärrkontroll som annonserar och parkopplar den med den här telefonen. */
    suspend fun pairNew() {
        if (!ble.isEnabled) { report("Bluetooth är avstängt.", true); return }
        report("Söker fjärrkontroll… tryck på en knapp på fjärren för att väcka den.")
        val dev = ble.scan(15_000)
        if (dev == null) {
            report("Hittade ingen fjärrkontroll. Är den på? En fjärr som redan är ansluten till en annan telefon syns inte.", true)
            return
        }
        if (dev.bondState == android.bluetooth.BluetoothDevice.BOND_BONDED) { report("${dev.name ?: "Fjärrkontrollen"} är redan parkopplad."); return }
        report("Parkopplar ${dev.name ?: "fjärrkontrollen"}… godkänn i rutan som visas.")
        runCatching { dev.createBond() }.onFailure { report("Kunde inte parkoppla: ${it.message}", true) }
    }

    fun report(msg: String, err: Boolean = false) { status = msg; statusIsError = err; DebugLog.log((if (err) "FEL: " else "") + msg) }

    /** Försöker ansluta till fjärrkontrollen en gång. */
    suspend fun connectOnce(): Boolean {
        if (!ble.isEnabled) { report("Bluetooth är avstängt.", true); return false }
        // Bara fjärrkontroller som är parkopplade med just den här telefonen. Tidigare söktes annars
        // vilken fjärr som helst upp, och då styrde en fjärr två telefoner samtidigt.
        val candidates = ble.bondedRemotes()
        if (candidates.isEmpty()) {
            report("Ingen fjärrkontroll är parkopplad med den här telefonen. Tryck på Parkoppla fjärrkontroll, eller parkoppla den under Bluetooth i telefonens inställningar.", true)
            kotlinx.coroutines.delay(5_000)
            return false
        }
        var last: Throwable? = null
        for (dev in candidates) {
            if (!connected) report("Väntar på ${dev.name ?: "fjärrkontrollen"} (tryck på en knapp för att väcka den)…")
            try {
                ble.connect(dev)
                try { ble.enableEvents() } catch (e: Throwable) { last = e }
                connected = true
                fwInfo = runCatching { ble.readVersion() }.getOrNull()
                report(if (last == null) "Ansluten. Knapparna styrs av appen." else (last.message ?: "Ansluten"), last != null)
                return true
            } catch (e: Throwable) { last = e }
        }
        if (last is kotlinx.coroutines.TimeoutCancellationException || last?.message?.contains("bröts") == true)
            report("Fjärrkontrollen sover eller är utom räckhåll – ansluter när en knapp trycks.")
        else report(last?.message ?: "Kunde inte ansluta", true)
        return false
    }

    private suspend fun download(url: String): ByteArray = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = true
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        try {
            if (c.responseCode != 200) throw java.io.IOException("Hämtning misslyckades (${c.responseCode})")
            c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    /** Hämtar vilken firmwareversion som är senast på GitHub. */
    suspend fun checkLatest() {
        latestFw = runCatching {
            Regex("\"version\"\\s*:\\s*(\\d+)").find(String(download(RELEASE + "firmware.json")))!!.groupValues[1].toInt()
        }.getOrDefault(-1)
    }

    /** Hämtar senaste firmware och skickar den till fjärrkontrollen över Bluetooth. */
    suspend fun updateFirmware() {
        val type = fwInfo?.substringBefore(';')
        if (!connected || type == null || !ble.supportsOta) {
            report("Fjärrkontrollen behöver flashas med sladd en gång till innan den kan uppdateras härifrån.", true)
            return
        }
        try {
            otaProgress = 0f
            report("Hämtar firmware…")
            val bin = download(RELEASE + "firmware-$type.bin")
            ble.highPriority()
            otaEvent = CompletableDeferred()
            ble.write("OTA BEGIN ${bin.size}")
            val begin = withTimeout(15_000) { otaEvent!!.await() }
            if (begin != "OTA READY") throw java.io.IOException("Fjärrkontrollen svarade: $begin")
            report("Skickar firmware till fjärrkontrollen…")
            val chunk = (ble.mtu - 3).coerceIn(20, 240)
            var off = 0
            while (off < bin.size) {
                val end = minOf(off + chunk, bin.size)
                ble.writeOta(bin.copyOfRange(off, end))
                off = end
                otaProgress = off.toFloat() / bin.size
            }
            otaEvent = CompletableDeferred()
            ble.write("OTA END")
            val res = withTimeout(20_000) { otaEvent!!.await() }
            if (res != "OTA OK") throw java.io.IOException("Fjärrkontrollen svarade: $res")
            report("Klart! Fjärrkontrollen startar om med den nya versionen.")
        } catch (e: Throwable) {
            runCatching { ble.write("OTA ABORT") }
            report("Uppdateringen misslyckades: ${e.message}. Försök igen.", true)
        } finally {
            otaProgress = -1f
            otaEvent = null
        }
    }

    fun startService(ctx: Context) {
        prefs.serviceOn = true
        ContextCompat.startForegroundService(ctx, Intent(ctx, RemoteService::class.java))
    }

    fun stopService(ctx: Context) {
        prefs.serviceOn = false
        ctx.stopService(Intent(ctx, RemoteService::class.java))
        ble.close()
        connected = false
        report("Tjänsten är avstängd")
    }
}
