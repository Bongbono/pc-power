#!/bin/bash
# 사용법: phone-update.sh EXE   높은 버전의 앱을 만들어 가짜 배포 폴더에 두고, 폰이 PC 없이 받는지 본다.
cd "$(dirname "$0")/../android"; export RELEASE=$(mktemp -d) KEEP=$(mktemp)
cp app/build/outputs/apk/release/app-release.apk "$KEEP" 2>/dev/null
gradle $GRADLE_ARGS --console=plain -q -PappCode=999 -PappVersion=9.9.9 :app:assembleRelease 2>&1 | grep -E "error|^e:|FAIL"
../release.sh "$1" app/build/outputs/apk/release/app-release.apk 9.9.9 "$RELEASE"
[ -s "$KEEP" ] && cp "$KEEP" app/build/outputs/apk/release/app-release.apk
gradle $GRADLE_ARGS --console=plain :app:testReleaseUnitTest --tests '*UpdaterTest*' 2>&1 | grep -vE "JAVA_|^$|^> Task"; exit ${PIPESTATUS[0]}
