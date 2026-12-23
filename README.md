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

<a name="features"></a>

<img src="docs/readme/03-home-player.webp" width="100%" alt="A home page that knows your music: recommendations worked out on your device. Gapless playback, automatic radio, bass booster and sleep timer.">

<img src="docs/readme/04-lyrics.webp" width="100%" alt="Each word of the lyrics lights up as it is sung. Tap a line to jump to it. Downloaded tracks keep their lyrics offline.">

<img src="docs/readme/05-desktop.webp" width="100%" alt="A desktop app for Linux and Windows, with media keys and your current track on Discord.">

<img src="docs/readme/06-more.webp" width="100%" alt="More features: offline downloads, your own music files, monthly and yearly Wrapped, library import on any device (YouTube Music and Deezer on Android), optional account sync, blind tests.">

<img src="docs/readme/09-listen-together.webp" width="100%" alt="Listen together at the same instant: friends scan a QR code to join, and everyone can add, reorder, skip or pause.">

<a name="platforms"></a>

<img src="docs/readme/10-platforms.webp" width="100%" alt="What works on Android, computers and iPhone. Android has everything; computers and iPhone lack Nearby and the YouTube Music and Deezer import.">

<img src="docs/readme/11-full-or-foss.webp" width="100%" alt="Two Android versions: the full one (recommended) and a FOSS one without proprietary libraries, Nearby or Unison account.">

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
