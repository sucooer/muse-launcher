# 代理：认证桥接、订阅、全局代理、VPN

## 为什么需要内置核心
WebView 的 ProxyController 只接受无认证 http/socks 地址，带账密会被忽略，
更不支持 vless 等协议。因此认证 http/https/socks5 与核心协议、订阅节点
都先桥接到本机无认证 mixed 口 `127.0.0.1:1081`（mihomo mixed 同时收
SOCKS5/HTTP），由内置核心出站。无认证的账号代理仍直连原样（Clash 本地口
不受影响）。控制器 API 只在 `127.0.0.1:19090`、每次启动随机 secret，
仅供应用自己判就绪与选节点。

## 优先级
本应用模式：账号当前选中 > 全局当前选中（全局设置，当前非空时打开应用自动
运行，由没启用账号代理的账号共用）> 直连。全局/每个账号/合并池的手动链接
与订阅选择分开保存（ProxySources），UI 三按钮切当前来源（手动/订阅/不
使用），切换不丢另一份；旧单字段数据按内容迁移（sub:// 进订阅引用）。
全局代理一律走核心，原生下载/更新/插件同规则。全手机 VPN 模式下统一走全局代理
（单核心），账号代理不生效。核心起不来、订阅无缓存或节点缺失时 fail-closed
（停核心、指向本机口并报可读原因），不悄悄直连，也不让旧节点顶替。

## 支持
协议本体由 mihomo 的 file provider 解析，应用只做校验与规范化：
- http / https / socks5，可带 `user:pass@`（百分号编码、IPv6、无 scheme
  旧格式；输出 YAML 保真含 `:`/`@` 的密码，https 保持证书校验）
- vless（Reality/ws/grpc/httpupgrade/xhttp/tcp，含明文）、vmess（base64
  JSON 与 AEAD URI）、ss、ssr、trojan、hysteria、hysteria2/hy2、tuic、anytls
- 订阅节点 `sub://<id>/<节点名>`：Clash YAML 缓存复制进核心工作目录后
  按名选节点；明文/Base64 URI 列表抽该节点单链接（无名/重名合成名与
  核心不一致，整份喂核心会选不到）
- 已知核心行为：vless/vmess URI 的 `allowInsecure` 被 mihomo 转换丢弃，
  自签证书节点请用订阅 YAML 的 `skip-cert-verify`
- SOCKS4 内置核心不支持，全局填了会明确报错（账号无认证 socks4 仍按旧路直连）

## 范围
- 本应用：WebView + 原生网络走 127.0.0.1:1081
- 全手机 VPN/TUN：VpnService + hev-socks5-tunnel -> 核心 mixed 口
  （SOCKS5，含 UDP；节点是否支持 UDP 看日志 nodeUdp，http 节点无 UDP）；
  本应用排除在 TUN 外防回环（应用内仍走 mixed 口），DNS 1.1.1.1 经代理。
  首次需要系统 VPN 授权；未授权退回本应用模式。

## 节点延迟
订阅节点列表可「测延迟」：临时独立 mihomo 实例（零入站、随机控制器）
并发测全部节点到 generate_204，不碰正在用的主核心与节点；结果按订阅+
节点名保存，订阅更新自动失效。详见 `docs/node-delay.md`。

## 凭据与日志
全局链接整条用 Android Keystore AES/GCM 加密落盘，核心协议链接一律按带
凭据处理。日志只记协议/主机/端口或订阅名/节点名与结果，绝不记密码、UUID、
完整链接、订阅 URL、控制器 secret（mihomo 转换失败会回显整条链接，输出
先脱敏再进日志）。核心配置与 provider 在应用私有目录并收紧权限。

## 核心来源与许可证
`scripts/fetch-proxy-cores.sh` 按固定版本与 SHA-256 拉取官方 release：
- MetaCubeX/mihomo v1.19.35（GPL-3.0），官方 Android arm64-v8 / amd64
  构建，未修改。源码：https://github.com/MetaCubeX/mihomo/tree/v1.19.35
  Release：https://github.com/MetaCubeX/mihomo/releases/tag/v1.19.35
  许可证全文：`docs/licenses/mihomo-GPL-3.0.txt`（应用内副本在
  `app/src/main/assets/licenses/mihomo-GPL-3.0.txt`）。
  注意官方 Android 构建目标 API 34，本应用 minSdk 29，API 29..33
  设备上核心能否运行未验证。
- heiher/hev-socks5-tunnel 2.21.0（MIT，官方 AAR）。

二进制不进 git；APK 只含 arm64-v8a / x86_64，体积比纯 Java 版明显增大。
