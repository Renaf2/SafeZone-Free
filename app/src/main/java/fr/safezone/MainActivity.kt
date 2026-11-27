package fr.safezone

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SafeZoneApp() } }
    }
}

/** Permissions nécessaires au suivi : localisation (obligatoire), Bluetooth et notifications. */
private fun trackingPermissions(): Array<String> = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= 31) {
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
    }
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

@Composable
fun SafeZoneApp() {
    val session by SafeZoneState.session.collectAsState()
    var role by remember { mutableStateOf<Role?>(null) }

    val s = session
    val r = role
    when {
        s != null -> RunningScreen(s)                              // suivi déjà en cours
        r == null -> RoleScreen { role = it }                      // choix au lancement
        r == Role.CHIEF -> ChiefScreen(onBack = { role = null })
        else -> JoinScreen(r, onBack = { role = null })
    }
}

// ───────────────────────── Écran 1 : choix du rôle ─────────────────────────

@Composable
fun RoleScreen(onPick: (Role) -> Unit) {
    val notice by SafeZoneState.notice.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        notice?.let {
            Warning(it)
            TextButton(onClick = { SafeZoneState.notice.value = null }) { Text("OK") }
        }
        Text("SafeZone", fontSize = 36.sp, fontWeight = FontWeight.Bold)
        Text("Vous êtes :", fontSize = 18.sp)
        BigButton("🚜  Chauffeur d'engin", Color(0xFFE65100)) { onPick(Role.DRIVER) }
        BigButton("👷  Intervenant à pied", Color(0xFF1565C0)) { onPick(Role.WORKER) }
        BigButton("📋  Chef de chantier", Color(0xFF37474F)) { onPick(Role.CHIEF) }
    }
}

@Composable
fun BigButton(label: String, color: Color, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(88.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color),
    ) {
        Text(label, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

// ───────────────────────── Écran 2 : rejoindre un chantier ─────────────────────────

@Composable
fun JoinScreen(role: Role, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val isDriver = role == Role.DRIVER

    var codeInput by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(prefs.name) }
    var radius by remember { mutableFloatStateOf(prefs.radius) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<SiteInfo?>(null) }

    fun startTracking(site: SiteInfo) {
        // Nom facultatif : à défaut, un nom court généré (« Intervenant 4F2A »)
        val shown = name.trim().ifBlank {
            (if (isDriver) "Engin " else "Intervenant ") + prefs.deviceId.take(4).uppercase()
        }
        prefs.name = name.trim()
        prefs.radius = radius
        prefs.lastSite = site.code
        prefs.lastSiteName = site.name
        ctx.startForegroundService(
            Intent(ctx, TrackingService::class.java)
                .putExtra(TrackingService.EXTRA_ROLE, role.name)
                .putExtra(TrackingService.EXTRA_SITE, site.code)
                .putExtra(TrackingService.EXTRA_SITE_NAME, site.name)
                .putExtra(TrackingService.EXTRA_NAME, shown)
                .putExtra(TrackingService.EXTRA_RADIUS, radius)
                .putExtra(TrackingService.EXTRA_ID, prefs.deviceId),
        )
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val site = pending
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] != true) {
            error = "La localisation précise est indispensable au fonctionnement."
        } else if (site != null) {
            startTracking(site)
        }
    }

    fun join(raw: String) {
        if (busy) return
        val code = SiteRepo.normalize(raw)
        if (code.length != SiteRepo.CODE_LENGTH) {
            error = "Code invalide : il comporte ${SiteRepo.CODE_LENGTH} caractères."
            return
        }
        busy = true
        error = null
        // Le chantier est vérifié avant de démarrer : une faute de frappe ne désactive jamais la protection
        SiteRepo.fetch(code) { info, err ->
            busy = false
            if (info == null) {
                error = err
            } else {
                pending = info
                launcher.launch(trackingPermissions())
            }
        }
    }

    fun scanQr() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        GmsBarcodeScanning.getClient(ctx, options).startScan()
            .addOnSuccessListener { barcode -> barcode.rawValue?.let { join(it) } }
            .addOnFailureListener { error = "Scan indisponible : saisissez le code à la place." }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TextButton(onClick = onBack) { Text("← Changer de rôle") }
        Text(
            if (isDriver) "🚜 Chauffeur d'engin" else "👷 Intervenant à pied",
            fontSize = 26.sp, fontWeight = FontWeight.Bold,
        )

        if (prefs.lastSite.isNotBlank()) {
            BigButton("Reprendre : ${prefs.lastSiteName}", Color(0xFF2E7D32)) { join(prefs.lastSite) }
        }
        BigButton("📷  Scanner le QR du chantier", Color(0xFF1565C0)) { scanQr() }

        Text("ou saisissez le code donné par le chef de chantier", fontSize = 14.sp, color = Color.Gray)
        OutlinedTextField(
            value = codeInput,
            onValueChange = { codeInput = it.uppercase().take(10) },
            label = { Text("Code chantier (ex. K7M-4QP)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = { join(codeInput) },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Rejoindre avec ce code", fontSize = 16.sp) }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(if (isDriver) "Nom de l'engin (facultatif)" else "Votre nom (facultatif)") },
            supportingText = { Text("Mémorisé : à saisir une seule fois") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (isDriver) {
            Text("Rayon d'alerte : ${radius.toInt()} m", fontSize = 18.sp, fontWeight = FontWeight.Medium)
            Slider(value = radius, onValueChange = { radius = it }, valueRange = 5f..30f, steps = 4)
            Text(
                "GPS seul : prévoir au moins 10 m. Avec le Bluetooth, la détection de près est plus fiable.",
                fontSize = 13.sp, color = Color.Gray,
            )
        }

        if (busy) Text("Vérification du chantier…", color = Color.Gray)
        error?.let { Text(it, color = Color(0xFFB71C1C), fontWeight = FontWeight.Medium) }
    }
}

// ───────────────────────── Écran 3 : suivi en cours ─────────────────────────

@Composable
fun RunningScreen(s: Session) {
    val ctx = LocalContext.current
    val alerts by SafeZoneState.alerts.collectAsState()
    val accuracy by SafeZoneState.accuracy.collectAsState()
    val offline by SafeZoneState.offline.collectAsState()
    val tracked by SafeZoneState.tracked.collectAsState()
    val bleActive by SafeZoneState.bleActive.collectAsState()
    val bleStatus by SafeZoneState.bleStatus.collectAsState()

    val isDriver = s.role == Role.DRIVER
    val danger = isDriver && alerts.isNotEmpty()

    // Le chauffeur garde l'écran allumé
    val view = LocalView.current
    SideEffect { view.keepScreenOn = isDriver }

    val bg = when {
        danger -> Color(0xFFB71C1C)
        isDriver -> Color(0xFF1B5E20)
        else -> Color(0xFF0D47A1)
    }

    Column(
        Modifier.fillMaxSize().background(bg).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Chantier : ${s.siteName}",
            color = Color.White.copy(alpha = 0.9f), fontSize = 16.sp, fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(12.dp))

        if (isDriver) {
            if (danger) {
                Text("⚠ DANGER", color = Color.White, fontSize = 46.sp, fontWeight = FontWeight.Black)
                Text(
                    "${alerts.size} personne(s) dans la zone",
                    color = Color.White, fontSize = 24.sp, textAlign = TextAlign.Center,
                )
                alerts.forEach {
                    Text(
                        "${it.name} — ${it.distance.toInt()} m" +
                            (if (it.viaBle) "  📡" else "") +
                            (if (it.stale) "  (position ancienne)" else ""),
                        color = Color.White, fontSize = 20.sp, textAlign = TextAlign.Center,
                    )
                }
            } else {
                Text("Zone dégagée", color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Rayon surveillé : ${s.radius.toInt()} m",
                    color = Color.White.copy(alpha = 0.85f), fontSize = 18.sp,
                )
            }
        } else {
            Text("Vous êtes visible", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(
                "Les conducteurs du chantier voient votre position.\n" +
                    "Gardez le Bluetooth activé et ne fermez pas l'application.",
                color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center,
            )
        }

        Spacer(Modifier.height(24.dp))

        if (isDriver && offline) {
            Warning(
                if (bleActive) "Hors ligne : seule la détection Bluetooth fonctionne. Restez vigilant."
                else "HORS LIGNE — le système ne reçoit plus la position des intervenants. Restez vigilant.",
            )
        }
        bleStatus?.let {
            Warning(
                "Bluetooth : $it." +
                    if (isDriver) " Détection GPS seule." else " Activez-le pour être détecté précisément.",
            )
        }
        if ((accuracy ?: 0f) > 20f) {
            Warning("GPS imprécis (±${accuracy!!.toInt()} m) — détection peu fiable.")
        }

        Text(
            "${s.name}" + if (isDriver) " · $tracked personne(s) détectée(s) sur le chantier" else "",
            color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp, textAlign = TextAlign.Center,
        )
        Text(
            "Détection : " + if (bleActive) "GPS + Bluetooth" else "GPS seul",
            color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp,
        )
        Text(
            accuracy?.let { "Précision GPS : ±${it.toInt()} m" } ?: "Recherche du signal GPS…",
            color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp,
        )

        OutlinedButton(
            onClick = { ctx.stopService(Intent(ctx, TrackingService::class.java)) },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
        ) {
            Text("Arrêter le suivi", fontSize = 18.sp)
        }
    }
}

@Composable
fun Warning(text: String) {
    Text(
        "⚠ $text",
        color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFFFFC107), RoundedCornerShape(10.dp))
            .padding(12.dp),
    )
}

// ───────────────────────── Chef de chantier ─────────────────────────

@Composable
fun ChiefScreen(onBack: () -> Unit) {
    var site by remember { mutableStateOf<SiteInfo?>(null) }
    val current = site
    if (current == null) {
        ChiefHome(onBack = onBack, onOpen = { site = it })
    } else {
        ChiefSiteScreen(current, onLeave = { site = null })
    }
}

@Composable
fun ChiefHome(onBack: () -> Unit, onOpen: (SiteInfo) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TextButton(onClick = onBack) { Text("← Changer de rôle") }
        Text("📋 Chef de chantier", fontSize = 26.sp, fontWeight = FontWeight.Bold)

        if (prefs.chiefSite.isNotBlank()) {
            BigButton("Reprendre : ${prefs.chiefSiteName}", Color(0xFF2E7D32)) {
                if (!busy) {
                    busy = true
                    error = null
                    SiteRepo.fetch(prefs.chiefSite) { info, err ->
                        busy = false
                        if (info != null) {
                            onOpen(info)
                        } else {
                            error = err
                            prefs.chiefSite = ""
                            prefs.chiefSiteName = ""
                        }
                    }
                }
            }
            Text("ou créer un nouveau chantier :", fontSize = 14.sp, color = Color.Gray)
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Nom du chantier (ex. Résidence Les Lilas)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                if (name.isBlank()) {
                    error = "Donnez un nom au chantier."
                } else if (!busy) {
                    busy = true
                    error = null
                    SiteRepo.create(name.trim(), prefs.deviceId) { result ->
                        busy = false
                        result.onSuccess {
                            prefs.chiefSite = it.code
                            prefs.chiefSiteName = it.name
                            onOpen(it)
                        }.onFailure {
                            error = "Création impossible : vérifiez la connexion."
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(60.dp),
            shape = RoundedCornerShape(16.dp),
        ) { Text("Créer le chantier", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }

        if (busy) Text("Un instant…", color = Color.Gray)
        error?.let { Text(it, color = Color(0xFFB71C1C), fontWeight = FontWeight.Medium) }
    }
}

@Composable
fun ChiefSiteScreen(site: SiteInfo, onLeave: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }

    var workers by remember { mutableStateOf<List<Presence>>(emptyList()) }
    var machines by remember { mutableStateOf<List<Presence>>(emptyList()) }
    var badges by remember { mutableStateOf<List<SiteBadge>>(emptyList()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showClose by remember { mutableStateOf(false) }
    var showFinder by remember { mutableStateOf(false) }

    val qr = remember(site.code) { QrUtil.bitmap(QrUtil.content(site.code)).asImageBitmap() }

    DisposableEffect(site.code) {
        val l1 = SiteRepo.listenPresence(site.code, "workers") { workers = it }
        val l2 = SiteRepo.listenPresence(site.code, "machines") { machines = it }
        val l3 = SiteRepo.listenBadges(site.code) { badges = it }
        onDispose {
            l1.remove()
            l2.remove()
            l3.remove()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2000)
            now = System.currentTimeMillis()
        }
    }

    // Permission Bluetooth demandée avant de chercher des badges (le scan montre l'erreur le cas échéant)
    val btLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { showFinder = true }

    val onlineWorkers = workers.filter { now - it.updatedAt < 60_000 }
    val onlineMachines = machines.filter { now - it.updatedAt < 60_000 }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TextButton(onClick = onLeave, modifier = Modifier.align(Alignment.Start)) { Text("← Retour") }
        Text(site.name, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(
            "Faites scanner ce QR code à l'entrée du chantier",
            fontSize = 15.sp, color = Color.Gray, textAlign = TextAlign.Center,
        )
        Image(bitmap = qr, contentDescription = "QR code du chantier", modifier = Modifier.size(260.dp))
        Text(
            SiteRepo.pretty(site.code),
            fontSize = 40.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace,
        )
        OutlinedButton(
            onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(
                        Intent.EXTRA_TEXT,
                        "Rejoignez le chantier « ${site.name} » dans l'application SafeZone. " +
                            "Code chantier : ${SiteRepo.pretty(site.code)}",
                    )
                }
                ctx.startActivity(Intent.createChooser(send, "Partager le code"))
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Partager le code (SMS, WhatsApp…)") }

        Section("Présents sur le chantier")
        Text(
            "${onlineMachines.size} engin(s) · ${onlineWorkers.size} intervenant(s)",
            fontSize = 18.sp, fontWeight = FontWeight.Medium,
        )
        (onlineMachines.map { "🚜 ${it.name}" to it } + onlineWorkers.map { "👷 ${it.name}" to it })
            .forEach { (label, p) ->
                val secs = ((now - p.updatedAt) / 1000).coerceAtLeast(0)
                Text(
                    "$label  ·  il y a $secs s",
                    fontSize = 15.sp,
                    color = if (secs > 20) Color.Gray else Color.Unspecified,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        if (onlineMachines.isEmpty() && onlineWorkers.isEmpty()) {
            Text("Personne n'a encore rejoint le chantier.", fontSize = 15.sp, color = Color.Gray)
        }

        Section("Badges Bluetooth")
        Text(
            "Pour les personnes sans smartphone : un badge iBeacon porté sur soi, " +
                "détecté par les chauffeurs.",
            fontSize = 14.sp, color = Color.Gray, modifier = Modifier.fillMaxWidth(),
        )
        badges.forEach { b ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("🏷 ${b.label}", fontSize = 16.sp)
                TextButton(onClick = { SiteRepo.deleteBadge(site.code, b.id) }) { Text("Retirer") }
            }
        }
        OutlinedButton(
            onClick = {
                if (Build.VERSION.SDK_INT >= 31) {
                    btLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN))
                } else {
                    showFinder = true
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Ajouter un badge Bluetooth") }

        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { showClose = true },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8E0000)),
        ) { Text("Clôturer le chantier", fontSize = 17.sp) }
    }

    if (showFinder) {
        BadgeFinderDialog(site.code, onDismiss = { showFinder = false })
    }

    if (showClose) {
        AlertDialog(
            onDismissRequest = { showClose = false },
            title = { Text("Clôturer le chantier ?") },
            text = {
                Text(
                    "Le suivi s'arrêtera sur tous les téléphones et le code ne pourra plus être utilisé.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    SiteRepo.close(site.code)
                    prefs.chiefSite = ""
                    prefs.chiefSiteName = ""
                    showClose = false
                    onLeave()
                }) { Text("Clôturer", color = Color(0xFF8E0000)) }
            },
            dismissButton = { TextButton(onClick = { showClose = false }) { Text("Annuler") } },
        )
    }
}

@Composable
fun Section(title: String) {
    Text(
        title,
        fontSize = 20.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    )
}

@Composable
fun BadgeFinderDialog(siteCode: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var found by remember { mutableStateOf<List<BadgeFinder.Found>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var label by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        val finder = BadgeFinder(ctx)
        finder.start(onUpdate = { found = it }, onError = { error = it })
        onDispose { finder.stop() }
    }

    val sel = selected
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ajouter un badge") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sel == null) {
                    Text(
                        "Approchez le badge à quelques centimètres du téléphone : " +
                            "le plus proche apparaît en premier.",
                        fontSize = 14.sp,
                    )
                    error?.let { Text(it, color = Color(0xFFB71C1C), fontSize = 14.sp) }
                    if (found.isEmpty() && error == null) Text("Recherche…", color = Color.Gray)
                    found.forEach { f ->
                        TextButton(onClick = { selected = f.id }) {
                            Text("Badge n° ${f.id.split('-').takeLast(2).joinToString("/")}   (${f.rssi} dBm)")
                        }
                    }
                } else {
                    Text("Nom du badge ou de la personne :", fontSize = 14.sp)
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        singleLine = true,
                        label = { Text("ex. Paul – maçonnerie") },
                    )
                }
            }
        },
        confirmButton = {
            if (sel != null) {
                TextButton(onClick = {
                    SiteRepo.addBadge(siteCode, sel, label.trim().ifBlank { "Badge" })
                    onDismiss()
                }) { Text("Enregistrer") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}
