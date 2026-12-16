#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
setting() { awk -v key="$1" '$1 == key {gsub(/"/,"",$NF);print $NF;exit}' build.gradle; }
export PATH="$SDK/build-tools/$(setting buildToolsVersion):$PATH"
jar="$SDK/platforms/android-$(setting compileSdk)/android.jar"
key=${DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}
version=$(setting versionName)
min=$(setting minSdk)
bash native.sh
out="$PWD/build/Snapdragon-LTE-Lock-$version.apk"
tmp=$(mktemp -d "$PWD/build/apk.XXXXXXXX")
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/classes" "$tmp/generated"
sed "s/<manifest /<manifest package=\"$(setting namespace)\" /" src/main/AndroidManifest.xml >"$tmp/AndroidManifest.xml"
aapt2 compile --no-crunch --dir src/main/res -o "$tmp/res.zip"
aapt2 link -I "$jar" --manifest "$tmp/AndroidManifest.xml" --min-sdk-version "$min" \
  --target-sdk-version "$(setting targetSdk)" --version-code "$(setting versionCode)" \
  --version-name "$version" --java "$tmp/generated" -o "$tmp/base.apk" "$tmp/res.zip"
javac --release 11 -encoding UTF-8 -cp "$jar" -d "$tmp/classes" \
  "$tmp/generated/app/sinyal/R.java" src/main/java/app/sinyal/*.java
d8 --min-api "$min" --lib "$jar" --output "$tmp" "$tmp"/classes/app/sinyal/*.class
cp -R build/helpers "$tmp/lib"
(cd "$tmp"; zip -q base.apk classes.dex lib/*/libcelllock.so)
zipalign -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
if [ ! -f "$key" ]; then
  key="$PWD/build/debug.keystore"
  if [ ! -f "$key" ]; then
    keytool -genkeypair -keystore "$key" -alias androiddebugkey -keyalg RSA -dname 'CN=Android Debug' -validity 10000 -storepass android -keypass android
  fi
fi
apksigner sign --ks "$key" --ks-pass pass:android --v4-signing-enabled false --out "$out" "$tmp/aligned.apk"
echo "$out"
