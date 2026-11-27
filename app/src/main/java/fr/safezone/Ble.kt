package fr.safezone

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

/** Outils Bluetooth Low Energy : constantes, identifiants, estimation de distance. */
object Ble {
    /** Identifiant fabricant « libre » : sert à transporter l'identifiant court de l'intervenant. */
    const val PHONE_COMPANY_ID = 0xFFFF
    const val APPLE_COMPANY_ID = 0x004C // format iBeacon (badges du commerce)

    // ── À CALIBRER SUR LE TERRAIN ──
    // Puissance reçue à 1 m (dBm) pour un téléphone, et exposant d'atténuation.
    // Valeurs volontairement prudentes : elles tendent à sous-estimer la distance (donc alerter plus tôt).
    const val DEFAULT_MEASURED_POWER = -62.0
    const val PATH_LOSS = 2.0

    /** UUID de service propre à un chantier : le chauffeur ne voit que les intervenants de son chantier. */
    fun siteUuid(site: String): UUID = UUID.nameUUIDFromBytes("safezone:$site".toByteArray())

    /** 4 octets dérivés de l'identifiant de l'appareil. */
    fun tagBytes(deviceId: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(deviceId.toByteArray()).copyOf(4)

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Distance estimée (m) à partir de la puissance reçue. Précision réelle : environ ± 2 à 5 m. */
    fun distance(rssi: Double, measuredPower: Double): Double =
        10.0.pow((measuredPower - rssi) / (10.0 * PATH_LOSS))

    class IBeacon(val id: String, val measuredPower: Int)

    /** Décode les données fabricant d'un iBeacon (octets suivant l'identifiant Apple). */
    fun parseIBeacon(d: ByteArray?): IBeacon? {
        if (d == null || d.size < 23 || d[0] != 0x02.toByte() || d[1] != 0x15.toByte()) return null
        val bb = ByteBuffer.wrap(d, 2, 16)
        val uuid = UUID(bb.long, bb.long)
        val major = ((d[18].toInt() and 0xFF) shl 8) or (d[19].toInt() and 0xFF)
        val minor = ((d[20].toInt() and 0xFF) shl 8) or (d[21].toInt() and 0xFF)
        return IBeacon("$uuid-$major-$minor".lowercase(), d[22].toInt())
    }

    fun adapter(ctx: Context): BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
}

/** Côté intervenant : émet en continu un signal Bluetooth propre au chantier. */
class BleAdvertiser(private val ctx: Context) {
    private var callback: AdvertiseCallback? = null

    @Volatile
    private var running = false

    fun isActive(): Boolean {
        if (callback != null && Ble.adapter(ctx)?.isEnabled != true) stop()
        return callback != null && running
    }

    @SuppressLint("MissingPermission")
    fun start(site: String, tag: ByteArray, onStatus: (String?) -> Unit) {
        if (callback != null) return
        val adapter = Ble.adapter(ctx)
        val advertiser = adapter?.takeIf { it.isEnabled }?.bluetoothLeAdvertiser
        if (advertiser == null) {
            onStatus("Bluetooth désactivé")
            return
        }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(Ble.siteUuid(site)))
            .build()
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addManufacturerData(Ble.PHONE_COMPANY_ID, tag)
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                running = true
                onStatus(null)
            }

            override fun onStartFailure(errorCode: Int) {
                running = false
                callback = null
                onStatus("Émission Bluetooth impossible (code $errorCode)")
            }
        }
        callback = cb
        try {
            advertiser.startAdvertising(settings, data, scanResponse, cb)
        } catch (e: SecurityException) {
            callback = null
            onStatus("Permission Bluetooth refusée")
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val cb = callback ?: return
        callback = null
        running = false
        try {
            Ble.adapter(ctx)?.bluetoothLeAdvertiser?.stopAdvertising(cb)
        } catch (_: Exception) {
        }
    }
}

/** Personne repérée en Bluetooth par le chauffeur. */
class BleSighting(
    val key: String,      // « ph:<tag> » (téléphone) ou « ib:<uuid-major-minor> » (badge) ou « dev:<adresse> »
    val tag: String?,     // identifiant court pour un téléphone
    val distance: Double, // mètres, estimée
    val rssi: Double,
)

/** Côté chauffeur : écoute les téléphones du chantier et les badges iBeacon enregistrés. */
class BleScanner(private val ctx: Context) {
    private class Track(val tag: String?, val measured: Double) {
        val samples = ArrayDeque<Pair<Long, Int>>() // (instant, rssi)

        @Volatile
        var last = 0L
    }

    private val tracks = ConcurrentHashMap<String, Track>()
    private var callback: ScanCallback? = null

    var onStatus: ((String?) -> Unit)? = null

    companion object {
        private const val WINDOW_MS = 3_000L     // fenêtre de lissage
        private const val TTL_MS = 4_000L        // un signal plus vieux n'est plus considéré
    }

    fun isActive(): Boolean {
        if (callback != null && Ble.adapter(ctx)?.isEnabled != true) stop()
        return callback != null
    }

    @SuppressLint("MissingPermission")
    fun start(site: String): Boolean {
        if (callback != null) return true
        val scanner = Ble.adapter(ctx)?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (scanner == null) {
            onStatus?.invoke("Bluetooth désactivé")
            return false
        }
        val filters = listOf(
            ScanFilter.Builder().setServiceUuid(ParcelUuid(Ble.siteUuid(site))).build(),
            ScanFilter.Builder()
                .setManufacturerData(
                    Ble.APPLE_COMPANY_ID,
                    byteArrayOf(0x02, 0x15),
                    byteArrayOf(0xFF.toByte(), 0xFF.toByte()),
                )
                .build(),
        )
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { handle(it) }
            }

            override fun onScanFailed(errorCode: Int) {
                callback = null
                onStatus?.invoke("Scan Bluetooth impossible (code $errorCode)")
            }
        }
        callback = cb
        return try {
            scanner.startScan(filters, settings, cb)
            onStatus?.invoke(null)
            true
        } catch (e: SecurityException) {
            callback = null
            onStatus?.invoke("Permission Bluetooth refusée")
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val cb = callback ?: return
        callback = null
        try {
            Ble.adapter(ctx)?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {
        }
        tracks.clear()
    }

    private fun handle(r: ScanResult) {
        val rec = r.scanRecord ?: return
        val now = System.currentTimeMillis()

        val key: String
        val tag: String?
        val measured: Double
        val beacon = Ble.parseIBeacon(rec.getManufacturerSpecificData(Ble.APPLE_COMPANY_ID))
        if (beacon != null) {
            key = "ib:${beacon.id}"
            tag = null
            measured = beacon.measuredPower.toDouble()
        } else {
            val t = rec.getManufacturerSpecificData(Ble.PHONE_COMPANY_ID)
            if (t != null && t.size >= 4) {
                tag = Ble.hex(t.copyOf(4))
                key = "ph:$tag"
            } else {
                tag = null
                key = "dev:${r.device.address}"
            }
            measured = Ble.DEFAULT_MEASURED_POWER
        }

        val track = tracks.getOrPut(key) { Track(tag, measured) }
        synchronized(track) {
            track.samples.addLast(now to r.rssi)
            while (track.samples.isNotEmpty() && now - track.samples.first().first > WINDOW_MS) {
                track.samples.removeFirst()
            }
        }
        track.last = now
    }

    /**
     * Distances estimées. On moyenne les 2 meilleurs signaux de la fenêtre : le corps humain
     * affaiblit le signal par moments, retenir les plus forts évite de rater une personne proche.
     */
    fun snapshot(): List<BleSighting> {
        val now = System.currentTimeMillis()
        val out = ArrayList<BleSighting>()
        for ((key, track) in tracks) {
            if (now - track.last > TTL_MS) {
                tracks.remove(key)
                continue
            }
            val rssis = synchronized(track) {
                while (track.samples.isNotEmpty() && now - track.samples.first().first > WINDOW_MS) {
                    track.samples.removeFirst()
                }
                track.samples.map { it.second }
            }
            if (rssis.isEmpty()) continue
            val best = rssis.sortedDescending().take(2).average()
            out.add(BleSighting(key, track.tag, Ble.distance(best, track.measured), best))
        }
        return out
    }
}

/** Côté chef de chantier : repère les badges iBeacon à proximité pour les enregistrer. */
class BadgeFinder(private val ctx: Context) {
    data class Found(val id: String, val rssi: Int)

    private val seen = ConcurrentHashMap<String, Pair<Int, Long>>()
    private val main = Handler(Looper.getMainLooper())
    private var callback: ScanCallback? = null

    @SuppressLint("MissingPermission")
    fun start(onUpdate: (List<Found>) -> Unit, onError: (String) -> Unit) {
        val scanner = Ble.adapter(ctx)?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (scanner == null) {
            onError("Activez le Bluetooth pour détecter les badges.")
            return
        }
        val filter = ScanFilter.Builder()
            .setManufacturerData(
                Ble.APPLE_COMPANY_ID,
                byteArrayOf(0x02, 0x15),
                byteArrayOf(0xFF.toByte(), 0xFF.toByte()),
            )
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val beacon = Ble.parseIBeacon(
                    result.scanRecord?.getManufacturerSpecificData(Ble.APPLE_COMPANY_ID),
                ) ?: return
                val now = System.currentTimeMillis()
                seen[beacon.id] = result.rssi to now
                val list = seen.entries
                    .filter { now - it.value.second < 5_000 }
                    .sortedByDescending { it.value.first }
                    .take(5)
                    .map { Found(it.key, it.value.first) }
                main.post { onUpdate(list) }
            }

            override fun onScanFailed(errorCode: Int) {
                main.post { onError("Scan Bluetooth impossible (code $errorCode)") }
            }
        }
        callback = cb
        try {
            scanner.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        } catch (e: SecurityException) {
            callback = null
            onError("Permission Bluetooth refusée.")
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val cb = callback ?: return
        callback = null
        try {
            Ble.adapter(ctx)?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {
        }
    }
}
