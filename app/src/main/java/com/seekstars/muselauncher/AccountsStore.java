package com.seekstars.muselauncher;

import android.content.Context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 账号元数据持久化。各账号的登录数据由 WebView Profile 负责持久化。
 *
 * 防损设计（M3）：
 * - 每次成功保存前，把上一次的 list 值滚动备份到 list_prev；
 * - list 解析失败时：原始值留底到 list_corrupt（可人工找回），并尝试从 list_prev 自愈；
 * - 单条账号数据损坏只跳过该条，不影响其余；
 * - loadNotice 通过 takeLoadNotice() 上抛给 UI 提示用户。
 */
public class AccountsStore {
    private static final String PREFS = "accounts";
    private static final String KEY_FULLSCREEN = "fullscreen";
    private static final String KEY_THEME = "theme_mode";
    private static final String KEY_DOWNLOAD_TREE_URI = "download_tree_uri";
    private static final String KEY_LAST_UPDATE_CHECK = "last_update_check_ms";
    private static final String KEY_SKIPPED_UPDATE_TAG = "skipped_update_tag";
    private static final String KEY_AUTO_APPROVE = "auto_approve";
    private static final String KEY_AUTO_APPROVE_LEVEL = "auto_approve_level";
    private static final String KEY_AUTO_APPROVE_EXTENDED = "auto_approve_extended";
    private static final String KEY_NATIVE_APPROVAL = "native_approval_selected_";
    private static final String KEY_TASK_BOARD_ENABLED = "task_board_enabled";
    private static final String KEY_TASK_HISTORY_ENABLED = "task_history_enabled";
    private static final String KEY_TASK_BOARD_SNAPSHOT = "task_board_snapshot_v1";
    private static final String KEY_SHARED_SPACE_ENABLED = "shared_space_enabled_v2";
    private static final String KEY_SHARED_AUTO_ARCHIVE = "shared_space_auto_archive";
    private static final String KEY_LANGUAGE = "app_language";
    private static final String KEY_PLUGIN_FUEL_ACCOUNT_ID = "plugin_fuel_account_id";
    private static final String KEY_PLUGIN_FUEL_DEMO = "plugin_fuel_demo";
    private static final String KEY_PLUGIN_CATALOG_URL = "plugin_catalog_url";
    private static final String KEY_GLOBAL_PROXY = "global_proxy";
    private static final String KEY_GLOBAL_PROXY_SUBSCRIPTION = "global_proxy_subscription";
    private static final String KEY_GLOBAL_PROXY_SOURCE = "global_proxy_source";
    private static final String KEY_GLOBAL_PROXY_VPN = "global_proxy_vpn";
    private static final String KEY_LAST_SEEN_VERSION = "last_seen_version_code";
    private static final String KEY_INCOMPLETE_STARTUPS = "incomplete_startup_streak";
    private static final String KEY_AUTO_LOAD_ON_STARTUP = "auto_load_on_startup";
    private static final String KEY_WEBVIEW_COMPAT_DISMISSED = "webview_compat_dismissed";
    private static final String KEY_SUBSCRIPTION_ACTION_ID = "muse_sub_action_id";
    private static final String KEY_NETWORK_CONCURRENCY = "muse_network_concurrency";
    private static final String KEY_SYSTEM_NOTIFICATIONS = "system_notifications_enabled";
    private static final String KEY_NOTIFY_INTENT_TOKEN = "notify_intent_token";
    private static final String KEY_FEATURE_QUICK_ASK = "feature_quick_ask_enabled";
    private static final String KEY_FEATURE_DUAL_COMPARE = "feature_dual_compare_enabled";
    private static final String KEY_FEATURE_FAVORITES = "feature_favorites_enabled";
    private static final String KEY_FEATURE_TEMPLATES = "feature_templates_enabled";

    public static final int DEFAULT_NETWORK_CONCURRENCY = 1;
    public static final int MIN_NETWORK_CONCURRENCY = 1;
    public static final int MAX_NETWORK_CONCURRENCY = 4;

    private final KeyValueStore prefs;
    private final ProxyCrypto proxyCrypto;
    private final List<Account> accounts = new ArrayList<>();
    private long nextId = 1;
    private long currentId = -1;
    private String loadNotice;
    private boolean proxyDecryptFailed = false;

    public AccountsStore(Context ctx) {
        this(new SharedPreferencesStore(ctx, PREFS), new ProxyCrypto());
    }

    /** 测试用：注入任意键值实现（代理加密走默认 Keystore，JVM 上不可用时降级明文） */
    public AccountsStore(KeyValueStore store) {
        this(store, new ProxyCrypto());
    }

    /** 测试用：注入键值实现 + 代理加密实现（可注入内存密钥测加解密）。 */
    public AccountsStore(KeyValueStore store, ProxyCrypto crypto) {
        prefs = store;
        proxyCrypto = crypto != null ? crypto : new ProxyCrypto();
        load();
    }

    public synchronized void reload() {
        load();
    }

    private void load() {
        loadNotice = null;
        proxyDecryptFailed = false;
        accounts.clear();
        boolean needsMigration = false;
        List<Account> parsed = AccountJsonCodec.fromJsonOrNull(prefs.getString("list", "[]"));
        if (parsed == null) {
            String raw = prefs.getString("list", "");
            if (raw != null && !raw.isEmpty() && !"[]".equals(raw)) {
                // 原始数据留底，避免被后续保存彻底覆盖，人工可找回
                prefs.putString("list_corrupt", raw);
                loadNotice = "corrupt";
            }
            // 尝试从上一次保存前的备份自愈
            List<Account> recovered = AccountJsonCodec.fromJsonOrNull(prefs.getString("list_prev", null));
            if (recovered != null && !recovered.isEmpty()) {
                needsMigration = decryptProxies(recovered);
                accounts.addAll(recovered);
                loadNotice = "recovered";
                // 只写回 list 主键。此时 nextId/currentId 还没从磁盘读入，
                // 绝不能走完整 save()（会用字段默认值 nextId=1 覆盖真实值，造成 id 冲突）
                String json = toPersistedJson(accounts);
                if (json != null) prefs.putString("list", json);
            }
        } else {
            needsMigration = decryptProxies(parsed);
            accounts.addAll(parsed);
        }
        nextId = prefs.getLong("nextId", 1);
        currentId = prefs.getLong("currentId", -1);
        if (accounts.isEmpty()) {
            currentId = -1;
        } else if (findById(currentId) == null) {
            currentId = accounts.get(0).id;
        }
        if (proxyDecryptFailed) loadNotice = "proxy-decrypt";
        if (needsMigration) saveMigrated();
    }

    // ---------- 代理凭据加密 ----------

    private String toPersistedProxy(String proxy) {
        if (proxy == null) return "";
        if (!ProxyCrypto.hasCredentials(proxy)) return proxy;
        String enc = proxyCrypto.encrypt(proxy);
        if (enc != null) return enc;
        return proxy;
    }

    private boolean decryptProxies(List<Account> list) {
        boolean needsMigration = false;
        for (Account a : list) {
            if (a.proxy == null) {
                a.proxy = "";
                continue;
            }
            if (ProxyCrypto.isEncrypted(a.proxy)) {
                String plain = proxyCrypto.decrypt(a.proxy);
                if (plain == null) {
                    proxyDecryptFailed = true;
                    a.proxy = "";
                } else {
                    a.proxy = plain;
                }
            } else if (ProxyCrypto.hasCredentials(a.proxy)) {
                needsMigration = true;
            }
            // 解密后才看得见真容：旧单字段若是 sub://（或降级时被引用覆盖）
            // 归到订阅引用；手动解密失败时订阅选择与来源原样保留。
            a.setProxySources(a.proxySources());
        }
        return needsMigration;
    }

    private String toPersistedJson(List<Account> list) {
        List<Account> copies = new ArrayList<>();
        for (Account a : list) {
            Account c = new Account(a.id, a.name);
            c.avatar = a.avatar;
            c.hasImage = a.hasImage;
            c.autoAvatar = a.autoAvatar;
            c.shortcutToken = a.shortcutToken;
            c.proxy = toPersistedProxy(a.proxy);
            c.proxySubscription = a.proxySubscription;
            c.proxySource = a.proxySource;
            c.tags = a.tags != null ? new ArrayList<>(a.tags) : new ArrayList<>();
            c.weeklyPercentUsed = a.weeklyPercentUsed;
            c.weeklyResetAtMs = a.weeklyResetAtMs;
            c.topupBalance = a.topupBalance;
            c.topupLabel = a.topupLabel != null ? a.topupLabel : "";
            copies.add(c);
        }
        return AccountJsonCodec.toJson(copies);
    }

    private void saveMigrated() {
        String json = toPersistedJson(accounts);
        if (json == null) return;
        Map<String, Object> vals = new HashMap<>();
        vals.put("list", json);
        vals.put("list_prev", json);
        vals.put("nextId", nextId);
        vals.put("currentId", currentId);
        prefs.commitAll(vals);
    }

    public synchronized boolean save() {
        try {
            String json = toPersistedJson(accounts);
            if (json == null) return false;
            Map<String, Object> vals = new HashMap<>();
            String prevList = prefs.getString("list", null);
            if (prevList != null) vals.put("list_prev", prevList);
            vals.put("list", json);
            vals.put("nextId", nextId);
            vals.put("currentId", currentId);
            if (prefs.commitAll(vals)) return true;
        } catch (Exception ignored) {
        }
        load(); // 不发布未保存的账号配置或快捷方式令牌
        return false;
    }

    /**
     * 取走本次加载的结果提示：null=正常，"recovered"=已从备份自愈，"corrupt"=损坏已留底。
     * 取走后清空，避免重复提示。
     */
    public synchronized String takeLoadNotice() {
        String n = loadNotice;
        loadNotice = null;
        return n;
    }

    public synchronized List<Account> all() {
        return accounts;
    }

    public synchronized Account findById(long id) {
        for (Account a : accounts) {
            if (a.id == id) return a;
        }
        return null;
    }

    public synchronized long getCurrentId() {
        return currentId;
    }

    /** 新建账号，默认名 "Muse N"（N 与账号 id 一致）。 */
    public synchronized Account addDefault() {
        Account a = new Account(nextId, "Muse " + nextId);
        nextId++;
        accounts.add(a);
        currentId = a.id;
        save();
        return a;
    }

    /** 新建账号并继承指定代理（国内直连 muse.ai 不通，新环境沿用可用网络路径），返回新账号。 */
    public synchronized Account addDefault(String inheritProxy) {
        return addDefaultInheriting(inheritProxy == null || inheritProxy.isEmpty()
                ? null : ProxySources.legacy(inheritProxy));
    }

    /** 同上，继承手动+订阅两份与当前来源（新账号切来源不丢另一份）。 */
    public synchronized Account addDefaultInheriting(ProxySources inherit) {
        Account a = addDefault();
        if (inherit != null && inherit.isConfigured()) {
            a.setProxySources(inherit);
            save();
        }
        return a;
    }

    public synchronized boolean rename(long id, String name) {
        Account a = findById(id);
        if (a == null) return false;
        a.name = name;
        return save();
    }

    public synchronized boolean remove(long id) {
        Account a = findById(id);
        if (a != null) accounts.remove(a);
        if (hasNativeApprovalSelection(id)) setNativeApprovalSelected(id, false);
        if (currentId == id) {
            currentId = accounts.isEmpty() ? -1 : accounts.get(0).id;
        }
        return save();
    }

    private int indexOf(long id) {
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).id == id) return i;
        }
        return -1;
    }

    /**
     * 拖动排序：把账号移到目标位置。toIndex 越界时 clamp 到首/末位；
     * 账号不存在或目标就是原位置时返回 false（不写盘）。
     * 顺序随 list JSON 一起 save() 持久化，重启后仍在；
     * 只改顺序，不动账号的登录数据、代理、改名等字段。
     */
    public synchronized boolean move(long id, int toIndex) {
        int from = indexOf(id);
        if (from < 0) return false;
        int target = Math.max(0, Math.min(toIndex, accounts.size() - 1));
        if (target == from) return false;
        Account a = accounts.remove(from);
        accounts.add(target, a);
        return save();
    }

    /** 上移一位；已在首位时返回 false */
    public synchronized boolean moveUp(long id) {
        int i = indexOf(id);
        if (i <= 0) return false;
        return move(id, i - 1);
    }

    /** 下移一位；已在末位时返回 false */
    public synchronized boolean moveDown(long id) {
        int i = indexOf(id);
        if (i < 0 || i >= accounts.size() - 1) return false;
        return move(id, i + 1);
    }

    /**
     * 导入备份的账号列表（AccountBackup.parseImport 的结果）。
     * 按 id 去重合并（upsert）：id 已存在的账号原地更新名称、代理、标签、文字头像，不新建账号；
     * id 不存在时追加为新账号（保留原 id，非法 id 时分配新 id）。
     */
    public synchronized int importAccounts(List<Account> imported) {
        if (imported == null || imported.isEmpty()) return 0;
        int count = 0;
        for (Account src : imported) {
            if (src == null) continue;
            String name = src.name == null || src.name.isEmpty()
                    ? "Muse " + nextId : src.name;
            Account existing = src.id > 0 ? findById(src.id) : null;
            if (existing != null) {
                existing.name = name;
                existing.avatar = src.avatar == null || src.avatar.isEmpty() ? "m" : src.avatar;
                existing.hasImage = false;
                existing.shortcutToken = null;
                existing.setProxySources(src.proxySources());
                existing.tags = src.tags != null ? new ArrayList<>(src.tags) : new ArrayList<>();
                count++;
                continue;
            }
            long id = src.id;
            if (id <= 0) {
                id = nextId++;
            } else if (id >= nextId) {
                nextId = id + 1;
            }
            Account a = new Account(id, name);
            a.avatar = src.avatar == null || src.avatar.isEmpty() ? "m" : src.avatar;
            a.hasImage = false;
            a.shortcutToken = null;
            a.setProxySources(src.proxySources());
            a.tags = src.tags != null ? new ArrayList<>(src.tags) : new ArrayList<>();
            accounts.add(a);
            count++;
        }
        if (count == 0) return 0;
        if (currentId == -1 || findById(currentId) == null) {
            currentId = accounts.get(0).id;
        }
        save();
        return count;
    }

    public synchronized void setCurrent(long id) {
        if (currentId == id) return; // 无变化不写盘
        currentId = id;
        // M4: 只写 currentId 独立键，不再全量序列化账号列表（账号多时切换零开销）
        prefs.putLong("currentId", id);
    }

    /** 同步落盘 currentId（仅当 commitAll 成功后才更新内存值，失败时保持原账号不漂移）。 */
    public synchronized boolean setCurrentSync(long id) {
        if (!prefs.commitAll(java.util.Collections.singletonMap("currentId", id))) {
            return false;
        }
        currentId = id;
        return true;
    }

    public boolean isFullscreen() {
        return prefs.getBoolean(KEY_FULLSCREEN, false);
    }

    public void setFullscreen(boolean v) {
        prefs.putBoolean(KEY_FULLSCREEN, v);
    }

    /** 默认夜间模式，切到日间存 "light"，切回夜间存 "dark" */
    public boolean isDarkTheme() {
        return !"light".equals(prefs.getString(KEY_THEME, "dark"));
    }

    public void setDarkTheme(boolean dark) {
        prefs.putString(KEY_THEME, dark ? "dark" : "light");
    }

    /** 自定义下载目录（SAF Tree URI）；空串表示使用默认目录（相册 / Download/Muse） */
    public String getDownloadTreeUri() {
        String v = prefs.getString(KEY_DOWNLOAD_TREE_URI, "");
        return v == null ? "" : v;
    }

    public void setDownloadTreeUri(String treeUri) {
        prefs.putString(KEY_DOWNLOAD_TREE_URI, treeUri == null ? "" : treeUri.trim());
    }

    public long getLastUpdateCheckAt() {
        return prefs.getLong(KEY_LAST_UPDATE_CHECK, 0L);
    }

    public void setLastUpdateCheckAt(long timestampMs) {
        prefs.putLong(KEY_LAST_UPDATE_CHECK, Math.max(0L, timestampMs));
    }

    public String getSkippedUpdateTag() {
        String v = prefs.getString(KEY_SKIPPED_UPDATE_TAG, "");
        return v == null ? "" : v;
    }

    public void setSkippedUpdateTag(String tag) {
        prefs.putString(KEY_SKIPPED_UPDATE_TAG, tag == null ? "" : tag.trim());
    }

    /** 自动审批助手等级（0=关闭，1=仅当前页，2=多账号同步，3=全后台保活；默认 0） */
    public int getAutoApproveLevel() {
        long stored = prefs.getLong(KEY_AUTO_APPROVE_LEVEL, -1L);
        if (stored >= 0L) return AutoApproveHelper.clampLevel((int) stored);
        return prefs.getBoolean(KEY_AUTO_APPROVE, false)
                ? AutoApproveHelper.LEVEL_FOREGROUND
                : AutoApproveHelper.LEVEL_OFF;
    }

    public synchronized void setAutoApproveLevel(int level) {
        int clamped = AutoApproveHelper.clampLevel(level);
        Map<String, Object> changes = new HashMap<>();
        changes.put(KEY_AUTO_APPROVE_LEVEL, (long) clamped);
        changes.put(KEY_AUTO_APPROVE, clamped > AutoApproveHelper.LEVEL_OFF);
        if (clamped != AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            for (Account account : accounts) {
                if (hasNativeApprovalSelection(account.id)) changes.put(KEY_NATIVE_APPROVAL + account.id, false);
            }
        }
        prefs.putAll(changes);
    }

    // This is only the user's choice of writer, never a credential or authorization to poll.
    boolean hasNativeApprovalSelection(long id) {
        return prefs.getBoolean(KEY_NATIVE_APPROVAL + id, false);
    }

    synchronized void setNativeApprovalSelected(long id, boolean selected) {
        if (selected && (getAutoApproveLevel() != AutoApproveHelper.LEVEL_FULL_BACKGROUND || findById(id) == null)) return;
        prefs.putBoolean(KEY_NATIVE_APPROVAL + id, selected);
    }

    public boolean isAutoApproveEnabled() {
        return getAutoApproveLevel() > AutoApproveHelper.LEVEL_OFF;
    }

    public void setAutoApproveEnabled(boolean enabled) {
        setAutoApproveLevel(enabled ? AutoApproveHelper.LEVEL_FOREGROUND : AutoApproveHelper.LEVEL_OFF);
    }

    /** 扩展自动审批开关（默认关闭）：放行无需人工输入的媒体上传、Shell 命令与登录/凭据预授权（仅 allow_once）。 */
    public synchronized boolean isAutoApproveExtendedEnabled() {
        return prefs.getBoolean(KEY_AUTO_APPROVE_EXTENDED, false);
    }

    public synchronized void setAutoApproveExtendedEnabled(boolean enabled) {
        prefs.putBoolean(KEY_AUTO_APPROVE_EXTENDED, enabled);
    }

    /** 主任务面板是否开启（默认关闭，仅在全局设置主动开启后启用任务探针与面板入口） */
    public synchronized boolean isTaskBoardEnabled() {
        return prefs.getBoolean(KEY_TASK_BOARD_ENABLED, false);
    }

    public synchronized void setTaskBoardEnabled(boolean enabled) {
        prefs.putBoolean(KEY_TASK_BOARD_ENABLED, enabled);
    }

    /** 是否持久化本机任务历史（独立于面板开关与系统通知开关，默认开启） */
    public synchronized boolean isTaskHistoryEnabled() {
        return prefs.getBoolean(KEY_TASK_HISTORY_ENABLED, true);
    }

    public synchronized void setTaskHistoryEnabled(boolean enabled) {
        prefs.putBoolean(KEY_TASK_HISTORY_ENABLED, enabled);
    }

    /** 读取持久化的主任务面板 JSON 快照（无记录时返回空串）。 */
    public synchronized String getTaskBoardSnapshotJson() {
        String v = prefs.getString(KEY_TASK_BOARD_SNAPSHOT, "");
        return v == null ? "" : v;
    }

    /** 保存持久化的主任务面板 JSON 快照（空串/null 视为清空）。 */
    public synchronized void setTaskBoardSnapshotJson(String snapshotJson) {
        prefs.putString(KEY_TASK_BOARD_SNAPSHOT, snapshotJson == null ? "" : snapshotJson);
    }

    /** 本地共享区面板是否开启（联合工作组已覆盖绝大多数跨号接力场景，默认关闭以精简侧栏，可按需在全局设置开启） */
    public synchronized boolean isSharedSpaceEnabled() {
        return prefs.getBoolean(KEY_SHARED_SPACE_ENABLED, false);
    }

    public synchronized void setSharedSpaceEnabled(boolean enabled) {
        prefs.putBoolean(KEY_SHARED_SPACE_ENABLED, enabled);
    }

    /** 是否自动将各账号下载的文件收录一份到当前共享工作区（默认关闭，一键切换） */
    public synchronized boolean isSharedSpaceAutoArchive() {
        return prefs.getBoolean(KEY_SHARED_AUTO_ARCHIVE, false);
    }

    public synchronized void setSharedSpaceAutoArchive(boolean enabled) {
        prefs.putBoolean(KEY_SHARED_AUTO_ARCHIVE, enabled);
    }

    /** 界面语言偏好：system（跟随系统，默认）/ zh（简体中文）/ en（English） */
    public synchronized String getLanguage() {
        return LocaleHelper.normalize(prefs.getString(KEY_LANGUAGE, LocaleHelper.LANG_SYSTEM));
    }

    public synchronized void setLanguage(String language) {
        prefs.putString(KEY_LANGUAGE, LocaleHelper.normalize(language));
    }

    /** 插件燃料账号 ID（-1 表示自动跟随当前账号） */
    public synchronized long getPluginFuelAccountId() {
        return prefs.getLong(KEY_PLUGIN_FUEL_ACCOUNT_ID, -1L);
    }

    public synchronized void setPluginFuelAccountId(long accountId) {
        prefs.putLong(KEY_PLUGIN_FUEL_ACCOUNT_ID, accountId);
    }

    /** 是否强制使用离线演示燃料（不消耗 Muse 账号额度） */
    public synchronized boolean isPluginFuelDemoMode() {
        return prefs.getBoolean(KEY_PLUGIN_FUEL_DEMO, false);
    }

    public synchronized void setPluginFuelDemoMode(boolean demo) {
        prefs.putBoolean(KEY_PLUGIN_FUEL_DEMO, demo);
    }

    public static int clampNetworkConcurrency(int value) {
        if (value < MIN_NETWORK_CONCURRENCY) return MIN_NETWORK_CONCURRENCY;
        if (value > MAX_NETWORK_CONCURRENCY) return MAX_NETWORK_CONCURRENCY;
        return value;
    }

    /** Muse 互联建连并发数（1=逐个前台最省内存；2~4=主号驻留前台，子号后台静默并行建链） */
    public synchronized int getNetworkConcurrency() {
        return clampNetworkConcurrency((int) prefs.getLong(KEY_NETWORK_CONCURRENCY, DEFAULT_NETWORK_CONCURRENCY));
    }

    public synchronized void setNetworkConcurrency(int value) {
        prefs.putLong(KEY_NETWORK_CONCURRENCY, clampNetworkConcurrency(value));
    }

    /** 是否开启原生系统通知提醒（新消息、定时任务回报、任务完成与待审批） */
    public synchronized boolean isSystemNotificationsEnabled() {
        return prefs.getBoolean(KEY_SYSTEM_NOTIFICATIONS, false);
    }

    public synchronized void setSystemNotificationsEnabled(boolean enabled) {
        prefs.putBoolean(KEY_SYSTEM_NOTIFICATIONS, enabled);
    }

    /** 通知点击跳转签名令牌，避免外部应用伪造 Intent 切号 */
    public synchronized String getOrCreateNotifyIntentToken() {
        String existing = prefs.getString(KEY_NOTIFY_INTENT_TOKEN, "");
        if (existing != null && existing.length() >= 16) return existing;
        String created = java.util.UUID.randomUUID().toString().replace("-", "");
        prefs.putString(KEY_NOTIFY_INTENT_TOKEN, created);
        return created;
    }

    /** 可选自定义插件清单 HTTPS 地址（空串表示默认官方插件源） */
    public synchronized String getPluginCatalogUrl() {
        String v = prefs.getString(KEY_PLUGIN_CATALOG_URL, "");
        return v == null ? "" : v.trim();
    }

    public synchronized void setPluginCatalogUrl(String url) {
        prefs.putString(KEY_PLUGIN_CATALOG_URL, url == null ? "" : url.trim());
    }

    // ---------- 全局代理（所有账号共用，留空不运行） ----------

    /**
     * 全局代理的手动+订阅两份与当前来源。旧数据只有 global_proxy 一键
     * （整条加密，含 sub://）：解密后按内容迁移，sub:// 进订阅引用并启用、
     * 其余进手动；降级到旧版后单字段被引用覆盖时引用优先（见 ProxySources）。
     */
    public synchronized ProxySources getGlobalProxySources() {
        return ProxySources.of(readEncrypted(KEY_GLOBAL_PROXY),
                readEncrypted(KEY_GLOBAL_PROXY_SUBSCRIPTION),
                prefs.getString(KEY_GLOBAL_PROXY_SOURCE, ""));
    }

    private String readEncrypted(String key) {
        String v = prefs.getString(key, "");
        if (v == null || v.isEmpty()) return "";
        if (ProxyCrypto.isEncrypted(v)) {
            String plain = proxyCrypto.decrypt(v);
            return plain == null ? "" : plain;
        }
        return v;
    }

    private String encryptWhole(String v) {
        if (v == null || v.isEmpty()) return "";
        String enc = proxyCrypto.encrypt(v);
        return enc != null ? enc : v;
    }

    /** 三键一次提交：手动整条加密（vmess 没有 @ 也照样），引用也加密（节点名不落明文）。 */
    public synchronized boolean setGlobalProxySources(ProxySources sources) {
        ProxySources v = sources == null ? ProxySources.empty() : sources;
        Map<String, Object> vals = new HashMap<>();
        vals.put(KEY_GLOBAL_PROXY, encryptWhole(v.manual));
        vals.put(KEY_GLOBAL_PROXY_SUBSCRIPTION, encryptWhole(v.subscription));
        vals.put(KEY_GLOBAL_PROXY_SOURCE, v.active);
        return prefs.commitAll(vals);
    }

    /** 全局当前选中的代理明文（手动或订阅引用）；未启用/解密失败返回空串。消费方入口。 */
    public synchronized String getGlobalProxy() {
        return getGlobalProxySources().current();
    }

    /** 旧单字段写入口：整份替换（UI 已改走 {@link #setGlobalProxySources}）。 */
    public synchronized void setGlobalProxy(String proxy) {
        setGlobalProxySources(ProxySources.legacy(proxy));
    }

    /** 代理范围：true=全手机 VPN/TUN，false=仅本应用。 */
    public synchronized boolean isGlobalProxyVpn() {
        return prefs.getBoolean(KEY_GLOBAL_PROXY_VPN, false);
    }

    public synchronized void setGlobalProxyVpn(boolean vpn) {
        prefs.putBoolean(KEY_GLOBAL_PROXY_VPN, vpn);
    }

    // ---------- 启动自愈/安全阀状态（见 StartupGuard） ----------

    /** 上次启动见到的 versionCode；1.7.1 及更早从没写过这个键，返回 0。 */
    public long getLastSeenVersionCode() {
        return prefs.getLong(KEY_LAST_SEEN_VERSION, 0L);
    }

    /** 连续没走到首帧的启动次数；旧版本无此键，返回 0。 */
    public int getIncompleteStartupStreak() {
        long v = prefs.getLong(KEY_INCOMPLETE_STARTUPS, 0L);
        return v <= 0 ? 0 : v > 99 ? 99 : (int) v;
    }

    /**
     * 启动一开始就同步落盘（commit，不是 apply）：版本 + 本次未完成标记，
     * 必要时同时清掉持久化全屏。这样这次启动若黑屏被杀，下次一定看得到标记。
     * 只碰这三个键：账号、登录态、全局/账号代理配置一概不动。
     */
    public synchronized void saveStartupState(long versionCode, int streak,
                                              boolean clearFullscreen) {
        Map<String, Object> vals = new HashMap<>();
        vals.put(KEY_LAST_SEEN_VERSION, versionCode);
        vals.put(KEY_INCOMPLETE_STARTUPS, (long) Math.max(0, streak));
        if (clearFullscreen) vals.put(KEY_FULLSCREEN, false);
        prefs.commitAll(vals);
    }

    /** 首帧已显示：清未完成标记（同步落盘，避免刚进界面被杀又算一次失败）。 */
    public synchronized void markStartupCompleted() {
        Map<String, Object> vals = new HashMap<>();
        vals.put(KEY_INCOMPLETE_STARTUPS, 0L);
        prefs.commitAll(vals);
    }

    /** 启动 App 时是否自动加载上次账号（默认 true 保持老版本习惯；关闭后进入待机选号页，防止误操作与自动全量上线） */
    public synchronized boolean isAutoLoadOnStartup() {
        return prefs.getBoolean(KEY_AUTO_LOAD_ON_STARTUP, true);
    }

    public synchronized void setAutoLoadOnStartup(boolean enabled) {
        prefs.putBoolean(KEY_AUTO_LOAD_ON_STARTUP, enabled);
    }

    /** 抽屉快捷工具栏：速问（默认关闭，按需在全局设置开启） */
    public synchronized boolean isQuickAskEnabled() {
        return prefs.getBoolean(KEY_FEATURE_QUICK_ASK, false);
    }

    public synchronized void setQuickAskEnabled(boolean enabled) {
        prefs.putBoolean(KEY_FEATURE_QUICK_ASK, enabled);
    }

    /** 抽屉快捷工具栏：双号对比（默认关闭，按需在全局设置开启） */
    public synchronized boolean isDualCompareEnabled() {
        return prefs.getBoolean(KEY_FEATURE_DUAL_COMPARE, false);
    }

    public synchronized void setDualCompareEnabled(boolean enabled) {
        prefs.putBoolean(KEY_FEATURE_DUAL_COMPARE, enabled);
    }

    /** 抽屉快捷工具栏：我的收藏（默认关闭，按需在全局设置开启） */
    public synchronized boolean isFavoritesEnabled() {
        return prefs.getBoolean(KEY_FEATURE_FAVORITES, false);
    }

    public synchronized void setFavoritesEnabled(boolean enabled) {
        prefs.putBoolean(KEY_FEATURE_FAVORITES, enabled);
    }

    /** 抽屉快捷工具栏：模板与记忆卡（默认关闭，按需在全局设置开启） */
    public synchronized boolean isTemplatesEnabled() {
        return prefs.getBoolean(KEY_FEATURE_TEMPLATES, false);
    }

    public synchronized void setTemplatesEnabled(boolean enabled) {
        prefs.putBoolean(KEY_FEATURE_TEMPLATES, enabled);
    }

    /** 鸿蒙/旧版 WebView 兼容模式提示是否已确认不再重复弹出 */
    public synchronized boolean isWebViewCompatNoticeDismissed() {
        return prefs.getBoolean(KEY_WEBVIEW_COMPAT_DISMISSED, false);
    }

    public synchronized void setWebViewCompatNoticeDismissed(boolean dismissed) {
        prefs.putBoolean(KEY_WEBVIEW_COMPAT_DISMISSED, dismissed);
    }

    /** 缓存最新实测可用的 Muse fetchSubscriptionAction Next-Action 哈希，供全部账号共享探测额度。 */
    public synchronized String getSubscriptionActionId() {
        String v = prefs.getString(KEY_SUBSCRIPTION_ACTION_ID, "");
        return v == null ? "" : v.trim();
    }

    public synchronized void setSubscriptionActionId(String actionId) {
        if (actionId == null) return;
        String clean = actionId.trim();
        if (clean.matches("^[0-9a-fA-F]{32,64}$")) {
            prefs.putString(KEY_SUBSCRIPTION_ACTION_ID, clean);
        }
    }

    /** 返回首个未休眠的活跃账号；若全部处于休眠组或列表为空则返回 null。 */
    public synchronized Account firstActiveAccount() {
        for (Account a : accounts) {
            if (!a.hibernated) return a;
        }
        return null;
    }
}
