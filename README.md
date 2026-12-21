<p align="center"><img src="docs/logo.png" width="80" alt="Kryoto Desktop"></p>

# Kryoto Desktop (fork with Kryodeck)

Find, download and play Kryoto games in one app. Windows and Linux.

This fork is based on Kryoto Desktop **0.4.3**. It also holds **Kryodeck**, a new
Android app in [`android/`](android/), built on top of this base.

**Kryoto** · Tauri 2 (Rust) + React · MIT · [Download](https://kryo.to/desktop) · [All repos](https://github.com/Kryoto-Dev)

![Library](docs/screenshots/library.png)

## Quick start

Clone [`kryoto-messaging`](https://github.com/Kryoto-Dev/kryoto-messaging) and
[`kryoto-padmap`](https://github.com/Kryoto-Dev/kryoto-padmap) next to this repo, then:

```bash
pnpm install
pnpm app:dev      # the app
pnpm dev          # the UI alone in a browser, on sample data (http://localhost:1421)
pnpm app:build    # installers (NSIS on Windows, AppImage/.deb on Linux)
```

Debug builds run as `to.kryo.desktop.dev`, beside an installed copy, without sharing its data.

## Layout

| Path | What's there |
|---|---|
| `src-tauri/src/` | native side: downloads, launching, library, storage, tray, updater, logs |
| `src/` | the UI: `shell`, `library`, `downloads`, `settings`, `friends`, `boot` |
| `crates/kryoto-repair` | the game repair engine (shared with the auto-fixer) |
| `scripts/` | build, brand art and UI checks |
| `docs/` | [development guide](docs/development.md), logo and screenshots |
| `android/` | Kryodeck: the no-root Android app (Kotlin, Jetpack Compose) |

## Kryodeck (Android)

Kryodeck is a plain Android app for phones and handhelds. It needs no root. It
uses safe, public Android features only.

**Want to help test and give feedback?** Join Leyley's Discord (run by the Kryodeck maintainer, not Kryoto): <https://discord.gg/feu4bt4Jnz>

What it does now (v0.1, skeleton):

- **First-run setup:** detects your device and asks you to confirm or pick from
  a list. DECKARD only lists phones (Google Pixel 8a, Ulefone Armor 28 Ultra,
  generic ARM phone); Garden only lists handhelds (AYN Thor, Thor Pro, Thor
  Max, Odin, Retroid Pocket). Other / not listed is in both. Then asks how you
  use it: touchscreen, controller, or both.
- **Stats:** RAM, storage, battery, battery temperature, screens, chip, device,
  ABIs and Android version.
- **Input hints:** shows tap words or controller button names, based on your
  choice. In "Both" mode it follows what is connected.
- **Tested status:** a device says "Tested on ..." only after Kryodeck ran on
  it and worked. Otherwise it says "Not tested yet". Google Pixel 8a is tested.
- **Build codenames (phone builds, one per driver set):** **DECKARD** = the
  on-device GPU driver for phone hardware; its main branch is Mali, and other
  phone GPU branches (for example Apple) will sit under DECKARD too
  (`kryodeck.apk`). **Garden** = the handheld-based driver for other handhelds
  (`kryodeck-Garden.apk`). Settings shows the codename and driver. A build
  only updates its own codename: DECKARD updates from `kryodeck.apk`, Garden
  from `kryodeck-Garden.apk`. DECKARD can install over the standard build and
  Garden can install over the standard build (same app id and signing key, so
  data stays), but DECKARD and Garden do not install over each other. The
  drivers themselves are not wired in yet; these are build labels.
  Easter egg: DECKARD is named after Deckard "The Machine" Voltair in Dead as Disco.
- **Store:** opens kryo.to in a web view inside the app. Web pages stay in
  the app; other links (mailto:, intent:) go to the system.
- **Player interface:** the Games tab calls only `canPlay`, `play` and `stop`
  on a `GamePlayer` (`Players.kt`). The built-in player is **Frost**
  (object `KryotoPlayer`, `KryotoPlayer.kt`), Winlator-style: it makes a SNOW (Wine) container (prefix)
  under `kryoto/containers/Kryodeck`, saves the choices (driver, DXVK or
  WineD3D, Box64 preset, screen size; Settings > Frost), finds the
  game's `.exe`, and starts it through `kryoto/runtime/launch.sh` with SNOW (Wine),
  Box64, DXVK and the chosen driver. **SNOW** = Software Not On Windows, the Frost name for its Wine layer. The runtime parts (SNOW/Wine, Box64, DXVK,
  drivers, launcher script) are not in the app yet, so Play says what is
  missing. Stop ends the started process. The optional **GameNative add-on**
  implements the same interface and is not installed yet. **Box64** (MIT,
  commit 14bc474) is now bundled in the APK as `lib/arm64-v8a/libbox64.so` (built
  from source with `android/box64/build-box64-android.sh`); Settings > Frost
  has a "Test Box64" button that runs a tiny x86_64 test program from
  the APK. Needs Android 9 or newer. SNOW (Wine) and DXVK and drivers are still to do. SNOW steps so far: a dynamic x86_64 test with the shipped x86_64 glibc (Settings > Frost > Test glibc), and a bundled Wine 11.23 x86_64 build (`assets/snow-wine.zip`, full Wine DLL set without the .a dev files or winmd, about 95 MB, unpacked to `kryoto/runtime/wine`) with a tiny Windows console test (Settings > Frost > Test SNOW). SNOW runs Wine on Box64 with the phone's own C library wrapped; the shipped x86_64 glibc does not run under Box64 on Android yet (it needs ld-linux internal symbols that Box64 lacks).
- **Cleanup (code kept, tab hidden for now):** pick a folder with Android's
  folder picker, scan for junk, delete ticked items after a confirm screen,
  and keep a short history. The Cleanup tab was replaced by the Store tab;
  the code is still in `android/app/src/main/java/to/kryo/kryodeck/Cleanup*.kt`.

- **Games:** the library of games on the phone. The app makes a Games folder
  at `Android/data/to.kryo.kryodeck/files/Games`; each folder inside it is one
  game. The tab shows each game's title, size and what can play it (Windows
  game: GameNative add-on; Android app: Android installer; Linux ARM game:
  Frost, not built yet), plus a per-game "Use Turnip driver" tick saved
  for later. The PC pairing code (`Kryoto.kt`) is still in the repo but the
  tab no longer shows it. The tab also signs in to kryo.to (device code at
  kryo.to/link) and lists the games saved on the account with title, status,
  size from the game's kryo.to page (or "unknown") and what can play them.
  GameNative (maybe an Android recomp launcher) will be an optional add-on
  download, not required.
- **Cleanup (code kept, tab hidden for now):** pick a folder with Android's
  folder picker, scan for junk, delete ticked items after a confirm screen,
  and keep a short history. The Cleanup tab was replaced by the Store tab;
  the code is still in `android/app/src/main/java/to/kryo/kryodeck/Cleanup*.kt`.

- **Games:** connects to Kryoto Desktop on the same Wi-Fi. On the PC turn on
  Settings > Devices > Phone > "On this network", make a code, then type the
  address and the 6-digit code in the Games tab, or tap Scan QR code and
  scan the QR code the PC shows. The tab lists the PC library
  and can Play or Stop each game. Kryoto Desktop is the default. GameNative
  (maybe an Android recomp launcher) will be an optional add-on download, not
  required.

Per-game presets are planned. GameNative is not part of Kryodeck
yet; it comes later as a plugin. Kryodeck never changes GameNative settings or
uses root-only features like swap or CPU governor.

### Graphics driver design

Frost needs a Vulkan driver, because DXVK turns Direct3D calls into Vulkan calls.
The plan splits this into two layers.

1. **Kryodeck driver layer (our own code, written from scratch).** This is the
   `Phone driver` in Frost: a small Vulkan loader and router that picks the
   driver, sets the options Frost needs, handles known GPU quirks, and passes
   DXVK's calls on. It also holds the driver switcher, per-game driver choice
   and launch glue. We own this code and size it for Kryodeck only.
2. **Hardware Vulkan driver underneath.** This is the hard part: shader
   compiler, memory and command handling for one GPU family. It is closed
   for Mali, Adreno and Xclipse, so it cannot be rebuilt from scratch.
   Frost either calls the phone's built-in driver or uses one of our forks
   of open-source drivers, tuned for Kryodeck.

Driver plan, by order:

- **Phone driver** (DECKARD, Mali first): our loader calling the phone's own
  Vulkan driver. One path for any Android GPU, but tuned and tested on Mali
  (Pixel 8a, Ulefone Armor 28 Ultra).
- **Garden** (Garden build, handhelds): phone driver path for AYN Thor and
  other handhelds, after a handheld is available to test.
- **Garden Radish**: our fork of Mesa Turnip (MIT), a Vulkan driver for
  Qualcomm Adreno. Tuned for Kryodeck and used on Snapdragon phones and
  handhelds. Waits for a Snapdragon test device. Easter egg: the name comes
  from the game Turnip Boy Commits Tax Evasion.
- **Later, if needed:** a fork of Mesa PanVK (MIT) for open-source Mali
  Vulkan, or the phone driver on Samsung Xclipse (AMD-based) and other
  phones. Built-in vendor drivers cannot be forked; open drivers can. Each
  fork keeps its upstream licence and notice.

### Build the APK

Run the **Kryodeck Android APK** workflow from the Actions tab, or push a change
under `android/`. Download the `kryodeck-apk` artifact from the run.

DECKARD (phones) and Garden (handhelds) have separate build numbers in `kryodeck/builds.json`. A push raises DECKARD only. Garden keeps its number until there is a real Garden change: then run the workflow by hand and pick `garden` (or `both`). Both APKs are still built and released every run. The APK version code is still the workflow run number, so Android updates always install. For the first day with the Thor, see the [Thor day-one checklist](kryodeck/THOR-DAY-ONE.md).

The workflow also publishes the APK as the **kryodeck-beta** GitHub release.
An installed Kryodeck checks that release on start and shows an **Update now**
button in Settings. Android asks you to confirm each install; a no-root app
cannot install silently. Every build uses the same signing key, so updates
install over the old copy without uninstalling it. The key file is not in the
repo: the workflow writes `android/kryodeck.keystore` from GitHub Actions
secrets before building:

- `KRYODECK_KEYSTORE_BASE64`: base64 of the keystore file, on one line (required).
- `KRYODECK_KEYSTORE_PASSWORD`: the keystore and key password (optional; defaults to `kryodeck`).

Without the secret, the Android workflow stops with a clear error message.

Locally, with Android SDK and Java 17:

```bash
cd android
gradle assembleDebug
```

The APK lands in `android/app/build/outputs/apk/debug/app-debug.apk`.

### Linux arm64 desktop build

The **Linux arm64 build v0.0.2** workflow (`.github/workflows/kryoto-arm64-v0.0.1.yml`)
builds Kryoto Desktop for Linux arm64 on a free arm runner. Run it from the
Actions tab. The output is `kryoto-desktop-linux-arm64.tar.gz`.

## Checks

```bash
pnpm build                                          # typecheck + build the UI
cargo test --locked --manifest-path src-tauri/Cargo.toml
cargo clippy --all-targets --manifest-path src-tauri/Cargo.toml -- -D warnings
```

CI runs these on Ubuntu and Windows for every push and pull request.

## Release

Bump the version in `package.json`, `src-tauri/Cargo.toml` and `src-tauri/tauri.conf.json`
together, add the entry to kryo.to's changelog, and push to `main`. The release workflow builds,
signs and publishes `v<version>`; installed copies update themselves.
Signing keys and the rest: [docs/development.md](docs/development.md#releasing).

## License

[MIT](LICENSE).

## ⭐ Star History

<a href="https://www.star-history.com/?repos=ThatGirlLeyley%2FKryo-Deck&type=date&legend=top-left">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=ThatGirlLeyley/Kryo-Deck&type=date&theme=dark&legend=top-left" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=ThatGirlLeyley/Kryo-Deck&type=date&legend=top-left" />
    <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=ThatGirlLeyley/Kryo-Deck&type=date&legend=top-left" />
  </picture>
</a>
