package fr.safezone

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlin.math.max
import kotlin.math.min

/**
 * Service au premier plan (continue écran verrouillé).
 *
 *  INTERVENANT : publie sa position GPS (Firestore) et émet un signal Bluetooth propre au chantier.
 *  CHAUFFEUR   : reçoit les positions GPS, scanne le Bluetooth, et déclenche l'alarme dès qu'une
 *                personne est dans le rayon selon le GPS OU selon le Bluetooth.
 *                Le Bluetooth fonctionne sans réseau et sans GPS.
 */
class TrackingService : Service() {

    companion object {
        const val EXTRA_ROLE = "role"
        const val EXTRA_SITE = "site"
        const val EXTRA_SITE_NAME = "siteName"
        const val EXTRA_NAME = "name"
        const val EXTRA_RADIUS = "radius"
        const val EXTRA_ID = "id"

        private const val CH_SERVICE = "service"
        private const val CH_ALERT = "alert"
        private const val NOTIF_ID = 1
        private const val ALERT_ID = 2

        private const val STALE_MS = 20_000L        // position GPS « ancienne » au-delà
        private const val OFFLINE_MS = 60_000L      // intervenant GPS ignoré au-delà
        private const val ACC_BONUS_MAX = 5f        // marge d'erreur GPS retranchée, par appareil
        private const val HEARTBEAT_MS = 8_000L     // écriture Firestore au moins toutes les 8 s
        private const val MOVE_THRESHOLD_M = 1.5f   // ... ou dès qu'on a bougé de 1,5 m
        private const val ALARM_HOLD_MS = 3_000L    // l'alarme ne s'arrête qu'après 3 s sans détection
        private const val TICK_MS = 500L
        private const val BLE_RETRY_MS = 10_000L
    }

    private lateinit var fused: FusedLocationProviderClient
    private val db by lazy { FirebaseFirestore.getInstance() }
    private val handler = Handler(Looper.getMainLooper())

    private val advertiser by lazy { BleAdvertiser(this) }
    private val scanner by lazy { BleScanner(this) }

    private var siteListener: ListenerRegistration? = null
    private var workersListener: ListenerRegistration? = null
    private var badgesListener: ListenerRegistration? = null

    private var session: Session? = null
    private var myTag = ""
    private var workers: List<WorkerPosition> = emptyList()
    private var badges: Map<String, String> = emptyMap()
    private var me: Location? = null

    private var lastWrite = 0L
    private var lastWritten: Location? = null
    private var lastBleTry = 0L

    private var alarmOn = false
    private var lastHitAt = 0L
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { onLocation(it) }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            val s = session ?: return
            if (s.role == Role.DRIVER) evaluate()
            ensureBle(s)
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(this)
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Obligatoire dans les 5 s qui suivent startForegroundService()
        ServiceCompat.startForeground(
            this, NOTIF_ID, serviceNotification("Suivi de sécurité actif"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )

        val roleName = intent?.getStringExtra(EXTRA_ROLE)
        if (intent == null || roleName == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (session != null) return START_NOT_STICKY // déjà démarré

        val s = Session(
            role = Role.valueOf(roleName),
            site = intent.getStringExtra(EXTRA_SITE).orEmpty(),
            siteName = intent.getStringExtra(EXTRA_SITE_NAME).orEmpty(),
            name = intent.getStringExtra(EXTRA_NAME).orEmpty(),
            radius = intent.getFloatExtra(EXTRA_RADIUS, 10f),
            id = intent.getStringExtra(EXTRA_ID).orEmpty(),
        )
        session = s
        myTag = Ble.hex(Ble.tagBytes(s.id))
        SafeZoneState.session.value = s

        getSystemService(NotificationManager::class.java).notify(
            NOTIF_ID,
            serviceNotification(
                if (s.role == Role.DRIVER) "Surveillance de la zone – ${s.siteName}"
                else "Position partagée – ${s.siteName}",
            ),
        )

        if (!startLocationUpdates()) return START_NOT_STICKY
        watchSite(s)
        if (s.role == Role.DRIVER) {
            watchWorkers(s)
            watchBadges(s)
        }
        scanner.onStatus = { SafeZoneState.bleStatus.value = it }
        startBle(s)
        handler.post(ticker)
        return START_NOT_STICKY
    }

    // ───────────────────────── Localisation / GPS ─────────────────────────

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates(): Boolean {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
            .setMinUpdateIntervalMillis(1000L)
            .build()
        return try {
            fused.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
            true
        } catch (e: SecurityException) {
            stopSelf()
            false
        }
    }

    private fun onLocation(loc: Location) {
        me = loc
        SafeZoneState.accuracy.value = loc.accuracy
        val s = session ?: return
        publish(s, loc)
        if (s.role == Role.DRIVER) evaluate()
    }

    /** Écrit la position, mais seulement si on a bougé ou toutes les 8 s (limite le coût Firestore). */
    private fun publish(s: Session, loc: Location) {
        val now = SystemClock.elapsedRealtime()
        val prev = lastWritten
        if (prev != null && now - lastWrite < HEARTBEAT_MS && loc.distanceTo(prev) < MOVE_THRESHOLD_M) return
        lastWrite = now
        lastWritten = loc

        val isWorker = s.role == Role.WORKER
        val data = hashMapOf<String, Any>(
            "name" to s.name,
            "lat" to loc.latitude,
            "lng" to loc.longitude,
            "accuracy" to loc.accuracy.toDouble(),
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        if (isWorker) data["tag"] = myTag
        db.collection("sites").document(s.site)
            .collection(if (isWorker) "workers" else "machines").document(s.id)
            .set(data)
    }

    // ───────────────────────── Écoute Firestore ─────────────────────────

    /** Si le chef clôture le chantier, le suivi s'arrête (et l'utilisateur en est informé). */
    private fun watchSite(s: Session) {
        siteListener = db.collection("sites").document(s.site).addSnapshotListener { snap, _ ->
            if (snap != null && !snap.metadata.isFromCache &&
                (!snap.exists() || snap.getBoolean("active") == false)
            ) {
                SafeZoneState.notice.value = "Le chef de chantier a clôturé « ${s.siteName} »."
                stopSelf()
            }
        }
    }

    private fun watchWorkers(s: Session) {
        workersListener = db.collection("sites").document(s.site).collection("workers")
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    SafeZoneState.offline.value = true
                    return@addSnapshotListener
                }
                // Données venant du cache = pas de connexion : on prévient le chauffeur
                SafeZoneState.offline.value = snap?.metadata?.isFromCache == true
                workers = snap?.documents?.mapNotNull { d ->
                    val lat = d.getDouble("lat") ?: return@mapNotNull null
                    val lng = d.getDouble("lng") ?: return@mapNotNull null
                    WorkerPosition(
                        id = d.id,
                        name = d.getString("name") ?: "?",
                        tag = d.getString("tag").orEmpty(),
                        lat = lat,
                        lng = lng,
                        accuracy = (d.getDouble("accuracy") ?: 0.0).toFloat(),
                        updatedAt = d.getTimestamp("updatedAt")?.toDate()?.time
                            ?: System.currentTimeMillis(),
                    )
                } ?: emptyList()
                evaluate()
            }
    }

    private fun watchBadges(s: Session) {
        badgesListener = db.collection("sites").document(s.site).collection("badges")
            .addSnapshotListener { snap, _ ->
                badges = snap?.documents?.associate { it.id to (it.getString("label") ?: "Badge") }
                    ?: emptyMap()
            }
    }

    // ───────────────────────── Bluetooth ─────────────────────────

    private fun startBle(s: Session) {
        if (s.role == Role.WORKER) {
            advertiser.start(s.site, Ble.tagBytes(s.id)) { SafeZoneState.bleStatus.value = it }
        } else {
            scanner.start(s.site)
        }
        SafeZoneState.bleActive.value = bleActive(s)
    }

    private fun bleActive(s: Session) =
        if (s.role == Role.WORKER) advertiser.isActive() else scanner.isActive()

    /** Relance le Bluetooth s'il a été coupé puis réactivé pendant le travail. */
    private fun ensureBle(s: Session) {
        val active = bleActive(s)
        SafeZoneState.bleActive.value = active
        val now = SystemClock.elapsedRealtime()
        if (!active && now - lastBleTry > BLE_RETRY_MS) {
            lastBleTry = now
            startBle(s)
        }
    }

    // ───────────────────────── Détection ─────────────────────────

    private class Cand(
        var name: String,
        var dist: Float,
        var stale: Boolean,
        var viaBle: Boolean,
        var inZone: Boolean,
    )

    /**
     * Une personne déclenche l'alerte si le GPS OU le Bluetooth la place dans le rayon.
     * (Choix volontaire : mieux vaut une fausse alerte qu'une personne non signalée.)
     */
    private fun evaluate() {
        val s = session ?: return
        val now = System.currentTimeMillis()
        val m = me
        val cands = HashMap<String, Cand>()
        val out = FloatArray(1)

        // 1) GPS : nécessite que le chauffeur ait lui-même un point GPS
        if (m != null) {
            for (w in workers) {
                val age = now - w.updatedAt
                if (age > OFFLINE_MS) continue
                Location.distanceBetween(m.latitude, m.longitude, w.lat, w.lng, out)
                val d = out[0]
                // On retire une partie de l'erreur GPS des deux appareils pour ne pas rater quelqu'un
                val effective = max(
                    0f,
                    d - min(m.accuracy, ACC_BONUS_MAX) - min(w.accuracy, ACC_BONUS_MAX),
                )
                cands[w.tag.ifEmpty { w.id }] = Cand(w.name, d, age > STALE_MS, false, effective <= s.radius)
            }
        }

        // 2) Bluetooth : plus précis de près, indépendant du réseau et du GPS
        for (b in scanner.snapshot()) {
            val isBadge = b.key.startsWith("ib:")
            val badgeLabel = if (isBadge) badges[b.key.removePrefix("ib:")] else null
            if (isBadge && badgeLabel == null) continue // balise inconnue (commerce voisin...) : ignorée

            val id = b.tag ?: b.key
            val inBle = b.distance <= s.radius
            val existing = cands[id]
            if (existing == null) {
                val name = badgeLabel ?: "Intervenant (Bluetooth)"
                cands[id] = Cand(name, b.distance.toFloat(), false, true, inBle)
            } else if (inBle) {
                existing.inZone = true
                existing.dist = b.distance.toFloat()
                existing.viaBle = true
                existing.stale = false
            }
        }

        val hits = cands.values.filter { it.inZone }
            .map { Nearby(it.name, it.dist, it.stale, it.viaBle) }
            .sortedBy { it.distance }

        SafeZoneState.tracked.value = cands.size
        SafeZoneState.alerts.value = hits
        updateAlarm(hits)
    }

    // ───────────────────────── Alarme ─────────────────────────

    private fun updateAlarm(hits: List<Nearby>) {
        val now = System.currentTimeMillis()
        if (hits.isNotEmpty()) {
            lastHitAt = now
            postAlertNotification(hits)
        }
        // Maintien 3 s : évite que l'alarme clignote quand une personne est en limite de zone
        val on = hits.isNotEmpty() || (alarmOn && now - lastHitAt < ALARM_HOLD_MS)
        applyAlarm(on)
    }

    private fun applyAlarm(on: Boolean) {
        if (on == alarmOn) return
        alarmOn = on
        if (on) {
            // Volume d'alarme au maximum : la cabine est bruyante
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(
                AudioManager.STREAM_ALARM,
                am.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0,
            )
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ringtone = RingtoneManager.getRingtone(this, uri)?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                isLooping = true
                play()
            }
            vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 300), 0))
        } else {
            ringtone?.stop()
            ringtone = null
            vibrator?.cancel()
            getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
        }
    }

    private fun postAlertNotification(hits: List<Nearby>) {
        val text = hits.joinToString { "${it.name} (${it.distance.toInt()} m)" }
        val n = NotificationCompat.Builder(this, CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("⚠ DANGER – personne dans la zone")
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(ALERT_ID, n)
    }

    // ───────────────────────── Notifications ─────────────────────────

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Suivi actif", NotificationManager.IMPORTANCE_LOW),
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "Alertes de danger", NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    setSound(null, null) // le son est géré par le service
                    enableVibration(false)
                },
        )
    }

    private fun serviceNotification(text: String): Notification =
        NotificationCompat.Builder(this, CH_SERVICE)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("SafeZone")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openAppIntent())
            .build()

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // ───────────────────────── Arrêt ─────────────────────────

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        fused.removeLocationUpdates(locationCallback)
        advertiser.stop()
        scanner.stop()
        siteListener?.remove()
        workersListener?.remove()
        badgesListener?.remove()
        applyAlarm(false)
        session?.let { s ->
            // La personne disparaît du chantier quand elle arrête le suivi
            db.collection("sites").document(s.site)
                .collection(if (s.role == Role.WORKER) "workers" else "machines")
                .document(s.id).delete()
        }
        SafeZoneState.reset()
        super.onDestroy()
    }
}
