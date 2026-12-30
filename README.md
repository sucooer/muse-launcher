# Muse Launcher · Muse 多账号启动器

<p align="center">
  <a href="#简体中文">简体中文</a> · <a href="#english">English</a>
  <br>
  <strong>多端版本 / Platforms:</strong>
  Android（当前） · <a href="https://github.com/seekstars306/muse-launcher-windows">Windows 版</a> · <a href="https://github.com/seekstars306/muse-launcher-ios">iOS 原生版</a> · <a href="https://github.com/seekstars306/muse-launcher-plugins">插件市场</a>
</p>

<p align="center">
  <img src="docs/screenshots/main.png" width="270" alt="Muse Launcher 主界面 / Main Screen">
</p>

<p align="center">
  <a href="../../releases"><img src="https://img.shields.io/badge/Release-v1.9.5-blue" alt="Release v1.9.5"></a>
  <img src="https://img.shields.io/badge/Android-10%2B-green" alt="Android 10+">
  <img src="https://img.shields.io/badge/System%20WebView-115%2B-orange" alt="System WebView 115+">
  <img src="https://img.shields.io/badge/Language-%E4%B8%AD%E6%96%87%20%7C%20English-purple" alt="Bilingual">
</p>

---

<a id="简体中文"></a>
## 简体中文

**把 muse.ai 网页版变成一个真正的 Android 应用**：每个账号一个完全隔离的运行环境、每个账号可配独立代理、支持全屏沉浸浏览与中英双语切换。原生壳 + WebView，轻量无广告、无任何数据上报。

> **Muse Launcher Plus（本 fork）**：与原版并行的独立应用（包名 `io.muselauncher.plus`，固定签名，可覆盖升级）。Plus 在原版基础上加入内置 mihomo 核心与订阅（VLESS/VMess/SS/Trojan/Hysteria2 等，账号代理 > 全局代理 > 直连，全手机 VPN 模式走全局）、玻璃底部 Dock（未读角标、头像取色胶囊、额度环）、合并池与启动自愈。v1.9.5 合并上游 v1.7.1：休眠组、角色头像同步、抽屉周额进度条/刷新日/剩余词元、鸿蒙兼容模式、返回导航策略与本地代理中继（普通 http/socks 代理走中继，核心类链接仍走 mihomo）。

> 📱 **其他平台**：[Windows 桌面版](https://github.com/seekstars306/muse-launcher-windows) · [iOS 原生版（iPhone / iPad）](https://github.com/seekstars306/muse-launcher-ios) · [官方插件市场](https://github.com/seekstars306/muse-launcher-plugins)

### ✨ 为什么需要它

在桌面放一个 muse.ai 的「网页快捷方式」，点开是浏览器标签页：单账号、无隔离、切换登录要反复登出登入。

Muse Launcher 用 AndroidX WebView 的 **Multi-Profile** 能力，给每个账号一套**完全独立**的 Cookie / localStorage / 存储空间：

- 账号之间互不串数据，像一台手机开了 N 个互不相通的分身；
- 登录状态持久保留，切回来还是登录态；
- 每个账号可以走**不同的代理出口**，适配多账号运营场景。

### 📱 功能一览

| 功能 | 说明 |
|---|---|
| 🛠️ 代理中继与额度看板（v1.7.1） | 内置本地代理转发层（原生支持**带账密 SOCKS5 / HTTP / HTTPS**、断网/切 VPN 自动重连与 407 失效代理精准诊断/一键直连）、抽屉展开态**周额进度条 + 刷新日期 + 剩余词元（xxxB）**、**休眠组**（移入即离线并隐藏防误触，完整保留登录态，点「启用」一键恢复上线）、Muse 角色头像/名称手动一键同步、全屏返回键优先网页后退、鸿蒙 6 / 旧版 WebView 兼容模式 |
| 🧩 扩展插件市场（v1.7.0） | 主程序保持零内置游戏，支持接入官方 [muse-launcher-plugins](https://github.com/seekstars306/muse-launcher-plugins) 在线商店与本地 `.zip` 导入；16:9 实机封面图、PC / 手机平台兼容性徽标与筛选、本地离线缩略图缓存，以及隔离沙箱 Bridge v1（Muse 燃料桥接 + 本地存储 + 语音识别） |
| 🔗 合并会话 / 联合工作组（v1.6.0 · 初步测试） | 将多个隔离账号合并为一个统一工作组：**周额最优先自动无感切号**（全员周额耗尽前绝不偷偷扣余额，全耗尽后弹窗确认再切余额模式）、**跨号图文 / 250MB 视频流式无缝续聊**（双缓冲切换 + 原生风格上下文缝合 + 临时媒体阅后即焚）、**统一原生对话列表**（支持新旁聊/已有旁聊直接打开、成员变动导致失效会话可见并可一键恢复）、**与普通账号齐平的完整配置**（头像/名称/代理/标签/桌面快捷方式）与极简零滑动顶栏。*该功能经初步测试，使用中如有问题欢迎通过 Issue 反馈。* |
| 🔐 多账号完全隔离 | 优先使用系统原生多 Profile 隔离（秒切不重载、支持并发后台）；不支持多 Profile 的系统（如鸿蒙卓易通或旧版 WebView）自动启用进程级独立目录隔离，防止串号与联动退登；另在全局设置提供手动「强隔离模式」用于排查特定机型的切号登录报错 |
| ↕️ 账号拖动排序（v1.6.0） | 抽屉长按拖动排序，同时支持菜单「调整位置」（上移 / 下移 / 置顶 / 置底），顺序持久保存（感谢 [@does00](https://github.com/does00)） |
| 🌍 多语言支持（v1.5.1） | 全局设置支持切换 **跟随系统 / 简体中文 / English**，原生界面与 WebView 语言同步生效 |
| 🌐 每账号独立代理 | 支持 `http` / `https` / `socks5`（可带认证）、`vless` / `vmess`（凭据以 Android Keystore AES/GCM 加密落盘）；本应用模式下账号代理优先于全局代理，切换账号即时生效 |
| 📡 代理测活与出口 IP | 一键测试代理连通性（10 秒超时，显示耗时、**协议与出口 IP / 国家**），**测活通过才允许保存** |
| 🔌 Clash 端口探测 | 自动扫描本机 Clash 端口 `7890–7899` 并逐口判定 HTTP / SOCKS5 协议，一键填入 |
| 💾 账号备份导出 / 导入（v1.6.0） | 全局设置支持 JSON 备份与恢复（默认不含代理账密，显式勾选才包含；导入按 ID 原地更新避免重复建号） |
| 🟢 登录状态识别 | 基于 muse.ai 登录会话 cookie 判断，匿名访问不会误判为已登录 |
| 🔍 搜索过滤 | 抽屉顶部搜索框，按**名称 + 标签**实时过滤列表和侧栏头像 |
| 🖼️ 图片头像 | 头像除 1–2 字符 / Emoji（自适应单行不截断）外，支持上传**图片或 SVG**（PNG / JPG / WebP / SVG，自动居中裁方存储） |
| 📌 桌面快捷方式 | 每个账号可在桌面创建独立快捷方式，**按侧栏命名显示账号头像图标**，点击直达该账号并自动全屏 |
| 🌗 日夜模式联动 | 侧栏与抽屉一键切换日间 / 夜间模式，**原生界面与 muse.ai 网页实时同步**并持久化 |
| ↩️ 外部页一键回 Muse | 在聊天中点外链跳转到非 muse.ai 网页时，自动浮出可拖动「返回 Muse」按钮，一键回到原对话 |
| 🎙️ 语音通话权限直通 | 应用获得系统麦克风权限后直接放行 muse.ai 语音通话，不再受浏览器站点权限拦截 |
| ⛶ 全屏沉浸与视频全屏 | 隐藏侧栏全屏浏览（左缘右滑或返回键唤回），并支持网页视频真全屏播放 |
| ⬇️ 媒体下载与自定义目录 | 支持 `blob:` / `data:` / `http(s):` 流式分块下载；默认自动归档到相册（`Pictures/Muse`、`Movies/Muse`）或 `Download/Muse`，支持自定义下载目录、实时进度/取消悬浮卡及长按图片保存 |
| 🔄 应用内一键在线更新 | 直接对接 GitHub Releases（自动复用账号代理），24 小时静默检查或手动检查，支持应用内流式下载、`.sha256` 完整性校验与自动拉起安装 |
| ⚙️ 统一全局设置 | 集中管理外观主题、界面语言、自动审批分级、主任务面板、默认下载目录与版本更新，精简抽屉底部功能区布局 |
| 🤖 4 档自动审批助手 | 默认关闭。L1 仅当前页，L2 在前台检查已加载账号，L3 内置 Muse 原生加密协议引擎（Noise-XX + Protobuf），由前台服务独立调度，页面关闭或回收后也可继续处理普通网站单次访问审批（支持每账号独立代理）；不支持原生通道时自动回退网页兼容，不点击页面按钮。详见[原生与独立审批说明](docs/approval-gateway.md)。已授权的互联组独立生效。 |
| 📋 跨账号主任务面板 | 面板入口、历史保存和系统通知独立设置。确认打开对应会话后标为已读，不自动删除；暂停保存期间的任务不会在恢复时补存。 |
| 账号概览与工作台 | 按重置时间、登录状态等筛选缓存信息，不唤醒休眠账号。可收藏回复、搜索和归档本地副本，勾选记忆卡并预览模板。 |
| 双号对比与复核 | 内置纯文字双号对比，支持选段后交给第二个账号复核、单独重试、取消及导出 Markdown。 |
| 快捷提问 | 系统分享文字后可选账号、编辑并通过旁聊发送。分享单张 JPG、PNG、GIF 或 WebP（最多 8 MiB）时先预览，确认后填入目标网页草稿，由用户核对发送。附件失败不会改发纯文字。 |
| 离线项目迁移 | 在共享空间导出或导入 `.musespace.zip`，预览冲突并手动选择本机账号。项目归档不用于迁移账号登录态。 |
| ⚡ 低资源占用 | 按设备内存动态控制 WebView 上限（2–3 个）、普通后台延迟 3 分钟回收非当前账号（L3 仅回收已验证原生通道且无任务或其他依赖的闲置页）、空闲暂停 JS 定时器（保护语音通话与下载）、任务探针闲置零轮询、R8 精简构建 |
| 📎 附件上传与空间支持 | 附件上传支持多选与 `ClipData` 解析、拍照临时文件自动清理，完整支持空间 iframe |
| 🕵️ UA 伪装 | 去除 WebView 标识，避免 muse.ai 误判为移动端而跳转应用商店 |
| 🧰 adb 自动化接口 | 提供一组 `am start` 参数，方便脚本批量管理账号 / 配置代理 |

### 🖼️ 界面预览

| 多账号抽屉（搜索过滤中） | 账号配置（头像 / 名称 / 代理 / 标签） | 全屏模式 |
|:---:|:---:|:---:|
| <img src="docs/screenshots/drawer.png" width="240"> | <img src="docs/screenshots/config.png" width="240"> | <img src="docs/screenshots/fullscreen.png" width="240"> |

### 📦 安装

1. 前往 [**Releases**](../../releases) 页面下载最新 `muse-launcher-plus-1.9.5-release.apk`；
2. 直接安装（需允许「安装未知来源应用」）；
3. 系统要求：
   - Android 10（API 29）及以上；
   - 系统 WebView ≥ 115（多账号隔离依赖；版本过旧时启动会提示先更新 WebView）。

### 🚀 快速上手

1. **添加账号**：点侧栏底部或抽屉里的 ➕，会新建一个独立无痕环境并自动打开 muse.ai；
2. **登录**：在页面里正常登录即可，登录态会持久保留在该账号的隔离环境中；
3. **配置账号**：抽屉里点某账号的 ⚙️ 进入配置页，可设置头像（文字或上传图片 / SVG）、名称、代理、标签；
4. **切换账号**：点侧栏头像或抽屉行即切，切换时会先应用该账号的代理；
5. **切换语言**：抽屉底部打开「全局设置」→「界面语言」，可选 `跟随系统` / `简体中文` / `English`；
6. **桌面快捷方式**：配置页底部「创建快捷方式」，系统弹窗确认后桌面出现该账号的图标，点击直达并全屏；
7. **删除账号**：抽屉里点 🗑️ 二次确认后删除，会同时清掉该账号的全部隔离数据，桌面快捷方式一并失效置灰。

#### 配置代理

在配置页的「代理」卡片中填入代理地址，支持以下格式：

```text
127.0.0.1:7890
http://127.0.0.1:7890
http://用户名:密码@1.2.3.4:3129
socks5://127.0.0.1:1080
```

- 点 **探测**：自动扫描本机 Clash 端口 `7890–7899` 并逐口判定 HTTP / SOCKS5 协议后填入；
- 点 **测活**：临时应用该代理访问探针地址，返回「连接成功（耗时）· 协议 · 出口 IP（国家）/ 失败原因 / 超时」；
- 本应用模式下**账号代理 > 全局代理 > 直连**：填了账号代理就优先用账号的，留空才走全局代理，全局也留空才跟随系统网络（系统开了 VPN/TUN 时即走 TUN）；全手机 VPN 模式下统一走全局代理（单核心），账号代理不生效；
- 保存前会自动测活，**测活不通过的代理不会被保存**。

### 🤖 adb 自动化接口（仅 Debug 构建生效）

```bash
adb shell am start -n io.muselauncher.plus/com.seekstars.muselauncher.MainActivity \
  --el open_config 3 \
  --es proxy_preset 'http://user:pass@1.2.3.4:3129' \
  --ez proxy_save true
```

常用参数：`--ez show_drawer true`、`--el start_account <id>`、`--ez fullscreen true/false`、`--ez dark_theme true/false`、`--el open_config <id>`、`--es proxy_preset '<url>'`、`--ez proxy_autotest true`、`--ez proxy_save true`、`--es search_query '<kw>'`、`--ez add_account true`、`--el del_account <id>`、`--ez dump_auth true`。

### 🛠️ 本地构建

```bash
# 要求：JDK 17，Android SDK（compileSdk 34）
./gradlew testDebugUnitTest
./gradlew assembleRelease   # 输出 app/build/outputs/apk/release/
./gradlew assembleDebug
```

#### 离线项目迁移回归

需要相邻的 `muse-launcher-windows` 源码、已缓存的 Gradle 依赖和 .NET 8 SDK。可选的 Swift 路径需安装 Swift 5.10+，Linux 还需 zlib 开发头文件。测试在临时目录内创建项目，不读取本机账号。

```bash
scripts/check-workspace-interop.sh
IOS_ROOT=../muse-launcher-ios scripts/check-workspace-interop.sh
```

脚本逐字节比较笔记、二进制附件和节点输出，检查绑定账号、引用重建、旧租约清除及重复导入跳过。设置 `IOS_ROOT` 时同时验证 Android 经 Swift 到 Windows，以及反向迁移。

#### 账号隔离引擎与「强隔离模式」说明

可在「全局设置 → 账号隔离引擎」查看当前隔离模式与 WebView 内核信息：

- **普通安卓设备（支持多 Profile 隔离，推荐默认关闭强隔离）**：默认使用系统原生 `Multi-Profile` 隔离，账号秒切不重载，完整支持多账号后台并发、联合工作组与 L2/L3 后台审批。**正常使用无需开启「强隔离模式」**。
- **鸿蒙卓易通 / 旧版系统 WebView（不支持多 Profile）**：启动器会自动检测并启用**进程级独立目录隔离**，为每个账号分配独立数据目录，避免多账号共用默认目录导致串号或退出联动掉线，**无需手动开启强隔离**。
- **何时手动开启「强隔离模式」**：仅在支持多 Profile 的设备上，若遇到切号后反复出现登录验证异常（如 `Confirmation Failed`、凭据或缓存冲突）时，可手动开启「强隔离模式」强制按账号目录隔离作为排查与兜底方案。
- **强隔离模式注意事项**：
  1. 切换账号时会重启隔离进程并重新加载页面，速度慢于多 Profile 秒切；
  2. 后台自动审批（L2/L3）在独立目录模式下仅覆盖当前活动账号；
  3. 独立目录模式与多 Profile 模式的数据目录相互独立，切换引擎不会自动迁移登录态（关闭强隔离切回多 Profile 后，原有的多 Profile 登录态仍在）。

#### L3 后台审批

在「全局设置 → 自动审批助手」选择 L3 并确认。L3 只对明确提供「允许一次」的普通网站访问提交单次决定；需要输入、支付、结账、凭据、命令或无法识别的请求请手动处理。已授权的 Muse 互联组沿用独立策略。

- **默认安装包（内置 Muse 原生协议）**：已登录的普通 Muse 账号可直接通过本机加密通道（HTTPS 引导 + WebSocket `/v1/noise` Noise-XX + Protobuf Sentinel RPC）在后台轮询并审批，不点击页面按钮。支持当前页原子交接、回收非当前页后继续运行、零 WebView 冷启动多账号并发，以及每账号独立代理（经本地中继转发，不绕过代理直连）。普通关闭主界面后，只要前台服务存活且会话有效，原生账号仍可继续运行；不支持原生通道（如 CVM）或用户手动关闭单账号原生开关时，自动使用已加载页面的网页兼容模式。详见[原生协议架构、故障恢复与验收](docs/approval-gateway.md)。
- **可选自定义适配服务**：若在构建时额外配置 `-PMUSE_APPROVAL_BASE_URL` 与 `-PMUSE_APPROVAL_CLIENT_ID`，也可为指定账号走设备码 OAuth + HTTPS 网关适配器；未配置时默认全部走上述内置 Muse 原生协议。
- **保护现有功能**：语音通话、录音、互联和文件传输需要的页面保留网页路径，禁止回收。代理账号不自动改为直连，休眠账号不参与调度。
- **停止和恢复**：原生通道检测到登录真正失效时暂停该账号，网页重新登录后自动恢复，也可在设置中点「恢复当前账号的网页审批」或按账号取消勾选「为当前账号启用原生协议审批（关闭或回收页面后继续运行）」。从最近任务划掉应用、强行停止或进程终止后不保证继续。点服务通知中的「关闭自动审批」可降回 L0，也可在全局设置关闭。

熄屏后审批暂停时，可在「全局设置 → 自动审批助手 → L3」下点「打开省电设置」。在本应用的「应用信息」中，小米、Redmi、POCO 可选「省电策略 → 无限制」，其他安卓机型可在「电池」中查看「允许后台使用」或「不受限制」。调整可能增加耗电，属于可选操作，不需要授予「后台弹出界面」权限。关闭 L3 不会改回系统的省电设置。

#### L3 离线验收（仅开发测试）

普通用户不需要 QA 包。以下脚本仅适用于已解锁、无账号的专用测试设备，使用独立包名 `com.seekstars.muselauncher.qa`，不替换正式版。脚本只操作指定序列号，会安装 QA 主包与测试包、授予 QA 通知权限，在测试期间熄屏，结束时唤醒屏幕，不会自动解锁。

```bash
./gradlew -PtestBuildType=qa assembleQa assembleQaAndroidTest
scripts/check-background-approval.sh SERIAL --screen-off-seconds 210
```

- **离线与本地回环**：JVM 单元测试（`NoiseXXCryptoTest`、`MuseNoiseProtobufTest`、`MuseGatewayClientIntegrationTest`）与 Android 仪器测试（`MuseNativeApprovalRuntimeTest`、`BackgroundApprovalRuntimeTest`、`ActiveWebViewProtectionTest`）分别验证 X25519 / Noise-XX 向量、Protobuf 分片、本地回环 HTTPS+WSS+代理引导、WebView 回收与界面销毁后持续审批、零页面多账号并发以及语音/互联/下载保护。
- **真实联调与真机熄屏另测**：上述本地回环与模拟器测试不能替代真实 `muse.ai` 线上服务端及实体手机长时间熄屏测试。请按[真实账号验收步骤](docs/approval-gateway.md#真实账号验收)在真机上核对真实账号的审批结果与任务推进。

### 🔒 隐私与免责声明

- 应用**不包含任何统计、上报或第三方 SDK**（仅 AndroidX WebKit / AppCompat 与 AndroidSVG）；
- 系统备份已禁用（`allowBackup=false`），卸载即彻底清除本机隔离数据；
- 本项目是面向 muse.ai 网页版的个人效率工具，与 Meta / muse.ai 官方无关。使用时请遵守目标站点的服务条款与当地法律法规。

---

<a id="english"></a>
## English

**Turn the muse.ai web app into a true multi-account Android app**: every account runs in a completely isolated WebView profile with its own proxy, custom avatar, fullscreen mode, and built-in Chinese/English UI switching. Lightweight native shell + AndroidX WebView, zero ads, zero telemetry.

> **Muse Launcher Plus (this fork)**: a parallel app (`io.muselauncher.plus`, fixed signing key, in-place upgrades) adding a built-in mihomo core with subscriptions (account proxy > global proxy > direct; full-device VPN mode uses the global proxy), a glass bottom Dock (unread badges, avatar-tinted capsule, quota ring), merged pools and startup self-healing. v1.9.5 merges upstream v1.7.1: hibernated group, character avatar sync, drawer weekly-quota bars/refresh date/remaining tokens, HarmonyOS compatibility mode, back-navigation policy and the local proxy relay (plain http/socks via relay, core-class links still via mihomo).

> 📱 **Other Platforms**: [Windows Desktop Edition](https://github.com/seekstars306/muse-launcher-windows) · [iOS Native Edition (iPhone / iPad)](https://github.com/seekstars306/muse-launcher-ios) · [Official Plugins Registry](https://github.com/seekstars306/muse-launcher-plugins)

### ✨ Highlights

| Feature | Description |
|---|---|
| 🛠️ Proxy Relay & Quota Bars (v1.7.1) | Built-in local proxy relay (native **authenticated SOCKS5 / HTTP / HTTPS**, auto-recovery on network/VPN switch, 407 proxy diagnosis & one-tap clear-to-direct), expanded drawer **weekly quota progress bars + refresh date + remaining tokens (`xxxB`)**, **Hibernated Group** (goes offline while keeping login state intact, restores on explicit Wake), manual Muse character avatar/name sync, smarter fullscreen Back key priority, and HarmonyOS / WebView <115 compatibility mode |
| 🧩 Plugin Market & Sandbox (v1.7.0) | Zero bundled games inside the APK — install on-demand from the official [muse-launcher-plugins](https://github.com/seekstars306/muse-launcher-plugins) catalog or local `.zip` packages, with 16:9 cover thumbnails, PC/Mobile compatibility badges & filters, offline thumbnail cache, and isolated Bridge v1 sandbox (Muse fuel + local storage + voice) |
| 🔗 Merged Sessions / Workgroup (v1.6.0 · Beta) | Merge multiple isolated accounts into one unified workspace: **weekly-quota-first silent auto-handoff** (never silently spends paid balance while any member has weekly quota; prompts once before using balance only when all weekly quotas are exhausted), **cross-account image & 250 MB streamed video continuation** with native-style context stitching and ephemeral media cleanup, **unified native conversation list** (works in new and existing side chats, surfaces unavailable threads after member changes with one-tap recovery), full config parity (avatar, name, proxy, tags, shortcuts), and a minimal zero-scroll top bar. *Preliminarily tested — please report any issues via GitHub Issues.* |
| 🔐 True Account Isolation | Uses native AndroidX WebView `Multi-Profile` by default (instant switching & multi-account background support); automatically falls back to per-account process directory isolation on environments without `Multi-Profile` (such as HarmonyOS/DroiTong or older WebView); includes a manual **Strong Isolation Mode** toggle in Global Settings for troubleshooting switch-back login errors |
| ↕️ Account Drag-Reorder (v1.6.0) | Long-press to drag-reorder accounts in the drawer or use the overflow **Reorder** menu (Up / Down / Top / Bottom), persisted across restarts (thanks [@does00](https://github.com/does00)) |
| 🌍 Multi-Language Support (v1.5.1) | Switch between **System / 简体中文 / English** in Global Settings; syncs with both native UI and WebView |
| 🌐 Per-Account Proxy | Supports `http` / `https` / `socks5` (auth supported) and `vless` / `vmess` (credentials encrypted at rest via Android Keystore AES/GCM); in this-app mode an account proxy takes priority over the global proxy, while whole-phone VPN uses the global proxy only |
| 📡 Proxy Health Check & Clash Scan | Scans local Clash ports `7890–7899` with per-port HTTP/SOCKS5 protocol detection, and displays protocol + exit IP / country on test |
| 💾 Account Backup Export / Import (v1.6.0) | Export/import account metadata JSON in Global Settings (credentials excluded by default; idempotent upsert by ID) |
| 🟢 Session Status Indicator | Detects active `muse.ai` login sessions via `hatch_sess` cookie without false positives |
| 🖼️ Custom Avatars & Home Shortcuts | 1–2 chars / Emoji or PNG / JPG / WebP / SVG avatars; pin direct-to-fullscreen home screen shortcuts per account |
| 🌗 Dark / Light Theme Sync | One-tap toggle synced in real time with `muse.ai` web pages |
| ⚙️ Unified Global Settings | Centralized settings for theme, language, 4-level Auto-Approve Assistant (L0–L3), optional cross-account Task Board, download folder, and in-app GitHub Releases updater |
| Auto-Approve Assistant | Off by default. L3 runs a foreground service with a built-in Muse native encrypted protocol client (`Noise_XX_25519_AESGCM_SHA256` + Protobuf Sentinel RPC) so signed-in accounts can keep approving eligible one-time site access even when pages are evicted or closed (including per-account proxies), without clicking buttons. Unsupported VMs (e.g. CVM) fall back to web compatibility mode. Authorized Muse Network groups keep their separate policy. |
| Native & independent approval | Works out of the box in default builds via the built-in Muse native protocol (plus an optional build-time HTTPS device-code gateway adapter; see [docs/approval-gateway.md](docs/approval-gateway.md)). Atomic handoff guarantees only one writer per account; voice calls, active network groups and downloads keep their WebViews. Loopback and emulator tests pass; live `muse.ai` production server and physical-device screen-off acceptance must still be verified on device. |
| Tasks and workbench | The task panel, local history and notifications are independent. Filter cached account status, save or archive results, and preview templates with selected memory cards. |
| Quick Ask and comparison | Send text via a side chat, or preview one shared image (up to 8 MiB) and fill a web draft for manual sending. Compare two accounts or submit selected text for a single review. |
| Offline workspaces | Preview `.musespace.zip` conflicts and choose local accounts explicitly. This does not transfer sign-in sessions. |
| ⬇️ Media Downloads & Floating Return | Streamed downloads (`blob:` / `data:` / `http(s):`) to Gallery or custom folder, long-press image save, and floating "Back to Muse" button on external links |
| ⚡ Low Resource Footprint | Memory-aware WebView LRU cap, 3-minute background eviction (L3 only for idle pages with verified native ownership), JS timer pause when idle (protecting voice calls & downloads), and R8 shrinking |

### 📦 Installation

1. Download the latest `muse-launcher-plus-1.9.5-release.apk` from [**Releases**](../../releases).
2. Install the APK (enable "Install unknown apps" if prompted).
3. Requirements:
   - Android 10 (API 29) or higher
   - Android System WebView 115 or higher (required for `Multi-Profile` isolation)

### 🚀 Quick Start

1. Tap **+** in the sidebar or drawer to create a new isolated account environment and open `muse.ai`.
2. Tap ⚙️ on any account row to configure its avatar, name, proxy (`127.0.0.1:7890`, `http://user:pass@host:port`, `socks5://...`), tags, or pin a home screen shortcut.
3. Open **Global Settings** at the bottom of the drawer to switch **Language** (`System` / `简体中文` / `English`), toggle theme, configure Auto-Approve (L0–L3), enable Task Board, pick a download folder, or check for updates.

### 🛡️ Account Isolation & Strong Isolation Mode

You can inspect the active isolation engine and WebView package under **Global Settings → Account Isolation Engine**:

- **Standard Android devices (`Multi-Profile` supported — keep Strong Isolation OFF)**: Default `Multi-Profile` gives the best experience with instant switching, concurrent background features, and multi-account L2/L3 approval.
- **Devices without `Multi-Profile` (e.g., HarmonyOS/DroiTong or older system WebView)**: Automatically switches to per-account process directory isolation so sessions never bleed across accounts — no manual toggle required.
- **When to enable Strong Isolation Mode**: Only turn it on manually if a `Multi-Profile`-capable device still encounters switch-back login errors (such as `Confirmation Failed` or cache/session conflicts). Note that Strong Isolation restarts the process on switch, limits L2/L3 background approval to the active account, and stores sessions in separate per-account directories (existing `Multi-Profile` logins remain intact if you switch back).

### 🛠️ Build from Source

```bash
# Requires JDK 17 and Android SDK (compileSdk 34)
./gradlew testDebugUnitTest
./gradlew assembleRelease   # outputs app/build/outputs/apk/release/
./gradlew assembleDebug
```

### 🔒 Privacy & Disclaimer

- No analytics, tracking, or third-party ad SDKs.
- Cloud backup is disabled (`allowBackup=false`); uninstalling removes all local account profiles.
- Unofficial personal productivity tool for `muse.ai`, not affiliated with Meta / `muse.ai`. Please comply with the target service's Terms of Service and local laws.

---

## 📄 License

[MIT](LICENSE)

## 🔗 Links / 相关链接

- [Muse Launcher for Windows](https://github.com/seekstars306/muse-launcher-windows) — Windows WPF + WebView2 multi-account launcher / 对应的 Windows 版
- [Muse Launcher for iOS](https://github.com/seekstars306/muse-launcher-ios) — Native iOS 17+ / iPadOS SwiftUI + WKWebView launcher / 对应的 iOS 原生版
- [Muse Launcher Plugins Registry](https://github.com/seekstars306/muse-launcher-plugins) — Official audited plugin catalog / 官方扩展插件市场索引
- [LINUX DO](https://linux.do/) — Community & feedback / 交流与反馈社区
