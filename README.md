<div align="center">

<img src="site/public/images/icon.svg" width="112" alt="Unison logo">

# Unison

**Same song. Same second.**

A free and open-source music player for Android, Linux, Windows and iPhone,<br>
with a shared queue, word-by-word lyrics and offline listening.

[![Latest release](https://img.shields.io/github/v/release/LuckyTheCookie/unison?style=for-the-badge&label=release&labelColor=1a0b3d&color=ff6fb5)](https://github.com/LuckyTheCookie/unison/releases/latest)
[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-b36bff?style=for-the-badge&labelColor=1a0b3d)](LICENSE)
[![Website](https://img.shields.io/badge/website-unison.lthb.fr-7fd8ff?style=for-the-badge&labelColor=1a0b3d)](https://unison.lthb.fr)

[![Android tests](https://img.shields.io/github/actions/workflow/status/LuckyTheCookie/unison/android.yml?branch=main&label=Android&logo=android&logoColor=white)](https://github.com/LuckyTheCookie/unison/actions/workflows/android.yml)
[![Desktop tests](https://img.shields.io/github/actions/workflow/status/LuckyTheCookie/unison/pc.yml?branch=main&label=Desktop&logo=tauri&logoColor=white)](https://github.com/LuckyTheCookie/unison/actions/workflows/pc.yml)
[![iPhone build](https://img.shields.io/github/actions/workflow/status/LuckyTheCookie/unison/iphone.yml?branch=main&label=iPhone&logo=apple&logoColor=white)](https://github.com/LuckyTheCookie/unison/actions/workflows/iphone.yml)

[**Download**](#download) · [**Features**](#features) · [**Platforms**](#platforms) · [**Build**](#build-from-source) · [**License**](#license)

<img src="docs/screenshots/hero.jpg" width="860" alt="Unison on a computer, with the Android home, player and lyrics screens in front">

</div>

## Download

<div align="center">

[![Android](https://img.shields.io/badge/Android-APK-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/LuckyTheCookie/unison/releases/latest)
[![Linux](https://img.shields.io/badge/Linux-AppImage%20%C2%B7%20deb%20%C2%B7%20rpm-FCC624?style=for-the-badge&logo=linux&logoColor=black)](https://github.com/LuckyTheCookie/unison/releases/latest)
[![Windows](https://img.shields.io/badge/Windows-installer-0078D4?style=for-the-badge)](https://github.com/LuckyTheCookie/unison/releases/latest)
[![iPhone](https://img.shields.io/badge/iPhone-build%20it%20yourself-555555?style=for-the-badge&logo=apple&logoColor=white)](iphone/README.md)

</div>

| System | File to pick in the [latest release](https://github.com/LuckyTheCookie/unison/releases/latest) | Needs |
|:--|:--|:--|
| **Android** | `Unison-vX.Y.Z.apk` | Android 13 or newer |
| **Linux** | `Unison-Music_X.Y.Z_amd64.AppImage`, `.deb` or `.rpm` | 64-bit x86 |
| **Windows** | `Unison_X.Y.Z_x64-setup.exe` | Windows 10 or 11, 64-bit |
| **iPhone** | Not in the releases: [build and sign it yourself](iphone/README.md) | iOS 26 |

Unison is free, and you don't need an account to use it. The interface is in French.

<details>
<summary><b>Two Android versions: full or FOSS?</b></summary>
<br>

**Take the full version unless you want an app without Google's proprietary libraries.** Releases after 3.4.0 include both.

| | Full (recommended) | FOSS |
|:--|:--:|:--:|
| File | `Unison-vX.Y.Z.apk` | `Unison-vX.Y.Z.fdroid.apk` |
| Proprietary libraries | Nearby, ML Kit | None |
| Listen together on the same Wi-Fi | ✅ | ✅ |
| Listen together without Wi-Fi (Nearby) | ✅ | ❌ |
| Unison account: library sync, backup and remote control | ✅ | ❌ |
| Update check on GitHub | On | Off until you turn it on |

Both use the same app identifier, so only one can be installed at a time.

</details>

<details>
<summary><b>Installation notes</b></summary>
<br>

- **Android**: open the APK on your phone, and allow your browser to install apps if Android asks.
- **Linux**: the package is called `unison-music`, because `unison` is already a file synchronizer in Debian and Ubuntu. If you still have the old `unison` package (2.18.3 or earlier), remove it first.
- **Windows**: the installer is not signed, so SmartScreen may warn you. Choose "More info", then "Run anyway". Allow Unison through the firewall if you want to host a session.
- **yt-dlp**: the desktop app uses the [yt-dlp](https://github.com/yt-dlp/yt-dlp) on your computer, or downloads its own copy if there is none.

</details>

## Screenshots

<div align="center">
<table>
  <tr>
    <td><img src="docs/screenshots/now-playing.png" width="200" alt="Player screen with the artwork colouring the background"></td>
    <td><img src="docs/screenshots/lyrics.png" width="200" alt="Lyrics lighting up word by word"></td>
    <td><img src="docs/screenshots/home.png" width="200" alt="Home screen with recommendations"></td>
    <td><img src="docs/screenshots/search.png" width="200" alt="Search results"></td>
  </tr>
  <tr>
    <td align="center"><b>Player</b></td>
    <td align="center"><b>Lyrics</b></td>
    <td align="center"><b>Home</b></td>
    <td align="center"><b>Search</b></td>
  </tr>
</table>
</div>

## Features

| | |
|:--|:--|
| 🎧&nbsp;**Listen&nbsp;together** | Show a QR code and your friends join your queue. Everyone hears the same moment, and everyone can add, reorder, skip or pause. |
| 🎤&nbsp;**Lyrics** | Each word lights up as it is sung. Tap a line to jump to it. |
| 📥&nbsp;**Offline** | Download tracks, albums and playlists, and keep listening in airplane mode. |
| 📁&nbsp;**Your&nbsp;own&nbsp;files** | Play your MP3, M4A, FLAC, OGG and WAV files next to everything else. |
| 🏠&nbsp;**Your&nbsp;home&nbsp;page** | Recommendations worked out on your device from what you listen to. |
| 🧠&nbsp;**Blind&nbsp;test** | Turn a playlist into a quiz, alone or with friends. |
| 🎁&nbsp;**Wrapped** | A recap every month and every year, with a quiz to send to your friends. |
| 🔄&nbsp;**Optional&nbsp;account** | Sync favourites, playlists and history, and control one device from another. |

<details>
<summary><b>Listening together</b></summary>
<br>

- Phones and computers join on the same local network. Android phones with the full version can also connect without Wi-Fi, through Nearby Connections.
- Devices compare their clocks, then correct small gaps by slightly changing the playback speed.
- **Blend** shows the artists and tracks you have in common and saves a mix of everyone's picks as a playlist.
- **Blind test** asks for the title or the artist, with multiple choice or typed answers, and can be played in two teams.

</details>

<details>
<summary><b>Player and lyrics</b></summary>
<br>

- Gapless playback, shuffle, repeat, automatic radio, bass booster and a sleep timer.
- Media controls on the lock screen, with a headset or from the keyboard. The desktop app can also show the current track on Discord.
- Lyrics come from [BetterLyrics](https://better-lyrics.boidu.dev), LyricsPlus, NetEase and [LRCLIB](https://lrclib.net). Unison keeps the most precise version it finds.
- The artwork colours an animated background, which you can calm down with "Reduce animations" on Android.

</details>

<details>
<summary><b>Sources and imports</b></summary>
<br>

- YouTube Music is the default source and needs no account.
- You can add your own sources from the HTTPS address of their addon manifest. Android lets you order them and switch them off one by one. You are responsible for the sources you add and their content.
- Import a CSV export from another service, for example from [TuneMyMusic](https://www.tunemymusic.com). Android also imports your YouTube Music library and public YouTube Music or Deezer links.
- On Android, age-restricted tracks need a YouTube sign-in through [microG RE](https://github.com/MorpheApp/MicroG-RE). Unison never sees your password.

</details>

## Platforms

| | Android | Linux / Windows | iPhone |
|:--|:--:|:--:|:--:|
| Search, library, downloads, lyrics | ✅ | ✅ | ✅ |
| Listen together on the local network | ✅ | ✅ | ✅ |
| Listen together without Wi-Fi | ✅ ¹ | ❌ | ❌ |
| Blind test and Wrapped | ✅ | ✅ | ✅ |
| Unison account and remote control | ✅ ¹ | ✅ | ✅ |
| Your own files | Folders | Folders | Copied into the app |
| CSV import | ✅ | ✅ | ✅ |
| YouTube Music and Deezer import | ✅ | ❌ | ❌ |
| In-app updates | ✅ | AppImage and Windows ² | ❌ |

<sub>¹ Full version only. ² With a `.deb` or `.rpm`, Unison opens the download page.</sub>

More detail, in French: [desktop](pc/README.md) · [iPhone](iphone/README.md)

## Build from source

```bash
git clone https://github.com/LuckyTheCookie/unison.git
cd unison
```

| Folder | What it holds | Built with |
|:--|:--|:--|
| [`android/`](android) | Android app | Kotlin, Jetpack Compose, Media3, Room, InnerTubeX |
| [`pc/`](pc) | Linux and Windows app | Rust, Tauri 2, Svelte 5 |
| [`iphone/`](iphone) | iPhone app | SwiftUI, on the Rust code from `pc/` |
| [`supabase/`](supabase) | Accounts and sync | Supabase |
| [`site/`](site) | [unison.lthb.fr](https://unison.lthb.fr) | Astro |
| [`protocol/`](protocol) | Notes and test data for shared sessions | |

<details>
<summary><b>Android</b></summary>
<br>

You need JDK 17 or newer and the Android SDK (platform 37).

```bash
cd android
./gradlew assembleGithubDebug    # full version
./gradlew assembleFdroidDebug    # FOSS version
./gradlew testGithubDebugUnitTest testFdroidDebugUnitTest
```

Debug builds install next to the release, as `fr.lulu.unison.dev`.

To sign a release, create `keystore.properties` at the root of the repository. Git ignores this file.

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Then run `./gradlew assembleGithubRelease assembleFdroidRelease`. Without the file, the release APKs are unsigned.

</details>

<details>
<summary><b>Linux and Windows</b></summary>
<br>

You need Rust, Node.js, pnpm and the [Tauri prerequisites](https://v2.tauri.app/start/prerequisites/). On Linux, add the ALSA development files.

```bash
cd pc
pnpm install
pnpm tauri dev      # run the app
pnpm check          # check the Svelte types
pnpm tauri build    # build the packages

cd src-tauri
cargo test --workspace
```

</details>

<details>
<summary><b>iPhone</b></summary>
<br>

You need an Apple Silicon Mac with Xcode 26, Rust and XcodeGen.

```bash
cd iphone
rustup target add aarch64-apple-ios aarch64-apple-ios-sim
bash build.sh              # Build/Unison.ipa, unsigned
bash build.sh simulator    # run in the simulator
```

Sign the IPA with your own Apple account in a sideloading tool, or run the generated project from Xcode.

</details>

<details>
<summary><b>Publishing a release</b></summary>
<br>

Android and desktop share one version number and one GitHub release.

1. In a pull request, bump `versionName` and `versionCode` in `android/app/build.gradle.kts`, and the version in `pc/package.json`, `pc/src-tauri/tauri.conf.json` and `pc/src-tauri/Cargo.toml`.
2. Once it is merged, tag `main`: `git tag vX.Y.Z && git push origin vX.Y.Z`.
3. The [Release workflow](.github/workflows/release.yml) checks that the versions match, builds both APKs, the Linux packages and the Windows installer, then publishes them together.

The workflow signs the APKs with these repository secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_STORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`.

</details>

Found a bug or have an idea? [Open an issue](https://github.com/LuckyTheCookie/unison/issues). Pull requests are welcome.

## Credits

The animated background is a port of [Kawarp](https://github.com/better-lyrics/kawarp), and the Android app reaches YouTube Music through [InnerTubeX](https://github.com/MetrolistGroup/innertubex). See the [third-party notices](android/THIRD_PARTY_NOTICES.md) for the full list.

## Disclaimer

Unison is not affiliated with, nor endorsed by, YouTube or Google. It uses YouTube Music's private API, which may break without notice and whose use may be contrary to YouTube's terms of service. Downloads are meant for personal offline listening inside the app.

## License

Unison is distributed under the [GNU GPL v3](LICENSE).
