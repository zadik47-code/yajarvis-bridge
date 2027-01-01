#!/bin/bash
set -euo pipefail

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/root/Android/Sdk}}"
BT="${BUILD_TOOLS_DIR:-$SDK/build-tools/35.0.0}"
PLATFORM="${ANDROID_PLATFORM_JAR:-$SDK/platforms/android-35/android.jar}"
ROOT="${AMD64_ROOT:-/tmp/amd64root}"

if [ "$(uname -m)" = "x86_64" ]; then
    AAPT2="$BT/aapt2"
    ZIPALIGN="$BT/zipalign"
else
    AAPT2="qemu-x86_64-static -L $ROOT $BT/aapt2"
    ZIPALIGN="qemu-x86_64-static -L $ROOT $BT/zipalign"
fi

rm -rf build
mkdir -p build/gen build/classes build/dex

$AAPT2 compile --dir res -o build/res.zip
$AAPT2 link -o build/base.apk \
    -I "$PLATFORM" \
    --manifest AndroidManifest.xml \
    --java build/gen \
    --min-sdk-version 26 \
    --target-sdk-version 35 \
    --version-code "${VERSION_CODE:-25}" \
    --version-name "${VERSION_NAME:-1.2.20}" \
    build/res.zip

find src build/gen -name '*.java' > build/sources.txt
javac -source 8 -target 8 -encoding UTF-8 -Xlint:-options \
    -classpath "$PLATFORM" -d build/classes @build/sources.txt

"$BT/d8" --min-api 26 --lib "$PLATFORM" --output build/dex \
    $(find build/classes -name '*.class')

python3 - <<'PY'
import shutil, zipfile
shutil.copyfile('build/base.apk', 'build/app-with-dex.apk')
with zipfile.ZipFile('build/app-with-dex.apk', 'a', zipfile.ZIP_DEFLATED) as z:
    z.write('build/dex/classes.dex', 'classes.dex')
PY

$ZIPALIGN -f 4 build/app-with-dex.apk build/app-aligned.apk

if [ ! -f debug.keystore ]; then
    keytool -genkeypair -v -keystore debug.keystore \
        -storepass android -keypass android \
        -alias androiddebugkey \
        -dname 'CN=Android Debug,O=Android,C=US' \
        -keyalg RSA -keysize 2048 -validity 10000 -noprompt \
        >/dev/null
fi

"$BT/apksigner" sign \
    --ks debug.keystore \
    --ks-key-alias androiddebugkey \
    --ks-pass pass:android \
    --key-pass pass:android \
    --out build/JarvisWidget.apk \
    build/app-aligned.apk

"$BT/apksigner" verify --verbose build/JarvisWidget.apk
ls -lh build/JarvisWidget.apk
