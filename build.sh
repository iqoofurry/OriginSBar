#!/usr/bin/env bash
# Build OriginSBar (LSPosed module for OriginOS) into a signed APK.
#
# Requirements: JDK 17+, Android SDK build-tools (aapt2, d8, zipalign, apksigner),
# and android.jar for API 36. Set ANDROID_JAR to point at the platform jar.
#
#   ANDROID_JAR=$HOME/android/sdk/platforms/android-36/android.jar ./build.sh
#
# Signing: set KEYSTORE / KS_ALIAS / KS_PASS / KEY_PASS, or place sbar.keystore
# next to this script. Unsigned artefacts are still produced if signing fails.

set -euo pipefail

cd "$(dirname "$0")"

ANDROID_JAR="${ANDROID_JAR:-}"
if [ -z "$ANDROID_JAR" ] || [ ! -f "$ANDROID_JAR" ]; then
    echo "error: set ANDROID_JAR to the API 36 android.jar" >&2
    exit 1
fi

KEYSTORE="${KEYSTORE:-sbar.keystore}"
KS_ALIAS="${KS_ALIAS:-sbar}"
KS_PASS="${KS_PASS:-sbar123}"
KEY_PASS="${KEY_PASS:-$KS_PASS}"

VERSION="$(grep -o 'android:versionName="[^"]*"' AndroidManifest.xml | cut -d'"' -f2)"
OUT="build"
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/apk" "$OUT/stage/assets" "$OUT/stubs"

# 1. Xposed API stubs: compile classpath only, never packaged (LSPosed refuses
#    APKs that bundle de.robv.android.xposed.*).
find stubs -name '*.java' > "$OUT/stubsrc.txt"
javac -source 8 -target 8 -classpath "$ANDROID_JAR" -d "$OUT/stubs" @"$OUT/stubsrc.txt"

# 2. Module sources.
javac -source 8 -target 8 -classpath "$ANDROID_JAR:$OUT/stubs" \
    -d "$OUT/classes" src/com/sbar/statusbar/*.java

# 3. Dex.
d8 --min-api 33 --lib "$ANDROID_JAR" --output "$OUT/dex" \
    $(find "$OUT/classes" -name '*.class')

# 4. Resources + manifest.
aapt2 compile --dir res -o "$OUT/res.zip"
aapt2 link -o "$OUT/apk/base.apk" -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml -R "$OUT/res.zip" \
    --min-sdk-version 33 --target-sdk-version 36 --auto-add-overlay

# 5. classes.dex + xposed_init into the APK.
cp "$OUT/dex/classes.dex" "$OUT/stage/classes.dex"
cp assets/xposed_init "$OUT/stage/assets/xposed_init"
(cd "$OUT/stage" && jar ufM ../apk/base.apk classes.dex assets/xposed_init)

# 6. Align + sign.
zipalign -f 4 "$OUT/apk/base.apk" "$OUT/aligned.apk"
if [ -f "$KEYSTORE" ]; then
    apksigner sign --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" \
        --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
        --out "$OUT/OriginSBar-v${VERSION}.apk" "$OUT/aligned.apk"
    echo "signed: $OUT/OriginSBar-v${VERSION}.apk"
else
    cp "$OUT/aligned.apk" "$OUT/OriginSBar-v${VERSION}-unsigned.apk"
    echo "warning: keystore not found, unsigned: $OUT/OriginSBar-v${VERSION}-unsigned.apk"
fi

# 7. Sanity check: the Xposed API stubs must stay classpath-only. Only module
#    classes may reach the dex, so LSPosed never sees de.robv.* definitions.
if find "$OUT/classes" -path '*de/robv/*' | grep -q .; then
    echo "error: de.robv.android.xposed classes were compiled into the APK" >&2
    exit 1
fi
echo "ok: no bundled Xposed classes"
