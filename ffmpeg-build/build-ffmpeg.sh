#!/bin/bash
#
# Builds the ffmpeg and ffprobe programs that Andpeg bundles.
#
# YOU DON'T NEED TO RUN THIS TO WORK ON THE APP. The finished programs are
# already in app/src/main/jniLibs (phones) and app/src/debug/jniLibs (the
# emulator). This is only here for updating FFmpeg one day, or changing which
# parts of it are included.
#
# Needs Linux (or WSL on Windows) with: the Android NDK, make, pkg-config,
# git, curl, nasm, meson and ninja.
#
#   ANDROID_NDK=/path/to/ndk ./build-ffmpeg.sh            both ABIs
#   ANDROID_NDK=/path/to/ndk ./build-ffmpeg.sh arm64-v8a  just the phone one
#
set -euo pipefail

FFMPEG_VERSION=9.0.3
FFMPEG_SHA256=ca9648b3add91f598ae8fecdddc18d8e58adc210efff22fd14a3ed39664aa7da
DAV1D_VERSION=1.5.5                                      # AV1 decoder
DAV1D_SHA256=76ad07ab121d68407b64a6f50f540c90ca0b066d178bdc9adbea14acf4ce25a9
X264_COMMIT=b35605ace3ddf7c1a5d67a2eb553f034aef41d55     # H.264 encoder ("stable" branch)

API=29                 # same as minSdk in app/build.gradle.kts
JOBS=${JOBS:-$(nproc)}

HERE=$(cd "$(dirname "$0")" && pwd)
APP=$HERE/../app/src
WORK=${WORK:-$HERE/work}
: "${ANDROID_NDK:?Set ANDROID_NDK to your NDK folder}"
TOOLS=$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64/bin

# --- Download the sources -------------------------------------------------
mkdir -p "$WORK/src"
cd "$WORK/src"
fetch() {   # url sha256
    local file=${1##*/}
    [ -f "$file" ] || curl -fL -o "$file" "$1"
    echo "$2  $file" | sha256sum -c -
    tar xf "$file"
}
[ -d "ffmpeg-$FFMPEG_VERSION" ] ||
    fetch "https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VERSION.tar.xz" "$FFMPEG_SHA256"
[ -d "dav1d-$DAV1D_VERSION" ] ||
    fetch "https://code.videolan.org/videolan/dav1d/-/archive/$DAV1D_VERSION/dav1d-$DAV1D_VERSION.tar.gz" "$DAV1D_SHA256"
if [ ! -d x264 ]; then
    git clone -q https://code.videolan.org/videolan/x264.git
    git -C x264 checkout -q "$X264_COMMIT"
fi

build_abi() {
    local abi=$1 arch triple cpu out
    case $abi in
        arm64-v8a) arch=aarch64; triple=aarch64-linux-android; out=$APP/main/jniLibs/$abi ;;
        x86_64)    arch=x86_64;  triple=x86_64-linux-android;  out=$APP/debug/jniLibs/$abi ;;
        *) echo "Unknown ABI $abi"; exit 1 ;;
    esac
    local cc=$TOOLS/$triple$API-clang
    local prefix=$WORK/$abi/install
    # 16 KB pages: newer phones need this.
    local ldflags="-Wl,-z,max-page-size=16384"
    mkdir -p "$prefix" "$out"

    # --- x264 ---
    rm -rf "$WORK/$abi/x264" && mkdir -p "$WORK/$abi/x264" && cd "$WORK/$abi/x264"
    local as=$cc
    [ "$abi" = x86_64 ] && as=nasm
    CC=$cc AS=$as AR=$TOOLS/llvm-ar RANLIB=$TOOLS/llvm-ranlib STRIP=$TOOLS/llvm-strip \
        "$WORK/src/x264/configure" --host=$arch-linux-android --prefix="$prefix" \
        --enable-static --enable-pic --disable-cli --disable-opencl \
        --bit-depth=8 --chroma-format=420 --extra-ldflags="$ldflags"
    make -j"$JOBS" && make install

    # --- dav1d ---
    cat > "$WORK/$abi/cross.txt" <<CROSS
[binaries]
c = '$cc'
ar = '$TOOLS/llvm-ar'
strip = '$TOOLS/llvm-strip'
nasm = 'nasm'
[host_machine]
system = 'android'
cpu_family = '$arch'
cpu = '$arch'
endian = 'little'
CROSS
    rm -rf "$WORK/$abi/dav1d"
    meson setup "$WORK/$abi/dav1d" "$WORK/src/dav1d-$DAV1D_VERSION" \
        --cross-file "$WORK/$abi/cross.txt" --prefix="$prefix" --libdir=lib \
        --default-library=static --buildtype=release \
        -Denable_tools=false -Denable_tests=false
    ninja -C "$WORK/$abi/dav1d" -j"$JOBS" install

    # --- FFmpeg ---
    # It can read nearly anything (all of FFmpeg's own decoders are in), but
    # only knows how to write what Andpeg makes: H.264 + AAC in an MP4.
    rm -rf "$WORK/$abi/ffmpeg" && mkdir -p "$WORK/$abi/ffmpeg" && cd "$WORK/$abi/ffmpeg"
    PKG_CONFIG_LIBDIR=$prefix/lib/pkgconfig \
        "$WORK/src/ffmpeg-$FFMPEG_VERSION/configure" \
        --prefix="$prefix" --target-os=android --arch=$arch --enable-cross-compile \
        --cc="$cc" --ar="$TOOLS/llvm-ar" --ranlib="$TOOLS/llvm-ranlib" \
        --nm="$TOOLS/llvm-nm" --strip="$TOOLS/llvm-strip" \
        --pkg-config=pkg-config --pkg-config-flags=--static \
        --enable-gpl --enable-libx264 --enable-libdav1d \
        --enable-static --disable-shared --enable-pic \
        --extra-ldflags="$ldflags" --extra-ldexeflags="-static" \
        --disable-doc --disable-debug --disable-network --disable-autodetect \
        --enable-zlib --disable-avdevice --disable-hwaccels --disable-ffplay \
        --disable-encoders --enable-encoder=libx264,aac \
        --disable-muxers --enable-muxer=mp4,null \
        --disable-protocols --enable-protocol=file,pipe,fd \
        --disable-filters \
        --enable-filter=scale,setsar,format,fps,transpose,hflip,vflip,null,trim,setpts \
        --enable-filter=aresample,aformat,anull,atrim,asetpts
    make -j"$JOBS" ffmpeg ffprobe

    # Android only installs files named lib*.so, so the programs are dressed
    # up as libraries. They're ordinary command-line programs all the same.
    local p
    for p in ffmpeg ffprobe; do
        "$TOOLS/llvm-strip" -o "$out/lib$p.so" "$p"
    done
    ls -l "$out"
}

if [ $# -eq 0 ]; then set -- arm64-v8a x86_64; fi
for abi in "$@"; do build_abi "$abi"; done
