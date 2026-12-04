#!/bin/bash
# Build SmoothZoom LSPosed module APK without Gradle (v1.6 = modern libxposed API
# + module.prop/scope.list, which the modern loader actually reads;
# SettingsActivity + SettingsProvider for speed/curve settings;
# EIS 1080p60 hook (wide lens only) with an on/off toggle in settings):
#   javac (libxposed api = compile-only) -> d8 (api as --lib, not dexed) ->
#   aapt2 compile res + aapt2 link (manifest) -> add classes.dex +
#   META-INF/xposed/{java_init.list, module.prop, scope.list} ->
#   zipalign -> apksigner
set -e
cd "$(dirname "$0")"

SDK=~/workspace/camera-apk/tools/sdk/android-sdk
ANDROID_JAR="$SDK/android-34-ext12/android.jar"
BT="$SDK/android-14"
AAPT2="$BT/aapt2"
D8="$BT/d8"
ZIPALIGN="$BT/zipalign"
APKSIGNER="$BT/apksigner"
LIBXPOSED_JAR="$PWD/libxposed/classes.jar"
LIBXPOSED_AAR="$PWD/libxposed/api-102.0.0.aar"

for t in "$ANDROID_JAR" "$AAPT2" "$D8" "$ZIPALIGN" "$APKSIGNER" "$LIBXPOSED_AAR"; do
    [ -e "$t" ] || { echo "MISSING: $t"; exit 1; }
done

# Extract classes.jar from the libxposed AAR if needed (compile-only lib).
if [ ! -f "$LIBXPOSED_JAR" ]; then
    echo "== extract libxposed classes.jar from AAR =="
    (cd libxposed && unzip -o -q api-102.0.0.aar classes.jar)
fi
[ -f "$LIBXPOSED_JAR" ] || { echo "MISSING: $LIBXPOSED_JAR"; exit 1; }

rm -rf out
mkdir -p out/classes out/dex

echo "== javac module (libxposed api compile-only) =="
javac -encoding UTF-8 -source 11 -target 11 -nowarn -cp "$ANDROID_JAR:$LIBXPOSED_JAR" \
    -d out/classes $(find src -name "*.java")

echo "== d8 (libxposed api as library, not dexed) =="
jar cf out/module.jar -C out/classes .
"$D8" --release --min-api 26 --lib "$ANDROID_JAR" --lib "$LIBXPOSED_JAR" \
    --output out/dex out/module.jar

echo "== aapt2 compile res + link =="
"$AAPT2" compile --dir res -o out/compiled-res.zip
"$AAPT2" link -o out/unsigned.apk --manifest AndroidManifest.xml -A assets \
    -I "$ANDROID_JAR" out/compiled-res.zip

echo "== add classes.dex + java_init.list + module.prop + scope.list =="
python3 - "$PWD/out/unsigned.apk" "$PWD/out/dex/classes.dex" \
    "$PWD/META-INF/xposed/java_init.list" \
    "$PWD/META-INF/xposed/module.prop" \
    "$PWD/META-INF/xposed/scope.list" <<'EOF'
import sys, zipfile
apk, dex, initlist, moduleprop, scopelist = sys.argv[1:6]
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
    z.write(initlist, 'META-INF/xposed/java_init.list')
    z.write(moduleprop, 'META-INF/xposed/module.prop')
    z.write(scopelist, 'META-INF/xposed/scope.list')
print("added classes.dex + META-INF/xposed/java_init.list + module.prop + scope.list")
EOF

echo "== keystore =="
if [ ! -f debug.keystore ]; then
    keytool -genkeypair -keystore debug.keystore -storepass android \
        -alias smoothzoom -keypass android -keyalg RSA -keysize 2048 \
        -validity 10000 -dname "CN=SmoothZoom, O=SmoothZoom" -noprompt
fi

echo "== zipalign + sign =="
"$ZIPALIGN" -f 4 out/unsigned.apk out/aligned.apk
"$APKSIGNER" sign --ks debug.keystore --ks-pass pass:android \
    --key-pass pass:android --out SmoothZoom.apk out/aligned.apk

echo "== verify =="
"$APKSIGNER" verify --verbose SmoothZoom.apk
"$ZIPALIGN" -c -v 4 SmoothZoom.apk | tail -1
"$AAPT2" dump badging SmoothZoom.apk
unzip -l SmoothZoom.apk
ls -la SmoothZoom.apk
