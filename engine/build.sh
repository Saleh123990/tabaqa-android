#!/usr/bin/env bash
# build.sh arm64-v8a|x86_64 [target]   -> build/engine-<abi>/libengine.so
set -e; cd "$(dirname "$0")"; ABI=$1; NDK=${NDK:-$HOME/Android/Sdk/ndk/30.0.16248370}; B=build/engine-$ABI; export PATH=$PWD/venv/bin:$PATH
[[ -f $B/build.ninja ]] || cmake -S . -B $B -G Ninja -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=$ABI -DANDROID_PLATFORM=28 \
    -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DCMAKE_PREFIX_PATH=$PWD/out/$ABI -DCMAKE_FIND_ROOT_PATH=$PWD/out/$ABI -DOPENSSL_ROOT_DIR=$PWD/out/$ABI -DOPENSSL_USE_STATIC_LIBS=ON
cmake --build $B -j ${J:-12} --target ${2:-engine}
