# uBlock Origin

Windows download pages use the unmodified official Chromium build of uBlock
Origin 1.75.0 by Raymond Hill and contributors, licensed under GPL-3.0.

- Release and source: https://github.com/gorhill/uBlock/releases/tag/1.75.0
- Archive: `uBlock0_1.75.0.chromium.zip`
- Archive SHA-256: `393cf95709d1074d4022970e9014e434395c53a822387f1e25f43be97cf4b582`
- Extension source, bundled filters and license: `src-tauri/resources/ublock/`

The extension runs in a separate WebView2 profile used only for mirror download
pages. The launcher and Store do not load it. Linux keeps its manual browser fallback.

# Noto Color Emoji

The Linux AppImage carries Noto Color Emoji (the bitmap build), copyright Google
LLC, licensed under the SIL Open Font License 1.1, taken unmodified from Ubuntu
22.04's `fonts-noto-color-emoji` package at build time (`.github/workflows/release.yml`).

- Source and license: https://github.com/googlefonts/noto-emoji
- In the AppImage: `usr/share/kryoto/fonts/NotoColorEmoji.ttf`

Its WebKit cannot draw the COLRv1 emoji font some distributions install, so it
uses this one instead (`src-tauri/src/display_env.rs`). The .deb and .rpm do not
carry it.

# Box64

The Kryodeck Android app carries Box64 v0.4.4 by Sebastien Chevalier (ptitSeb)
and contributors, licensed under the MIT License. It runs x86_64 programs on
ARM64. It is built from the upstream source with two small Android/bionic
patches (see `android/box64/`).

- Source: https://github.com/ptitSeb/box64 (tag `v0.4.4`)
- License: `android/third_party/box64/LICENSE` (MIT)
- Build script and patch: `android/box64/build-box64-android.sh`, `android/box64/android.patch`
- In the APK: `lib/arm64-v8a/libbox64.so` (executed from the extracted native library folder)

The tiny x86_64 test program `box64-test.x86_64` is Kryodeck's own code.
