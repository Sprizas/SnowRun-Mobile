#!/usr/bin/env bash
# Run from any directory with Java 17 and Android SDK 35. No emulator required.
set -euo pipefail
cd "$(dirname "$0")/.."
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
jar="$sdk/platforms/android-35/android.jar"
if [[ ! -f "$jar" ]]; then
    echo "Set ANDROID_HOME to an SDK with platform 35." >&2
    exit 1
fi
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
javac --release 17 -cp "$jar" -d "$classes" app/src/main/java/com/snowrun/mobile/*.java checks/*.java
if [[ ${1:-} == --rocket-soak ]]; then
    java -Xmx48m -Djava.awt.headless=true -cp "$classes" com.snowrun.mobile.RocketSoak
    exit
fi
if [[ ${1:-} == --rocket-replay ]]; then
    python3 checks/replay_rocket.py "${@:2}" | java -Djava.awt.headless=true -cp "$classes" com.snowrun.mobile.RocketReplay
    exit
fi
java -Djava.awt.headless=true -cp "$classes" com.snowrun.mobile.RunEngineChecks "$@"
java -Djava.awt.headless=true -cp "$classes" com.snowrun.mobile.RocketChecks

java -Xmx48m -Djava.awt.headless=true -cp "$classes" com.snowrun.mobile.RecoveryChecks
