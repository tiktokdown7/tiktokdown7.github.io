#!/bin/bash
# 서명 전 설치 파일을 만든다: android/build/app-unsigned.apk
set -euo pipefail
cd "$(dirname "$0")"; rm -rf build; mkdir -p build/{gen,classes,assets}
BT=$(ls -d "$ANDROID_HOME"/build-tools/*/ | grep -v rc | sort -V | tail -1)
JAR=$(ls -d "$ANDROID_HOME"/platforms/android-*/android.jar | grep -E 'android-3[4-7](\.[0-9]+)?/' | sort -V | tail -1)
echo "tools $BT / $JAR"
# 휴대폰 설정에 보이는 버전도 앱 화면의 버전(VER 의 마지막 번호)과 같게 한다
NAME=$(grep -o "const VER={[^}]*}" ../app/index.html | grep -o "[0-9.]*'}" | tr -d "'}"); [ -n "$NAME" ]
cp ../app/index.html build/assets/
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -A build/assets --java build/gen -o build/base.apk \
  --min-sdk-version 29 --target-sdk-version 34 --version-code "${CODE:-1}" --version-name "$NAME" build/res.zip
javac -nowarn -encoding UTF-8 --release 11 -classpath "$JAR" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --release --lib "$JAR" --min-api 29 --output build $(find build/classes -name '*.class')
(cd build && zip -qj base.apk classes.dex)
"$BT/zipalign" -f -p 4 build/base.apk build/app-unsigned.apk
cp "$BT/lib/apksigner.jar" build/
