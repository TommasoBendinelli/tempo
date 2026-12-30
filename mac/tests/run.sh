#!/bin/bash
# tests/run.sh emulator-5588   makes, changes and deletes entries: only on an emulator with Tempo and a local calendar.
set -eo pipefail
cd "$(dirname "$0")/.."
[[ "$1" == emulator-* ]] || { echo "Give an emulator, never the phone." >&2; exit 1; }
node --test tests/core.test.js | grep -E '^(✖|ℹ (pass|fail))'
./build.sh test
data="$(mktemp -d)"
TEMPO_PHONE="$1" TEMPO_DATA="$data" TEMPO_STEPS="${2:-$PWD/tests/phone.json}" .build/test/Tempo.app/Contents/MacOS/Tempo
rm -r "$data"
