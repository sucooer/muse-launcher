#!/usr/bin/env bash
set -euo pipefail

# Offline: JDK 17, Android SDK 34, cached app dependencies, .NET 8 SDK and both checkouts.
# Set IOS_ROOT to exercise Swift as a relay too (Swift 5.10+, zlib headers on Linux).
# Usage: scripts/check-workspace-interop.sh [path/to/muse-launcher-windows]
root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
windows=${1:-$root/../muse-launcher-windows}
fixtures=$root/scripts/workspace-interop
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
cache=${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1
jars=("$cache"/org.json/json/20231013/*/json-20231013.jar)
json=${JSON_JAR:-${jars[0]}}
android=${ANDROID_JAR:-$sdk/platforms/android-34/android.jar}
for file in "$android" "$json"; do
    [[ -f $file ]] || { echo "Missing dependency: $file" >&2; exit 2; }
done
export PATH="$PATH:$HOME/.dotnet" DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_NOLOGO=1
work=$(mktemp -d "${TMPDIR:-/tmp}/muse-interop.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/classes" "$work/net" "$work/offline"

# LocaleHelper is a compile-time dependency of the Android store graph.
unzip -p "$cache"/androidx.appcompat/appcompat/1.7.0/*/appcompat-1.7.0.aar classes.jar > "$work/appcompat.jar"
unzip -p "$cache"/androidx.core/core/1.13.1/*/core-1.13.1.aar classes.jar > "$work/core.jar"
javac -encoding UTF-8 -d "$work/classes" -cp "$json:$android:$work/*" \
    -sourcepath "$root/app/src/main/java" "$fixtures/WorkspaceInterop.java"
cp "$fixtures"/{Interop.csproj,Program.cs} "$windows/src/MuseLauncher.Core/"{SharedSpaceStore,WorkflowEngine}.cs "$work/net/"
dotnet restore "$work/net/Interop.csproj" --source "$work/offline" -p:NuGetAudit=false
dotnet build "$work/net/Interop.csproj" --no-restore --nologo -v:q

jvm() { java -cp "$work/classes:$json:$android" com.seekstars.muselauncher.WorkspaceInterop "$@"; }
net() { dotnet "$work/net/bin/Debug/net8.0/Interop.dll" "$@"; }
roundtrip() {
    local base=$work/$1-$2-$3
    mkdir "$base"
    "$1" "$base/seed" 10
    "$2" "$base/relay" 20 "$base/seed.musespace.zip"
    "$3" "$base/return" 30 "$base/relay.musespace.zip"
    jvm verify "$base"
    echo "PASS $1 -> $2 -> $3: files, account mapping, workflow, duplicate import"
}
roundtrip jvm net jvm
roundtrip net jvm net

if [[ -n ${IOS_ROOT:-} ]]; then
    core=$IOS_ROOT/Packages/MuseCore/Sources/MuseCore
    swiftflags=()
    if [[ $(uname -s) == Linux ]]; then
        swiftflags+=(-I "$fixtures/linux")
    fi
    swiftc "${swiftflags[@]}" "$core/MiniZip.swift" "$core/SharedSpaceStore.swift" \
        "$fixtures/WorkspaceInterop.swift" -o "$work/ios"
    ios() { "$work/ios" "$@"; }
    roundtrip jvm ios net
    roundtrip net ios jvm
fi
