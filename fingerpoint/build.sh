#!/bin/sh
# Usage: ./build.sh /path/to/android-sdk
set -e
SDK=${1:?pass the android sdk path}
BT=$SDK/build-tools/35.0.0
AJ=$SDK/platforms/android-35/android.jar
rm -rf build && mkdir -p build/compiled build/gen build/classes build/dex
$BT/aapt2 compile --dir res -o build/compiled/res.zip
$BT/aapt2 link -o build/base.apk -I $AJ --manifest AndroidManifest.xml \
  --java build/gen --min-sdk-version 30 --target-sdk-version 35 build/compiled/res.zip
find src build/gen -name '*.java' > build/sources.txt
javac -source 11 -target 11 -classpath $AJ -d build/classes @build/sources.txt
$BT/d8 --lib $AJ --min-api 30 --output build/dex $(find build/classes -name '*.class')
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
zip -q -r -9 build/unsigned.apk lib
$BT/zipalign -f -p 4 build/unsigned.apk build/aligned.apk
[ -f fp.keystore ] || keytool -genkeypair -keystore fp.keystore -alias fp -keyalg RSA \
  -keysize 2048 -validity 10000 -storepass android -keypass android -dname "CN=Fingerpoint"
$BT/apksigner sign --ks fp.keystore --ks-pass pass:android --key-pass pass:android \
  --min-sdk-version 30 --out build/fingerpoint.apk build/aligned.apk
echo "built build/fingerpoint.apk"
