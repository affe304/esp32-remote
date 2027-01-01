package se.gbgbatel.fjarrkontroll

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Hämtning och inläsning av ljudböcker. Hör till appen, inte till en sida, så den fortsätter när man går
 * till en annan sida, lämnar appen eller släcker skärmen.
 */
object BookFetch {
    /** Vad som pågår ("Hämtar … 45 MB"), annars null. */
    var status by mutableStateOf<String?>(null)
        private set
    /** Resultatet, tills ljudbokssidan har visat det. */
    var message by mutableStateOf<String?>(null)
    /** Räknas upp när något är klart, så att sidorna läser om biblioteket. */
    var version by mutableIntStateOf(0)
        private set

    const val CHANNEL = "bookfetch"
    private const val DONE_ID = 4

    /** work körs på bakgrundstråd, får en funktion för att visa läget och returnerar resultatet som ska visas. */
    fun start(c: Context, first: String, work: ((String) -> Unit) -> String) {
        if (status != null) return
        val app = c.applicationContext
        status = first
        message = null
        app.getSystemService(NotificationManager::class.java).cancel(DONE_ID)
        try { app.startForegroundService(Intent(app, FetchService::class.java)) } catch (e: Exception) { DebugLog.log("Hämttjänst: ${e.message}") }
        RemoteLink.scope.launch(Dispatchers.IO) {
            val lock = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fjarrkontroll:bokhamtning")
            lock.acquire(2 * 3600_000L)
            var shown = 0L
            val result = try {
                work { t ->
                    val now = System.currentTimeMillis()
                    if (t != status) status = t
                    if (now - shown > 1000) { shown = now; FetchService.show(app, t) }
                }
            } catch (e: Exception) {
                DebugLog.log("Ljudbokshämtning: ${e.javaClass.simpleName} ${e.message}")
                "Det gick inte: ${e.message}"
            } finally { if (lock.isHeld) lock.release() }
            launch(Dispatchers.Main) {
                status = null
                version++
                app.stopService(Intent(app, FetchService::class.java))
                if (inFront()) message = result else notifyDone(app, result)
            }
        }
    }

    private fun inFront(): Boolean = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
        .importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

    fun channel(c: Context) = c.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(CHANNEL, "Hämtning av ljudböcker", NotificationManager.IMPORTANCE_LOW))

    fun builder(c: Context, title: String, text: String): Notification.Builder = Notification.Builder(c, CHANNEL)
        .setSmallIcon(R.drawable.bk_headphones).setContentTitle(title).setContentText(text)
        .setContentIntent(PendingIntent.getActivity(c, 8,
            Intent(c, MainActivity::class.java).putExtra("open", "books").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

    private fun notifyDone(c: Context, text: String) = try {
        channel(c)
        c.getSystemService(NotificationManager::class.java).notify(DONE_ID, builder(c, "Ljudböcker", text).setAutoCancel(true).build())
    } catch (e: Exception) { DebugLog.log("Avisering: ${e.message}") }
}

/** Håller appen vid liv medan böcker hämtas och visar läget i aviseringsfältet. */
class FetchService : Service() {
    companion object {
        private const val ID = 3
        @Volatile private var running = false

        fun show(c: Context, text: String) {
            if (running) try { c.getSystemService(NotificationManager::class.java).notify(ID, note(c, text)) } catch (_: Exception) {}
        }

        private fun note(c: Context, text: String) = BookFetch.builder(c, "Ljudböcker", text).setOngoing(true).setOnlyAlertOnce(true).setProgress(0, 0, true).build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            BookFetch.channel(this)
            ServiceCompat.startForeground(this, ID, note(this, BookFetch.status ?: "Klar"), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
            running = true
        } catch (e: Exception) { DebugLog.log("Hämttjänst: ${e.message}") }
        if (BookFetch.status == null) stopSelf()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() { running = false; super.onDestroy() }
}
