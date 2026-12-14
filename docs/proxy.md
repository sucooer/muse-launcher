# 代理：认证桥接、全局代理、VPN

## 为什么需要内置核心
WebView 的 ProxyController 只接受无认证 http/socks 地址，带账密会被忽略，
更不支持 vless/vmess。因此认证 http/https/socks5、vless、vmess 都先桥接到
本机无认证 mixed 口 `127.0.0.1:1081`（按首字节分流到核心 SOCKS5 1082 / HTTP 1083），
由内置核心出站。无认证的账号代理仍直连原样（Clash 本地口不受影响）。

## 优先级
本应用模式：账号代理 > 全局代理（全局设置，留空不运行，填了打开应用自动运行，
由没填账号代理的账号共用）> 直连。填了账号代理就优先用账号的，没填才走全局；
全局代理一律走核心，原生下载/更新/插件同规则。全手机 VPN 模式下统一走全局代理
（单核心），账号代理不生效。核心起不来时 fail-closed（指向本机口），不悄悄直连。

## 支持
- http / https / socks5，可带 `user:pass@`（百分号编码、IPv6）
- vless:// Reality、ws+tls、grpc、httpupgrade、xhttp、tcp（含公网明文
  security=none）；参数键名大小写不敏感，认 serverName/peer、tls=1、
  splithttp、pcs/vcn/ech/pqv 等常见别名。allowInsecure 不输出（上游
  v26.2.6 已移除，输出会导致核心起不来；自签证书改用 pcs 固定证书）
- vmess:// ws+tls 等（base64 JSON）
- SOCKS4 内置核心不支持，全局填了会明确报错（账号无认证 socks4 仍按旧路直连）

## 范围
- 本应用：WebView + 原生网络走 127.0.0.1:1081
- 全手机 VPN/TUN：VpnService + hev-socks5-tunnel -> 核心 SOCKS5 口；
  本应用排除在 TUN 外防回环（应用内仍走 mixed 口），DNS 1.1.1.1 经代理。
  首次需要系统 VPN 授权；未授权退回本应用模式。

## 凭据与日志
全局链接整条用 Android Keystore AES/GCM 加密落盘。测试代理写
`files/diag/proxy-diag.log`，只记协议/主机/端口/结果，绝不记密码、UUID、完整链接。
核心配置在应用私有目录并收紧权限。

## 核心来源
`scripts/fetch-proxy-cores.sh` 按固定版本与 SHA-256 拉取官方 release：
XTLS/Xray-core v26.6.27（MPL-2.0，Android arm64/amd64；故意固定在此版：
上游 v26.7.11 起配置校验直接禁止公网明文 VLESS 且无逃生口，v26.6.27 是
禁止之前的最后一版，Reality/ws/grpc/httpupgrade/xhttp/mlkem768 都在，
见脚本注释）、
heiher/hev-socks5-tunnel 2.21.0（MIT，官方 AAR）。二进制不进 git；
因此 APK 只含 arm64-v8a / x86_64，体积比纯 Java 版明显增大。
