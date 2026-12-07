#!/bin/sh
# SKT Takip APK (Gradle'sız). Çıktı: ../skt-takip.apk (GitHub Pages'ten indirilir)
# İmza anahtarı ve şifresi depoda DEĞİL: ~/android/skt-takip.jks + ~/android/skt-takip.pass
# Güncellemeler AYNI anahtarla imzalanmalı, yoksa telefonda üstüne kurulmaz.
set -e
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"; export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_SDK:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/34.0.0"; AJ="$SDK/platforms/android-34/android.jar"
KS="$HOME/android/skt-takip.jks"; PF="$HOME/android/skt-takip.pass"
VC="${VC:-1}"; VN="${VN:-1.0}"
rm -rf build && mkdir -p build/classes build/gen build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$AJ" --manifest AndroidManifest.xml -o build/base.apk --java build/gen build/res.zip \
  --min-sdk-version 26 --target-sdk-version 34 --version-code "$VC" --version-name "$VN"
javac -encoding UTF-8 --release 11 -Xlint:-options -classpath "$AJ" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --release --min-api 26 --lib "$AJ" --output build/dex $(find build/classes -name '*.class')
cp build/base.apk build/unsigned.apk
python3 -c "import zipfile;z=zipfile.ZipFile('build/unsigned.apk','a',zipfile.ZIP_DEFLATED);z.write('build/dex/classes.dex','classes.dex');z.close()"
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
if [ ! -f "$KS" ]; then
  umask 077; head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' > "$PF"; echo >> "$PF"
  keytool -genkeypair -keystore "$KS" -alias skt -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$(cat "$PF")" -keypass "$(cat "$PF")" -dname "CN=SKT Takip" >/dev/null
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass file:"$PF" --out ../skt-takip.apk build/aligned.apk
rm -f ../skt-takip.apk.idsig
"$BT/apksigner" verify ../skt-takip.apk && ls -la ../skt-takip.apk
