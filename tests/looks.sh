#!/bin/bash
# 사용법: looks.sh  PC 프로그램의 모든 창을 한국어(밝은 화면)와 영어(어두운 화면), 배율 100~200%로 그려 잘리는 글자를 찾는다. 그림은 OUT(기본 /tmp/looks)에 남는다.
# Mono는 파일 속 글꼴을 쓰지 못해 앱의 Pretendard를 글꼴 폴더로 알려 준다. 맑은 고딕이 없는 곳에서는 폭과 줄 높이가 비슷하거나 조금 더 큰 Noto Sans CJK KR로 잰다.
cd "$(dirname "$0")"
OUT=${OUT:-/tmp/looks}; BUILD=$(mktemp -d)
mkdir -p "$OUT/conf"
echo '<?xml version="1.0"?><!DOCTYPE fontconfig SYSTEM "fonts.dtd"><fontconfig><include>/etc/fonts/fonts.conf</include><dir>'"$(realpath ../android/app/src/main/res/font)"'</dir><dir>'"$(realpath ../windows/font)"'</dir><match target="pattern"><test name="family"><string>Malgun Gothic</string></test><edit name="family" mode="assign" binding="strong"><string>Noto Sans CJK KR</string></edit></match></fontconfig>' > "$OUT/conf/fonts.conf"
dotnet build looks/looks.csproj -c Release -o "$BUILD" 2>&1 | grep -E "error|warn"
export PCPOWER_DRYRUN=1 PCPOWER_UPDATE=http://127.0.0.1:9/ LANG=C.UTF-8 FONTCONFIG_FILE="$OUT/conf/fonts.conf" DISPLAY=:78
Xvfb :78 -screen 0 1700x1500x24 >/dev/null 2>&1 & XV=$!
sleep 1; JOBS=()
for LOOK in "ko light" "en dark"; do for K in 1 1.25 1.5 2; do
  set -- $LOOK; D="$OUT/$1/$K"; mkdir -p "$D"
  while [ "$(jobs -rp | wc -l)" -gt 4 ]; do sleep .2; done # 한 번에 네 개씩(하나는 Xvfb)
  (PCPOWER_DIR=$(mktemp -d) mono "$BUILD/looks.exe" "${EXE:-/tmp/winout/PcPower.exe}" $K "$D" $LOOK 2>&1 | grep -v Gtk; exit "${PIPESTATUS[0]}") & JOBS+=($!)
done; done
R=0; for J in "${JOBS[@]}"; do wait "$J" || R=1; done
kill $XV; exit $R
