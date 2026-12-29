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
/** {tid} = klockslaget nu, {till} = när fjärrkontrollen får användas igen. */
val QUIET_PRESETS = listOf(
    "Klockan är {tid}. Fjärrkontrollen är avstängd just nu och fungerar igen klockan {till}.",
    "Det är läggdags. Klockan är {tid}. Fjärrkontrollen vilar tills klockan {till}.",
    "Nu är det tyst tid. Klockan är {tid}. Du får använda fjärrkontrollen igen klockan {till}.",
    "Inte nu. Klockan är {tid}, och fjärrkontrollen är avstängd till klockan {till}. Fråga mamma eller pappa om det är viktigt.",
    "Det är skoltid. Klockan är {tid}. Fjärrkontrollen kan användas igen klockan {till}.",
    "Nu är det dags att göra något annat. Klockan är {tid}. Fjärrkontrollen är på igen klockan {till}.",
)

/** Klockslag på svenska för uppläsning: hel, kvart över, halv, kvart i. */
fun spokenTime(min: Int): String {
    val h = (min / 60) % 24; val m = min % 60
    val h12 = if (h % 12 == 0) 12 else h % 12
    val next = if ((h + 1) % 12 == 0) 12 else (h + 1) % 12
    return when (m) {
        0 -> "$h12"
        15 -> "kvart över $h12"
        30 -> "halv $next"
        45 -> "kvart i $next"
        else -> "%d %02d".format(h, m)
    }
}

class AppPrefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("fjarrkontroll", Context.MODE_PRIVATE)

    /** Senast anslutna fjärr var handfjärren utan skärm (styr vad som visas när den inte är ansluten). */
    var lastHand: Boolean
        get() = p.getBoolean("lastHand", true)
        set(v) = p.edit().putBoolean("lastHand", v).apply()

    /** Vald röst (TextToSpeech-röstens namn) och talhastighet. */
    var ttsVoice: String?
        get() = p.getString("ttsVoice", null)
        set(v) = p.edit().putString("ttsVoice", v).apply()
    /** Samtal: svara med play-knappen (långt tryck avvisar/lägger på) och läs upp vem som ringer. */
    var callAnswer: Boolean
        get() = p.getBoolean("callAnswer", true)
        set(v) = p.edit().putBoolean("callAnswer", v).apply()
    var callSpeak: Boolean
        get() = p.getBoolean("callSpeak", true)
        set(v) = p.edit().putBoolean("callSpeak", v).apply()
    var ttsRate: Float
        get() = p.getFloat("ttsRate", 1.0f)
        set(v) = p.edit().putFloat("ttsRate", v).apply()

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

    /** Fjärrkontroll som valts i appen utan parkoppling, så att telefonen inte blir ett tangentbord. */
    var remoteAddr: String?
        get() = p.getString("remote_addr", null)
        set(v) { p.edit().putString("remote_addr", v).apply() }
    var remoteName: String?
        get() = p.getString("remote_name", null)
        set(v) { p.edit().putString("remote_name", v).apply() }

    /** Anslut automatiskt när fjärren vaknar. Av = bara efter Anslut nu. */
    var autoConnect: Boolean
        get() = p.getBoolean("auto_connect", true)
        set(v) { p.edit().putBoolean("auto_connect", v).apply() }

    /** Förbjudna tider: knapptryck ignoreras och en röst säger ett meddelande i stället. */
    var quietOn: Boolean
        get() = p.getBoolean("quiet_on", false)
        set(v) = p.edit().putBoolean("quiet_on", v).apply()
    var quietFrom: Int // minuter från midnatt
        get() = p.getInt("quiet_from", 21 * 60)
        set(v) = p.edit().putInt("quiet_from", v).apply()
    var quietTo: Int
        get() = p.getInt("quiet_to", 7 * 60)
        set(v) = p.edit().putInt("quiet_to", v).apply()
    var quietDays: Int // bit 0 = måndag ... bit 6 = söndag
        get() = p.getInt("quiet_days", 127)
        set(v) = p.edit().putInt("quiet_days", v).apply()
    var quietSpeak: Boolean
        get() = p.getBoolean("quiet_speak", true)
        set(v) = p.edit().putBoolean("quiet_speak", v).apply()
    /** 0 = färdig fras, 1 = egen text, 2 = egen inspelning */
    var quietMode: Int
        get() = p.getInt("quiet_mode", 0)
        set(v) = p.edit().putInt("quiet_mode", v).apply()
    var quietPreset: Int
        get() = p.getInt("quiet_preset", 0)
        set(v) = p.edit().putInt("quiet_preset", v).apply()
    var quietText: String
        get() = p.getString("quiet_text", null) ?: ""
        set(v) = p.edit().putString("quiet_text", v).apply()
    /** Texten som sägs i läge 0 och 1. */
    val quietMsg: String
        get() {
            val t = if (quietMode == 1 && quietText.isNotBlank()) quietText
                    else QUIET_PRESETS[quietPreset.coerceIn(0, QUIET_PRESETS.size - 1)]
            val c = java.util.Calendar.getInstance()
            val now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
            return t.replace("{tid}", spokenTime(((now + 10) / 15 * 15) % 1440)).replace("{till}", spokenTime(quietTo))
        }
    /** Säg klockslaget var 15:e minut under förbjuden tid. */
    var quietQuarter: Boolean
        get() = p.getBoolean("quiet_quarter", false)
        set(v) = p.edit().putBoolean("quiet_quarter", v).apply()
    var quietMsgOld: String
        get() = p.getString("quiet_msg", null) ?: "Nu är det inte tillåtet att använda fjärrkontrollen."
        set(v) = p.edit().putString("quiet_msg", v).apply()

    /** True om nu är en förbjuden tid. Tiden kan gå över midnatt; dagen räknas från när tiden började. */
    fun isQuietNow(): Boolean {
        if (!quietOn) return false
        val c = java.util.Calendar.getInstance()
        val now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        val dow = (c.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7 // måndag = 0
        val from = quietFrom; val to = quietTo
        fun day(d: Int) = quietDays and (1 shl ((d % 7 + 7) % 7)) != 0
        return when {
            from == to -> false
            from < to -> now in from until to && day(dow)
            now >= from -> day(dow)
            now < to -> day(dow - 1)
            else -> false
        }
    }

    /** Per knapp (B1–B5): får just den knappen tända skärmen och låsa upp? */
    fun wake(slot: String): Boolean = p.getBoolean("wake_$slot", false)
    fun setWake(slot: String, v: Boolean) = p.edit().putBoolean("wake_$slot", v).apply()

    /** Får appen tända skärmen och låsa upp telefonen (utan PIN) när en knapp trycks? */
    var wakeScreen: Boolean
        get() = p.getBoolean("wake_screen", false)
        set(v) = p.edit().putBoolean("wake_screen", v).apply()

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
    var charging by mutableStateOf(false)
    var lastEvent by mutableStateOf("")

    // Anslutning: automatiskt (inställning per telefon) eller med Anslut nu / Koppla från
    var remoteLabel by mutableStateOf<String?>(null)
    var manualWanted by mutableStateOf(false)
    var userDisconnected by mutableStateOf(false)
    fun wantConnection() = !userDisconnected && (prefs.autoConnect || manualWanted)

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
        try { Audiobook.followCurrent(app, prefs) } catch (e: Exception) { DebugLog.log("Bokknapp: ${e.message}") }
        remoteLabel = prefs.remoteName ?: prefs.remoteAddr
        ble.onDisconnected = {
            connected = false
            if (!wantConnection()) report(if (prefs.autoConnect) "Frånkopplad. Tryck Anslut nu för att ansluta igen." else "Inte ansluten. Tryck Anslut nu när du vill använda fjärren.")
            else report("Fjärrkontrollen sover eller är utom räckhåll – ansluter när en knapp trycks.")
        }
        ble.onEvent = { evt ->
            if (evt.startsWith("OTA ")) {
                otaEvent?.complete(evt)
            } else {
                lastEvent = evt + "  (" + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale("sv", "SE")).format(java.util.Date()) + ")"
                PressLog.add(app, evt)
                scope.launch { actions.handle(evt) }
            }
        }
    }

    /**
     * Söker efter en fjärrkontroll och väljer den för den här telefonen. Ingen parkoppling: då kopplar
     * Android inte upp fjärren som tangentbord av sig själv, och appen bestämmer när den ansluts.
     */
    suspend fun chooseRemote(ctx: Context) {
        if (!ble.isEnabled) { report("Bluetooth är avstängt.", true); return }
        if (connected) disconnectNow("Söker efter en annan fjärrkontroll…")
        report("Söker fjärrkontroll… tryck på en knapp på fjärren för att väcka den.")
        val dev = ble.scan(15_000)
        if (dev == null) {
            if (connected) return // appen hann ansluta under sökningen
            report("Hittade ingen fjärrkontroll. Är den på? En fjärr som används av en annan telefon syns inte.", true)
            return
        }
        prefs.remoteAddr = dev.address
        prefs.remoteName = dev.name
        remoteLabel = (dev.name ?: "Fjärrkontroll") + " (" + dev.address.takeLast(5) + ")"
        prefs.remoteName = remoteLabel
        report("Vald: $remoteLabel. Ansluter…")
        connectNow(ctx)
    }

    fun forgetRemote() {
        prefs.remoteAddr = null
        prefs.remoteName = null
        remoteLabel = null
        disconnectNow("Fjärrkontrollen är bortglömd på den här telefonen.")
    }

    fun connectNow(ctx: Context) {
        userDisconnected = false
        manualWanted = true
        startService(ctx)
    }

    fun disconnectNow(msg: String = "Frånkopplad. Tryck Anslut nu för att ansluta igen.") {
        userDisconnected = true
        manualWanted = false
        runCatching { ble.close() }
        connected = false
        report(msg)
    }

    fun report(msg: String, err: Boolean = false) { status = msg; statusIsError = err; DebugLog.log((if (err) "FEL: " else "") + msg) }

    /** Försöker ansluta till fjärrkontrollen en gång. */
    suspend fun connectOnce(): Boolean {
        if (!ble.isEnabled) { report("Bluetooth är avstängt.", true); return false }
        // Bara fjärrkontrollen som valts i appen och fjärrar som är parkopplade med telefonen. Tidigare
        // söktes vilken fjärr som helst upp, och då styrde en fjärr två telefoner samtidigt.
        val chosen = prefs.remoteAddr?.let { ble.device(it) }
        val candidates = (listOfNotNull(chosen) + ble.bondedRemotes()).distinctBy { it.address }
        if (candidates.isEmpty()) {
            report("Ingen fjärrkontroll är vald för den här telefonen. Tryck på Välj fjärrkontroll.", true)
            kotlinx.coroutines.delay(5_000)
            return false
        }
        var last: Throwable? = null
        for (dev in candidates) {
            if (!connected) report("Väntar på ${dev.name ?: "fjärrkontrollen"} (tryck på en knapp för att väcka den)…")
            try {
                ble.connect(dev)
                // Utan prenumeration på knapphändelser kommer inga knapptryck fram. Provar två gånger och kopplar annars ner
                // och försöker om, i stället för att visa "Ansluten" fast knapparna är döda.
                var evErr: Throwable? = null
                for (attempt in 0 until 2) {
                    try { ble.enableEvents(); evErr = null; break } catch (e: Throwable) { evErr = e; kotlinx.coroutines.delay(600) }
                }
                if (evErr != null && evErr.message?.contains("Firmware") != true) {
                    DebugLog.log("Kunde inte slå på knapphändelser: ${evErr.message}")
                    ble.close(); connected = false
                    throw evErr
                }
                evErr?.let { last = it }
                connected = true
                if (prefs.remoteAddr == null || prefs.remoteAddr == dev.address) {
                    prefs.remoteAddr = dev.address
                    remoteLabel = (dev.name ?: "Fjärrkontroll") + " (" + dev.address.takeLast(5) + ")"
                    prefs.remoteName = remoteLabel
                }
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
        c.useCaches = false
        c.setRequestProperty("Cache-Control", "no-cache")
        c.setRequestProperty("Pragma", "no-cache")
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        try {
            if (c.responseCode != 200) throw java.io.IOException("Hämtning misslyckades (${c.responseCode})")
            c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    /** Hämtar vilken firmwareversion som är senast på GitHub. */
    suspend fun checkLatest() {
        // GitHubs API ger senaste släppet direkt; firmware.json (som kan ligga i cache) är reserv.
        val viaApi = runCatching {
            val j = String(download("https://api.github.com/repos/affe304/esp32-remote/releases/latest"))
            Regex("\"tag_name\"\\s*:\\s*\"v(\\d+)\"").find(j)!!.groupValues[1].toInt()
        }.getOrNull()
        latestFw = viaApi ?: runCatching {
            Regex("\"version\"\\s*:\\s*(\\d+)").find(String(download(RELEASE + "firmware.json?t=" + System.currentTimeMillis())))!!.groupValues[1].toInt()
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
