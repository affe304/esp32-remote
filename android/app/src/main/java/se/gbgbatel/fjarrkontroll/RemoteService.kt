package se.gbgbatel.fjarrkontroll

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Håller Bluetooth-anslutningen till fjärrkontrollen igång i bakgrunden. */
class RemoteService : Service() {
    private var loop: Job? = null
    private var quarter: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        RemoteLink.init(this)
        // Slås Bluetooth av och på får appen ingen tydlig frånkoppling, och då ser anslutningen "Ansluten" ut fast
        // inga knapptryck kommer fram. Därför rensas anslutningen när Bluetooth stängs av, och sedan ansluts den på nytt.
        try {
            registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val st = i.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1)
                    if (st == android.bluetooth.BluetoothAdapter.STATE_TURNING_OFF || st == android.bluetooth.BluetoothAdapter.STATE_OFF) {
                        RemoteLink.ble.close(); RemoteLink.connected = false
                        RemoteLink.report("Bluetooth är avstängt. Ansluter igen när det slås på.")
                    } else if (st == android.bluetooth.BluetoothAdapter.STATE_ON) {
                        RemoteLink.ble.close(); RemoteLink.connected = false
                        RemoteLink.report("Bluetooth är på igen. Ansluter…")
                    }
                }
            }, android.content.IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED))
        } catch (e: Exception) { RemoteLink.report("Kunde inte lyssna på Bluetooth: ${e.message}", true) }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("remote", "Fjärrkontroll", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, "remote")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Fjärrkontrollen är aktiv")
            .setContentText("Knapparna styr uppspelningen")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        try {
            ServiceCompat.startForeground(this, 1, notification(), type)
        } catch (e: Exception) {
            RemoteLink.report("Kunde inte starta tjänsten: ${e.message}", true)
            stopSelf()
            return START_NOT_STICKY
        }
        if (loop?.isActive != true) {
            loop = RemoteLink.scope.launch {
                while (isActive) {
                    if (!RemoteLink.wantConnection()) {          // Anslut automatiskt av, eller Koppla från
                        if (RemoteLink.connected || RemoteLink.ble.isConnected) { RemoteLink.ble.close(); RemoteLink.connected = false }
                        delay(1_000)
                        continue
                    }
                    if (!RemoteLink.connected || !RemoteLink.ble.isConnected) {
                        RemoteLink.connected = false
                        RemoteLink.connectOnce()
                    }
                    delay(if (RemoteLink.connected) 5_000 else 500)
                }
            }
        }
        if (quarter?.isActive != true) {
            quarter = RemoteLink.scope.launch {
                var lastSlot = -1
                while (isActive) {
                    val c = java.util.Calendar.getInstance()
                    val min = c.get(java.util.Calendar.MINUTE)
                    val slot = c.get(java.util.Calendar.DAY_OF_YEAR) * 100 + c.get(java.util.Calendar.HOUR_OF_DAY) * 4 + min / 15
                    if (min % 15 == 0 && slot != lastSlot) {
                        lastSlot = slot
                        if (RemoteLink.prefs.quietQuarter && RemoteLink.prefs.isQuietNow()) RemoteLink.actions.announceQuarter()
                    }
                    launch(kotlinx.coroutines.Dispatchers.IO) { Audiobook.autoSync(this@RemoteService) }
                    delay(20_000)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        loop?.cancel(); quarter?.cancel()
        super.onDestroy()
    }
}

/** Behövs bara för att appen ska få se och styra andra appars uppspelning. */
class MediaListener : NotificationListenerService()

/** Startar tjänsten efter omstart av telefonen eller uppdatering av appen. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        RemoteLink.init(context)
        if (RemoteLink.prefs.serviceOn) {
            try { RemoteLink.startService(context) } catch (_: Exception) {}
        }
    }
}
