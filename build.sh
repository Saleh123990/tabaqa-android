#!/usr/bin/env bash
# build.sh        -> out/tabaqa-<version>.apk for the phone, and the .aab that Google Play wants
# build.sh --emu  -> app/build/outputs/apk/debug/app-debug.apk for the emulator
set -e; cd "$(dirname "$0")"; N=$(ls -d ~/Android/Sdk/ndk/* | tail -1)/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip
lib() { engine/build.sh $1 engine | tail -1; rm -rf app/src/main/jniLibs; mkdir -p app/src/main/jniLibs/$1; $N -o app/src/main/jniLibs/$1/libengine.so engine/build/engine-$1/libengine.so
  python3 -I -c 'import sys; f, h = sys.argv[1:]; d = open(f, "rb").read(); open(f, "wb").write(d.replace(h.encode(), b"/src".ljust(len(h), b"/")))' app/src/main/jniLibs/$1/libengine.so "$PWD"; } # error texts name source files: without this computer's folders
[[ -f app/src/main/assets/presets.zip ]] || tools/presets.py
if [[ $1 == --emu ]]; then lib x86_64; ./gradlew -q -Pemu assembleDebug
else lib arm64-v8a; ./gradlew -q assembleRelease bundleRelease; V=$(sed -n 's/.*versionName = "\(.*\)"/\1/p' app/build.gradle.kts); mkdir -p out; cp app/build/outputs/apk/release/app-release.apk out/tabaqa-$V.apk; cp app/build/outputs/bundle/release/app-release.aab out/tabaqa-$V.aab; ls -lh out/tabaqa-$V.*; fi
