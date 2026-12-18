# Unison pour Linux et Windows

Lecteur YouTube Music avec **écoute partagée**, **paroles mot à mot**, téléchargements hors ligne et intégration bureau (MPRIS sous Linux, contrôles média sous Windows).
Version PC (Linux et Windows) de [Unison](https://github.com/LuckyTheCookie/unison) (Android), écrite en Rust avec Tauri 2 et Svelte 5.

## Fonctions
- Recherche, accueil, albums, artistes et playlists YouTube Music, sans compte.
- Lecteur audio natif (symphonia + cpal) : lecture sans coupure, saut, basses renforcées, rattrapage de vitesse pour rester calé.
- **Ensemble** : un hôte ouvre une session sur le réseau local, les invités rejoignent par lien ou QR code. Protocole v4, compatible avec l'app Android.
- **Sélection multiple** : Ctrl + clic ou Maj + clic sur des titres pour les lire, les mettre dans la file, les favoris ou une playlist, les télécharger ou les retirer.
- Paroles synchronisées mot à mot (BetterLyrics, LyricsPlus, NetEase, LRCLIB).
- Bibliothèque locale : favoris, playlists, albums enregistrés, artistes suivis, historique, accueil personnalisé.
- Téléchargements hors ligne, touches média (MPRIS sous Linux : waybar, playerctl ; contrôles média de Windows : clavier, panneau du volume, écran de verrouillage), icône de zone de notification.
- **Minuteur de sommeil** : arrêt après 5 à 60 minutes, une durée au choix (jusqu'à 12 h) ou à la fin du titre. En écoute seul uniquement.
- **Discord Rich Presence** : active-la dans Paramètres > Discord (Discord doit être ouvert).
- **JioSaavn** intégré : recherche directe, et au choix (Paramètres > Source de lecture) lecture des titres depuis JioSaavn quand il les a, avec repli sur YouTube Music.
- Sources « addon » importées (catalogue HTTPS externe) avec repli sur YouTube Music en session partagée.
- Accueil personnalisé (Pour toi, À découvrir, artistes proches) calculé localement d'après ton historique.
- Import CSV de listes de titres.
- **Mes fichiers** : écoute la musique de tes dossiers (MP3, M4A, FLAC, OGG, WAV), avec les tags et pochettes. Rien n'est copié ni modifié ; un fichier déplacé reste dans tes favoris et playlists.
- **Wrapped** : un récap par mois et par an en stories (minutes, artistes, titres, habitudes, profil d'auditeur), calculé sur ton ordinateur, avec un quiz à envoyer à tes amis (liens compatibles avec l'app Android).
- **Blind test** en solo ou à plusieurs. Dans Ensemble, ouvre une session sur le réseau local. Tes amis rejoignent depuis leur PC ou leur téléphone Android. L’hôte choisit « Lancer un blind test », puis ses favoris, une playlist ou la file commune. Les invités voient la partie automatiquement. Réponds avec la souris, les touches 1 à 4 ou le clavier en mode Expert. À partir de quatre joueurs, active « Deux équipes » pour comparer la moyenne des points. La mort subite reste réservée au solo.
- **Mise à jour intégrée** : au lancement, Unison cherche une nouvelle release GitHub. L'AppImage se met à jour toute seule, et sous Windows l'installateur se lance tout seul puis relance Unison (empreinte SHA-256 vérifiée dans les deux cas) ; avec un paquet, un bouton ouvre la page de téléchargement.
  Une seule release `vX.Y.Z` sur [LuckyTheCookie/unison](https://github.com/LuckyTheCookie/unison/releases) contient l'APK et les paquets PC, avec le même numéro de version ; elle est construite et publiée par le workflow **Release** quand on pousse le tag (voir le README à la racine).

## Dépendances
- Linux : `yt-dlp` (résolution des flux), `webkit2gtk-4.1`, `alsa-lib`.
- Windows 10 ou 11 : `yt-dlp`, par exemple avec `winget install yt-dlp` (puis relancer Unison). WebView2 est déjà présent, sinon l'installateur le télécharge.

Garde `yt-dlp` à jour s'il cesse de fonctionner (`yt-dlp -U`, ou `winget upgrade yt-dlp`).

## Installation sous Linux
Le paquet `.deb` / `.rpm` s'appelle `unison-music`, car `unison` est déjà un autre logiciel (synchronisation de fichiers) dans les dépôts Debian et Ubuntu. Jusqu'à la 2.18.3 il s'appelait `unison`, et une mise à jour du système pouvait le remplacer par cet autre logiciel : si Unison a disparu de tes applications, installe le nouveau paquet, tes données sont conservées. Pour passer de l'un à l'autre, retire d'abord l'ancien :
- `.deb` : `sudo apt remove unison`, puis `sudo apt install ./Unison-Music_X.Y.Z_amd64.deb`. Sans la première commande, l'installation marche aussi, mais apt peut garder l'outil de synchronisation `unison` à la place de l'ancien paquet.
- `.rpm` : `sudo dnf remove unison`, puis `sudo dnf install ./Unison-Music-X.Y.Z-1.x86_64.rpm`.

## Installation sous Windows
Télécharge `Unison_X.Y.Z_x64-setup.exe` depuis la [dernière release](https://github.com/LuckyTheCookie/unison/releases/latest) et lance-le (pas besoin d'être administrateur). Windows SmartScreen peut prévenir que l'éditeur est inconnu, l'installateur n'étant pas signé : « Informations complémentaires » puis « Exécuter quand même ». Au premier lancement d'**Ensemble**, autorise Unison dans le pare-feu pour que les autres puissent te rejoindre.

## Développement
```sh
pnpm install
pnpm tauri dev          # lance l'appli
cargo test --workspace  # tests Rust (cargo test -- --ignored pour ceux qui utilisent le réseau)
pnpm check              # types Svelte
```

## Structure
```
src-tauri/crates/
  unison-core      logique pure : session, protocole v4, synchro, paroles, DSP des basses
  unison-net       client InnerTube, parseurs, résolution des flux, fournisseurs de paroles
  unison-audio     moteur de lecture (décodage, rééchantillonnage, gapless)
  unison-library   base SQLite (favoris, playlists, historique…)
  unison-session   contrôleur de lecture et session Together
src/               interface Svelte
```

Licence : GPL-3.0.
