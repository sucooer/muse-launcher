# Android L3 原生与独立审批接入

**默认安装包现已内置 Muse 原生加密协议引擎**，无需部署额外服务端或配置 OAuth 客户端 ID。开启 L3 后，已登录的普通 Muse 账号可直接通过本机原生加密通道与 Muse Sentinel 通信，在切换账号、回收 WebView、冷启动未打开页面或普通关闭主界面后继续处理符合条件的单次网站访问审批；不支持原生通道的场景（例如 CVM 机密虚拟机）自动回退到已加载页面的网页兼容模式。

此外，客户端仍保留下文的可选 HTTPS + 设备码适配服务契约，仅在显式配置构建参数时启用。

## 内置 Muse 原生协议（默认启用）

启动器在 Android 端原生实现了完整的 Muse 加密协议审批链路，全部运行在本机进程内：

1. **按账号隔离读取登录态**：仅在内存按需从对应账号独立的 WebView `Profile`（`acct_<id>`）读取 `https://muse.ai/` 下的 `hatch_sess` Cookie（带 5 秒短缓存），不落盘、不写入 `SharedPreferences`、不输出日志，也不跨账号混用。
2. **HTTPS VM 引导与唤醒**：携带该账号 Cookie 调用 `POST /api/hatch/lease-vm`（支持 `standard` / `hatch_vm`）及 `GET /api/session` 兜底获取 VM 与网关地址；遇到休眠 VM 时调用 `POST /api/hatch/vm/wake` 唤醒；再调用 `POST /api/auth/check`、`POST /api/hatch/token` 与可选 `POST /api/hatch/noise-notary-token` 获取短期连接凭据（仅内存缓存 240 秒）。
3. **Noise-XX 加密 WebSocket 通道**：直连校验白名单内的 `wss://<gateway>/v1/noise`（兼容 `hatch.metaaivm.com`、`*.metaaivm.com`、`*.muse.ai`、`*.meta.ai`），在纯 Java 层完成 RFC 7748 X25519 与 `Noise_XX_25519_AESGCM_SHA256` 握手及传输加密（兼容 Android 10 / API 29+），通过 Protobuf 信封（`NoiseTransportFrame` / `ServiceRequest` / `ServiceResponse`）与 `SERVICE_SENTINEL (1)` 通信，支持 60 KiB 自动分片重组、25 秒心跳保活与 WS 502/503/504 自动唤醒重连。
4. **独立代理全链路隔离**：配置了代理（`http` / `https` / `socks5` / `socks4`，含账密）的账号通过服务内独立的 `LocalProxyRelay` 连接池发起全部引导 HTTPS 与 Noise WebSocket 请求，既不受 `MainActivity` 销毁影响，也绝不静默降级为直连；格式非法的代理会被直接拒绝。
5. **Sentinel 审批规范化与安全边界**：调用 `GET /approvals` 读取 `pending_approvals`（忽略 `recent_approvals`、过期项与终态项，按 `requested_at_ms` 去重），校验后仅对明确提供 `allow_once` 的普通网站访问提交 `POST /approvals/{id}/decide`（带 `notification_channel: "ui"` 与 `expected_message_revision`）。支付、结账、凭据/Vault、连接器、命令执行、互联节点、需要用户输入及无法识别的请求一律保持人工处理。遇到 HTTP 409 版本冲突时自动重新拉取快照并最多重试一次；404/410 视为已处理；Sentinel 401/403 会进一步交叉校验 Daemon 与 `/api/auth/check` 以区分单节点拒访与真实登录过期。
6. **CVM 自动回退**：若服务端下发 `delegation.` 类型的 notary token 或在 Noise 握手第二帧返回 `confidential`，客户端不会强行绕过，而是自动将该账号回退到网页兼容模式。

## 使用与交接

1. 登录账号后，在「全局设置 → 自动审批助手」开启 L3，按需在「打开省电设置」中允许后台运行。系统仍可能推迟联网或唤醒。
2. 对已登录的普通账号，L3 会自动引导原生协议通道；也可在全局设置中通过「为当前账号启用原生协议审批（关闭或回收页面后继续运行）」按账号关闭原生直连（切回网页兼容）或重新开启。语音、录音、互联和文件传输所需页面受保护，休眠账号不调度。
3. **页面存活时的原子交接**：当对应账号已有已加载的 WebView 时，只有页面明确停止自动提交、交出尚未确认的请求 ID，且页面目标（`targetKey` / VM）与原生目标一致后，原生通道才接管写入。交接不要求销毁 WebView，前台当前账号、切号后的非当前账号及后台账号均可交接。交接未确认时不启用原生写入，仍可用的页面继续处理。
4. **冷启动与无页面多账号运行**：对于从未打开 WebView 或 WebView 已被回收的已登录账号，只要本机没有对应活跃页面，原生通道在引导成功后可直接独立接入后台调度，无需创建隐藏 WebView。
5. **单执行方与安全约束**：原生与网页不能同时为同一账号自动提交决定。交回页面时，先停止原生请求，再按目标恢复未确认 ID；切换前后台本身不会清除这些记录。L3 两条路径都只对明确提供 `allow_once` 的普通网站访问提交单次决定，不会改用会话或永久许可，也不点击页面按钮。互联权限由原有独立策略管理。
6. **生命周期与停止**：普通 `Activity.finish()` 后，前台服务存活且凭据仍有效时，已接入原生通道的账号可以无页面继续运行。网页兼容模式不能脱离页面。划掉最近任务、系统结束进程或强行停止应用后不保证继续运行。要明确停用，请点服务通知的「关闭自动审批」或在全局设置选择 L0；仅关闭通知权限不等于停用 L3。

## 调度与故障恢复

原生调度按账号分别计时。下表是正常联网时的目标间隔，不是最大审批延迟。网页连接使用单独的调度逻辑。

| 原生账号状态 | 下次检查间隔 |
| --- | --- |
| 已知任务运行中 | 约 4 秒 |
| 近 1 分钟收到任务事件或发现待审项 | 约 6 秒 |
| 普通空闲 | 约 30 秒 |
| 连续空闲至少 5 分钟 | 约 2 分钟 |

多账号错峰启动查询，间隔至少 250 毫秒，最多 3 个账号同时请求。断网时暂停，恢复后重新调度。发生临时故障时，原生通道按 15、30、60、120 秒退避，最长 120 秒。连续两次失败且原页面仍可用时，先交还页面，冷却后再尝试原生接管；无可用页面时继续退避，不为重试创建隐藏页面。

**失效与网络故障分开处理。**
- **内置 Muse 原生账号**：确认会话真正过期（而非 WAF 或单节点抖动）后，该账号进入暂停状态；当用户在网页重新登录并更新 `hatch_sess` Cookie 后自动恢复引导，用户也可在设置中点「恢复当前账号的网页审批」。
- **可选设备码适配账号**：授权过期、收到 401/403 或进程重启后保持暂停（应用不保存设备码或令牌）。重新授权时只核对已就绪的页面目标，不启动网页审批；要改用网页请点「恢复当前账号的网页审批」。
- 退出 L3、休眠或删除账号会清除对应的原生审批偏好与内存凭据。

## 可选 HTTPS 适配服务构建

如仍需接入外部自定义审批网关，可在 Android 仓库根目录显式配置构建参数（示例域名不可用）：

```sh
./gradlew assembleRelease \
  -PMUSE_APPROVAL_BASE_URL=https://approvals.example.invalid/v1/ \
  -PMUSE_APPROVAL_CLIENT_ID=launcher-android
```

两项必须同时设置，或同时留空。留空时使用上述内置 Muse 原生协议；配置后，显式授权的设备码账号会按以下契约走自定义 HTTPS 网关。基础地址为带尾斜线的 HTTPS 目录，下面的路径均相对于它。客户端 ID 公开，不在 APK 中放客户端密钥、用户令牌或登录信息。客户端不跟随重定向，不使用 WebView Cookie，不缓存响应。单次调用超时 7 秒，响应体上限 256 KiB。

## 设备码授权（可选适配服务）

1. 首次授权时，客户端读取已成功查询审批队列的页面目标标识，不暂停页面。若账号已经暂停，则只读取就绪连接的目标标识，保留页面还需匹配上次已知目标。随后用表单 POST `oauth/device_authorization`，包含 `client_id` 和 `scope=egress.approvals egress.approval.decide`。HTTP 200 返回 `device_code`、`user_code`、`verification_uri`、`expires_in` 和可选的 `interval`（正整数秒，默认 5）。验证页必须与服务同源、不带查询参数或片段。设备码本地最长有效 15 分钟。
2. 用户点击「打开浏览器」后，系统打开验证页。用户在该页输入显示码并确认账号、权限。客户端按 RFC 8628 用表单 POST `oauth/token`，包含 `client_id`、`device_code` 和 `grant_type=urn:ietf:params:oauth:grant-type:device_code`。HTTP 400 的 `authorization_pending` 继续等，`slow_down` 增加 5 秒间隔。拒绝或过期终止本次授权。
3. 成功时 HTTP 200 返回 JSON，必须含 `token_type: "Bearer"`、`access_token`、正整数 `expires_in`、精确包含上述两项权限的 `scope`，以及由服务从已授权账号确定的 `target_key`。它应与页面连接的 `targetKey` 一致，不能用本地账号编号或显示名替代。服务端应把授权限制为该账号的队列读取和单次普通网站访问决定，不允许借该授权执行其他操作。
4. 用户返回前令牌不可用。客户端在收到令牌后等待返回至多 60 秒，再次核对原账号、页面和目标后方可绑定。页面换号或重载、退出授权、授权超时均不启用。令牌仅在内存中保留，最长 1 小时，不使用刷新令牌。关闭开关取消在途请求并丢弃本地令牌，不代表服务端已撤销用户对应用的许可。

## 独立通信（可选适配服务）

每个请求都是带 `Authorization: Bearer …` 的 POST `rpc`，类型为 `application/json`。服务必须独立验证授权、目标和允许的操作，不能仅信任客户端提供的目标。示例省略了 HTTP 头，每行分别为一条请求或响应：

```jsonl
{"jsonrpc":"2.0","id":"read-1","target_key":"account-A","method":"egress.approvals","params":{}}
{"jsonrpc":"2.0","id":"read-1","target_key":"account-A","result":{"pending_approvals":[{"approval_id":"item-1","approval_type":"site_access","decision_options":["allow_once"]}]}}
{"jsonrpc":"2.0","id":"write-1","target_key":"account-A","method":"egress.approval.decide","params":{"approval_id":"item-1","decision":"allow_once","notification_channel":"ui"}}
{"jsonrpc":"2.0","id":"write-1","target_key":"account-A","result":{"ok":true}}
```

响应必须是 HTTP 200，回显请求的字符串 ID 与目标。401/403 清除本地授权。队列应是完整快照，不能只提供增量或分页。一次读取至多提交一项。遇到超时、网络中断或写入结果不确定时，保留已尝试的审批 ID，直到同目标完整快照中不再包含它。服务端仍需按账号与审批 ID 实现一次性决定。用户输入、支付、凭据、互联和无法识别的请求不由此通道处理。

## 离线与本地回环验证

- **密码学与线协议测试**：`./gradlew testDebugUnitTest --tests '*NoiseXXCryptoTest' --tests '*MuseNoiseProtobufTest'` 验证 RFC 7748 X25519 测试向量、独立交叉核对的 `Noise_XX_25519_AESGCM_SHA256` 握手与密文向量，以及 60 KiB 分片重组、乱序、异常重置与未知字段跳过。
- **Muse 原生协议端到端回环测试**：`./gradlew testDebugUnitTest --tests '*MuseGatewayClientIntegrationTest'` 使用本地 TLS HTTPS + WebSocket + Noise-XX 响应端与带鉴权 HTTP CONNECT 代理，验证 VM 引导、休眠唤醒、WS 502 重连、Sentinel 过滤与去重、HTTP 409 冲突重试、CVM 检测、Sentinel 401 与登录过期区分、双账号隔离及代理强约束。
- **可选网关与运行时仪器测试**：`ApprovalGatewayIntegrationTest`、`MuseNativeApprovalRuntimeTest`、`BackgroundApprovalRuntimeTest` 与 `ActiveWebViewProtectionTest` 在 Android 15 隔离模拟器中覆盖真实 `ProfileStore` Cookie 隔离、页面回收与 `MainActivity` 销毁后继续审批、零页面冷启动双账号（含代理）并发轮询、手动切回网页与重新启用，以及语音/互联/下载页面保护。

以上自动化测试均使用本地回环服务端与测试凭据，**不能替代真实 `muse.ai` 线上服务端与实体手机熄屏验收**。

## 真实账号验收

使用两个已登录的真实 Muse 测试账号进行实机验证。每次在目标状态建立**之后**再产生新请求。记录账号标识、请求 ID、提交来源、时间与任务进度，不记录 `hatch_sess` Cookie、令牌或设备码。每个普通单次访问应仅有一次成功决定且任务实际进入下一步；只看到通知、队列消失或客户端成功提示均不算通过。

1. **基线与原生接管**：先用 L0 确认普通请求保持待审。再开启 L3，确认全局设置中已登录账号进入「原生运行中」状态；若有代理账号，确认出口 IP 仍走该账号代理。
2. **前后台与无页面**：依次在保留当前页面、切到另一账号、按 Home、非当前页被回收、重启后未打开目标页（零页面冷启动），以及普通关闭主界面但服务仍运行时发起请求。核实审批被正确放行且任务进入下一步，重新打开页面后不重复提交。不得用强行停止进程代替关闭主界面。
3. **中断、CVM 与回退**：模拟断网恢复、切换 Wi-Fi/蜂窝网络与手动取消勾选「为当前账号启用原生协议审批」切回网页兼容；若测试账号位于 CVM 环境，核实其自动回退到网页兼容模式而不报错死循环。
4. **权限与停止**：检查只提供长期许可、支付、结账、凭据、命令或需输入的请求保持人工处理。让一个账号退出登录，验证其暂停且另一账号不受影响，重新登录后自动恢复。最后从通知点「关闭自动审批」，核对设置回到 L0 且不再自动处理普通请求。
5. **资源与真机熄屏**：在语音通话、互联、文件下载与代理场景下检查功能无回归。分开记录 30 分钟、2 小时和整夜的真机熄屏结果与系统省电策略。熄屏不代表进入 Doze，模拟器结果不能替代真机。
