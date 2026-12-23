# Kryodeck Android changelog

Newest first. This file also appears at the bottom of each beta release on GitHub.

## The Notepad display test shows where it stops
- The **Test display (open Notepad)** dialog now shows a live status line: if Notepad is starting, running or exited with a code, and how many X11 clients, window creates, MapWindow and PutImage requests the server saw.
- It also shows the last Wine output line or X11 event, and has a **Copy log** button for the full test log.
- The first phone test showed a black picture: the X11 server was running, but no window had drawn yet. This status shows if Wine is still starting, stopped, or drew a window that the server did not show.

## Test the Frost display with Wine's Notepad
- Settings > Frost has a new **Test display (open Notepad)** button. It starts the Frost X11 display and opens Wine's own Notepad, a plain Windows window that needs no graphics driver.
- The dialog shows the display picture. If Notepad appears there, window showing and drawing work end to end. Close stops Notepad and the display.
- The Display view now says when the display is running but no window has drawn yet.
- Why: the 9 Kings log shows the X11 server handles every request with no errors, but Wine never shows a window and fails to load Vulkan, EGL and OpenGL. This test checks the X11 path without 9 Kings or the graphics stack.

## Touch scrolling is easier; tabs change by tap
- Touch swipe between tabs is now off. A slightly diagonal drag could start a tab change instead of scrolling, so scrolling up and down on the Games and Settings pages was hard.
- Change tabs with the tabs at the top, or with a controller's D-pad or left stick (same as before). The bottom hint now says this.
- Each page still keeps its place when you change tabs.

## The Frost X11 server runs without errors; Play log keeps the Wine lines
- Build 129 Play log: the X11 server handles every request from Wine without an error or crash record. Wine creates its windows, sets and deletes properties, resizes, creates GCs and pixmaps, and asks about the keyboard and modifiers. No window is mapped yet, and the process exits with code 0.
- The Play log dropped its middle because Box64 prints a line for every library load and symbol lookup. Play now drops those routine Box64 lines, so the Wine error and fixme lines stay in the log.
- The X11 trace keeps the full request bytes for the first 8 requests of a client (was 16). The compact one-line request trace stays.

## The Frost X11 server handles Wine's resize request
- Build 128 Play log: the clamped 1280 x 720 window works. Wine (`explorer.exe`) creates more windows, sets and deletes properties, and sends ConfigureWindow (opcode 12). The server read that request wrong: it did not skip the 2 pad bytes before the value list and read x and y as 16-bit values. So a resize became 4096 x 4096 and the server ran out of memory (`OutOfMemoryError`).
- ConfigureWindow now skips the pad and reads every value as 32 bits, the same as the protocol. Width and height above 4096 use the screen size.
- OpenFont now reads its name length at the right offset. QueryColors counts the pixels from the request length. GetModifierMapping now returns 8 keycodes for each of the 8 modifiers.

## The Frost X11 server accepts Wine's first window
- Build 127 Play log: the request bytes show that Wine itself sends width 65535 and height 65535 in its first real top-level window (CreateWindow, opcode 1, from `explorer.exe`). The header and body layout are correct. The server now uses the screen size for a window that is wider or taller than 4096 pixels, and it limits the size in ConfigureWindow and CreatePixmap in the same way.
- The X11 trace now logs one short line for every request (`op`, `arg`, `units`). The first 16 requests of each client keep the full header and body bytes.
- A client that closes the connection is no longer saved as a crash record.

## X11 requests from Wine reach the Frost server
- Build 126 Play log: the getaddrinfo fix works. `XOpenDisplay` now returns a display, and Wine's `winex11.so` connects to the Frost X11 server, gets the setup reply and sends requests (first request opcode 98, QueryExtension). The probe connects too.
- Then the first window request (opcode 1, CreateWindow) fails in the X11 server with `NegativeArraySizeException`: width and height are read as 65535. Temporary: the X11 trace now logs the header and first bytes of the first 14 requests of each client, to find why.

## Fix getaddrinfo layout so X11 can connect
- Build 125 Play log found the cause of `errno=14` (EFAULT, bad address) on `connect`: Android's libc and glibc have `ai_canonname` and `ai_addr` in opposite order in `struct addrinfo`. Box64 hands glibc programs the Android result, so libxcb reads `ai_addr` as the canonname pointer (NULL) and `connect(NULL)` fails with EFAULT. A connect with a stack address works (errno 111, connection refused).
- `libkryo-glibc-compat.so` (preloaded with `BOX64_LD_PRELOAD`) now also gives `getaddrinfo` and `freeaddrinfo`. They call the real Android functions and copy each result into the glibc layout, and translate the `AI_*` flags and `EAI_*` codes.
- The temporary X11 probe checks for a NULL address before it prints it. x64 libraries revision 7.

## Play log shows an X11 probe before Wine
- Temporary: the X11 server trace now adds `connection accepted` when a client opens the port.
- Temporary: Play now runs a small x86_64 probe program (`android/x64probe/x11probe.c`) with Box64 before Wine, with the same environment and X11 server. Its output goes in the Play log: the `DISPLAY` value, TCP connects with a stack address and with the address from `getaddrinfo`, a connect to port 6000, a Unix socket connect, the load of `libX11.so.6`, and `XOpenDisplay` with and without `DISPLAY`. Remove it when the X11 display works.
- Build 124 Play log: inside Box64, `getaddrinfo` works and `socket` returns a descriptor, but `connect(127.0.0.1:1)` fails with `errno=14` (EFAULT, bad address) instead of `111` (connection refused). So `XOpenDisplay` fails because `connect` fails under Box64, not because `DISPLAY` is missing.
- Build 123 Play log: the preload helper works. `libfontconfig.so.1` loads (`dlopened=1`) and all `Fc*` symbols are found. Fontconfig only reports `Cannot load default config file` (there is no config file yet).
- Build 123 Play log: `winex11.so` still closes before any client connects to 127.0.0.1:6000, and the X11 trace has only server start and stop.

## libfontconfig loads with a small x86_64 helper library
- Build 122 Play log: `libfontconfig.so.1` could not load. Box64's wrapped Android libc has no `dcgettext`, `random_r` or `initstate_r`, so Box64 stopped on `Symbol ... not found, cannot apply R_X86_64_JUMP_SLOT`.
- Frost now ships `libkryo-glibc-compat.so`, Kryodeck's own small x86_64 library (source in `android/x64compat/`). It gives these three symbols and the gettext family (returns the English text) and a simple random generator. `BOX64_LD_PRELOAD` preloads it for Play and Test SNOW.
- x64 libraries revision 6.
- Build 122 log note: the X11 server trace (now at the end of the Play log) shows only server start and stop. Wine's `winex11.so` loaded `libX11` and `libXext`, then closed again, and no client connected to 127.0.0.1:6000.

## Add libfontconfig.so.1 and libexpat.so.1
- Frost now carries `libfontconfig.so.1` and `libexpat.so.1` from Ubuntu 24.04 (unmodified), so Wine's `win32u.so` no longer shows `Cannot dlopen("libfontconfig.so.1")`. `libfontconfig` uses the shipped FreeType; `libexpat` is its only other dependency.
- Licenses: fontconfig (permissive, MIT-style HPND) and Expat (MIT). Both are in `THIRD_PARTY_NOTICES.md`.
- x64 libraries revision 5.

## Play log keeps the X11 trace; libbz2.so.1 name
- The Play log now keeps the first 8000 characters and the last 32000 characters. Before, it kept only the last 40000, so the X11 trace at the start was lost when Box64 printed many crash lines (build 120 log).
- When a game exits, the Play log ends with the last 60 lines of the X11 server trace (`--- X11 server trace (last N lines) ---`).
- Box64 no longer prints the repeated `EmulatedBT` lines (`BOX64_SHOWBT` is off); the SIGSEGV details stay.
- Added `libbz2.so.1` (same file as `libbz2.so.1.0`, bzip2 license) to the x64 libraries, because Box64 asks for `libbz2.so.1`. x64 libraries revision 4.

## Update download progress bar
- The update card now shows a progress bar while the update APK downloads. It shows the percent and, when GitHub gives the file size, the downloaded size and total size (for example `45% downloaded (12.1 MB of 27.0 MB)`).
- If GitHub gives no file size, the bar moves without a percent.
- The download now reads the file in chunks, so the bar can update while it runs. A non-200 answer now says `Download failed: HTTP <code>`.

## Garden number changes only for Garden work
- Push builds now raise only the DECKARD number. Garden keeps its number until there is a real Garden change.
- When a Garden change lands, run the workflow by hand and pick `garden` (or `both`). Both APKs are still built and released every run.

## SNOW test shows the X11 trace; deeper Wine log for wined3d
- **Test SNOW** now starts the Frost X11 server before Wine and adds its trace to the test result (`--- X11 server trace ---`: server start, client connect, setup reply, requests). This shows if Wine's X11 driver connects, without starting a game. The server stops when the test ends.
- Play now uses a deeper Wine log to find why `wined3d.dll` fails to initialize before 9 Kings starts: Wine warns and loads, `wined3d`, `dxgi`, `d3d`, `x11drv`, `vulkan`, `seh` and thread lines, plus Box64 failed symbol lookups (`BOX64_DLSYM_ERROR`) and crash backtrace settings. The Play log keeps the last 40000 characters for this test.

## Separate build numbers for DECKARD and Garden
- DECKARD and Garden now have their own build numbers, kept in `kryodeck/builds.json`. DECKARD continues from build 116 (next: 117). Garden starts its own count (next: 1).
- A push build raises both numbers. A manual run of the workflow can pick `both`, `deckard` or `garden` to raise one channel only. Both APKs are still built and released every run.
- The app shows its own channel build number, and the update check compares the number for its own channel in the release notes (`deckard=N` / `garden=N`). The APK's internal version code stays the workflow run number, so Android still accepts each update and one channel over the other.
- The release title and Discord post now show both numbers.

## Crash capture in the Play log
- Kryodeck now saves the next crash to `kryoto/crash.txt` (in the app's files) and shows it at the end of the Play log. The Play log **Copy** button copies the log and the crash together.
- The saved text has the build, time, thread or place, the exception chain and the stack trace. Android still ends the app the normal way after a crash.
- Errors caught in the Frost output reader and in the X11 server threads also go into the same crash file.
- Build 115 Play log note: Wine's error lines now show, and the Frost X11 server started but no `X11: client connected` line came. Wine stopped at `wined3d.dll` failed to initialize, so it did not reach the X11 display yet.

## Frost display: Wine errors and X11 connection in the Play log
- The build 114 Play log shows `libX11.so.6` and `libbsd.so.0` now load with no missing symbols. Wine still exits with code 5, but the quiet Play run hid Wine's own messages.
- The Play log now shows Wine's error messages (`WINEDEBUG=err+fixme+server+process+module`) and short `X11:` lines from the Frost X11 server: server start, client connect, setup reply, first request, and any request that fails.
- This is a temporary test log; it goes back to quiet after the X11 display works.

## Frost display: glibc symbols for X11 libraries
- The build 112 Play log showed Box64 could not load `libX11.so.6` and `libbsd.so.0`: the x86_64 glibc libraries need a few glibc functions that Android's libc does not have (`__fdelt_chk`, `__mbstowcs_chk`, `__explicit_bzero_chk`, `fopencookie`). Without `libX11`, Wine's X11 driver could not start its display connection, so the game exited with code 5.
- Box64 now has Android versions of these four functions in its wrapped libc: `__fdelt_chk` (the `fd_set` bounds check), `__mbstowcs_chk` and `__explicit_bzero_chk` (the fortified forms of `mbstowcs` and `explicit_bzero`), and `fopencookie` (built on Android's `funopen64`). This is in `android/box64/android.patch`; `libbox64.so` is rebuilt from the same Box64 commit (`14bc474`) with NDK r27c.
- `build-box64-android.sh` now uses the full commit hash for `REF`: the short hash failed with `git fetch --depth 1`.
- Next: test on the phone again. The Play log will show if Wine's X11 driver now connects to the app's X11 server, and what the server still has to answer.

## Frost display: small X server
- Frost now has a small X11 server inside the app (`X11Server.kt`, Kryodeck's own code). It listens on `127.0.0.1:6000` (display `:0` over TCP). It answers the core X11 requests Wine's X11 driver (`winex11.drv`) needs to open a display, create and map a window, set properties and draw pixels: connection setup, atoms, properties, windows, GCs, pixmaps, `PutImage`, `CopyArea`, rectangle and line drawing, colors. No extension is offered (no MIT-SHM, RENDER, XKB and so on), and there is no input yet.
- `DISPLAY` is now set to `127.0.0.1:0` in `snowEnv`, so Wine's X11 driver has a display.
- Play starts the server at the container's screen size (1280x720 by default) before Wine starts. It stops when the game exits or when Stop is tapped.
- The Games tab has a new **Display** button next to Play log. It opens a dialog that shows the server's picture (an app view over the server's bitmap) and updates while the game draws.
- Still missing for 9 Kings to show a window: touch and key input, and the test on the phone. This build is not tested on ARM yet.

## X display libraries for Frost
- Frost now carries the x86_64 X11 libraries that Wine's X11 driver (`winex11.so`) loads: `libX11.so.6`, `libXext.so.6`, and the libxcb chain they need (`libxcb.so.1`, `libXau.so.6`, `libXdmcp.so.6`, `libbsd.so.0`, `libmd.so.0`). They are unmodified Ubuntu 24.04 amd64 files, in `x64libs` in the APK and copied to `x64/lib` like the FreeType files.
- Box64 emulates them (`BOX64_EMULATED_LIBS`), so the x86_64 copies load instead of the phone's own libraries.
- `X64_REV` is now 3, so the phone replaces the old `x64/lib` files with the new set on the next start.
- This alone does not open a window yet. The app still needs an X11 server, `DISPLAY` set to its socket, a view that draws the X windows, and touch and key input (see the Roadmap).
- Licenses: libX11, libXext, libxcb, libXau and libXdmcp are MIT/X11-style; libbsd and libmd are BSD-style/ISC, permissive and not GPL, but not on the current four-license list. Details in `THIRD_PARTY_NOTICES.md`.

## Build 109
- Removed `libresolv.so.2` and `libdbus-1.so.3` (and the D-Bus chain: systemd, cap, gcrypt, gpg-error, lz4, lzma, zstd) again. The build 108 Play log showed `libresolv.so.2` needs glibc-private symbols of `libc.so.6`, and `libgpg-error.so.0` needs gettext calls (`bindtextdomain`, `dcgettext`) that Box64's wrapped Android libc does not have. Wine's Unix modules only load D-Bus and the resolver on demand (mountmgr, winebth, dnsapi), so they are not needed to start.
- Frost now ships only FreeType and its dependencies for fonts (`libfreetype.so.6`, `libpng16.so.16`, `libz.so.1`, `libbz2.so.1.0`, `libbrotlidec.so.1`, `libbrotlicommon.so.1`). Wine's `win32u.so` and `dwrite.so` load FreeType, and the build 108 log showed no errors for these files.
- `x64libs` has a version marker (`X64_REV` 2): when the set changes, the phone deletes the old files in `x64/lib` and copies the new set, so the files from build 108 do not stay.
- Licenses now: Zlib and MIT (Brotli) are on the allowed list; FreeType (FTL), libpng and bzip2 are permissive and not GPL, but not on the four-license list. Details in `THIRD_PARTY_NOTICES.md`.

## Build 108
- Frost now carries the x86_64 host libraries the build 106 Play log showed missing: `libfreetype.so.6`, `libdbus-1.so.3` and `libresolv.so.2`, plus the libraries they need (`libpng16.so.16`, `libz.so.1`, `libbz2.so.1.0`, `libbrotlidec.so.1`, `libbrotlicommon.so.1`, `libsystemd.so.0`, `libcap.so.2`, `libgcrypt.so.20`, `libgpg-error.so.0`, `liblz4.so.1`, `liblzma.so.5`, `libzstd.so.1`). They are unmodified Ubuntu 24.04 amd64 files, copied from the APK to `x64/lib` like the glibc files.
- Box64 has native wrappers for some of these names but Android has no such libraries. Frost now sets `BOX64_EMULATED_LIBS` so Box64 uses the x86_64 copies from `x64/lib`. Test SNOW now also copies the x64 libs when they are new.
- Licenses: `libresolv` (LGPL-2.1+), `libsystemd` (LGPL-2.1+), `libgcrypt` (LGPL-2.1+ library), `libgpg-error` (LGPL-2.1+) and `libbrotli` (MIT) are on the allowed list. FreeType (FTL), D-Bus (AFL-2.1), libpng, bzip2, libcap and libzstd (BSD-3), liblz4 (BSD-2) and liblzma are permissive or public domain, but not on the current four-license list; no GPL option is used. Details in `THIRD_PARTY_NOTICES.md` and the to-do below.

## Roadmap
- Late January to early February 2027: the AYN Thor handheld arrives. Do not start Thor work before then (there is no Thor test device yet). When it arrives:
  - Test the Garden build (`kryodeck-Garden.apk`) on the Thor and add the Thor to the handheld device list.
  - Check its GPU and driver needs, and fork or tune the Kryodeck handheld driver set for it.
  - Pick a Turnip driver route (see the to-do below) and test it on the Thor.
  - Test Frost (Box64 + SNOW) on the Thor, with 9 Kings as the first game.
- Before that date, keep working on Frost for 9 Kings on the Pixel 8a (display, DXVK, Vulkan driver) and on the to-do items below.

### Frost graphics plan (Pixel 8a, in this order)
- Step 1, display (in progress): use Wine's X11 driver (`winex11.drv`) with a small X11 server in the app (own code, Apache-2.0). Done: the x86_64 X11 libraries are in `x64libs`, `X11Server` listens on `127.0.0.1:6000`, `DISPLAY` is set, and the Games tab shows the picture (Display button). Next: touch and key input, then the phone test. Goal: 9 Kings opens a window.
  - Backup for display: Wayland inside the app (`winewayland.drv` plus a compositor). Licence is clean (MIT), but the cost is high (native ARM compositor, xkb and Wayland libraries). Only if X11 blocks Vulkan output.
  - Not an option: `wineandroid.drv`. It needs Wine built as an Android app with JNI, not the glibc Linux Wine that Box64 runs, and it has no Vulkan support (no DXVK).
- Step 2, DXVK and Vulkan (next): ship the DXVK Windows DLLs from the upstream release (zlib, allowed). Try DXVK 1.10.3 first (needs Vulkan 1.1), then 2.x (needs Vulkan 1.3). DXVK goes through Wine's `winevulkan` to `libvulkan.so.1`. Use the phone's own Vulkan driver through Box64's wrapped `libvulkan.so.1` (native ARM driver; not shipped by us, so no licence issue). Add a small Vulkan bridge that turns Wine's X11 surface into an Android surface: Android drivers only offer `VK_KHR_android_surface`, and Wine asks for an X11 surface. Without the bridge DXVK finds the driver but shows no frame.
- Step 3, own Vulkan driver (only if the phone driver is not enough): the Pixel 8a has a Mali-G715 GPU (Google Tensor G3), so Turnip does not run on it. PanVK (Mesa, MIT, allowed) is the Mali driver; it needs a glibc build for our layer or a build from Mesa source. Turnip (Mesa, MIT) is for Adreno, so it is the driver for the Thor (Snapdragon): build it from upstream Mesa with our own script and no GPL patches. The GPL-3.0 Turnip packs stay out (see the to-do below).
- After Frost opens 9 Kings: remove the temporary Details, Play log and debug UI, bring back the Cleaner tab, and test more games.

## To-do (future updates)
- GPU drivers: Kryodeck does not ship a Turnip driver yet. One checked link (Kryo-Deck) was the game launcher itself, not a driver. Turnip driver packages to look at later for Adreno 6xx/7xx (includes Adreno 619 on the Moto G 5G 2024): The412Banner/Banners-Turnip (Standard build), Droid-Deck/Drivers-CI (DD-Turnip weekly builds, Android + Linux), and K11MCH1/DroidDeck-Turnip-Drivers (source fork). Check the license of any driver before bundling it, and test it on real phones only.
- License check (2026-12-20): none of the three can be bundled now under the Kryodeck rule (no GPL code; only MIT/zlib/LGPL-2.1/Apache-2.0 runtime parts).
  - Banners-Turnip: the repo license is GPL-3.0. Its build and patch scripts are GPL-3.0, and every driver, even the Standard A6xx/A7xx one, gets at least the GPL-3.0 `mr46551_vpc_typos.py` patch (the A8xx and AIO drivers get more). The release ZIP has only the .so and meta.json, with no license text. Not allowed.
  - Droid-Deck/Drivers-CI: the repo has no license file, but its README and the driver ZIP `NOTICE` say the drivers are Mesa (MIT) with a GPL-3.0 patch set, "and so are these drivers". The ZIP includes GPL-3.0.txt. Not allowed.
  - K11MCH1/DroidDeck-Turnip-Drivers: a Mesa fork. Its pipeline code, the imported Banner patches and the DroidDeck Linux patches are GPL-3.0. It makes Linux ARM64 zips only, no Android driver releases. Not allowed, and not for Android.
  - Later options: build Turnip ourselves from upstream Mesa (MIT, with a few files under other Mesa licenses to check) with our own build script and no GPL patches; or ask the authors to relicense their patches; or change the rule. Tests on real phones only.
- Rule note (2026-12-20): to run Wine, builds 108/109 add unmodified Ubuntu 24.04 host libraries under FTL (FreeType), libpng and bzip2 (D-Bus and the resolver were dropped in build 109). None is copyleft and no GPL option is used, but these three permissive licenses are not on the allowed list (MIT/zlib/LGPL-2.1/Apache-2.0). Decide later: add them to the list, or find another way for FreeType fonts.

## Build 107
- SNOW now carries the full Wine 11.23 file set from the Kron4ek build: all x86_64 Windows DLLs (wininet, winhttp, secur32, crypt32, bcrypt, d3d9/10/11/12, dxgi, dwrite, vulkan-1 and the rest), all x86_64 Unix libraries (no .a dev files), and share/wine fonts. The earlier bundle only had the console minimum, so 9 Kings stopped at `wininet.dll.InternetOpenW` (wininet.dll was missing).
- The patched files from the old bundle stay: bin/wine, bin/wineserver, ntdll.so (ktmp instead of /tmp) and the trimmed wine.inf.
- WINE_REV is now 3, so the phone unpacks the new bundle on the next Play.

## Build 106
- Temporary: Frost now keeps the last Play log (command, exe, prefix, and the last 12000 characters of Box64/Wine output, plus the exit code). After Play, the Games tab shows a "Play log" button with Copy and Close. It also shows whether the process already exited and with which code.

## Build 105
- Fixed the wrong game size on the Games tab ("245637 MB" for a 240 MB game). `formatBytes` printed the kilobyte value with an MB label for sizes of 100 MB or more, and divided twice for GB. It now prints KB, MB and GB correctly.

## Build 104
- Found the real cause of the 9 Kings unpack error: the file is a .7z that uses 7-Zip's ARM64 branch filter (method ID 0x0A). The stack trace showed SevenZFile's Coders.addDecoder failing, not the zip reader. commons-compress 1.27.1 has no ARM64 filter, so it failed with "Unsupported compression method [10] used in ...".
- Before opening a .7z, Kryodeck now adds the ARM64 filter to commons-compress by reflection, using XZ for Java's ARM64Options (already in the app). An unused filter slot (IA64) is re-pointed to ID 0x0A and its decoder is set to the ARM64 filter.
- The .zip change to commons-compress ZipFile from build 101 stays (it handles zip64 and more methods).

## Build 103
- Settings now shows the installed build at the top: "Kryodeck build N (DECKARD or Garden)".
- Temp: the Downloads Details dialog records the build that failed ("Kryodeck build N"). If the old error card came from build 99, its Details text says 99; if build 101 threw it, it says 101.
- The Downloads list is saved with rememberSaveable, so Android can keep an old card across a process restart or an update relaunch. "Clear finished" removes it.

## Build 102
- Temporary: each failed download in the Downloads panel has a Details button. It opens a dialog with the build number, the time, the full exception chain and the stack trace, plus Copy and Close buttons. The full text points to the exact code line that failed.
- Build 101 was the first with commons-compress ZipFile; the phone still showed the old ZipInputStream error text, so this finds where that text comes from.

## Build 100
- Fixed the install error "Unsupported compression method [10]" on 9 Kings. The download and its check passed; the unpacker failed. Android's streaming ZipInputStream lost its place on this zip (zip64 / data descriptors) and read a wrong method number. Unpacking .zip now uses commons-compress ZipFile, which reads the zip's central directory and handles zip64, data descriptors, stored, deflate, deflate64, bzip2, LZMA and XZ. A truly unsupported method now gives a clear message.

## Build 98
- The ad is handled inside Kryodeck again (now that the download box height bug is fixed). An ad page, pop-up or redirect that leaves kryo.to is closed at once and the kryo.to game page is reloaded fresh; it does not go to the phone's browser.
- The 700 ms unblur timer is back, so an ad overlay cannot leave the page blurred. The download box is not closed by it.
- Back on an ad page goes back to the game page; Back on the game page closes the download box (clicks its unlabeled X button, the first button in the panel); Back with no box cancels the install. The `svh` box-height fix and the page report stay.

## Build 97
- The report proved `SVH90: 0px`: this WebView returns 0 for the `svh` unit, so the download box `max-h-[90svh]` was 0 px tall. The earlier injected style did not win. Now `AD_FIX_JS` sets `max-height: none`, `height: auto`, `overflow: visible` inline (important) on every `.kryo-modal-panel`, and `overflow-y: auto` on `.kryo-modal-backdrop`, every 700 ms. The box gets its full height and the backdrop scrolls.
- Reverted the desktop user agent and overview mode from build 94: with the real cause fixed, they made the view 890x206 and were not needed. The window is back to the phone-width layout.

## Build 96
- The download box (`.kryo-modal-panel`) is no longer a thin line. Its `max-height: 90svh` limit came out as 0 in the WebView, so the panel collapsed to its 2 px border. Injected CSS now gives it `max-height: 86vh; height: auto`, and the backdrop scrolls when the box is tall.
- The page report now shows `SVH90` (the computed height of a 90svh test element) and the modal's computed `maxH`, `h` and `overflow`.

## Build 95
- The page report now reads kryo.to's own dialog (`.kryo-modal-backdrop`, the "Download 9 Kings" box): its text, layout and every button or link inside it. The button list limit is raised from 25 to 60.
- Back now also closes kryo.to's dialog (it was not matched before) and removes its backdrop blur. Overlay lookup now matches `kryo-modal` classes.
- Hint and status text now name kryo.to's download box.

## Build 94
- The download window now lays out kryo.to as the desktop page (desktop browser user agent, wide viewport, overview mode) and fits it to the phone screen. This stops the page and its ad pop-up from being squeezed into a thin phone-width layout.

## Build 93
- Ad links now open in the phone's web browser. The kryo.to game page stays open in the download window, so the Download click and the page state are kept.
- Pop-ups (window.open) and redirects to other sites also go to the browser. The download window never loads another site.
- Ad blocking now only blocks page files (frames, scripts, images) on ad hosts; a main-page link to an ad host goes to the browser.
- Back on the game page still closes an ad overlay or removes its blur; with no ad, Back cancels the install. The page report stays.

## Build 92
- Test change: no automatic action on the download page. The page is left as kryo.to makes it. No automatic reload when the page leaves kryo.to, no automatic unblur timer, and no automatic blur removal on page load.
- An ad page or another site now stays open in the window. Press Back to close it and return to the game page.
- On the game page, Back closes an ad overlay (or removes its blur) and keeps the window open. With no ad, Back cancels the install as before.
- The page report (Report button) stays, so the ad overlay can be read while it is on screen.

## Build 91
- Download window: the page report is now behind a "Report" button at the top. The page keeps its full size, so the page layout is normal. The report copies with "Copy" and closes with "Back to page" (or Back).
- The report now also reads open shadow roots (where many ad scripts put their overlay), the top elements at the screen center, elements added to the page after it loads, and it keeps the last report that had an overlay, so the ad can still be read after it closes.
- The blur and Back scripts now also look inside open shadow roots and <dialog> elements.

## Build 90
- Download window: new page report at the bottom of the window. It shows the address the WebView has loaded, and the page parts that blur the page, sit fixed over it, are dialogs, frames or buttons. It also shows page console errors. The report updates while the page changes. Tap "Copy report" to copy it, or take a screenshot.
- The blur script now remembers the blur it removed, so the page report still shows the original blur values.
- Back behavior is unchanged from build 89.

## Build 89
- Download window Back gesture: if an ad page or another site is showing, Back closes it and goes back to the kryo.to game page. If an ad overlay is open on the game page, Back closes the overlay (or hides its blurring backdrop). Only when the game page is open with no ad does Back cancel the install.
- The ad overlay no longer leaves the page blurred: a small script in the game page removes blur from the overlay and its backdrop while the page is open.

## Build 88
- Download window: the system Back gesture no longer closes the window and cancels the install. Back goes to the earlier page if there is one. With no earlier page, it shows a hint instead: close the ad on the page, or tap Close at the top to cancel.

## Build 87
- Fixed the blurred download page: tapping Download on kryo.to shows an ad overlay inside the page. Blocking the ad's page files left the overlay's blur on screen with no way to close it. The blocker now only blocks a whole ad page (main page on a blocked host); page files load so the overlay works.
- When the window leaves kryo.to for an ad page, it now loads the game page fresh (not Back), so no blur or modal is left behind.
- Settings wording now says it closes ad pages that open in the download window. The switch is still on by default.

## Build 86
- Removed the Cleaner tab for now. The tab bar is back to Stats, Store, Games and Settings. The Cleaner code stays in the project, so it can come back later after a game download works.

## Build 85
- Download window: if the page leaves kryo.to and lands on an ad page (or any other site), the window goes back to the kryo.to game page by itself and shows "Ad closed. Back on the kryo.to game page. Tap Download again."
- Links to other sites in the main page are also sent back to the game page. kryo.to links and the download link still work.
- The hint text in the download window now says that an ad page is closed by itself.

## Build 84
- The download window ad blocker now uses the same big host list as the desktop app's browser (`assets/adblock-hosts.txt`, about 53,000 ad hosts from the lists bundled with uBlock Origin). Before, it only had a short list of 32 hosts, and kryo.to's ad came from a host that was not on it.
- kryo.to, its subdomains, and `challenges.cloudflare.com` are still never blocked. The short list stays as a fallback.
- The ad blocker switch stays on by default.

## Build 83
- The ad blocker in the download window is now **on by default**. It worked in phone testing: the ad stayed away and the download still started.
- Settings text for the switch now says it is on by default, and that you can turn it off if a download stops working. If you already turned the switch off, your choice is kept.

## Build 82
- Added a **Cleaner** tab (the cleanup screen was built but had no tab). It sits between Games and Settings.
- Cleaner history now counts as freed space only the items that were fully deleted. A failed delete no longer adds its size to "freed".
- Cancel now stops a game download at once, even while the app is waiting on the network. Cancel disconnects the active connection.
- The picked tab and the Downloads panel list now survive a rotation or other screen recreation.
- The D-pad and left stick no longer change tabs while a dialog is open (browser check, changelog, Cleaner confirm).
- The tab bar now has 5 tabs: Stats, Store, Games, Cleaner, Settings.

## Build 80
- Code review fixes:
  - Closing the browser-check window no longer leaves Install buttons locked (stuck on Cancel).
  - A game download now keeps running when you swipe to another tab. The Store page also keeps its place and history. All four tabs stay alive.
  - The update button in Settings only shows when there is a newer build.
  - kryo.to links are checked in more places: the link from the browser window must be https on kryo.to with a `/d/` path, GET redirects only go to https and drop sign-in headers on a host change, and Store/URL checks match the host exactly.
  - The download WebView sends a captured link only once, so two installs cannot start on the same file. The session cookie is now HttpOnly, and Sign out clears WebView cookies.
  - App backup is off (`allowBackup=false`), so sign-in tokens are not copied to cloud backup.
  - Installer fixes: unpacking refuses entries that need more space than is free; an empty title/slug falls back to "game"; a leftover hidden old folder is put back before a new swap; a failed restore now says where the old copy is.
  - Account list: a 403 is no longer treated as sign-in expired, and the detail cache is thread-safe.
  - Frost: Play and Stop do their file and process work off the main thread, and two quick Play taps cannot start two games.
  - SNOW unpack now checks every file path stays inside the Wine folder; timeouts kill leftover Wine processes; stale-Wine cleanup only matches this app's SNOW folder.
  - Cleaner: a folder that cannot be read is no longer offered as an "Empty folder".
  - Updater: the APK link must be https from GitHub, and a failed install session is abandoned.
  - Stats GB value fixed; bare IPv6 addresses in Kryoto Desktop pairing get brackets.

## Build 79
- Fixed the download window: the **Close** button moved to the top row, next to the title. The phone's bottom bar could hide it at the bottom of the screen.
- The window now keeps its content away from the phone's top and bottom system bars.

## Build 78
- Added a **Downloads** panel at the top of the Games tab. Each game download shows its own row: title, progress bar while downloading or checking, and the result (installed, waiting for the browser check, failed or cancelled).
- The panel keeps the last 10 downloads. A **Clear finished** button removes finished rows and keeps running ones.
- The small progress line inside the game row was removed, because the progress now shows in the Downloads panel. The Cancel button on the game row stays.

## Build 77
- Added a small built-in ad blocker for the download WebView window. When it is on, page files from a short list of known third-party ad hosts are not loaded, and links that try to go to those ad hosts are blocked.
- kryo.to (and its subdomains) and Cloudflare's check (`challenges.cloudflare.com`) are never blocked, so the check and the download still work.
- Settings now has an **Ad blocker in the download window** switch. It is off by default until it is tested on the phone.

## Build 76
- Fixed the download page closing when you close kryo.to's ad. kryo.to shows one ad on the first click of Download; Back now goes back in the page (from the ad to the game page) instead of closing the download window. Tap Download again after you close the ad.
- The page now says what to do: close the ad with Back, then tap Download again. A page that is not kryo.to says "Press Back to return to the kryo.to game page".
- Ad links that try to open another app (Play Store and similar) are blocked, so the download window stays open.
- Closing the download window with Close now says the install was cancelled, instead of returning with no message.

## Build 75
- Fixed the install error "kryo.to asked for a browser check this app cannot pass". When kryo.to wants Cloudflare's Turnstile check before it makes a download link, Install now opens kryo.to's game page in a WebView with your account cookie. Tap Download on the page; Kryodeck takes the link the page starts, then downloads, checks and unpacks the game as before.
- A failed browser check no longer stops the install with an error. A check that means the sign-in expired still says to sign in again.

## Build 74
- Install now checks the downloaded file against kryo.to's download list before unpacking. It compares the byte size and, when kryo.to lists one, the SHA-256 checksum. A file that does not match is deleted and not unpacked. If the list gives no size and no SHA-256 for the file, Install refuses it and says so.
- Install no longer deletes an existing game folder first. It unpacks the new copy into a hidden folder, then swaps it in. The old folder is put back if the swap fails. A cancelled or broken install leaves the old game as it was.

## Build 73
- Games on your kryo.to account now have an **Install** button. Install asks kryo.to for the game's current release, gets a signed download link for this phone, downloads the file, and unpacks it into the Games folder. The game then shows under "On this phone" and Play starts it through Frost.
- Install shows the download size as it goes, and has a **Cancel** button. A broken or cancelled install is removed and does not show in the Games list.
- Unpacking works for `.zip` and `.7z` files. `.rar` is not supported yet and says so. Games that are only on other hosting sites (not on kryo.to's own file server) must still be downloaded in Kryoto Desktop.
- Install uses the same checks as Kryoto Desktop: the account sign-in, and a proof of work when kryo.to asks for one.
- Added Apache Commons Compress and XZ (Apache-2.0 / public domain) for `.7z`.

## Build 72
- The Play button now starts a Windows game through Frost. Frost unpacks SNOW (Wine) and the x86_64 libraries on the first start (if Test SNOW was not run yet), makes the container prefix, then starts the game's first `.exe` the same way Test SNOW runs: `libbox64.so` runs `wine`, and `wine` runs the exe in the container prefix.
- The Play button no longer waits for the `launch.sh` script, DXVK or the graphics drivers. Those are for Direct3D games and are not built yet. A Windows program that opens a console or window can start now.
- Stop now also ends the leftover Wine processes, because `wineserver` keeps the game process.
- The Games tab now says Windows games can play with Frost.

## Build 71
- Fixed the next SNOW crash. Wine maps each PE file (for example `ntdll.dll`) from the app folder, writes the relocations, then asks for read+execute on the `.text` section. On Android 10+ with targetSdk 29+, SELinux says no to `PROT_EXEC` on a private file mapping that was written to (`execmod`). That `mprotect` fails with `EACCES`, so the pages stay read+write. The first call into `ntdll.dll` then faults at `LdrInitializeThunk`.
- Box64 now handles this in `my_mprotect` (Android patch item 7). When `mprotect` with `PROT_EXEC` fails with `EACCES`, it retries without `PROT_EXEC`. Box64 runs guest code with its own JIT, so the guest pages only need to be readable. Box64 still records the guest protection as read+execute, so the JIT accepts the code.
- From build 70: glibc `struct sigaction` layout fix for Box64 on Android.
- From build 69: Test SNOW with Debug log On runs the wineserver call-skip probe before the normal run.
- From build 66: Settings has "Join Discord" and "Support on Ko-fi" buttons.

## Build 70
- Fixed the `wineserver` crash in `init_first_thread`. Box64 on Android read `struct sigaction` with the Android C library layout, but the glibc x86_64 Wine programs use the glibc layout. Box64 then took the signal mask (0x110016007) as the signal handler address. When a signal came, Box64 jumped to that address and looped on SIGSEGV.
- The bundled Box64 now uses the glibc `struct sigaction` layout on Android and converts the signal mask between glibc (1024 bits) and the Android C library (64 bits). This is in `box64/android.patch`.
- From build 69: Test SNOW with Debug log On runs the wineserver call-skip probe before the normal run.
- From build 66: Settings has "Join Discord" and "Support on Ko-fi" buttons.

## Build 69
- Test SNOW with Debug log On now also runs a wineserver probe before the normal run. It copies the extracted `wineserver`, then patches it to skip one call at a time in `init_first_thread`: `sched_getaffinity`, `sched_setaffinity`, or `set_thread_base_priority`. It runs the SNOW test with each patched server and prints if that variant still crashes. The clean `wineserver` is restored and used for the normal test run. The probe only runs with Debug log On.

## Build 67
- Box64 updated from v0.4.5-2 to upstream main commit 14bc474 (18 Dec 2026). It brings the ARM64 code-cache fixes made since v0.4.5-2, including REP STOS, flag recovery on signals, and x87/SSE fixes.
- Test SNOW with Debug log On runs with Box64's normal code cache again, and turns on Box64 crash details (BOX64_SHOWBT, BOX64_SHOWSEGV) so a crash prints where it happened.
- From build 66: Settings now has "Join Discord" and "Support on Ko-fi" buttons.

## Build 66
- Test SNOW with Debug log On now runs Box64 in interpreter mode (slower). This tests if a Box64 code-cache bug crashes `wineserver`.

## Build 65
- Removed the temporary SNOW debug probes (process scan, prefix and ktmp listing, foreground `wineserver`). The `Debug log: On/Off` switch stays.

## Build 64
- Test SNOW with Debug log On now starts `wineserver` in the foreground. The result shows if it stays alive or its exit code, and the end of its log.

## Build 63
- Test SNOW with Debug log On now shows more: run time, whether Wine made a prefix, what is in the prefix and ktmp folders, and any Wine process still running. Wine logging is wider too.

## Build 62
- Phone build codename fixed from DECKERD to DECKARD. The build flavour and DRIVER_ID are now `deckard`.
- README now has the graphics driver design plan and the two name Easter eggs.

## Build 61
- In-app update now shows a small "What's new" pop-up with the changelog before installing. The pop-up text can be selected and copied.
- GitHub release notes include this changelog.

## Build 59
- SNOW test output tidied. The default quiet path shows only the result and the last Wine error lines.

## Build 58
- New `Debug log: On/Off` switch under Test SNOW. Off by default: Wine and Box64 logs are off and the output is short. On: full verbose logs.

## Build 57
- Test SNOW stops old `wine` / `wineserver` processes from earlier runs before it starts.
- Test SNOW shows Wine server, process and module steps when Debug log is On.

## Build 56
- Test output (Box64, glibc, SNOW) can be selected and copied with a long press.

## Build 55
- Fixed Test SNOW dropping output after 20,000 characters. It now checks the whole output for the OK line.

## Build 54
- Test SNOW shows Wine error messages and the Box64 log when it fails.

## Build 53
- Box64 upgraded to v0.4.5-2 (includes 16 KB page size handling).
- Test SNOW shows the phone page size.

## Build 52
- DECKARD lists phones only. Garden lists handhelds only.
- Device detection and saved device choices stay inside the same build.

## Build 51
- Box64 now gives Wine the glibc libc functions that Android's bionic libc lacks (`__errno_location`, `__assert_fail`, ctype tables, resolver symbols).

## Build 50
- SNOW trimmed Wine zip (about 17 MB) and fixed `wine.inf` so `wineboot` does not hang.
- Test SNOW uses the phone C library wrapped by Box64.
