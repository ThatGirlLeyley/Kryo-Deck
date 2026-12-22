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

The Linux AppImages carry Noto Color Emoji (the bitmap build), copyright Google
LLC, licensed under the SIL Open Font License 1.1, taken unmodified from the
build machine's `fonts-noto-color-emoji` package at build time (Ubuntu 24.04's
for the AppImage for newer systems, 22.04's for the one for older systems;
`.github/workflows/release.yml`).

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

# x86_64 host libraries for SNOW (FreeType and its dependencies)

To start Windows programs, Wine's `win32u.so` and `dwrite.so` load
`libfreetype.so.6` for fonts. Frost carries these unmodified Ubuntu 24.04
(noble) amd64 libraries in the same `x64libs/` APK folder and tells Box64 to
emulate them (`BOX64_EMULATED_LIBS`), with the libraries above as their only
libc/libm/ld-linux dependencies.

- `libfreetype.so.6` - `libfreetype6` 2.13.2+dfsg-1ubuntu0.2, FreeType License (FTL, a permissive BSD-style license) or GPL-2.0-or-later; Kryodeck uses the FTL option. Needs `libpng16.so.16`, `libz.so.1`, `libbz2.so.1.0`, `libbrotlidec.so.1`, `libc.so.6`.
- `libpng16.so.16` - `libpng16-16t64` 1.6.43-5ubuntu0.7, libpng license (permissive, zlib-like). Needs `libz.so.1`, `libm.so.6`, `libc.so.6`.
- `libz.so.1` - `zlib1g` 1:1.3.dfsg-3.1ubuntu2.3, Zlib license.
- `libbz2.so.1.0` and `libbz2.so.1` (same file, second name) - `libbz2-1.0` 1.0.8-5.1ubuntu0.1, bzip2 license (BSD-style, permissive).
- `libbrotlidec.so.1`, `libbrotlicommon.so.1` - `libbrotli1` 1.1.0-2ubuntu0.1, MIT license.
- `libfontconfig.so.1` - `libfontconfig1` 2.14.1-4ubuntu1, fontconfig license (permissive MIT-style, HPND). Needs `libfreetype.so.6`, `libexpat.so.1`, `libc.so.6`.
- `libexpat.so.1` - `libexpat1` 2.6.1-2build1, MIT license. Needs `libc.so.6`.
- `libkryo-glibc-compat.so` - Kryodeck's own code (MIT license), source in `android/x64compat/`. This is not an Ubuntu file: it gives `libfontconfig` the symbols Box64's wrapped Android libc lacks (`dcgettext`, `random_r`, `initstate_r`, `srandom_r`, and the gettext family), and it converts the `getaddrinfo` result from the Android layout to the glibc layout. Kryodeck preloads it with `BOX64_LD_PRELOAD`.

All Ubuntu files are runtime libraries used unmodified as separate shared
libraries; no GPL option is used. Zlib and MIT are on the Kryodeck allowed list. The permissive
licenses FTL, libpng, bzip2 and fontconfig (HPND) are not on the current list
(MIT, zlib, LGPL-2.1, Apache-2.0); see the changelog to-do.

Tried in build 108 and removed in build 109: `libdbus-1.so.3` and
`libresolv.so.2`. Wine uses them only on demand (mountmgr, winebth, dnsapi).
The glibc `libresolv.so.2` needs glibc-private symbols of `libc.so.6`, and
`libgpg-error.so.0` (from libdbus -> libsystemd -> libgcrypt) needs the gettext
calls `bindtextdomain` and `dcgettext`; Box64's wrapped Android libc has
neither, so those libraries could not load.

- Source packages and copyright files: https://packages.ubuntu.com/noble/ (names and versions above)
- License texts: each package's `/usr/share/doc/<package>/copyright`

# x86_64 X11 libraries for SNOW (winex11.drv)

Wine's X11 driver (`winex11.so`) loads `libX11.so.6` and `libXext.so.6`. Frost
carries these unmodified Ubuntu 24.04 (noble) amd64 libraries in the same
`x64libs/` APK folder and tells Box64 to emulate them (`BOX64_EMULATED_LIBS`),
with the glibc runtime above as their only libc dependency.

- `libX11.so.6` - `libx11-6` 2:1.8.7-1ubuntu0.1, MIT/X11-style (X.Org) license. Needs `libxcb.so.1`, `libc.so.6`.
- `libXext.so.6` - `libxext6` 2:1.3.4-1build2, MIT/X11-style license. Needs `libX11.so.6`, `libc.so.6`.
- `libxcb.so.1` - `libxcb1` 1.15-1ubuntu2, MIT license. Needs `libXau.so.6`, `libXdmcp.so.6`, `libc.so.6`.
- `libXau.so.6` - `libxau6` 1:1.0.9-1build6, MIT license. Needs `libc.so.6`.
- `libXdmcp.so.6` - `libxdmcp6` 1:1.1.3-0ubuntu6, MIT license. Needs `libbsd.so.0`, `libc.so.6`.
- `libbsd.so.0` - `libbsd0` 0.12.1-1build1.1, BSD-2-Clause / BSD-3-Clause / ISC (permissive). Needs `libmd.so.0`, `libc.so.6`.
- `libmd.so.0` - `libmd0` 1.1.0-2build1.1, BSD-2-Clause / BSD-3-Clause / ISC / Beerware / public domain (permissive). Needs `libc.so.6`.

All are runtime libraries used unmodified as separate shared libraries; no GPL
option is used. MIT is on the Kryodeck allowed list. The permissive BSD and
ISC licenses (libbsd, libmd) are not on the current list (MIT, zlib,
LGPL-2.1, Apache-2.0); see the changelog to-do.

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

# jpeg-encoder

Screenshots saved as JPEG, and screenshot thumbnails, are written with the
`jpeg-encoder` crate by Volker Ströbel, licensed under MIT or Apache-2.0, and
in part under the IJG license: this software is based in part on the work of
the Independent JPEG Group.

- Source and license: https://github.com/vstroebel/jpeg-encoder
