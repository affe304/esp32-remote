package se.gbgbatel.fjarrkontroll

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Pratar med ESP32:ans inställningstjänst över Bluetooth LE. */
@SuppressLint("MissingPermission")
class BleClient(private val ctx: Context) {

    companion object {
        val SVC: UUID = UUID.fromString("6e7f0001-8a4b-4d2c-9a1e-2b3c4d5e6f70")
        val CHR: UUID = UUID.fromString("6e7f0002-8a4b-4d2c-9a1e-2b3c4d5e6f70")
        val EVT: UUID = UUID.fromString("6e7f0003-8a4b-4d2c-9a1e-2b3c4d5e6f70")
        val OTA: UUID = UUID.fromString("6e7f0004-8a4b-4d2c-9a1e-2b3c4d5e6f70")
        val VER: UUID = UUID.fromString("6e7f0005-8a4b-4d2c-9a1e-2b3c4d5e6f70")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val NAME_PREFIX = "ESP32"
        const val EXACT_NAME = "ESP32 Fjärrkontroll"
    }

    private val main = Handler(Looper.getMainLooper())
    private val mutex = Mutex()
    private val adapter: BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private var gatt: BluetoothGatt? = null
    private var chr: BluetoothGattCharacteristic? = null
    private var otaChr: BluetoothGattCharacteristic? = null
    private var verChr: BluetoothGattCharacteristic? = null
    var mtu: Int = 23
        private set

    @Volatile private var pending: CancellableContinuation<Any?>? = null

    /** Anropas på huvudtråden när anslutningen bryts. */
    var onDisconnected: (() -> Unit)? = null

    /** Anropas på huvudtråden när ESP32:an skickar en knapphändelse ("B1", "PLAY" ...). */
    var onEvent: ((String) -> Unit)? = null

    val isConnected: Boolean get() = chr != null

    val isEnabled: Boolean get() = adapter?.isEnabled == true

    private fun resume(v: Any?) {
        val p = pending
        pending = null
        if (p?.isActive == true) p.resume(v)
    }

    private fun fail(msg: String) {
        val p = pending
        pending = null
        if (p?.isActive == true) p.resumeWithException(IOException(msg))
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                resume(true)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val wasReady = chr != null
                fail("Anslutningen bröts (kod $status)")
                g.close()
                if (gatt === g) { gatt = null; chr = null }
                if (wasReady) main.post { onDisconnected?.invoke() }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = resume(mtu)

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) =
            resume(status == BluetoothGatt.GATT_SUCCESS)

        @Deprecated("Används på Android 12 och äldre")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                if (status == BluetoothGatt.GATT_SUCCESS) resume(c.value) else fail("Läsning misslyckades ($status)")
            }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) resume(value) else fail("Läsning misslyckades ($status)")
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) resume(true) else fail("Skrivning misslyckades ($status)")
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: android.bluetooth.BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) resume(true) else fail("Kunde inte slå på händelser ($status)")
        }

        @Deprecated("Används på Android 12 och äldre")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                handleChanged(c.uuid, c.value ?: return)
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            handleChanged(c.uuid, value)
        }
    }

    private fun handleChanged(uuid: UUID, value: ByteArray) {
        if (uuid == EVT) {
            val text = String(value, Charsets.UTF_8).trim()
            main.post { onEvent?.invoke(text) }
        }
    }

    /** Prenumererar på knapphändelser (kräver firmware v4). */
    suspend fun enableEvents() = mutex.withLock {
        val g = gatt ?: throw IOException("Inte ansluten")
        val c = g.getService(SVC)?.getCharacteristic(EVT)
            ?: throw IOException("Firmware v4 krävs för att appen ska ta emot knapptryck")
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(CCCD) ?: throw IOException("Händelser saknas i firmware")
        val on = android.bluetooth.BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        op {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(d, on) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run { d.value = on; g.writeDescriptor(d) }
            }
        }
        Unit
    }

    private suspend fun op(timeoutMs: Long = 10_000, start: () -> Boolean): Any? =
        withTimeout(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                pending = cont
                if (!start()) {
                    pending = null
                    cont.resumeWithException(IOException("Bluetooth var upptaget, försök igen"))
                }
            }
        }

    /** Parkopplade enheter vars namn börjar med "ESP32". */
    fun bondedRemotes(): List<BluetoothDevice> =
        adapter?.bondedDevices.orEmpty()
            .filter { (it.name ?: "").startsWith(NAME_PREFIX) }
            .sortedBy { if (it.name == EXACT_NAME) 0 else 1 }

    /** Tvingar Android att glömma sparade tjänster (dold men välkänd metod). */
    private fun refreshCache(g: BluetoothGatt): Boolean = runCatching {
        g.javaClass.getMethod("refresh").invoke(g) as Boolean
    }.getOrDefault(false)

    /** Söker efter en annonserande ESP32 i upp till [timeoutMs] ms. */
    suspend fun scan(timeoutMs: Long = 8_000): BluetoothDevice? {
        val scanner = adapter?.bluetoothLeScanner ?: return null
        return suspendCancellableCoroutine { cont ->
            var done = false
            lateinit var scb: ScanCallback
            val finish = { d: BluetoothDevice? ->
                if (!done) {
                    done = true
                    runCatching { scanner.stopScan(scb) }
                    if (cont.isActive) cont.resume(d)
                }
            }
            scb = object : ScanCallback() {
                override fun onScanResult(type: Int, r: ScanResult) {
                    val name = r.scanRecord?.deviceName ?: r.device.name ?: ""
                    if (name.startsWith(NAME_PREFIX)) main.post { finish(r.device) }
                }
                override fun onScanFailed(errorCode: Int) { main.post { finish(null) } }
            }
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanner.startScan(null, settings, scb)
            main.postDelayed({ finish(null) }, timeoutMs)
            cont.invokeOnCancellation { main.post { finish(null) } }
        }
    }

    suspend fun connect(device: BluetoothDevice) = mutex.withLock {
        closeInternal()
        op(30_000) {
            gatt = device.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
            gatt != null
        }
        mtu = (runCatching { op(5_000) { gatt!!.requestMtu(247) } }.getOrNull() as? Int) ?: 23
        refreshCache(gatt!!)
        kotlinx.coroutines.delay(300)
        val ok = op(10_000) { gatt!!.discoverServices() } as Boolean
        if (!ok) throw IOException("Kunde inte läsa fjärrkontrollens tjänster")
        otaChr = gatt!!.getService(SVC)?.getCharacteristic(OTA)
        verChr = gatt!!.getService(SVC)?.getCharacteristic(VER)
        chr = gatt!!.getService(SVC)?.getCharacteristic(CHR)
        if (chr == null) {
            closeInternal()
            throw IOException("${device.name ?: "Enheten"} saknar inställningstjänsten. Är firmware v3 flashad?")
        }
    }

    /** "typ;version", t.ex. "fnk0104s;8". null = firmware utan uppdateringsstöd. */
    suspend fun readVersion(): String? = mutex.withLock {
        val g = gatt ?: return@withLock null
        val c = verChr ?: return@withLock null
        val v = op { g.readCharacteristic(c) } as ByteArray
        String(v, Charsets.UTF_8)
    }

    val supportsOta: Boolean get() = otaChr != null

    fun highPriority() {
        runCatching { gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
    }

    /** Skickar en bit firmware (med kvittens, så att inget tappas). */
    suspend fun writeOta(bytes: ByteArray) = mutex.withLock {
        val g = gatt ?: throw IOException("Inte ansluten")
        val c = otaChr ?: throw IOException("Fjärrkontrollen saknar uppdateringsstöd")
        op(15_000) {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    c.value = bytes
                    g.writeCharacteristic(c)
                }
            }
        }
        Unit
    }

    suspend fun read(): String = mutex.withLock {
        val g = gatt ?: throw IOException("Inte ansluten")
        val c = chr ?: throw IOException("Inte ansluten")
        val v = op { g.readCharacteristic(c) } as ByteArray
        String(v, Charsets.UTF_8)
    }

    suspend fun write(text: String) = mutex.withLock {
        val g = gatt ?: throw IOException("Inte ansluten")
        val c = chr ?: throw IOException("Inte ansluten")
        val bytes = text.toByteArray(Charsets.UTF_8)
        op {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    c.value = bytes
                    g.writeCharacteristic(c)
                }
            }
        }
        Unit
    }

    private fun closeInternal() {
        chr = null
        otaChr = null
        verChr = null
        gatt?.let { runCatching { it.disconnect() }; runCatching { it.close() } }
        gatt = null
    }

    fun close() = closeInternal()

    /** Enhet ur en sparad adress (fjärr som valts i appen utan parkoppling). */
    fun device(addr: String): BluetoothDevice? = runCatching { adapter?.getRemoteDevice(addr) }.getOrNull()
}
