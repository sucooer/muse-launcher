package com.seekstars.muselauncher;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

/**
 * WebViewIsolationManager 与 MuseUrlHelper.isAuthOrLoginPage 纯逻辑单元测试：
 * 覆盖 Issue #12 / #13 / #15 以及双路评审发现的全部 P0/P1 不变量：
 * 1. 运行时 Profile 绑定失败在重启后绝不被静态 feature flag 覆盖，且已应用后缀的进程引擎保持冻结；
 * 2. 删除默认目录账号后永久退役默认目录（DEFAULT_DIR_RETIRED），绝不重新分配给账号 B；
 * 3. 受限单环境模式严格锁定唯一归属账号，拒绝加载任何第二账号；
 * 4. 内部一次性交接令牌校验、过期拒绝、伪造拒绝与提交失败中止。
 */
public class WebViewIsolationManagerTest {

    private static final class MemStore implements KeyValueStore {
        final Map<String, Object> data = new HashMap<>();
        int commitCount = 0;
        boolean failNextCommit = false;

        @Override public String getString(String key, String defValue) {
            Object v = data.get(key);
            return v instanceof String ? (String) v : defValue;
        }
        @Override public long getLong(String key, long defValue) {
            Object v = data.get(key);
            return v instanceof Long ? (Long) v : defValue;
        }
        @Override public boolean getBoolean(String key, boolean defValue) {
            Object v = data.get(key);
            return v instanceof Boolean ? (Boolean) v : defValue;
        }
        @Override public void putAll(Map<String, Object> values) {
            data.putAll(values);
        }
        @Override public boolean commitAll(Map<String, Object> values) {
            if (failNextCommit) {
                failNextCommit = false;
                return false;
            }
            commitCount++;
            data.putAll(values);
            return true;
        }
        @Override public void putString(String key, String value) { data.put(key, value); }
        @Override public void putLong(String key, long value) { data.put(key, value); }
        @Override public void putBoolean(String key, boolean value) { data.put(key, value); }
    }

    @Test
    public void unprobedDeviceStartsInMultiProfileUntilProbed() {
        MemStore kv = new MemStore();
        WebViewIsolationManager mgr = new WebViewIsolationManager(kv);
        WebViewIsolationManager.StartupPlan plan = mgr.resolveStartupPlan(1L, "com.huawei.webview:100");
        assertEquals(WebViewIsolationManager.Mode.MULTI_PROFILE, plan.mode);
        assertNull(plan.suffixToApply);
    }

    @Test
    public void unsupportedMultiProfileTransitionsToProcessDirectoryAndPreservesFirstAccount() {
        MemStore kv = new MemStore();
        WebViewIsolationManager mgr = new WebViewIsolationManager(kv);
        mgr.setWebViewPackageKeyForTest("com.huawei.webview:100");
        mgr.setRuntimeStateForTest(WebViewIsolationManager.Mode.MULTI_PROFILE, "");

        WebViewIsolationManager.Mode mode = mgr.recordMultiProfileProbeResult(false, 1L);
        assertEquals(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, mode);
        assertEquals(1L, mgr.getDefaultDirAccountId());
        assertFalse("Account 1 stays on default dir without restart", mgr.needsProcessSwitch(1L));
        assertTrue("Account 1 is allowed in current process", mgr.isAccountAllowedInCurrentProcess(1L));

        assertTrue("Account 2 requires process switch", mgr.needsProcessSwitch(2L));
        assertFalse("Account 2 blocked from Account 1 process", mgr.isAccountAllowedInCurrentProcess(2L));
        assertEquals("acct_2", mgr.requiredSuffixForAccount(2L));

        WebViewIsolationManager nextProc = new WebViewIsolationManager(kv);
        WebViewIsolationManager.StartupPlan plan2 = nextProc.resolveStartupPlan(2L, "com.huawei.webview:100");
        assertEquals(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, plan2.mode);
        assertEquals("acct_2", plan2.suffixToApply);

        WebViewIsolationManager.StartupPlan plan1 = nextProc.resolveStartupPlan(1L, "com.huawei.webview:100");
        assertEquals(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, plan1.mode);
        assertEquals("", plan1.suffixToApply);
    }

    /** 回归测试：运行时 Profile 绑定失败在重启后绝不被静态 MULTI_PROFILE=true 覆盖。 */
    @Test
    public void runtimeProfileBindingFailurePersistsAcrossRestartAndOverridesStaticFeatureFlag() {
        MemStore kv = new MemStore();
        String pkg = "com.google.android.webview:12400";
        WebViewIsolationManager proc1 = new WebViewIsolationManager(kv);
        proc1.setWebViewPackageKeyForTest(pkg);
        proc1.recordMultiProfileProbeResult(true, 1L);
        assertEquals(WebViewIsolationManager.Mode.MULTI_PROFILE, proc1.getMode());

        // 运行时绑定失败：进入 PROCESS_DIRECTORY 且默认目录标为退役，强制为账号 1 分配干净 acct_1
        WebViewIsolationManager.Mode degraded = proc1.recordProfileBindingFailure(1L);
        assertEquals(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, degraded);
        assertEquals(WebViewIsolationManager.DEFAULT_DIR_RETIRED, proc1.getDefaultDirAccountId());
        assertEquals("acct_1", proc1.requiredSuffixForAccount(1L));
        assertTrue("Account 1 needs switch out of default dir", proc1.needsProcessSwitch(1L));

        // 模拟重启进入新主进程：启动计划选择 acct_1；随后 MainActivity 再次静态探测到 MULTI_PROFILE=true
        WebViewIsolationManager proc2 = new WebViewIsolationManager(kv);
        proc2.setWebViewPackageKeyForTest(pkg);
        WebViewIsolationManager.StartupPlan plan = proc2.resolveStartupPlan(1L, pkg);
        assertEquals(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, plan.mode);
        assertEquals("acct_1", plan.suffixToApply);
        proc2.setRuntimeStateForTest(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, "acct_1");

        // 静态 feature flag 仍为 true，但绝不可把进程翻回 MULTI_PROFILE！
        WebViewIsolationManager.Mode afterProbe = proc2.recordMultiProfileProbeResult(true, 1L);
        assertEquals(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, afterProbe);
        assertFalse(proc2.isHardwareMultiProfileSupported());
        assertTrue(proc2.isAccountAllowedInCurrentProcess(1L));
        assertFalse(proc2.isAccountAllowedInCurrentProcess(2L));
    }

    /** 回归测试：删除默认目录账号 A 后，绝不可把空默认目录重新分配给账号 B！ */
    @Test
    public void deletingDefaultDirAccountRetiresDefaultDirAndPreservesAccountBDirectory() throws Exception {
        File tmpRoot = Files.createTempDirectory("muse-retire-test").toFile();
        File dataDir = new File(tmpRoot, "data");
        File cacheDir = new File(tmpRoot, "cache");

        MemStore kv = new MemStore();
        WebViewIsolationManager mgr = new WebViewIsolationManager(kv);
        mgr.setWebViewPackageKeyForTest("com.huawei.webview:100");
        mgr.recordMultiProfileProbeResult(false, 1L);
        assertEquals(1L, mgr.getDefaultDirAccountId());
        assertEquals("", mgr.requiredSuffixForAccount(1L));
        assertEquals("acct_2", mgr.requiredSuffixForAccount(2L));

        // 当前就在账号 1（默认目录）时删除账号 1
        mgr.onAccountDeleted(1L, dataDir, cacheDir);
        assertEquals(WebViewIsolationManager.DEFAULT_DIR_RETIRED, mgr.getDefaultDirAccountId());

        // 随后切到账号 2：必须仍然要求 acct_2 并触发进程切换，绝不可被错绑到默认目录！
        assertEquals("acct_2", mgr.requiredSuffixForAccount(2L));
        assertTrue("Switching to account 2 after deleting account 1 MUST switch process to acct_2",
                mgr.ensureBoundOrNeedsSwitch(2L));
        assertFalse("Account 2 must NEVER be allowed inside retired default-dir process",
                mgr.isAccountAllowedInCurrentProcess(2L));
    }

    /** 回归测试：受限单环境模式严格锁定唯一归属账号，拒绝加载任何第二账号。 */
    @Test
    public void unisolatedSharedLocksSingleOwnerAndBlocksSecondAccount() {
        MemStore kv = new MemStore();
        WebViewIsolationManager mgr = new WebViewIsolationManager(kv);
        mgr.setWebViewPackageKeyForTest("com.broken.webview:1");
        mgr.recordMultiProfileProbeResult(false, 1L);

        assertEquals(WebViewIsolationManager.Mode.UNISOLATED_SHARED, mgr.recordProcessSwitchFailed(1L));
        assertTrue(mgr.isUnisolatedShared());
        assertEquals(1L, mgr.getSingleEnvOwnerAccountId());
        assertTrue("Owner account 1 is allowed", mgr.isAccountAllowedInCurrentProcess(1L));
        assertTrue("Owner account 1 passes ensureSingleEnvOwnerOrReject", mgr.ensureSingleEnvOwnerOrReject(1L));

        assertFalse("Second account 2 MUST be blocked in UNISOLATED_SHARED", mgr.isAccountAllowedInCurrentProcess(2L));
        assertFalse("Second account 2 rejected by ensureSingleEnvOwnerOrReject", mgr.ensureSingleEnvOwnerOrReject(2L));

        // 重试检测保留 MULTI_PROFILE=false 缓存，使下次启动直接尝试绑定目标后缀 acct_2，避免无后缀启动自我重锁
        assertTrue(mgr.clearFailureLocksForRetry());
        WebViewIsolationManager next = new WebViewIsolationManager(kv);
        WebViewIsolationManager.StartupPlan retryPlan = next.resolveStartupPlan(2L, "com.broken.webview:1");
        assertEquals(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, retryPlan.mode);
        assertEquals("acct_2", retryPlan.suffixToApply);
    }

    /** 回归测试：
     *  账号 A 占用默认目录 -> 切换账号 B 时 setDataDirectorySuffix 实际抛错 -> 绝不可把 B 认领为默认目录所有者，
     *  必须维持 A 为物理目录所有者，且 isHandoffSatisfiedFor(B) 返回 false 触发交接失败回退！ */
    @Test
    public void suffixThrowDuringSwitchToBPreservesAccountAAsDefaultOwnerAndRejectsHandoff() {
        MemStore kv = new MemStore();
        String pkg = "com.huawei.webview:100";

        // 1. 账号 A 已使用默认目录
        WebViewIsolationManager procA = new WebViewIsolationManager(kv);
        procA.setWebViewPackageKeyForTest(pkg);
        assertEquals(WebViewIsolationManager.Mode.PROCESS_DIRECTORY,
                procA.recordMultiProfileProbeResult(false, 1L));
        assertEquals(1L, procA.getDefaultDirAccountId());

        // 2. 切向账号 B：写入交接令牌，模拟重启进入新进程后 setDataDirectorySuffix("acct_2") 实际抛错
        String token = procA.savePendingHandoff(2L, "", false, 1, 1000L);
        assertNotNull(token);

        WebViewIsolationManager procB = new WebViewIsolationManager(kv);
        procB.simulateSuffixApplyFailureForTest(pkg);

        // 3. 新进程 MainActivity 拿到 currentId=2（B）作为探测锚点，绝不可认领 B！
        WebViewIsolationManager.Mode mode = procB.recordMultiProfileProbeResult(false, 2L);
        assertEquals(WebViewIsolationManager.Mode.UNISOLATED_SHARED, mode);
        assertEquals("Physical default dir belongs to A (1), NEVER B (2)", 1L, procB.getSingleEnvOwnerAccountId());
        assertFalse("Handoff for B MUST be reported as unsatisfied when suffix threw",
                procB.isHandoffSatisfiedFor(2L));
        assertFalse("B MUST be blocked from loading in A's default directory",
                procB.isAccountAllowedInCurrentProcess(2L));
        assertFalse("B MUST be rejected by ensureSingleEnvOwnerOrReject",
                procB.ensureSingleEnvOwnerOrReject(2L));
        assertTrue("A remains the sole legitimate owner",
                procB.isAccountAllowedInCurrentProcess(1L));
    }

    /** 回归测试：若默认目录已退役后再遇后缀异常，绝不把脏目录认领给任何账号。 */
    @Test
    public void suffixThrowWhenDefaultDirIsRetiredGrantsOwnershipToNobody() {
        MemStore kv = new MemStore();
        String pkg = "com.huawei.webview:100";

        WebViewIsolationManager proc1 = new WebViewIsolationManager(kv);
        proc1.setWebViewPackageKeyForTest(pkg);
        proc1.recordMultiProfileProbeResult(false, 1L);
        proc1.setDefaultDirAccountId(WebViewIsolationManager.DEFAULT_DIR_RETIRED);

        WebViewIsolationManager proc2 = new WebViewIsolationManager(kv);
        proc2.simulateSuffixApplyFailureForTest(pkg);
        proc2.recordMultiProfileProbeResult(false, 2L);

        assertEquals(-1L, proc2.getSingleEnvOwnerAccountId());
        assertFalse(proc2.isHandoffSatisfiedFor(2L));
        assertFalse(proc2.isAccountAllowedInCurrentProcess(2L));
        assertFalse(proc2.ensureSingleEnvOwnerOrReject(2L));
    }

    /** 回归测试：受限单环境删除唯一所有者并清理 Cookie/WebStorage 后，可重新认领新账号。 */
    @Test
    public void deletingOwnerInUnisolatedModeResetsOwnershipAfterWipe() {
        MemStore kv = new MemStore();
        WebViewIsolationManager mgr = new WebViewIsolationManager(kv);
        mgr.setWebViewPackageKeyForTest("com.broken.webview:1");
        mgr.recordMultiProfileProbeResult(false, 1L);
        mgr.recordProcessSwitchFailed(1L);
        assertEquals(1L, mgr.getSingleEnvOwnerAccountId());
        assertFalse(mgr.ensureSingleEnvOwnerOrReject(2L));

        assertTrue(mgr.resetSingleEnvAfterOwnerWiped(1L));
        assertEquals(-1L, mgr.getSingleEnvOwnerAccountId());
        assertTrue("New single account should be accepted after wiping deleted owner",
                mgr.ensureSingleEnvOwnerOrReject(2L));
        assertEquals(2L, mgr.getSingleEnvOwnerAccountId());
        assertFalse(mgr.ensureSingleEnvOwnerOrReject(3L));
    }

    @Test
    public void forceStrongIsolationOverridesHardwareMultiProfileAndRetiresDefaultDir() {
        MemStore kv = new MemStore();
        WebViewIsolationManager mgr = new WebViewIsolationManager(kv);
        mgr.setWebViewPackageKeyForTest("com.google.android.webview:13000");
        mgr.recordMultiProfileProbeResult(true, 1L);
        assertEquals(WebViewIsolationManager.Mode.MULTI_PROFILE, mgr.getMode());

        assertTrue(mgr.setForceProcessIsolation(true));
        assertEquals(WebViewIsolationManager.DEFAULT_DIR_RETIRED, mgr.getDefaultDirAccountId());
        WebViewIsolationManager.StartupPlan plan = mgr.resolveStartupPlan(1L, "com.google.android.webview:13000");
        assertEquals(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, plan.mode);
        assertEquals("acct_1", plan.suffixToApply);

        // 模拟提交失败时返回 false
        kv.failNextCommit = true;
        assertFalse(mgr.setForceProcessIsolation(false));
        assertTrue(mgr.isForceProcessIsolation());

        assertTrue(mgr.setForceProcessIsolation(false));
        WebViewIsolationManager.StartupPlan back = mgr.resolveStartupPlan(1L, "com.google.android.webview:13000");
        assertEquals(WebViewIsolationManager.Mode.MULTI_PROFILE, back.mode);
        assertNull(back.suffixToApply);
    }

    @Test
    public void internalOneShotHandoffTokenRejectsSpoofingExpiryAndReplay() {
        MemStore kv = new MemStore();
        WebViewIsolationManager mgr = new WebViewIsolationManager(kv);
        long t0 = 1_000_000L;

        String token = mgr.savePendingHandoff(2L, "https://muse.ai/chat/123", true, 1, t0);
        assertNotNull(token);
        assertEquals(2L, mgr.peekPendingHandoffAccountId(t0 + 1000L));

        // 伪造令牌被拒绝且不消费真实令牌
        assertNull(mgr.consumePendingHandoff("spoofed-token", t0 + 1000L));

        // 正确令牌仅可消费一次
        WebViewIsolationManager.PendingHandoff ok = mgr.consumePendingHandoff(token, t0 + 2000L);
        assertNotNull(ok);
        assertEquals(2L, ok.targetAccountId);
        assertEquals("https://muse.ai/chat/123", ok.targetUrl);
        assertTrue(ok.enterFullscreen);
        assertNull("Replaying consumed token must return null", mgr.consumePendingHandoff(token, t0 + 2100L));

        // 超时令牌返回 null
        String expired = mgr.savePendingHandoff(3L, "", false, 1, t0);
        assertNotNull(expired);
        assertNull(mgr.consumePendingHandoff(expired, t0 + WebViewIsolationManager.HANDOFF_TTL_MS + 1L));

        // 落盘失败返回 null
        kv.failNextCommit = true;
        assertNull(mgr.savePendingHandoff(4L, "", false, 1, t0));
    }

    @Test
    public void deletingInactiveAccountRemovesDirectoryAndActiveAccountQueuesDeletion() throws Exception {
        File tmpRoot = Files.createTempDirectory("muse-iso-test").toFile();
        File dataDir = new File(tmpRoot, "data");
        File cacheDir = new File(tmpRoot, "cache");
        File dir2 = new File(dataDir, "app_webview_acct_2");
        File dir3 = new File(dataDir, "app_webview_acct_3");
        File cache2 = new File(cacheDir, "WebView_acct_2");
        assertTrue(dir2.mkdirs());
        assertTrue(dir3.mkdirs());
        assertTrue(cache2.mkdirs());
        assertTrue(new File(dir2, "Cookies").createNewFile());
        assertTrue(new File(dir3, "Cookies").createNewFile());

        MemStore kv = new MemStore();
        WebViewIsolationManager mgr = new WebViewIsolationManager(kv);
        mgr.setRuntimeStateForTest(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, "acct_3");

        mgr.onAccountDeleted(2L, dataDir, cacheDir);
        assertFalse(dir2.exists());
        assertFalse(cache2.exists());
        assertTrue(mgr.getPendingDeleteSuffixes().isEmpty());

        mgr.onAccountDeleted(3L, dataDir, cacheDir);
        assertTrue(dir3.exists());
        Set<String> pending = mgr.getPendingDeleteSuffixes();
        assertTrue(pending.contains("acct_3"));

        assertTrue(WebViewIsolationManager.deleteDirectoryForSuffix(dataDir, cacheDir, "acct_3"));
        assertFalse(dir3.exists());
    }

    @Test
    public void accountsStoreSetCurrentSyncUsesCommitAllAndPropagatesFailure() {
        MemStore kv = new MemStore();
        AccountsStore store = new AccountsStore(kv);
        Account a1 = store.addDefault();
        Account a2 = store.addDefault();
        int before = kv.commitCount;
        assertTrue(store.setCurrentSync(a1.id));
        assertEquals(a1.id, store.getCurrentId());
        assertEquals(before + 1, kv.commitCount);
        assertEquals(a1.id, kv.getLong("currentId", -1L));

        kv.failNextCommit = true;
        assertFalse(store.setCurrentSync(a2.id));
        assertEquals("Failed setCurrentSync must preserve previous in-memory currentId",
                a1.id, store.getCurrentId());
    }

    @Test
    public void authOrLoginPageDetectionAvoidsInterferingWithLoginVerification() {
        assertTrue(MuseUrlHelper.isAuthOrLoginPage("https://muse.ai/login"));
        assertTrue(MuseUrlHelper.isAuthOrLoginPage("https://muse.ai/login/verify?step=otp"));
        assertTrue(MuseUrlHelper.isAuthOrLoginPage("https://muse.ai/auth/callback"));
        assertTrue(MuseUrlHelper.isAuthOrLoginPage("https://auth.meta.com/login/?next=muse"));
        assertTrue(MuseUrlHelper.isAuthOrLoginPage("https://accountscenter.meta.com/verify"));
        assertTrue(MuseUrlHelper.isAuthOrLoginPage("https://www.facebook.com/checkpoint/123"));
        assertTrue(MuseUrlHelper.isAuthOrLoginPage("https://accounts.google.com/v3/signin"));

        assertFalse(MuseUrlHelper.isAuthOrLoginPage("https://muse.ai/"));
        assertFalse(MuseUrlHelper.isAuthOrLoginPage("https://muse.ai/chat/abc123"));
        assertFalse(MuseUrlHelper.isAuthOrLoginPage("https://muse.ai/connections"));
        assertFalse(MuseUrlHelper.isAuthOrLoginPage("https://muse.ai/settings"));
        assertFalse(MuseUrlHelper.isAuthOrLoginPage("about:blank"));
        assertFalse(MuseUrlHelper.isAuthOrLoginPage(null));
    }
}
