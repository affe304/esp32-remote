package se.gbgbatel.fjarrkontroll

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Ljudbokens mediesession: låsskärm, aviseringsfält, hörlursknappar. */
object BookSession {
    private var session: MediaSession? = null
    val token: MediaSession.Token? get() = session?.sessionToken

    private fun get(c: Context): MediaSession = session ?: MediaSession(c.applicationContext, "ljudbok").also { s ->
        val app = c.applicationContext
        s.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = Audiobook.resume(app)
            override fun onPause() = Audiobook.pause()
            override fun onStop() = Audiobook.pause()
            override fun onSeekTo(pos: Long) = Audiobook.seekTo(pos.toInt())
            override fun onRewind() = Audiobook.seekBy(-30_000)
            override fun onFastForward() = Audiobook.seekBy(30_000)
            override fun onSkipToNext() = Audiobook.seekBy(30_000)
            override fun onSkipToPrevious() = Audiobook.seekBy(-30_000)
        })
        session = s
    }

    /** Speglar spelarens läge. Anropas från flera trådar, så arbetet görs på huvudtråden. */
    fun update(c: Context, seekingTo: Int? = null) {
        val app = c.applicationContext
        RemoteLink.scope.launch(Dispatchers.Main) {
            try {
                if (!Audiobook.isLoaded) {
                    session?.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_STOPPED, 0, 0f).build())
                    session?.isActive = false
                    app.stopService(Intent(app, BookService::class.java))
                    return@launch
                }
                val s = get(app)
                val playing = Audiobook.isPlaying
                val book = Audiobook.bookTitle(app)
                val file = Audiobook.title(app)
                s.setMetadata(MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, file)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, if (book != file) book else "Ljudbok")
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, Audiobook.durationMs.toLong())
                    .build())
                s.setPlaybackState(PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD)
                    .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                        (seekingTo ?: Audiobook.positionMs).toLong(), if (playing) Audiobook.speed else 0f)
                    .build())
                s.isActive = true
                if (playing || BookService.running) app.startForegroundService(Intent(app, BookService::class.java))
            } catch (e: Exception) { DebugLog.log("Mediesession: ${e.javaClass.simpleName} ${e.message}") }
        }
    }
}

/** Håller uppspelningen vid liv när skärmen är släckt och visar spelaren i aviseringsfältet. */
class BookService : Service() {
    companion object {
        @Volatile var running = false
        private const val ID = 2
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("book", "Ljudbok", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "toggle" -> Audiobook.toggle(this)
            "back" -> Audiobook.seekBy(-30_000)
            "fwd" -> Audiobook.seekBy(30_000)
        }
        try {
            ServiceCompat.startForeground(this, ID, notification(), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
            // Pausad: aviseringen får svepas bort, men ligger kvar tills dess.
            if (!Audiobook.isPlaying) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        } catch (e: Exception) { DebugLog.log("Ljudbokstjänst: ${e.message}") }
        return START_NOT_STICKY
    }

    private fun action(icon: Int, title: String, act: String): Notification.Action = Notification.Action.Builder(
        Icon.createWithResource(this, icon), title,
        PendingIntent.getService(this, act.hashCode(), Intent(this, BookService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE)
    ).build()

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 7,
            Intent(this, MainActivity::class.java).putExtra("open", "books").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val playing = Audiobook.isPlaying
        return Notification.Builder(this, "book")
            .setSmallIcon(R.drawable.bk_headphones)
            .setContentTitle(Audiobook.title(this))
            .setContentText(Audiobook.bookTitle(this))
            .setContentIntent(open)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(R.drawable.bk_replay, "Bakåt 30 sekunder", "back"))
            .addAction(action(if (playing) R.drawable.bk_pause else R.drawable.bk_play, if (playing) "Paus" else "Spela", "toggle"))
            .addAction(action(R.drawable.bk_next, "Framåt 30 sekunder", "fwd"))
            .setStyle(Notification.MediaStyle().setMediaSession(BookSession.token).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    override fun onDestroy() {
        running = false
        getSystemService(NotificationManager::class.java).cancel(ID)
        super.onDestroy()
    }
}
