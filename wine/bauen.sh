#!/bin/sh
# Baut die ntdll.dll der App: Wine in der Fassung von GameNative mit den Patches aus diesem Ordner.
# Ohne diese Patches kommt bis auf den Zeitstempel genau die Datei heraus, die in GameNatives Paket liegt.
set -e
hier=$(cd "$(dirname "$0")" && pwd)
ort=${1:-$hier/../teile/wine}
mkdir -p "$ort" && cd "$ort"

m=llvm-mingw-20250920-ucrt-ubuntu-22.04-$(uname -m)
[ -d "$m" ] || curl -fsSL "https://github.com/bylaws/llvm-mingw/releases/download/20250920/$m.tar.xz" | tar -xJ
export PATH="$PWD/$m/bin:$PATH" CROSSCFLAGS="-g0 -O2"

if [ ! -d src ]; then
  git -c advice.detachedHead=false clone -q --branch proton-11.0-3-20261229 --depth 1 https://github.com/GameNative/proton-wine.git src
  cd src
  git config user.name port; git config user.email port@localhost
  ./autogen.sh > /dev/null 2>&1
  git apply android/patches/tools/tools_winebuild_arm64ec_x86_64_asm.patch android/patches/tools/tools_winebuild_spec32_c_import_thunks.patch
  sed -n '/PATCHES=(/,/^    )/s/^ *"\(.*\.patch\)"$/\1/p' build-scripts/build-step-arm64ec.sh | while read -r p; do git apply "android/patches/$p"; done
  git add -A && git commit -qm "Stand von GameNative"
  git am -q "$hier"/00*.patch
  cd ..
fi

cd src
[ -f Makefile ] || ./configure --enable-archs=arm64ec,aarch64,i386 --enable-win64 --with-mingw=clang --disable-tests --disable-win16 --without-x --without-freetype > configure.txt 2>&1
make -j"$(nproc)" dlls/ntdll/aarch64-windows/ntdll.dll > make.txt 2>&1
cp dlls/ntdll/aarch64-windows/ntdll.dll ../ntdll.dll
cd ..
llvm-strip --strip-all ntdll.dll
# der Zeitstempel des Originals, damit der Bau jedes Mal dieselbe Datei ergibt
python3 - <<'P'
import struct
b = bytearray(open('ntdll.dll', 'rb').read())
t = struct.unpack_from('<I', b, struct.unpack_from('<I', b, 0x3c)[0] + 8)[0]
b = b.replace(struct.pack('<I', t), struct.pack('<I', 0x6b344244))
open('ntdll.dll', 'wb').write(b)
P
cp ntdll.dll "$hier/../app/assets/duo/ntdll.dll"
ls -la "$hier/../app/assets/duo/ntdll.dll"
