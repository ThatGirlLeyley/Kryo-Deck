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

# x86_64 host libraries for SNOW (FreeType, D-Bus, resolver and dependencies)

To start Windows programs, Wine's Unix modules load more x86_64 libraries that
Android does not have. Frost carries these unmodified Ubuntu 24.04 (noble)
amd64 libraries in the same `x64libs/` APK folder and tells Box64 to emulate
them (`BOX64_EMULATED_LIBS`), with the libraries above as their only
libc/libm/ld-linux dependencies.

- `libresolv.so.2` - glibc 2.39 (`libc6` 2.39-0ubuntu8.12), LGPL-2.1-or-later. Needs `libc.so.6`.
- `libfreetype.so.6` - `libfreetype6` 2.13.2+dfsg-1ubuntu0.2, FreeType License (FTL, a permissive BSD-style license) or GPL-2.0-or-later; Kryodeck uses the FTL option. Needs `libpng16.so.16`, `libz.so.1`, `libbz2.so.1.0`, `libbrotlidec.so.1`, `libc.so.6`.
- `libdbus-1.so.3` - `libdbus-1-3` 1.14.10-4ubuntu4.2, Academic Free License 2.1 (AFL-2.1, permissive) or GPL-2.0-or-later; Kryodeck uses the AFL-2.1 option. Needs `libsystemd.so.0`, `libc.so.6`.
- `libpng16.so.16` - `libpng16-16t64` 1.6.43-5ubuntu0.7, libpng license (permissive, zlib-like). Needs `libz.so.1`, `libm.so.6`, `libc.so.6`.
- `libz.so.1` - `zlib1g` 1:1.3.dfsg-3.1ubuntu2.3, Zlib license.
- `libbz2.so.1.0` - `libbz2-1.0` 1.0.8-5.1ubuntu0.1, bzip2 license (BSD-style, permissive).
- `libbrotlidec.so.1`, `libbrotlicommon.so.1` - `libbrotli1` 1.1.0-2ubuntu0.1, MIT license.
- `libsystemd.so.0` - `libsystemd0` 255.4-1ubuntu8.19, LGPL-2.1-or-later. Needs `libcap.so.2`, `libgcrypt.so.20`, `liblz4.so.1`, `liblzma.so.5`, `libzstd.so.1`.
- `libcap.so.2` - `libcap2` 1:2.66-5ubuntu2.4, BSD-3-Clause or GPL-2.0; Kryodeck uses BSD-3-Clause.
- `libgcrypt.so.20` - `libgcrypt20` 1.10.3-2ubuntu0.2, LGPL-2.1-or-later (the library; its manual and tools are GPL-2.0-or-later but are not shipped). Needs `libgpg-error.so.0`.
- `libgpg-error.so.0` - `libgpg-error0` 1.47-3build2.1, LGPL-2.1-or-later.
- `liblz4.so.1` - `liblz4-1` 1.9.4-1build1.1, BSD-2-Clause.
- `liblzma.so.5` - `liblzma5` 5.6.1+really5.4.5-1ubuntu0.4, LGPL-2.1-or-later / public domain (the non-library tool files are GPL-2.0-or-later and are not shipped).
- `libzstd.so.1` - `libzstd1` 1.5.5+dfsg2-2build1.1, BSD-3-Clause or GPL-2.0; Kryodeck uses BSD-3-Clause.

All are runtime libraries used unmodified as separate shared libraries; no GPL
option is used. `libresolv`, `libsystemd`, `libgcrypt` and `libgpg-error` are
LGPL-2.1-or-later, which is on the Kryodeck allowed list. The permissive
licenses FTL, AFL-2.1, libpng, bzip2, BSD-2-Clause and BSD-3-Clause are not on
the current list (MIT, zlib, LGPL-2.1, Apache-2.0); see the changelog to-do.

- Source packages and copyright files: https://packages.ubuntu.com/noble/ (names and versions above)
- License texts: each package's `/usr/share/doc/<package>/copyright`

# SNOW (Wine)

SNOW (Software Not On Windows) is Frost's name for its Wine layer. It carries
a Wine 11.23 build for x86_64 Linux from the Kron4ek Wine-Builds project,
with these parts: bin/wine, bin/wineserver, all x86_64 Windows DLLs and
programs (lib/wine/x86_64-windows), all x86_64 Unix libraries without the
.a development files (lib/wine/x86_64-unix), share/wine/wine.inf,
share/wine/fonts, and the NLS files without icudtl.dat (share/wine/nls).
Changes from the upstream build: two string
patches change the hard-coded /tmp wine server folder to a relative "ktmp"
folder (Android has no /tmp), and share/wine/wine.inf no longer lists the
WinmdFiles copies (the build ships no winmd files, and setupapi retries a
missing copy forever, so the first wineboot never ends). share/wine/winmd is not
included. Wine is free
software under the LGPL-2.1-or-later.

- Wine source: https://github.com/wine-mirror/wine (tag `wine-11.23`)
- Build used: https://github.com/Kron4ek/Wine-Builds (release 11.23, wine-11.23-amd64.tar.xz)
- License: LGPL-2.1-or-later, https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html
- In the APK: `assets/snow-wine.zip`, unpacked to filesDir/kryoto/runtime/wine on first use.
- The tiny Windows console test `snow-test.exe` is Kryodeck's own code.
