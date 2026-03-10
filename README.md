# SponsorBlock TV

Application Android qui connecte YouTube sur TV (via le protocole Lounge) et saute automatiquement les segments SponsorBlock pendant la lecture.

Ce projet vise une experience simple: tu lies ton televiseur, l'app detecte la lecture en cours, recupere les segments SponsorBlock, puis declenche un saut automatique en arriere-plan.

---

## Table des matieres

1. [Objectif du projet](#objectif-du-projet)
2. [Fonctionnalites](#fonctionnalites)
3. [Apercu fonctionnel](#apercu-fonctionnel)
4. [Architecture technique](#architecture-technique)
5. [Flux de fonctionnement](#flux-de-fonctionnement)
6. [Stack technique](#stack-technique)
7. [Mises a jour recentes](#mises-a-jour-recentes)
8. [Prerequis](#prerequis)
9. [Installation locale](#installation-locale)
10. [Build APK](#build-apk)
11. [Utilisation](#utilisation)
12. [Mode arriere-plan et notifications](#mode-arriere-plan-et-notifications)
13. [Structure du projet](#structure-du-projet)
14. [Configuration et points importants](#configuration-et-points-importants)
15. [Debug et resolution des problemes](#debug-et-resolution-des-problemes)
16. [Limites connues](#limites-connues)
17. [Securite et confidentialite](#securite-et-confidentialite)
18. [Roadmap](#roadmap)
19. [Contribuer](#contribuer)
20. [Avertissement legal](#avertissement-legal)

---

## Objectif du projet

L'objectif de SponsorBlock TV est d'apporter sur Android une experience proche d'un bloqueur SponsorBlock pour YouTube TV:

- liaison simple avec un code TV YouTube
- detection continue de la video en cours
- recuperation des segments SponsorBlock
- saut automatique du segment sponsor
- suivi en temps reel (timeline, prochain skip, stats)
- execution stable en arriere-plan avec service foreground

Le projet a ete pense pour privilegier:

- la fiabilite de la session Lounge
- la robustesse en reseau instable
- la lisibilite de l'etat en UI
- la simplicite de maintenance

---

## Fonctionnalites

### Coeur fonctionnel

- Liaison TV via code YouTube (12 chiffres)
- Session Lounge persistante (long-polling)
- Detection de la lecture en cours (video, position, statut)
- Recuperation des segments SponsorBlock depuis `sponsor.ajay.app`
- Auto-skip du segment actif
- Reprise de lecture apres seek (avec logique defensive)

### Interface utilisateur

- Carte de connexion (etat TV connectee/deconnectee)
- Carte playback (miniature, titre video, position, statut)
- Timeline SponsorBlock style Material 3 avec segments colores par categorie
- Carte "Prochain skip" (fenetre + compteur)
- Statistiques de session (nombre de skips + temps economise)
- Historique recent des segments sautes
- Ecran de liaison TV
- Ecran dedie Historique (UI Material 3)
- Ecran dedie Auth (connexion/inscription, sans modal)
- Avatar profil en haut a droite + acces historique en haut a gauche

### Mode attente (pub/pause)

- Pendant une pub TV: suppression de l'ecran noir, affichage de contenu d'attente
- Pendant une pause: meme contenu d'attente pour patienter
- Recommandations video de la video en cours
- Top commentaires de la video en cours
- Prochains passages SponsorBlock (chapitres/segments)
- Skeleton progressif pendant le chargement des recommandations (miniature puis titre)
- Recommandations cliquables pour lancer directement la video choisie sur la TV

### Notifications

- Notification foreground: "Session TV surveillee"
- Notification systeme a chaque sponsor bloque
- Confirmation de skip avant notification/stat (pas de faux positif)
- Debounce anti-double notification renforce (fenetre temporelle + fingerprint stable)

### Robustesse

- Retry en cas d'echec de fetch SponsorBlock
- Rebind auto de la session Lounge en cas d'instabilite
- Retry des commandes `seekTo`
- Garde-fous anti-re-skip du meme segment
- Compatibilite arriere-plan (service foreground)
- Polling playback accelere en pub/pause pour un etat mobile plus reactif
- Protection anti-blocage "pub detectee" quand les signaux pub disparaissent
- Persistance du device TV appaire (code conserve apres MAJ/reinstallation)
- Auto skip du bouton pub via commandes Lounge quand disponible

---

## Apercu fonctionnel

1. L'utilisateur ouvre l'app
2. Il saisit le code TV depuis YouTube sur TV
3. L'app cree une session Lounge
4. Le monitor recupere les segments SponsorBlock de la video detectee
5. A l'entree d'un segment sponsor, l'app envoie `seekTo`
6. La lecture reprend et les statistiques sont mises a jour
7. Une notification "Sponsor bloque" est envoyee

---

## Architecture technique

Architecture en couches simple et claire:

- `presentation`: UI Compose + ViewModel
- `domain`: modeles, interfaces repository, use cases
- `data`: clients reseau (Lounge + SponsorBlock), impl repository
- `service`: execution arriere-plan, monitoring playback, notifications, stats
- `core/di`: injection de dependances Hilt

### Diagramme d'architecture

```mermaid
flowchart TD
    UI["UI Compose\nMainScreen / PairingScreen"] --> VM["MainViewModel"]
    VM --> LSC["LoungeSessionController"]
    VM --> GSU["GetSegmentsUseCase"]
    GSU --> SBR["SponsorBlockRepository"]
    SBR --> SBAPI["SponsorBlockApiClient"]

    SVC["SponsorBlockService\nForeground Service"] --> PM["PlaybackMonitor"]
    PM --> LSC
    PM --> GSU
    PM --> SSU["SkipSponsorUseCase"]
    SSU --> LSC
    PM --> NOTIF["SponsorSkipNotifier"]
    PM --> STATS["SkipStatsTracker"]

    LSC --> YT["YouTubeLoungeApiClient"]
    YT --> YTL["YouTube Lounge API"]
    SBAPI --> SBA["SponsorBlock API"]
```

---

## Flux de fonctionnement

### Flux de connexion

```mermaid
sequenceDiagram
    participant User as Utilisateur
    participant App as App Android
    participant Lounge as YouTube Lounge API

    User->>App: Saisie code TV
    App->>Lounge: get_screen(pairing_code)
    Lounge-->>App: screenId + loungeToken
    App->>Lounge: bind session
    Lounge-->>App: SID + gsessionid
    App->>Lounge: long-poll + getNowPlaying
```

### Flux de skip

```mermaid
sequenceDiagram
    participant PM as PlaybackMonitor
    participant SB as SponsorBlock API
    participant Lounge as YouTube Lounge
    participant TV as YouTube TV

    PM->>SB: getSegments(videoId)
    SB-->>PM: segments
    PM->>PM: detecte segment actif
    PM->>Lounge: seekTo(end + offset)
    Lounge->>TV: seek
    PM->>Lounge: getNowPlaying / play si necessaire
    PM->>PM: maj stats + historique
    PM->>User: notification "Sponsor bloque"
```

---

## Stack technique

- Kotlin + Coroutines
- Jetpack Compose (Material3)
- Hilt (DI)
- OkHttp
- kotlinx.serialization
- Timber
- Coil
- Service foreground Android

Configuration Android:

- `minSdk`: 29
- `targetSdk`: 34
- `compileSdk`: 34
- JVM target: 17

---

## Mises a jour recentes

### Synchronisation TV/mobile

- Mise a jour plus rapide de l'etat lecture/pause/changement de video
- Stabilisation de l'etat pub pour eviter les blocages sur "Pub detectee"
- Enrichissement du contenu d'attente execute de maniere asynchrone (UI fluide)

### SponsorBlock

- Skip sponsor confirme uniquement apres verification de la position reelle
- Amelioration du moteur anti-duplication de skip
- Timeline SponsorBlock Material 3 avec distinction visuelle sponsor/autopromo
- Ajustements de seek/reprise pour fiabiliser le blocage des segments

### UX / UI Material 3

- Refonte des cartes recommandations (titre prioritaire, miniatures, skeleton)
- Nouvelle page Historique dediee
- Nouvelle page Auth dediee (connexion/inscription)
- Header enrichi (avatar profil + acces historique)

### Donnees et persistance

- Conservation de l'appairage TV en local (SharedPreferences)
- Base prete pour integration Supabase (auth + historique)

---

## Prerequis

- Android Studio (recommande)
- JDK 17 (Android Studio JBR suffit)
- Android SDK installe
- Un appareil Android (ou emulateur)
- Un televiseur/appareil YouTube TV compatible code de liaison

---

## Installation locale

```bash
git clone https://github.com/jeremy99981/SponsorBlockTV.git
cd SponsorBlockTV
```

Ouvrir le projet dans Android Studio, laisser Gradle synchroniser, puis lancer sur appareil.

---

## Build APK

### APK debug

```bash
./gradlew assembleDebug
```

Sous Windows:

```powershell
.\\gradlew.bat assembleDebug
```

APK genere:

- `app/build/outputs/apk/debug/app-debug.apk`

### APK release (non signe ici)

```bash
./gradlew assembleRelease
```

---

## Utilisation

1. Ouvrir l'app
2. Dans YouTube sur TV, afficher le code de liaison
3. Entrer le code dans l'ecran "Connexion TV"
4. Verifier "Session TV surveillee" dans les notifications
5. Lancer une video YouTube sur TV
6. Observer la timeline et le prochain skip
7. Lors d'un segment sponsor: saut auto + notification

---

## Mode arriere-plan et notifications

Le projet utilise un service foreground pour garder le monitor actif en arriere-plan.

Comportement attendu:

- app en arriere-plan: monitoring actif
- skip effectue en arriere-plan
- notification "Sponsor bloque" envoyee

Permissions importantes:

- `POST_NOTIFICATIONS` (Android 13+)
- `FOREGROUND_SERVICE`
- `INTERNET`

---

## Structure du projet

```text
app/src/main/java/com/example/sponsorblocktv/
  core/di/
    NetworkModule.kt
    RepositoryModule.kt

  data/
    lounge/LoungeSessionControllerImpl.kt
    network/SponsorBlockApiClient.kt
    network/YouTubeLoungeApiClient.kt

  domain/
    model/
    repository/
    usecase/

  presentation/
    MainActivity.kt
    MainViewModel.kt
    MainScreen.kt
    PairingScreen.kt
    ui/

  service/
    SponsorBlockService.kt
    PlaybackMonitor.kt
    SponsorSkipNotifier.kt
    SkipStatsTracker.kt
```

---

## Configuration et points importants

### SponsorBlock categories

Les categories demandees incluent notamment:

- sponsor
- intro
- outro
- interaction
- selfpromo
- music_offtopic

### Logique anti-duplication

- anti-double notification du meme segment
- anti-double enregistrement des stats
- anti-re-skip du meme segment (hors rewind/replay)

### Reconnexion Lounge

- rebind automatique en cas d'echecs repetes
- retry progressif sur le polling
- retry des commandes critiques (`seekTo`)

---

## Debug et resolution des problemes

### 1) "Aucune session YouTube active detectee"

Verifier:

- code TV valide (12 chiffres)
- YouTube TV bien lance
- reseau local stable

### 2) Segment visible mais non saute

Verifier:

- service foreground actif (notification presente)
- permission notifications accordee
- session Lounge toujours connectee

Le monitor retente le fetch segments en cas d'echec transitoire.

### 3) Double notification

Le projet inclut une protection anti-duplicate renforcee:

- verification par empreinte d'evenement (video + categorie + intervalle)
- fenetre de deduplication
- ID de notification stable pour le meme evenement

### 4) Micro-latence au skip

Un seek important peut impliquer un rebuffering cote YouTube TV.
Le projet reduit les actions agressives post-seek, mais un delai minimal peut rester selon l'appareil/reseau.

---

## Limites connues

- Le player YouTube TV peut imposer une micro-latence apres seek (rebuffering)
- Les segments SponsorBlock dependent de la base communautaire
- La qualite de detection depend de la stabilite de la session Lounge

---

## Securite et confidentialite

Le projet ne demande pas de login Google.

Donnees manipulees:

- code de liaison TV YouTube
- id video en cours
- segments SponsorBlock publics

Aucune base locale sensible n'est utilisee dans cette version.

---

## Roadmap

- Parametres categories completement configurables
- Export des stats (session/jour/semaine)
- Meilleur onboarding + diagnostics guides
- Internationalisation complete (FR/EN)
- Packaging release signe + CI/CD

---

## Contribuer

Contributions bienvenues.

Workflow suggere:

1. Fork
2. Branche feature
3. Commit clair
4. Pull Request avec description technique + tests

Merci de garder:

- style Kotlin propre
- commentaires utiles et concis
- commits lisibles

---

## Avertissement legal

Ce projet est independant et non affilie a YouTube ou Google.

L'utilisation doit respecter:

- les conditions d'utilisation des services concernes
- la legislation locale applicable

Le projet est fourni en l'etat, a des fins techniques/educatives.

---

## Credits

- [SponsorBlock API](https://sponsor.ajay.app)
- Ecosysteme Android (Jetpack Compose, Hilt, Coroutines)

Si ce projet t'aide, un star sur le repo fait toujours plaisir.
