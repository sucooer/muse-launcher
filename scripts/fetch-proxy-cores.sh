#!/usr/bin/env bash
# 下载内置代理核心（官方 release + SHA-256 核对），产物不进 git。
# - MetaCubeX/mihomo v1.19.35（GPL-3.0，全文见 docs/licenses/mihomo-GPL-3.0.txt，
#   源码 https://github.com/MetaCubeX/mihomo/tree/v1.19.35 ）：官方 Android
#   arm64-v8 / amd64 PIE 可执行文件，放 jniLibs/<abi>/libmihomo.so
#   （Android 只允许从 nativeLibraryDir 执行，legacy packaging 解压）。
#   1.8.0 起替代 Xray：file provider 通吃 Clash YAML / 明文 URI 列表 /
#   Base64 订阅，ss/trojan/hysteria2/tuic/anytls 等协议与订阅选节点都
#   交给核心，应用只生成配置骨架 + 调本机控制器 API。
#   注意：官方 Android 构建是 API 34 目标（ELF .note.android.ident），
#   本应用 minSdk 29——API 29..33 设备上能否运行未验证（Go 静态二进制
#   通常不依赖高版本 libc 符号，但没有真机证据）；用户机 sdk37 无此问题。
# - heiher/hev-socks5-tunnel 2.21.0（MIT）：官方 AAR，TUN -> SOCKS5
set -euo pipefail
cd "$(dirname "$0")/.."
CACHE="${PROXY_CORE_CACHE:-.proxy-cores}"
# 与 app/build.gradle 里 fetchProxyCores 的 onlyIf 标记保持一致：标记不符
# 就重新拉取，防止旧核心（Xray 时代的 libxray.so）残留在 jniLibs 里被打包。
CORE_VERSION="mihomo-v1.19.35+hev-2.21.0"
mkdir -p "$CACHE" app/libs app/src/main/jniLibs/arm64-v8a app/src/main/jniLibs/x86_64

fetch() { # url file sha256
  if [ ! -f "$CACHE/$2" ] || ! echo "$3  $CACHE/$2" | sha256sum -c - >/dev/null 2>&1; then
    curl -fL --retry 3 -o "$CACHE/$2.tmp" "$1"
    mv "$CACHE/$2.tmp" "$CACHE/$2"
  fi
  echo "$3  $CACHE/$2" | sha256sum -c -
}

# SHA-256 为 2026-12-14 调研时对官方 release 资产实测（.gz 本体）
fetch https://github.com/MetaCubeX/mihomo/releases/download/v1.19.35/mihomo-android-arm64-v8-v1.19.35.gz \
  mihomo-android-arm64-v8-v1.19.35.gz e4392f29e9f9858772570c5bac5e5e21d64e8cd7794759c2fdffad17a3201824
fetch https://github.com/MetaCubeX/mihomo/releases/download/v1.19.35/mihomo-android-amd64-v1.19.35.gz \
  mihomo-android-amd64-v1.19.35.gz b1ebbd021eef483d04395cd51178ac2e875f31aeabb6325fbcc9bed852f21692
fetch https://github.com/heiher/hev-socks5-tunnel/releases/download/2.21.0/hev-socks5-tunnel.aar \
  hev-socks5-tunnel.aar 1bbdf035cf1185bcff63a3c8396b4949cff8cf385023d3f4d16dff786902ad34

# APK 去 Xray：旧 jniLibs 残留必须删，标记校验挡不住多出来的文件
rm -f app/src/main/jniLibs/arm64-v8a/libxray.so app/src/main/jniLibs/x86_64/libxray.so
gzip -dc "$CACHE/mihomo-android-arm64-v8-v1.19.35.gz" > app/src/main/jniLibs/arm64-v8a/libmihomo.so
gzip -dc "$CACHE/mihomo-android-amd64-v1.19.35.gz" > app/src/main/jniLibs/x86_64/libmihomo.so
chmod 755 app/src/main/jniLibs/arm64-v8a/libmihomo.so app/src/main/jniLibs/x86_64/libmihomo.so
cp "$CACHE/hev-socks5-tunnel.aar" app/libs/hev-socks5-tunnel.aar
echo "$CORE_VERSION" > .proxy-core-version
echo "proxy cores ready ($CORE_VERSION)"
