#!/usr/bin/env bash
# Builds a tested release APK with one command. Requires JDK 17+ and ANDROID_HOME.
set -euo pipefail
cd "$(dirname "$0")"
[ -f local.properties ] || [ -n "${ANDROID_HOME:-}" ] || { echo "Set ANDROID_HOME to your Android SDK."; exit 1; }
./gradlew :core:testDebugUnitTest :app:assembleRelease --console=plain
V=$(sed -n 's/.*versionName = "\(.*\)"/\1/p' app/build.gradle.kts)
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk dist/UltimatePhoneControl-$V.apk
echo "Done: $PWD/dist/UltimatePhoneControl-$V.apk"
