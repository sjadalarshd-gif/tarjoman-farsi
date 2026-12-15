#!/usr/bin/env bash
set -euo pipefail

# Portable build script for Tarjoman Farsi APK (Termux / Linux / GitHub Actions)
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
PROJ="$SCRIPT_DIR"
BUILD="$PROJ/build"
OUT_APK="${OUT_APK:-$ROOT_DIR/TarjomanFarsi.apk}"

# 1. Sync shared/ Single Source of Truth -> android/assets/shared/
if [ -f "$ROOT_DIR/shared/sync_shared.py" ]; then
  echo "[0/6] Syncing shared/ core and offline corpus..."
  python3 "$ROOT_DIR/shared/sync_shared.py"
fi

# 2. Auto-detect Android SDK & android.jar
SDK_DIR="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK_DIR" ]; then
  for cand in "$HOME/tools/android-sdk" "$HOME/android-sdk" "/usr/lib/android-sdk" "/opt/android-sdk"; do
    if [ -d "$cand/platforms" ]; then
      SDK_DIR="$cand"
      break
    fi
  done
fi

ANDROID_JAR="${ANDROID_JAR:-}"
if [ -z "$ANDROID_JAR" ] && [ -n "$SDK_DIR" ]; then
  for api in 35 36 34 33 32 31 30 29 28; do
    if [ -f "$SDK_DIR/platforms/android-$api/android.jar" ]; then
      ANDROID_JAR="$SDK_DIR/platforms/android-$api/android.jar"
      break
    fi
  done
fi

if [ -z "$ANDROID_JAR" ] || [ ! -f "$ANDROID_JAR" ]; then
  echo "ERROR: android.jar not found. Set ANDROID_HOME or ANDROID_JAR." >&2
  exit 1
fi

find_tool() {
  local name="$1"
  if command -v "$name" >/dev/null 2>&1; then
    command -v "$name"
    return 0
  fi
  if [ -n "$SDK_DIR" ] && [ -d "$SDK_DIR/build-tools" ]; then
    local latest
    latest="$(ls -1 "$SDK_DIR/build-tools" | sort -V | tail -n 1)"
    if [ -n "$latest" ] && [ -x "$SDK_DIR/build-tools/$latest/$name" ]; then
      echo "$SDK_DIR/build-tools/$latest/$name"
      return 0
    fi
  fi
  return 1
}

AAPT2="$(find_tool aapt2)"
AAPT="$(find_tool aapt || true)"
D8_BIN="$(find_tool d8 || true)"
DX_BIN="$(find_tool dx || true)"
ZIPALIGN="$(find_tool zipalign)"
APKSIGNER="$(find_tool apksigner)"

rm -rf "$BUILD"
mkdir -p "$BUILD/res_flat" "$BUILD/gen" "$BUILD/classes"

echo "[1/6] Compiling resources with aapt2..."
"$AAPT2" compile --dir "$PROJ/res" -o "$BUILD/res_flat/resources.zip"

echo "[2/6] Linking resources & assets..."
"$AAPT2" link \
  -I "$ANDROID_JAR" \
  --manifest "$PROJ/AndroidManifest.xml" \
  -A "$PROJ/assets" \
  --java "$BUILD/gen" \
  -o "$BUILD/base.apk" \
  "$BUILD/res_flat/resources.zip"

echo "[3/6] Compiling Java source (Java 8 bytecode)..."
javac -source 8 -target 8 -encoding UTF-8 \
  -classpath "$ANDROID_JAR" \
  -d "$BUILD/classes" \
  "$BUILD/gen/com/tarjoman/farsi/R.java" \
  "$PROJ/src/com/tarjoman/farsi/"*.java

echo "[4/6] Converting .class to classes.dex..."
if [ -n "$D8_BIN" ]; then
  CLASS_FILES=()
  while IFS= read -r -d '' f; do CLASS_FILES+=("$f"); done < <(find "$BUILD/classes" -name "*.class" -print0)
  "$D8_BIN" --min-api 21 --lib "$ANDROID_JAR" --output "$BUILD" "${CLASS_FILES[@]}"
elif [ -n "$DX_BIN" ]; then
  "$DX_BIN" --dex --output="$BUILD/classes.dex" "$BUILD/classes"
else
  echo "ERROR: Neither d8 nor dx found." >&2
  exit 1
fi

echo "[5/6] Injecting classes.dex & running zipalign..."
python3 -c "
import zipfile
with zipfile.ZipFile('$BUILD/base.apk', 'a', zipfile.ZIP_DEFLATED) as zf:
    zf.write('$BUILD/classes.dex', 'classes.dex')
"
"$ZIPALIGN" -p -f 4 "$BUILD/base.apk" "$BUILD/aligned.apk"

echo "[6/6] Signing APK (v1+v2+v3) with apksigner..."
KEYSTORE="${TARJOMAN_KEYSTORE:-$PROJ/release.keystore}"
KS_PASS="${TARJOMAN_KEYSTORE_PASS:-}"
KEY_PASS="${TARJOMAN_KEY_PASS:-$KS_PASS}"
KEY_ALIAS="${TARJOMAN_KEY_ALIAS:-tarjoman}"

if [ ! -f "$KEYSTORE" ]; then
  if [ -z "$KS_PASS" ]; then
    KS_PASS="$(python3 -c 'import secrets; print(secrets.token_urlsafe(18))')"
    KEY_PASS="$KS_PASS"
    printf '%s' "$KS_PASS" > "$PROJ/.keystore.pass"
    chmod 600 "$PROJ/.keystore.pass"
    echo "Generated local release keystore & saved password to $PROJ/.keystore.pass (gitignored)."
  fi
  keytool -genkeypair -noprompt \
    -keystore "$KEYSTORE" \
    -storepass "$KS_PASS" \
    -keypass "$KEY_PASS" \
    -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Tarjoman Farsi, OU=Mobile, O=Tarjoman, L=Baghdad, C=IQ"
elif [ -z "$KS_PASS" ] && [ -f "$PROJ/.keystore.pass" ]; then
  KS_PASS="$(cat "$PROJ/.keystore.pass")"
  KEY_PASS="$KS_PASS"
fi

if [ -z "$KS_PASS" ]; then
  echo "ERROR: Set TARJOMAN_KEYSTORE_PASS environment variable to sign with existing keystore." >&2
  exit 1
fi

"$APKSIGNER" sign \
  --ks "$KEYSTORE" \
  --ks-pass "pass:$KS_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --ks-key-alias "$KEY_ALIAS" \
  --out "$OUT_APK" \
  "$BUILD/aligned.apk"

echo "Verifying APK signature..."
"$APKSIGNER" verify --verbose "$OUT_APK"
if [ -n "$AAPT" ]; then
  "$AAPT" dump badging "$OUT_APK" | head -n 10
fi
ls -lh "$OUT_APK"
