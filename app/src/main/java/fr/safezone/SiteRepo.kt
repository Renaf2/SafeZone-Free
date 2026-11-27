package fr.safezone

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

data class Presence(val id: String, val name: String, val updatedAt: Long)

data class SiteBadge(val id: String, val label: String)

/** Accès Firestore pour les chantiers : création, vérification, clôture, présence, badges. */
object SiteRepo {
    const val CODE_LENGTH = 6

    // Sans 0/O/1/I pour éviter les confusions à la saisie
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    private val db get() = FirebaseFirestore.getInstance()
    private fun site(code: String) = db.collection("sites").document(code)

    /** Accepte un QR (« safezone://join/K7M4QP »), un code « K7M-4QP » ou « k7m4qp ». */
    fun normalize(raw: String): String =
        raw.trim().substringAfterLast('/').substringAfterLast(':')
            .filter { it.isLetterOrDigit() }.uppercase()

    fun pretty(code: String) = code.take(3) + "-" + code.drop(3)

    private fun generateCode() = (1..CODE_LENGTH).map { ALPHABET.random() }.joinToString("")

    fun create(name: String, ownerId: String, onResult: (Result<SiteInfo>) -> Unit) {
        fun attempt(n: Int) {
            val code = generateCode()
            val ref = site(code)
            ref.get()
                .addOnSuccessListener { snap ->
                    if (snap.exists()) {
                        if (n < 5) attempt(n + 1) else onResult(Result.failure(Exception("Code déjà pris")))
                    } else {
                        ref.set(
                            mapOf(
                                "name" to name,
                                "active" to true,
                                "owner" to ownerId,
                                "createdAt" to FieldValue.serverTimestamp(),
                            ),
                        )
                            .addOnSuccessListener { onResult(Result.success(SiteInfo(code, name))) }
                            .addOnFailureListener { onResult(Result.failure(it)) }
                    }
                }
                .addOnFailureListener { onResult(Result.failure(it)) }
        }
        attempt(0)
    }

    /** Vérifie que le chantier existe et est ouvert : une faute de frappe ne doit jamais passer. */
    fun fetch(code: String, cb: (SiteInfo?, String?) -> Unit) {
        site(code).get()
            .addOnSuccessListener { snap ->
                when {
                    !snap.exists() -> cb(null, "Chantier introuvable. Vérifiez le code.")
                    snap.getBoolean("active") == false -> cb(null, "Ce chantier est clôturé.")
                    else -> cb(SiteInfo(code, snap.getString("name") ?: code), null)
                }
            }
            .addOnFailureListener { cb(null, "Connexion impossible. Vérifiez votre réseau.") }
    }

    fun close(code: String) {
        site(code).update("active", false)
    }

    fun listenPresence(code: String, collection: String, onData: (List<Presence>) -> Unit): ListenerRegistration =
        site(code).collection(collection).addSnapshotListener { snap, _ ->
            onData(
                snap?.documents?.map {
                    Presence(
                        it.id,
                        it.getString("name") ?: "?",
                        it.getTimestamp("updatedAt")?.toDate()?.time ?: System.currentTimeMillis(),
                    )
                } ?: emptyList(),
            )
        }

    fun listenBadges(code: String, onData: (List<SiteBadge>) -> Unit): ListenerRegistration =
        site(code).collection("badges").addSnapshotListener { snap, _ ->
            onData(snap?.documents?.map { SiteBadge(it.id, it.getString("label") ?: "Badge") } ?: emptyList())
        }

    fun addBadge(code: String, id: String, label: String) {
        site(code).collection("badges").document(id)
            .set(mapOf("label" to label, "createdAt" to FieldValue.serverTimestamp()))
    }

    fun deleteBadge(code: String, id: String) {
        site(code).collection("badges").document(id).delete()
    }
}
