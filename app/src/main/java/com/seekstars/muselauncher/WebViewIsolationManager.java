package com.seekstars.muselauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.util.Log;
import android.webkit.WebView;

import androidx.webkit.WebViewCompat;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 账号 WebView 隔离策略管理器。
 *
 * 核心安全不变量：
 * 1. 隔离失败绝不静默加载目标账号到共享/错误目录；{@link Mode#UNISOLATED_SHARED} 模式下仅允许唯一归属账号打开；
 * 2. 默认目录（legacy default dir）一旦绑定并被删除，标记为 {@link #DEFAULT_DIR_RETIRED} 永久退役，绝不重新分配给其他账号；
 * 3. 运行时 Profile 绑定失败单独按 WebView 包签名持久化（{@link #KEY_PROFILE_BIND_FAILED_PKG}），绝不被静态 feature flag 覆盖；
 * 4. 进程启动后若已应用目录后缀则冻结本进程引擎，切换存储引擎必须经受控重启；
 * 5. 进程交接参数（目标账号 / URL / 全屏）通过内部一次性令牌落盘，拒绝外部 Intent 伪造。
 */
public final class WebViewIsolationManager {

    private static final String TAG = "MuseIsolation";
    public static final String PREFS_NAME = "webview_isolation_v1";
    private static final String ACCOUNTS_PREFS_NAME = "accounts";

    static final String KEY_PROBED_WV_PKG = "probed_wv_pkg";
    static final String KEY_PROBED_MULTI_PROFILE = "probed_multi_profile";
    static final String KEY_PROFILE_BIND_FAILED_PKG = "profile_bind_failed_pkg";
    static final String KEY_FORCE_PROCESS_ISOLATION = "force_process_isolation";
    static final String KEY_SUFFIX_UNSUPPORTED_PKG = "suffix_unsupported_pkg";
    static final String KEY_DEFAULT_DIR_ACCOUNT_ID = "default_dir_account_id";
    static final String KEY_SINGLE_ENV_OWNER_ACCOUNT_ID = "single_env_owner_account_id";
    static final String KEY_PENDING_DELETE_SUFFIXES = "pending_delete_suffixes";

    static final String KEY_HANDOFF_TOKEN = "handoff_token";
    static final String KEY_HANDOFF_ACCOUNT_ID = "handoff_account_id";
    static final String KEY_HANDOFF_URL = "handoff_url";
    static final String KEY_HANDOFF_FULLSCREEN = "handoff_fullscreen";
    static final String KEY_HANDOFF_ATTEMPT = "handoff_attempt";
    static final String KEY_HANDOFF_TS = "handoff_ts";

    /** 默认目录尚未绑定任何账号 */
    public static final long DEFAULT_DIR_UNSET = -1L;
    /** 默认目录曾被旧首号使用后已删除/退役：绝不可再重新分配给其他账号 */
    public static final long DEFAULT_DIR_RETIRED = -2L;

    static final long HANDOFF_TTL_MS = 30_000L;
    static final String SUFFIX_IDLE = "idle";
    static final String SUFFIX_PREFIX = "acct_";

    public enum Mode {
        /** AndroidX WebView MULTI_PROFILE：同进程多 Profile 隔离 */
        MULTI_PROFILE,
        /** Android API 28+ WebView.setDataDirectorySuffix：按账号独立数据目录 + 进程交接隔离 */
        PROCESS_DIRECTORY,
        /** 兜底受限单环境：仅允许唯一归属账号，严禁多号共享登录态 */
        UNISOLATED_SHARED
    }

    public static final class StartupPlan {
        public final Mode mode;
        /** 非空表示启动前需调用 WebView.setDataDirectorySuffix(suffix)；"" 表示使用默认目录；null 表示 MULTI_PROFILE 不设后缀 */
        public final String suffixToApply;
        public final long boundAccountId;
        public final Set<String> pendingDeleteSuffixes;

        StartupPlan(Mode mode, String suffixToApply, long boundAccountId, Set<String> pendingDeleteSuffixes) {
            this.mode = mode;
            this.suffixToApply = suffixToApply;
            this.boundAccountId = boundAccountId;
            this.pendingDeleteSuffixes = pendingDeleteSuffixes;
        }
    }

    public static final class PendingHandoff {
        public final String token;
        public final long targetAccountId;
        public final String targetUrl;
        public final boolean enterFullscreen;
        public final int attempt;
        public final long createdAtMs;

        public PendingHandoff(String token, long targetAccountId, String targetUrl,
                              boolean enterFullscreen, int attempt, long createdAtMs) {
            this.token = token;
            this.targetAccountId = targetAccountId;
            this.targetUrl = targetUrl == null ? "" : targetUrl;
            this.enterFullscreen = enterFullscreen;
            this.attempt = attempt;
            this.createdAtMs = createdAtMs;
        }
    }

    private static volatile WebViewIsolationManager processInstance;

    private final KeyValueStore prefs;
    private volatile Mode mode = Mode.MULTI_PROFILE;
    /** 当前进程实际绑定的数据目录后缀："" 表示默认目录，否则为 "acct_<id>" 或 "idle" */
    private volatile String activeProcessSuffix = "";
    /** 一旦本进程在 WebView 初始化前已调用过 setDataDirectorySuffix，引擎在本进程内永久冻结，不得再翻回 MULTI_PROFILE */
    private volatile boolean processEngineFrozen = false;
    private volatile String webViewPackageKey = "";
    private volatile String webViewDisplayLabel = "";
    private volatile boolean multiProfileVerified = false;
    private volatile boolean suffixApplyFailed = false;

    public WebViewIsolationManager(KeyValueStore prefs) {
        this.prefs = prefs;
    }

    /** 在 Application.onCreate（主进程）中于任何 WebView 初始化之前调用。 */
    public static synchronized WebViewIsolationManager prepareMainProcess(Context appContext) {
        if (processInstance != null) return processInstance;
        KeyValueStore store = new SharedPreferencesStore(appContext, PREFS_NAME);
        WebViewIsolationManager mgr = new WebViewIsolationManager(store);

        String pkgKey = "";
        String display = "";
        try {
            PackageInfo info = WebViewCompat.getCurrentWebViewPackage(appContext);
            if (info != null) {
                long verCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                        ? info.getLongVersionCode() : info.versionCode;
                pkgKey = (info.packageName != null ? info.packageName : "") + ":" + verCode;
                display = formatWebViewDisplay(info.packageName, info.versionName);
            }
        } catch (Throwable ignored) {
        }
        mgr.webViewPackageKey = pkgKey;
        mgr.webViewDisplayLabel = display;

        // 1. 清理待删除账号遗留目录（必须在 WebView 初始化前执行）
        Set<String> pendingDeletes = mgr.getPendingDeleteSuffixes();
        if (!pendingDeletes.isEmpty()) {
            File dataDir = appContext.getDataDir();
            File cacheDir = appContext.getCacheDir();
            Set<String> remaining = new LinkedHashSet<>();
            for (String suffix : pendingDeletes) {
                if (!deleteDirectoryForSuffix(dataDir, cacheDir, suffix)) {
                    remaining.add(suffix);
                }
            }
            mgr.savePendingDeleteSuffixes(remaining);
        }

        // 2. 读取当前活跃账号 ID（优先采用尚未过期的内部交接目标账号，其次读 accounts.currentId）
        long currentAccountId = mgr.peekPendingHandoffAccountId(System.currentTimeMillis());
        if (currentAccountId <= 0L) {
            try {
                SharedPreferences accPrefs = appContext.getSharedPreferences(ACCOUNTS_PREFS_NAME, Context.MODE_PRIVATE);
                currentAccountId = accPrefs.getLong("currentId", -1L);
            } catch (Throwable ignored) {
            }
        }

        StartupPlan plan = mgr.resolveStartupPlan(currentAccountId, pkgKey);
        mgr.mode = plan.mode;
        if (plan.mode == Mode.PROCESS_DIRECTORY) {
            mgr.processEngineFrozen = true;
            if (plan.suffixToApply != null && !plan.suffixToApply.isEmpty()) {
                try {
                    WebView.setDataDirectorySuffix(plan.suffixToApply);
                    mgr.activeProcessSuffix = plan.suffixToApply;
                    logInfo("process directory isolated: suffix=" + plan.suffixToApply
                            + " acct=" + currentAccountId + " wv=" + pkgKey);
                } catch (Throwable t) {
                    logWarn("setDataDirectorySuffix failed (" + plan.suffixToApply + "): " + t.getMessage());
                    mgr.suffixApplyFailed = true;
                    mgr.activeProcessSuffix = "";
                    mgr.markSuffixUnsupported(pkgKey);
                    mgr.mode = Mode.UNISOLATED_SHARED;
                }
            } else {
                mgr.activeProcessSuffix = "";
                logInfo("process directory isolated: suffix=(default) acct=" + currentAccountId + " wv=" + pkgKey);
            }
        } else {
            mgr.activeProcessSuffix = "";
        }

        processInstance = mgr;
        return mgr;
    }

    public static WebViewIsolationManager getInstance(Context ctx) {
        WebViewIsolationManager inst = processInstance;
        if (inst != null) return inst;
        return prepareMainProcess(ctx.getApplicationContext());
    }

    static synchronized void resetForTest(WebViewIsolationManager custom) {
        processInstance = custom;
    }

    /** 纯逻辑启动计划计算：运行时绑定失败优先于静态 feature flag。 */
    public StartupPlan resolveStartupPlan(long currentAccountId, String pkgKey) {
        String safePkg = pkgKey == null ? "" : pkgKey;
        Set<String> pendingDeletes = getPendingDeleteSuffixes();

        boolean forceProcess = isForceProcessIsolation();
        boolean runtimeBindFailed = isProfileBindFailedFor(safePkg);
        boolean hasCachedProbe = !safePkg.isEmpty() && safePkg.equals(prefs.getString(KEY_PROBED_WV_PKG, ""));
        boolean cachedMultiProfile = hasCachedProbe && prefs.getBoolean(KEY_PROBED_MULTI_PROFILE, true);

        boolean wantProcessDir = forceProcess || runtimeBindFailed || (hasCachedProbe && !cachedMultiProfile);
        if (!wantProcessDir) {
            return new StartupPlan(Mode.MULTI_PROFILE, null, currentAccountId, pendingDeletes);
        }

        if (isSuffixUnsupportedFor(safePkg)) {
            return new StartupPlan(Mode.UNISOLATED_SHARED, "", currentAccountId, pendingDeletes);
        }

        String suffix = requiredSuffixForAccount(currentAccountId);
        return new StartupPlan(Mode.PROCESS_DIRECTORY, suffix, currentAccountId, pendingDeletes);
    }

    /**
     * MainActivity 启动后完成 WebView MULTI_PROFILE 静态能力探测时调用。
     * 绝不被静态 feature flag 覆盖已记录的运行时绑定失败，也不会解冻已应用目录后缀的进程引擎。
     */
    public synchronized Mode recordMultiProfileProbeResult(boolean featureSupported, long activeAccountId) {
        String pkg = webViewPackageKey == null ? "" : webViewPackageKey;
        Map<String, Object> updates = new HashMap<>();
        if (!pkg.isEmpty()) {
            updates.put(KEY_PROBED_WV_PKG, pkg);
            updates.put(KEY_PROBED_MULTI_PROFILE, featureSupported);
        }
        if (!updates.isEmpty()) {
            prefs.commitAll(updates);
        }

        boolean effectiveMultiProfile = featureSupported && !isProfileBindFailedFor(pkg);

        // 若本进程已在启动阶段冻结为目录隔离/强隔离，保持冻结，不混用引擎
        if (processEngineFrozen || isForceProcessIsolation()) {
            if (isSuffixUnsupportedFor(pkg) || suffixApplyFailed) {
                mode = Mode.UNISOLATED_SHARED;
                ensureSingleEnvOwnerLocked(activeAccountId);
            } else {
                mode = Mode.PROCESS_DIRECTORY;
            }
            multiProfileVerified = false;
            return mode;
        }

        if (effectiveMultiProfile) {
            mode = Mode.MULTI_PROFILE;
            multiProfileVerified = true;
            return mode;
        }

        multiProfileVerified = false;
        if (isSuffixUnsupportedFor(pkg) || suffixApplyFailed) {
            mode = Mode.UNISOLATED_SHARED;
            ensureSingleEnvOwnerLocked(activeAccountId);
            return mode;
        }

        mode = Mode.PROCESS_DIRECTORY;
        processEngineFrozen = true;
        // 仅在默认目录从未被使用过（DEFAULT_DIR_UNSET）且当前进程正处于默认目录时，平滑绑定给首个活跃账号
        if (activeAccountId > 0L && getDefaultDirAccountId() == DEFAULT_DIR_UNSET && "".equals(activeProcessSuffix)) {
            setDefaultDirAccountId(activeAccountId);
        }
        return mode;
    }

    /**
     * 运行时发现 WebViewCompat.setProfile 抛错或绑定后 getProfile().getName() 不匹配：
     * 按当前 WebView 包签名持久化绑定失败标记（绝不被下次启动的静态 feature flag 覆盖），
     * 并立即转入 PROCESS_DIRECTORY（或 UNISOLATED_SHARED）。
     */
    public synchronized Mode recordProfileBindingFailure(long foregroundAccountId) {
        logWarn("MULTI_PROFILE runtime binding verification failed; locking package to PROCESS_DIRECTORY");
        String pkg = webViewPackageKey == null ? "" : webViewPackageKey;
        String failKey = pkg.isEmpty() ? "__unknown__" : pkg;
        Map<String, Object> updates = new HashMap<>();
        updates.put(KEY_PROFILE_BIND_FAILED_PKG, failKey);
        if (!pkg.isEmpty()) {
            updates.put(KEY_PROBED_WV_PKG, pkg);
            updates.put(KEY_PROBED_MULTI_PROFILE, false);
        }
        prefs.commitAll(updates);

        multiProfileVerified = false;
        processEngineFrozen = true;
        if (isSuffixUnsupportedFor(pkg) || suffixApplyFailed) {
            mode = Mode.UNISOLATED_SHARED;
            ensureSingleEnvOwnerLocked(foregroundAccountId);
            return mode;
        }
        mode = Mode.PROCESS_DIRECTORY;
        // 不把未知后台账号绑定到默认目录；将默认目录直接标为退役，强制前台重启进入干净的 acct_<id> 目录
        if (getDefaultDirAccountId() == DEFAULT_DIR_UNSET) {
            setDefaultDirAccountId(DEFAULT_DIR_RETIRED);
        }
        return mode;
    }

    /**
     * 进程交接重入后仍未绑定目标后缀时调用：
     * 仅当后缀确实申请失败或重入仍失败时降级为 UNISOLATED_SHARED，并锁定唯一归属账号，严禁打开错误账号。
     */
    public synchronized Mode recordProcessSwitchFailed(long ownerAccountId) {
        suffixApplyFailed = true;
        markSuffixUnsupported(webViewPackageKey);
        mode = Mode.UNISOLATED_SHARED;
        processEngineFrozen = true;
        ensureSingleEnvOwnerLocked(ownerAccountId);
        return mode;
    }

    /**
     * 校验进程交接是否真正满足目标账号的隔离要求：
     * - 若本进程应用目录后缀实际抛错（suffixApplyFailed），或落入 UNISOLATED_SHARED，或后缀与目标不匹配，均返回 false！
     * - 绝不因 UNISOLATED_SHARED 下 needsProcessSwitch() 返回 false 而漏判交接失败。
     */
    public boolean isHandoffSatisfiedFor(long targetAccountId) {
        if (targetAccountId <= 0L) return true;
        if (suffixApplyFailed) return false;
        if (mode == Mode.MULTI_PROFILE) return true;
        if (mode == Mode.PROCESS_DIRECTORY) {
            return !needsProcessSwitch(targetAccountId);
        }
        return false;
    }

    public boolean didSuffixApplyFailInThisProcess() {
        return suffixApplyFailed;
    }

    /**
     * 允许用户在受限单环境模式下手动重试隔离检测：
     * 清除后缀失败与运行时绑定失败锁，保留已探测的 MULTI_PROFILE=false 缓存，
     * 避免下次启动先以无后缀默认目录启动后误判交接失败导致自我重锁。
     */
    public synchronized boolean clearFailureLocksForRetry() {
        Map<String, Object> updates = new HashMap<>();
        updates.put(KEY_SUFFIX_UNSUPPORTED_PKG, "");
        updates.put(KEY_PROFILE_BIND_FAILED_PKG, "");
        suffixApplyFailed = false;
        return prefs.commitAll(updates);
    }

    public Mode getMode() {
        return mode;
    }

    public boolean isMultiProfileActive() {
        return mode == Mode.MULTI_PROFILE;
    }

    public boolean isProcessDirectoryActive() {
        return mode == Mode.PROCESS_DIRECTORY;
    }

    public boolean isUnisolatedShared() {
        return mode == Mode.UNISOLATED_SHARED;
    }

    public boolean isIsolated() {
        return mode == Mode.MULTI_PROFILE || mode == Mode.PROCESS_DIRECTORY;
    }

    public boolean isMultiProfileVerified() {
        return multiProfileVerified;
    }

    public boolean isHardwareMultiProfileSupported() {
        String pkg = webViewPackageKey == null ? "" : webViewPackageKey;
        if (isProfileBindFailedFor(pkg)) return false;
        if (!pkg.isEmpty() && pkg.equals(prefs.getString(KEY_PROBED_WV_PKG, ""))) {
            return prefs.getBoolean(KEY_PROBED_MULTI_PROFILE, false);
        }
        return mode == Mode.MULTI_PROFILE;
    }

    public String getActiveProcessSuffix() {
        return activeProcessSuffix;
    }

    public String getWebViewPackageKey() {
        return webViewPackageKey;
    }

    public String getWebViewDisplayLabel() {
        return webViewDisplayLabel;
    }

    public long getSingleEnvOwnerAccountId() {
        return prefs.getLong(KEY_SINGLE_ENV_OWNER_ACCOUNT_ID, -1L);
    }

    public synchronized boolean setSingleEnvOwnerAccountId(long accountId) {
        return prefs.commitAll(Collections.singletonMap(KEY_SINGLE_ENV_OWNER_ACCOUNT_ID, accountId));
    }

    /**
     * 安全确定 UNISOLATED_SHARED 下的唯一物理目录所有者：
     * - 已有明确所有者：保持不变；
     * - 若物理默认目录已有历史归属账号（defaultDirAccountId > 0，如账号 A）：绝不允许把目标账号 B 认领为所有者，
     *   强制认领真实目录归属者 A；
     * - 若默认目录已退役（DEFAULT_DIR_RETIRED）：归属不明/已脏，绝不认领任何账号，保持待机（-1）；
     * - 仅当默认目录从未被任何账号使用（DEFAULT_DIR_UNSET）时，才允许首个账号认领。
     */
    private void ensureSingleEnvOwnerLocked(long candidateAccountId) {
        if (getSingleEnvOwnerAccountId() > 0L) return;
        long defaultOwner = getDefaultDirAccountId();
        if (defaultOwner > 0L) {
            setSingleEnvOwnerAccountId(defaultOwner);
            return;
        }
        if (defaultOwner == DEFAULT_DIR_RETIRED) {
            return;
        }
        if (candidateAccountId > 0L) {
            setSingleEnvOwnerAccountId(candidateAccountId);
        }
    }

    /** 供测试模拟“本进程调用 setDataDirectorySuffix 实际抛错后降级为 UNISOLATED_SHARED”完整启动序列。 */
    synchronized void simulateSuffixApplyFailureForTest(String pkgKey) {
        this.webViewPackageKey = pkgKey == null ? "" : pkgKey;
        this.suffixApplyFailed = true;
        this.activeProcessSuffix = "";
        this.processEngineFrozen = true;
        markSuffixUnsupported(this.webViewPackageKey);
        this.mode = Mode.UNISOLATED_SHARED;
    }

    void setWebViewPackageKeyForTest(String pkgKey) {
        this.webViewPackageKey = pkgKey == null ? "" : pkgKey;
    }

    void setRuntimeStateForTest(Mode mode, String activeSuffix) {
        this.mode = mode;
        this.activeProcessSuffix = activeSuffix == null ? "" : activeSuffix;
        this.processEngineFrozen = (mode != Mode.MULTI_PROFILE);
    }

    public boolean isForceProcessIsolation() {
        return prefs.getBoolean(KEY_FORCE_PROCESS_ISOLATION, false);
    }

    /** 同步提交强隔离模式开关；开启时显式退役默认目录绑定，确保每个账号都使用干净的 acct_<id> 目录。 */
    public synchronized boolean setForceProcessIsolation(boolean enabled) {
        Map<String, Object> map = new HashMap<>();
        map.put(KEY_FORCE_PROCESS_ISOLATION, enabled);
        if (enabled) {
            map.put(KEY_DEFAULT_DIR_ACCOUNT_ID, DEFAULT_DIR_RETIRED);
        }
        return prefs.commitAll(map);
    }

    public long getDefaultDirAccountId() {
        return prefs.getLong(KEY_DEFAULT_DIR_ACCOUNT_ID, DEFAULT_DIR_UNSET);
    }

    public synchronized boolean setDefaultDirAccountId(long accountId) {
        return prefs.commitAll(Collections.singletonMap(KEY_DEFAULT_DIR_ACCOUNT_ID, accountId));
    }

    /** 计算指定账号在 PROCESS_DIRECTORY 模式下应使用的目录后缀（"" 表示默认目录，非空为 "acct_<id>"）。 */
    public String requiredSuffixForAccount(long accountId) {
        if (accountId <= 0L) return SUFFIX_IDLE;
        long defaultId = getDefaultDirAccountId();
        if (defaultId > 0L && defaultId == accountId) {
            return "";
        }
        return SUFFIX_PREFIX + accountId;
    }

    /** 在当前进程中打开目标账号前，是否必须先执行进程切换。 */
    public boolean needsProcessSwitch(long targetAccountId) {
        if (mode != Mode.PROCESS_DIRECTORY) return false;
        if (targetAccountId <= 0L) return false;
        String required = requiredSuffixForAccount(targetAccountId);
        return !required.equals(activeProcessSuffix);
    }

    /**
     * 硬不变量检查（覆盖 PROCESS_DIRECTORY 与 UNISOLATED_SHARED 两种非多 Profile 模式）：
     * - MULTI_PROFILE：允许所有账号；
     * - PROCESS_DIRECTORY：仅允许目录后缀与当前进程完全匹配的账号；
     * - UNISOLATED_SHARED：仅允许已绑定的唯一归属账号（尚未绑定时仅允许首个账号认领）。
     */
    public boolean isAccountAllowedInCurrentProcess(long accountId) {
        if (accountId <= 0L) return false;
        if (mode == Mode.MULTI_PROFILE) return true;
        if (mode == Mode.PROCESS_DIRECTORY) {
            if (getDefaultDirAccountId() == DEFAULT_DIR_UNSET && "".equals(activeProcessSuffix)
                    && !isForceProcessIsolation()) {
                return false;
            }
            return requiredSuffixForAccount(accountId).equals(activeProcessSuffix);
        }
        // UNISOLATED_SHARED：绝不允许第二账号加载进入共享环境
        long owner = getSingleEnvOwnerAccountId();
        return owner > 0L && owner == accountId;
    }

    /** 受限单环境模式下若尚未认领唯一归属账号，认领首个账号（仅当默认目录未退役）；否则仅当匹配归属账号才放行。 */
    public synchronized boolean ensureSingleEnvOwnerOrReject(long accountId) {
        if (mode != Mode.UNISOLATED_SHARED) return true;
        if (accountId <= 0L) return false;
        long owner = getSingleEnvOwnerAccountId();
        if (owner > 0L) {
            return owner == accountId;
        }
        long defaultOwner = getDefaultDirAccountId();
        if (defaultOwner > 0L) {
            setSingleEnvOwnerAccountId(defaultOwner);
            return defaultOwner == accountId;
        }
        if (defaultOwner == DEFAULT_DIR_RETIRED) {
            return false;
        }
        return setSingleEnvOwnerAccountId(accountId);
    }

    /**
     * 受限单环境模式下删除唯一归属账号并完成 Cookie + WebStorage 清理后调用：
     * 释放唯一归属锁，并重置默认目录标记以便后续可安全创建新的唯一账号。
     */
    public synchronized boolean resetSingleEnvAfterOwnerWiped(long deletedAccountId) {
        Map<String, Object> updates = new HashMap<>();
        if (getSingleEnvOwnerAccountId() == deletedAccountId) {
            updates.put(KEY_SINGLE_ENV_OWNER_ACCOUNT_ID, -1L);
        }
        if (getDefaultDirAccountId() == deletedAccountId || getDefaultDirAccountId() == DEFAULT_DIR_RETIRED) {
            updates.put(KEY_DEFAULT_DIR_ACCOUNT_ID, DEFAULT_DIR_UNSET);
        }
        return updates.isEmpty() || prefs.commitAll(updates);
    }

    /** 当首个账号首次在 PROCESS_DIRECTORY 默认目录创建（且默认目录从未退役）时绑定；否则检查是否需要切进程。 */
    public synchronized boolean ensureBoundOrNeedsSwitch(long targetAccountId) {
        if (mode != Mode.PROCESS_DIRECTORY || targetAccountId <= 0L) return false;
        if (getDefaultDirAccountId() == DEFAULT_DIR_UNSET && "".equals(activeProcessSuffix)
                && !isForceProcessIsolation()) {
            setDefaultDirAccountId(targetAccountId);
            return false;
        }
        return needsProcessSwitch(targetAccountId);
    }

    /**
     * 删除账号时清理其物理目录：
     * - 若删除的是默认目录账号，立即将其标为 {@link #DEFAULT_DIR_RETIRED}（永不再分配给任何其他账号），
     *   防止后续切换账号 B 时把 B 错绑到空默认目录而孤立 B 原有的 acct_B 会话。
     * - 若删除的是独立后缀账号，非当前进程立即删盘，当前进程则记入待删队列待下次启动前清理。
     */
    public synchronized void onAccountDeleted(long accountId, File appDataDir, File appCacheDir) {
        long defaultId = getDefaultDirAccountId();
        if (getSingleEnvOwnerAccountId() == accountId) {
            setSingleEnvOwnerAccountId(-1L);
        }
        boolean wasDefaultDirOwner = (defaultId > 0L && defaultId == accountId);
        if (wasDefaultDirOwner) {
            // 永久退役默认目录，绝不再复用给其他账号
            setDefaultDirAccountId(DEFAULT_DIR_RETIRED);
            return;
        }
        String suffix = SUFFIX_PREFIX + accountId;
        if (mode == Mode.PROCESS_DIRECTORY && suffix.equals(activeProcessSuffix)) {
            Set<String> pending = getPendingDeleteSuffixes();
            pending.add(suffix);
            savePendingDeleteSuffixes(pending);
        } else {
            if (!deleteDirectoryForSuffix(appDataDir, appCacheDir, suffix)) {
                Set<String> pending = getPendingDeleteSuffixes();
                pending.add(suffix);
                savePendingDeleteSuffixes(pending);
            }
        }
    }

    // ---------- 内部一次性进程交接令牌（防外部 Intent 伪造） ----------

    public synchronized String savePendingHandoff(long targetAccountId, String targetUrl,
                                                  boolean enterFullscreen, int attempt, long nowMs) {
        String token = UUID.randomUUID().toString();
        Map<String, Object> map = new HashMap<>();
        map.put(KEY_HANDOFF_TOKEN, token);
        map.put(KEY_HANDOFF_ACCOUNT_ID, targetAccountId);
        map.put(KEY_HANDOFF_URL, targetUrl == null ? "" : targetUrl);
        map.put(KEY_HANDOFF_FULLSCREEN, enterFullscreen);
        map.put(KEY_HANDOFF_ATTEMPT, (long) Math.max(1, attempt));
        map.put(KEY_HANDOFF_TS, nowMs);
        return prefs.commitAll(map) ? token : null;
    }

    public synchronized boolean clearPendingHandoff() {
        Map<String, Object> map = new HashMap<>();
        map.put(KEY_HANDOFF_TOKEN, "");
        map.put(KEY_HANDOFF_ACCOUNT_ID, -1L);
        map.put(KEY_HANDOFF_URL, "");
        map.put(KEY_HANDOFF_FULLSCREEN, false);
        map.put(KEY_HANDOFF_ATTEMPT, 0L);
        map.put(KEY_HANDOFF_TS, 0L);
        return prefs.commitAll(map);
    }

    long peekPendingHandoffAccountId(long nowMs) {
        String storedToken = prefs.getString(KEY_HANDOFF_TOKEN, "");
        if (storedToken == null || storedToken.isEmpty()) return -1L;
        long ts = prefs.getLong(KEY_HANDOFF_TS, 0L);
        if (ts <= 0L || (nowMs - ts) > HANDOFF_TTL_MS || (ts - nowMs) > HANDOFF_TTL_MS) {
            return -1L;
        }
        return prefs.getLong(KEY_HANDOFF_ACCOUNT_ID, -1L);
    }

    /** 校验并一次性消费内部交接记录；令牌不匹配或超时返回 null。 */
    public synchronized PendingHandoff consumePendingHandoff(String incomingToken, long nowMs) {
        if (incomingToken == null || incomingToken.isEmpty()) return null;
        String storedToken = prefs.getString(KEY_HANDOFF_TOKEN, "");
        if (!incomingToken.equals(storedToken)) return null;
        long ts = prefs.getLong(KEY_HANDOFF_TS, 0L);
        long accId = prefs.getLong(KEY_HANDOFF_ACCOUNT_ID, -1L);
        String url = prefs.getString(KEY_HANDOFF_URL, "");
        boolean fs = prefs.getBoolean(KEY_HANDOFF_FULLSCREEN, false);
        int attempt = (int) prefs.getLong(KEY_HANDOFF_ATTEMPT, 1L);
        clearPendingHandoff();
        if (ts <= 0L || (nowMs - ts) > HANDOFF_TTL_MS || (ts - nowMs) > HANDOFF_TTL_MS) {
            return null;
        }
        return new PendingHandoff(storedToken, accId, url, fs, attempt, ts);
    }

    // ---------- Internal helpers ----------

    private boolean isProfileBindFailedFor(String pkgKey) {
        String failedPkg = prefs.getString(KEY_PROFILE_BIND_FAILED_PKG, "");
        if (failedPkg == null || failedPkg.isEmpty()) return false;
        if (pkgKey == null || pkgKey.isEmpty()) return true;
        return failedPkg.equals(pkgKey);
    }

    private boolean isSuffixUnsupportedFor(String pkgKey) {
        String failedPkg = prefs.getString(KEY_SUFFIX_UNSUPPORTED_PKG, "");
        if (failedPkg == null || failedPkg.isEmpty()) return false;
        if (pkgKey == null || pkgKey.isEmpty()) return true;
        return failedPkg.equals(pkgKey);
    }

    private void markSuffixUnsupported(String pkgKey) {
        String key = (pkgKey == null || pkgKey.isEmpty()) ? "__unknown__" : pkgKey;
        prefs.commitAll(Collections.singletonMap(KEY_SUFFIX_UNSUPPORTED_PKG, key));
    }

    Set<String> getPendingDeleteSuffixes() {
        String raw = prefs.getString(KEY_PENDING_DELETE_SUFFIXES, "");
        Set<String> set = new LinkedHashSet<>();
        if (raw == null || raw.trim().isEmpty()) return set;
        for (String item : raw.split(",")) {
            String s = item.trim();
            if (isSafeSuffix(s)) set.add(s);
        }
        return set;
    }

    void savePendingDeleteSuffixes(Set<String> suffixes) {
        StringBuilder sb = new StringBuilder();
        if (suffixes != null) {
            for (String s : suffixes) {
                if (!isSafeSuffix(s)) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(s);
            }
        }
        prefs.commitAll(Collections.singletonMap(KEY_PENDING_DELETE_SUFFIXES, sb.toString()));
    }

    static boolean isSafeSuffix(String suffix) {
        return suffix != null && suffix.matches("^[a-zA-Z0-9_\\-]{1,48}$");
    }

    static boolean deleteDirectoryForSuffix(File appDataDir, File appCacheDir, String suffix) {
        if (!isSafeSuffix(suffix)) return true;
        boolean ok = true;
        if (appDataDir != null) {
            File webviewDir = new File(appDataDir, "app_webview_" + suffix);
            if (webviewDir.exists()) ok &= deleteRecursive(webviewDir);
        }
        if (appCacheDir != null) {
            File webviewCache = new File(appCacheDir, "WebView_" + suffix);
            if (webviewCache.exists()) ok &= deleteRecursive(webviewCache);
            File webviewCacheAlt = new File(appCacheDir, "webview_" + suffix);
            if (webviewCacheAlt.exists()) ok &= deleteRecursive(webviewCacheAlt);
        }
        return ok;
    }

    private static boolean deleteRecursive(File target) {
        if (target == null || !target.exists()) return true;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        return target.delete() || !target.exists();
    }

    private static void logInfo(String msg) {
        try {
            Log.i(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    private static void logWarn(String msg) {
        try {
            Log.w(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    static String formatWebViewDisplay(String packageName, String versionName) {
        String pkg = packageName == null ? "" : packageName.trim();
        String ver = versionName == null ? "" : versionName.trim();
        if (pkg.isEmpty() && ver.isEmpty()) return "";
        if (ver.isEmpty()) return pkg;
        if (pkg.isEmpty()) return ver;
        return pkg + " (" + ver + ")";
    }
}
