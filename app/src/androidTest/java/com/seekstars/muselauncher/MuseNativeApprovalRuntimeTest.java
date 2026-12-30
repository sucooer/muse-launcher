package com.seekstars.muselauncher;

import static com.seekstars.muselauncher.AndroidTestSupport.await;
import static com.seekstars.muselauncher.AndroidTestSupport.invoke;
import static com.seekstars.muselauncher.AndroidTestSupport.onMain;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.MonitoringInstrumentation;
import androidx.test.runner.intercepting.InterceptingActivityFactory;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.tls.HandshakeCertificates;
import okhttp3.tls.HeldCertificate;
import okio.ByteString;

/**
 * Android runtime verification of real Muse native protocol (Profile CookieManager ->
 * HTTPS bootstrap -> WSS Noise_XX_25519_AESGCM_SHA256 -> Sentinel protobuf RPC ->
 * WebView eviction / Activity destruction / headless multi-account / per-account proxy).
 */
@RunWith(AndroidJUnit4.class)
public class MuseNativeApprovalRuntimeTest {
    private static final String URL = "https://muse.ai/";
    private static final String VM_1 = "11111111-2222-3333-4444-aaaaaaaaaaaa";
    private static final String VM_2 = "11111111-2222-3333-4444-bbbbbbbbbbbb";
    private static final String PAGE_TEMPLATE = """
            <title>ready</title><main></main><script>
            window.qa = { pending: false, reads: 0, decisions: [] };
            qa.transport = {
              targetKey: __TARGET_JSON__, gatewayUrl: __ORIGIN_JSON__, isReady: true,
              async sendRequest(method, params, opts) {
                if (opts.expectedTargetKey !== qa.transport.targetKey) throw Error('wrong target');
                if (method === 'egress.approvals') {
                  qa.reads++;
                  return { pending_approvals: qa.pending ? [{ approval_id: 'web-item',
                    approval_type: 'site_access', status: 'pending', decision_options: ['allow_once'] }] : [] };
                }
                qa.decisions.push(params.approval_id + ':' + params.decision);
                qa.pending = false;
                return { ok: true };
              }
            };
            document.querySelector('main').__reactFiber$muse = { memoizedProps: { value: qa.transport } };
            </script>
            """;

    private final Context context = AndroidTestSupport.targetContext();
    private final MonitoringInstrumentation runner = (MonitoringInstrumentation)
            InstrumentationRegistry.getInstrumentation();
    private final String prefsName = "muse_native_test_" + UUID.randomUUID();
    @Rule public final TemporaryFolder files = new TemporaryFolder(context.getCacheDir());

    private MockWebServer server;
    private OkHttpClient tlsTemplate;
    private String baseOrigin;
    private String noiseWsUrl;
    private ActivityScenario<MainActivity> scenario;
    private MainActivity activity;

    private final Map<String, JSONObject> approvalsByVm = new ConcurrentHashMap<>();
    private final Map<String, List<JSONObject>> decisionsByVm = new ConcurrentHashMap<>();
    private final AtomicInteger wsOpens = new AtomicInteger();

    @Before
    public void setUp() throws Exception {
        assumeTrue("Only run on an empty test profile", "[]".equals(context
                .getSharedPreferences("accounts", Context.MODE_PRIVATE).getString("list", "[]")));
        HeldCertificate cert = new HeldCertificate.Builder()
                .addSubjectAlternativeName("localhost")
                .addSubjectAlternativeName("127.0.0.1")
                .build();
        HandshakeCertificates serverCerts = new HandshakeCertificates.Builder().heldCertificate(cert).build();
        HandshakeCertificates clientTrust = new HandshakeCertificates.Builder()
                .addTrustedCertificate(cert.certificate()).build();
        InetAddress loopback = InetAddress.getByAddress("localhost", new byte[]{127, 0, 0, 1});

        server = new MockWebServer();
        server.useHttps(serverCerts.sslSocketFactory(), false);
        server.setDispatcher(new LoopbackMuseDispatcher());
        server.start(loopback, 0);

        baseOrigin = "https://localhost:" + server.getPort();
        noiseWsUrl = "wss://localhost:" + server.getPort() + "/v1/noise";
        tlsTemplate = new OkHttpClient.Builder()
                .dns(host -> {
                    if ("localhost".equals(host) || "127.0.0.1".equals(host)) return List.of(loopback);
                    throw new UnknownHostException(host);
                })
                .sslSocketFactory(clientTrust.sslSocketFactory(), clientTrust.trustManager())
                .build();

        clearProfileCookies(1L);
        clearProfileCookies(2L);

        SharedPreferences isolated = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        runner.interceptActivityUsing(new InterceptingActivityFactory() {
            @Override public boolean shouldIntercept(ClassLoader loader, String name, Intent intent) {
                return MainActivity.class.getName().equals(name);
            }
            @Override public Activity create(ClassLoader loader, String name, Intent intent) {
                return new MainActivity() {
                    @Override MuseGatewayClient createMuseGatewayClient() {
                        return new MuseGatewayClient(baseOrigin, noiseWsUrl, "localhost", tlsTemplate,
                                SystemClock::elapsedRealtime, System::currentTimeMillis,
                                new android.os.Handler(android.os.Looper.getMainLooper())::post);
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
    }

    @After
    public void tearDown() throws Exception {
        try {
            MainActivity live = activity != null && !onMain(activity::isDestroyed) ? activity : null;
            AndroidTestSupport.closeScenario(scenario, live);
        } finally {
            try {
                if (scenario != null) {
                    context.stopService(new Intent(context, BackgroundApprovalService.class));
                    waitFor("service shutdown", () -> !serviceRunning());
                }
            } finally {
                clearProfileCookies(1L);
                clearProfileCookies(2L);
                runner.useDefaultInterceptingActivityFactory();
                context.deleteSharedPreferences(prefsName);
                if (tlsTemplate != null) {
                    tlsTemplate.dispatcher().cancelAll();
                    tlsTemplate.connectionPool().evictAll();
                    tlsTemplate.dispatcher().executorService().shutdownNow();
                }
                if (server != null) server.shutdown();
            }
        }
    }

    private void setProfileCookie(long accountId, String value) throws Exception {
        onMain(() -> {
            CookieManager cm = cookieManagerFor(accountId);
            cm.setAcceptCookie(true);
            cm.setCookie(URL, value + "; Domain=muse.ai; Path=/; Secure");
            cm.flush();
            return null;
        });
    }

    private void clearProfileCookies(long accountId) {
        try {
            onMain(() -> {
                CookieManager cm = cookieManagerFor(accountId);
                cm.removeAllCookies(null);
                cm.flush();
                return null;
            });
        } catch (Exception ignored) {}
    }

    private CookieManager cookieManagerFor(long accountId) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            Profile p = ProfileStore.getInstance().getOrCreateProfile("acct_" + accountId);
            return p.getCookieManager();
        }
        return CookieManager.getInstance();
    }

    private Field field(String name) throws NoSuchFieldException {
        Field f = MainActivity.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private NativeApprovalClient approvals() throws ReflectiveOperationException {
        return (NativeApprovalClient) field("nativeApprovals").get(activity);
    }

    private void setLevel(int level) throws Exception {
        onMain(() -> invoke(activity, "setAutoApproveLevel", new Class<?>[]{int.class}, level));
    }

    @SuppressWarnings("unchecked")
    private WebView loadMusePage(long id, String vmId) throws Exception {
        String targetKey = new JSONArray().put(baseOrigin).put(vmId).toString();
        String html = PAGE_TEMPLATE
                .replace("__TARGET_JSON__", JSONObject.quote(targetKey))
                .replace("__ORIGIN_JSON__", JSONObject.quote(baseOrigin));
        WebView view = onMain(() -> {
            AccountsStore store = (AccountsStore) field("store").get(activity);
            Account account = store.findById(id);
            if (account == null) account = store.addDefault();
            store.setCurrent(account.id);
            WebView wv = new WebView(activity);
            wv.getSettings().setBlockNetworkLoads(true);
            wv.getSettings().setJavaScriptEnabled(true);
            ((ViewGroup) activity.findViewById(R.id.webContainer)).addView(wv);
            ((LruAccountRegistry<WebView>) field("webViews").get(activity)).put(account.id, wv);
            field("currentWebView").set(activity, wv);
            wv.loadDataWithBaseURL(URL, html, "text/html", "UTF-8", URL);
            return wv;
        });
        waitFor("WebView ready", () -> onMain(() ->
                URL.equals(view.getUrl()) && view.getProgress() == 100 && "ready".equals(view.getTitle())));
        onMain(() -> {
            ((SparseArray<Boolean>) field("webLoaded").get(activity)).put((int) id, true);
            return null;
        });
        return view;
    }

    private String evalJs(WebView view, String script) throws Exception {
        AtomicReference<String> ref = new AtomicReference<>();
        onMain(() -> { view.evaluateJavascript(script, ref::set); return null; });
        await(() -> ref.get() != null);
        return ref.get();
    }

    @SuppressWarnings("deprecation")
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

    private void waitFor(String desc, Callable<Boolean> cond) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 20_000L;
        do {
            if (cond.call()) return;
            SystemClock.sleep(150L);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Timed out waiting for " + desc);
    }

    @Test
    public void realMuseNoiseSurvivesWebViewEvictionAndActivityDestroy() throws Exception {
        assumeTrue("Notification permission required", MuseNotificationManager.areSystemNotificationsEnabled(context));
        setProfileCookie(1L, "hatch_sess=android-sess-1");
        approvalsByVm.put(VM_1, new JSONObject("""
                {"pending_approvals":[{
                  "approval_id":"before-destroy",
                  "status":"pending",
                  "message_revision":2,
                  "host":"example.org",
                  "decision_options":[{"kind":"allow_once"},{"kind":"deny"}]
                }],"recent_approvals":[]}
                """));

        WebView page = loadMusePage(1L, VM_1);
        setLevel(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        waitFor("native Noise owner verified and initial item decided", () -> onMain(() ->
                approvals().owns(1L) && approvals().verified(1L)
                        && decisionsByVm.getOrDefault(VM_1, List.of()).size() == 1));

        assertEquals("false", evalJs(page, "window.__museAutoApprove.isRunning()"));
        assertEquals("[]", evalJs(page, "qa.decisions"));
        JSONObject first = decisionsByVm.get(VM_1).get(0);
        assertEquals("before-destroy", first.getString("approval_id"));
        assertEquals("allow_once", first.getString("decision"));
        assertEquals(2, first.getInt("expected_message_revision"));

        // Now destroy the WebView and finish the Activity completely!
        AndroidTestSupport.backgroundTask(activity);
        runner.runOnMainSync(activity::finish);
        await(activity::isDestroyed);
        assertNull(onMain(page::getParent));
        assertTrue(serviceRunning());

        // Inject a brand-new Sentinel approval AFTER all WebViews and MainActivity are gone.
        approvalsByVm.put(VM_1, new JSONObject("""
                {"pending_approvals":[{
                  "approval_id":"after-activity-destroyed",
                  "status":"pending",
                  "message_revision":5,
                  "host":"docs.android.com",
                  "decision_options":[{"kind":"allow_once","label_text":"Allow once"},{"kind":"deny"}]
                }],"recent_approvals":[]}
                """));

        waitFor("service-only Noise approval after Activity destroyed", () ->
                decisionsByVm.getOrDefault(VM_1, List.of()).size() >= 2);
        JSONObject second = decisionsByVm.get(VM_1).get(1);
        assertEquals("after-activity-destroyed", second.getString("approval_id"));
        assertEquals("allow_once", second.getString("decision"));
        assertEquals(5, second.getInt("expected_message_revision"));
        assertEquals("Reused persistent Noise WS across Activity destruction", 1, wsOpens.get());

        // Stop cleanly from the ongoing foreground service notification.
        waitFor("service notification", () -> notification() != null);
        notification().actions[0].actionIntent.send();
        waitFor("service stopped", () -> !serviceRunning() && notification() == null);
    }

    @Test
    public void headlessColdAndProxiedAccountsPollConcurrentlyWithZeroWebViews() throws Exception {
        assumeTrue("Multi-profile required for dual-account cookie isolation",
                WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE));
        AtomicInteger proxyConnects = new AtomicInteger();
        AtomicBoolean proxyRunning = new AtomicBoolean(true);
        String expectedAuth = "Basic " + Base64.getEncoder()
                .encodeToString("muse:pass123".getBytes(StandardCharsets.UTF_8));

        InetAddress ipv4Loopback = InetAddress.getByAddress("localhost", new byte[]{127, 0, 0, 1});
        try (ServerSocket proxyServer = new ServerSocket(0, 16, ipv4Loopback)) {
            Thread accept = new Thread(() -> {
                while (proxyRunning.get()) {
                    try {
                        Socket s = proxyServer.accept();
                        Thread t = new Thread(() -> handleConnectProxy(s, expectedAuth, proxyConnects));
                        t.setDaemon(true);
                        t.start();
                    } catch (IOException ignored) {
                        break;
                    }
                }
            }, "AndroidTestAuthProxy");
            accept.setDaemon(true);
            accept.start();

            setProfileCookie(1L, "hatch_sess=android-sess-1");
            setProfileCookie(2L, "hatch_sess=android-sess-2");

            JSONObject sharedPending = new JSONObject("""
                    {"pending_approvals":[{
                      "approval_id":"headless-shared-id",
                      "status":"pending",
                      "host":"news.example.org",
                      "decision_options":["allow_once","deny"]
                    }],"recent_approvals":[]}
                    """);
            approvalsByVm.put(VM_1, sharedPending);
            approvalsByVm.put(VM_2, sharedPending);

            onMain(() -> {
                AccountsStore store = (AccountsStore) field("store").get(activity);
                Account a1 = store.addDefault();
                Account a2 = store.addDefault();
                a2.proxy = "http://muse:pass123@127.0.0.1:" + proxyServer.getLocalPort();
                store.save();
                return null;
            });

            // Enable L3 with ZERO WebViews ever created!
            setLevel(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
            try {
                waitFor("both headless accounts approved via Noise (account 2 over authenticated proxy)", () ->
                        decisionsByVm.getOrDefault(VM_1, List.of()).size() == 1
                                && decisionsByVm.getOrDefault(VM_2, List.of()).size() == 1);
            } catch (AssertionError failure) {
                String diag = onMain(() -> {
                    ApprovalSession s = (ApprovalSession) field("approvalSession").get(activity);
                    MuseNativeApprovalProvider p = s.museProvider;
                    return "vm1=" + decisionsByVm.getOrDefault(VM_1, List.of()).size()
                            + " vm2=" + decisionsByVm.getOrDefault(VM_2, List.of()).size()
                            + " proxyConnects=" + proxyConnects.get()
                            + " svc=" + serviceRunning()
                            + " wsOpens=" + wsOpens.get()
                            + " elig1=" + (p != null && p.isEligibleForMuseNative(1L))
                            + " elig2=" + (p != null && p.isEligibleForMuseNative(2L))
                            + " offer1=" + (p != null && p.offer(1L) != null)
                            + " offer2=" + (p != null && p.offer(2L) != null)
                            + " boot1=" + (p != null && p.isBootstrapping(1L))
                            + " boot2=" + (p != null && p.isBootstrapping(2L))
                            + " owns1=" + approvals().owns(1L)
                            + " owns2=" + approvals().owns(2L)
                            + " auth1=" + (p != null && p.isAuthExpired(1L))
                            + " auth2=" + (p != null && p.isAuthExpired(2L))
                            + " cvm1=" + (p != null && p.isCvmUnsupported(1L))
                            + " cvm2=" + (p != null && p.isCvmUnsupported(2L))
                            + " err2=" + (p != null ? p.lastBootstrapError(2L) : "null");
                });
                throw new AssertionError(failure.getMessage() + " [" + diag + "]", failure);
            }

            assertEquals(0, (int) onMain(() -> ((LruAccountRegistry<?>) field("webViews").get(activity)).size()));
            assertTrue("Account 2 must route strictly through authenticated proxy relay", proxyConnects.get() >= 2);
            assertTrue(serviceRunning());

            setLevel(AutoApproveHelper.LEVEL_OFF);
            waitFor("service stop", () -> !serviceRunning());
        } finally {
            proxyRunning.set(false);
        }
    }

    @Test
    public void userCanOptOutToWebModeAndReEnableNativeMuseProtocol() throws Exception {
        setProfileCookie(1L, "hatch_sess=android-sess-1");
        approvalsByVm.put(VM_1, new JSONObject("{\"pending_approvals\":[],\"recent_approvals\":[]}"));
        WebView page = loadMusePage(1L, VM_1);
        setLevel(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        waitFor("native Muse mode active", () -> onMain(() -> approvals().owns(1L) && approvals().verified(1L)));

        Dialog settings = onMain(() -> {
            invoke(activity, "showGlobalSettingsDialog", new Class<?>[0]);
            Dialog dialog = (Dialog) field("globalSettingsDialog").get(activity);
            if (dialog != null) {
                View row = dialog.findViewById(R.id.gsRowAutoApprove);
                if (row != null) row.performClick();
            }
            return dialog;
        });
        try {
            onMain(() -> {
                CheckBox toggle = settings.findViewById(R.id.gsNativeApproval);
                TextView status = settings.findViewById(R.id.gsApprovalStatus);
                assertEquals(View.VISIBLE, toggle.getVisibility());
                assertTrue(toggle.isChecked());
                assertTrue(status.getText().toString().contains(activity.getString(R.string.approval_status_native)));
                // Opt out -> switches to web compatibility mode.
                toggle.performClick();
                assertFalse(toggle.isChecked());
                return null;
            });
            waitFor("web compatibility mode active", () -> "true".equals(evalJs(page, "window.__museAutoApprove.isRunning()")));
            evalJs(page, "qa.pending = true");
            waitFor("web decision while opted out", () -> "[\"web-item:allow_once\"]".equals(evalJs(page, "qa.decisions")));

            // Re-enable native mode -> hands back off cleanly.
            onMain(() -> {
                CheckBox toggle = settings.findViewById(R.id.gsNativeApproval);
                toggle.performClick();
                return null;
            });
            waitFor("re-enabled native mode", () -> onMain(() -> approvals().owns(1L) && approvals().verified(1L)));
            assertEquals("false", evalJs(page, "window.__museAutoApprove.isRunning()"));
        } finally {
            onMain(() -> { settings.dismiss(); return null; });
        }
        setLevel(AutoApproveHelper.LEVEL_OFF);
        waitFor("service stop", () -> !serviceRunning());
    }

    private final class LoopbackMuseDispatcher extends Dispatcher {
        @Override
        public MockResponse dispatch(RecordedRequest req) {
            String path = req.getPath() == null ? "" : req.getPath();
            String cookie = req.getHeader("Cookie");

            if (path.startsWith("/v1/noise")) {
                String vmId = queryParam(path, "vm_id");
                String tok = queryParam(path, "auth_token");
                if (vmId == null || tok == null || !tok.startsWith("gw-tok-")) {
                    return new MockResponse().setResponseCode(401);
                }
                return new MockResponse().withWebSocketUpgrade(new LoopbackNoiseResponder(vmId));
            }

            String vm = null;
            if (cookie != null && cookie.contains("android-sess-1")) vm = VM_1;
            else if (cookie != null && cookie.contains("android-sess-2")) vm = VM_2;
            if (vm == null) return json(401, "{\"error\":\"unauthorized\"}");

            if ("/api/hatch/lease-vm".equals(path)) {
                return json(200, "{\"status\":\"assigned\",\"vmId\":\"" + vm
                        + "\",\"vmName\":\"" + vm + "\",\"gatewayUrl\":\"" + baseOrigin + "\"}");
            }
            if ("/api/auth/check".equals(path)) {
                return json(200, "{\"ok\":true,\"access_token\":\"acc-" + vm + "\"}");
            }
            if ("/api/hatch/token".equals(path)) {
                return json(200, "{\"token\":\"gw-tok-" + vm + "\"}");
            }
            if ("/api/hatch/noise-notary-token".equals(path)) {
                return json(200, "{}");
            }
            return json(404, "{}");
        }
    }

    private static MockResponse json(int code, String body) {
        return new MockResponse().setResponseCode(code)
                .setHeader("Content-Type", "application/json").setBody(body);
    }

    private static String queryParam(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return null;
        for (String pair : path.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) return pair.substring(eq + 1);
        }
        return null;
    }

    private final class LoopbackNoiseResponder extends WebSocketListener {
        private final String vmId;
        private final MuseNoiseProtobuf.Reassembler reassembler = new MuseNoiseProtobuf.Reassembler();
        private NoiseXXCrypto.Handshake handshake;
        private NoiseXXCrypto.Transport transport;

        LoopbackNoiseResponder(String vmId) { this.vmId = vmId; }

        @Override public void onOpen(WebSocket ws, Response response) {
            wsOpens.incrementAndGet();
            try {
                handshake = NoiseXXCrypto.Handshake.responder(new byte[0], NoiseXXCrypto.generateKeyPair(), null);
            } catch (GeneralSecurityException e) {
                ws.close(1011, "init");
            }
        }

        @Override public void onMessage(WebSocket ws, ByteString bytes) {
            byte[] data = bytes.toByteArray();
            try {
                if (transport == null) {
                    handshake.readMessage(data);
                    if (!handshake.isFinished()) {
                        ws.send(ByteString.of(handshake.writeMessage(new byte[0])));
                    } else {
                        transport = handshake.split();
                        handshake = null;
                    }
                    return;
                }
                byte[] rawReq = reassembler.acceptTransportFrame(transport.decrypt(data));
                if (rawReq == null) return;
                MuseNoiseProtobuf.DecodedRequest req = MuseNoiseProtobuf.decodeServiceRequest(rawReq);
                int status = 200;
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                if (req.service == MuseNoiseProtobuf.SERVICE_SENTINEL && "GET".equals(req.verb)
                        && "/approvals".equals(req.path)) {
                    JSONObject resp = approvalsByVm.getOrDefault(
                            vmId, new JSONObject("{\"pending_approvals\":[],\"recent_approvals\":[]}"));
                    body = resp.toString().getBytes(StandardCharsets.UTF_8);
                } else if (req.service == MuseNoiseProtobuf.SERVICE_SENTINEL && "POST".equals(req.verb)
                        && req.path.endsWith("/decide")) {
                    JSONObject decided = new JSONObject(new String(req.body, StandardCharsets.UTF_8));
                    decisionsByVm.computeIfAbsent(vmId, k -> new CopyOnWriteArrayList<>()).add(decided);
                    approvalsByVm.put(vmId, new JSONObject("{\"pending_approvals\":[],\"recent_approvals\":[]}"));
                } else {
                    status = 404;
                }
                for (byte[] frame : MuseNoiseProtobuf.encodeResponseFrames(
                        req.streamId, status, Map.of("content-type", "application/json"),
                        body, true, MuseNoiseProtobuf.MAX_NOISE_CHUNK)) {
                    ws.send(ByteString.of(transport.encrypt(frame)));
                }
            } catch (Exception e) {
                ws.close(1011, "err");
            }
        }
    }

    private static void handleConnectProxy(Socket client, String expectedAuth, AtomicInteger connects) {
        Socket upstream = null;
        try {
            BufferedInputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = client.getOutputStream();
            ByteArrayOutputStream hdr = new ByteArrayOutputStream();
            int state = 0, b;
            while ((b = in.read()) != -1) {
                hdr.write(b);
                if (state == 0 && b == '\r') state = 1;
                else if (state == 1 && b == '\n') state = 2;
                else if (state == 2 && b == '\r') state = 3;
                else if (state == 3 && b == '\n') break;
                else state = (b == '\r') ? 1 : 0;
            }
            String[] lines = hdr.toString(StandardCharsets.ISO_8859_1).split("\r\n");
            if (lines.length == 0 || !lines[0].startsWith("CONNECT ")) return;
            boolean authed = false;
            for (String line : lines) {
                if (line.equalsIgnoreCase("Proxy-Authorization: " + expectedAuth)) authed = true;
            }
            if (!authed) {
                out.write("HTTP/1.1 407 Proxy Auth Required\r\nProxy-Authenticate: Basic realm=\"test\"\r\n\r\n"
                        .getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                return;
            }
            String target = lines[0].split(" ")[1];
            int colon = target.lastIndexOf(':');
            String host = target.substring(0, colon);
            InetAddress dest = ("localhost".equals(host) || "127.0.0.1".equals(host))
                    ? InetAddress.getByAddress("localhost", new byte[]{127, 0, 0, 1})
                    : InetAddress.getByName(host);
            upstream = new Socket();
            upstream.connect(new InetSocketAddress(dest, Integer.parseInt(target.substring(colon + 1))), 5_000);
            connects.incrementAndGet();
            out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            final Socket up = upstream;
            Thread pump = new Thread(() -> copyQuietly(in, up));
            pump.setDaemon(true);
            pump.start();
            copyQuietly(up.getInputStream(), client);
        } catch (IOException ignored) {
        } finally {
            try { if (upstream != null) upstream.close(); } catch (IOException ignored) {}
            try { client.close(); } catch (IOException ignored) {}
        }
    }

    private static void copyQuietly(InputStream in, Socket dst) {
        try {
            OutputStream out = dst.getOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
        } finally {
            try { dst.shutdownOutput(); } catch (IOException ignored) {}
        }
    }
}
