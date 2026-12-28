# WakeRidge

집 밖에서도 컴퓨터를 켜고, 절전, 최대 절전, 끄기를 고를 수 있는 프로그램입니다.

- `windows/` PC 프로그램 (.NET Framework 4.8, 실행 파일 하나). APK를 안에 넣어 QR로 나눠 줍니다.
- `android/core/` 통신과 암호화, `android/app/` 화면과 집에 두는 폰의 서버, `android/tailnet/` 앱에 넣는 Tailscale
- `i18n/` 번역(en.tsv)과 버전마다 바뀐 점(changes.*.txt, 지금 버전만 적습니다. 빈 줄로 나누고, 나뉜 곳의 첫 줄이 작은 제목입니다). 두 프로그램이 함께 씁니다.
- `shared/update-address.txt` 두 프로그램이 업데이트를 받을 저장소. v1.0.0까지는 옛 이름(pc-power)으로 찾고 GitHub가 이어 줍니다. 옛 이름으로 새 저장소를 만들면 업데이트가 끊깁니다.
- `shared/privacy.*.md` 개인정보 처리방침. 두 프로그램이 함께 보여 줍니다.
- `design/` 아이콘 원본(icon.svg)과 PC 아이콘을 만드는 `icon.py`, 오픈소스 정보(`shared/licenses.txt`)를 만드는 `licenses.py`. 라이브러리를 바꾸면 `licenses.py`를 다시 돌립니다.
- `android/app/widgets.py` 위젯의 배치, 그림, 움직임 XML을 만듭니다. 위젯 모양은 만들어진 XML이 아니라 이 파일에서 고칩니다.
- `site/` 설치 페이지 https://wakeridge.github.io 와 만드는 `make.py`. 고치면 wakeridge/wakeridge.github.io 저장소에 올립니다.
- `tests/` 검사
- `release.sh` 배포 저장소에 올릴 파일과 서명한 목록 만들기

설치 버전과 포터블은 같은 실행 파일입니다. 그대로 열면 설치할 곳을 묻고(기본은 `%LOCALAPPDATA%\Programs\WakeRidge`), 옆에 `portable.txt`가 있으면 그 자리에서 씁니다. 설정은 둘 다 `%LOCALAPPDATA%\PcPower`에 있습니다. v1.0.1부터 열쇠가 든 칸은 DPAPI로 잠급니다(`windows/Vault.cs`). 프로그램 이름을 바꿔도 이 폴더, `PcPower.exe`, 레지스트리의 `PcPower`는 바꾸지 않아야 기존 설치가 이어집니다. v1.0.0 전에는 설정 폴더에 설치했으므로, 거기 있으면 그 자리에서 업데이트합니다.

## 만드는 순서
1. `android/tailnet/build.sh` (Go, gomobile, Android NDK)
2. `android/`에서 `gradle :app:assembleRelease` (서명 키는 `android/signing/`)
3. `windows/`에서 `dotnet build -c Release`
4. `tests/run.sh`의 server, awake, peers(다른 장소의 PC를 창에서 켜고 끄기), phone(하나씩 차례로), `android/`에서 `gradle :app:testReleaseUnitTest`, `tests/looks.sh`(언어와 화면 배율별로 잘리는 글자 찾기), `tests/words.py`(빠진 번역 찾기), `tests/update.sh`(PC 업데이트와 되돌리기), `tests/phone-update.sh`(폰 혼자 업데이트), `tests/install.sh`(Wine에서 설치, 포터블, 제거)
5. 새 버전을 낼 때: `windows/PcPower.csproj`와 `android/app/build.gradle.kts`의 버전을 똑같이 올리고(versionCode도 1 올림), `i18n/changes.*.txt`를 이번 버전의 바뀐 점으로 바꾼 뒤 `release.sh`로 만든 `update.txt`, `PcPower.exe`, `PcPower.apk`를 배포 저장소의 main에 한 커밋으로 올립니다. 배포 저장소의 README에도 바뀐 점을 적습니다.

Maven Central이 막히면(429) 공식 거울을 쓰는 init 스크립트를 `GRADLE_ARGS="-I 파일"`로 검사에 넘길 수 있습니다.

서명 키가 바뀌면 이미 설치한 앱을 업데이트할 수 없습니다. 키는 공개된 곳에 올리지 마세요.

## 라이선스
WakeRidge는 GNU General Public License 버전 3으로 배포합니다(`LICENSE`). 함께 들어가는 라이브러리와 글꼴의 라이선스는 `shared/licenses.txt`에 있습니다.
