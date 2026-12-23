<div align="center">

<a href="https://github.com/LuckyTheCookie/unison/releases/latest"><img src="docs/readme/01-header.webp" width="100%" alt="Unison. Same song, same second. The free, open-source music player for Android, Linux, Windows and iPhone."></a>

[![Latest release](https://img.shields.io/github/v/release/LuckyTheCookie/unison?style=for-the-badge&label=release&labelColor=1a0b3d&color=ff6fb5)](https://github.com/LuckyTheCookie/unison/releases/latest)
[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-b36bff?style=for-the-badge&labelColor=1a0b3d)](LICENSE)
[![Website](https://img.shields.io/badge/website-unison.lthb.fr-7fd8ff?style=for-the-badge&labelColor=1a0b3d)](https://unison.lthb.fr)

[![Android tests](https://img.shields.io/github/actions/workflow/status/LuckyTheCookie/unison/android.yml?branch=main&label=Android&logo=android&logoColor=white)](https://github.com/LuckyTheCookie/unison/actions/workflows/android.yml)
[![Desktop tests](https://img.shields.io/github/actions/workflow/status/LuckyTheCookie/unison/pc.yml?branch=main&label=Desktop&logo=tauri&logoColor=white)](https://github.com/LuckyTheCookie/unison/actions/workflows/pc.yml)
[![iPhone build](https://img.shields.io/github/actions/workflow/status/LuckyTheCookie/unison/iphone.yml?branch=main&label=iPhone&logo=apple&logoColor=white)](https://github.com/LuckyTheCookie/unison/actions/workflows/iphone.yml)

[**Download**](#download) · [**Features**](#features) · [**Platforms**](#platforms) · [**Build**](#build-from-source) · [**License**](#license)

</div>

<a name="download"></a>

<a href="https://github.com/LuckyTheCookie/unison/releases/latest"><img src="docs/readme/02-download.webp" width="100%" alt="Get Unison, free and without an account: Android APK (Android 13 or newer), Linux AppImage, deb or rpm, Windows installer, and iPhone (build and sign it yourself, iOS 26)."></a>

<p align="center">
<a href="https://github.com/LuckyTheCookie/unison/releases/latest"><b>Download the latest release</b></a> · <a href="iphone/README.md">Build for iPhone</a>
</p>

<details>
<summary><b>Which file should I pick?</b></summary>
<br>

| System | File to pick in the [latest release](https://github.com/LuckyTheCookie/unison/releases/latest) | Needs |
|:--|:--|:--|
| **Android** | `Unison-vX.Y.Z.apk` | Android 13 or newer |
| **Linux** | `Unison-Music_X.Y.Z_amd64.AppImage`, `.deb` or `.rpm` | 64-bit x86 |
| **Windows** | `Unison_X.Y.Z_x64-setup.exe` | Windows 10 or 11, 64-bit |
| **iPhone** | Not in the releases: [build and sign it yourself](iphone/README.md) | iOS 26 |

</details>

<details>
<summary><b>Installation notes</b></summary>
<br>

- **Android**: open the APK on your phone, and allow your browser to install apps if Android asks.
- **Linux**: the package is called `unison-music`, because `unison` is already a file synchronizer in Debian and Ubuntu. If you still have the old `unison` package (2.18.3 or earlier), remove it first.
- **Windows**: the installer is not signed, so SmartScreen may warn you. Choose "More info", then "Run anyway". Allow Unison through the firewall if you want to host a session.
- **yt-dlp**: the desktop app uses the [yt-dlp](https://github.com/yt-dlp/yt-dlp) on your computer, or downloads its own copy if there is none.

</details>

<a name="features"></a>

<img src="docs/readme/03-home-player.webp" width="100%" alt="A home page that knows your music: recommendations worked out on your device. Gapless playback, automatic radio, bass booster and sleep timer.">

<img src="docs/readme/04-lyrics.webp" width="100%" alt="Each word of the lyrics lights up as it is sung. Tap a line to jump to it. Downloaded tracks keep their lyrics offline.">

<img src="docs/readme/05-desktop.webp" width="100%" alt="A desktop app for Linux and Windows, with media keys and your current track on Discord.">

<img src="docs/readme/06-offline-files.webp" width="100%" alt="Download tracks, albums and playlists to listen in airplane mode. Play your own MP3, M4A, FLAC, OGG and WAV files too.">

<img src="docs/readme/07-import-account.webp" width="100%" alt="Import a CSV on any device, and YouTube Music libraries or Deezer links on Android. An optional account syncs favourites, playlists and history.">

<img src="docs/readme/08-blind-test-wrapped.webp" width="100%" alt="Turn a playlist into a blind test. Get a Wrapped of your listening every month and every year.">

<img src="docs/readme/09-listen-together.webp" width="100%" alt="Listen together at the same instant: friends scan a QR code to join, and everyone can add, reorder, skip or pause.">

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

<a name="platforms"></a>

<img src="docs/readme/10-platforms.webp" width="100%" alt="What works on Android, computers and iPhone. The same table is below as text.">

<details>
<summary><b>Platform table as text</b></summary>
<br>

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

</details>

<img src="docs/readme/11-full-or-foss.webp" width="100%" alt="Two Android versions: the full one (recommended) and a FOSS one without proprietary libraries, Nearby or Unison account.">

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

More detail, in French: [desktop](pc/README.md) · [iPhone](iphone/README.md)

<img src="docs/readme/12-open-source.webp" width="100%" alt="Open source, GPL-3.0. Android in Kotlin and Compose, desktop in Rust, Tauri and Svelte, iPhone in Swift and Rust.">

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
