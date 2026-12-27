#!/bin/bash
# 사용법: release.sh EXE APK 버전 폴더   배포 저장소에 올릴 파일을 만든다. update.txt는 앱과 같은 키로 서명한 목록이다.
# main에는 PcPower.exe, PcPower.apk, update.txt를 이 이름 그대로 올린다(이전 버전들이 찾는다). 릴리즈에는 버전이 붙은 세 파일을 올린다.
set -e
HERE=$(cd "$(dirname "$0")" && pwd); KEY="$HERE/android/signing"; mkdir -p "$4"
cp "$1" "$4/PcPower.exe"; cp "$2" "$4/PcPower.apk"; cd "$4"
# 실행 파일은 하나다. 그대로 열면 설치하고, 옆에 portable.txt가 있으면 그 자리에서 쓴다.
rm -f WakeRidge-*; cp PcPower.exe "WakeRidge-Setup-v$3.exe"; cp PcPower.apk "WakeRidge-v$3.apk"
printf 'WakeRidge runs from this folder while this file is next to WakeRidge.exe. If you delete it, opening WakeRidge.exe installs WakeRidge.\r\nSettings are kept in %%LOCALAPPDATA%%\\PcPower.\r\n' > portable.txt
cp PcPower.exe WakeRidge.exe; zip -q "WakeRidge-Portable-v$3.zip" WakeRidge.exe portable.txt; rm portable.txt WakeRidge.exe
line() { echo "$1 $2 $(stat -c %s "$2") $(sha256sum "$2" | cut -d' ' -f1)"; }
{ echo "pcpower-update 1"; echo "version $3"; line windows PcPower.exe; line android PcPower.apk; } > update.txt
export PASS=$(sed -n 's/^password=//p' "$KEY/signing.properties")
SIGN=$(openssl dgst -sha256 -sign <(openssl pkcs12 -in "$KEY/pc-power.p12" -passin env:PASS -nodes -nocerts 2>/dev/null) update.txt | base64 -w0)
echo "signature $SIGN" >> update.txt
