package fr.safezone

import android.content.Context
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow

enum class Role { DRIVER, WORKER, CHIEF }

/** Un chantier existant (code à 6 caractères + nom affiché). */
data class SiteInfo(val code: String, val name: String)

/** Paramètres de la session de suivi en cours (chauffeur ou intervenant). */
data class Session(
    val role: Role,
    val site: String,
    val siteName: String,
    val name: String,
    val radius: Float,
    val id: String,
)

/** Position GPS d'un intervenant, telle que stockée dans Firestore. */
data class WorkerPosition(
    val id: String,
    val name: String,
    val tag: String,        // identifiant Bluetooth court (hex), relie GPS et Bluetooth
    val lat: Double,
    val lng: Double,
    val accuracy: Float,
    val updatedAt: Long,
)

/** Personne détectée dans la zone du chauffeur. */
data class Nearby(val name: String, val distance: Float, val stale: Boolean, val viaBle: Boolean)

/** État partagé entre le service de suivi et l'interface. */
object SafeZoneState {
    val session = MutableStateFlow<Session?>(null)
    val alerts = MutableStateFlow<List<Nearby>>(emptyList())
    val tracked = MutableStateFlow(0)
    val accuracy = MutableStateFlow<Float?>(null)
    val offline = MutableStateFlow(false)
    val bleActive = MutableStateFlow(false)
    val bleStatus = MutableStateFlow<String?>(null)   // motif si le Bluetooth ne fonctionne pas
    val notice = MutableStateFlow<String?>(null)      // ex. « chantier clôturé »

    fun reset() {
        session.value = null
        alerts.value = emptyList()
        tracked.value = 0
        accuracy.value = null
        offline.value = false
        bleActive.value = false
        bleStatus.value = null
    }
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("safezone", Context.MODE_PRIVATE)

    private fun str(key: String) = sp.getString(key, "") ?: ""
    private fun put(key: String, v: String) = sp.edit().putString(key, v).apply()

    /** Dernier chantier rejoint (bouton « Reprendre » le lendemain). */
    var lastSite: String
        get() = str("lastSite")
        set(v) = put("lastSite", v)

    var lastSiteName: String
        get() = str("lastSiteName")
        set(v) = put("lastSiteName", v)

    /** Chantier géré par le chef de chantier sur cet appareil. */
    var chiefSite: String
        get() = str("chiefSite")
        set(v) = put("chiefSite", v)

    var chiefSiteName: String
        get() = str("chiefSiteName")
        set(v) = put("chiefSiteName", v)

    var name: String
        get() = str("name")
        set(v) = put("name", v)

    var radius: Float
        get() = sp.getFloat("radius", 10f)
        set(v) = sp.edit().putFloat("radius", v).apply()

    /** Identifiant stable de l'appareil. */
    val deviceId: String
        get() = sp.getString("id", null)
            ?: UUID.randomUUID().toString().also { sp.edit().putString("id", it).apply() }
}
