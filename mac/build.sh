#!/bin/bash
# ./build.sh [install|test]   test: a build that runs TEMPO_STEPS and quits (tests/run.sh)
set -eo pipefail
cd "$(dirname "$0")"
kind="${1:-}"
app=.build/Tempo.app
flags=(-O)
if [[ "$kind" == test ]]; then app=.build/test/Tempo.app; flags=(-D TESTING); fi
rm -rf "$app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"
cp Info.plist "$app/Contents/"
cp -R ui "$app/Contents/Resources/"
if [[ ! -f .build/Tempo.icns || icon.svg -nt .build/Tempo.icns ]]; then
    swift icon.swift icon.svg .build/Tempo.iconset
    iconutil -c icns .build/Tempo.iconset -o .build/Tempo.icns
fi
cp .build/Tempo.icns "$app/Contents/Resources/"
if [[ "$kind" == test ]]; then
    plutil -replace CFBundleIdentifier -string org.tbend.tempo.mac.tests "$app/Contents/Info.plist"
fi
swiftc -swift-version 5 -target "$(uname -m)-apple-macos14.0" "${flags[@]}" Phone.swift main.swift -o "$app/Contents/MacOS/Tempo"
codesign --force --sign - "$app"
if [[ "$kind" == install ]]; then
    mkdir -p "$HOME/Applications"
    rm -rf "$HOME/Applications/Tempo.app"
    ditto "$app" "$HOME/Applications/Tempo.app"
    codesign --verify --strict "$HOME/Applications/Tempo.app"
    echo "Installed ~/Applications/Tempo.app"
fi
