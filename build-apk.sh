#!/usr/bin/env bash
set -euo pipefail
MODE="${1:-debug}"
if [ "$MODE" = "release" ]; then
  : "${MODULI_KEYSTORE_PATH:?Set MODULI_KEYSTORE_PATH to your release keystore file}"
  : "${MODULI_STORE_PASSWORD:?Set MODULI_STORE_PASSWORD}"
  : "${MODULI_KEY_ALIAS:?Set MODULI_KEY_ALIAS}"
  : "${MODULI_KEY_PASSWORD:?Set MODULI_KEY_PASSWORD}"
  bash ./gradlew :app:assembleRelease --no-daemon
  echo "Signed APK: app/build/outputs/apk/release/app-release.apk"
else
  bash ./gradlew :app:assembleDebug --no-daemon
  echo "Installable debug APK: app/build/outputs/apk/debug/app-debug.apk"
fi
