<div align="center">

<img src="docs/icon.png" alt="Icône SafeZone" width="120" />

# SafeZone Free

**Alerter le conducteur d'un engin de chantier dès qu'une personne à pied entre dans sa zone de travail.**

![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)
![Version](https://img.shields.io/badge/version-0.4--beta-FFB300)
![Édition](https://img.shields.io/badge/édition-Free-111111)
![Statut](https://img.shields.io/badge/statut-bêta-FF5252)

[**⬇ Télécharger l'APK**](../../releases/latest) · [Signaler un problème](../../issues) · [Version Pro](#-version-pro)

</div>

---

> ⚠️ **Version bêta, outil d'aide, pas un dispositif de sécurité certifié.**
> SafeZone **complète** les consignes de sécurité du chantier (balisage, signaleur, règles de circulation), elle ne les remplace pas. Testez-la toujours sur le terrain avant de vous y fier.

## Le principe

Sur un chantier, un conducteur de pelle hydraulique ou de chargeuse ne voit pas toujours qui s'approche. SafeZone relie les smartphones du chantier :

- le **conducteur** installe l'appli dans sa cabine, elle surveille un rayon autour de son engin ;
- les **intervenants à pied** (ouvriers, sous-traitants) installent la même appli, elle partage leur position ;
- si quelqu'un entre dans la zone, le téléphone du conducteur **sonne, vibre et affiche une alerte**, même écran verrouillé.

Tout le monde est relié par un **chantier** : un code à 6 caractères ou un QR code, sans compte à créer.

<div align="center">

<img src="docs/radar.png" alt="Écran conducteur : radar en alerte" width="300" />

<sub>Illustration de l'écran conducteur (maquette). Remplacez-la par une vraie capture quand vous en avez une.</sub>

</div>

## Fonctionnalités

### 🎯 Radar du conducteur
L'engin est au centre, chaque personne apparaît **à sa direction et à sa distance** (devant, derrière, à gauche…).
- Haut du radar = avant de l'engin (boussole du téléphone) ou nord, au choix.
- Personne repérée par le **Bluetooth seul** : cercle pointillé « BT » (distance connue, direction inconnue).
- Personne vue par le **GPS et le Bluetooth** : anneau bleu.

### 📡 Détection GPS + Bluetooth
L'alerte se déclenche si l'un **ou** l'autre place la personne dans le rayon (5 à 30 m, réglable). Le Bluetooth fonctionne même sans réseau. Les personnes sans smartphone peuvent porter un **badge Bluetooth (iBeacon)** enregistré par le chef de chantier.

### 🔇 « Je les vois, silence 60 s »
Un collègue vient parler à la cabine ? Le conducteur coupe l'alarme **pour les personnes présentes**, 60 secondes au plus. L'alarme reprend toute seule à la fin du délai, si la personne reste, ou dès qu'un **autre** entre dans la zone.

### 🗂️ Plusieurs chantiers, rejoindre en un geste
Scan du QR, ou saisie du code. La liste **Vos chantiers** met en surbrillance les plus récents : plus besoin de rescanner.

### ▶️ Démarrage pensé pour la cabine
Après le scan, **Démarrer la protection**, ou **Plus tard** (5 minutes maximum) avec des rappels discrets, jamais une sirène. Une notification « protection inactive » reste visible.

### 📋 Chef de chantier
Création du chantier (QR + code à partager), liste des présents, badges Bluetooth, **journal des mises en veille** (utile pour repérer les situations qui se répètent), clôture. Il peut aussi se rendre visible comme intervenant, sans ressaisir de code.

## Free ou Pro ?

| | **Free** (cette version) | **Pro** |
| --- | --- | --- |
| Radar conducteur, GPS + Bluetooth, veille, journal, badges | ✅ | ✅ |
| Plusieurs chantiers, QR code, démarrage différé | ✅ | ✅ |
| Serveur | Partagé entre tous les utilisateurs Free | **Serveur privé dédié à votre entreprise** |
| Quota de données | Gratuit et limité, partagé : peut être atteint (l'appli vous prévient) | **Aucun quota partagé**, dimensionné pour votre entreprise |
| Fréquence de mise à jour des positions | Réduite (≈ 15 s ou 5 m) pour ménager le quota | **Plus fine** (≈ 8 s ou 1,5 m) |
| Durée d'un chantier | **24 h**, puis à recréer | Sans limite |
| Création de chantier | **Ouverte à tous** | **Réservée aux chefs habilités** par un code d'accès, révocable à tout moment |
| Confidentialité des données | Serveur public mutualisé | **Données isolées** dans votre espace |
| Appli distribuée | APK public | APK privé à votre nom, sur mesure |
| Mise en place | Immédiate | Accompagnée |

**En clair :** le Free est idéal pour essayer, pour un petit chantier ou une démonstration. La Pro s'adresse à une entreprise qui veut que seuls ses chefs créent des chantiers, que ses données restent chez elle, et ne dépende pas d'un quota partagé.

## 🏢 Version Pro

Vous êtes une entreprise du BTP et vous voulez une instance à vous ? Contactez-moi : **[votre adresse e-mail ou lien de contact]**.

## Installation

1. Téléchargez le dernier **APK** depuis l'onglet [Releases](../../releases/latest) (téléphone Android 9 ou plus).
2. Ouvrez le fichier. Android demande d'autoriser l'installation depuis votre navigateur ou gestionnaire de fichiers : acceptez une fois. Sur Xiaomi, choisissez « Installer quand même » si un avertissement apparaît.
3. À l'ouverture, **acceptez les autorisations** :
   - Localisation : **« Toujours »** ou « Pendant l'utilisation »
   - Bluetooth (appareils à proximité)
   - Notifications
4. **Important sur Xiaomi, Samsung, etc.** : *Réglages → Applications → SafeZone Free → Batterie → « Aucune restriction »*. Sans cela, Android peut couper le suivi écran verrouillé.

## Utilisation rapide

| Vous êtes… | Que faire |
| --- | --- |
| **Chef de chantier** | Rôle *Chef de chantier* → nommez le chantier → **Créer** → partagez le QR ou le code aux conducteurs et intervenants. |
| **Conducteur d'engin** | Rôle *Chauffeur* → scannez le QR (ou saisissez le code) → réglez le rayon → **Démarrer la protection**. Gardez l'appli ouverte, le téléphone fixé et branché. |
| **Intervenant à pied** | Rôle *Intervenant* → scannez le QR → votre position est partagée. Gardez le Bluetooth activé. |

Pour tester l'alarme, il faut **deux téléphones** : un conducteur et un intervenant.

## Limites connues

- **GPS** : précision de quelques mètres, dégradée sous les bâtiments ou en tranchée. La direction affichée sur le radar est **approximative**.
- **Bluetooth** : donne une distance estimée, pas une direction. L'estimation dépend de l'environnement (métal, corps humain) et **n'est pas encore calibrée** sur tous les modèles de téléphone.
- **Boussole** : peut dériver dans une cabine métallique. Un repère rouge « N » permet de la vérifier.
- **Quota gratuit (Free)** : si le quota journalier du serveur est atteint, le partage des positions est suspendu jusqu'au lendemain ; le Bluetooth continue. L'appli affiche un bandeau.
- **Lien au téléphone** : les chantiers que vous gérez sont liés à votre téléphone. Réinstaller l'appli ou changer de téléphone fait perdre la gestion des chantiers déjà créés.
- **Autonomie** : le GPS, le Bluetooth et l'écran allumé consomment. Branchez le téléphone en cabine.

## Données et vie privée

- Le nom est **facultatif** (un nom court est généré sinon).
- Les positions sont **écrasées** à chaque mise à jour et **supprimées** à l'arrêt du suivi : aucun historique de déplacements n'est conservé.
- Le **journal des mises en veille** (date, engin, personne, distance) est conservé et visible du chef de chantier.
- Chaque utilisateur a un identifiant anonyme, sans e-mail ni compte.
- La localisation de salariés relève du RGPD : si vous déployez SafeZone dans une entreprise, informez les personnes concernées et consultez votre représentant du personnel.

## Retours et améliorations

C'est une **bêta** : vos retours sont précieux. Ouvrez une [issue](../../issues) en indiquant le modèle de téléphone, le rayon réglé, ce qui s'est passé et ce que vous attendiez. Les cas de fausses alertes et d'alertes manquées sont les plus utiles.

## Pistes d'évolution

- Calibration du Bluetooth par modèle de téléphone
- Suggestion automatique du chantier le plus proche
- Compte chef de chantier récupérable (changement de téléphone)
- Compteur d'utilisation du quota partagé

## Licence

<!-- À compléter : indiquez la licence de votre choix et ajoutez le fichier LICENSE -->
À préciser.

---

<div align="center">
<sub>SafeZone · édition Free · v0.4-beta</sub>
</div>
