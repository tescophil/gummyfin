#!/bin/bash
# Builds and signs dist/gummyfin-<version>.apk
# Debian/Ubuntu: apt install android-sdk-platform-23 aapt apksigner zipalign dalvik-exchange default-jdk-headless
# Signing: keystore/release.jks, with its password in keystore/password.txt (keep both, never commit them)
set -euo pipefail
cd "$(dirname "$0")"
VERSION=1.0.2
CODE=3
JAR=/usr/lib/android-sdk/platforms/android-23/android.jar
rm -rf build && mkdir -p build/gen build/stubs build/classes dist

aapt package -f -m -J build/gen -M AndroidManifest.xml -S res -A assets -I "$JAR" \
  --min-sdk-version 22 --target-sdk-version 34 --version-code $CODE --version-name $VERSION -F build/app.apk

javac -nowarn -source 8 -target 8 -encoding UTF-8 -bootclasspath "$JAR" -d build/stubs $(find stubs -name '*.java')
javac -Xlint:-options -source 8 -target 8 -encoding UTF-8 -bootclasspath "$JAR" -cp build/stubs -d build/classes \
  $(find src build/gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=22 --output=build/classes.dex build/classes
(cd build && aapt add app.apk classes.dex >/dev/null)

OUT=dist/gummyfin-$VERSION.apk
zipalign -f 4 build/app.apk "$OUT"
apksigner sign --ks keystore/release.jks --ks-pass file:keystore/password.txt --min-sdk-version 22 "$OUT"
apksigner verify --min-sdk-version 22 "$OUT"
echo "Built $OUT"
