# SafeZone – alerte d'entrée en zone de travail d'un engin (Android)

Trois rôles au lancement :

- **Chef de chantier** : crée le chantier (un nom suffit), obtient un **QR code + un code à 6 caractères**, voit en direct qui est présent, enregistre des badges Bluetooth, clôture le chantier.
- **Chauffeur d'engin** : rayon réglable (5 à 30 m). Dès qu'une personne y entre (GPS **ou** Bluetooth) : écran rouge, sirène en boucle au volume maximum, vibration, notification.
- **Intervenant à pied** (ouvrier, sous-traitant) : partage sa position (GPS) et émet un signal Bluetooth.

## Rejoindre un chantier en 10 secondes

1. Le chef crée le chantier → un QR code s'affiche (il peut aussi envoyer le code par SMS/WhatsApp).
2. L'intervenant ou le chauffeur ouvre l'appli, choisit son rôle, touche **Scanner le QR du chantier**. C'est tout.
3. Le lendemain, un seul bouton **Reprendre : <nom du chantier>**.

- Le **code est vérifié** avant le démarrage : une faute de frappe affiche « Chantier introuvable » au lieu de laisser le chauffeur sans protection sans le savoir.
- Le **nom est facultatif**, demandé une seule fois et mémorisé. Laissé vide, l'appli génère « Intervenant 4F2A ». Il sert au chef (liste des présents) et au chauffeur (qui est dans la zone).
- Quand le chef **clôture** le chantier, le suivi s'arrête sur tous les téléphones et les utilisateurs en sont informés.

## Détection : GPS + Bluetooth

| | GPS | Bluetooth (BLE) |
|---|---|---|
| Précision typique | 3 à 10 m (pire près des bâtiments/grues) | ~ 2 à 5 m, meilleure de près |
| Réseau mobile nécessaire | oui | **non** |
| Fonctionne en tranchée / sous une grue | mal | mieux |

L'alerte se déclenche si **l'un des deux** place la personne dans le rayon (choix prudent : une fausse alerte vaut mieux qu'une personne non signalée). Si le réseau tombe, le chauffeur est prévenu et la détection Bluetooth continue seule.

- **Téléphones** : chaque intervenant émet un signal propre au chantier ; le téléphone du chauffeur le détecte directement (rien à acheter).
- **Badges iBeacon** (pour qui n'a pas de smartphone) : le chef approche le badge de son téléphone (Chef de chantier → *Ajouter un badge Bluetooth*), le nomme, et les chauffeurs le détectent. Les balises non enregistrées (commerces voisins…) sont ignorées.
- Ce n'est **pas** de l'UWB (précision de l'ordre de 10 à 30 cm, matériel dédié) : l'estimation de distance par Bluetooth reste approximative.

## Mise en route

1. Ouvrir le dossier `safezone` dans **Android Studio** (récent) et laisser Gradle se synchroniser.
2. Créer un projet sur https://console.firebase.google.com, puis :
   - ajouter une application Android, nom de paquet `fr.safezone` ;
   - télécharger `google-services.json` et le placer dans `app/` ;
   - activer **Firestore Database**.
3. Règles Firestore **pour les premiers tests uniquement** :
   ```
   rules_version = '2';
   service cloud.firestore {
     match /databases/{db}/documents {
       match /sites/{site} {
         allow read, write: if true;
         match /{sub=**} { allow read, write: if true; }
       }
     }
   }
   ```
4. Installer l'appli sur **au moins 3 téléphones Android** (9 ou plus ; Bluetooth récent pour le test) : un chef, un chauffeur, un intervenant. Le chef crée le chantier, les deux autres le rejoignent par QR. Rapprocher les téléphones en extérieur.

## À CALIBRER avant tout usage réel

L'estimation de distance Bluetooth dépend du modèle de téléphone et du corps de la personne (qui affaiblit le signal). Les constantes sont dans `Ble.kt` (`DEFAULT_MEASURED_POWER`, `PATH_LOSS`) : mesurer sur le terrain, avec plusieurs modèles de téléphones, à 2, 5, 10 et 15 m, de face, de dos et dans une poche, puis ajuster. Les valeurs par défaut sont volontairement prudentes (elles sous-estiment la distance).

## Limites à connaître

- Aide **complémentaire** : elle ne remplace ni le balisage, ni le chef de manœuvre, ni la vigilance du chauffeur.
- Dépend de la batterie, du Bluetooth activé et de l'appli lancée chez l'intervenant. Un téléphone éteint ou sans appli n'est pas détecté.
- Les règles Firestore ci-dessus sont ouvertes à tous. Avant un déploiement : authentification (Firebase Auth), droits réservés au chef pour clôturer, expiration des chantiers.
- RGPD : géolocalisation de salariés encadrée par la CNIL (information préalable, limitée au chantier et aux heures de travail). Aucun historique de positions n'est conservé ici : les positions sont écrasées et supprimées à l'arrêt du suivi.
- Un code chantier à 6 caractères n'est pas un secret fort : ne le diffusez pas en dehors du chantier.

## Structure

- `MainActivity.kt` : tous les écrans (rôle, rejoindre, suivi, chef de chantier, badges)
- `TrackingService.kt` : GPS, Bluetooth, calcul de distance, alarme
- `Ble.kt` : émission/scan Bluetooth, estimation de distance, détection de badges
- `SiteRepo.kt` : chantiers (création, vérification, clôture, présence, badges)
- `QrUtil.kt` : génération du QR
- `State.kt` : modèles, état partagé, préférences
