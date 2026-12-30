#!/bin/sh
# Fingerpoint - build without Gradle.
#
#   ./build.sh /path/to/android-sdk [/path/to/kotlinc]
#
# Needs: android build-tools 35, platform android-35, a JDK, kotlinc 2.x on PATH
# (or passed as the second argument), and network access to Maven Central.
#
# The Cactus runtime is NOT bundled in this repository. It is fetched from Maven Central
# here, at build time, as an ordinary dependency. See LICENSE-NOTES.md.
set -e
SDK=${1:?usage: ./build.sh /path/to/android-sdk [kotlinc]}
KOTLINC=${2:-kotlinc}
BT=$SDK/build-tools/35.0.0
AJ=$SDK/platforms/android-35/android.jar
CACTUS_VER=1.4.1-beta
COROUTINES_VER=1.10.1
M=https://repo1.maven.org/maven2

rm -rf build deps/cactus lib
mkdir -p build/compiled build/gen build/kt build/classes build/dex deps/cactus lib/arm64-v8a

# --- dependencies -------------------------------------------------------------
[ -f deps/cactus.aar ] || curl -sSL -o deps/cactus.aar \
  "$M/com/cactuscompute/cactus-android/$CACTUS_VER/cactus-android-$CACTUS_VER.aar"
[ -f deps/coroutines.jar ] || curl -sSL -o deps/coroutines.jar \
  "$M/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/$COROUTINES_VER/kotlinx-coroutines-core-jvm-$COROUTINES_VER.jar"
unzip -o -q deps/cactus.aar -d deps/cactus
cp deps/cactus/jni/arm64-v8a/*.so lib/arm64-v8a/
KOTLIN_STDLIB=$(dirname "$(readlink -f "$(command -v "$KOTLINC")")")/../lib/kotlin-stdlib.jar
CP="$AJ:deps/cactus/classes.jar:deps/coroutines.jar:$KOTLIN_STDLIB"

# --- resources ---------------------------------------------------------------
$BT/aapt2 compile --dir res -o build/compiled/res.zip
$BT/aapt2 link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml \
  --java build/gen --min-sdk-version 30 --target-sdk-version 35 build/compiled/res.zip

# --- code: Kotlin first (Java sources are given for resolution only), then Java ---
"$KOTLINC" -classpath "$CP" -jvm-target 11 -nowarn -d build/kt \
  $(find src -name '*.kt') $(find src -name '*.java')
javac -source 11 -target 11 -nowarn -classpath "$CP:build/kt" -d build/classes \
  $(find src -name '*.java') $(find build/gen -name 'R.java')

# --- dex ---------------------------------------------------------------------
$BT/d8 --lib "$AJ" --min-api 30 --output build/dex \
  $(find build/kt build/classes -name '*.class') \
  deps/cactus/classes.jar deps/coroutines.jar "$KOTLIN_STDLIB"

# --- package -----------------------------------------------------------------
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
zip -q -r -9 build/unsigned.apk lib
$BT/zipalign -f -p 4 build/unsigned.apk build/aligned.apk
[ -f fp.keystore ] || keytool -genkeypair -keystore fp.keystore -alias fp -keyalg RSA \
  -keysize 2048 -validity 10000 -storepass android -keypass android -dname "CN=Fingerpoint"
$BT/apksigner sign --ks fp.keystore --ks-pass pass:android --key-pass pass:android \
  --min-sdk-version 30 --out build/fingerpoint.apk build/aligned.apk
echo "built build/fingerpoint.apk"
