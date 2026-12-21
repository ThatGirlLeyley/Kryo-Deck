#!/bin/sh
# Builds Box64 (upstream main, commit 14bc474, 18 Dec 2026; after v0.4.5-2) for Android arm64 and installs it as app/src/main/jniLibs/arm64-v8a/libbox64.so.
# Needs: git, cmake 3.20+, an Android NDK (r27 tested), and network access.
# Usage: NDK=/path/to/android-ndk ./build-box64-android.sh
set -e
NDK="${NDK:?Set NDK to your Android NDK folder (r27c tested)}"
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="${WORK:-/tmp/box64-android-build}"
REF=14bc4749249148a1c83de22016838ef5b3bb5da9
rm -rf "$WORK" && mkdir -p "$WORK" && cd "$WORK"
git init -q src
git -C src remote add origin https://github.com/ptitSeb/box64.git
git -C src fetch -q --depth 1 origin "$REF"
git -C src checkout -q FETCH_HEAD
# Small Android/bionic patches (see box64/android.patch):
#  1. threads.c: bionic has no pthread_*inheritsched / pthread_mutexattr_*protocol, so use the same
#     no-op path upstream uses for Termux, also when ANDROID is set.
#  2. steam.c: bionic has no glob.h; the Steam folder symlink helper is skipped on Android.
#  3. signals.c: Android seccomp kills a process with SIGSYS on blocked syscalls. Catch SIGSYS
#     and return -ENOSYS so guest syscalls Box64 forwards (rseq, close_range, ...) do not crash.
#  4. emu/entrypoint.c: the Android build only provided the bionic-style __libc_init. Also
#     provide my___libc_start_main so glibc-linked x86_64 programs can start with wrapped libc.
#  5. wrappedlibc: bionic lacks glibc's __errno_location, __assert_fail, __ctype_*_loc,
#     __h_errno_location, __res_init and __res_state. Add my_ versions (ctype tables built
#     with bionic's ctype functions) so glibc-built Wine libraries load on Android.
#  6. signals.h / signals.c: the x86_64 glibc Wine binaries use glibc's struct sigaction
#     layout (handler, 128-byte mask, flags, restorer), but Box64's ANDROID branch used the
#     bionic layout (flags first). my_sigaction then read the signal mask (0x110016007 in
#     wineserver) as the handler address, so wineserver looped on SIGSEGV in any signal.
#     Use the glibc layout on Android and convert the mask to bionic's 64-bit sigset_t.
#  7. wrappedlibc my_mprotect: Android 10+ (targetSdk 29+) refuses PROT_EXEC on a private
#     file mapping that was written to (SELinux execmod) and on the brk heap (execheap).
#     Wine maps its PE images from app files, writes relocations, then mprotects .text to
#     RX; that fails with EACCES and the pages stay RW, so the first call into ntdll.dll
#     faults. The dynarec does not execute guest pages, so on EACCES retry the host
#     mprotect without PROT_EXEC and keep the guest protection Box64 records.
#  v0.4.5-2 brought upstream's improved 16 KB page size handling, needed for Wine
#  on phones whose kernel uses 16 KB pages (Pixel 8a). The pinned commit is after
#  v0.4.5-2 and adds the ARM64 code-cache fixes made up to 18 Dec 2026.
# The android-28 target is needed for posix_spawn in bionic (Box64.runTest checks API >= 28).
patch -p1 -d src < "$HERE/android.patch"
mkdir build && cd build
cmake ../src \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static \
  -DANDROID=ON -DARM64=ON -DARM_DYNAREC=ON \
  -DCMAKE_BUILD_TYPE=Release -DNOGIT=1 -DNO_CONF_INSTALL=1 -DNO_LIB_INSTALL=1
make -j"$(nproc)"
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-all box64 -o "$HERE/../app/src/main/jniLibs/arm64-v8a/libbox64.so"
echo "Installed libbox64.so"
