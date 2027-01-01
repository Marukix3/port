#!/bin/sh
# Baut die kleine App, die sich in Androids Ordnerauswahl so zeigt wie GameHub Lite. Aufruf: bauen.sh ziel.apk
set -e
ziel=$(realpath -m "$1"); cd "$(dirname "$0")"; jar=$(realpath ../../../teile/android.jar); t=$(mktemp -d)
javac -nowarn -Xlint:-options -encoding UTF-8 -source 8 -target 8 -bootclasspath "$jar" -d "$t/k" Freigabe.java
dalvik-exchange --dex --min-sdk-version=26 --output="$t/classes.dex" "$t/k"
aapt package -f -M AndroidManifest.xml -I "$jar" -F "$t/a.apk"
(cd "$t" && aapt add a.apk classes.dex > /dev/null)
keytool -genkeypair -keystore "$t/k.jks" -storepass probe1 -alias a -dname CN=Probe -keyalg RSA -validity 10000 2> /dev/null
apksigner sign --ks "$t/k.jks" --ks-pass pass:probe1 --out "$ziel" "$t/a.apk"
rm -r "$t"
