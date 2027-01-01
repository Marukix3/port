#!/bin/sh
# Lädt die Bauteile in den Ordner teile/ und prüft ihre Prüfsummen: GameNative, die Android-Schnittstelle (nur zum Übersetzen) und dex2jar.
set -e
cd "$(dirname "$0")/.."
mkdir -p teile
hole() { # Datei, SHA-256, Adresse
  echo "$2  teile/$1" | sha256sum -c --status 2>/dev/null || curl -fsSL --retry 5 --retry-all-errors -o "teile/$1" "$3"
  echo "$2  teile/$1" | sha256sum -c
}
hole gamenative.apk "$(sed -n "s/^LAUFZEIT = '\([0-9a-f]*\)'.*/\1/p" werkzeuge/bauen.py)" https://github.com/utkarshdalal/GameNative/releases/download/v1.4.3/gamenative-v1.4.3.apk
hole android.jar 4fade8d5e04130bd8ccd74d5fec6c86b01ad75c3ee877ccc5d660255c4c78646 https://raw.githubusercontent.com/Sable/android-platforms/1e98db1a199e8f7f85541af26bfc27019501b132/android-33/android.jar
hole dex2jar.zip ee7c45eb3c1d2474a6145d8d447e651a736a22d9664b6d3d3be5a5a817dda23a https://github.com/pxb1988/dex2jar/releases/download/v2.4/dex-tools-v2.4.zip
[ -f teile/gamenative.jar ] || python3 werkzeuge/klassen.py
