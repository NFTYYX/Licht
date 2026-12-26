#!/usr/bin/env bash
# Baut die APK direkt mit den Android-Werkzeugen, ohne weitere Bibliotheken.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:?}"; BT="$SDK/build-tools/$(ls "$SDK/build-tools" | grep -E '^[0-9.]+$' | sort -V | tail -1)"; JAR=$(ls -d "$SDK"/platforms/android-3[5-9]*/android.jar | sort -V | head -1)
echo "$BT $JAR"
rm -rf out; mkdir -p out/assets out/classes out/gen
cp ../icon-192.png out/assets/; cp bridge.js out/assets/
python3 - <<'P'
s=open('../index.html').read()
s=s.replace('<body>','<body><script src="bridge.js"></script>',1).replace('<link rel="manifest" href="manifest.webmanifest">','')
i=s.rindex("<script>if('serviceWorker'");s=s[:i]+s[s.index('</script>',i)+9:]
open('out/assets/index.html','w').write(s)
P
"$BT/aapt2" compile --dir res -o out/res.zip
"$BT/aapt2" link -o out/a.apk -I "$JAR" --manifest AndroidManifest.xml -A out/assets --java out/gen --min-sdk-version 26 --target-sdk-version 34 --version-code "${CODE:-1}" --version-name "1.${CODE:-1}" out/res.zip
javac -nowarn -encoding UTF-8 --release 11 -cp "$JAR" -d out/classes $(find java out/gen -name '*.java')
"$BT/d8" --release --min-api 26 --lib "$JAR" --output out $(find out/classes -name '*.class')
(cd out && zip -q a.apk classes.dex)
"$BT/zipalign" -f 4 out/a.apk out/b.apk
"$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --key-pass pass:android --out out/Fahrzeuglicht.apk out/b.apk
"$BT/apksigner" verify --print-certs out/Fahrzeuglicht.apk | head -2
"$BT/aapt2" dump badging out/Fahrzeuglicht.apk | head -4; ls -la out/Fahrzeuglicht.apk
