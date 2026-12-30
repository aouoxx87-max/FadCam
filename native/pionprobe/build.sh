#!/bin/sh
# Production compilation/link only. Never execute either target here.
set -eu
: "${OUT:?empty artifact directory outside the source tree}" "${GO:?absolute pinned go binary}"
D=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd); case "$OUT" in /*) ;; *) exit 2;; esac
mkdir -p "$(dirname "$OUT")"; mkdir "$OUT" # refuse to overwrite
export GOWORK=off GOTOOLCHAIN=local CGO_ENABLED=1
case "$("$GO" version)" in *' go1.26.12 darwin/arm64') ;; *) printf '%s\n' 'Expected local Go 1.26.12 darwin/arm64' >&2;exit 2;; esac
"$GO" -C "$D" mod download
CACHE=$("$GO" -C "$D" env GOMODCACHE)
OVERLAY=$(mktemp -d); trap 'chmod -R u+w "$OVERLAY"; rm -rf "$OVERLAY"' EXIT
"$GO" -C "$D" mod verify
# Build in fresh scratch: the generated synthetic media never enters the checkout.
mkdir -p "$OVERLAY/native"; cp -R "$D" "$OVERLAY/native/pionprobe"; cp -R "$D/../fadcast" "$OVERLAY/native/fadcast"
D="$OVERLAY/native/pionprobe"
cp "$D/go.mod" "$OVERLAY/private.mod"; cp "$D/go.sum" "$OVERLAY/private.sum"
python3 -I "$D/tools/deny_stdnet.py" "$CACHE/github.com/pion/transport/v5@v5.1.7/stdnet/net.go" "$OVERLAY"
"$GO" -C "$D" mod edit -modfile="$OVERLAY/private.mod" -replace="github.com/pion/transport/v5@v5.1.7=$OVERLAY/transport"
MODE=${FADCAST_MEDIA_MODE:-probe}; case "$MODE" in probe) NAME=fadcast_probe; TAG=fadcast_probe; JNI_CLASS=PionProbe; python3 -I "$D/fixture/make.py" ;; screen) NAME=fadcast_screen; TAG=fadcast_internal; JNI_CLASS=ScreenNative; export CGO_CFLAGS="${CGO_CFLAGS:-} -DFADCAST_INTERNAL" ;; *) exit 2;; esac
  : "${NDK:?officially installed r28c directory}" "${JDK21:?JDK 21 home}"
  grep -Eq '^Pkg.Revision[[:space:]]*=[[:space:]]*28\.2\.13676358$' "$NDK/source.properties" || exit 2
  TOOL="$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin"
  GOOS=android GOARCH=arm64 CC="$TOOL/aarch64-linux-android29-clang" CGO_LDFLAGS='-Wl,-z,max-page-size=16384' "$GO" -C "$D" build -tags="$TAG" -buildvcs=false -modfile="$OVERLAY/private.mod" -trimpath -mod=readonly -buildmode=c-shared -o "$OUT/lib${NAME}.so" .
  "$JDK21/bin/javac" --release 17 -d "$OUT/classes" "$D/platform/android/$MODE/$JNI_CLASS.java"
  "$TOOL/llvm-readelf" -h -l -d "$OUT/lib${NAME}.so" > "$OUT/android-elf.txt"
