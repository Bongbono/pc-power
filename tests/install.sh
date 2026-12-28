#!/bin/bash
# 사용법: install.sh 새EXE 이전EXE   Wine과 wine-mono로 설치, 이전 버전 위에 설치, 포터블, 제거를 시험한다. 관리자 명령은 기록만 한다.
NEW=$(realpath "$1"); OLD=$(realpath "$2"); PRE=$(mktemp -d); R=0
W="env -i HOME=$HOME PATH=$PATH DISPLAY=:83 WINEPREFIX=$PRE/w WINEDEBUG=-all PCPOWER_DRYRUN=1 PCPOWER_UPDATE=http://127.0.0.1:9/"
Xvfb :83 -screen 0 1100x850x24 >/dev/null 2>&1 & XV=$!
sleep 1; timeout 150 $W wineboot -i >/dev/null 2>&1; sleep 3
ME=$(echo "$PRE"/w/drive_c/users/*/AppData | tr ' ' '\n' | grep -v Public | head -1); L="$ME/Local/PcPower"; LNK="$ME/Roaming/Microsoft/Windows/Start Menu/Programs/WakeRidge.lnk"
WL="C:\\users\\$(basename "$(dirname "$ME")")\\AppData\\Local\\PcPower\\PcPower.exe"
mkdir -p "$PRE"/w/drive_c/{dl,usb} "$L"; cp "$NEW" "$PRE/w/drive_c/dl/PcPower-Setup-v9.9.9 (1).exe"; cp "$NEW" "$PRE/w/drive_c/usb/PcPower.exe"; touch "$PRE/w/drive_c/usb/portable.txt"
go() { (setsid $W timeout 600 wine "$@" >/dev/null 2>&1 &); }
ask() { curl -s --noproxy '*' -m 3 -X POST -H 'X-PcPower-Local: 1' "http://127.0.0.1:47110/local/$1"; }
until_() { for i in $(seq 60); do eval "$1" && return 0; sleep .5; done; return 1; }
check() { if until_ "$2"; then echo "PASS $1"; else echo "FAIL $1"; R=1; import -display :83 -window root "$PRE/fail.png"; echo "  $PRE/fail.png"; fi; }
key() { $W wine reg query "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\$1" 2>/dev/null | grep -q -e "$2"; }
has() { python3 -c "import json,sys; c=json.load(open('$L/config.json')); sys.exit(not ($1))"; }
# 열쇠는 잠겨 있으므로, 연결된 폰이 있는지는 찾기 답으로 본다.
used() { python3 -c "import json,socket,sys; u=socket.socket(socket.AF_INET,socket.SOCK_DGRAM); u.settimeout(3); u.sendto(b'PCPOWER?',('127.0.0.1',47110)); o=json.loads(u.recv(2048)); sys.exit(not ($1))"; }
edit() { python3 -c "import json; p='$L/config.json'; c=json.load(open(p)); $1; json.dump(c,open(p,'w'))"; }
count() { pgrep -fc '^C:.*PcPower' ; }

click() { DISPLAY=:83 xdotool mousemove $1 $2 click 1; }
P="$ME/Local/Programs/WakeRidge"; SETUP='C:\dl\PcPower-Setup-v9.9.9 (1).exe'
# 처음 설치: 어디에 설치할지 보여 주고, 보통 쓰는 폴더가 미리 정해져 있다. 창(460x232)은 화면 가운데에 뜬다.
go "$SETUP"; until_ "DISPLAY=:83 xdotool search --onlyvisible --name WakeRidge"; sleep 3; import -display :83 -window root "${OUT:-/tmp}/install_place.png"
check "설치를 누르기 전에는 아무것도 깔지 않음" "[ ! -e '$P' ] && [ ! -f '$L/PcPower.exe' ]"
click 550 505; check "설치를 누르면 보통 쓰는 폴더에 깔고 인사 창이 뜸" "[ -f '$P/PcPower.exe' ] && [ ! -f '$L/PcPower.exe' ] && DISPLAY=:83 xdotool search --name 'WakeRidge v' >/dev/null"; sleep 4
import -display :83 -window root "${OUT:-/tmp}/install_hello.png"; click 550 605
check "동의하고 시작을 누르면 서버가 켜지고 시작 메뉴와 제거 목록에 나옴" "ask version | grep -q Programs && [ -f '$LNK' ] && key 'Uninstall\\PcPower' 'InstallLocation.*Programs' && key Run tray && has \"c['Agreed']\""
ask quit >/dev/null; until_ "[ \$(count) = 0 ]"
# 다른 폴더에 깔아 두었으면, 새로 받은 설치 파일도 묻지 않고 그 자리를 쓴다.
mkdir -p "$PRE/w/drive_c/My Apps"; mv "$P" "$PRE/w/drive_c/My Apps/WakeRidge"; $W wine reg add 'HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\PcPower' /v InstallLocation /d 'C:\My Apps\WakeRidge' /f >/dev/null 2>&1
go "$SETUP"; check "고른 폴더에 깔아 두었으면 그 자리에서 켜짐" "ask version | grep -q 'My Apps' && [ ! -e '$P' ] && key Run 'My Apps'"; sleep 2
ask quit >/dev/null; until_ "[ \$(count) = 0 ]"
go 'C:\My Apps\WakeRidge\PcPower.exe' --uninstall; sleep 7; click 525 505; sleep 10; click 666 462
check "제거하면 고른 폴더도 없어지고 설정은 남음" "[ ! -e '$PRE/w/drive_c/My Apps/WakeRidge' ] && [ -d '$PRE/w/drive_c/My Apps' ] && [ -f '$L/config.json' ] && ! key 'Uninstall\\PcPower' DisplayVersion"
sleep 3; mkdir -p "$L"
# 예전 버전은 설정 폴더에 깔려 있다. 그 자리에서 업데이트한다.
cp "$OLD" "$L/PcPower.exe"; echo '{"Name":"거실","FirewallAsked":true,"TrayTold":true,"Phones":[{"Id":"d1","Key":"11","Name":"내 폰","Role":"carry","Phone":"p1"}]}' > "$L/config.json"
go "$WL"; until_ "ask version | grep -q version"; go 'C:\dl\PcPower-Setup-v9.9.9 (1).exe'
check "이전 버전 위에 설치하면 그 자리에서 폰 연결이 남고 안내가 안 나옴" "ask version | grep -q 'Local.*PcPower.*PcPower.exe' && [ ! -e '$P' ] && has \"c['Name']=='거실' and c['Guided'] and 'Sealed' in c and 'Phones' not in c and 'Room' not in c and 'HomePhone' not in c\" && used \"o['used']\""
go 'C:\usb\PcPower.exe'; sleep 6; check "설치한 것이 켜져 있으면 포터블은 그 창을 열기만 함" "[ \$(count) = 1 ] && ask version | grep -q AppData"
ask quit >/dev/null; until_ "[ \$(count) = 0 ]"; go 'C:\usb\PcPower.exe'
check "포터블은 있던 자리에서 켜짐" "ask version | grep -q usb"
go 'C:\dl\PcPower-Setup-v9.9.9 (1).exe'; check "포터블에서 설치 버전으로 바뀜" "ask version | grep -q AppData && [ \$(count) = 1 ] && used \"o['used']\""
go "$WL" --uninstall; sleep 7; DISPLAY=:83 xdotool mousemove 525 505 click 1; sleep 10; DISPLAY=:83 xdotool mousemove 666 462 click 1
check "제거하면 프로그램만 없어지고 폰 연결은 남음" "[ ! -f '$L/PcPower.exe' ] && [ ! -f '$LNK' ] && ! key 'Uninstall\\PcPower' DisplayVersion && has \"'Sealed' in c\""
# 잠긴 설정을 모르는 v1.0.0을 켰다가 돌아와도 폰 연결이 남고, 다른 PC에서 가져온 설정이면 새 PC로 시작한다.
ID=$(python3 -c "import json; print(json.load(open('$L/config.json'))['PcId'])"); mkdir -p "$PRE/w/drive_c/old"; cp "$OLD" "$PRE/w/drive_c/old/PcPower.exe"; touch "$PRE/w/drive_c/old/portable.txt"
go 'C:\old\PcPower.exe'; check "v1.0.0은 잠긴 폰 연결을 읽지 못함" "used \"not o['used'] and o['id']=='$ID'\""; edit "c['Mode']='sleep'"; ask quit >/dev/null; until_ "[ \$(count) = 0 ]"; edit "c.pop('Sealed',0)"
go 'C:\usb\PcPower.exe'; check "v1.0.0을 쓰다 돌아오면 폰 연결을 되찾음" "used \"o['used'] and o['id']=='$ID'\" && has \"'Sealed' in c\""; ask quit >/dev/null; until_ "[ \$(count) = 0 ]"
cp "$L/config.json" "$PRE/good.json"; edit "c['Sealed']='AAAA'"; go 'C:\usb\PcPower.exe'; check "열쇠를 열지 못하면 같은 PC로 남고 폰만 다시 연결" "used \"not o['used'] and o['id']=='$ID'\""; ask quit >/dev/null; until_ "[ \$(count) = 0 ]"
cp "$PRE/good.json" "$L/config.json"; edit "c['Sealed']='AAAA'; c['Machine']='OTHER'; c['Agreed']=False"; go 'C:\usb\PcPower.exe'
check "다른 PC에서 가져온 설정이면 새 PC로 시작" "has \"c['PcId']!='$ID' and 'Sealed' in c and not c['Guided']\""
$W wineserver -k; kill $XV; [ $R = 0 ] && rm -rf "$PRE"; exit $R
