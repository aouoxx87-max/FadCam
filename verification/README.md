# Build the Android sender from this checkout

The standalone project compiles the actual Full Cast sources and projection lease, with a small launcher. It needs neither a receiver checkout nor the Full app's signing files or Media3 composite build. From the repository root on Apple Silicon, select a **complete JDK 21** (including jlink and jmods), Android SDK 36 + build-tools 35.0.0, official Darwin NDK r28c (`28.2.13676358`), Python 3 and Go 1.26.12 darwin/arm64. The probe build also needs FFmpeg 8.1/libx264 r3222 to reproduce the numbered bars; the screen build contains no bars fixture and needs no FFmpeg. The Android runtime is arm64/API 29+ for screen sharing.

```sh
export W=$(mktemp -d) GO=/absolute/path/to/go/bin/go NDK=/absolute/path/to/android-ndk-r28c
export JAVA_HOME=/absolute/path/to/full/jdk21 ANDROID_HOME=/absolute/path/to/android-sdk
export JDK21="$JAVA_HOME" GRADLE_USER_HOME="$W/gradle" ANDROID_USER_HOME="$W/android-user"
export GOENV=off GOTOOLCHAIN=local GOWORK=off GOMODCACHE="$W/gomod" GOCACHE="$W/gocache"
export FADCAST_MEDIA_MODE=screen   # use probe for synthetic-only; use fresh OUT / LAB_OUT each time
OUT="$W/native" sh native/pionprobe/build.sh
LIBOUT="$W/native" LAB_OUT="$W/compiled" bash verification/lab-build.sh compile-android
```

The first step links `libfadcast_screen.so` (or `libfadcast_probe.so`); the second compiles Java and checks the exact staged JNI library and digest. Neither is a package or runtime test. Public Go modules are pinned in `go.mod`/`go.sum`, verified before the digest-checked deny-only `stdnet` overlay (never patch the global module cache or disable the Go checksum database). Go distribution SHA-256 `8b4ad658d0e26c675a8ea1577dd19720e0abaa71d1b74745fb780e271889674d` ([Go](https://go.dev/dl/)); Darwin NDK ZIP repository SHA-1 `fc20a6bf15a30fb3428c9b60a7308793a362dc6d` ([Android](https://developer.android.com/ndk/downloads/older_releases)). SDK/NDK licenses must already be accepted by their user. The lab uses the official Gradle 8.13-bin wrapper (distribution SHA-256 pinned in its properties, wrapper JAR `81a82aaea5abcc8ff68b3dfcb58b3c3c429378efd98e7433460610fecd7ae45f`); debug production dependency graphs use `gradle.lockfile`. The local TLS provider is `org.conscrypt:conscrypt-android:2.10.0`, public upstream AAR SHA-256 `ac0f6c1b6ae6625603b8f68bb1dd5b9120115d97f2428e98679bf97c3e520551`.

**Full and Lite integration.** The standalone host is not a substitute for the original recording UI. For Full's legacy source dependencies, check out the *public upstream library* into a fresh scratch directory (never point the build at a user's existing Media3 worktree). The explicit local mode configures only `defaultDebug` and `liteDebug` and never loads the normal release signing credentials. Standard signing and ordinary flavor IDs are unchanged when it is absent. Lite never compiles the Full Cast implementation. To compile without packaging:

```sh
git clone https://github.com/anonfaded/media3-patched.git "$W/media3"
git -C "$W/media3" checkout --detach 6edf3a00c725c1324187533991dacf236ecb1aa7
SHA=$(shasum -a 256 "$W/native/libfadcast_screen.so" | cut -d' ' -f1)
./gradlew -PfadcastLocalDebug=true -PfadcastMedia3Dir="$W/media3" \
  -PfadcastScreenLibDir="$W/compiled/jni" -PfadcastScreenSha256="$SHA" \
  :app:compileDefaultDebugJavaWithJavac :app:compileLiteDebugJavaWithJavac
```

Only the selected internal Full debug variant stages its matching arm64 JNI and Java wrapper. Screen internal Full ID: `org.fadcam.lab.fullsender`; local Lite ID: `org.fadcam.lab.lite`. Standard/release builds never link the screen/probe engine; pairing is not a capture grant. The root app retains its baseline dependency graph (including JitPack and the existing FFmpeg AAR); do not substitute random builds when a dependency is unavailable.

**Independent verifier only.** In a clean detached checkout, with the same isolated environment:

```sh
# Pure admission/consent checks on the host. The non-Android adapter always refuses every socket operation.
mkdir "$W/policy"; cp -R native "$W/policy/"
python3 -I "$W/policy/native/pionprobe/fixture/make.py"
"$GO" -C "$W/policy/native/pionprobe" test -tags=fadcast_policytest -mod=readonly ./...
```

**Full JVM regression (Bash).** Run each configuration from a separate clean checkout of the same revision, using that checkout's own public Media3 build directory. Use the screen outputs from the compile steps above. No init script, provider-order override, or test exclusions are needed.

```bash
base=(-PfadcastLocalDebug=true "-PfadcastMedia3Dir=$W/media3" -Pandroid.builder.sdkDownload=false)
SHA=$(shasum -a 256 "$W/native/libfadcast_screen.so" | cut -d' ' -f1)
internal=("-PfadcastScreenLibDir=$W/compiled/jni" "-PfadcastScreenSha256=$SHA")
# Regular Full
./gradlew "${base[@]}" :app:testDefaultDebugUnitTest --tests 'com.fadcam.fadrec.*' --tests 'com.fadcam.ui.HomeModeLayoutTest' --continue
# Screen-internal Full
./gradlew "${base[@]}" "${internal[@]}" :app:testDefaultDebugUnitTest --tests 'com.fadcam.fadrec.*' --tests 'com.fadcam.ui.HomeModeLayoutTest' --continue
```

Expect **15 passed, zero failed/skipped in each configuration**: 3 projection lease, 4 cast contract, 2 screen encoding and all 6 home layout cases. The attached-home case must reach the nearby, microphone and menu assertions in both app IDs.

Adjacent variant checks (run once with `"${base[@]}"`, then with `"${base[@]}" "${internal[@]}"`):

- `./gradlew "${base[@]}" :app:compileDefaultDebugJavaWithJavac :app:compileLiteDebugJavaWithJavac :app:mergeDefaultDebugJniLibFolders :app:mergeLiteDebugJniLibFolders`: both variants should compile and merge, but only internal Full should stage the screen JNI.
- `./gradlew "${base[@]}" :app:dependencyInsight --dependency org.conscrypt --configuration defaultDebugUnitTestRuntimeClasspath`: expect the OpenJDK provider. Repeat with `defaultDebugRuntimeClasspath`: expect only the Android provider (2.10.0).

**Standalone JNI input negatives.** In addition to the screen build above, generate the probe library in a fresh `$W/native-probe` (`FADCAST_MEDIA_MODE=probe OUT="$W/native-probe" sh native/pionprobe/build.sh`). Use `help` to configure the standalone project without compiling or packaging. Run the four negative invocations individually; **each must fail**:

```bash
mkdir -p "$W/probe-stage/arm64-v8a"
cp "$W/native-probe/libfadcast_probe.so" "$W/probe-stage/arm64-v8a/"
probeSHA=$(shasum -a 256 "$W/native-probe/libfadcast_probe.so" | cut -d' ' -f1)
wrongSHA=$(printf '%064d' 0)
lab_input() { verification/android/gradlew "-PcastMode=$1" "-PcastJniDir=$2" "-PcastJniSha256=$3" help; }
lab_input screen "$W/probe-stage" "$probeSHA"        # Stage only arm64-v8a/libfadcast_screen.so
lab_input probe  "$W/compiled/jni" "$SHA"           # Stage only arm64-v8a/libfadcast_probe.so
lab_input screen "$W/compiled/jni" "$wrongSHA"      # Unexpected verification library
lab_input probe  "$W/probe-stage" "$wrongSHA"       # Unexpected verification library
```

Matching mode, singleton directory and correct digest should configure successfully. Any extra file in the staging directory must still fail the singleton check; modes other than `screen` or `probe` must still be rejected.

The socket-denial adapter is never built for Android. Expect pairing/resume vectors to match, wrong roles/epochs/control scopes to be refused, and an outstanding or active recording/preview/Remote owner to block casting (and vice versa). Unit tests are not device evidence. For an independently authorized **local debug package**, initialize `CAST_LAB_HOME="$W/lab-identity"` using `verification/init-lab-key.sh` with that variable exported, then run `LIBOUT="$W/native" LAB_OUT="$W/package" bash verification/lab-build.sh apk` with the matching media mode. Keep all keys and outputs out of Git. Screen lab ID `org.fadcam.lab.screen.sender`, synthetic lab ID `org.fadcam.lab.sender`. Verify signing/manifest and 16 KB ELF alignment independently. Check real user grants, protected content, one active projection, revoke/pause/stop, current-epoch first frame and both offline network topologies before claiming interoperability. See the [shared wire contract](../protocol/cast/v1/media.md).
