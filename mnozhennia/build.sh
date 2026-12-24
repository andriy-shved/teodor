#!/usr/bin/env bash
# Збирає APK без Gradle. Потрібні JDK і Android SDK (build-tools + platform).
# BT=<build-tools> JAR=<android.jar> KEYSTORE=<ключ> KSPASS=<пароль> bash build.sh
set -euo pipefail
cd "$(dirname "$0")"
: "${BT:?}" "${JAR:?}" "${KEYSTORE:?}" "${KSPASS:?}"
out=build; rm -rf "$out"; mkdir -p "$out/gen" "$out/classes" "$out/dex"
"$BT/aapt2" compile --dir res -o "$out/res.zip"
"$BT/aapt2" link -o "$out/base.apk" -I "$JAR" --manifest AndroidManifest.xml -A assets \
  --java "$out/gen" --min-sdk-version 24 --target-sdk-version 34 --version-code 2 --version-name 1.1 "$out/res.zip"
javac -encoding utf-8 --release 11 -cp "$JAR" -d "$out/classes" java/ua/shved/mnozhennia/*.java "$out"/gen/ua/shved/mnozhennia/R.java
"$BT/d8" --min-api 24 --lib "$JAR" --output "$out/dex" $(find "$out/classes" -name '*.class')
(cd "$out/dex" && zip -q ../base.apk classes.dex)
"$BT/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$KSPASS" --out "$out/mnozhennia.apk" "$out/aligned.apk"
"$BT/apksigner" verify "$out/mnozhennia.apk"
echo "$out/mnozhennia.apk"
