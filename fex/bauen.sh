#!/bin/sh
# Baut die Prozessor-Übersetzung der App: FEX mit den Änderungen von GameNative und den Patches aus diesem Ordner.
set -e
hier=$(cd "$(dirname "$0")" && pwd)
ort=${1:-$hier/../teile/fex}
mkdir -p "$ort" && cd "$ort"

m=llvm-mingw-20260922-ucrt-ubuntu-22.04-$(uname -m)
[ -d "$m" ] || curl -fsSL "https://github.com/mstorsjo/llvm-mingw/releases/download/20260922/$m.tar.xz" | tar -xJ
export PATH="$PWD/$m/bin:$PATH"

[ -d gn ] || git clone -q --branch gn-15 https://github.com/GameNative/FEX.git gn
if [ ! -d src ]; then
  git clone -q --branch FEX-2611.1 --depth 1 https://github.com/FEX-Emu/FEX.git src
  cd src
  git config user.name port; git config user.email port@localhost
  ../gn/gamenative/apply.sh ../gn/gamenative
  git am -q "$hier"/00*.patch
  for s in External/vixl Source/Common/cpp-optparse External/fmt External/xxhash External/range-v3 External/unordered_dense External/rpmalloc External/Vulkan-Headers External/drm-headers; do
    git submodule update -q --init --depth 1 -- "$s"
  done
  cd ..
fi

# Die Bezeichnung der Fassung bleibt gleich: Programme können sie abfragen, und für einen Kopierschutz wäre es sonst jedes Mal ein anderer Rechner
for z in arm64ec aarch64; do
  cmake -S src -B "bau-$z" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_TOOLCHAIN_FILE=Data/CMake/toolchain_mingw.cmake -DMINGW_TRIPLE=$z-w64-mingw32 \
    -DENABLE_LTO=False -DENABLE_ASSERTIONS=False -DENABLE_JEMALLOC_GLIBC_ALLOC=False -DBUILD_TESTING=False -DOVERRIDE_VERSION=FEX-2611.1-27-gfd49c6f -DTUNE_ARCH=generic -DTUNE_CPU=none -DRANGES_NATIVE=OFF > /dev/null
  cmake --build "bau-$z"
done

rm -rf paket && mkdir -p paket/system32
cp bau-arm64ec/Bin/libarm64ecfex.dll bau-aarch64/Bin/libwow64fex.dll paket/system32/
tar -C paket --sort=name --mtime='2027-01-01 00:00Z' --owner=0 --group=0 --numeric-owner -cf - system32 | zstd -19 -q -f -o "$hier/../app/assets/duo/fex.tzst"
ls -la "$hier/../app/assets/duo/fex.tzst"
