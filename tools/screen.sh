#!/usr/bin/env bash
# Puts the current Tabaqa Screen (https://github.com/Saleh123990/tabaqa-screen, GPL-3.0) into the app, to be sent to printers.
set -e; cd "$(dirname "$0")/.."; S=${1:-../tabaa-screen}; python3 "$S/tools/bundle.py"; mkdir -p app/src/main/assets/screen; cp "$S/out/tabaqa-screen.tar" app/src/main/assets/screen/bundle; cp "$S/boot/setup.sh" app/src/main/assets/screen/setup.sh; sed -n 's/^#define VERSION "\(.*\)"/\1/p' "$S/src/ui.c" > app/src/main/assets/screen/VERSION
