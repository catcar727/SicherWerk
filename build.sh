#!/usr/bin/env bash
# Baut SicherWerk ohne Gradle: ./build.sh play|direkt   Ergebnis in build/
#   play   = unsigniertes AAB für Google Play (signiert wird im Repo Play-Upload), dazu dieselbe Fassung als APK zum Testen
#   direkt = letzte APK über GitHub mit Umzugshinweis, eingefroren bei 1.18 (19)
# Nötig: ANDROID_JAR (platforms/android-37.0/android.jar), BUILD_TOOLS (ab 36.1.0), BUNDLETOOL (bundletool-all 1.18.3, nur play),
#        SICHERWERK_KEYSTORE und KS_PASS (Alias sicherwerk) nur für direkt. Für play ist kein Schlüssel nötig. Nie ins Repo legen.
set -euo pipefail
F=${1:?play oder direkt}; cd "$(dirname "$0")"
: "${ANDROID_JAR:?}" "${BUILD_TOOLS:?}"
BT=$BUILD_TOOLS
case $F in
  # Versionscode bei Google Play: 100000 + Haupt * 1000 + Neben (1.18 = 101018), immer über dem der Direkt-Fassung
  play) VN=$(tr -d '[:space:]' < version.txt); VC=$((100000 + ${VN%%.*} * 1000 + ${VN#*.})) ;;
  direkt) VN=1.18; VC=19 ;;
  *) echo "play oder direkt"; exit 1 ;;
esac
O=build/$F; rm -rf "$O"; mkdir -p "$O"/{gen,cls,dex}
# Ohne Schlüssel bekommt nur das Test-APK einen Wegwerf-Schlüssel. Das AAB bleibt immer unsigniert, signiert wird in Play-Upload.
if [ "$F" = play ] && [ -z "${SICHERWERK_KEYSTORE:-}" ]; then
  SICHERWERK_KEYSTORE=$O/test.jks KS_PASS=nurzumtesten
  keytool -genkeypair -keystore "$SICHERWERK_KEYSTORE" -storepass "$KS_PASS" -alias sicherwerk -keyalg RSA -keysize 2048 -validity 30 -dname "CN=Test" 2> /dev/null
fi
: "${SICHERWERK_KEYSTORE:?}" "${KS_PASS:?}"; export KS_PASS
if [ "$F" = direkt ]; then sed -e '/DIREKT-RECHTE/{r direkt/rechte.xml
d}' -e '/DIREKT-TEILE/{r direkt/teile.xml
d}' AndroidManifest.xml > "$O/AndroidManifest.xml"; else sed '/<!-- DIREKT-/d' AndroidManifest.xml > "$O/AndroidManifest.xml"; fi
"$BT/aapt2" compile --dir res -o "$O/res.zip"
LINK=(-I "$ANDROID_JAR" --manifest "$O/AndroidManifest.xml" "$O/res.zip" -A assets -A "$F/assets" --min-sdk-version 26 --target-sdk-version 37 --version-code $VC --version-name "$VN" --no-version-vectors)
"$BT/aapt2" link -o "$O/raw.apk" --java "$O/gen" "${LINK[@]}"
javac --release 17 -XDstringConcat=inline -Xlint:-options -cp "$ANDROID_JAR" -d "$O/cls" $(find src "$F/src" "$O/gen" -name '*.java')
"$BT/d8" --release --min-api 26 --lib "$ANDROID_JAR" --output "$O/dex" $(find "$O/cls" -name '*.class')
OUT=build/sicherwerk-$VN-$F
(cd "$O/dex" && zip -q -u ../raw.apk classes.dex)
"$BT/zipalign" -f -p 4 "$O/raw.apk" "$O/al.apk"
"$BT/apksigner" sign --ks "$SICHERWERK_KEYSTORE" --ks-key-alias sicherwerk --ks-pass env:KS_PASS --out "$OUT.apk" "$O/al.apk"
if [ "$F" = play ]; then
  "$BT/aapt2" link --proto-format -o "$O/proto.apk" "${LINK[@]}"
  mkdir "$O/base"; (cd "$O/base"; unzip -q ../proto.apk; mkdir manifest dex; mv AndroidManifest.xml manifest/; cp ../dex/classes.dex dex/; zip -qr ../base.zip manifest dex res assets resources.pb)
  rm -f "$OUT.aab"; java -jar "${BUNDLETOOL:?}" build-bundle --modules="$O/base.zip" --output="$OUT.aab"
  java -jar "$BUNDLETOOL" validate --bundle="$OUT.aab" > /dev/null
  # APK zum Testen aus dem AAB erzeugen, so wie Google Play es tut
  java -jar "$BUNDLETOOL" build-apks --bundle="$OUT.aab" --output="$O/t.apks" --mode=universal --aapt2="$BT/aapt2" --ks="$SICHERWERK_KEYSTORE" --ks-key-alias=sicherwerk --ks-pass="pass:$KS_PASS"
  unzip -qo "$O/t.apks" universal.apk -d "$O"; mv "$O/universal.apk" "$OUT.apk"
fi
"$BT/apksigner" verify --print-certs "$OUT.apk" | grep SHA-256; "$BT/aapt2" dump badging "$OUT.apk" | grep -E "^package|permission|Sdk"; sha256sum "$OUT".*
