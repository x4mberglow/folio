#!/bin/bash
# Folio build script (no Gradle)
# Requires: JDK 17, Android SDK platform 34 / build-tools 34.0.0
# Set JAVA_HOME and ANDROID_HOME, or edit the defaults below.
set -euo pipefail
export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}
export PATH=$JAVA_HOME/bin:$PATH
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$SDK/build-tools/34.0.0
AJAR=$SDK/platforms/android-34/android.jar
cd "$(dirname "$0")"
rm -rf build && mkdir -p build/classes build/dex build/gen
$BT/aapt2 compile --dir res -o build/res.zip
$BT/aapt2 link -o build/unsigned.apk -I "$AJAR" --manifest AndroidManifest.xml --java build/gen build/res.zip
javac -encoding UTF-8 -source 8 -target 8 -cp "$AJAR" -d build/classes $(find src -name '*.java')
$BT/d8 --lib "$AJAR" --output build/dex $(find build/classes -name '*.class')
python3 - <<'PY'
import zipfile
with zipfile.ZipFile('build/unsigned.apk','a',zipfile.ZIP_DEFLATED) as z:
    z.write('build/dex/classes.dex','classes.dex')
PY
$BT/zipalign -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Folio, O=Personal, C=JP" >/dev/null 2>&1
fi
$BT/apksigner sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android --out Folio.apk build/aligned.apk
echo BUILD_OK Folio.apk
