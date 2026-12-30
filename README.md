<p align="center"><img src="store/icon-512.png" width="110" alt=""></p>
<h1 align="center">طبقة · Tabaqa (Beta)</h1>

<p align="center">راقب طابعة Klipper وجهّز مجسماتك للطباعة من جوالك، بالعربية والإنجليزية<br>Watch your Klipper printer and slice parts on your phone, in Arabic and English</p>

<p align="center"><img src="store/monitor.png" width="260" alt=""> <img src="store/slice.png" width="260" alt=""></p>

> [!WARNING]
> **نسخة تجريبية (Beta).** قد تجد فيها أخطاء. راجع الملف الذي تقطّعه قبل الطباعة، ولا تترك الطابعة وحدها وأنت تجرّب التطبيق. الاستخدام على مسؤوليتك وبلا ضمان.
>
> **Beta.** Expect mistakes. Check what you slice before you print it, and do not leave the printer alone while you try the app. At your own risk, without any warranty.

## بالعربية

**التثبيت:** نزّل ملف APK من [صفحة التنزيل](https://github.com/Saleh123990/tabaqa-android/releases) وافتحه على جوالك، ثم اسمح بالتثبيت. يحتاج أندرويد 10 أو أحدث، وطابعة عليها Klipper وMoonraker. وطابعة Ender-3 V3 KE يجهزها التطبيق.

**ما فيه:**
- متابعة الطباعة: الكاميرا والحرارة والتقدم والوقت الباقي، وتنبيه عند الانتهاء، وودجت.
- تقطيع ملفات STL و3MF وOBJ على الجوال نفسه بمحرك OrcaSlicer، وإرسالها للطابعة.
- تصوير متتابع للطباعة، وحفظ إعداداتك المفضلة لكل فتيل.
- المتابعة من خارج البيت عبر Tailscale.
- تجهيز طابعة Ender-3 V3 KE جديدة تلقائيا: يثبت Moonraker، ثم [واجهة طبقة](https://github.com/Saleh123990/tabaqa-screen) على شاشتها، ويغير كلمة سرها إن أردت. من الإعدادات، ثم «تجهيز الطابعة وشاشتها». يجد التطبيق الطابعة وحده أو تكتب عنوان IP.

بلا إعلانات ولا حساب، ولا يجمع بياناتك: [سياسة الخصوصية](store/PRIVACY.md).

## English

**Install:** download the APK from [Releases](https://github.com/Saleh123990/tabaqa-android/releases), open it on your phone and allow the installation. Needs Android 10 or later, and a printer with Klipper and Moonraker. No ads, no account, no data collection: [privacy policy](store/PRIVACY.md).

- **Monitoring** is written from scratch on Moonraker's open API: camera, progress, heat, adjusting while printing, skipping a part, files, notifications.
- **Slicing** is OrcaSlicer v2.5.5's own engine (`libslic3r`), compiled for Android without changes, with its 979 printer presets and a small phone interface.
- STL, 3MF and OBJ open. STEP, SVG and glTF do not: their libraries are left out.

- **Timelapse**: a camera picture per layer, a video in Movies/Tabaqa at the end. **Widget**: progress and time left. **Favourites**: your settings per filament.
- **Away from home**: `relay/tabaqa-relay.py` on the home computer, published with `tailscale serve --tcp` (7125 Moonraker, 7126 camera). In the app, the printer's "address when away" is that computer's Tailscale name.

- **Tabaqa Screen (beta)**: Settings can put [Tabaqa Screen](https://github.com/Saleh123990/tabaqa-screen) on an Ender-3 V3 KE over SSH, or take it off. `tools/screen.sh` copies its newest build into the app; the work on the printer is done by its `boot/setup.sh`, which refuses other models and busy printers. A new printer without Moonraker gets that first: the printer downloads [Moonraker](https://github.com/Arksine/moonraker) as packed by [Creality Helper Script](https://github.com/Guilouz/Creality-Helper-Script) (both GPL-3.0) itself, at a fixed version, checking every file. The page can also change the printer's root password.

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

## من صنعه / Credits

صنع هذا البرنامج صالح (Saleh123990) بالتعاون مع Claude، نموذج الذكاء الاصطناعي من شركة Anthropic. الفكرة والقرارات والتجربة لصالح، والكود كُتب بمساعدة Claude. المشروع مستقل، وليس منتجا من Anthropic ولا معتمدا منها.

Made by Saleh (Saleh123990) together with Claude, Anthropic's AI model. The idea, the decisions and the testing are Saleh's; the code was written with Claude's help. This is an independent project, not a product of Anthropic and not endorsed by it.

## Licence

AGPL-3.0, because the slicing engine is OrcaSlicer (AGPL-3.0, from Bambu Studio, PrusaSlicer and Slic3r). Whoever receives the app must be able to get this source. The other works inside are listed in `app/src/main/assets/licenses/Libraries.txt` (made by `tools/licences.py`). OpenSSL is left out on purpose: the old licence of its 1.1.1 does not go with the AGPL. Nothing here comes from OctoApp or from other Android slicers.

Independent project, not affiliated with OrcaSlicer, Klipper, Creality or any printer maker; their names only say what the app works with.
