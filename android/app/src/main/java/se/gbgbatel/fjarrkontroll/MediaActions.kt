package se.gbgbatel.fjarrkontroll

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.speech.tts.TextToSpeech
import android.view.KeyEvent
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Utför knapptrycken: startar rätt app, startar uppspelning, styr play/paus/nästa
 * på den app som senast valdes och läser upp vad som händer.
 */
class MediaActions(private val ctx: Context, private val prefs: AppPrefs) {

    private var ttsReady = false
    private lateinit var tts: TextToSpeech

    private val waiters = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<Unit>>()
    private var utterNo = 0
    private var appliedVoice: String? = "?"
    private var appliedRate = -1f

    private val ttsListener = object : android.speech.tts.UtteranceProgressListener() {
        override fun onStart(id: String?) { DebugLog.log("Tal: start $id") }
        override fun onDone(id: String?) { DebugLog.log("Tal: klart $id"); id?.let { waiters.remove(it)?.complete(Unit) } }
        override fun onStop(id: String?, interrupted: Boolean) { DebugLog.log("Tal: avbruten $id"); id?.let { waiters.remove(it)?.complete(Unit) } }
        @Deprecated("Deprecated in Java") override fun onError(id: String?) { onError(id, -1) }
        override fun onError(id: String?, errorCode: Int) { DebugLog.log("Tal: FEL $id kod=$errorCode"); id?.let { waiters.remove(it)?.complete(Unit) } }
    }

    init {
        tts = TextToSpeech(ctx) { st ->
            if (st == TextToSpeech.SUCCESS) {
                tts.language = Locale("sv", "SE")
                tts.setOnUtteranceProgressListener(ttsListener)
                ttsReady = true
                DebugLog.log("Talsyntes klar (motor ${tts.defaultEngine}, vald röst ${prefs.ttsVoice ?: "standard"})")
            } else DebugLog.log("Talsyntesen startade inte, status $st")
        }
    }

    /** Sätter vald röst och hastighet, men bara när något ändrats (att byta röst före varje uppläsning kan göra att första stycket uteblir). */
    private fun applyIfChanged() {
        try {
            val v = prefs.ttsVoice; val r = prefs.ttsRate.coerceIn(0.5f, 1.6f)
            if (v != appliedVoice) {
                if (v != null) tts.voices?.firstOrNull { it.name == v }?.let { tts.voice = it }
                else tts.language = Locale("sv", "SE")
                appliedVoice = v
            }
            if (r != appliedRate) { tts.setSpeechRate(r); appliedRate = r }
        } catch (e: Exception) { DebugLog.log("Röstinställning misslyckades: ${e.message}") }
    }

    /** Läser upp. Svarar motorn med fel provar vi en gång till med telefonens standardröst. Returnerar TextToSpeech.SUCCESS eller ERROR. */
    private fun sayTts(text: String, mode: Int, params: android.os.Bundle?, id: String): Int {
        applyIfChanged()
        var r = tts.speak(text, mode, params, id)
        DebugLog.log("Tal: '$id' \"${text.take(40)}\" -> $r")
        if (r != TextToSpeech.SUCCESS && prefs.ttsVoice != null) {
            DebugLog.log("Tal: provar telefonens standardröst")
            prefs.ttsVoice = null; appliedVoice = "?"; applyIfChanged()
            r = tts.speak(text, mode, params, id)
            DebugLog.log("Tal: '$id' (standardröst) -> $r")
        }
        return r
    }
    private val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val listener = ComponentName(ctx, MediaListener::class.java)
    private var selectJob: Job? = null

    fun speak(text: String) {
        if (prefs.speech && ttsReady && text.isNotBlank()) {
            sayTts(text, TextToSpeech.QUEUE_ADD, null, "fk")   // köa, så att en ny uppläsning inte klipper den förra
        }
    }

    private fun controllers(): List<MediaController> =
        try { msm.getActiveSessions(listener).filter { it.packageName != ctx.packageName } } catch (e: SecurityException) { emptyList() }

    private fun controllerFor(pkg: String?): MediaController? =
        pkg?.let { p -> controllers().firstOrNull { it.packageName == p } }

    private fun isPlaying(c: MediaController?) = c?.playbackState?.state == PlaybackState.STATE_PLAYING

    fun appName(pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }

    /** Skickar en medieknapp direkt till en viss app (fungerar även när den inte spelar). */
    private fun mediaButtonTo(pkg: String, keyCode: Int) {
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val i = Intent(Intent.ACTION_MEDIA_BUTTON)
                .setPackage(pkg)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(action, keyCode))
            try { ctx.sendBroadcast(i) } catch (_: Exception) {}
        }
    }

    private fun mediaKeyGlobal(keyCode: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun title(c: MediaController?): String? {
        val m = c?.metadata ?: return null
        return m.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
    }

    private var lastQuietSpeak = 0L

    /** Säger klockslaget och hur länge fjärren är avstängd (varje kvart under förbjuden tid). */
    fun announceQuarter() {
        if (!ttsReady) return
        val c = java.util.Calendar.getInstance()
        val now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        sayTts("Klockan är ${spokenTime(((now + 10) / 15 * 15) % 1440)}. Fjärrkontrollen är avstängd till klockan ${spokenTime(prefs.quietTo)}.",
            TextToSpeech.QUEUE_ADD, null, "fkqq")
    }

    // Ny knapptryckning avbryter all pågående uppläsning, så att rösterna aldrig överlappar.
    @Volatile private var epoch = 0
    private var airportJob: Job? = null
    private var planeJob: Job? = null
    private var airportToggleOff = false

    private fun interruptSpeech() {
        epoch++
        airportJob?.cancel(); planeJob?.cancel()
        if (ttsReady) try { tts.stop() } catch (e: Exception) { DebugLog.log("tts.stop: ${e.message}") }
    }

    suspend fun handle(evt: String) {
        if (handleCall(evt)) return
        if (!evt.startsWith("BAT ") && prefs.isQuietNow()) {
            DebugLog.log("Förbjuden tid: $evt ignoreras")
            val now = System.currentTimeMillis()
            if (prefs.quietSpeak && now - lastQuietSpeak > 8000) {
                lastQuietSpeak = now
                val f = java.io.File(ctx.filesDir, "quiet.m4a")
                if (prefs.quietMode == 2 && f.exists()) {
                    try {
                        val mp = android.media.MediaPlayer()
                        mp.setDataSource(f.absolutePath)
                        mp.setOnCompletionListener { it.release() }
                        mp.prepare(); mp.start()
                    } catch (e: Exception) { DebugLog.log("Kunde inte spela inspelning: ${e.message}") }
                } else if (ttsReady) sayTts(prefs.quietMsg, TextToSpeech.QUEUE_FLUSH, null, "fkq")
            }
            return
        }
        if (!evt.startsWith("BAT ")) {
            val airportOn = airportJob?.isActive == true
            val talking = airportOn || planeJob?.isActive == true || (ttsReady && try { tts.isSpeaking } catch (e: Exception) { false })
            airportToggleOff = airportOn   // andra tryck på flygplatsknappen stänger bara av
            interruptSpeech()
            if (evt == "PLAY" && talking) { DebugLog.log("Play/paus stängde av rösten"); return }   // play/paus tystar rösten först
        }
        when {
            evt.startsWith("LONG ") -> longPress(evt.substring(5).trim())
            evt == "B5" -> button5(RemoteLink.scope)
            evt.length == 2 && evt[0] == 'B' && evt[1].isDigit() -> selectButton(evt[1] - '1')
            evt == "PLAY" -> playPause()
            evt == "NEXT" -> skip(true)
            evt == "PREV" -> skip(false)
            evt == "VOLUP" -> volume(true)
            evt == "VOLDN" -> volume(false)
            evt.startsWith("BAT ") -> {
                val p = evt.substring(4).trim().split(" ")
                battery(p[0].toIntOrNull(), p.getOrNull(1) == "C")
            }
        }
    }

    // ---------------- Samtal ----------------
    @Volatile var callState = android.telephony.TelephonyManager.CALL_STATE_IDLE
    private var ringJob: Job? = null
    private var lastNumber: String? = null

    private val phoneReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val st = i.getStringExtra(android.telephony.TelephonyManager.EXTRA_STATE) ?: return
            @Suppress("DEPRECATION") val num = i.getStringExtra(android.telephony.TelephonyManager.EXTRA_INCOMING_NUMBER)
            DebugLog.log("Samtal: $st nummer=${if (num.isNullOrBlank()) "okänt" else "ja"}")
            when (st) {
                android.telephony.TelephonyManager.EXTRA_STATE_RINGING -> {
                    if (callState != android.telephony.TelephonyManager.CALL_STATE_RINGING) lastNumber = null
                    callState = android.telephony.TelephonyManager.CALL_STATE_RINGING
                    if (!num.isNullOrBlank()) lastNumber = num
                    if (prefs.callSpeak && ttsReady) {
                        ringJob?.cancel()
                        // Numret kommer ofta i en andra signal strax efter den första.
                        val hasNum = lastNumber != null
                        ringJob = RemoteLink.scope.launch {
                            if (!hasNum) delay(1200)
                            for (n in 0 until 3) {
                                if (callState != android.telephony.TelephonyManager.CALL_STATE_RINGING) break
                                announceCaller(lastNumber)
                                delay(8000)
                            }
                        }
                    }
                }
                android.telephony.TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                    callState = android.telephony.TelephonyManager.CALL_STATE_OFFHOOK
                    ringJob?.cancel(); if (ttsReady) tts.stop()
                }
                else -> { callState = android.telephony.TelephonyManager.CALL_STATE_IDLE; ringJob?.cancel(); lastNumber = null }
            }
        }
    }

    init {
        try {
            val f = android.content.IntentFilter(android.telephony.TelephonyManager.ACTION_PHONE_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(phoneReceiver, f, Context.RECEIVER_EXPORTED) else ctx.registerReceiver(phoneReceiver, f)
        } catch (e: Exception) { DebugLog.log("Samtalslyssnare misslyckades: ${e.message}") }
    }

    private fun contactName(number: String): String? = try {
        val uri = Uri.withAppendedPath(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        ctx.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (e: Exception) { DebugLog.log("Kontaktsökning misslyckades: ${e.javaClass.simpleName}"); null }

    private suspend fun announceCaller(number: String?) {
        val text = when {
            number.isNullOrBlank() -> "Okänt nummer ringer."
            else -> {
                val name = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { contactName(number) }
                if (name != null) "$name ringer." else "Nummer ${number.filter { it.isDigit() }.toCharArray().joinToString(" ")} ringer."
            }
        }
        RemoteLink.report(text)
        sayTts(text, TextToSpeech.QUEUE_FLUSH, null, "fkcall")
    }

    /** Play svarar när det ringer; långt tryck på play avvisar eller lägger på. Returnerar true om knapptrycket användes. */
    private fun handleCall(evt: String): Boolean {
        if (!prefs.callAnswer || callState == android.telephony.TelephonyManager.CALL_STATE_IDLE) return false
        val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager
        return try {
            when {
                evt == "PLAY" && callState == android.telephony.TelephonyManager.CALL_STATE_RINGING -> {
                    tm.acceptRingingCall(); RemoteLink.report("Svarar på samtalet"); true
                }
                evt == "LONG PLAY" -> {
                    @Suppress("DEPRECATION") tm.endCall()
                    RemoteLink.report(if (callState == android.telephony.TelephonyManager.CALL_STATE_RINGING) "Avvisar samtalet" else "Lägger på"); true
                }
                else -> false
            }
        } catch (e: SecurityException) {
            RemoteLink.report("Ge appen tillstånd att svara på samtal (Samtal i appen)", true); true
        } catch (e: Exception) { DebugLog.log("Samtalsåtgärd misslyckades: ${e.message}"); false }
    }

    private var sleepJob: Job? = null

    /** Snabbvalsknapp: utför den funktion som valts för knappen. */
    /** Den knapp som just trycktes får tända skärmen och låsa upp (valet per knapp i appen). */
    @Volatile private var wakeNow = false

    suspend fun selectButton(i: Int) {
        if (i !in 0..4) return
        wakeNow = prefs.wake("B${i + 1}")
        runAction(prefs.action(i), "Knapp ${i + 1}")
    }

    /** Långt tryck: knappens andra funktion, eller samma som kort tryck om ingen är vald. */
    suspend fun longPress(slot: String) {
        if (slot !in LONG_SLOTS) return
        val a = prefs.longAction(slot)
        wakeNow = prefs.wake(slot)
        DebugLog.log("Långt tryck $slot: ${a?.type ?: "samma som kort"}")
        if (a == null) handle(slot) else runAction(a, "Långt tryck på ${longSlotName(slot)}")
    }

    suspend fun runAction(a: ButtonAction, who: String) {
        val skipAirport = airportToggleOff; airportToggleOff = false
        when (a.type) {
            ActionType.APP ->
                if (a.param == "com.google.android.apps.bard") voice("gemini")        // Gemini-knapp: starta direkt i pratläge
                else if (a.param == "com.openai.chatgpt") voice("chatgpt")            // ChatGPT-knapp: röstläge, andra trycket stänger
                else if (a.param.isBlank()) speak("$who har ingen app vald") else openAndPlay(a.param, null, appName(a.param))
            ActionType.AUDIOBOOK -> audiobook(a)
            ActionType.LINK -> openLink(a)
            ActionType.NOW_PLAYING -> nowPlaying()
            ActionType.TIME -> speakTime()
            ActionType.BATTERY -> speakBattery()
            ActionType.PLANE -> { planeJob = RemoteLink.scope.launch { planeOverhead() } }
            ActionType.AIRPORT -> { if (!skipAirport) airportJob = RemoteLink.scope.launch { airportAnnouncement() } }
            ActionType.SLEEP -> toggleSleep(a.param.toIntOrNull() ?: 30)
            ActionType.SEEK_FWD -> seek((a.param.toIntOrNull() ?: 30) * 1000L)
            ActionType.SEEK_BACK -> seek(-(a.param.toIntOrNull() ?: 30) * 1000L)
            ActionType.PLAY_PAUSE -> playPause()
            ActionType.NEXT -> skip(true)
            ActionType.PREV -> skip(false)
            ActionType.CALL -> call(a)
            ActionType.VOICE -> voice()
            ActionType.NONE -> speak("$who har ingen funktion")
        }
    }

    private fun openLink(a: ButtonAction) {
        val uri = runCatching { Uri.parse(a.param.trim()) }.getOrNull()
        if (uri == null || a.param.isBlank()) { speak("Länken saknas"); return }
        val playUri = spotifyUri(a.param.trim())?.let { Uri.parse(it) } ?: uri
        val pm = ctx.packageManager
        var pkg = pm.resolveActivity(Intent(Intent.ACTION_VIEW, uri), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        if (pkg == null || pkg == "android") {   // "android" = väljaren, ingen standardapp för länken
            val host = uri.host.orEmpty()
            pkg = when {
                uri.scheme == "spotify" || host.endsWith("spotify.com") || host == "spotify.link" -> SPOTIFY
                host.contains("storytel") -> "grit.storytel.app"
                else -> pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, uri), 0)
                    .map { it.activityInfo.packageName }
                    .firstOrNull { it != "android" && !it.contains("browser") && !it.contains("chrome") }
            }
        }
        // Spotify öppnas direkt med spotify:-adressen, aldrig via webbläsare/väljare
        val intent = if (pkg == SPOTIFY && playUri.scheme == "spotify") Intent(Intent.ACTION_VIEW, playUri) else Intent(Intent.ACTION_VIEW, uri)
        if (pkg != null && pkg != "android") intent.setPackage(pkg)
        RemoteLink.scope.launch { openAndPlay(pkg, intent, a.name.ifBlank { pkg?.let { appName(it) } ?: "Länk" }, playUri) }
    }

    /** https://open.spotify.com/playlist/ID?si=… -> spotify:playlist:ID (Spotify spelar sådana direkt). */
    private fun spotifyUri(link: String): String? {
        if (link.startsWith("spotify:")) return link
        val m = Regex("open\\.spotify\\.com/(?:intl-[a-z]+/)?(playlist|album|track|artist|episode|show)/([A-Za-z0-9]+)").find(link)
            ?: return null
        return "spotify:${m.groupValues[1]}:${m.groupValues[2]}"
    }

    private suspend fun audiobook(a: ButtonAction) {
        val (msg, start) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Audiobook.toggleBook(ctx, if (a.param.isBlank()) (Audiobook.lastBook(ctx)?.uris ?: emptyList()) else Audiobook.parse(a.param)) }
        if (start) controllers().filter { isPlaying(it) }.forEach { it.transportControls.pause() }
        speak(msg)
        if (start) {
            waitTtsIdle()
            Audiobook.resume(ctx)
        }
    }

    /** Ljudboken styr play/nästa/föregående bara när den är vald och ingen annan app spelar. */
    private fun bookControls(): Boolean {
        if (!Audiobook.owns) return false
        if (controllers().any { isPlaying(it) }) { Audiobook.yield(); return false }
        return Audiobook.isLoaded
    }

    private fun nowPlaying() {
        if (bookControls()) { speak(Audiobook.status(ctx)); return }
        val c = target()
        if (c == null) { speak("Inget spelas just nu"); return }
        val state = if (isPlaying(c)) "" else "Pausad. "
        speak("$state${appName(c.packageName)}. ${title(c) ?: ""}")
    }

    private fun speakTime() {
        val sv = Locale("sv", "SE")
        val now = Date()
        val cal = java.util.Calendar.getInstance()
        val mins = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val time = spokenTime(((mins + 10) / 15 * 15) % 1440)   // 12-timmars, avrundat till kvart: "kvart över tre"
        val day = SimpleDateFormat("EEEE d MMMM", sv).format(now)
        speak("Klockan är $time. $day.")
    }

    /** Batteristatus: telefonen och fjärrkontrollen (även som tre tryck på knapp 5). Läses upp även om uppläsning är av. */
    fun speakBattery() {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val phone = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val phoneChg = if (bm.isCharging) "och laddas" else "och laddas inte"
        val remote = RemoteLink.battery
        val remoteChg = if (RemoteLink.charging) "och laddas" else "och laddas inte"
        val msg = "Telefonen $phone procent $phoneChg." +
            if (remote < 0) " Fjärrkontrollens batteri är inte känt ännu." else " Fjärrkontrollen $remote procent $remoteChg."
        RemoteLink.report(msg)
        if (ttsReady) sayTts(msg, TextToSpeech.QUEUE_ADD, null, "fkbat")
    }

    private fun toggleSleep(minutes: Int) {
        if (sleepJob?.isActive == true) {
            sleepJob?.cancel(); sleepJob = null
            speak("Sovtimern är avstängd")
            return
        }
        speak("Sovtimer $minutes minuter")
        sleepJob = RemoteLink.scope.launch {
            delay(minutes * 60_000L)
            controllers().filter { isPlaying(it) }.forEach { it.transportControls.pause() }
            Audiobook.pause()
            sleepJob = null
        }
    }

    private fun seek(deltaMs: Long) {
        if (bookControls()) { Audiobook.seekBy(deltaMs.toInt()); return }
        val c = target() ?: return
        val pos = c.playbackState?.position ?: return
        c.transportControls.seekTo((pos + deltaMs).coerceAtLeast(0))
    }

    private fun call(a: ButtonAction) {
        if (a.param.isBlank()) { speak("Inget nummer valt"); return }
        if (ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            speak("Appen saknar behörighet att ringa"); return
        }
        speak("Ringer ${a.name.ifBlank { a.param }}")
        Audiobook.pause()
        controllers().filter { isPlaying(it) }.forEach { it.transportControls.pause() }
        val uri = Uri.parse("tel:" + a.param.filter { it.isDigit() || it == '+' })
        try {
            // Fungerar även när telefonen är låst
            (ctx.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager).placeCall(uri, android.os.Bundle())
        } catch (_: Exception) {
            try { ctx.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { speak("Kunde inte ringa") }
        }
    }

    /** Startar telefonens röstassistent. Provar flera sätt, eftersom telefoner skiljer sig åt. */
    // ---------- Flygplan över oss (adsb.lol, öppna ADS-B-data) ----------
    private val TYPES = mapOf(
        "A319" to "Airbus A319", "A320" to "Airbus A320", "A321" to "Airbus A321", "A20N" to "Airbus A320neo", "A21N" to "Airbus A321neo",
        "A332" to "Airbus A330-200", "A333" to "Airbus A330-300", "A359" to "Airbus A350-900", "A388" to "Airbus A380",
        "B737" to "Boeing 737", "B738" to "Boeing 737-800", "B739" to "Boeing 737-900", "B38M" to "Boeing 737 MAX 8", "B744" to "Boeing 747-400",
        "B752" to "Boeing 757-200", "B763" to "Boeing 767-300", "B772" to "Boeing 777-200", "B77W" to "Boeing 777-300ER", "B788" to "Boeing 787-8", "B789" to "Boeing 787-9", "B78X" to "Boeing 787-10", "A35K" to "Airbus A350-1000", "A339" to "Airbus A330-900", "A338" to "Airbus A330-800",
        "E190" to "Embraer 190", "E170" to "Embraer 170", "AT76" to "ATR 72", "AT75" to "ATR 72", "DH8D" to "Dash 8 Q400", "CRJ9" to "CRJ-900",
        "C172" to "Cessna 172", "PC12" to "Pilatus PC-12", "H60" to "Black Hawk-helikopter",
    )
    private val AIRLINES = mapOf(
        "SAS" to "SAS", "SK" to "SAS", "NOZ" to "Norwegian", "NSZ" to "Norwegian", "RYR" to "Ryanair", "EZY" to "easyJet", "DLH" to "Lufthansa", "KLM" to "KLM",
        "BAW" to "British Airways", "AFR" to "Air France", "THY" to "Turkish Airlines", "UAE" to "Emirates", "QTR" to "Qatar Airways",
        "WZZ" to "Wizz Air", "VLG" to "Vueling", "EIN" to "Aer Lingus", "SWR" to "Swiss", "AUA" to "Austrian", "LOT" to "LOT", "ICE" to "Icelandair",
        "DAT" to "Danish Air Transport", "BCS" to "European Air Transport", "FDX" to "FedEx", "UPS" to "UPS", "CLX" to "Cargolux", "TFL" to "TUI fly", "TUI" to "TUI",
        "UAL" to "United", "DAL" to "Delta", "AAL" to "American Airlines", "ACA" to "Air Canada", "ANA" to "ANA", "JAL" to "Japan Airlines", "SIA" to "Singapore Airlines",
        "CPA" to "Cathay Pacific", "CCA" to "Air China", "CES" to "China Eastern", "CSN" to "China Southern", "ETH" to "Ethiopian", "ETD" to "Etihad", "SVA" to "Saudia",
        "THA" to "Thai Airways", "KAL" to "Korean Air", "AAR" to "Asiana", "QFA" to "Qantas", "IBE" to "Iberia", "TAP" to "TAP", "AZA" to "ITA Airways", "VIR" to "Virgin Atlantic",
        "BEL" to "Brussels Airlines", "AEE" to "Aegean", "EWG" to "Eurowings", "NAX" to "Norwegian", "SZS" to "Sunclass", "CFG" to "Condor", "AIC" to "Air India",
        "MSR" to "EgyptAir", "RAM" to "Royal Air Maroc", "LAN" to "LATAM", "TAM" to "LATAM", "AVA" to "Avianca", "PGT" to "Pegasus", "ELY" to "El Al", "OMA" to "Oman Air",
        "GFA" to "Gulf Air", "KAC" to "Kuwait Airways", "RJA" to "Royal Jordanian", "UZB" to "Uzbekistan Airways", "AZV" to "Azimut", "BBD" to "Braathens Regional",
        "WIF" to "Widerøe", "DLA" to "Air Dolomiti", "FIN" to "Finnair", "TVF" to "Transavia", "TRA" to "Transavia", "BTI" to "airBaltic", "EXS" to "Jet2",
    )

    private val CARGO = setOf("FDX", "UPS", "DHK", "DHL", "BCS", "GTI", "CLX", "ABW", "TAY", "SQC", "CKS", "KZR", "NCA", "PAC", "ICL", "SRR", "WCW", "BOX", "CAO", "ETH2", "DAT")

    private fun compass(deg: Double): String {
        val n = listOf("norrut", "nordost", "österut", "sydost", "söderut", "sydväst", "västerut", "nordväst")
        return n[(((deg % 360) + 360) % 360 / 45 + 0.5).toInt() % 8]
    }

    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun myLocation(): Pair<Double, Double>? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        val ok = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val sp = ctx.getSharedPreferences("plane", Context.MODE_PRIVATE)
        if (ok) {
            var best: android.location.Location? = null
            for (p in lm.getProviders(true)) {
                val l = try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } ?: continue
                if (best == null || l.time > best.time) best = l
            }
            // Gammal plats? Försök hämta en ny (kan vara förbjudet när appen kör i bakgrunden).
            if ((best == null || System.currentTimeMillis() - best.time > 10 * 60_000) && Build.VERSION.SDK_INT >= 30) {
                val d = kotlinx.coroutines.CompletableDeferred<android.location.Location?>()
                try {
                    val prov = if (lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)) android.location.LocationManager.NETWORK_PROVIDER
                        else android.location.LocationManager.GPS_PROVIDER
                    lm.getCurrentLocation(prov, null, ctx.mainExecutor) { d.complete(it) }
                    kotlinx.coroutines.withTimeoutOrNull(8_000) { d.await() }?.let { best = it }
                } catch (_: Exception) {}
            }
            best?.let {
                sp.edit().putFloat("lat", it.latitude.toFloat()).putFloat("lon", it.longitude.toFloat()).apply()
                return it.latitude to it.longitude
            }
        }
        if (sp.contains("lat")) return sp.getFloat("lat", 0f).toDouble() to sp.getFloat("lon", 0f).toDouble()
        return null
    }


    /** Flygplatsknappen: säkerhetsmeddelande först på svenska, sedan på engelska (läses även om uppläsning är av). */
    suspend fun airportAnnouncement() {
        if (!ttsReady) { RemoteLink.report("Talsyntesen är inte klar ännu", true); return }
        val sv = "Säkerhetsinformation. Lämna aldrig ditt bagage obevakat. Obevakat bagage kan tas om hand av säkerhetspersonalen. " +
            "Ha ditt boardingkort och ditt leg lätt tillgängliga. Följ personalens anvisningar. " +
            "Om du ser något misstänkt, tala genast med flygplatspersonal eller ring ett ett två."
        val en = "Security announcement. Never leave your baggage unattended. Unattended baggage may be removed by security staff. " +
            "Keep your boarding pass and ID ready. Follow the instructions of the staff. " +
            "If you notice anything suspicious, tell airport staff immediately or call one one two."
        RemoteLink.report("Säkerhetsmeddelande: svenska, sedan engelska")
        waitTtsIdle()
        try {
            speakAndWait(sv, force = true)
            delay(400)
            tts.language = Locale("en", "GB")
            speakAndWait(en, force = true)
        } finally {
            appliedVoice = "?"; applyIfChanged()   // tillbaka till svenska/vald röst
        }
    }

    /** Säger vilket flygplan som är närmast ovanför (eller i närheten). Plats från telefonen, flygdata från adsb.lol. */
    suspend fun planeOverhead() {
        fun say(t: String) { RemoteLink.report(t); if (ttsReady) sayTts(t, TextToSpeech.QUEUE_ADD, null, "fkplane") }
        // Julafton 17.30–18.30: tomten är ute och flyger
        val nu = java.util.Calendar.getInstance()
        val minuter = nu.get(java.util.Calendar.HOUR_OF_DAY) * 60 + nu.get(java.util.Calendar.MINUTE)
        if (nu.get(java.util.Calendar.MONTH) == java.util.Calendar.DECEMBER && nu.get(java.util.Calendar.DAY_OF_MONTH) == 24 && minuter in (17 * 60 + 30) until (18 * 60 + 30)) {
            // Läget bestäms av klockan: 17.30 vid Onsala, 18.25 framme vid Näset
            val kvar = (18 * 60 + 25) - minuter                       // minuter kvar
            val fram = (minuter - (17 * 60 + 30)) / 55.0               // 0.0 .. 1.0
            val km = Math.round(30 * (1 - fram.coerceAtMost(1.0))).toInt().coerceAtLeast(1)
            val lage = when {
                fram < 0.10 -> "Tomten har precis lyft från Onsala"
                fram < 0.30 -> "Tomten flyger just nu över Vallda"
                fram < 0.50 -> "Tomten flyger just nu över Kullavik"
                fram < 0.65 -> "Tomten flyger just nu förbi Särö"
                fram < 0.80 -> "Tomten flyger just nu förbi Amundön"
                fram < 0.95 -> "Tomten är nära nu"
                else -> if (kvar <= 0) "Tomten är framme vid Näset. Titta upp, han är här!" else "Tomten är alldeles intill. Titta upp, nu är han här!"
            }
            say(if (fram >= 0.95) lage else "Tomten är lite försenad. $lage, ungefär $km kilometer från Näset. Ankomst om $kvar ${if (kvar == 1) "minut" else "minuter"}, ungefär klockan arton och tjugofem.")
            return
        }
        val loc = myLocation()
        if (loc == null) { say("Jag vet inte var du är. Ge appen tillstånd att använda platsen."); return }
        say("Letar efter flygplan")
        val json = try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val c = java.net.URL("https://api.adsb.lol/v2/point/${loc.first}/${loc.second}/25").openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000
                c.setRequestProperty("User-Agent", "fjarrkontroll-app")
                try { if (c.responseCode != 200) null else c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
            }
        } catch (e: Exception) { null }
        if (json == null) { say("Jag kunde inte hämta flygdata. Är telefonen på nätet?"); return }
        val ac = try { org.json.JSONObject(json).optJSONArray("ac") } catch (_: Exception) { null }
        val list = ArrayList<org.json.JSONObject>()
        if (ac != null) for (i in 0 until ac.length()) {
            val o = ac.getJSONObject(i)
            val alt = o.opt("alt_baro")
            if (alt !is Number || alt.toDouble() < 300) continue        // på marken eller okänd höjd
            list.add(o)
        }
        if (list.isEmpty()) { say("Inga flygplan hittades inom fem mil."); return }
        list.sortBy { it.optDouble("dst", 999.0) }
        val first = describePlane(list[0])
        val second = list.getOrNull(1)?.let { describePlane(it) }
        val fler = if (list.size > 2) " Det finns ${list.size} flygplan i närheten." else ""
        say("Närmaste flygplan är $first" + (second?.let { " Nästa flygplan är $it" } ?: "") + fler)
    }

    /** En lugn, enkel beskrivning av ett flygplan: sort, bolag, typ, höjd, fart, varifrån och vart. */
    private suspend fun describePlane(b: org.json.JSONObject): String {
        val call = b.optString("flight").trim()
        val pre = call.take(3)
        val ownOp = b.optString("ownOp").trim()          // ägare/operatör ur flygplansdatabasen, om den finns
        val t = b.optString("t")
        val desc = b.optString("desc").trim()
        val typ = TYPES[t] ?: desc.takeIf { it.isNotBlank() }?.lowercase()?.replaceFirstChar { it.uppercase() } ?: t.takeIf { it.isNotEmpty() }?.let { "typ $it" }
        val cat = b.optString("category")
        val flags = b.optInt("dbFlags", 0)
        DebugLog.log("Flygplan: flight=$call typ=$t desc=$desc kategori=$cat ägare=$ownOp dbFlags=$flags höjd=${b.opt("alt_baro")}")
        // Varifrån och vart? adsbdb.com har ruttdatabas per anropssignal (GET /v0/callsign/<signal>), finns inte för alla flyg.
        var routeAirline = ""
        val route = if (call.isNotEmpty() && flags and 1 == 0 && cat != "A7") try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val c = java.net.URL("https://api.adsbdb.com/v0/callsign/" + java.net.URLEncoder.encode(call, "UTF-8")).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 6000; c.readTimeout = 6000
                c.setRequestProperty("User-Agent", "fjarrkontroll-app")
                try {
                    if (c.responseCode != 200) { DebugLog.log("Rutt för $call: HTTP ${c.responseCode}"); null } else {
                        val fr = org.json.JSONObject(c.inputStream.bufferedReader().readText()).optJSONObject("response")?.optJSONObject("flightroute")
                        fun nm(x: org.json.JSONObject?) = x?.optString("municipality")?.takeIf { it.isNotBlank() } ?: x?.optString("name")?.takeIf { it.isNotBlank() } ?: ""
                        routeAirline = fr?.optJSONObject("airline")?.optString("name") ?: ""
                        val o = nm(fr?.optJSONObject("origin")); val d = nm(fr?.optJSONObject("destination"))
                        DebugLog.log("Rutt för $call: $o -> $d (bolag $routeAirline)")
                        if (o.isNotBlank() && d.isNotBlank()) o to d else null
                    }
                } finally { c.disconnect() }
            }
        } catch (e: Exception) { DebugLog.log("Rutt för $call misslyckades: ${e.message}"); null } else null
        val operator = AIRLINES[pre] ?: routeAirline.ifBlank { ownOp }.ifBlank { null }
        // Passagerare eller frakt går inte att utläsa ur flygdatan. Säg bara det vi faktiskt har belägg för.
        val cargoRe = Regex("cargo|express|freight|logistic|parcel|fedex|\\bups\\b|dhl|atlas air|kalitta|frakt", RegexOption.IGNORE_CASE)
        val isCargo = pre in CARGO || cargoRe.containsMatchIn(operator ?: "") || cargoRe.containsMatchIn(desc)
        val kind = when {
            flags and 1 != 0 -> "militärt flyg"
            cat == "A7" -> "helikopter"
            isCargo -> "fraktflyg"
            cat in listOf("A1", "A2") -> "litet flygplan"                       // lätta plan, oftast privat- eller skolflyg
            route != null && AIRLINES[pre] != null -> "passagerarflyg"           // känt bolag med ordinarie rutt
            else -> null                                                         // vet inte: säg bara "flygplan"
        }
        val altM = ((b.optDouble("alt_baro", 0.0) * 0.3048) / 100).toInt() * 100
        val kmh = (b.optDouble("gs", 0.0) * 1.852 / 10).toInt() * 10
        val höjd = if (altM >= 1000) "${altM / 1000} kilometers höjd" else "$altM meters höjd"
        val fart = if (kmh >= 100) ", i ungefär $kmh kilometer i timmen" else ""
        val vad = when (kind) {
            "passagerarflyg" -> "ett passagerarflyg"
            "fraktflyg" -> "ett fraktflyg"
            "helikopter" -> "en helikopter"
            "militärt flyg" -> "ett militärt flygplan"
            "litet flygplan" -> "ett litet flygplan"
            else -> "ett flygplan"
        }
        val vem = if (operator != null) " från $operator" else ""
        val sort = typ?.let { ", $it" } ?: ""
        val rutt = route?.let { " Det lyfte från ${it.first} och ska landa i ${it.second}." } ?: ""
        val håll = if (b.has("track")) " Det flyger ${compass(b.optDouble("track"))}." else ""
        return "$vad$vem$sort$fart.$rutt$håll"
    }

    private var lastVoice = 0L
    /** Appen vars röstläge vi startat senast, så att nästa tryck på knappen stänger det. */
    @Volatile private var voicePkg: String? = null
    @Volatile private var voiceAt = 0L

    /** [prefer]: "gemini" eller "chatgpt" när knappen är inställd på just den appen, annars null (assistentknappen). */
    private fun voice(prefer: String? = null) {
        val now = System.currentTimeMillis()
        if (now - lastVoice < 4000) { DebugLog.log("Röstknappen: ignorerar upprepat tryck"); return }
        lastVoice = now
        voicePkg?.let { vp ->
            voicePkg = null
            val active = if (PlayClicker.isEnabled(ctx)) PlayClicker.activePkg() == vp else now - voiceAt < 5 * 60_000
            DebugLog.log("Röstknappen igen: $vp aktiv=$active")
            if (active) {
                RemoteLink.scope.launch {
                    if (PlayClicker.closeVoice(vp)) RemoteLink.report("Röstläget stängt")
                    else RemoteLink.report("Slå på tillgänglighetstjänsten så kan appen stänga röstläget", true)
                }
                return
            }
        }
        val google = "com.google.android.googlequicksearchbox"
        val tries = listOf(
            // Som "Hey Google": assistenten startar direkt i lyssnande läge
            "Röstassistent (lyssnar)" to Intent("android.intent.action.VOICE_ASSIST"),
            "Google lyssnar" to Intent(Intent.ACTION_VOICE_COMMAND).setPackage(google),
            "Google röstsök" to Intent(android.speech.RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE).setPackage(google),
            "Röstkommando" to Intent(Intent.ACTION_VOICE_COMMAND),
            "Assistent" to Intent(Intent.ACTION_ASSIST),
            "Gemini" to (ctx.packageManager.getLaunchIntentForPackage("com.google.android.apps.bard") ?: Intent()),
        )
        controllers().filter { isPlaying(it) }.forEach { it.transportControls.pause() }
        val wake = wakeNow
        RemoteLink.scope.launch {
            waitTtsIdle()   // låt en pågående uppläsning (t.ex. klockan) bli klar, annars lyssnar assistenten på den
            val open = UnlockActivity.unlock(ctx, wake)
            DebugLog.log("Röstknapp: prefer=${prefer ?: "assistent"} upplåst=$open")
            if (prefer != "gemini" && chatGptVoice(open)) return@launch
            if (prefer != "chatgpt" && open && geminiLive()) return@launch
            startVoice(tries)
        }
    }

    /** ChatGPT:s röstläge: som assistent (öppnar direkt i röstläge), annars appen + röstknappen. */
    private suspend fun chatGptVoice(unlocked: Boolean): Boolean {
        val gpt = "com.openai.chatgpt"
        val launch = ctx.packageManager.getLaunchIntentForPackage(gpt) ?: run { DebugLog.log("ChatGPT är inte installerad"); return false }
        DebugLog.log("ChatGPT installerad, upplåst=$unlocked, klickare=${PlayClicker.isEnabled(ctx)}")
        for (action in listOf(Intent.ACTION_ASSIST, "android.intent.action.VOICE_ASSIST", Intent.ACTION_VOICE_COMMAND)) {
            val i = Intent(action).setPackage(gpt).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ri = ctx.packageManager.resolveActivity(i, 0)
            DebugLog.log("ChatGPT $action -> ${ri?.activityInfo?.name ?: "finns inte"}")
            if (ri == null) continue
            try {
                ctx.startActivity(i)
            } catch (e: Exception) { DebugLog.log("ChatGPT $action gick inte: ${e.message}"); continue }
            // Syns ChatGPT verkligen? (assistent-genvägen gör inget om den inte startas av systemet)
            var shown = !PlayClicker.isEnabled(ctx)
            for (n in 0 until 8) { if (shown) break; delay(350); shown = PlayClicker.activePkg() == gpt }
            if (!shown) { DebugLog.log("ChatGPT-assistenten syntes inte (fönster ${PlayClicker.activePkg()}) – öppnar appen"); break }
            // Öppnade ChatGPT bara vanliga chatten? Tryck då på röstknappen (kräver tillgänglighetstjänsten).
            if (PlayClicker.isEnabled(ctx)) {
                PlayClicker.arm(gpt, 6_000, voiceButton = true)
                for (n in 0 until 15) { delay(400); PlayClicker.poke(); if (PlayClicker.clicked) break }
                PlayClicker.disarm()
            } else {
                RemoteLink.report("Slå på tillgänglighetstjänsten så kan appen trycka på ChatGPT:s röstknapp", true)
            }
            RemoteLink.report("ChatGPT startad")
            voicePkg = gpt; voiceAt = System.currentTimeMillis()
            return true
        }
        if (!unlocked || !PlayClicker.isEnabled(ctx)) return false
        PlayClicker.arm(gpt, 8_000, voiceButton = true)
        // Starta ChatGPT från början varje gång (annars hamnar man i förra samtalet där röstknappen kan saknas)
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        try { ctx.startActivity(launch) } catch (_: Exception) { PlayClicker.disarm(); return false }
        for (n in 0 until 20) {
            delay(400)
            PlayClicker.poke()
            if (PlayClicker.clicked) { RemoteLink.report("ChatGPT röstläge startat – prata på"); voicePkg = gpt; voiceAt = System.currentTimeMillis(); return true }
        }
        PlayClicker.disarm()
        RemoteLink.report("Hittade inte röstknappen i ChatGPT", true)
        voicePkg = gpt; voiceAt = System.currentTimeMillis()
        return true   // ChatGPT är i alla fall öppet
    }

    /** Öppnar Gemini och trycker på Live, så att man kan prata fritt med assistenten. */
    private suspend fun geminiLive(): Boolean {
        val gemini = "com.google.android.apps.bard"
        val launch = ctx.packageManager.getLaunchIntentForPackage(gemini) ?: return false
        if (!PlayClicker.isEnabled(ctx)) {
            RemoteLink.report("Slå på tillgänglighetstjänsten för att starta Gemini Live", true)
            return false
        }
        PlayClicker.arm(gemini, 8_000, liveButton = true)
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        try { ctx.startActivity(launch) } catch (_: Exception) { PlayClicker.disarm(); return false }
        for (n in 0 until 20) {
            delay(400)
            PlayClicker.poke()
            if (PlayClicker.clicked) {
                RemoteLink.report("Gemini Live startad – prata på")
                voicePkg = gemini; voiceAt = System.currentTimeMillis()
                return true
            }
        }
        PlayClicker.disarm()
        RemoteLink.report("Hittade inte Live-knappen i Gemini – startar vanliga assistenten", true)
        return false
    }

    private fun startVoice(tries: List<Pair<String, Intent>>) {
        for ((name, i) in tries) {
            if (i.action == null && i.component == null) continue
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                ctx.startActivity(i)
                RemoteLink.report("Röstassistent startad ($name)")
                return
            } catch (_: Exception) { }
        }
        RemoteLink.report("Ingen röstassistent kunde startas. Är Google-assistenten eller Gemini påslagen?", true)
        speak("Röstassistenten kunde inte startas")
    }

    /** Pausa annat, öppna appen (eller länken), starta uppspelning, läs upp. */
    private suspend fun openAndPlay(pkg: String?, intent: Intent?, name: String, playUri: Uri? = null) {
        if (pkg == null && intent == null) return

        // Samma app igen och den spelar redan: läs bara upp vad som spelas.
        val existing = controllerFor(pkg)
        if (intent == null && prefs.currentPkg == pkg && isPlaying(existing)) {
            speak("$name. ${title(existing) ?: ""}")
            return
        }

        Audiobook.yield()
        controllers().filter { it.packageName != pkg && isPlaying(it) }.forEach { it.transportControls.pause() }
        if (pkg != null) prefs.currentPkg = pkg
        speak(name)
        waitTtsIdle()   // låt klockan/namnet läsas klart innan appen börjar spela, så att rösterna inte pratar i mun på varandra

        DebugLog.log("Öppna: namn=$name paket=$pkg länk=${intent?.data} spelaUri=$playUri")
        // Låst telefon: tänd och lås upp om det går utan PIN, annars spela i bakgrunden utan att öppna appen.
        val canOpen = UnlockActivity.unlock(ctx, wakeNow)
        DebugLog.log("Upplåst=$canOpen")
        if (!canOpen) {
            if (pkg == null) { speak("Lås upp telefonen för att öppna länken"); return }
            RemoteLink.report("Telefonen är låst – startar $name i bakgrunden")
            mediaButtonTo(pkg, KeyEvent.KEYCODE_MEDIA_PLAY)
            var ok = false
            for (n in 0 until 25) {
                delay(400)
                val c = controllerFor(pkg) ?: continue
                if (playUri != null && n >= 2) { c.transportControls.playFromUri(playUri, android.os.Bundle()); delay(2500) }
                if (!isPlaying(controllerFor(pkg))) controllerFor(pkg)?.transportControls?.play()
                delay(800)
                if (isPlaying(controllerFor(pkg))) { ok = true; break }
            }
            if (ok) announceTitle(pkg) else speak("Lås upp telefonen för att starta $name")
            return
        }

        // Spotify-länk: be Spotify spela spellistan direkt (flera sätt, kontrollerar att musiken verkligen startar).
        val spPrefs = ctx.getSharedPreferences("spotify", Context.MODE_PRIVATE)
        if (intent != null && pkg == SPOTIFY && playUri?.scheme == "spotify" &&
            !(spPrefs.getString("method", null) == "klickare" && PlayClicker.isEnabled(ctx))
        ) {
            if (spotifyAutoplay(playUri, name)) return
        }

        // Länk + tillgänglighetstjänsten på: tryck på appens egen Spela-knapp.
        val useClicker = intent != null && pkg != null && PlayClicker.isEnabled(ctx)
        if (useClicker) PlayClicker.arm(pkg!!)

        val launch = intent ?: pkg?.let { ctx.packageManager.getLaunchIntentForPackage(it) }
        launch?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            try { ctx.startActivity(it) } catch (_: Exception) { speak("Kunde inte öppna") }
        }
        if (pkg == null) return
        if (useClicker) {
            for (n in 0 until 24) {           // upp till ca 10 s
                delay(400)
                PlayClicker.poke()
                if (PlayClicker.clicked) break
            }
            PlayClicker.disarm()
            if (PlayClicker.clicked) {
                if (pkg == SPOTIFY) spPrefs.edit().putString("method", "klickare").apply()
                RemoteLink.report("Startade \"$name\" med appens Spela-knapp")
                announceTitle(pkg)
                return
            }
            if (pkg == SPOTIFY && spPrefs.getString("method", null) == "klickare") spPrefs.edit().remove("method").apply()
            RemoteLink.report("Hittade ingen Spela-knapp i appen – provar på annat sätt", true)
        } else if (intent != null) {
            // En länk laddar ofta en ny bok/spellista – ge appen tid innan play.
            delay(2500)
        }

        // Vänta tills appen har en mediesession och starta uppspelningen.
        var started = false
        for (n in 0 until 20) {
            delay(400)
            val c = controllerFor(pkg)
            if (c != null) {
                if (playUri != null) {
                    // Be appen spela just den här länken (spellista, album, bok …)
                    c.transportControls.playFromUri(playUri, android.os.Bundle())
                    delay(3000)
                    if (!isPlaying(controllerFor(pkg))) controllerFor(pkg)?.transportControls?.play()
                } else if (!isPlaying(c)) c.transportControls.play()
                started = true
                break
            }
            if (n == 5) mediaButtonTo(pkg, KeyEvent.KEYCODE_MEDIA_PLAY)
        }
        if (!started) mediaButtonTo(pkg, KeyEvent.KEYCODE_MEDIA_PLAY)

        announceTitle(pkg)
    }

    private val SPOTIFY = "com.spotify.music"

    /** true när Spotify spelar något annat än innan (alltså den nya spellistan). */
    private suspend fun waitStarted(oldTitle: String?, ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        var playingSince = 0L
        while (System.currentTimeMillis() < end) {
            delay(400)
            val c = controllerFor(SPOTIFY)
            if (isPlaying(c)) {
                val t = title(c)
                if (oldTitle == null || (t != null && t != oldTitle)) return true
                // Samma titel som förut (spellistan fortsätter på samma låt): det räcker att det spelat en stund,
                // annars provas nästa sätt, som kan stänga av igen.
                val now = System.currentTimeMillis()
                if (playingSince == 0L) playingSince = now
                if (now - playingSince >= 1500) return true
            } else playingSince = 0L
        }
        return false
    }

    private suspend fun spotifyAutoplay(uri: Uri, name: String): Boolean {
        controllerFor(SPOTIFY)?.transportControls?.pause()
        delay(300)
        val oldTitle = title(controllerFor(SPOTIFY))
        val c0 = controllerFor(SPOTIFY)
        DebugLog.log("Spotify: länk=$uri session=${c0 != null} åtgärder=0x${java.lang.Long.toHexString(c0?.playbackState?.actions ?: 0)} titel=$oldTitle")
        val withPlay = Uri.parse(uri.toString().removeSuffix(":play") + ":play")
        val tries = listOf<Pair<String, suspend () -> Unit>>(
            "spela-från-sök" to {
                ctx.startActivity(Intent("android.media.action.MEDIA_PLAY_FROM_SEARCH").setData(uri)
                    .setPackage(SPOTIFY).putExtra(android.app.SearchManager.QUERY, "")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            ":play-länk" to {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, withPlay).setPackage(SPOTIFY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            "mediesession" to {
                if (controllerFor(SPOTIFY) == null) {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage(SPOTIFY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    delay(2500)
                }
                controllerFor(SPOTIFY)?.transportControls?.playFromUri(uri, android.os.Bundle())
            },
        )
        // Börja med sättet som fungerade förra gången, så går det fort.
        val prefs = ctx.getSharedPreferences("spotify", Context.MODE_PRIVATE)
        val best = prefs.getString("method", null)
        val ordered = tries.sortedBy { if (it.first == best) 0 else 1 }
        for ((how, run) in ordered) {
            try { run(); DebugLog.log("Spotify: provade $how") } catch (e: Exception) { DebugLog.log("Spotify: $how gick inte: ${e.javaClass.simpleName} ${e.message}"); continue }
            val ok = waitStarted(oldTitle, if (how == best) 5000 else 3500)
            val c = controllerFor(SPOTIFY)
            DebugLog.log("Spotify efter $how: spelar=${isPlaying(c)} titel=${title(c)} state=${c?.playbackState?.state}")
            if (ok) {
                prefs.edit().putString("method", how).apply()
                RemoteLink.report("Spotify spelar \"$name\" (sätt: $how)")
                announceTitle(SPOTIFY)
                return true
            }
        }
        RemoteLink.report("Spotify startade inte spellistan av sig själv – provar Spela-knappen", true)
        return false
    }

    /** Väntar tills vår egen röst har pratat klart (högst 20 s) och lägger till en kort paus. */
    private suspend fun waitTtsIdle() {
        if (!ttsReady) return
        delay(150)   // ge uppläsningen tid att komma igång innan vi frågar om den pratar
        var waited = 0
        while (tts.isSpeaking && waited < 20_000) { delay(150); waited += 150 }
        if (waited > 0) { DebugLog.log("Väntade ${waited} ms på att uppläsningen skulle bli klar"); delay(500) }
    }

    /** Läser upp texten och väntar tills rösten är klar. Returnerar false om det inte gick att tala. */
    private suspend fun speakAndWait(text: String, force: Boolean = false): Boolean {
        if ((!prefs.speech && !force) || !ttsReady || text.isBlank()) return false
        val id = "fkwait${++utterNo}"
        val d = kotlinx.coroutines.CompletableDeferred<Unit>()
        waiters[id] = d
        if (sayTts(text, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) { waiters.remove(id); return false }
        val maxMs = (4000L + text.length * 90L).coerceAtMost(if (force) 45_000L else 15_000L)
        if (kotlinx.coroutines.withTimeoutOrNull(maxMs) { d.await() } == null) { waiters.remove(id); DebugLog.log("Tal: ingen färdigsignal efter $maxMs ms") }
        return true
    }

    private suspend fun announceTitle(pkg: String) {
        val ep = epoch
        // Läs upp titeln när den finns. Spelar appen redan (t.ex. Storytels berättarröst) pausar vi den medan titeln läses
        // och startar den igen efter en kort paus, så att rösterna inte pratar i munnen på varandra.
        for (n in 0 until 10) {
            delay(500)
            val c = controllerFor(pkg)
            val t = title(c)
            if (ep != epoch) return   // en ny knapp har tryckts: läs inte upp titeln
            if (!t.isNullOrBlank()) {
                if (prefs.speech && ttsReady) {
                    if (pkg == SPOTIFY) {
                        // Musik pausas inte av oss (det blev "på, av, på" i Spotify). Titeln läses med ljudfokus så att
                        // Spotify själv sänker ljudet medan rösten pratar.
                        val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                            .setAudioAttributes(android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                            .build()
                        audio.requestAudioFocus(req)
                        try { speakAndWait(t) } finally { delay(300); audio.abandonAudioFocusRequest(req) }
                    } else {
                        // Berättarröst (t.ex. Storytel): pausa medan titeln läses och starta igen efter en kort paus.
                        val wasPlaying = isPlaying(c)
                        if (wasPlaying) { c?.transportControls?.pause(); delay(300) }
                        try { speakAndWait(t) }
                        finally { if (wasPlaying) { delay(500); controllerFor(pkg)?.transportControls?.play() } }
                    }
                }
                break
            }
        }
    }

    private var lowSpoken = false
    private fun battery(pct: Int?, charging: Boolean = false) {
        if (pct == null) return
        RemoteLink.battery = pct
        RemoteLink.charging = charging
        if (charging || pct > 20) lowSpoken = false
        if (pct <= 15 && !charging && !lowSpoken) { lowSpoken = true; speak("Fjärrkontrollens batteri är lågt, $pct procent. Sätt den på laddning.") }
    }

    private var b5Count = 0
    private var b5Job: Job? = null
    /** Knapp 5: ett eller två tryck gör knappens funktion, tre tryck inom en kort stund läser upp batteriet. */
    private fun button5(scope: kotlinx.coroutines.CoroutineScope) {
        b5Count++
        b5Job?.cancel()
        b5Job = scope.launch {
            if (b5Count >= 3) { b5Count = 0; speakBattery(); return@launch }
            delay(650)
            b5Count = 0
            selectButton(4)
        }
    }

    /** Ändrar medievolymen ett steg och spelar telefonens volymljud (under samtal: samtalsvolymen). */
    fun volume(up: Boolean) {
        if (callState == android.telephony.TelephonyManager.CALL_STATE_OFFHOOK) {
            audio.adjustStreamVolume(AudioManager.STREAM_VOICE_CALL,
                if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            return
        }
        RemoteLink.report("Volym ${if (up) "upp" else "ner"}: ${audio.getStreamVolume(AudioManager.STREAM_MUSIC)}/${audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}")
        audio.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            AudioManager.FLAG_SHOW_UI or AudioManager.FLAG_PLAY_SOUND
        )
    }

    private fun target(): MediaController? =
        controllerFor(prefs.currentPkg) ?: controllers().firstOrNull()

    fun playPause() {
        if (bookControls()) { Audiobook.toggle(ctx); return }
        val c = target()
        when {
            c != null -> if (isPlaying(c)) c.transportControls.pause() else c.transportControls.play()
            prefs.currentPkg != null -> mediaButtonTo(prefs.currentPkg!!, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            else -> mediaKeyGlobal(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    fun skip(forward: Boolean) {
        if (bookControls()) { Audiobook.seekBy(if (forward) 30_000 else -30_000); return }
        val c = target()
        val key = if (forward) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS
        when {
            c != null -> if (forward) c.transportControls.skipToNext() else c.transportControls.skipToPrevious()
            prefs.currentPkg != null -> mediaButtonTo(prefs.currentPkg!!, key)
            else -> mediaKeyGlobal(key)
        }
    }
}


/** Sätter vald svensk röst och hastighet på en TextToSpeech. Faller tillbaka på standardrösten om den valda saknas. */
fun applyTts(t: TextToSpeech, prefs: AppPrefs) {
    try {
        val want = prefs.ttsVoice
        if (want != null) t.voices?.firstOrNull { it.name == want }?.let { t.voice = it }
        t.setSpeechRate(prefs.ttsRate.coerceIn(0.5f, 1.6f))
    } catch (e: Exception) { DebugLog.log("Röstinställning misslyckades: ${e.message}") }
}
