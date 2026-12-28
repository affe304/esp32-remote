package se.gbgbatel.fjarrkontroll

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.PowerManager
import android.provider.OpenableColumns
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Egen ljudbokspelare för filer som ligger på telefonen (mp3, m4a, m4b ...).
 * Minns var man slutade. Styrs av fjärrkontrollens knappar via MediaActions.
 */
object Audiobook {
    /** Sant när ljudboken är den som fjärrens play/nästa/föregående ska styra. */
    @Volatile var owns = false

    private var mp: MediaPlayer? = null
    private var files: List<Uri> = emptyList()
    private var index = 0
    private var key = ""
    private var saveJob: Job? = null
    private var focusReq: AudioFocusRequest? = null
    private var appCtx: Context? = null

    val isPlaying: Boolean get() = try { mp?.isPlaying == true } catch (e: Exception) { false }
    val isLoaded: Boolean get() = mp != null

    private fun sp(c: Context) = c.getSharedPreferences("audiobook", Context.MODE_PRIVATE)

    fun serialize(uris: List<Uri>): String = uris.joinToString("|") { it.toString() }
    fun parse(s: String): List<Uri> = s.split("|").filter { it.isNotBlank() }.map { Uri.parse(it) }

    fun displayName(c: Context, u: Uri): String = try {
        c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: u.lastPathSegment ?: "Ljudbok"
    } catch (e: Exception) { "Ljudbok" }

    fun cleanTitle(n: String): String = n.substringBeforeLast('.').replace('_', ' ').trim()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            DebugLog.log("Ljudbok: tappade ljudfokus ($change), pausar")
            pause()
        }
    }

    private fun requestFocus(c: Context) {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs())
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusReq = req
        am.requestAudioFocus(req)
    }

    private fun abandonFocus(c: Context) {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        focusReq?.let { am.abandonAudioFocusRequest(it) }
        focusReq = null
    }

    private fun attrs() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** Öppnar fil nr i i listan och hoppar till ms. Måste köras utanför huvudtråden (kan ta en stund). */
    @Synchronized
    private fun load(c: Context, i: Int, posMs: Int): Boolean {
        release(c, save = false)
        val p = MediaPlayer()
        return try {
            p.setAudioAttributes(attrs())
            p.setWakeMode(c, PowerManager.PARTIAL_WAKE_LOCK)
            p.setDataSource(c, files[i])
            p.prepare()
            if (posMs in 1 until p.duration) p.seekTo(posMs)
            p.setOnCompletionListener { onDone() }
            p.setOnErrorListener { _, w, e -> DebugLog.log("Ljudbok: fel $w/$e"); true }
            mp = p
            index = i
            true
        } catch (e: Exception) {
            DebugLog.log("Ljudbok: kunde inte öppna fil: ${e.javaClass.simpleName} ${e.message}")
            try { p.release() } catch (_: Exception) {}
            false
        }
    }

    private fun onDone() {
        val c = appCtx ?: return
        if (index + 1 < files.size) {
            DebugLog.log("Ljudbok: nästa fil ${index + 2}/${files.size}")
            if (load(c, index + 1, 0)) { mp?.start(); startSaving(c) }
        } else {
            DebugLog.log("Ljudbok: slut")
            sp(c).edit().remove("$key.i").remove("$key.p").apply()
            release(c, save = false)
        }
    }

    private fun startSaving(c: Context) {
        saveJob?.cancel()
        saveJob = RemoteLink.scope.launch {
            while (true) { delay(5000); save(c) }
        }
    }

    private fun save(c: Context) {
        val p = mp ?: return
        try { sp(c).edit().putInt("$key.i", index).putInt("$key.p", p.currentPosition).apply() } catch (_: Exception) {}
    }

    @Synchronized
    private fun release(c: Context, save: Boolean) {
        saveJob?.cancel(); saveJob = null
        if (save) save(c)
        try { mp?.release() } catch (_: Exception) {}
        mp = null
        abandonFocus(c)
    }

    /**
     * Förbereder boken. Samma bok som redan spelar: pausa. Returnerar (vad som ska sägas, ska uppspelning startas efteråt).
     * Anroparen säger texten och anropar sedan resume(). Körs på en bakgrundstråd.
     */
    fun toggleBook(c: Context, uris: List<Uri>): Pair<String, Boolean> {
        appCtx = c.applicationContext
        if (uris.isEmpty()) return "Ingen ljudbok vald" to false
        val k = uris.joinToString("|").hashCode().toString()
        if (isLoaded && k == key) {
            return if (isPlaying) { pause(); "Pausad" to false } else { owns = true; "Ljudbok" to true }
        }
        key = k
        files = uris
        val s = sp(c)
        val i = s.getInt("$k.i", 0).coerceIn(0, uris.size - 1)
        val pos = s.getInt("$k.p", 0)
        if (!load(c, i, pos)) { key = ""; return "Kunde inte öppna ljudboken" to false }
        owns = true
        val min = pos / 60000
        return (if (pos > 5000) "Ljudbok. Fortsätter efter $min minuter" else "Ljudbok. Börjar från början") to true
    }

    fun resume(c: Context) {
        val p = mp ?: return
        owns = true
        requestFocus(c)
        try { p.start(); startSaving(c) } catch (e: Exception) { DebugLog.log("Ljudbok start: ${e.message}") }
    }

    fun pause() {
        val c = appCtx
        try { if (mp?.isPlaying == true) mp?.pause() } catch (_: Exception) {}
        saveJob?.cancel(); saveJob = null
        if (c != null) save(c)
    }

    /** Play/paus när ljudboken styr. */
    fun toggle(c: Context) { if (isPlaying) pause() else resume(c) }

    fun seekBy(deltaMs: Int) {
        val p = mp ?: return
        try {
            val dur = p.duration
            var t = p.currentPosition + deltaMs
            val c = appCtx
            if (t < 0 && index > 0 && c != null) {            // bakåt förbi filens början: föregående fil
                val was = isPlaying
                if (load(c, index - 1, 0)) { val d = mp!!.duration; mp?.seekTo((d + t).coerceAtLeast(0)); if (was) resume(c) }
                return
            }
            if (t >= dur) { onDone(); return }
            p.seekTo(t.coerceAtLeast(0))
        } catch (e: Exception) { DebugLog.log("Ljudbok seek: ${e.message}") }
    }

    fun title(c: Context): String =
        if (files.isEmpty()) "Ljudbok" else cleanTitle(displayName(c, files[index]))

    fun status(c: Context): String {
        val p = mp ?: return "Ingen ljudbok"
        val min = try { p.currentPosition / 60000 } catch (e: Exception) { 0 }
        return "${if (isPlaying) "" else "Pausad. "}Ljudbok, ${title(c)}. $min minuter in."
    }

    /** Annan app tar över: pausa och släpp styrningen. */
    fun yield() {
        pause()
        owns = false
    }
}
