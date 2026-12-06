#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root="$PWD"
state="$root/.android-env"
mkdir -p "$state"
tmp=$(mktemp -d "$state/setup.XXXXXX")
trap 'rm -rf "$tmp"' EXIT

fetch() {
    curl --fail --location --retry 3 --silent --show-error "$1" -o "$tmp/archive"
    echo "$2  $tmp/archive" | sha256sum --check --status
}

# The fallback distribution is pinned for x86_64 Linux Cloud runners.
if ! javac -version 2>&1 | grep -q '^javac 17\.'; then
    export JAVA_HOME="$state/jdk-17"
    if [[ ! -x "$JAVA_HOME/bin/javac" ]]; then
        [[ "$(uname -sm)" == 'Linux x86_64' ]] || { echo 'Install JDK 17 on this architecture.' >&2; exit 1; }
        fetch 'https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.14%2B7/OpenJDK17U-jdk_x64_linux_hotspot_17.0.14_7.tar.gz' \
            a3af83983fb94dd7d11b13ba2dba0fb6819dc2caaf87e6937afd22ad4680ae9a
        mkdir "$tmp/jdk"
        tar -xzf "$tmp/archive" --strip-components=1 -C "$tmp/jdk"
        mv "$tmp/jdk" "$JAVA_HOME"
    fi
else
    JAVA_HOME=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
    export JAVA_HOME
fi
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$state/sdk}}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
tools="$ANDROID_HOME/cmdline-tools/12.0"
if [[ ! -x "$tools/bin/sdkmanager" ]]; then
    fetch 'https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip' \
        2d2d50857e4eb553af5a6dc3ad507a17adf43d115264b1afc116f95c92e5e258
    unzip -q "$tmp/archive" -d "$tmp/tools"
    mkdir -p "$ANDROID_HOME/cmdline-tools"
    mv "$tmp/tools/cmdline-tools" "$tools"
fi
export PATH="$JAVA_HOME/bin:$tools/bin:$ANDROID_HOME/platform-tools:$PATH"
# sdkmanager exits when all prompts are answered, causing yes to receive SIGPIPE.
set +o pipefail
yes | sdkmanager --sdk_root="$ANDROID_HOME" --licenses >/dev/null
set -o pipefail
sdkmanager --sdk_root="$ANDROID_HOME" 'platforms;android-35' 'build-tools;35.0.0' 'platform-tools'
{
    printf 'export JAVA_HOME=%q\n' "$JAVA_HOME"
    printf 'export ANDROID_HOME=%q\n' "$ANDROID_HOME"
    printf 'export ANDROID_SDK_ROOT=%q\n' "$ANDROID_HOME"
    echo 'export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/12.0/bin:$ANDROID_HOME/platform-tools:$PATH"'
} > "$state/env.sh"

./gradlew --version
./gradlew --no-daemon :app:assembleDebug
