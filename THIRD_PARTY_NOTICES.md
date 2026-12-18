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

The Kryodeck Android app carries Box64 (upstream commit 14bc474, 18 Dec 2026) by Sebastien Chevalier (ptitSeb)
and contributors, licensed under the MIT License. It runs x86_64 programs on
ARM64. It is built from the upstream source with small Android/bionic
patches (see `android/box64/`), including the glibc-only libc functions that
bionic lacks (__errno_location, __assert_fail, __ctype_*_loc, __res_init and
friends) for glibc-built Wine libraries. It is based on v0.4.5-2 (16 KB page
size handling for Wine on phones with a 16 KB page kernel) plus the upstream
ARM64 code-cache fixes up to 18 Dec 2026.

- Source: https://github.com/ptitSeb/box64 (commit `14bc474`)
- License: `android/third_party/box64/LICENSE` (MIT)
- Build script and patch: `android/box64/build-box64-android.sh`, `android/box64/android.patch`
- In the APK: `lib/arm64-v8a/libbox64.so` (executed from the extracted native library folder)

The tiny x86_64 test program `box64-test.x86_64` is Kryodeck's own code.

# x86_64 glibc runtime (GNU C Library)

Frost carries a small set of x86_64 Linux shared libraries from the GNU C
Library (glibc 2.39, Ubuntu 24.04): `ld-linux-x86-64.so.2`, `libc.so.6`,
`libm.so.6`, `libdl.so.2`, `libpthread.so.0`, `librt.so.1` and `libgcc_s.so.1`
(GCC runtime library exception). They are LGPL-2.1-or-later / GPL-3.0-or-later
with the GCC runtime exception (libgcc_s), and are used only as separate
shared libraries, unmodified, in the APK assets under `x64libs/`.

- Source: https://sourceware.org/git/glibc.git (glibc 2.39), https://gcc.gnu.org (libgcc)
- Licenses: https://www.gnu.org/licenses/lgpl-2.1.html, https://gcc.gnu.org/onlinedocs/libstdc++/manual/license.html
- The tiny test program `hello-dyn.x86_64` is Kryodeck's own code.

# SNOW (Wine)

SNOW (Software Not On Windows) is Frost's name for its Wine layer. It carries
a Wine 11.23 build for x86_64 Linux from the Kron4ek Wine-Builds project,
pruned to the smallest set that runs a console Windows program:
bin/wine, bin/wineserver, the Wine system DLLs and programs that Windows
needs for a prefix and a console (lib/wine/x86_64-windows), the matching
Unix libraries (lib/wine/x86_64-unix: ntdll, win32u, ws2_32, dnsapi,
mountmgr and the loader), share/wine/wine.inf, and the NLS files without
icudtl.dat (share/wine/nls). Changes from the upstream build: two string
patches change the hard-coded /tmp wine server folder to a relative "ktmp"
folder (Android has no /tmp), and share/wine/wine.inf no longer lists the
WinmdFiles copies (the build ships no winmd files, and setupapi retries a
missing copy forever, so the first wineboot never ends). Wine is free
software under the LGPL-2.1-or-later.

- Wine source: https://github.com/wine-mirror/wine (tag `wine-11.23`)
- Build used: https://github.com/Kron4ek/Wine-Builds (release 11.23, wine-11.23-amd64.tar.xz)
- License: LGPL-2.1-or-later, https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html
- In the APK: `assets/snow-wine.zip`, unpacked to filesDir/kryoto/runtime/wine on first use.
- The tiny Windows console test `snow-test.exe` is Kryodeck's own code.
