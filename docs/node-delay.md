# 节点延迟：引擎说明与列表 UI 整合

引擎已完成并真测（见文末），列表 UI 已在 1.8.1 按下面的整合清单接进
`SubscriptionUi.showNodeList`：节点列表右上「测延迟/取消」、进度
`done/total`、逐行右侧 ms/超时/失败/不支持（按 tier 上色，日夜各一套），
搜索过滤后照常显示，关弹窗/选节点自动取消（已测结果保留），首个结果
到达才清旧显示。未真机验证。

## 引擎怎么测

- 临时独立 mihomo 实例：**不开任何入站口**（没有 mixed-port），只有
  `127.0.0.1` 随机空闲端口的控制器 + 每次随机 secret，工作目录
  `files/proxy/delay`。正在用的主核心（1081/19090、`proxy/mihomo`）
  完全不碰，测哪份订阅都不换正在用的节点；VPN 模式本应用被排除，
  临时核心直连出站、不套娃。
- 真路径：控制器 provider 级 healthcheck
  `GET /providers/proxies/{provider}/{node}/healthcheck?timeout=5000&url=...`
  （provider 节点不在 `/proxies` 里；200 带 `delay`、504 超时、503
  拨号/认证失败、404 不存在，v1.19.35 真二进制实测）。测速地址
  `https://www.gstatic.com/generate_204`（与 `ProxyCore.test` 同一个：
  204 无体、gstatic 大陆与海外出口一般都可达、HTTPS 含真实 TLS）。
- 并发 12、单节点超时 5s（64 节点最坏约 6 轮 ≈ 30s，正常几秒）。
- Clash YAML：整份缓存复制成一个 provider（与主核心一致；混了核心
  不支持的节点类型时整份 provider 为空，引擎明确报错、不把全部节点
  刷成「不支持」、不清旧结果）。明文 URI / Base64：一节点一个
  provider，内容走 `ProxyLink.mihomoProviderContent` 原路，合成/消歧
  名字、ssr、带冒号密码的 socks5 都对得上，坏节点只坏自己。
- 节点名百分号编码只留 RFC3986 unreserved：emoji/空格/`|`/`/?#%+`
  全部实测通过。
- 结果逐个落盘 `node_delays` prefs，按订阅 id + 节点名，带缓存指纹
  （updatedAt+缓存长度/时间+节点名哈希）：订阅一更新旧结果自动失效，
  消失的节点读时清理，`SubscriptionStore` 不用知道延迟的存在。
- 取消：断在飞请求 + 杀临时核心，后台清理；已测结果保留，未测的不
  记假失败。成功/取消/异常都删整个临时目录（secret+凭据）。
- 已知交叉：测速途中主核心（重）启动时，它的残留清理按二进制路径认
  进程，会顺手杀掉临时核心。真实代理优先；引擎检测到后中止、保留
  已测结果、`Summary.error` 说明。引擎自己清残留只认 `proxy/delay`
  路径，永远不动主核心。
- 日志只有订阅 id/节点数/计数；核心输出排空丢弃（warning 里可能有
  整条链接），没有节点名/服务器/订阅地址/secret。

## API

```java
NodeDelayEngine engine = new NodeDelayEngine(context);
NodeDelayEngine.Handle handle = engine.start(subscriptionId, listener);
handle.cancel();            // 任意线程、幂等、不阻塞
handle.isRunning();
NodeDelayEngine.isAnyRunning();

// 回调全在主线程；每次 start 恰好一次 onFinished（含错误/取消）。
// 已有测速在跑时 start 会先取消旧的（旧的照样收到自己的 onFinished）。
interface Listener {
    void onResult(String nodeName, NodeDelay.Result result, int done, int total);
    void onFinished(NodeDelayEngine.Summary s);
}
// Summary: subscriptionId total done ok timeout failed unsupported
//          cancelled（仅用户取消） error（null=正常/取消；否则可直接显示的中文）

// 打开列表时读上次结果（订阅更新过则自动是空的）：
Map<String, NodeDelay.Result> results =
        new NodeDelayStore(context).load(subscriptions, subscription);

// NodeDelay.Result: status(OK/TIMEOUT/FAILED/UNSUPPORTED) delayMs testedAt
// NodeDelay.tierOf(r): GOOD(<=300) FAIR(<=800) SLOW BAD(超时/失败) NONE(无/不支持)
```

注意 `NodeDelay.label(r)` 是中文简写（`123 ms`/`超时`/`失败`/`不支持`），
UI 有中英双语，应按 `status`+`delayMs` 走 `R.string`，别直接用 label。
引擎 `Summary.error` 是中文，与 `ProxyCore.lastError` 现有做法一致。

## 列表 UI 整合清单（1.8.1 已按此落地）

接在 `SubscriptionUi.showNodeList`（搜索框 + count + ListView）里：

1. **结果 map**：建 adapter 前
   `final Map<String, NodeDelay.Result> delays = new HashMap<>(new NodeDelayStore(c).load(subscriptions, s));`
   搜索过滤不用改：`shown` 只是名字子集，结果按名字查，过滤后照常显示。
2. **行布局**：现在是 `simple_list_item_1` 单 TextView，改成横向
   LinearLayout：名字（weight 1，含 `✓` 前缀逻辑不变）+ 右侧延迟
   TextView。`convertView` 复用时两个 TextView 都要重设文字和颜色
   （无结果时延迟设空串，别串行）。
3. **颜色**：按 `tierOf` 映射，建议在 `values`/`values-night` 各加
   `delay_good`（可直接用现有 `green`）、`delay_fair`（琥珀，日
   `#B7791F`/夜 `#E3B341`）、`delay_slow`（橙，日 `#D96C00`/夜
   `#F0883E`）、`delay_bad`（红，日 `#D63B46`/夜 `#F26D6D`），
   NONE 用 `text_dim`。延迟文字 12sp 左右即可。
4. **按钮行**：count 那行改横向：左边 count（weight 1），右边
   「测延迟」按钮。跑的时候按钮变「取消」（或禁用+单独取消），
   count 位置显示 `测速中 done/total`；结束恢复。全部测，不做逐个
   长按（需求就是全部测；结果逐个回来逐个刷新）。
5. **接回调**：

   ```java
   handle = new NodeDelayEngine(c).start(subId, new NodeDelayEngine.Listener() {
       public void onResult(String node, NodeDelay.Result r, int done, int total) {
           delays.put(node, r);
           adapter.notifyDataSetChanged();   // 几十个节点，直接刷即可
           count.setText(...done/total...);
       }
       public void onFinished(NodeDelayEngine.Summary s) {
           // 恢复按钮；s.error != null 时 Toast/对话框显示；cancelled 静默
       }
   });
   ```

   开始测时先 `delays.clear()` 再刷列表？引擎是核心确认能跑了才清
   落盘的旧结果；UI 若先清，启动失败时列表会空着（落盘还在，重开
   就有）。建议：第一个 `onResult` 到时再清旧 map（一个 boolean
   标记），启动失败时旧数字原样留着。
6. **对话框关闭**：`d.setOnDismissListener` 里 `if (handle != null)
   handle.cancel();`（选节点会重启主核心、临时核心本来也会被杀；
   明确取消更干净，已测结果已落盘保留）。回调里照现有习惯判
   `alive(activity)`。
7. **字符串**（zh/en 各一份）：`sub_delay_test` 测延迟/Test latency、
   `sub_delay_testing_fmt` 测速中 %1$d/%2$d、取消可用现有
   `btn_cancel`、`sub_delay_timeout` 超时/Timeout、`sub_delay_failed`
   失败/Failed、`sub_delay_unsupported` 不支持/Unsupported、
   ms 直接拼 `delayMs + " ms"`。
8. 可选、需求外：按延迟排序、上次测速时间（`Result.testedAt` 已有）。

## 真测证据（2026-12-14，Linux 同版本 mihomo v1.19.35 + 真引擎类）

本地假节点：无认证/认证（密码带冒号）socks5 真转发到本地 204、黑洞
端口（accept 不说话）、拒连端口；同时另起一个 mixed 1081+控制器
19090 的「主核心」。

- YAML：`🇭🇰 HK | 01` OK 3ms、认证节点 OK、黑洞 TIMEOUT、拒连
  FAILED、`a/b?c#d%e+f` OK；结果落盘 5 条，订阅更新后读出为空。
- URI：emoji OK、冒号密码认证 OK、黑洞 TIMEOUT、vless 拒连 FAILED、
  未知协议 UNSUPPORTED、重名 `dup` OK / `dup (2)` TIMEOUT（映射没串）。
- Base64：好节点 OK、黑洞 TIMEOUT。
- 并发：24 个黑洞、超时 2000ms，4204ms 跑完（12 并发两轮；串行 48s）。
- 取消：900ms 时取消，1043ms 收到 onFinished，cancelled、无假结果、
  临时目录与进程都清干净。
- YAML 混不支持类型：明确报错、done=0、清理干净。
- 隔离：测速前后主核心都活着，`/version` 正常，经 1081 真请求 204。
- 单元测试 `NodeDelayTest`+`NodeDelayStoreTest` 40 条：分类/分级/
  编码/配置/并发上限与取消/持久化失效与清理。
