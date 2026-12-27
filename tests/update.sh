#!/bin/bash
# 사용법: update.sh 지금EXE 새EXE   새 EXE는 dotnet build -p:Version=9.9.9 로 만든다.
cd "$(dirname "$0")"
BUILD=$(mktemp -d); dotnet build broken/broken.csproj -c Release -o "$BUILD" 2>&1 | grep -E "error|warn"
export DISPLAY=:79 LANG=ko_KR.UTF-8
Xvfb :79 -screen 0 800x700x24 >/dev/null 2>&1 & XV=$!
sleep 1; python3 test_update.py "$1" "$2" "$BUILD/broken.exe" "$(sed -n "s/.*>\([0-9.]*\)<\/Version>.*/\1/p" ../windows/PcPower.csproj)"; R=$?
kill $XV; exit $R
