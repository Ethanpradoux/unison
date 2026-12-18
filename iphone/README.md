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
que le processus reste actif. Cette version ne propose ni compte ni
synchronisation cloud, Blind Test, Wrapped ou sources supplémentaires.
