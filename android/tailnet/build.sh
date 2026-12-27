#!/bin/bash
# 안드로이드용 tailnet.aar를 만든다. ANDROID_HOME과 NDK, gomobile이 필요하다.
set -e
cd "$(dirname "$0")"
V=$(GOWORK=off go mod download && GOWORK=off go list -m -f '{{.Version}}' tailscale.com)
# 이 버전은 안드로이드에서 인증서 발급 API를 빼고 빌드한다. 그 조건만 바꾼 사본을 쓴다.
rm -rf .tailscale && cp -r "$(go env GOMODCACHE)/tailscale.com@$V" .tailscale && chmod -R u+w .tailscale
sed -i 's|^//go:build !ios && !android && !js && !ts_omit_acme$|//go:build !ios \&\& !js \&\& !ts_omit_acme|' .tailscale/ipn/localapi/cert.go
sed -i 's/^\/\/go:build ios || android || js$/\/\/go:build ios || js/' .tailscale/ipn/localapi/disabled_stubs.go
grep -q '^//go:build !ios && !js && !ts_omit_acme$' .tailscale/ipn/localapi/cert.go && grep -q '^//go:build ios || js$' .tailscale/ipn/localapi/disabled_stubs.go
printf 'go 1.27.5\nuse .\nreplace tailscale.com => ./.tailscale\n' > go.work
mkdir -p ../app/libs
export PATH="$PATH:$(go env GOPATH)/bin"
gomobile bind -target="${TARGETS:-android/arm64,android/arm}" -androidapi 26 -javapkg app.pcpower -ldflags="-s -w" -trimpath -o ../app/libs/tailnet.aar .
ls -la ../app/libs
