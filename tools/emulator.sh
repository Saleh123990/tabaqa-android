#!/usr/bin/env bash
# A hidden Android 16 emulator for testing, kept in /tmp.
#   tools/emulator.sh start | name | stop      (PORT=5594 for a second one, so test parts can run side by side)
PORT=${PORT:-5596}; SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"; export ANDROID_AVD_HOME=/tmp/tabaqa-avd-$PORT ANDROID_SDK_ROOT="$SDK"
ADB="$SDK/platform-tools/adb -s emulator-$PORT"
case $1 in
start)
    D=$ANDROID_AVD_HOME/t.avd; mkdir -p "$D"
    printf 'path=%s\ntarget=android-36\n' "$D" > "$ANDROID_AVD_HOME/t.ini"
    cat > "$D/config.ini" <<C
abi.type=x86_64
hw.cpu.arch=x86_64
hw.cpu.ncore=4
hw.ramSize=4096
hw.lcd.width=1080
hw.lcd.height=2316
hw.lcd.density=420
hw.keyboard=no
disk.dataPartition.size=4G
image.sysdir.1=system-images/android-36/google_apis/x86_64/
tag.id=google_apis
C
    setsid "$SDK/emulator/emulator" -avd t -port $PORT -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics -dns-server 1.1.1.1 \
        -gpu swiftshader_indirect > "$ANDROID_AVD_HOME/log" 2>&1 &
    for _ in $(seq 100); do [[ $($ADB shell getprop sys.boot_completed 2>/dev/null) == 1 ]] && { $ADB shell settings put secure immersive_mode_confirmations confirmed; echo booted; exit; }; sleep 1; done
    echo "did not boot"; tail "$ANDROID_AVD_HOME/log"; exit 1 ;;
name) # the emulator cannot look up Tailscale names: tell it this computer's address
    $ADB root >/dev/null; sleep 2; $ADB wait-for-device
    echo "$(tailscale ip -4) $(tailscale status --json | python3 -c 'import json,sys; print(json.load(sys.stdin)["Self"]["DNSName"].rstrip("."))')" > /tmp/hosts-$PORT
    $ADB push /tmp/hosts-$PORT /data/local/tmp/hosts >/dev/null; $ADB shell 'chmod 644 /data/local/tmp/hosts; chcon u:object_r:system_file:s0 /data/local/tmp/hosts; mount -o bind /data/local/tmp/hosts /system/etc/hosts' ;;
stop) $ADB emu kill; sleep 3; rm -rf "/tmp/tabaqa-avd-$PORT" ;;
esac
