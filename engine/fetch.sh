#!/usr/bin/env bash
# Everything the engine build needs that is not in this repository: OrcaSlicer 2.5.5's source, CMake, the libraries.
set -e; cd "$(dirname "$0")"
[[ -d orca ]] || git clone -q --depth 1 --branch v2.5.5 https://github.com/OrcaSlicer/OrcaSlicer.git orca
[[ -d venv ]] || { python3 -m venv venv; venv/bin/pip install -q cmake==4.5.2 aiohttp pillow; }
./deps.sh fetch
for abi in "${@:-arm64-v8a}"; do ./deps.sh "$abi"; done
