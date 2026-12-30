package com.seekstars.muselauncher;

import static org.junit.Assert.*;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.view.View;
import android.webkit.WebView;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 覆盖 GitHub Issue #12 / #13 / #15 的真实 Android 仪器回归测试（100% 离线）：
 * 1. MULTI_PROFILE 模式下验证 setProfile 顺序与绑定名校验、双号 Cookie/LocalStorage 严格隔离、
 *    B 退出清数据不影响 A、A 页面被回收重建后登录态不丢、未打开账号绝不回退读取 Default CookieManager；
 * 2. PROCESS_DIRECTORY（WebView.setDataDirectorySuffix）双进程真实 WebView 隔离实测（模拟鸿蒙卓易通无 MULTI_PROFILE）
 *    以及 MainActivity 切号/加号同步提交并安全发射 ProcessSwitchActivity 交接 Intent；
 * 3. UNISOLATED_SHARED 受限模式下禁止伪装创建第二个共享账号，并弹出诚实拦截说明；
 * 4. 全局设置「账号隔离引擎」诊断卡与强隔离模式开关可见且准确。
 */
@RunWith(AndroidJUnit4.class)
public class AccountIsolationRuntimeTest {

    private static final String BASE_ORIGIN = "https://muse.ai/";
    private static final String PROBE_HTML = "<!doctype html><html><head><title>MuseIso</title></head>"
            + "<body><div id='ok'>ready</div></body></html>";

    @Before
    public void setUp() throws Exception {
        Context ctx = AndroidTestSupport.targetContext();
        MainActivity.processSwitchLauncherForTest = null;
        WebViewIsolationManager.resetForTest(null);
        ctx.getSharedPreferences("accounts", Context.MODE_PRIVATE).edit().clear().commit();
        ctx.getSharedPreferences(WebViewIsolationManager.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit();
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            AndroidTestSupport.onMain(() -> {
                try {
                    ProfileStore ps = ProfileStore.getInstance();
                    for (long id = 1; id <= 5; id++) {
                        try {
                            Profile p = ps.getProfile("acct_" + id);
                            if (p != null) {
                                p.getCookieManager().removeAllCookies(null);
                                p.getCookieManager().flush();
                                p.getWebStorage().deleteAllData();
                            }
                        } catch (Throwable ignored) {
                            // Chromium 124 throws NPE on Profile.getCookieManager() before first WebView init.
                        }
                    }
                } catch (Throwable ignored) {
                }
                return null;
            });
        }
    }

    @After
    public void tearDown() throws Exception {
        Context ctx = AndroidTestSupport.targetContext();
        MainActivity.processSwitchLauncherForTest = null;
        WebViewIsolationManager.resetForTest(null);
        ctx.getSharedPreferences("accounts", Context.MODE_PRIVATE).edit().clear().commit();
        ctx.getSharedPreferences(WebViewIsolationManager.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test
    public void multiProfileIsolatesCookiesLocalStorageAndSurvivesEviction() throws Exception {
        Context ctx = AndroidTestSupport.targetContext();
        AccountsStore seed = new AccountsStore(ctx);
        seed.setAutoLoadOnStartup(false);
        Account a = seed.addDefault();
        Account b = seed.addDefault();
        Account unopened = seed.addDefault();
        seed.setCurrentSync(a.id);

        ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);
        final MainActivity[] actRef = new MainActivity[1];
        try {
            scenario.onActivity(act -> actRef[0] = act);
            MainActivity act = actRef[0];
            assertTrue("Expected MULTI_PROFILE active on Android 15 emulator",
                    act.isMultiProfileSupportedForTest());

            // 未打开过的账号绝不能回退到 Default Profile CookieManager
            assertNull("Unopened account must not fall back to default CookieManager",
                    AndroidTestSupport.onMain(() -> act.getCookieManagerForAccountForTest(unopened.id)));

            // 打开 A，验证 Profile 名称已准确绑定
            WebView wvA = openOfflineAccountPage(act, a);
            Profile pA = AndroidTestSupport.onMain(() -> WebViewCompat.getProfile(wvA));
            assertEquals("acct_" + a.id, pA.getName());

            // A 写入 Cookie + localStorage
            evalJsSync(wvA, "(function(){document.cookie='hatch_sess=TOKEN_A; path=/; Secure';"
                    + "localStorage.setItem('muse_uid','USER_A');return 'OK';})()");
            String readA1 = readAuthState(wvA);
            assertTrue("A should see TOKEN_A: " + readA1, readA1.contains("hatch_sess=TOKEN_A"));
            assertTrue("A should see USER_A: " + readA1, readA1.contains("USER_A"));

            // 打开 B：必须完全空白（零串号）
            WebView wvB = openOfflineAccountPage(act, b);
            Profile pB = AndroidTestSupport.onMain(() -> WebViewCompat.getProfile(wvB));
            assertEquals("acct_" + b.id, pB.getName());
            String readBInitial = readAuthState(wvB);
            assertFalse("B must NOT see A cookie: " + readBInitial, readBInitial.contains("TOKEN_A"));
            assertFalse("B must NOT see A localStorage: " + readBInitial, readBInitial.contains("USER_A"));

            // B 写入数据后再彻底清除（模拟 B 退出登录）
            evalJsSync(wvB, "(function(){document.cookie='hatch_sess=TOKEN_B; path=/; Secure';"
                    + "localStorage.setItem('muse_uid','USER_B');return 'OK';})()");
            AndroidTestSupport.onMain(() -> {
                pB.getCookieManager().removeAllCookies(null);
                pB.getCookieManager().flush();
                pB.getWebStorage().deleteAllData();
                return null;
            });
            evalJsSync(wvB, "(function(){localStorage.clear();return 'OK';})()");

            // 切回 A：A 的数据毫发无损
            String readA2 = readAuthState(wvA);
            assertTrue("A cookie must survive B logout: " + readA2, readA2.contains("hatch_sess=TOKEN_A"));
            assertTrue("A localStorage must survive B logout: " + readA2, readA2.contains("USER_A"));

            // 模拟 LRU / 内存回收销毁 A 的 WebView，再重建打开 A：数据依然完整保留
            AndroidTestSupport.onMain(() -> {
                pA.getCookieManager().flush();
                removeAndDestroyWebView(act, a.id, wvA);
                return null;
            });
            WebView wvARebuilt = openOfflineAccountPage(act, a);
            assertNotSame(wvA, wvARebuilt);
            String readA3 = readAuthState(wvARebuilt);
            assertTrue("A cookie must survive eviction & rebuild: " + readA3, readA3.contains("hatch_sess=TOKEN_A"));
            assertTrue("A localStorage must survive eviction & rebuild: " + readA3, readA3.contains("USER_A"));
        } finally {
            AndroidTestSupport.closeScenario(scenario, actRef[0]);
        }
    }

    @Test
    public void processDirectorySuffixProvidesRealIsolationAcrossProcessesWithoutMultiProfile() throws Exception {
        Context testCtx = InstrumentationRegistry.getInstrumentation().getContext();

        // 先清干净两个探针目录，确保跨运行可重复
        assertEquals("CLEARED", callProbeService(testCtx, ProcessDirectoryProbeService.ProcessA.class, "clear", ""));
        assertEquals("CLEARED", callProbeService(testCtx, ProcessDirectoryProbeService.ProcessB.class, "clear", ""));

        // 进程 A（suffix=iso_test_a）写入登录 Cookie + localStorage
        String writeA = callProbeService(testCtx, ProcessDirectoryProbeService.ProcessA.class, "write", "PROC_A_SECRET");
        assertTrue("Process A write failed: " + writeA, writeA.contains("PROC_A_SECRET"));

        // 进程 B（suffix=iso_test_b）访问同一源：绝不能读到进程 A 的任何 Cookie 或 localStorage
        String readBInitial = callProbeService(testCtx, ProcessDirectoryProbeService.ProcessB.class, "read", "");
        assertFalse("Process B leaked A cookie/storage: " + readBInitial, readBInitial.contains("PROC_A_SECRET"));

        // 进程 B 写入自己数据后再彻底退出清除（模拟鸿蒙卓易通第二个账号退出）
        String writeB = callProbeService(testCtx, ProcessDirectoryProbeService.ProcessB.class, "write", "PROC_B_SECRET");
        assertTrue("Process B write failed: " + writeB, writeB.contains("PROC_B_SECRET"));
        assertEquals("CLEARED", callProbeService(testCtx, ProcessDirectoryProbeService.ProcessB.class, "clear", ""));

        // 验证进程 B 清理后确实已空
        String readBAfterClear = callProbeService(testCtx, ProcessDirectoryProbeService.ProcessB.class, "read", "");
        assertFalse("Process B cookie should be cleared: " + readBAfterClear,
                readBAfterClear.contains("PROC_B_SECRET"));

        // 回到进程 A 读取：A 的登录 Cookie 与 localStorage 100% 完好无损！
        String readAAfterBLogout = callProbeService(testCtx, ProcessDirectoryProbeService.ProcessA.class, "read", "");
        assertTrue("Process A lost cookie after B logout: " + readAAfterBLogout,
                readAAfterBLogout.contains("hatch_sess=PROC_A_SECRET"));
        assertTrue("Process A lost localStorage after B logout: " + readAAfterBLogout,
                readAAfterBLogout.contains("|PROC_A_SECRET"));
    }

    @Test
    public void processDirectoryModeHandoffEmitsSwitchIntentAndBlocksCrossAccountWebView() throws Exception {
        Context ctx = AndroidTestSupport.targetContext();
        AccountsStore seed = new AccountsStore(ctx);
        seed.setAutoLoadOnStartup(false);
        Account a1 = seed.addDefault();
        seed.setCurrentSync(a1.id);

        AtomicReference<Intent> capturedSwitch = new AtomicReference<>();
        MainActivity.processSwitchLauncherForTest = capturedSwitch::set;

        ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);
        final MainActivity[] actRef = new MainActivity[1];
        try {
            scenario.onActivity(act -> actRef[0] = act);
            MainActivity act = actRef[0];

            // 模拟无 MULTI_PROFILE 设备（如鸿蒙卓易通）进入 PROCESS_DIRECTORY 模式，账号 1 绑定默认目录
            AndroidTestSupport.onMain(() -> {
                WebViewIsolationManager iso = act.getIsolationManagerForTest();
                iso.setRuntimeStateForTest(WebViewIsolationManager.Mode.PROCESS_DIRECTORY, "");
                iso.setDefaultDirAccountId(a1.id);
                setPrivateBoolean(act, "multiProfileSupported", false);
                setPrivateField(act, "profileStore", null);
                invokePrivate(act, "refreshIsolationFootnoteUi");
                return null;
            });

            // 抽屉底部文案应诚实显示独立目录隔离模式
            String footnote = AndroidTestSupport.onMain(() -> {
                TextView tv = act.findViewById(R.id.drawerFootnote);
                return tv != null ? tv.getText().toString() : "";
            });
            assertEquals(ctx.getString(R.string.drawer_footnote_process), footnote);

            // 点击添加第二个账号：应同步落盘新账号 ID 并发射 ProcessSwitchActivity 交接 Intent，且拒绝在当前进程访问账号 2 Cookie
            AndroidTestSupport.onMain(() -> {
                invokePrivate(act, "addAccount");
                return null;
            });

            Intent switchIntent = capturedSwitch.get();
            assertNotNull("Adding account 2 in PROCESS_DIRECTORY mode must trigger ProcessSwitchActivity", switchIntent);
            String token = switchIntent.getStringExtra(ProcessSwitchActivity.EXTRA_HANDOFF_TOKEN);
            assertNotNull("Handoff token must be passed via ProcessSwitchActivity", token);
            assertFalse(token.isEmpty());
            assertEquals(Process.myPid(), switchIntent.getIntExtra(ProcessSwitchActivity.EXTRA_MAIN_PID, -1));
            long newId = ctx.getSharedPreferences("accounts", Context.MODE_PRIVATE).getLong("currentId", -1L);
            assertTrue("New account id should be > a1.id", newId > a1.id);
            WebViewIsolationManager.PendingHandoff handoff = act.getIsolationManagerForTest()
                    .consumePendingHandoff(token, System.currentTimeMillis());
            assertNotNull("Valid one-shot handoff record must be persisted", handoff);
            assertEquals(newId, handoff.targetAccountId);
            assertNull("Current process must refuse CookieManager for account 2",
                    AndroidTestSupport.onMain(() -> act.getCookieManagerForAccountForTest(newId)));
            // 直接断言当前进程绝不允许为账号 2 实例化 WebView
            Account a2 = new AccountsStore(ctx).findById(newId);
            assertNotNull(a2);
            WebView blockedWv = AndroidTestSupport.onMain(() -> {
                Method m = MainActivity.class.getDeclaredMethod("getOrCreateWebView", Account.class, String.class, boolean.class);
                m.setAccessible(true);
                return (WebView) m.invoke(act, a2, "about:blank", false);
            });
            assertNull("Current process must refuse WebView creation for account 2", blockedWv);
        } finally {
            AndroidTestSupport.closeScenario(scenario, actRef[0]);
        }
    }

    @Test
    public void unisolatedModeBlocksFakeSecondAccountAndShowsSettingsDiagnostics() throws Exception {
        Context ctx = AndroidTestSupport.targetContext();
        AccountsStore seed = new AccountsStore(ctx);
        seed.setAutoLoadOnStartup(false);
        seed.addDefault();

        ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);
        final MainActivity[] actRef = new MainActivity[1];
        try {
            scenario.onActivity(act -> actRef[0] = act);
            MainActivity act = actRef[0];

            // 先检查正常模式下全局设置的账号隔离引擎诊断页（主列表 -> 账号隔离引擎二级页）
            AndroidTestSupport.onMain(() -> {
                invokePrivate(act, "showGlobalSettingsDialog");
                return null;
            });
            View settingsDialog = awaitWindowContainingId(R.id.gsRowIsolation);
            AndroidTestSupport.onMain(() -> {
                settingsDialog.findViewById(R.id.gsRowIsolation).performClick();
                return null;
            });
            TextView badge = settingsDialog.findViewById(R.id.gsIsolationBadge);
            TextView toggle = settingsDialog.findViewById(R.id.gsBtnIsolationToggle);
            assertNotNull(badge);
            assertNotNull(toggle);
            assertEquals(act.getString(R.string.gs_isolation_badge_profile), badge.getText().toString());
            assertTrue(toggle.isShown());
            AndroidTestSupport.onMain(() -> {
                View close = settingsDialog.findViewById(R.id.gsBtnClose);
                if (close != null) close.performClick();
                return null;
            });

            // 模拟最差受限设备（UNISOLATED_SHARED），锁定账号 1 为唯一归属账号
            Account existingOwner = new AccountsStore(ctx).all().get(0);
            AndroidTestSupport.onMain(() -> {
                WebViewIsolationManager iso = act.getIsolationManagerForTest();
                iso.setRuntimeStateForTest(WebViewIsolationManager.Mode.UNISOLATED_SHARED, "");
                iso.setSingleEnvOwnerAccountId(existingOwner.id);
                setPrivateBoolean(act, "multiProfileSupported", false);
                setPrivateField(act, "profileStore", null);
                invokePrivate(act, "refreshIsolationFootnoteUi");
                invokePrivate(act, "addAccount");
                return null;
            });

            View blockedDialog = AndroidTestSupport.dialogWith(act.getString(R.string.webview_unisolated_add_title));
            assertNotNull("Expected blocking dialog in UNISOLATED_SHARED mode", blockedDialog);
            AccountsStore after = new AccountsStore(ctx);
            assertEquals("Must not create fake second account in UNISOLATED_SHARED mode", 1, after.all().size());

            // 即使存储里已有第二个账号（如历史升级/导入），UNISOLATED_SHARED 模式下也必须拒绝切换加载与访问其 Cookie/WebView
            Account rogue = after.addDefault();
            AndroidTestSupport.onMain(() -> {
                Field sf = MainActivity.class.getDeclaredField("store");
                sf.setAccessible(true);
                ((AccountsStore) sf.get(act)).reload();
                return null;
            });
            assertNull("UNISOLATED_SHARED must refuse CookieManager for non-owner account",
                    AndroidTestSupport.onMain(() -> act.getCookieManagerForAccountForTest(rogue.id)));
            boolean switchedToRogue = AndroidTestSupport.onMain(() -> {
                Method m = MainActivity.class.getDeclaredMethod("switchTo", long.class, boolean.class);
                m.setAccessible(true);
                return (Boolean) m.invoke(act, rogue.id, false);
            });
            assertFalse("UNISOLATED_SHARED must block switching to non-owner account", switchedToRogue);

            // 删除原所有者账号后，UNISOLATED_SHARED 应清空归属锁，避免永久锁死新账号
            AndroidTestSupport.onMain(() -> {
                Method del = MainActivity.class.getDeclaredMethod("deleteAccount", long.class);
                del.setAccessible(true);
                del.invoke(act, existingOwner.id);
                return null;
            });
            assertTrue("Deleting owner in UNISOLATED_SHARED must allow remaining/new account to claim clean env",
                    act.getIsolationManagerForTest().ensureSingleEnvOwnerOrReject(rogue.id));
        } finally {
            AndroidTestSupport.closeScenario(scenario, actRef[0]);
        }
    }

    // ---------- Helpers ----------

    private View awaitWindowContainingId(int viewId) throws Exception {
        View[] found = new View[1];
        AndroidTestSupport.await(() -> {
            for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                if (root.isShown() && root.findViewById(viewId) != null) {
                    found[0] = root;
                    return true;
                }
            }
            return false;
        });
        return found[0];
    }

    private WebView openOfflineAccountPage(MainActivity act, Account account) throws Exception {
        WebView wv = AndroidTestSupport.onMain(() -> {
            Method m = MainActivity.class.getDeclaredMethod("getOrCreateWebView", Account.class, String.class, boolean.class);
            m.setAccessible(true);
            WebView created = (WebView) m.invoke(act, account, "about:blank", false);
            if (created != null) {
                created.getSettings().setBlockNetworkLoads(true);
            }
            return created;
        });
        assertNotNull("WebView creation failed for account " + account.id, wv);
        // 等待 getOrCreateWebView 的 about:blank 导航完成，避免竞态覆盖 loadDataWithBaseURL
        awaitLong(() -> {
            String u = wv.getUrl();
            return u != null && !u.isEmpty() && wv.getProgress() == 100;
        });
        AndroidTestSupport.onMain(() -> {
            wv.stopLoading();
            wv.loadDataWithBaseURL(BASE_ORIGIN, PROBE_HTML, "text/html", "UTF-8", BASE_ORIGIN);
            return null;
        });
        awaitLong(() -> {
            String curUrl = wv.getUrl();
            String title = wv.getTitle();
            return curUrl != null && curUrl.startsWith("https://muse.ai")
                    && wv.getProgress() == 100 && "MuseIso".equals(title);
        });
        return wv;
    }

    private static void awaitLong(java.util.concurrent.Callable<Boolean> ready) throws Exception {
        long deadline = android.os.SystemClock.uptimeMillis() + 20_000L;
        do {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            if (AndroidTestSupport.onMain(ready)) return;
            android.os.SystemClock.sleep(50);
        } while (android.os.SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Timed out waiting for WebView page state");
    }

    private String readAuthState(WebView wv) throws Exception {
        return evalJsSync(wv, "(function(){return (document.cookie||'')+'|'+(localStorage.getItem('muse_uid')||'');})()");
    }

    private String evalJsSync(WebView wv, String script) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> out = new AtomicReference<>("");
        AndroidTestSupport.onMain(() -> {
            wv.evaluateJavascript(script, v -> {
                out.set(v == null ? "" : v);
                latch.countDown();
            });
            return null;
        });
        assertTrue("JS evaluation timed out", latch.await(10, TimeUnit.SECONDS));
        return out.get();
    }

    private String callProbeService(Context ctx, Class<? extends ProcessDirectoryProbeService> serviceClass,
                                    String op, String value) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>();
        AtomicReference<String> error = new AtomicReference<>();
        AtomicReference<ServiceConnection> connRef = new AtomicReference<>();

        Messenger replyMessenger = new Messenger(new Handler(Looper.getMainLooper()) {
            @Override
            public void handleMessage(Message msg) {
                Bundle b = msg.getData();
                result.set(b.getString(ProcessDirectoryProbeService.KEY_RESULT));
                error.set(b.getString(ProcessDirectoryProbeService.KEY_ERROR));
                done.countDown();
            }
        });

        ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                try {
                    Messenger remote = new Messenger(service);
                    Message msg = Message.obtain(null, ProcessDirectoryProbeService.CMD_RUN);
                    Bundle b = new Bundle();
                    b.putString(ProcessDirectoryProbeService.KEY_OP, op);
                    b.putString(ProcessDirectoryProbeService.KEY_VALUE, value);
                    msg.setData(b);
                    msg.replyTo = replyMessenger;
                    remote.send(msg);
                } catch (Exception e) {
                    error.set(e.toString());
                    done.countDown();
                }
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
            }
        };
        connRef.set(conn);

        assertTrue("Failed to bind " + serviceClass.getSimpleName(),
                ctx.bindService(new Intent(ctx, serviceClass), conn, Context.BIND_AUTO_CREATE));
        try {
            assertTrue("Probe service timed out: " + serviceClass.getSimpleName(), done.await(20, TimeUnit.SECONDS));
            if (error.get() != null) {
                fail("Probe service error (" + serviceClass.getSimpleName() + "): " + error.get());
            }
            return result.get();
        } finally {
            try { ctx.unbindService(connRef.get()); } catch (Exception ignored) {}
        }
    }

    @SuppressWarnings("unchecked")
    private static void removeAndDestroyWebView(MainActivity act, long id, WebView wv) throws Exception {
        Field f = MainActivity.class.getDeclaredField("webViews");
        f.setAccessible(true);
        LruAccountRegistry<WebView> registry = (LruAccountRegistry<WebView>) f.get(act);
        if (registry != null) registry.remove(id);
        Method m = MainActivity.class.getDeclaredMethod("destroyWebView", WebView.class);
        m.setAccessible(true);
        m.invoke(act, wv);
    }

    private static void setPrivateBoolean(Object target, String name, boolean val) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.setBoolean(target, val);
    }

    private static void setPrivateField(Object target, String name, Object val) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, val);
    }

    private static void invokePrivate(Object target, String name) throws Exception {
        Method m = target.getClass().getDeclaredMethod(name);
        m.setAccessible(true);
        m.invoke(target);
    }
}
