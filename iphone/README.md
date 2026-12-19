# Unison pour iPhone

Client SwiftUI pour iOS 26. Les vues appellent le contrôleur Rust partagé via
une bibliothèque statique et les deux fonctions C de `Unison/Bridge.h`.
Chaque requête et réponse est un document JSON UTF-8. Le propriétaire de la
réponse appelle `unison_free` une seule fois. La base SQLite et les fichiers
audio résident dans Application Support.

## Compiler sur Mac Apple Silicon

Installer Xcode 26 avec le simulateur iOS 26, Rust stable et XcodeGen, puis
depuis le dossier `iphone` exécuter

```sh
rustup target add aarch64-apple-ios aarch64-apple-ios-sim
cargo test --locked --manifest-path RustBridge/Cargo.toml
bash build.sh
bash build.sh simulator
```

Le premier script produit `Build/Unison.ipa` sans signature. Pour l’installer,
signer avec son propre compte dans un outil de sideloading ou ouvrir le
projet généré dans Xcode, sélectionner une équipe et lancer sur l’iPhone.
Le deuxième script installe le client sur un simulateur et enregistre
`Build/Accueil.png`. Les captures Mini et Lecteur utilisent un titre de test
uniquement sur simulateur avec le paramètre `-layout-test`. Le projet Xcode est régénéré depuis `project.yml`.

## Vérifications avant publication

- Sur un petit et un grand iPhone, lancer un morceau, changer d’onglet,
  afficher le clavier, agrandir le texte et vérifier que le dernier élément
  de chaque liste et chaque commande restent accessibles.
- Ouvrir puis rabattre le lecteur, changer de titre par balayage, déplacer
  un titre dans la file et toucher une ligne de paroles.
- Relancer l’app après ajout d’un favori et d’une playlist. Télécharger un
  titre, activer le mode avion et le lancer depuis Téléchargements.
- Tester sur appareil la sortie Bluetooth, le débranchement, les appels,
  la lecture verrouillée et les commandes du Centre de contrôle.
- Héberger puis rejoindre une session Android ou PC sur le réseau local.
  Vérifier la file commune, la synchronisation et la sortie de session.

La résolution des flux dépend de la voie directe du moteur. Le programme
externe yt-dlp n’est pas livré sur iOS. Les téléchargements nécessitent
que le processus reste actif. La suspension conserve l’entrée de la liste.
Une relance recommence le transfert au début.

## Comparaison avec Android

| Fonctionnalité | Prise en charge sur iPhone | Écarts connus |
|---|---|---|
| Accueil et recherche | Mix local, historique, recommandations liées au dernier titre, radio, recherche par catégorie et dans la bibliothèque | Classement personnalisé complet et suivi des nouveautés des artistes |
| Bibliothèque | Création, renommage, suppression et réorganisation des playlists, recherche et sélection multiple, favoris, albums et artistes enregistrés | Actions multiples limitées à la file, aux playlists et aux téléchargements |
| Lecture | Basses, économie de données, minuterie personnalisée, file modifiable, ligne de paroles et karaoké | Pas de réglage des animations ni d’égaliseur supplémentaire |
| Sources | YouTube Music, JioSaavn, vérification des manifestes HTTPS, recherche et lecture par source | Pas de connexion YouTube via microG, pas de téléchargement depuis les extensions |
| Téléchargements | Listes, progression, suspension, relance, suppression, taille et cache des paroles disponibles | Pas de reprise à l’octet, de restriction Wi-Fi ou de garantie de cache des pochettes |
| Fichiers et CSV | Copie des MP3, M4A, FLAC, OGG et WAV depuis Fichiers, métadonnées locales. CSV UTF-8 vers favoris ou playlist, rapport des titres introuvables | Pas de surveillance de dossiers ni de recréation de toutes les playlists d’un export |
| Compte Unison | Connexion, synchronisation manuelle ou automatique, sélection d’appareil et télécommande | Pas de fusion entre comptes différents |
| Ensemble | File partagée sur réseau local, QR code, lien ouvert depuis Appareil photo avec confirmation, participants, Blend et reprise de la file | Pas de Nearby Connections |
| Blind Test | Solo et groupe, choix multiples, artiste, saisie du titre, accélération, équipes et classement de groupe | Pas de mort subite |
| Wrapped | Bilans mensuels et annuels, durée estimée à partir des pistes, artistes, titres, stories et quiz par lien | Durée estimée |
| Distribution | IPA non signée, lien vers les versions GitHub | Pas de mise à jour automatique |

La synchronisation est déclenchée depuis Réglages après connexion. Les imports
CSV transmettent les titres et artistes à YouTube Music pour rechercher les
correspondances. Les fichiers audio importés sont copiés dans le conteneur
privé de l’application. Un fichier portant le même nom n’est pas écrasé.

## Scénarios complémentaires sur appareil

- Importer un fichier audio et un CSV, vérifier les doublons et les titres
  introuvables, rechercher un titre, déplacer une ligne puis relancer.
- Se connecter avec un compte de test, synchroniser deux fois et vérifier
  que les favoris ne sont pas dupliqués. Vérifier la déconnexion.
- Suspendre puis relancer un téléchargement, vérifier les paroles hors ligne.
- Jouer quatre titres distincts en solo puis avec un hôte Android. Vérifier
  les réponses, le classement et la restauration de la file.
- Vérifier le classement Wrapped sur deux périodes et le texte partagé.

## Fonctions sociales

- Dans Bibliothèque → Wrapped, choisir un mois ou une année. Les stories avancent toutes les six secondes. Maintenir le doigt sur une page suspend la progression. Le lien du quiz partage une carte avec le pseudo, les statistiques et les cinq premiers titres et artistes, sans envoi à un serveur Unison.
- Dans Ensemble, faire ajouter au moins un morceau par deux membres. Blend compare les artistes et les titres, alterne les contributions puis permet de sauvegarder le mix. Les morceaux locaux et automatiques sont exclus.
- Depuis le Blind Test partagé, activer Deux équipes. Les participants sont répartis alternativement dans A et B selon la liste du serveur. Le classement compare les points moyens.
- Dans Réglages → Compte Unison, activer la synchronisation automatique pour fusionner favoris, playlists et écoutes. Elle surveille les modifications locales et les notifications du compte et vérifie aussi toutes les cinq minutes tant que le processus peut tourner. iOS peut suspendre le travail en arrière-plan.
- Depuis Accueil → Appareils, sélectionner un autre client connecté au même compte. Le lecteur et la file pilotent alors cet appareil. Sélectionner Cet iPhone pour revenir. Pour tester, vérifier lecture, pause, saut, position et modification de la file dans les deux sens, puis déconnecter le second appareil. Les fichiers locaux, les parties et les sessions partagées restent exclus.
