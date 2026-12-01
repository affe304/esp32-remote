package se.gbgbatel.fjarrkontroll

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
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

    fun init(ctx: Context) {
        if (::ble.isInitialized) return
        val app = ctx.applicationContext
        ble = BleClient(app)
        prefs = AppPrefs(app)
        actions = MediaActions(app, prefs)
        ble.onDisconnected = { connected = false; report("Fjärrkontrollen sover eller är utom räckhåll – ansluter när en knapp trycks.") }
        ble.onEvent = { evt ->
            lastEvent = evt + "  (" + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale("sv", "SE")).format(java.util.Date()) + ")"
            scope.launch { actions.handle(evt) }
        }
    }

    fun report(msg: String, err: Boolean = false) { status = msg; statusIsError = err }

    /** Försöker ansluta till fjärrkontrollen en gång. */
    suspend fun connectOnce(): Boolean {
        if (!ble.isEnabled) { report("Bluetooth är avstängt.", true); return false }
        val candidates = ble.bondedRemotes().ifEmpty { listOfNotNull(ble.scan()) }
        if (candidates.isEmpty()) { report("Hittade ingen ESP32. Är den på och parkopplad?", true); return false }
        var last: Throwable? = null
        for (dev in candidates) {
            if (!connected) report("Väntar på ${dev.name ?: "fjärrkontrollen"} (tryck på en knapp för att väcka den)…")
            try {
                ble.connect(dev)
                try { ble.enableEvents() } catch (e: Throwable) { last = e }
                connected = true
                report(if (last == null) "Ansluten. Knapparna styrs av appen." else (last.message ?: "Ansluten"), last != null)
                return true
            } catch (e: Throwable) { last = e }
        }
        if (last is kotlinx.coroutines.TimeoutCancellationException || last?.message?.contains("bröts") == true)
            report("Fjärrkontrollen sover eller är utom räckhåll – ansluter när en knapp trycks.")
        else report(last?.message ?: "Kunde inte ansluta", true)
        return false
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
