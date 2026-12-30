package com.seekstars.muselauncher;

import static com.seekstars.muselauncher.AndroidTestSupport.await;
import static com.seekstars.muselauncher.AndroidTestSupport.click;
import static com.seekstars.muselauncher.AndroidTestSupport.dialogWith;
import static com.seekstars.muselauncher.AndroidTestSupport.invoke;
import static com.seekstars.muselauncher.AndroidTestSupport.onMain;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.CheckBox;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.MonitoringInstrumentation;
import androidx.test.runner.intercepting.InterceptingActivityFactory;
import androidx.test.uiautomator.UiDevice;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

/** Real Activity, service and notification, but no network, account login or page timer. */
@RunWith(AndroidJUnit4.class)
public class BackgroundApprovalRuntimeTest {
    private static final String URL = "https://muse.ai/";
    private static final String PAGE = """
            <title>ready</title><main></main><script>
            window.qa = { pending: false, reads: 0, decisions: [], intervals: new Set() };
            window.setInterval = run => { const id = { run }; qa.intervals.add(id); return id; };
            window.clearInterval = id => qa.intervals.delete(id);
            qa.transport = {
              targetKey: 'fixture-__ID__', gatewayUrl: 'offline', isReady: true,
              async sendRequest(method, params, opts) {
                if (opts.expectedTargetKey !== 'fixture-__ID__') throw Error('wrong target');
                if (method === 'egress.approvals') {
                  qa.reads++;
                  const pending = window.screenQueue ? screenQueue.pending() : qa.pending;
                  return { pending_approvals: pending ? [{ approval_id: qa.itemId || 'offline-__ID__',
                    approval_type: 'site_access', status: 'pending', decision_options: ['allow_once'] }] : [] };
                }
                if (method !== 'egress.approval.decide') throw Error(method);
                qa.pending = !!qa.keepPending;
                const decision = params.approval_id + ':' + params.decision;
                qa.decisions.push(decision);
                if (window.screenQueue) screenQueue.decide(decision,
                    window.__museAutoApprove.stats().nativeDriven && qa.intervals.size === 0);
                return { ok: true };
              }
            };
            document.querySelector('main').__reactFiber$offline = { memoizedProps: { value: qa.transport } };
            </script>
            """;

    // Called only by the blocked-network fixture, never by a test timer or a production page.
    public static final class ScreenQueue {
        private final PowerManager power;
        private volatile long due = Long.MAX_VALUE;
        private volatile long received;
        private volatile int count;
        private volatile String result;
        private volatile boolean nativeWhileOff;

        ScreenQueue(PowerManager power) { this.power = power; }

        @JavascriptInterface public boolean pending() {
            return count == 0 && SystemClock.elapsedRealtime() >= due;
        }

        @JavascriptInterface public void decide(String decision, boolean nativeDriven) {
            received = SystemClock.elapsedRealtime();
            nativeWhileOff = nativeDriven && !power.isInteractive();
            result = decision;
            count++;
        }

        void verify(int id, long deadline) {
            assertEquals("decision count for fixture " + id, 1, count);
            assertEquals("offline-" + id + ":allow_once", result);
            assertTrue("not a native pulse while asleep", nativeWhileOff);
            assertTrue("decision outside screen-off window: " + received, received >= due && received <= deadline);
        }
    }

    private final Context context = AndroidTestSupport.targetContext();
    private final MonitoringInstrumentation runner = (MonitoringInstrumentation)
            InstrumentationRegistry.getInstrumentation();
    private final String prefsName = "approval_test_" + UUID.randomUUID();
    @Rule public final TemporaryFolder files = new TemporaryFolder(context.getCacheDir());
    private ActivityScenario<MainActivity> scenario;
    private MainActivity activity;
    private WebView page;
    private OfflineGrant grant;
    private OfflineGrant secondGrant;
    private final ArrayList<Intent> verificationLaunches = new ArrayList<>();

    private static final class OfflineGrant implements NativeApprovalClient.Grant {
        final long accountId;
        int opens, reads, closes;
        final ArrayList<String> pending = new ArrayList<>();
        final ArrayList<String> decisions = new ArrayList<>();
        final ArrayList<Runnable> lateReads = new ArrayList<>();
        int failReads;
        String target;
        Consumer<NativeApprovalClient.Reply> taskEvents;

        OfflineGrant(String... ids) {
            this(1L, ids);
        }

        OfflineGrant(long accountId, String... ids) {
            this.accountId = accountId;
            target = "fixture-" + accountId;
            java.util.Collections.addAll(pending, ids);
        }

        @Override public long accountId() { return accountId; }
        @Override public String targetKey() { return target; }
        @Override public boolean authorizedForSharedQueue() { return true; }
        @Override public NativeApprovalClient.Channel open(Consumer<NativeApprovalClient.Reply> tasks) {
            assertEquals("Previous channel must close before reconnecting", opens, closes);
            opens++;
            taskEvents = tasks;
            return new NativeApprovalClient.Channel() {
                private boolean closed;

                @Override public void request(String method, JSONObject params, String expectedTarget,
                                              Consumer<NativeApprovalClient.Reply> callback) {
                    assertFalse("Request on a closed channel", closed);
                    assertEquals(target, expectedTarget);
                    try {
                        JSONObject result = new JSONObject().put("ok", true);
                        if ("egress.approvals".equals(method)) {
                            reads++;
                            JSONArray rows = new JSONArray();
                            for (String id : pending) {
                                rows.put(new JSONObject().put("approval_id", id).put("approval_type", "site_access")
                                        .put("decision_options", new JSONArray().put("allow_once")));
                            }
                            result.put("pending_approvals", rows);
                            if (failReads > 0) {
                                failReads--;
                                NativeApprovalClient.Reply stale = new NativeApprovalClient.Reply(target, result);
                                lateReads.add(() -> callback.accept(stale));
                                callback.accept(null);
                                return;
                            }
                        } else {
                            assertEquals("egress.approval.decide", method);
                            assertEquals("allow_once", params.getString("decision"));
                            decisions.add(params.getString("approval_id"));
                        }
                        callback.accept(new NativeApprovalClient.Reply(target, result));
                    } catch (org.json.JSONException e) { throw new AssertionError(e); }
                }
                @Override public void close() {
                    assertFalse("The same channel was closed twice", closed);
                    closed = true;
                    closes++;
                }
            };
        }
    }

    @Before public void setUp() throws Exception {
        assumeTrue("Only run on an empty test profile", "[]".equals(context
                .getSharedPreferences("accounts", Context.MODE_PRIVATE).getString("list", "[]")));
        SharedPreferences isolated = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        runner.interceptActivityUsing(new InterceptingActivityFactory() {
            @Override public boolean shouldIntercept(ClassLoader loader, String name, Intent intent) {
                return MainActivity.class.getName().equals(name);
            }
            @Override public Activity create(ClassLoader loader, String name, Intent intent) {
                return new MainActivity() {
                    @Override NativeApprovalClient.Grant nativeApprovalOffer(long id) {
                        if (grant != null && grant.accountId == id) return grant;
                        if (secondGrant != null && secondGrant.accountId == id) return secondGrant;
                        return super.nativeApprovalOffer(id);
                    }
                    @Override public void startActivity(Intent intent) {
                        if (intent.getData() != null && "fixture.invalid".equals(intent.getData().getHost())) {
                            verificationLaunches.add(new Intent(intent));
                            return;
                        }
                        super.startActivity(intent);
                    }
                    @Override public File getFilesDir() { return files.getRoot(); }
                    @Override public SharedPreferences getSharedPreferences(String key, int mode) {
                        return "accounts".equals(key) ? isolated : super.getSharedPreferences(key, mode);
                    }
                    @Override protected void onCreate(Bundle state) {
                        AccountsStore fixture = new AccountsStore(this);
                        fixture.setAutoLoadOnStartup(false);
                        fixture.setWebViewCompatNoticeDismissed(true);
                        fixture.setLastUpdateCheckAt(System.currentTimeMillis());
                        super.onCreate(state);
                    }
                };
            }
        });
        scenario = ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(a -> activity = a);
        assertEquals(files.getRoot(), onMain(activity::getFilesDir));
    }

    @After public void tearDown() throws Exception {
        try {
            MainActivity live = activity != null && !onMain(activity::isDestroyed) ? activity : null;
            AndroidTestSupport.closeScenario(scenario, live);
        } finally {
            try {
                // A failed assertion may leave an owner running after the last Activity has gone.
                if (scenario != null) {
                    context.stopService(new Intent(context, BackgroundApprovalService.class));
                    waitFor("fixture service shutdown", () -> !serviceRunning());
                }
            } finally {
                runner.useDefaultInterceptingActivityFactory();
                context.deleteSharedPreferences(prefsName);
            }
        }
    }

    private Field field(String name) throws NoSuchFieldException {
        Field field = MainActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private void level(int value) throws Exception {
        onMain(() -> invoke(activity, "setAutoApproveLevel", new Class<?>[]{int.class}, value));
    }

    private NativeApprovalClient approvals() throws ReflectiveOperationException {
        return (NativeApprovalClient) field("nativeApprovals").get(activity);
    }

    private void loadOfflinePage() throws Exception {
        loadOfflinePage(1, null);
    }

    @SuppressWarnings("unchecked")
    private void loadOfflinePage(int id, ScreenQueue queue) throws Exception {
        page = onMain(() -> {
            AccountsStore store = (AccountsStore) field("store").get(activity);
            Account account = store.findById(id);
            if (account == null) account = store.addDefault();
            assertEquals(id, account.id);
            assertEquals(id, store.getCurrentId());
            WebView view = new WebView(activity);
            view.getSettings().setBlockNetworkLoads(true);
            view.getSettings().setJavaScriptEnabled(true);
            if (queue != null) view.addJavascriptInterface(queue, "screenQueue");
            ((ViewGroup) activity.findViewById(R.id.webContainer)).addView(view);
            ((LruAccountRegistry<WebView>) field("webViews").get(activity)).put(account.id, view);
            field("currentWebView").set(activity, view);
            view.loadDataWithBaseURL(URL, PAGE.replace("__ID__", String.valueOf(id)), "text/html", "UTF-8", URL);
            return view;
        });
        // The first renderer can start slowly on a cold device. Keep the full readiness check.
        waitFor("offline WebView " + id + " to finish loading", () -> onMain(() ->
                URL.equals(page.getUrl()) && page.getProgress() == 100 && "ready".equals(page.getTitle())));
        onMain(() -> {
            AccountsStore store = (AccountsStore) field("store").get(activity);
            ((SparseArray<Boolean>) field("webLoaded").get(activity)).put((int) store.getCurrentId(), true);
            return null;
        });
    }

    private String js(String script) throws Exception {
        AtomicReference<String> result = new AtomicReference<>();
        onMain(() -> { page.evaluateJavascript(script, result::set); return null; });
        await(() -> result.get() != null);
        return result.get();
    }

    @SuppressWarnings("deprecation") // Android O+ still reports the calling app's own services.
    private boolean serviceRunning() {
        for (ActivityManager.RunningServiceInfo info : context.getSystemService(ActivityManager.class)
                .getRunningServices(Integer.MAX_VALUE)) {
            if (BackgroundApprovalService.class.getName().equals(info.service.getClassName())) return true;
        }
        return false;
    }

    private Notification notification() {
        for (StatusBarNotification entry : context.getSystemService(NotificationManager.class).getActiveNotifications()) {
            if (entry.getId() == BackgroundApprovalService.NOTIFICATION_ID) return entry.getNotification();
        }
        return null;
    }

    // The QA runner pre-grants notification access. Replay the delayed Android 13+ result on the real Activity.
    private void deliverNotificationGrant() throws Exception {
        int code = field("REQ_APPROVAL_NOTIFICATION").getInt(null);
        scenario.onActivity(a -> a.onRequestPermissionsResult(code,
                new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                new int[]{PackageManager.PERMISSION_GRANTED}));
    }

    private Dialog openGlobalSettings() throws Exception {
        return onMain(() -> {
            invoke(activity, "showGlobalSettingsDialog", new Class<?>[0]);
            Dialog dialog = (Dialog) field("globalSettingsDialog").get(activity);
            if (dialog != null) {
                View row = dialog.findViewById(R.id.gsRowAutoApprove);
                if (row != null) row.performClick();
            }
            return dialog;
        });
    }

    private void checkNativeOption(boolean enable) throws Exception {
        Dialog dialog = openGlobalSettings();
        onMain(() -> {
            CheckBox toggle = dialog.findViewById(R.id.gsNativeApproval);
            assertFalse(toggle.isChecked());
            assertEquals(enable ? View.VISIBLE : View.GONE, toggle.getVisibility());
            if (enable) {
                toggle.performClick();
                assertTrue(toggle.isChecked());
            }
            dialog.dismiss();
            return null;
        });
    }

    private boolean showsApprovalStatus(Dialog settings, int message) {
        TextView status = settings.findViewById(R.id.gsApprovalStatus);
        return status.getVisibility() == View.VISIBLE && status.getText().toString().contains(activity.getString(message));
    }

    private final class DeviceFlow implements AutoCloseable {
        final CountDownLatch polled = new CountDownLatch(1);
        final CountDownLatch releaseToken = new CountDownLatch(1);
        final CountDownLatch denied = new CountDownLatch(1);
        volatile boolean revoke;
        final Dialog settings;
        final CheckBox option;
        final AlertDialog prompt;
        final long id;

        DeviceFlow() throws Exception {
            // Never proceed down the interceptor chain, including on unexpected requests.
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
                String body;
                int status = 200;
                switch (chain.request().url().toString()) {
                    case "https://fixture.invalid/oauth/device_authorization" -> body = """
                            {"device_code":"offline-device","user_code":"TEST-1234","interval":1,
                             "verification_uri":"https://fixture.invalid/verify","expires_in":90}
                            """;
                    case "https://fixture.invalid/oauth/token" -> {
                        polled.countDown();
                        try {
                            if (!releaseToken.await(5, TimeUnit.SECONDS)) throw new IOException("Token gate timed out");
                        } catch (InterruptedException cancelled) {
                            Thread.currentThread().interrupt();
                            throw new IOException(cancelled);
                        }
                        body = """
                                {"access_token":"offline-token","token_type":"Bearer","target_key":"fixture-1",
                                 "scope":"egress.approvals egress.approval.decide","expires_in":300}
                                """;
                    }
                    case "https://fixture.invalid/rpc" -> {
                        if (revoke) {
                            status = 401;
                            body = "{}";
                            denied.countDown();
                        } else {
                            // A manual-only item keeps the native reader active without allowing writes.
                            Buffer buffer = new Buffer();
                            chain.request().body().writeTo(buffer);
                            try {
                                JSONObject request = new JSONObject(buffer.readUtf8());
                                if (!"egress.approvals".equals(request.optString("method"))) {
                                    throw new IOException("Unexpected offline decision");
                                }
                                body = new JSONObject().put("jsonrpc", "2.0").put("id", request.getString("id"))
                                        .put("target_key", "fixture-1").put("result", new JSONObject()
                                                .put("pending_approvals", new JSONArray().put(new JSONObject()
                                                        .put("approval_id", "manual").put("approval_type", "payment"))))
                                        .toString();
                            } catch (org.json.JSONException malformed) {
                                throw new IOException(malformed);
                            }
                        }
                    }
                    default -> throw new IOException("Unexpected offline request");
                }
                return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(status).message("Offline").body(ResponseBody.create(body, MediaType.get("application/json"))).build();
            }).build();
            ApprovalGateway gateway = new ApprovalGateway("https://fixture.invalid/", "fixture-launcher", client,
                    SystemClock::elapsedRealtime, new Handler(Looper.getMainLooper())::post);
            loadOfflinePage();
            id = onMain(() -> {
                field("approvalGateway").set(activity, gateway);
                return ((AccountsStore) field("store").get(activity)).getCurrentId();
            });
            level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
            waitFor("offline target", () -> "\"fixture-1\"".equals(js(AutoApproveHelper.buildApprovalTargetScript())));
            settings = openGlobalSettings();
            option = onMain(() -> settings.findViewById(R.id.gsNativeApproval));
            prompt = openPrompt();
            scenario.onActivity(a -> assertTrue(verificationLaunches.isEmpty()));
            assertEnabled(false);
        }

        AlertDialog openPrompt() throws Exception {
            AlertDialog opened = onMain(() -> {
                assertEquals(View.VISIBLE, option.getVisibility());
                assertTrue(option.isEnabled());
                assertFalse(option.isChecked());
                assertTrue(option.performClick());
                Object auth = field("approvalAuthorization").get(activity);
                assertNotNull(auth);
                Field dialog = ApprovalAuthorization.class.getDeclaredField("dialog");
                dialog.setAccessible(true);
                AlertDialog shown = (AlertDialog) dialog.get(auth);
                assertTrue(shown.isShowing());
                // Check on this same UI turn, before the WebView and worker callbacks can return.
                assertFalse(shown.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
                return shown;
            });
            await(() -> opened.isShowing() && opened.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
            scenario.onActivity(a -> assertNotNull(AndroidTestSupport.text(opened.getWindow().getDecorView(), "TEST-1234")));
            return opened;
        }

        void assertEnabled(boolean enabled) throws Exception {
            onMain(() -> {
                assertEquals(enabled, option.isChecked());
                assertEquals(enabled, ((NativeApprovalClient) field("nativeApprovals").get(activity)).enabled(id));
                NativeApprovalClient.Grant offer = activity.nativeApprovalOffer(id);
                if (enabled) {
                    assertTrue(NativeApprovalClient.available(id, offer));
                    assertEquals("fixture-1", offer.targetKey());
                } else assertNull(offer);
                return null;
            });
        }

        void confirm() throws Exception {
            scenario.onActivity(a -> {
                assertTrue(prompt.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
                assertEquals(1, verificationLaunches.size());
                Intent browser = verificationLaunches.get(0);
                assertEquals(Intent.ACTION_VIEW, browser.getAction());
                assertEquals("https://fixture.invalid/verify", browser.getDataString());
            });
            assertTrue("Missing token request", polled.await(5, TimeUnit.SECONDS));
            assertEnabled(false);
        }

        void finishExchange() throws Exception {
            releaseToken.countDown();
            await(() -> !prompt.isShowing() && field("approvalAuthorization").get(activity) == null);
        }

        @Override public void close() {
            releaseToken.countDown();
            scenario.onActivity(a -> settings.dismiss());
        }
    }

    @Test public void deviceApprovalRequiresConfirmationAndCanBeDisabled() throws Exception {
        try (DeviceFlow flow = new DeviceFlow()) {
            // Wait past one advertised poll interval so an automatic poll cannot pass unnoticed.
            assertFalse("Polled before confirmation", flow.polled.await(1500, TimeUnit.MILLISECONDS));
            flow.assertEnabled(false);
            flow.confirm();
            flow.finishExchange();
            flow.assertEnabled(true);
            scenario.onActivity(a -> assertTrue(flow.option.performClick()));
            flow.assertEnabled(false);
        }
    }

    @Test public void deviceApprovalWaitsForBrowserReturnBeforeBinding() throws Exception {
        try (DeviceFlow flow = new DeviceFlow()) {
            flow.confirm();
            AndroidTestSupport.backgroundTask(activity);
            flow.releaseToken.countDown();
            await(() -> !flow.prompt.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
            flow.assertEnabled(false);
            AndroidTestSupport.resumeTask(activity);
            flow.finishExchange();
            flow.assertEnabled(true);
            level(AutoApproveHelper.LEVEL_OFF);
            flow.assertEnabled(false);
        }
    }

    @Test public void stoppingL3DuringTokenRequestDiscardsLateAuthorization() throws Exception {
        try (DeviceFlow flow = new DeviceFlow()) {
            flow.confirm();
            level(AutoApproveHelper.LEVEL_OFF);
            flow.finishExchange();
            level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
            flow.assertEnabled(false);
        }
    }

    @Test public void changedPageTargetRejectsPendingDeviceApproval() throws Exception {
        try (DeviceFlow flow = new DeviceFlow()) {
            flow.confirm();
            assertEquals("\"fixture-2\"", js("qa.transport.targetKey = 'fixture-2'"));
            flow.finishExchange();
            flow.assertEnabled(false);
            assertEquals("true", js("window.__museAutoApprove.isRunning()"));
        }
    }

    @Test public void cancellingDeviceApprovalLeavesPageInControl() throws Exception {
        try (DeviceFlow flow = new DeviceFlow()) {
            scenario.onActivity(a -> assertTrue(flow.prompt.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()));
            await(() -> !flow.prompt.isShowing() && field("approvalAuthorization").get(activity) == null);
            assertFalse(flow.polled.await(1500, TimeUnit.MILLISECONDS));
            scenario.onActivity(a -> assertTrue(verificationLaunches.isEmpty()));
            flow.assertEnabled(false);
            assertEquals("true", js("window.__museAutoApprove.isRunning()"));
        }
    }

    @Test public void revokedNativeGrantDoesNotSilentlyRestartWebApproval() throws Exception {
        try (DeviceFlow flow = new DeviceFlow()) {
            flow.confirm();
            flow.finishExchange();
            waitFor("verified gateway owner", () -> onMain(() -> approvals().verified(flow.id)));
            assertEquals("false", js("window.__museAutoApprove.isRunning()"));
            AndroidTestSupport.backgroundTask(activity);
            js("qa.pending = true");
            flow.revoke = true;
            assertTrue("Missing unauthorized queue response", flow.denied.await(20, TimeUnit.SECONDS));
            waitFor("revoked gateway", () -> onMain(() -> activity.nativeApprovalOffer(flow.id) == null));
            assertTrue(onMain(() -> approvals().needsAuthorization(flow.id) && !approvals().owns(flow.id)));
            assertEquals("false", js("window.__museAutoApprove.isRunning()"));
            AndroidTestSupport.resumeTask(activity);
            assertTrue(onMain(() -> approvals().needsAuthorization(flow.id)));
            assertEquals("false", js("window.__museAutoApprove.isRunning()"));
            assertEquals("[]", js("qa.decisions"));
            View resume = onMain(() -> flow.settings.findViewById(R.id.gsResumePageApproval));
            await(() -> showsApprovalStatus(flow.settings, R.string.approval_status_auth)
                    && resume.getVisibility() == View.VISIBLE && resume.isEnabled());
            flow.assertEnabled(false);

            AlertDialog retry = flow.openPrompt();
            assertEquals("[]", js("qa.decisions"));
            scenario.onActivity(a -> {
                assertTrue(showsApprovalStatus(flow.settings, R.string.approval_status_authorizing));
                assertTrue(retry.getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
            });
            await(() -> !retry.isShowing() && field("approvalAuthorization").get(activity) == null
                    && approvals().needsAuthorization(flow.id)
                    && showsApprovalStatus(flow.settings, R.string.approval_status_auth));
            flow.assertEnabled(false);
            assertEquals("false", js("window.__museAutoApprove.isRunning()"));
            assertEquals("[]", js("qa.decisions"));
            scenario.onActivity(a -> {
                assertEquals(1, verificationLaunches.size());
                assertEquals(View.VISIBLE, resume.getVisibility());
                assertTrue(resume.performClick());
            });
            await(() -> !approvals().needsAuthorization(flow.id) && !approvals().owns(flow.id)
                    && resume.getVisibility() == View.GONE
                    && showsApprovalStatus(flow.settings, R.string.approval_status_web));
            waitFor("explicitly resumed page decision", () -> "1".equals(js("qa.decisions.length")));
            assertEquals("[\"offline-1:allow_once\"]", js("qa.decisions"));
            assertEquals("true", js("window.__museAutoApprove.isRunning()"));
        }
    }

    private void reopenL3WithOfflinePage(long id, boolean paused) throws Exception {
        NativeApprovalClient previous = onMain(this::approvals);
        AndroidTestSupport.closeScenario(scenario, activity);
        waitFor("old L3 service shutdown", () -> !serviceRunning());
        scenario = ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(a -> activity = a);
        onMain(() -> {
            assertNotSame(previous, approvals());
            AccountsStore store = (AccountsStore) field("store").get(activity);
            assertEquals(AutoApproveHelper.LEVEL_FULL_BACKGROUND, store.getAutoApproveLevel());
            assertEquals(id, store.getCurrentId());
            assertNotNull(store.findById(id));
            assertEquals(paused, store.hasNativeApprovalSelection(id));
            assertEquals(paused, approvals().needsAuthorization(id));
            assertFalse(approvals().enabled(id));
            assertNull(activity.nativeApprovalOffer(id));
            return null;
        });
        loadOfflinePage();
    }

    @Test public void revokedGrantStaysPausedAcrossRestartUntilExplicitPageResume() throws Exception {
        long id;
        try (DeviceFlow flow = new DeviceFlow()) {
            id = flow.id;
            flow.confirm();
            flow.finishExchange();
            waitFor("verified gateway owner", () -> onMain(() -> approvals().verified(id)));
            flow.revoke = true;
            assertTrue("Missing unauthorized queue response", flow.denied.await(20, TimeUnit.SECONDS));
            waitFor("revoked service shutdown", () -> !serviceRunning());
            assertTrue(onMain(() -> approvals().needsAuthorization(id)));
        }

        reopenL3WithOfflinePage(id, true);
        // The fixture has no onPageFinished callback. Apply the restored policy with a row already pending.
        js("qa.keepPending = qa.pending = true");
        onMain(() -> invoke(activity, "syncLoadedApprovals", new Class<?>[0]));
        Dialog settings = openGlobalSettings();
        try {
            View resume = onMain(() -> settings.findViewById(R.id.gsResumePageApproval));
            await(() -> approvals().needsAuthorization(id) && showsApprovalStatus(settings, R.string.approval_status_auth)
                    && resume.getVisibility() == View.VISIBLE && resume.isEnabled());
            assertFalse(onMain(() -> approvals().enabled(id) || approvals().owns(id)));
            assertFalse(serviceRunning());
            assertEquals("true", js("qa.pending && qa.intervals.size === 0 && "
                    + "(!window.__museAutoApprove || !window.__museAutoApprove.isRunning())"));
            assertEquals("[]", js("qa.decisions"));
            scenario.onActivity(a -> {
                assertFalse(settings.<CheckBox>findViewById(R.id.gsNativeApproval).isChecked());
                assertTrue(resume.performClick());
            });
            await(() -> !approvals().needsAuthorization(id) && !approvals().enabled(id)
                    && resume.getVisibility() == View.GONE && showsApprovalStatus(settings, R.string.approval_status_web));
            waitFor("resumed page decision", () -> "1".equals(js("qa.decisions.length")));
            // Re-read the same still-pending row to catch a duplicate submission.
            js("qa.reads = 0");
            waitFor("repeat page read", () -> "true".equals(js("qa.intervals.forEach(id => id.run()); qa.reads > 0")));
            assertEquals("[\"offline-1:allow_once\"]", js("qa.decisions"));
        } finally {
            scenario.onActivity(a -> settings.dismiss());
        }

        reopenL3WithOfflinePage(id, false);
        js("qa.itemId = 'after-resume'; qa.pending = true");
        onMain(() -> invoke(activity, "syncLoadedApprovals", new Class<?>[0]));
        waitFor("page automatically processing a fresh row", () -> "1".equals(js("qa.decisions.length")));
        assertEquals("[\"after-resume:allow_once\"]", js("qa.decisions"));
    }

    private void startL3Page() throws Exception {
        loadOfflinePage();
        level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        await(() -> ((BackgroundApprovalService.Client) field("approvalService").get(activity)).running());
        checkNativeOption(false);
        waitFor("page queue", () -> "\"fixture-1\"".equals(js(AutoApproveHelper.buildApprovalTargetScript())));
    }

    @Test public void foregroundDowngradeStopsThePreviousPageWriter() throws Exception {
        startL3Page();
        for (int from : new int[]{AutoApproveHelper.LEVEL_FULL_BACKGROUND, AutoApproveHelper.LEVEL_MULTI_ACCOUNT}) {
            level(from);
            assertEquals("true", js("window.__museAutoApprove.isRunning()"));
            level(AutoApproveHelper.LEVEL_OFF);
            assertEquals("false", js("window.__museAutoApprove.isRunning()"));
            assertEquals("0", js("qa.intervals.size"));
            assertEquals("[]", js("qa.decisions"));
        }
    }

    @Test public void twoConnectionFailuresRestorePageAndDiscardLateNativeReplies() throws Exception {
        startL3Page();
        grant = new OfflineGrant("stale-native");
        grant.failReads = 2;
        checkNativeOption(true);
        await(() -> grant.closes == 1 && approvals().backingOff(1));
        assertEquals("false", js("window.__museAutoApprove.isRunning()"));
        js("qa.pending = true");
        Dialog settings = openGlobalSettings();
        try {
            await(() -> showsApprovalStatus(settings, R.string.approval_status_retry));
            // Let the normal service retry fire. Neither a manual pulse nor a network change is needed.
            waitFor("second failed connection and page takeover", () -> onMain(() -> grant.closes == 2
                    && !approvals().owns(1) && showsApprovalStatus(settings, R.string.approval_status_fallback)));
            waitFor("fallback page decision", () -> "1".equals(js("qa.decisions.length")));
            onMain(() -> {
                assertEquals(2, grant.lateReads.size());
                for (Runnable late : grant.lateReads) late.run();
                return null;
            });
            runner.waitForIdleSync();
            onMain(() -> {
                assertEquals(2, grant.opens);
                assertEquals(2, grant.reads);
                assertTrue(approvals().enabled(1));
                assertFalse(approvals().owns(1));
                assertFalse(approvals().verified(1));
                assertTrue(showsApprovalStatus(settings, R.string.approval_status_fallback));
                return null;
            });
            assertDecisions(grant);
            assertEquals("true", js("window.__museAutoApprove.isRunning()"));
            assertEquals("[\"offline-1:allow_once\"]", js("qa.decisions"));
        } finally {
            scenario.onActivity(a -> settings.dismiss());
        }
        level(AutoApproveHelper.LEVEL_OFF);
        waitFor("fallback service stop", () -> !serviceRunning());
    }

    private void startNativeOwner() throws Exception {
        startL3Page();
        grant = new OfflineGrant("initial");
        checkNativeOption(true);
        waitFor("foreground native owner", () -> onMain(() -> approvals().owns(1) && approvals().verified(1)
                && !grant.decisions.isEmpty()));
        assertDecisions(grant, "initial");
        assertEquals("false", js("window.__museAutoApprove.isRunning()"));
    }

    private void assertDecisions(OfflineGrant owner, String... ids) throws Exception {
        assertEquals(java.util.Arrays.asList(ids), onMain(() -> new ArrayList<>(owner.decisions)));
    }

    private void finishBackgroundActivity() throws Exception {
        AndroidTestSupport.backgroundTask(activity);
        runner.runOnMainSync(activity::finish);
        await(activity::isDestroyed);
        assertNull(onMain(page::getParent));
        assertTrue(serviceRunning());
    }

    @Test public void nativeOwnerKeepsCurrentPageAndSurvivesBackgroundAndResume() throws Exception {
        startNativeOwner();
        AndroidTestSupport.backgroundTask(activity);
        js("qa.pending = true");
        onMain(() -> grant.pending.add("background"));
        waitFor("native background decision", () -> onMain(() -> grant.decisions.size() >= 2));
        assertDecisions(grant, "initial", "background");
        assertTrue(onMain(() -> page == field("currentWebView").get(activity) && page.getParent() != null));
        assertEquals("false", js("window.__museAutoApprove.isRunning()"));
        AndroidTestSupport.resumeTask(activity);
        assertTrue(onMain(() -> approvals().verified(1) && grant.closes == 0));
        assertEquals("false", js("window.__museAutoApprove.isRunning()"));
        assertEquals("[]", js("qa.decisions"));
        level(AutoApproveHelper.LEVEL_OFF);
        waitFor("L3 disabled", () -> !serviceRunning());
        assertEquals(1, (int) onMain(() -> grant.closes));
    }

    @Test public void notificationStopsNativeOwnerAfterBackgroundActivityIsDestroyed() throws Exception {
        verifyServiceOnlyStop(0);
    }

    @Test public void notificationStopsEveryChannelAfterServiceOnlyReconnects() throws Exception {
        verifyServiceOnlyStop(2);
    }

    private void verifyServiceOnlyStop(int reconnects) throws Exception {
        assumeTrue("Notification permission required", MuseNotificationManager.areSystemNotificationsEnabled(context));
        startNativeOwner();
        AccountsStore isolated = onMain(() -> new AccountsStore(activity));
        assertEquals(AutoApproveHelper.LEVEL_FULL_BACKGROUND, isolated.getAutoApproveLevel());
        ApprovalSession session = onMain(() -> (ApprovalSession) field("approvalSession").get(activity));
        finishBackgroundActivity();
        for (int i = 0; i < reconnects; i++) {
            int previous = onMain(() -> {
                assertNotNull(session.host);
                int opened = grant.opens;
                session.networkChanged(true);
                assertEquals(opened, grant.closes);
                assertFalse(session.approvals.verified(grant.accountId));
                session.networkChanged(false);
                return opened;
            });
            waitFor("service-only reconnect", () -> onMain(() -> grant.opens > previous
                    && session.approvals.verified(grant.accountId)));
        }
        // The request did not exist until after the Activity and all its WebViews were destroyed.
        onMain(() -> grant.pending.add("after-destroy"));
        waitFor("service-only decision", () -> onMain(() -> grant.decisions.size() >= 2));
        assertDecisions(grant, "initial", "after-destroy");
        waitFor("service-only notification", () -> notification() != null);
        Notification foreground = notification();
        assertTrue((foreground.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0);
        assertNotNull(foreground.actions);
        assertTrue(foreground.actions.length > 0);
        // The system may also switch default networks during the test. Count live channels,
        // not the lifetime number of closes across different connection generations.
        assertEquals(1, (int) onMain(() -> grant.opens - grant.closes));
        foreground.actions[0].actionIntent.send();
        waitFor("service-only stop", () -> !serviceRunning() && notification() == null);
        assertEquals(AutoApproveHelper.LEVEL_OFF, isolated.getAutoApproveLevel());
        assertFalse(isolated.hasNativeApprovalSelection(grant.accountId));
        onMain(() -> {
            assertNull(session.host);
            assertFalse(session.approvals.enabled(grant.accountId));
            assertTrue(grant.opens >= reconnects + 1);
            assertEquals("Every opened channel must close exactly once", grant.opens, grant.closes);
            return null;
        });
        assertDecisions(grant, "initial", "after-destroy");
    }

    @Test public void nativeOwnerReconnectsWithoutReplayingOrStartingPageApproval() throws Exception {
        startNativeOwner();
        AndroidTestSupport.backgroundTask(activity);
        js("qa.pending = true");
        int before = onMain(() -> {
            invoke(activity, "onNetworkChanged", new Class<?>[]{String.class}, "lost");
            grant.pending.add("after-reconnect");
            return grant.reads;
        });
        await(() -> grant.closes == 1 && approvals().owns(1) && !approvals().verified(1));
        SystemClock.sleep(6_500L); // Span both a background page tick and a recent-queue read interval.
        assertEquals(before, (int) onMain(() -> grant.reads));
        assertEquals("false", js("window.__museAutoApprove.isRunning()"));
        onMain(() -> invoke(activity, "onNetworkChanged", new Class<?>[]{String.class}, "available"));
        waitFor("independent reconnect", () -> onMain(() -> approvals().verified(1) && grant.opens == 2
                && grant.decisions.size() >= 2));
        assertDecisions(grant, "initial", "after-reconnect");
        assertEquals("[]", js("qa.decisions"));
        assertEquals("false", js("window.__museAutoApprove.isRunning()"));
        level(AutoApproveHelper.LEVEL_OFF);
        waitFor("reconnected service to stop", () -> !serviceRunning());
    }

    @Test public void detachedServiceRunsWithoutAnyPageAndHonorsTheWebWrite() throws Exception {
        loadOfflinePage();
        js("qa.keepPending = qa.pending = true");
        level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        await(() -> ((BackgroundApprovalService.Client) field("approvalService").get(activity)).running());
        waitFor("page write", () -> "1".equals(js("qa.decisions.length")));
        grant = new OfflineGrant("offline-1");
        checkNativeOption(true);
        waitFor("claimed native queue", () -> onMain(() -> approvals().verified(1)));
        AndroidTestSupport.backgroundTask(activity);
        onMain(() -> {
            assertTrue(grant.decisions.isEmpty());
            field("currentWebView").set(activity, null);
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
            return null;
        });
        await(() -> page.getParent() == null && ((LruAccountRegistry<?>) field("webViews").get(activity)).size() == 0);
        onMain(() -> grant.pending.add("new-after-eviction"));
        waitFor("independent write", () -> onMain(() -> !grant.decisions.isEmpty()));
        assertDecisions(grant, "new-after-eviction");
        assertTrue(serviceRunning());
        level(AutoApproveHelper.LEVEL_OFF);
        waitFor("detached service to stop", () -> !serviceRunning());
    }

    @Test public void dualOwnersKeepSeparateClaimsWhenOnlyTheIdlePageIsTrimmed() throws Exception {
        startNativeOwner();
        WebView idlePage = page;
        loadOfflinePage(2, null);
        onMain(() -> {
            idlePage.setVisibility(View.INVISIBLE);
            return invoke(activity, "syncLoadedApprovals", new Class<?>[0]);
        });
        waitFor("second page queue", () -> "\"fixture-2\"".equals(js(AutoApproveHelper.buildApprovalTargetScript())));
        // Both targets use the same initial ID. A global claim set would suppress one of them.
        secondGrant = new OfflineGrant(2, "initial");
        checkNativeOption(true);
        waitFor("both owners", () -> onMain(() -> approvals().verified(1) && approvals().verified(2)
                && !secondGrant.decisions.isEmpty()));
        TaskBoardStore tasks = onMain(() -> {
            invoke(activity, "setTaskBoardEnabled", new Class<?>[]{boolean.class}, true);
            secondGrant.taskEvents.accept(new NativeApprovalClient.Reply(secondGrant.target,
                    new JSONObject().put("__museTask", true).put("type", "started").put("url", URL + "chat/busy")));
            return (TaskBoardStore) field("taskBoard").get(activity);
        });
        await(() -> tasks.hasRunningTask(2) && !tasks.hasRunningTask(1));
        AndroidTestSupport.backgroundTask(activity);
        onMain(() -> {
            // Make both pages trim candidates so task protection, not current-page identity, wins.
            field("currentWebView").set(activity, null);
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW);
            return null;
        });
        await(() -> idlePage.getParent() == null);
        onMain(() -> {
            assertNotNull(page.getParent());
            assertTrue(tasks.hasRunningTask(2));
            field("currentWebView").set(activity, page);
            grant.pending.add("idle-only");
            secondGrant.pending.add("busy-only");
            return null;
        });
        waitFor("both queues after trim", () -> onMain(() -> grant.decisions.size() >= 2
                && secondGrant.decisions.size() >= 2));
        assertDecisions(grant, "initial", "idle-only");
        assertDecisions(secondGrant, "initial", "busy-only");
        assertTrue(onMain(() -> approvals().verified(1) && approvals().verified(2)));
        assertEquals("[]", js("qa.decisions"));
        level(AutoApproveHelper.LEVEL_OFF);
        waitFor("both owners to stop", () -> !serviceRunning());
    }

    @Test public void reopenedActivityInheritsOwnerAndL2PageHonorsNativeClaims() throws Exception {
        startNativeOwner();
        NativeApprovalClient previous = onMain(this::approvals);
        finishBackgroundActivity();
        scenario.close();
        scenario = ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(a -> activity = a);
        await(() -> ((BackgroundApprovalService.Client) field("approvalService").get(activity)).running());
        assertSame(previous, onMain(this::approvals));
        assertTrue(onMain(() -> approvals().verified(1) && field("currentWebView").get(activity) == null));
        onMain(() -> grant.pending.add("offline-1"));
        waitFor("inherited owner decision", () -> onMain(() -> grant.decisions.size() >= 2));
        assertDecisions(grant, "initial", "offline-1");
        assertEquals(1, (int) onMain(() -> grant.opens));

        loadOfflinePage();
        js("qa.reads = 0; qa.pending = true");
        level(AutoApproveHelper.LEVEL_MULTI_ACCOUNT);
        waitFor("inherited owner to stop", () -> !serviceRunning() && notification() == null);
        assertTrue(onMain(() -> !approvals().enabled(1) && grant.closes == 1));
        // Drive the real L2 callback manually; this fixture never uses a browser interval timer.
        String tick = "qa.intervals.forEach(id => id.run()); ";
        waitFor("restored L2 to read the stale row", () -> "true".equals(js(tick
                + "qa.reads > 0 && window.__museAutoApprove.isRunning()")));
        assertEquals("[]", js("qa.decisions"));
        js("qa.itemId = 'fresh-l2'; qa.pending = true");
        waitFor("fresh L2 decision", () -> "1".equals(js(tick + "qa.decisions.length")));
        assertEquals("[\"fresh-l2:allow_once\"]", js("qa.decisions"));
        assertDecisions(grant, "initial", "offline-1");
    }

    @Test public void mismatchedGrantKeepsTheAccountOnItsExistingPage() throws Exception {
        loadOfflinePage();
        grant = new OfflineGrant();
        grant.target = "other";
        level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        await(() -> ((BackgroundApprovalService.Client) field("approvalService").get(activity)).running());
        waitFor("page queue", () -> "\"fixture-1\"".equals(js(AutoApproveHelper.buildApprovalTargetScript())));
        String initialReads = js("qa.reads");
        checkNativeOption(true);
        waitFor("failed handoff to restore page", () -> "true".equals(js("qa.reads > " + initialReads
                + " && window.__museAutoApprove.isRunning()")));
        assertFalse(onMain(() -> approvals().owns(1)));
        AndroidTestSupport.backgroundTask(activity);
        await(() -> ((java.util.Map<?,?>) field("approvalHandoffs").get(activity)).isEmpty());
        onMain(() -> {
            field("currentWebView").set(activity, null);
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
            assertFalse(((java.util.Map<?,?>) field("approvalHandoffs").get(activity)).isEmpty());
            return null;
        });
        await(() -> ((java.util.Map<?,?>) field("approvalHandoffs").get(activity)).isEmpty());
        assertNotNull(onMain(page::getParent));
        assertEquals("true", js("window.__museAutoApprove.stats().nativeDriven"));
        js("qa.pending = true");
        waitFor("page fallback", () -> "1".equals(js("qa.decisions.length")));
        assertEquals(0, grant.opens);
        onMain(() -> {
            assertFalse(((java.util.Map<?,?>) field("approvalRetries").get(activity)).isEmpty());
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
            assertTrue(((java.util.Map<?,?>) field("approvalRetries").get(activity)).isEmpty());
            assertTrue(page.getParent() == null);
            return null;
        });
        waitFor("repeated trim to stop service", () -> !serviceRunning());
    }

    @Test @SuppressWarnings("unchecked")
    public void backgroundReloadKeepsServiceButCannotApproveUntilReadyOrExtendItsDeadline() throws Exception {
        loadOfflinePage();
        level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        await(() -> ((BackgroundApprovalService.Client) field("approvalService").get(activity)).running());
        AndroidTestSupport.backgroundTask(activity);
        Class<?>[] start = {long.class, WebView.class, String.class};
        long id = onMain(() -> ((AccountsStore) field("store").get(activity)).getCurrentId());
        onMain(() -> invoke(activity, "beginApprovalLoad", start, id, page, URL));
        js("qa.pending = true");
        SystemClock.sleep(5_500L); // At least one actual service tick with the only page loading.
        assertTrue(serviceRunning());
        assertEquals("[]", js("qa.decisions"));
        onMain(() -> {
            invoke(activity, "endApprovalLoad", new Class<?>[]{WebView.class}, page);
            ((SparseArray<Boolean>) field("webLoaded").get(activity)).put((int) id, true);
            return invoke(activity, "syncLoadedApprovals", new Class<?>[0]);
        });
        waitFor("background recovery", () -> "1".equals(js("qa.decisions.length")));
        onMain(() -> {
            invoke(activity, "beginApprovalLoad", start, id, page, URL);
            var reloads = (java.util.Map<WebView, Runnable>) field("approvalReloads").get(activity);
            Runnable deadline = reloads.get(page);
            assertNotNull(deadline);
            invoke(activity, "beginApprovalLoad", start, id, page, URL + "redirect");
            assertEquals(deadline, reloads.get(page));
            ((android.os.Handler) field("mainHandler").get(activity)).removeCallbacks(deadline);
            deadline.run();
            assertTrue(reloads.isEmpty());
            return null;
        });
        waitFor("stalled page to stop service", () -> !serviceRunning());
    }

    private void waitFor(String description, Callable<Boolean> condition) throws Exception {
        // Allow for Android's deferred foreground notification and more than one 5 s pulse.
        long deadline = SystemClock.uptimeMillis() + 20_000;
        do {
            if (condition.call()) return;
            SystemClock.sleep(150);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Timed out waiting for " + description);
    }

    @Test public void batteryGuideRequiresConfirmedL3AndOnlyOpensSettingsOnTap() throws Exception {
        assumeTrue("Avoid a system permission prompt", MuseNotificationManager.hasPostPermission(context));
        String hint = activity.getString(MainActivity.approvalBatteryHintRes(Build.MANUFACTURER, Build.BRAND));
        ArrayList<Intent> launches = new ArrayList<>();
        // Block every launch, including an incorrect settings action, on the test device.
        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                launches.add(new Intent(intent));
                return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null);
            }
        };
        runner.addMonitor(monitor);
        try {
            Dialog settings = openGlobalSettings();
            View guide = onMain(() -> settings.findViewById(R.id.gsApprovalBatteryGuide));
            for (int button : new int[]{android.R.id.button2, android.R.id.button1}) {
                scenario.onActivity(a -> settings.findViewById(R.id.gsRbL3).performClick());
                View confirmation = dialogWith(hint);
                scenario.onActivity(a -> {
                    assertEquals(View.GONE, guide.getVisibility());
                    assertEquals(AutoApproveHelper.LEVEL_OFF, new AccountsStore(a).getAutoApproveLevel());
                    click(confirmation, button);
                });
                await(() -> !confirmation.isAttachedToWindow());
                if (button == android.R.id.button2) {
                    await(() -> settings.<RadioButton>findViewById(R.id.gsRbL0).isChecked());
                    assertEquals(View.GONE, (int) onMain(guide::getVisibility));
                }
            }
            await(() -> {
                View action = guide.findViewById(R.id.gsBtnApprovalBattery);
                Rect visible = new Rect();
                return action.getGlobalVisibleRect(visible) && visible.height() == action.getHeight()
                        && visible.width() == action.getWidth();
            });
            scenario.onActivity(a -> {
                assertEquals(hint, guide.<TextView>findViewById(R.id.gsApprovalBatteryHint).getText().toString());
                assertTrue(launches.isEmpty());
                click(guide, R.id.gsBtnApprovalBattery);
                assertEquals(1, launches.size());
                assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, launches.get(0).getAction());
                assertEquals("package:" + a.getPackageName(), launches.get(0).getDataString());
                assertEquals(AutoApproveHelper.LEVEL_FULL_BACKGROUND, new AccountsStore(a).getAutoApproveLevel());
                settings.dismiss();
            });
            Dialog reopened = openGlobalSettings();
            scenario.onActivity(a -> {
                View restored = reopened.findViewById(R.id.gsApprovalBatteryGuide);
                assertEquals(View.VISIBLE, restored.getVisibility());
                reopened.findViewById(R.id.gsRbL2).performClick();
                assertEquals(View.GONE, restored.getVisibility());
                reopened.findViewById(R.id.gsRbL3).performClick();
            });
            View cancel = dialogWith(hint);
            scenario.onActivity(a -> click(cancel, android.R.id.button2));
            await(() -> reopened.<RadioButton>findViewById(R.id.gsRbL2).isChecked());
            scenario.onActivity(a -> {
                assertEquals(1, launches.size());
                assertEquals(View.GONE, reopened.findViewById(R.id.gsApprovalBatteryGuide).getVisibility());
                assertEquals(AutoApproveHelper.LEVEL_MULTI_ACCOUNT, new AccountsStore(a).getAutoApproveLevel());
            });
        } finally {
            runner.removeMonitor(monitor);
            onMain(() -> {
                Dialog dialog = (Dialog) field("globalSettingsDialog").get(activity);
                if (dialog != null) dialog.dismiss();
                return null;
            });
        }
    }

    @Test public void noServiceWithoutAPageOrBelowL3() throws Exception {
        level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        runner.waitForIdleSync();
        assertFalse(serviceRunning());
        level(AutoApproveHelper.LEVEL_OFF);
        loadOfflinePage();
        level(AutoApproveHelper.LEVEL_MULTI_ACCOUNT);
        assertEquals("true", js("window.__museAutoApprove.isRunning()"));
        assertFalse(serviceRunning());
    }

    @Test public void pulseProcessesNewBackgroundRequestAndNotificationStopsL3() throws Exception {
        assumeTrue("Notification permission required", MuseNotificationManager.areSystemNotificationsEnabled(context));
        loadOfflinePage();
        level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        waitFor("L3 notification", () -> notification() != null);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            long original = notification().when;
            deliverNotificationGrant();
            waitFor("notification refreshed after grant", () -> {
                Notification updated = notification();
                return updated != null && updated.when != original;
            });
        }
        Notification foreground = notification();
        assertTrue((foreground.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0);
        assertNotNull(foreground.actions);
        assertTrue(foreground.actions.length > 0);
        assertFalse(onMain(() -> new AccountsStore(activity).isSystemNotificationsEnabled()));
        assertEquals("true", js("qa.reads > 0 && qa.decisions.length === 0"));

        AndroidTestSupport.backgroundTask(activity);
        assertEquals("true", js("window.__museAutoApprove.stats().nativeDriven && qa.intervals.size === 0"));
        // Change only the fake queue, not the DOM. A native pulse must discover this request.
        assertEquals("true", js("qa.pending = true"));
        waitFor("background decision", () -> "true".equals(js("qa.decisions.length > 0")));
        assertEquals("[\"offline-1:allow_once\"]", js("qa.decisions"));

        foreground.actions[0].actionIntent.send();
        waitFor("service and notification to stop", () -> !serviceRunning() && notification() == null);
        await(() -> field("autoApproveLevel").getInt(activity) == AutoApproveHelper.LEVEL_OFF);
        assertEquals(AutoApproveHelper.LEVEL_OFF, (int) onMain(() -> new AccountsStore(activity).getAutoApproveLevel()));
        assertEquals("false", js("window.__museAutoApprove.isRunning()"));
    }

    @Test public void downgradeStopsServiceAndStaleStopCannotRestartIt() throws Exception {
        assumeTrue("Notification permission required", MuseNotificationManager.areSystemNotificationsEnabled(context));
        loadOfflinePage();
        level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        waitFor("L3 notification", () -> notification() != null);
        Notification previous = notification();
        level(AutoApproveHelper.LEVEL_MULTI_ACCOUNT);
        waitFor("L2 to stop service", () -> !serviceRunning() && notification() == null);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            deliverNotificationGrant();
            runner.waitForIdleSync();
            assertFalse(serviceRunning());
            assertTrue(notification() == null);
        }
        previous.actions[0].actionIntent.send();
        runner.waitForIdleSync();
        waitFor("stale stop to be discarded", () -> !serviceRunning() && notification() == null);
        assertEquals(AutoApproveHelper.LEVEL_MULTI_ACCOUNT, (int) onMain(() -> field("autoApproveLevel").getInt(activity)));
    }

    @Test public void memoryPressureReleasesOnlyHiddenPageAndLastPageClosesService() throws Exception {
        loadOfflinePage();
        WebView hidden = page;
        loadOfflinePage(2, null);
        level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        waitFor("L3 service", this::serviceRunning);
        AndroidTestSupport.backgroundTask(activity);
        onMain(() -> {
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN);
            assertFalse(field("delayedEvictPending").getBoolean(activity));
            assertNotNull(hidden.getParent());
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
            assertTrue(hidden.getParent() == null);
            assertNotNull(page.getParent());
            return null;
        });
        assertTrue(serviceRunning());
        assertEquals("true", js("window.__museAutoApprove.stats().nativeDriven"));
        onMain(() -> {
            AccountsStore store = (AccountsStore) field("store").get(activity);
            LruAccountRegistry<?> registry = (LruAccountRegistry<?>) field("webViews").get(activity);
            assertEquals(page, registry.remove(store.getCurrentId()));
            field("currentWebView").set(activity, null);
            return invoke(activity, "destroyWebView", new Class<?>[]{WebView.class}, page);
        });
        waitFor("last page to stop service", () -> !serviceRunning() && notification() == null);
    }

    @Test public void networkRecoveryPulsesAnExistingBackgroundPage() throws Exception {
        loadOfflinePage();
        level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        await(() -> ((BackgroundApprovalService.Client) field("approvalService").get(activity)).running());
        AndroidTestSupport.backgroundTask(activity);
        js("qa.transport.isReady=false; qa.online=0; qa.pending=true; "
                + "window.addEventListener('online', () => { qa.online++; qa.transport.isReady=true; });");
        onMain(() -> invoke(activity, "onNetworkChanged", new Class<?>[]{String.class}, "lost"));
        assertEquals("0", js("qa.online"));
        onMain(() -> invoke(activity, "onNetworkChanged", new Class<?>[]{String.class}, "available"));
        waitFor("online recovery", () -> "true".equals(js("qa.online > 0 && qa.decisions.length > 0")));
        assertEquals("[\"offline-1:allow_once\"]", js("qa.decisions"));
    }

    /** Opt in on an unlocked, dedicated QA device with -e screenOffSeconds 210 (or longer). */
    @Test public void twoAccountsReceiveNewRequestsAfterScreenOffEvictionThreshold() throws Exception {
        String seconds = InstrumentationRegistry.getArguments().getString("screenOffSeconds");
        assumeTrue("Explicit screen-off run only", seconds != null);
        assertEquals("com.seekstars.muselauncher.qa", context.getPackageName());
        long duration = Long.parseLong(seconds) * 1_000L;
        assertTrue("Allow 30s beyond eviction", duration >= ResourcePolicy.BACKGROUND_EVICT_DELAY_MS + 30_000L);
        PowerManager power = context.getSystemService(PowerManager.class);
        UiDevice device = UiDevice.getInstance(runner);
        assertTrue("Start with the screen on", power.isInteractive());
        ScreenQueue hiddenQueue = new ScreenQueue(power);
        ScreenQueue activeQueue = new ScreenQueue(power);
        loadOfflinePage(1, hiddenQueue);
        WebView hidden = page;
        loadOfflinePage(2, activeQueue);
        level(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        waitFor("L3 notification", () -> notification() != null);
        assertEquals(View.INVISIBLE, (int) onMain(hidden::getVisibility));
        AndroidTestSupport.backgroundTask(activity);
        assertTrue(onMain(() -> field("inBackground").getBoolean(activity)));
        CountDownLatch screenOn = new CountDownLatch(1);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent intent) { screenOn.countDown(); }
        };
        context.registerReceiver(receiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
        try {
            device.sleep();
            waitFor("screen off", () -> !power.isInteractive());
            long start = SystemClock.elapsedRealtime();
            long startUptime = SystemClock.uptimeMillis();
            long deadline = start + duration;
            // Issue both requests near the end, not just after the screen turns off.
            hiddenQueue.due = activeQueue.due = deadline - 20_000L;
            assertFalse("unexpected wake", screenOn.await(duration, TimeUnit.MILLISECONDS));
            assertFalse(power.isInteractive());
            hiddenQueue.verify(1, deadline);
            activeQueue.verify(2, deadline);
            assertTrue(serviceRunning());
            assertTrue(onMain(() -> field("inBackground").getBoolean(activity) && hidden.getParent() != null
                    && page.getParent() != null && !field("delayedEvictPending").getBoolean(activity)));
            Bundle result = new Bundle();
            result.putString("museScreenOff", "PASS elapsedMs=" + (SystemClock.elapsedRealtime() - start)
                    + " uptimeMs=" + (SystemClock.uptimeMillis() - startUptime) + " dueMs=" + (hiddenQueue.due - start)
                    + " hiddenMs=" + (hiddenQueue.received - start) + " currentMs=" + (activeQueue.received - start));
            runner.sendStatus(2, result);
        } finally {
            context.unregisterReceiver(receiver);
            device.wakeUp();
        }
    }
}
