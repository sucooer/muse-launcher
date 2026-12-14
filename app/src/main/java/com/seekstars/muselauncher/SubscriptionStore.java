package com.seekstars.muselauncher;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 订阅数据层：多订阅元数据 + 内容缓存。不是 Clash 客户端 —— 只管
 * 「订阅是谁、缓存里有哪些节点名、某个 proxy 字段引用的节点还在不在」，
 * 怎么把缓存变成 mihomo 配置是集成层的事。
 *
 * <p><b>与现有 proxy 字段的兼容（选引用字符串，不加独立字段）</b>：
 * 全局代理（AccountsStore 的 global_proxy）和每个账号的 Account.proxy
 * 仍是同一个字符串字段，选订阅节点时存 {@link SubscriptionRef} 的
 * {@code sub://<订阅id>/<百分号编码节点名>}，单链接照旧存链接本身。
 * 理由：(1) 零 schema 迁移，AccountJsonCodec / AccountsStore / 备份格式
 * 都不用改，覆盖安装旧数据原样保留；(2) 引用里没有凭据，且节点名里的
 * {@code @} 被编码，ProxyCrypto.hasCredentials 对它返回 false，账号代理
 * 不会被误加密、也不会被备份的 stripProxyCredentials 截断（全局代理整条
 * 加密的现有逻辑同样照常工作）；(3) 「单链接还是订阅节点」天然互斥，
 * 独立字段则要处理两字段同时有值谁优先、以及每个读取点都要改。
 * 代价：每个读取 proxy 的地方必须先判 {@link SubscriptionRef#isSubscriptionRef}
 * 再走 ProxyLink；降级到不认识 sub:// 的旧版本时该代理会报不支持的协议
 * （数据不丢）；备份导出到别的设备时引用里的订阅 id 可能不存在，
 * 用 {@link #checkRef(String)} 检出并提示用户重新选节点。
 *
 * <p><b>落盘</b>：元数据在独立 SharedPreferences「subscriptions」
 * （list JSON + list_prev/list_corrupt 防损，同 AccountsStore 思路）；
 * 订阅 URL 常带 token，整条用 {@link ProxyCrypto} 加密，加密失败拒绝
 * 保存（绝不降级明文，这点比 AccountsStore 的代理字段更严）；内容缓存
 * 含节点凭据，存应用私有 {@code files/subscriptions/sub_<id>.cache}，
 * 不加密（mihomo 要直接读文件，私有目录 + 不进备份是边界）。
 * 节点名列表随元数据缓存，UI 列节点不用读/解析内容文件。
 *
 * <p><b>纪律</b>：本类不打日志；lastError 只存 SubscriptionFetcher 的
 * 脱敏分类或本类的固定文案，绝不含 URL/内容。更新失败（网络、解析出
 * 零节点、写盘）一律保留旧缓存和旧节点列表，只记 lastError。
 */
public class SubscriptionStore {

    private static final String PREFS = "subscriptions";

    /** 一条订阅。url 在内存里是明文（编辑/拉取要用），切勿打日志。 */
    public static final class Subscription {
        public final long id;
        public String name;
        /** 明文 URL；解密失败时为 ""（见 {@link #urlDecryptFailed}）。 */
        public String url = "";
        /** 最近一次成功更新时间（ms），0 = 从未成功。 */
        public long updatedAt;
        /** 最近一次失败的脱敏原因，成功后清空；"" = 无。 */
        public String lastError = "";
        /** 缓存内容格式名（SubscriptionParser.Format.name()），"" = 无缓存。 */
        public String format = "";
        /** 缓存节点名（解析顺序，已去重）。 */
        public List<String> nodeNames = new ArrayList<>();
        /** 落盘的加密 URL 解不开（Keystore 密钥丢失等）；缓存仍可用，重新填 URL 即恢复。 */
        public boolean urlDecryptFailed;
        /** 解密失败时保留原始密文，后续保存不能把它覆盖成空。 */
        String preservedEncryptedUrl;

        Subscription(long id, String name) {
            this.id = id;
            this.name = name;
        }

        public boolean hasCache() {
            return !nodeNames.isEmpty();
        }
    }

    /** 一次更新的结果。error 已脱敏，可直接展示。 */
    public static final class UpdateResult {
        public final boolean ok;
        public final int nodeCount;
        /** 本次更新后消失的旧节点名（UI 可据此警告引用了它们的账号/全局代理）。 */
        public final List<String> disappeared;
        public final String error;

        UpdateResult(boolean ok, int nodeCount, List<String> disappeared, String error) {
            this.ok = ok;
            this.nodeCount = nodeCount;
            this.disappeared = disappeared;
            this.error = error;
        }

        static UpdateResult fail(String error) {
            return new UpdateResult(false, 0, new ArrayList<>(), error);
        }
    }

    /** proxy 字段里订阅引用的检查结果。 */
    public enum RefStatus {
        NOT_SUBSCRIPTION, MALFORMED, SUBSCRIPTION_MISSING, NO_CACHE, NODE_MISSING, OK
    }

    /** 解析成功的引用：集成层拿它生成核心配置。 */
    public static final class Resolved {
        public final Subscription subscription;
        public final String nodeName;
        public final SubscriptionParser.Format format;
        /** 缓存内容文件（YAML 时集成层从这里取 proxies；含凭据，勿外传/打日志）。 */
        public final File cacheFile;
        /** URI_LIST 时该节点的原始链接；YAML 时为 null。 */
        public final String link;

        Resolved(Subscription s, String nodeName, SubscriptionParser.Format f,
                 File cacheFile, String link) {
            this.subscription = s;
            this.nodeName = nodeName;
            this.format = f;
            this.cacheFile = cacheFile;
            this.link = link;
        }
    }

    private final KeyValueStore prefs;
    private final File dir;
    private final ProxyCrypto crypto;
    private final List<Subscription> subscriptions = new ArrayList<>();
    private long nextId = 1;

    public SubscriptionStore(Context ctx) {
        this(new SharedPreferencesStore(ctx, PREFS),
                new File(ctx.getFilesDir(), "subscriptions"), new ProxyCrypto());
    }

    /** 测试用：注入键值实现、缓存目录与加密实现（内存密钥）。 */
    public SubscriptionStore(KeyValueStore store, File dir, ProxyCrypto crypto) {
        this.prefs = store;
        this.dir = dir;
        this.crypto = crypto != null ? crypto : new ProxyCrypto();
        load();
    }

    // ---------- 查询 ----------

    public synchronized List<Subscription> all() {
        return new ArrayList<>(subscriptions);
    }

    public synchronized Subscription findById(long id) {
        for (Subscription s : subscriptions) {
            if (s.id == id) return s;
        }
        return null;
    }

    public File cacheFile(long id) {
        return new File(dir, "sub_" + id + ".cache");
    }

    /** 读缓存内容（含节点凭据）；无缓存/读失败返回 null。 */
    public synchronized String readCache(long id) {
        try {
            File f = cacheFile(id);
            if (!f.isFile()) return null;
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    public synchronized boolean hasNode(long id, String nodeName) {
        Subscription s = findById(id);
        return s != null && nodeName != null && s.nodeNames.contains(nodeName);
    }

    // ---------- 增删改 ----------

    /**
     * 新建订阅（只存元数据，不拉取；拉取走 {@link #refresh}）。
     * name 空时用「订阅 N」（不用主机名，免得 token 域名进 UI 标题/日志）。
     * URL 不是 http/https 或加密失败返回 null，什么都不存。
     */
    public synchronized Subscription add(String name, String url) {
        String u = url == null ? "" : url.trim();
        if (!SubscriptionFetcher.isHttpUrl(u) || crypto.encrypt(u) == null) return null;
        Subscription s = new Subscription(nextId,
                name == null || name.trim().isEmpty() ? "订阅 " + nextId : name.trim());
        s.url = u;
        nextId++;
        subscriptions.add(s);
        if (!save()) {
            subscriptions.remove(s);
            return null;
        }
        return s;
    }

    /**
     * 改名/改 URL。url 为 null 表示不改 URL；改了 URL 也保留旧缓存，
     * 下次更新成功才替换（新地址刷不出来时旧节点还能用）。
     */
    public synchronized boolean update(long id, String name, String url) {
        Subscription s = findById(id);
        if (s == null) return false;
        if (url != null) {
            String u = url.trim();
            if (!SubscriptionFetcher.isHttpUrl(u) || crypto.encrypt(u) == null) return false;
            s.url = u;
            s.urlDecryptFailed = false;
            s.preservedEncryptedUrl = null;
        }
        if (name != null && !name.trim().isEmpty()) s.name = name.trim();
        return save();
    }

    /** 删除订阅及其缓存文件。引用它的 proxy 字段不会被动（集成层用 checkRef 提示）。 */
    public synchronized boolean remove(long id) {
        Subscription s = findById(id);
        if (s == null) return false;
        subscriptions.remove(s);
        if (!save()) return false;
        // 元数据先落盘再删文件：删文件失败只是留个孤儿缓存，不会指向不存在的订阅
        try {
            Files.deleteIfExists(cacheFile(id).toPath());
        } catch (Exception ignored) {
        }
        return true;
    }

    // ---------- 更新 ----------

    /** 直连拉取并更新（阻塞，后台线程调用）。 */
    public UpdateResult refresh(long id) {
        return refresh(id, null);
    }

    /**
     * 拉取并更新（阻塞，后台线程调用）。options 为 null = 直连；
     * 要走代理由集成层传本地核心端口，见 SubscriptionFetcher 类注释。
     * 网络在锁外跑，免得慢订阅堵住 UI 的查询。
     */
    public UpdateResult refresh(long id, SubscriptionFetcher.Options options) {
        String url;
        synchronized (this) {
            Subscription s = findById(id);
            if (s == null) return UpdateResult.fail("订阅不存在");
            if (s.url == null || s.url.isEmpty()) {
                return failAndRecord(s, "订阅地址不可用，请重新填写");
            }
            url = s.url;
        }
        String content;
        try {
            content = SubscriptionFetcher.fetch(url, options);
        } catch (SubscriptionFetcher.FetchException e) {
            synchronized (this) {
                Subscription s = findById(id);
                return s == null ? UpdateResult.fail(e.getMessage())
                        : failAndRecord(s, e.getMessage());
            }
        }
        return applyUpdate(id, content, System.currentTimeMillis());
    }

    /**
     * 把已拉到的内容应用到订阅（解析、原子写缓存、更新元数据）。
     * 解析出零节点视为失败：面板返回错误页/空订阅时不能冲掉旧缓存。
     * 单独暴露便于测试和将来「从文件导入」。
     */
    public synchronized UpdateResult applyUpdate(long id, String content, long nowMs) {
        Subscription s = findById(id);
        if (s == null) return UpdateResult.fail("订阅不存在");
        SubscriptionParser.Result parsed = SubscriptionParser.parse(content);
        if (parsed.nodes.isEmpty()) {
            return failAndRecord(s, parsed.format == SubscriptionParser.Format.YAML
                    ? "订阅里没有可用节点" : "无法识别订阅内容");
        }
        if (!writeCacheAtomically(id, content)) {
            return failAndRecord(s, "订阅缓存写入失败");
        }
        List<String> gone = SubscriptionParser.disappeared(s.nodeNames, parsed.nodeNames());
        s.nodeNames = parsed.nodeNames();
        s.format = parsed.format.name();
        s.updatedAt = Math.max(0L, nowMs);
        s.lastError = "";
        if (!save()) {
            // 缓存文件已是新的、元数据没落盘：重读磁盘状态，下次更新会自愈
            load();
            return UpdateResult.fail("订阅状态保存失败");
        }
        return new UpdateResult(true, s.nodeNames.size(), gone, "");
    }

    private UpdateResult failAndRecord(Subscription s, String error) {
        s.lastError = error == null ? "" : error;
        save(); // 记不上也无妨，旧缓存和节点列表才是要保的
        return UpdateResult.fail(s.lastError);
    }

    private boolean writeCacheAtomically(long id, String content) {
        File tmp = new File(dir, "sub_" + id + ".cache.tmp");
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) return false;
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            // 同目录 rename：要么旧缓存要么新缓存，不会半截
            Files.move(tmp.toPath(), cacheFile(id).toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (Exception e) {
            try {
                Files.deleteIfExists(tmp.toPath());
            } catch (Exception ignored) {
            }
            return false;
        }
    }

    // ---------- 引用检查/解析（集成层入口） ----------

    /** proxy 字段的订阅引用状态；单链接/空返回 NOT_SUBSCRIPTION。 */
    public synchronized RefStatus checkRef(String proxy) {
        if (!SubscriptionRef.isSubscriptionRef(proxy)) return RefStatus.NOT_SUBSCRIPTION;
        SubscriptionRef ref = SubscriptionRef.parse(proxy);
        if (ref == null) return RefStatus.MALFORMED;
        Subscription s = findById(ref.subscriptionId);
        if (s == null) return RefStatus.SUBSCRIPTION_MISSING;
        if (s.nodeNames.isEmpty()) return RefStatus.NO_CACHE;
        return s.nodeNames.contains(ref.nodeName) ? RefStatus.OK : RefStatus.NODE_MISSING;
    }

    /**
     * 引用可用时返回 Resolved，否则 null（先用 {@link #checkRef} 区分原因）。
     * URI_LIST 会重读缓存解析出该节点链接；缓存与元数据不一致
     * （文件被删/损坏）同样返回 null，不抛异常。
     */
    public synchronized Resolved resolve(String proxy) {
        if (checkRef(proxy) != RefStatus.OK) return null;
        SubscriptionRef ref = SubscriptionRef.parse(proxy);
        Subscription s = findById(ref.subscriptionId);
        String content = readCache(s.id);
        if (content == null) return null;
        SubscriptionParser.Result parsed = SubscriptionParser.parse(content);
        SubscriptionParser.Node node = parsed.find(ref.nodeName);
        if (node == null) return null;
        return new Resolved(s, ref.nodeName, parsed.format, cacheFile(s.id), node.link);
    }

    /** 展示用脱敏描述，如「订阅「机场A」· 香港 01」；非引用/订阅已删时给固定文案。 */
    public synchronized String describeRef(String proxy) {
        SubscriptionRef ref = SubscriptionRef.parse(proxy);
        if (ref == null) {
            return SubscriptionRef.isSubscriptionRef(proxy) ? "订阅引用无效" : "";
        }
        Subscription s = findById(ref.subscriptionId);
        if (s == null) return "订阅已删除 · " + ref.nodeName;
        return "订阅「" + s.name + "」· " + ref.nodeName;
    }

    // ---------- 持久化 ----------

    private void load() {
        subscriptions.clear();
        List<Subscription> parsed = fromJsonOrNull(prefs.getString("list", "[]"));
        if (parsed == null) {
            String raw = prefs.getString("list", "");
            if (raw != null && !raw.isEmpty() && !"[]".equals(raw)) {
                prefs.putString("list_corrupt", raw);
            }
            parsed = fromJsonOrNull(prefs.getString("list_prev", null));
            if (parsed == null) parsed = new ArrayList<>();
        }
        subscriptions.addAll(parsed);
        nextId = Math.max(1L, prefs.getLong("nextId", 1));
        for (Subscription s : subscriptions) {
            if (s.id >= nextId) nextId = s.id + 1;
        }
    }

    private synchronized boolean save() {
        try {
            String json = toJson();
            if (json == null) {
                load();
                return false;
            }
            Map<String, Object> vals = new HashMap<>();
            String prev = prefs.getString("list", null);
            if (prev != null) vals.put("list_prev", prev);
            vals.put("list", json);
            vals.put("nextId", nextId);
            if (prefs.commitAll(vals)) return true;
        } catch (Exception ignored) {
        }
        load(); // 内存回滚到磁盘状态，不发布未保存的订阅配置（同 AccountsStore.save）
        return false;
    }

    /** 任一订阅的 URL 加密失败则整次不写（宁可保存失败，不落明文 token）。 */
    private String toJson() {
        try {
            JSONArray arr = new JSONArray();
            for (Subscription s : subscriptions) {
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("name", s.name);
                if (s.url != null && !s.url.isEmpty()) {
                    String enc = crypto.encrypt(s.url);
                    if (enc == null) return null;
                    o.put("url_enc", enc);
                } else if (s.preservedEncryptedUrl != null) {
                    o.put("url_enc", s.preservedEncryptedUrl);
                }
                o.put("updated_at", s.updatedAt);
                o.put("last_error", s.lastError == null ? "" : s.lastError);
                o.put("format", s.format == null ? "" : s.format);
                JSONArray nodes = new JSONArray();
                for (String n : s.nodeNames) nodes.put(n);
                o.put("nodes", nodes);
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private List<Subscription> fromJsonOrNull(String raw) {
        if (raw == null) return null;
        JSONArray arr;
        try {
            arr = new JSONArray(raw);
        } catch (Exception e) {
            return null;
        }
        List<Subscription> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                Subscription s = new Subscription(o.getLong("id"), o.getString("name"));
                if (s.id <= 0) continue;
                String enc = o.optString("url_enc", "");
                if (!enc.isEmpty()) {
                    String plain = ProxyCrypto.isEncrypted(enc) ? crypto.decrypt(enc) : null;
                    if (plain == null) {
                        // 解不开（或不是本应用写的密文）：保住原文和缓存，等用户重填
                        s.urlDecryptFailed = true;
                        s.preservedEncryptedUrl = enc;
                    } else {
                        s.url = plain;
                    }
                }
                s.updatedAt = Math.max(0L, o.optLong("updated_at", 0L));
                s.lastError = o.optString("last_error", "");
                s.format = o.optString("format", "");
                JSONArray nodes = o.optJSONArray("nodes");
                if (nodes != null) {
                    for (int j = 0; j < nodes.length(); j++) {
                        String n = nodes.optString(j);
                        if (!n.isEmpty() && !s.nodeNames.contains(n)) s.nodeNames.add(n);
                    }
                }
                out.add(s);
            } catch (Exception ignoredEntry) {
                // 单条损坏不影响其余
            }
        }
        return out;
    }
}
