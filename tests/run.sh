#!/bin/bash
# 사용법: run.sh server|awake|peers|guard|phone  (화면 저장 위치는 OUT). awake는 다른 프로그램이 절전을 막는 PC를 흉내 낸다.
# phone은 TESTS="--tests *CoreTest.wholeStory"처럼 골라서 돌릴 수 있다.
# 윈도우 프로그램을 Mono로 띄우고 확인한다. 전원 명령은 실행하지 않고 기록만 한다.
cd "$(dirname "$0")"
export PCPOWER_DIR=$(mktemp -d) PCPOWER_PLAIN=${PCPOWER_PLAIN-1} PCPOWER_DRYRUN=1 DISPLAY=${SCREEN:-:77} LANG=ko_KR.UTF-8
OUT=${OUT:-/tmp}
Xvfb $DISPLAY -screen 0 800x700x24 >/dev/null 2>&1 & XV=$!
sleep 1
cp "${EXE:-/tmp/winout/PcPower.exe}" "$PCPOWER_DIR/PcPower.exe"; echo '{"Guided":true,"Agreed":true,"FirewallAsked":true,"TrayTold":true}' > "$PCPOWER_DIR/config.json" # 설치를 마친 상태
[ "$1" = awake ] && export PCPOWER_STAYAWAKE=1
mono "$PCPOWER_DIR/PcPower.exe" >"$OUT/mono.log" 2>&1 & M=$!
for i in $(seq 40); do (echo > /dev/tcp/127.0.0.1/47110) 2>/dev/null && break; sleep .25; done
sleep 1.5; import -window root "$OUT/win_start.png"
xdotool mousemove 677 421 click 1; sleep 1; import -window root "$OUT/win_connect.png" # 집에 두는 폰의 "연결하기". QR이 보일 때만 앱을 받을 수 있다.
# 시험 코드가 click 파일을 만들면 허용 또는 거절 단추를 누른다. 허용 창(380x314, 집에 두는 폰은 380x376)은 화면 가운데에 뜬다. 카운트다운 창(400x178)도 같다.
( while :; do
    if [ -s "$PCPOWER_DIR/click" ]; then
      A=$(cat "$PCPOWER_DIR/click"); rm "$PCPOWER_DIR/click"; sleep 1
      import -window root "$OUT/win_$A.png"
      [ "$OLD_PC" = 1 ] && Y=35 || Y=0 # v1.0.0 전의 허용 창은 숫자가 없어 낮다.
      case $A in allow) P="314 461";; allow-home) P="314 492";; deny) P="486 461";; cancel) P="309 393";; now) P="491 393";; esac
      case $A in allow*|deny) P="${P% *} $((${P#* } - Y))";; esac
      xdotool mousemove $P click 1
    fi; sleep .1; done ) & C=$!
if [ "$1" = phone ]; then gradle --console=plain $GRADLE_ARGS -p ../android -PcoreOnly :core:test $TESTS 2>&1 | grep -vE "JAVA_|^$|^> Task.*UP-TO"; R=${PIPESTATUS[0]}
else python3 test_server.py "$PCPOWER_DIR" "$1"; R=$?; fi
import -window root "$OUT/win_end.png"
kill $C $M $XV; grep -v Gtk "$OUT/mono.log"
exit $R
