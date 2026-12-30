#!/bin/bash
# Production compile by default; packaging is a separate, explicit action.
set -euo pipefail
umask 077
ROOT=$(cd "$(dirname "$0")/.." && pwd -P)
case ${1:-} in
  compile-android) task=compileDebugJavaWithJavac ;;
  apk) task=assembleDebug; : "${CAST_LAB_HOME:?initialize a separate local lab identity}" ;;
  *) printf '%s\n' 'Usage: lab-build.sh compile-android|apk' >&2; exit 2 ;;
esac
MODE=${FADCAST_MEDIA_MODE:-probe}
case $MODE in
  probe) name=fadcast_probe; label=FadCastLab ;;
  screen) name=fadcast_screen; label=FadCastScreenLab ;;
  *) exit 2 ;;
esac
: "${JAVA_HOME:?full JDK 21}" "${ANDROID_HOME:?SDK 36}" "${LAB_OUT:?unused absolute output directory}" "${LIBOUT:?matching native build directory}"
[[ $LAB_OUT == /* && $LIBOUT == /* && ! -e $LAB_OUT ]]
"$ROOT/verification/android/gradlew" --check-jdk
mkdir -p "$(dirname "$LAB_OUT")"; mkdir "$LAB_OUT"
stage="$LAB_OUT/jni"; mkdir -p "$stage/arm64-v8a"
lib="$stage/arm64-v8a/lib$name.so"; cp "$LIBOUT/lib$name.so" "$lib"
digest=$(shasum -a 256 "$lib" | cut -d' ' -f1)
"$ROOT/verification/android/gradlew" --console plain --project-cache-dir "$LAB_OUT/project-cache" \
  -Pandroid.builder.sdkDownload=false -PcastBuildDir="$LAB_OUT/build" -PcastMode="$MODE" -PcastJniDir="$stage" -PcastJniSha256="$digest" "$task"
if [[ $1 == apk ]]; then
  apks=("$LAB_OUT"/build/outputs/apk/debug/*.apk); [[ ${#apks[@]} == 1 && -f ${apks[0]} ]]
  cp "${apks[0]}" "$LAB_OUT/$label-arm64-debug.apk"
fi
