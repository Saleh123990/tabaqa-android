#!/usr/bin/env bash
# Cross-compile the libraries OrcaSlicer's engine needs, for Android.   deps.sh fetch | deps.sh arm64-v8a | deps.sh x86_64
# Versions and hashes are the ones OrcaSlicer 2.5.5 pins in orca/deps.
set -euo pipefail
cd "$(dirname "$0")"; E=$PWD; NDK=${NDK:-$HOME/Android/Sdk/ndk/30.0.16248370}; API=28; J=${J:-8}
export PATH=$E/venv/bin:$PATH
G=https://github.com
LIST="boost.tar.gz 4d27e9efed0f6f152dc28db6430b9d3dfb40c0345da7342eaa5a987dde57bd95 $G/boostorg/boost/releases/download/boost-1.84.0/boost-1.84.0.tar.gz
cgal.zip eebd737d9b7f0199647ba5c1f9f6c7a3d0651aacef9c2fd4dedc52da6c25edbe $G/CGAL/cgal/releases/download/v6.2.1/CGAL-6.2.1.zip
gmp.tar.xz a3c2b80201b89e68616f4ad30bc66aee4927c3ce50e33929ca819d5c43538898 $G/SoftFever/OrcaSlicer_deps/releases/download/gmp-6.3.0/gmp-6.3.0.tar.xz
mpfr.tar.bz2 9ad62c7dc910303cd384ff8f1f4767a655124980bb6d8650fe62c815a231bb7b https://www.mpfr.org/mpfr-4.2.2/mpfr-4.2.2.tar.bz2
tbb.zip 83ea786c964a384dd72534f9854b419716f412f9d43c0be88d41874763e7bb47 $G/oneapi-src/oneTBB/archive/refs/tags/v2021.5.0.zip
openssl.tar.gz 2130e8c2fb3b79d1086186f78e59e8bc8d1a6aedf17ab3907f4cb9ae20918c41 $G/openssl/openssl/archive/OpenSSL_1_1_1w.tar.gz
png.zip 6fd97a1e5e2ac55cec0a538a9800a351eb3844086736291844ebd12db72ba433 $G/glennrp/libpng/archive/refs/tags/v1.6.59.zip
jpeg.zip 1b4c2cb6cba1ca5e53b9e85eeeab02154cab4b70894c96e97a9c747a26d19d63 $G/libjpeg-turbo/libjpeg-turbo/archive/refs/tags/3.2.0.zip
expat.tar.gz 5466a341f9c692ef7a958a6881311be597f8e1ce345984cf78414f54793dea4c $G/libexpat/libexpat/releases/download/R_2_10_0/expat-2.10.0.tar.gz
eigen.zip 0dbb1f9e3aaad66f352c03227d8c983f6f0b49e0b07e71a7300f4abcc01aee12 https://gitlab.com/libeigen/eigen/-/archive/5.0.1/eigen-5.0.1.zip
cereal.zip 71642cb54658e98c8f07a0f0d08bf9766f1c3771496936f6014169d3726d9657 $G/USCiLab/cereal/archive/refs/tags/v1.3.0.zip
noise.zip 96ffd6cc47898dd8147aab53d7d1b1911b507d9dbaecd5613ca2649468afd8b6 $G/SoftFever/Orca-deps-libnoise/archive/refs/tags/1.0.zip
nlopt.tar.gz c6dd7a5701fff8ad5ebb45a3dc8e757e61d52658de3918e38bab233e7fd3b4ae $G/stevengj/nlopt/archive/v2.5.0.tar.gz"
mkdir -p dl src
get() { # name hash url: download, check the hash, unpack into its own folder
    local f=dl/$1 d=src/${1%%.*}
    [[ -f $f ]] && echo "$2  $f" | sha256sum -c --quiet 2>/dev/null || curl -fsSL --retry 3 --max-time 500 -o "$f" "$3"
    echo "$2  $f" | sha256sum -c --quiet || { echo "BAD HASH $1"; return 1; }
    [[ -d $d ]] && return
    mkdir "$d.tmp"; case $f in *.zip) unzip -q "$f" -d "$d.tmp";; *) tar xf "$f" -C "$d.tmp";; esac
    mv "$d.tmp"/* "$d"; rmdir "$d.tmp"; echo "ok $1"
}
if [[ $1 == fetch ]]; then
    p=(); while read -r n h u; do get "$n" "$h" "$u" & p+=($!); done <<<"$LIST"; for i in "${p[@]}"; do wait "$i"; done
    git -C orca/deps/GMP show HEAD:./0001-GMP_GCC15.patch | (cd src/gmp && patch -p1 -N -s) || true
    cmake -DSOURCE_DIR=$E/src/boost -P orca/deps/Boost/fix_locale_source_group.cmake
    grep -rl -- '-Werror' src/tbb/CMakeLists.txt src/tbb/cmake | xargs -r sed -i 's/-Werror\b/-WerrorX/' # it cut NDK'\''s -Werror=format-security in half
    exit
fi
ABI=$1; P=$E/out/$ABI; B=$E/build/deps-$ABI; mkdir -p "$P" "$B"
case $ABI in arm64-v8a) T=aarch64-linux-android; SSL=linux-aarch64;; x86_64) T=x86_64-linux-android; SSL=linux-x86_64;; esac
TB=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
cm() { # name, then cmake options
    local n=$1; shift; [[ -f $B/$n.done ]] && return
    cmake -S "${SRC:-$E/src/$n}" -B "$B/$n" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$ABI" \
        -DANDROID_PLATFORM=$API -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX="$P" -DCMAKE_FIND_ROOT_PATH="$P" \
        -DCMAKE_PREFIX_PATH="$P" -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DBUILD_SHARED_LIBS=OFF -DCMAKE_POLICY_VERSION_MINIMUM=3.10 -DCMAKE_INSTALL_LIBDIR=lib "$@" > "$B/$n.log" 2>&1 &&
    cmake --build "$B/$n" -j "$J" --target install >> "$B/$n.log" 2>&1 && touch "$B/$n.done" && echo "$ABI $n ok" || { echo "$ABI $n FAILED"; grep -m5 -iE 'error' "$B/$n.log"; tail -5 "$B/$n.log"; return 1; }
}
au() { # name, then configure options (autotools, or OpenSSL's own)
    local n=$1; shift; [[ -f $B/$n.done ]] && return; rm -rf "${B:?}/$n"; cp -r "$E/src/$n" "$B/$n"
    ( cd "$B/$n"; export CC="$TB/$T$API-clang" CXX="$TB/$T$API-clang++" AR=$TB/llvm-ar RANLIB=$TB/llvm-ranlib STRIP=$TB/llvm-strip NM=$TB/llvm-nm CC_FOR_BUILD=cc
      if [[ $n == openssl ]]; then ./Configure "$@" && make -j "$J" build_libs && make install_dev
      else CFLAGS="-O2 -fPIC" CXXFLAGS="-O2 -fPIC" ./configure --host=$T --prefix="$P" --disable-shared --enable-static --with-pic "$@" && make -j "$J" && make install; fi
    ) > "$B/$n.log" 2>&1 && touch "$B/$n.done" && echo "$ABI $n ok" || { echo "$ABI $n FAILED"; tail -15 "$B/$n.log"; return 1; }
}
fail=0; pids=()
bg() { "$@" & pids+=($!); }
bg cm boost '-DBOOST_EXCLUDE_LIBRARIES=contract;fiber;numpy;stacktrace;wave;test;python;mpi;cobalt' -DBOOST_LOCALE_ENABLE_ICU=OFF -DBUILD_TESTING=OFF -DBOOST_IOSTREAMS_ENABLE_BZIP2=OFF -DBOOST_IOSTREAMS_ENABLE_ZSTD=OFF -DBOOST_IOSTREAMS_ENABLE_LZMA=OFF
( au gmp --enable-cxx && au mpfr --with-gmp="$P" ) & pids+=($!)
bg cm tbb -DTBB_BUILD_SHARED=OFF -DTBB_TEST=OFF -DTBB_DISABLE_HWLOC_AUTOMATIC_SEARCH=ON -DTBB_ENABLE_IPO=OFF -DTBB_STRICT=OFF
bg au openssl $SSL --prefix="$P" --libdir=lib no-shared no-asm no-async no-engine no-tests no-ui-console -fPIC
bg cm png -DPNG_SHARED=OFF -DPNG_STATIC=ON -DPNG_TESTS=OFF -DPNG_TOOLS=OFF -DPNG_PREFIX=prusaslicer_
bg cm jpeg -DENABLE_SHARED=OFF -DENABLE_STATIC=ON -DWITH_SIMD=OFF
bg cm expat -DEXPAT_SHARED_LIBS=OFF -DEXPAT_BUILD_TOOLS=OFF -DEXPAT_BUILD_EXAMPLES=OFF -DEXPAT_BUILD_TESTS=OFF -DEXPAT_BUILD_DOCS=OFF
bg cm eigen -DEIGEN_BUILD_TESTING=OFF -DEIGEN_BUILD_BLAS=OFF -DEIGEN_BUILD_LAPACK=OFF -DBUILD_TESTING=OFF
bg cm cereal -DJUST_INSTALL_CEREAL=ON
bg cm noise
bg cm nlopt -DNLOPT_PYTHON=OFF -DNLOPT_OCTAVE=OFF -DNLOPT_MATLAB=OFF -DNLOPT_GUILE=OFF -DNLOPT_SWIG=OFF -DNLOPT_TESTS=OFF
for i in "${pids[@]}"; do wait "$i" || fail=1; done
[[ $fail == 0 ]] && cm cgal || fail=1
exit $fail
