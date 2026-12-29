# Tabaqa (طبقة)

An Android app that watches a Klipper printer and slices parts for it, in Arabic and English.

- **Monitoring** is written from scratch on Moonraker's open API: camera, progress, heat, adjusting while printing, skipping a part, files, notifications.
- **Slicing** is OrcaSlicer v2.5.5's own engine (`libslic3r`), compiled for Android without changes, with its 979 printer presets and a small phone interface.
- STL, 3MF and OBJ open. STEP, SVG and glTF do not: their libraries are left out.

- **Timelapse**: a camera picture per layer, a video in Movies/Tabaqa at the end. **Widget**: progress and time left. **Favourites**: your settings per filament.
- **Away from home**: `relay/tabaqa-relay.py` on the home computer, published with `tailscale serve --tcp` (7125 Moonraker, 7126 camera). In the app, the printer's "address when away" is that computer's Tailscale name.

- **Tabaqa Screen (beta)**: Settings can put [Tabaqa Screen](https://github.com/Saleh123990/tabaqa-screen) on an Ender-3 V3 KE over SSH, or take it off. `tools/screen.sh` copies its newest build into the app; the work on the printer is done by its `boot/setup.sh`, which refuses other models and busy printers.

## Build

    engine/fetch.sh                      # OrcaSlicer source and libraries, once
    engine/deps.sh arm64-v8a             # libraries for the phone (x86_64 for the emulator)
    ./build.sh                           # out/tabaqa-<version>.apk
    ./build.sh --emu                     # debug APK for the emulator

The release is signed with `~/.android/tabaa.keystore`. Without that key, updates cannot be installed over an older version.

## Test

    tools/emulator.sh start | stop
    tools/fake_printer.py 7125           # a pretend printer; the app finds it at 10.0.2.2
    tools/readonly_relay.py <ip> 7156    # a real printer, reading only: every command is blocked
    tools/engine_test.py                 # same part in the Android engine and in desktop OrcaSlicer

Do not resize the 3D view while it draws (see `View3D.free`): GLSurfaceView can lock up the app for good.

## Licence

AGPL-3.0, because the slicing engine is OrcaSlicer (AGPL-3.0, from Bambu Studio, PrusaSlicer and Slic3r). Whoever receives the app must be able to get this source. The other works inside are listed in `app/src/main/assets/licenses/Libraries.txt` (made by `tools/licences.py`). OpenSSL is left out on purpose: the old licence of its 1.1.1 does not go with the AGPL. Nothing here comes from OctoApp or from other Android slicers.

Independent project, not affiliated with OrcaSlicer, Klipper, Creality or any printer maker; their names only say what the app works with.
