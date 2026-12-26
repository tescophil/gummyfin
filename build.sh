#!/bin/bash
# Builds and signs dist/gummyfin-<version>.apk and dist/gummyfin-firetv-<version>.apk
# Debian/Ubuntu: apt install android-sdk-platform-23 aapt apksigner zipalign dalvik-exchange default-jdk-headless
# Signing: keystore/release.jks, with its password in keystore/password.txt (keep both, never commit them)
set -euo pipefail
cd "$(dirname "$0")"
VERSION=1.0.7
CODE=8
JAR=/usr/lib/android-sdk/platforms/android-23/android.jar

# build <apk name> <application id> <manifest>
build() {
  rm -rf build/work && mkdir -p build/work/gen build/work/stubs build/work/classes
  local W=build/work OUT=dist/$1-$VERSION.apk

  aapt package -f -m -J $W/gen -M "$3" -S res -A assets -I "$JAR" --rename-manifest-package "$2" \
    --min-sdk-version 22 --target-sdk-version 34 --version-code $CODE --version-name $VERSION -F $W/app.apk

  javac -nowarn -source 8 -target 8 -encoding UTF-8 -bootclasspath "$JAR" -d $W/stubs $(find stubs -name '*.java')
  javac -Xlint:-options -source 8 -target 8 -encoding UTF-8 -bootclasspath "$JAR" -cp $W/stubs -d $W/classes \
    $(find src $W/gen -name '*.java')
  dalvik-exchange --dex --min-sdk-version=22 --output=$W/classes.dex $W/classes
  (cd $W && aapt add app.apk classes.dex >/dev/null)

  zipalign -f 4 $W/app.apk "$OUT"
  apksigner sign --ks keystore/release.jks --ks-pass file:keystore/password.txt --min-sdk-version 22 "$OUT"
  apksigner verify --min-sdk-version 22 "$OUT"
  echo "Built $OUT"
}

mkdir -p build dist
build gummyfin com.tescophil.gummyfin AndroidManifest.xml

# Fire TV ignores android:banner on apps that aren't from the Appstore. Some models show the launch activity's
# icon, so that is the wide banner. Others only read the application icon and force it into a square, squashing
# anything wide, so that must stay square; it has no background because it sits on a plain tile.
sed -e 's|android:icon="@mipmap/ic_launcher"|android:icon="@drawable/tv_icon"|' \
    -e 's|android:name=".MainActivity"|&\n            android:icon="@drawable/banner"|' AndroidManifest.xml > build/AndroidManifest.xml
build gummyfin-firetv com.tescophil.gummyfin.firetv build/AndroidManifest.xml
