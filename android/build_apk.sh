#!/usr/bin/env bash
set -euo pipefail

PROJ="$(cd "$(dirname "$0")" PROJ="/home/vscode/farsi_translator_android"PROJ="/home/vscode/farsi_translator_android" pwd)"
ANDROID_JAR="/usr/lib/android-sdk/platforms/android-23/android.jar"
BT="/usr/lib/android-sdk/build-tools/debian"
BUILD="$PROJ/build"
OUT_APK="$PROJ/TarjomanFarsi.apk"

rm -rf "$BUILD"
mkdir -p "$BUILD/res_flat" "$BUILD/gen" "$BUILD/classes"

echo "[1/6] Compiling resources with aapt2..."
"$BT/aapt2" compile --dir "$PROJ/res" -o "$BUILD/res_flat/resources.zip"

echo "[2/6] Linking resources & assets..."
"$BT/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$PROJ/AndroidManifest.xml" \
  -A "$PROJ/assets" \
  --java "$BUILD/gen" \
  -o "$BUILD/base.apk" \
  "$BUILD/res_flat/resources.zip"

echo "[3/6] Compiling Java source (Java 8 bytecode)..."
javac -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$ANDROID_JAR" \
  -d "$BUILD/classes" \
  "$BUILD/gen/com/tarjoman/farsi/R.java" \
  "$PROJ/src/com/tarjoman/farsi/"*.java

echo "[4/6] Converting .class to classes.dex with dx..."
"$BT/dx" --dex --output="$BUILD/classes.dex" "$BUILD/classes"

echo "[5/6] Injecting classes.dex & running zipalign..."
python3 -c "
import zipfile
with zipfile.ZipFile('$BUILD/base.apk', 'a', zipfile.ZIP_DEFLATED) as zf:
    zf.write('$BUILD/classes.dex', 'classes.dex')
"
"$BT/zipalign" -p -f 4 "$BUILD/base.apk" "$BUILD/aligned.apk"

echo "[6/6] Signing APK (v1+v2+v3) with apksigner..."
KEYSTORE="$PROJ/release.keystore"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass tarjoman123 \
    -keypass tarjoman123 \
    -alias tarjoman \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Tarjoman Farsi, OU=Mobile, O=Tarjoman, L=Baghdad, C=IQ"
fi

"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:tarjoman123 \
  --key-pass pass:tarjoman123 \
  --ks-key-alias tarjoman \
  --out "$OUT_APK" \
  "$BUILD/aligned.apk"

echo "Verifying APK signature & badging..."
"$BT/apksigner" verify --verbose "$OUT_APK"
"$BT/aapt" dump badging "$OUT_APK" | head -n 12
ls -lh "$OUT_APK"
