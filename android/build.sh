#!/bin/bash
# 서명 전 설치 파일을 만든다: android/build/app-unsigned.apk
set -euo pipefail
cd "$(dirname "$0")"; rm -rf build; mkdir -p build/assets
# 휴대폰 설정에 보이는 버전도 앱 화면의 버전(VER 의 마지막 번호)과 같게 한다
NAME=$(grep -o "const VER={[^}]*}" ../app/index.html | grep -o "[0-9.]*'}" | tr -d "'}"); [ -n "$NAME" ]
cp ../app/index.html build/assets/
gradle --no-daemon -q assembleRelease -Pcode="${CODE:-1}" -Pname_="$NAME" -Pabi="${ABI:-arm64-v8a}"
cp gbuild/outputs/apk/release/*-unsigned.apk build/app-unsigned.apk
cp "$(ls -d "$ANDROID_HOME"/build-tools/*/ | grep -v rc | sort -V | tail -1)lib/apksigner.jar" build/
ls -la build
