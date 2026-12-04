#!/bin/bash
# Baut SicherWerk ohne Gradle. Aufruf: ./build.sh <versionName> <versionCode>
set -e
VN=${1:?versionName}; VC=${2:?versionCode}
BT=/home/claude/android/build-tools/36.1.0
JAR=/home/claude/android/platforms/android-37.0/android.jar
cd "$(dirname "$0")"
rm -rf build/out && mkdir -p build/out/{res,gen,cls,dex}
sed -i "s/android:versionCode=\"[0-9]*\"/android:versionCode=\"$VC\"/; s/android:versionName=\"[^\"]*\"/android:versionName=\"$VN\"/" AndroidManifest.xml
$BT/aapt2 compile --dir res -o build/out/res.zip
$BT/aapt2 link -o build/out/base.apk -I $JAR --manifest AndroidManifest.xml build/out/res.zip \
  -A assets --java build/out/gen --min-sdk-version 26 --target-sdk-version 37 --version-code $VC --version-name $VN --no-version-vectors
javac --release 17 -XDstringConcat=inline -Xlint:-options -cp $JAR -d build/out/cls $(find src build/out/gen -name '*.java') 2>&1 | grep -v "Picked up" || true
ls build/out/cls/de/hitzler/sicherwerk/MainActivity.class >/dev/null
$BT/d8 --release --min-api 26 --lib $JAR --output build/out/dex $(find build/out/cls -name '*.class')
cp build/out/base.apk build/out/unsigned.apk
(cd build/out/dex && zip -q -u ../unsigned.apk classes.dex)
$BT/zipalign -f -p 4 build/out/unsigned.apk build/out/aligned.apk
KS=/home/claude/keys/sicherwerk.jks
mkdir -p /home/claude/keys
[ -f $KS ] || keytool -genkeypair -keystore $KS -storepass sicherwerk-ks -keypass sicherwerk-ks -alias sicherwerk -keyalg RSA -keysize 3072 -validity 36500 -dname "CN=SicherWerk, O=Hitzler, C=DE" 2>/dev/null
OUT=build/sicherwerk-$VN-release.apk
$BT/apksigner sign --ks $KS --ks-pass pass:sicherwerk-ks --key-pass pass:sicherwerk-ks --out $OUT build/out/aligned.apk
$BT/apksigner verify $OUT && echo "OK $OUT $(stat -c %s $OUT) bytes sha256=$(sha256sum $OUT | cut -d' ' -f1)"
