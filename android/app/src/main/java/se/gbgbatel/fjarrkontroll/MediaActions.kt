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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Utför knapptrycken: startar rätt app, startar uppspelning, styr play/paus/nästa
 * på den app som senast valdes och läser upp vad som händer.
 */
class MediaActions(private val ctx: Context, private val prefs: AppPrefs) {

    private var ttsReady = false
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(ctx) { st ->
            if (st == TextToSpeech.SUCCESS) {
                tts.language = Locale("sv", "SE")
                ttsReady = true
            }
        }
    }
    private val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val listener = ComponentName(ctx, MediaListener::class.java)
    private var selectJob: Job? = null

    fun speak(text: String) {
        if (prefs.speech && ttsReady && text.isNotBlank()) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "fk")
        }
    }

    private fun controllers(): List<MediaController> =
        try { msm.getActiveSessions(listener) } catch (e: SecurityException) { emptyList() }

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

    suspend fun handle(evt: String) {
        when {
            evt.length == 2 && evt[0] == 'B' && evt[1].isDigit() -> selectButton(evt[1] - '1')
            evt == "PLAY" -> playPause()
            evt == "NEXT" -> skip(true)
            evt == "PREV" -> skip(false)
            evt == "VOLUP" -> volume(true)
            evt == "VOLDN" -> volume(false)
            evt.startsWith("BAT ") -> battery(evt.substring(4).trim().toIntOrNull())
        }
    }

    /** Snabbvalsknapp: pausa annat, öppna appen, starta uppspelning, läs upp. */
    suspend fun selectButton(i: Int) {
        if (i !in 0..4) return
        val pkg = prefs.pkg(i)
        if (pkg == null) { speak("Knapp ${i + 1} har ingen app vald"); return }
        val name = appName(pkg)

        // Samma app igen och den spelar redan: läs bara upp vad som spelas.
        val existing = controllerFor(pkg)
        if (prefs.currentPkg == pkg && isPlaying(existing)) {
            speak("$name. ${title(existing) ?: ""}")
            return
        }

        controllers().filter { it.packageName != pkg && isPlaying(it) }.forEach { it.transportControls.pause() }
        prefs.currentPkg = pkg
        speak(name)

        ctx.packageManager.getLaunchIntentForPackage(pkg)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            try { ctx.startActivity(it) } catch (_: Exception) {}
        }

        // Vänta tills appen har en mediesession och starta uppspelningen.
        var started = false
        for (n in 0 until 20) {
            delay(400)
            val c = controllerFor(pkg)
            if (c != null) {
                if (!isPlaying(c)) c.transportControls.play()
                started = true
                break
            }
            if (n == 5) mediaButtonTo(pkg, KeyEvent.KEYCODE_MEDIA_PLAY)
        }
        if (!started) mediaButtonTo(pkg, KeyEvent.KEYCODE_MEDIA_PLAY)

        // Läs upp titeln när den finns.
        for (n in 0 until 10) {
            delay(500)
            val t = title(controllerFor(pkg))
            if (!t.isNullOrBlank()) { delay(600); speak(t); break }
        }
    }

    private fun battery(pct: Int?) {
        if (pct == null) return
        RemoteLink.battery = pct
        if (pct <= 15) speak("Fjärrkontrollens batteri är lågt, $pct procent. Sätt den på laddning.")
    }

    /** Ändrar medievolymen ett steg och spelar telefonens volymljud. */
    fun volume(up: Boolean) {
        audio.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            AudioManager.FLAG_SHOW_UI or AudioManager.FLAG_PLAY_SOUND
        )
    }

    private fun target(): MediaController? =
        controllerFor(prefs.currentPkg) ?: controllers().firstOrNull()

    fun playPause() {
        val c = target()
        when {
            c != null -> if (isPlaying(c)) c.transportControls.pause() else c.transportControls.play()
            prefs.currentPkg != null -> mediaButtonTo(prefs.currentPkg!!, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            else -> mediaKeyGlobal(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    fun skip(forward: Boolean) {
        val c = target()
        val key = if (forward) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS
        when {
            c != null -> if (forward) c.transportControls.skipToNext() else c.transportControls.skipToPrevious()
            prefs.currentPkg != null -> mediaButtonTo(prefs.currentPkg!!, key)
            else -> mediaKeyGlobal(key)
        }
    }
}
