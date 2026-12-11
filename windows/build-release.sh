#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
: "${GO_LEGACY:?Indique o executável Go 1.20.14 para Windows 7 e 8}"
VERSION=$(awk -F'"' '/appVersion + = "/ {print $2;exit}' main.go)
OUT="../outputs/$VERSION/windows"
DIST="${DIST:-../outputs/$VERSION/release}"
mkdir -p "$OUT" "$DIST"
go-winres make --arch amd64,386
export GOOS=windows CGO_ENABLED=0
for bits in 32 64; do
  if [[ "$bits" == 32 ]]; then export GOARCH=386; arch=x86; else export GOARCH=amd64; arch=x64; fi
  for mode in Legacy Portatil; do
    if [[ "$mode" == Legacy ]]; then compiler="$GO_LEGACY"; tag=legacy-; else compiler=go; tag=''; fi
    exe="$OUT/LumeMusic-$tag$arch.exe"
    "$compiler" build -p 2 -trimpath -ldflags="-s -w -H=windowsgui" -o "$exe" .
    mkdir -p "$OUT/$mode-$bits"
    cp "$exe" "$OUT/$mode-$bits/LumeMusic.exe"
    cp "bin-$arch/WebView2Loader.dll" "$OUT/$mode-$bits/"
    COPYFILE_DISABLE=1 zip -qj "$DIST/Lume-Music-Windows-${bits}bit-$mode.zip" "$OUT/$mode-$bits/LumeMusic.exe" "$OUT/$mode-$bits/WebView2Loader.dll" assets/lume-music.ico
  done
done
makensis -V2 installer.nsi
cp "$OUT/Instalar-Lume-Music-$VERSION.exe" "$DIST/Lume-Music-Windows-Instalador.exe"
