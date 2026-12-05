#!/usr/bin/env bash
# Gera o APK assinado da Cerato OS. Precisa de JDK 17+ e do Android SDK (ANDROID_HOME ou android/local.properties).
set -euo pipefail
cd "$(dirname "$0")/../android"
./gradlew assembleRelease --no-daemon
ls -la app/build/outputs/apk/release/app-release.apk
