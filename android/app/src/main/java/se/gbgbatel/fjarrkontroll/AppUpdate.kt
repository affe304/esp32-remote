package se.gbgbatel.fjarrkontroll

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Appen uppdaterar sig själv: senaste releasen hämtas från GitHub och lämnas till Androids paketinstallerare.
 * Android frågar en gång om appen får installera appar, och bekräftar sedan varje uppdatering i sin egen ruta.
 */
object AppUpdate {
    const val ACTION = "se.gbgbatel.fjarrkontroll.INSTALL_STATUS"
    private const val BASE = "https://github.com/affe304/esp32-remote/releases/download/"

    var busy by mutableStateOf(false)
    var progress by mutableStateOf(-1)         // 0–100 under nedladdning
    var msg by mutableStateOf<String?>(null)   // status eller fel att visa i appen
    private var waitingPermission = false
    private var toasted = false

    fun installed(ctx: Context): Int = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
    } catch (_: Exception) { 0 }

    /** Kort notis en gång per start när en nyare version finns. */
    fun toastIfNewer(ctx: Context) {
        val latest = RemoteLink.latestFw
        if (!toasted && latest > installed(ctx)) {
            toasted = true
            Toast.makeText(ctx, "Ny version av appen finns ($latest). Uppdatera under Appen.", Toast.LENGTH_LONG).show()
        }
    }

    /** Startar uppdateringen. Ber först om tillstånd att installera appar om det saknas. */
    fun start(act: Activity) {
        if (busy) return
        val v = RemoteLink.latestFw
        if (v <= 0) { msg = "Sök efter ny version först."; return }
        if (!act.packageManager.canRequestPackageInstalls()) {
            waitingPermission = true
            msg = "Slå på \"Tillåt från den här källan\" och gå tillbaka, så fortsätter uppdateringen."
            try {
                act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName)))
            } catch (e: Exception) { waitingPermission = false; msg = "Kunde inte öppna inställningen: ${e.message}" }
            return
        }
        busy = true; progress = 0; msg = "Laddar ner version $v…"
        RemoteLink.scope.launch {
            val f = File(act.cacheDir, "update.apk")
            val err = withContext(Dispatchers.IO) {
                download("$BASE" + "v$v/fjarrkontroll-v$v.apk", f) { progress = it; msg = "Laddar ner version $v: $it %" }
                    ?: run { withContext(Dispatchers.Main) { msg = "Lämnar över till Android…" }; install(act, f) }
            }
            f.delete()
            busy = false; progress = -1
            msg = err?.let { "Uppdateringen misslyckades: $it" }
        }
    }

    /** Anropas från onResume: fortsätter uppdateringen när tillståndet nyss slagits på. */
    fun resume(act: Activity) {
        if (!waitingPermission) return
        waitingPermission = false
        if (act.packageManager.canRequestPackageInstalls()) start(act)
        else msg = "Appen fick inte tillstånd att installera uppdateringar."
    }

    private fun download(url: String, f: File, onPct: (Int) -> Unit): String? {
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "fjarrkontroll-app")
            if (c.responseCode != 200) return "Nedladdningen svarade ${c.responseCode}."
            val len = c.contentLengthLong
            var got = 0L; var last = -1
            c.inputStream.use { input -> f.outputStream().use { out ->
                val b = ByteArray(32768)
                while (true) {
                    val k = input.read(b); if (k <= 0) break
                    out.write(b, 0, k); got += k
                    if (len > 0) { val p = (got * 100 / len).toInt(); if (p != last) { last = p; onPct(p) } }
                }
            } }
            if (len > 0 && got != len) "Nedladdningen avbröts." else null
        } catch (e: Exception) { "${e.javaClass.simpleName}: ${e.message}" }
        finally { c?.disconnect() }
    }

    private fun install(act: Activity, apk: File): String? = try {
        val pi = act.packageManager.packageInstaller
        val sp = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        sp.setAppPackageName(act.packageName)
        sp.setSize(apk.length())
        // Från Android 12 kan senare uppdateringar gå utan bekräftelse när appen själv installerade förra versionen
        if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(sp)
        pi.openSession(id).use { s ->
            apk.inputStream().use { input -> s.openWrite("app.apk", 0, apk.length()).use { out ->
                input.copyTo(out, 65536); s.fsync(out)
            } }
            val i = Intent(act, MainActivity::class.java).setAction(ACTION)
            val fl = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(PendingIntent.getActivity(act, id, i, fl).intentSender)
        }
        null
    } catch (e: Exception) { "${e.javaClass.simpleName}: ${e.message}" }

    /** Svar från Androids paketinstallerare. */
    fun onInstallIntent(act: Activity, i: Intent?) {
        if (i == null || i.action != ACTION) return
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                              else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_INTENT)
                try { if (confirm != null) act.startActivity(confirm) } catch (e: Exception) { msg = "Kunde inte visa installationen: ${e.message}" }
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            PackageInstaller.STATUS_FAILURE_ABORTED -> msg = "Uppdateringen avbröts."
            else -> msg = "Installationen misslyckades. " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "")
        }
    }
}
