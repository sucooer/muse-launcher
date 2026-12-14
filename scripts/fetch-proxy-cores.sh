#!/usr/bin/env bash
# 下载内置代理核心（官方 release + SHA-256 核对），产物不进 git。
# - XTLS/Xray-core v26.6.27（MPL-2.0）：Android arm64 / amd64 可执行文件，
#   放 jniLibs/<abi>/libxray.so（Android 只允许从 nativeLibraryDir 执行）。
#   版本是故意固定的，不要随手升级：上游自 v26.7.11 起在配置校验里直接
#   禁止公网明文 VLESS（"vless without TLS or other encryption is
#   prohibited unless the server address is a private IP or domain"，
#   infra/conf/xray.go），无配置逃生口，security=none 的公网节点核心
#   直接 exit=23 起不来（2026-12-14 真机 v26.11.9 复现）。v26.6.27 是
#   禁止之前的最后一版官方 release（GitHub 标 prerelease，上游常规节奏），
#   源码核实无此校验，且 Reality / ws / grpc / httpupgrade / xhttp /
#   VLESS Encryption (mlkem768) 都在。升级前必须先确认明文 VLESS 还能起。
# - heiher/hev-socks5-tunnel 2.21.0（MIT）：官方 AAR，TUN -> SOCKS5
set -euo pipefail
cd "$(dirname "$0")/.."
CACHE="${PROXY_CORE_CACHE:-.proxy-cores}"
# 与 app/build.gradle 里 fetchProxyCores 的 onlyIf 标记保持一致：
# 标记不符就重新拉取，防止旧版 libxray.so 残留在 jniLibs 里被直接打包。
CORE_VERSION="xray-v26.6.27+hev-2.21.0"
mkdir -p "$CACHE" app/libs app/src/main/jniLibs/arm64-v8a app/src/main/jniLibs/x86_64

fetch() { # url file sha256
  if [ ! -f "$CACHE/$2" ] || ! echo "$3  $CACHE/$2" | sha256sum -c - >/dev/null 2>&1; then
    curl -fL --retry 3 -o "$CACHE/$2.tmp" "$1"
    mv "$CACHE/$2.tmp" "$CACHE/$2"
  fi
  echo "$3  $CACHE/$2" | sha256sum -c -
}

# SHA-256 取自官方 release 的 .dgst 文件，并与 GitHub API asset digest 核对一致
fetch https://github.com/XTLS/Xray-core/releases/download/v26.6.27/Xray-android-arm64-v8a.zip \
  Xray-android-arm64-v8a.zip 9621d72c2f706f47d7bc3c79b5326c12aa29d29013beada1c60df84ff8fe3a0f
fetch https://github.com/XTLS/Xray-core/releases/download/v26.6.27/Xray-android-amd64.zip \
  Xray-android-amd64.zip 7dbbab7e39042840ad8fd0ca07914fa333dfbeb6dfd11c5b36fc7c83896faebd
fetch https://github.com/heiher/hev-socks5-tunnel/releases/download/2.21.0/hev-socks5-tunnel.aar \
  hev-socks5-tunnel.aar 1bbdf035cf1185bcff63a3c8396b4949cff8cf385023d3f4d16dff786902ad34

python3 - "$CACHE" <<'PY'
import sys, zipfile, pathlib
cache = pathlib.Path(sys.argv[1])
for z, abi in [("Xray-android-arm64-v8a.zip", "arm64-v8a"),
               ("Xray-android-amd64.zip", "x86_64")]:
    with zipfile.ZipFile(cache / z) as f:
        data = f.read("xray")
    out = pathlib.Path(f"app/src/main/jniLibs/{abi}/libxray.so")
    out.write_bytes(data)
    out.chmod(0o755)
PY
cp "$CACHE/hev-socks5-tunnel.aar" app/libs/hev-socks5-tunnel.aar
echo "$CORE_VERSION" > .proxy-core-version
echo "proxy cores ready ($CORE_VERSION)"
