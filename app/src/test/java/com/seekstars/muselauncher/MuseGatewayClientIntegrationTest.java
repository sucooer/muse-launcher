package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * End-to-end loopback HTTPS + WSS + Noise_XX_25519_AESGCM_SHA256 + Protobuf integration tests
 * for real Muse native approval protocol, including sleeping-VM wake, Sentinel edge cases, CVM
 * detection, auth expiry, multi-chunk responses, multi-account isolation, and authenticated proxy routing.
 */
public class MuseGatewayClientIntegrationTest {
    private static final String VM_A = "11111111-2222-3333-4444-aaaaaaaaaaaa";
    private static final String VM_B = "11111111-2222-3333-4444-bbbbbbbbbbbb";
    private static final String COOKIE_A = "datr=xyz; hatch_sess=sess-token-A";
    private static final String COOKIE_B = "hatch_sess=sess-token-B";

    private MockWebServer server;
    private OkHttpClient httpTemplate;
    private MuseGatewayClient gatewayClient;
    private String baseOrigin;
    private String noiseWsUrl;
    private final BlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<>();
    private final Thread mainThread = Thread.currentThread();
    private final Consumer<Runnable> post = task -> {
        if (Thread.currentThread() == mainThread) task.run();
        else callbacks.add(task);
    };
    private long monotonicNow = 10_000L;
    private long wallNow = 1_750_000_000_000L;

    private final AtomicInteger wsOpens = new AtomicInteger();
    private final AtomicInteger wakeCalls = new AtomicInteger();
    private final AtomicInteger sentinelReads = new AtomicInteger();
    private final AtomicInteger daemonChecks = new AtomicInteger();
    private final List<JSONObject> decidedPayloads = new CopyOnWriteArrayList<>();
    private final Map<String, List<JSONObject>> decisionsByVm = new ConcurrentHashMap<>();

    private volatile int leaseWakingRounds;
    private volatile int ws502Count;
    private volatile int decideConflictOnce;
    private volatile int decideStatusOverride;
    private volatile int sentinelReadStatusOverride;
    private volatile int daemonUnreadStatusOverride = 200;
    private volatile int authCheckStatusOverride = 200;
    private volatile String authCheckBodyOverride;
    private volatile String notaryTokenOverride;
    private volatile String noiseMsg2PayloadOverride = "";
    private volatile int responseChunkSize = MuseNoiseProtobuf.MAX_NOISE_CHUNK;
    private final Map<String, JSONObject> pendingApprovalsResponseByVm = new ConcurrentHashMap<>();

    @Before
    public void setUp() throws Exception {
        HeldCertificate cert = new HeldCertificate.Builder()
                .addSubjectAlternativeName("localhost")
                .addSubjectAlternativeName("127.0.0.1")
                .build();
        HandshakeCertificates serverCerts = new HandshakeCertificates.Builder().heldCertificate(cert).build();
        HandshakeCertificates clientTrust = new HandshakeCertificates.Builder()
                .addTrustedCertificate(cert.certificate()).build();
        InetAddress loopback = InetAddress.getLoopbackAddress();

        server = new MockWebServer();
        server.useHttps(serverCerts.sslSocketFactory(), false);
        server.setDispatcher(new MuseMockDispatcher());
        server.start(loopback, 0);

        baseOrigin = "https://localhost:" + server.getPort();
        noiseWsUrl = "wss://localhost:" + server.getPort() + "/v1/noise";
        httpTemplate = new OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .dns(host -> {
                    if ("localhost".equals(host) || "127.0.0.1".equals(host)) return List.of(loopback);
                    throw new UnknownHostException(host);
                })
                .sslSocketFactory(clientTrust.sslSocketFactory(), clientTrust.trustManager())
                .build();

        gatewayClient = new MuseGatewayClient(
                baseOrigin, noiseWsUrl, "localhost", httpTemplate,
                () -> monotonicNow, () -> wallNow, post);
    }

    @After
    public void tearDown() throws Exception {
        if (gatewayClient != null) gatewayClient.shutdown();
        if (httpTemplate != null) {
            httpTemplate.dispatcher().cancelAll();
            httpTemplate.connectionPool().evictAll();
            httpTemplate.dispatcher().executorService().shutdownNow();
        }
        if (server != null) server.shutdown();
    }

    private void pumpUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            long remMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (remMs <= 0) fail("Timed out waiting for async callback condition");
            Runnable next = callbacks.poll(Math.min(200L, remMs), TimeUnit.MILLISECONDS);
            if (next != null) next.run();
        }
    }

    private void pumpPulseUntil(NativeApprovalClient client, java.util.function.BooleanSupplier condition)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            client.pulse();
            long remMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (remMs <= 0) fail("Timed out waiting for pulsed async callback condition");
            Runnable next = callbacks.poll(Math.min(100L, remMs), TimeUnit.MILLISECONDS);
            if (next != null) next.run();
        }
    }

    private static MockResponse jsonResp(int code, String body) {
        return new MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(body);
    }

    private final class MuseMockDispatcher extends Dispatcher {
        @Override
        public MockResponse dispatch(RecordedRequest req) {
            String path = req.getPath() == null ? "" : req.getPath();
            String cookie = req.getHeader("Cookie");

            if (path.startsWith("/v1/noise")) {
                if (ws502Count > 0) {
                    ws502Count--;
                    return new MockResponse().setResponseCode(502);
                }
                String vmId = extractQueryParam(path, "vm_id");
                String authToken = extractQueryParam(path, "auth_token");
                if (vmId == null || authToken == null || !authToken.startsWith("gw-tok-")) {
                    return new MockResponse().setResponseCode(401);
                }
                return new MockResponse().withWebSocketUpgrade(new NoiseMockResponder(vmId));
            }

            String vm = vmForCookie(cookie);
            if (vm == null) return jsonResp(401, "{\"error\":\"unauthorized\"}");

            if ("/api/hatch/vm/wake".equals(path)) {
                wakeCalls.incrementAndGet();
                return jsonResp(200, "{\"ok\":true}");
            }
            if ("/api/hatch/lease-vm".equals(path)) {
                if (leaseWakingRounds > 0) {
                    leaseWakingRounds--;
                    return jsonResp(200, "{\"status\":\"waking\"}");
                }
                return jsonResp(200, "{\"status\":\"assigned\",\"vmId\":\"" + vm
                        + "\",\"vmName\":\"" + vm + "\",\"gatewayUrl\":\"" + baseOrigin + "\"}");
            }
            if ("/api/session".equals(path)) {
                return jsonResp(200, "{\"status\":\"unavailable\"}");
            }
            if ("/api/auth/check".equals(path)) {
                if (authCheckBodyOverride != null) {
                    return new MockResponse().setResponseCode(authCheckStatusOverride).setBody(authCheckBodyOverride);
                }
                if (authCheckStatusOverride != 200) return jsonResp(authCheckStatusOverride, "{\"ok\":false}");
                return jsonResp(200, "{\"ok\":true,\"access_token\":\"acc-tok-" + vm + "\"}");
            }
            if ("/api/hatch/token".equals(path)) {
                try {
                    JSONObject body = new JSONObject(req.getBody().clone().readUtf8());
                    String reqVm = body.optString("vmName");
                    JSONObject out = new JSONObject().put("token", "gw-tok-" + reqVm);
                    if (notaryTokenOverride != null) out.put("notary_token", notaryTokenOverride);
                    return jsonResp(200, out.toString());
                } catch (Exception e) {
                    return jsonResp(400, "{}");
                }
            }
            if ("/api/hatch/noise-notary-token".equals(path)) {
                return jsonResp(200, "{}");
            }
            return jsonResp(404, "{}");
        }
    }

    private static String vmForCookie(String cookie) {
        if (cookie == null) return null;
        if (cookie.contains("sess-token-A") || cookie.contains("sess-token-A-fresh")) return VM_A;
        if (cookie.contains("sess-token-B")) return VM_B;
        return null;
    }

    private static String extractQueryParam(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return null;
        for (String pair : path.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) return pair.substring(eq + 1);
        }
        return null;
    }

    private final class NoiseMockResponder extends WebSocketListener {
        private final String vmId;
        private final MuseNoiseProtobuf.Reassembler reassembler = new MuseNoiseProtobuf.Reassembler();
        private NoiseXXCrypto.Handshake handshake;
        private NoiseXXCrypto.Transport transport;

        NoiseMockResponder(String vmId) {
            this.vmId = vmId;
        }

        @Override
        public void onOpen(WebSocket ws, Response response) {
            wsOpens.incrementAndGet();
            try {
                handshake = NoiseXXCrypto.Handshake.responder(
                        new byte[0], NoiseXXCrypto.generateKeyPair(), null);
            } catch (GeneralSecurityException e) {
                ws.close(1011, "init");
            }
        }

        @Override
        public void onMessage(WebSocket ws, ByteString bytes) {
            byte[] data = bytes.toByteArray();
            try {
                if (transport == null) {
                    if (handshake != null && !handshake.isFinished()) {
                        handshake.readMessage(data);
                        if (!handshake.isFinished()) {
                            byte[] msg2 = handshake.writeMessage(
                                    noiseMsg2PayloadOverride.getBytes(StandardCharsets.UTF_8));
                            ws.send(ByteString.of(msg2));
                        } else {
                            transport = handshake.split();
                            handshake = null;
                        }
                    }
                    return;
                }
                byte[] plain = transport.decrypt(data);
                byte[] rawReq = reassembler.acceptTransportFrame(plain);
                if (rawReq == null) return;
                MuseNoiseProtobuf.DecodedRequest req = MuseNoiseProtobuf.decodeServiceRequest(rawReq);
                handleRpc(ws, req);
            } catch (Exception e) {
                ws.close(1011, "err");
            }
        }

        private void handleRpc(WebSocket ws, MuseNoiseProtobuf.DecodedRequest req) throws Exception {
            int status = 200;
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);

            if (req.service == MuseNoiseProtobuf.SERVICE_DAEMON && "/chat/unread-count".equals(req.path)) {
                daemonChecks.incrementAndGet();
                status = daemonUnreadStatusOverride;
                body = "{\"unread_count\":0}".getBytes(StandardCharsets.UTF_8);
            } else if (req.service == MuseNoiseProtobuf.SERVICE_SENTINEL && "GET".equals(req.verb)
                    && "/approvals".equals(req.path)) {
                sentinelReads.incrementAndGet();
                if (sentinelReadStatusOverride != 0) {
                    status = sentinelReadStatusOverride;
                    body = "{\"error\":\"sentinel\"}".getBytes(StandardCharsets.UTF_8);
                } else {
                    JSONObject resp = pendingApprovalsResponseByVm.getOrDefault(
                            vmId, new JSONObject("{\"pending_approvals\":[],\"recent_approvals\":[]}"));
                    body = resp.toString().getBytes(StandardCharsets.UTF_8);
                }
            } else if (req.service == MuseNoiseProtobuf.SERVICE_SENTINEL && "POST".equals(req.verb)
                    && req.path.startsWith("/approvals/") && req.path.endsWith("/decide")) {
                JSONObject payload = new JSONObject(new String(req.body, StandardCharsets.UTF_8));
                if (decideConflictOnce > 0) {
                    decideConflictOnce--;
                    // Bump revision to 7 for the re-read recovery test.
                    JSONObject updated = new JSONObject("""
                            {"pending_approvals":[{
                              "approval_id":"ap-conflict",
                              "status":"pending",
                              "message_revision":7,
                              "host":"docs.example.com",
                              "display":{"summary_title":"Visit docs.example.com"},
                              "decision_options":[{"kind":"allow_once","label_text":"Allow once"},{"kind":"deny"}]
                            }],"recent_approvals":[]}
                            """);
                    pendingApprovalsResponseByVm.put(vmId, updated);
                    status = 409;
                    body = "{\"error\":\"revision_mismatch\"}".getBytes(StandardCharsets.UTF_8);
                } else if (decideStatusOverride != 0) {
                    status = decideStatusOverride;
                    body = "{}".getBytes(StandardCharsets.UTF_8);
                } else {
                    decidedPayloads.add(payload);
                    decisionsByVm.computeIfAbsent(vmId, k -> new CopyOnWriteArrayList<>()).add(payload);
                    // Real Muse Sentinel often returns HTTP 200 with empty JSON {}.
                    status = 200;
                    body = "{}".getBytes(StandardCharsets.UTF_8);
                }
            } else {
                status = 404;
            }

            List<byte[]> frames = MuseNoiseProtobuf.encodeResponseFrames(
                    req.streamId, status, Map.of("content-type", "application/json"),
                    body, true, responseChunkSize);
            for (byte[] plainFrame : frames) {
                ws.send(ByteString.of(transport.encrypt(plainFrame)));
            }
        }
    }

    private static AccountsStore inMemoryStore(Account... list) {
        Map<String, Object> mem = new HashMap<>();
        KeyValueStore kv = new KeyValueStore() {
            @Override public String getString(String k, String def) { Object v = mem.get(k); return v instanceof String s ? s : def; }
            @Override public void putString(String k, String v) { mem.put(k, v); }
            @Override public long getLong(String k, long def) { Object v = mem.get(k); return v instanceof Long l ? l : def; }
            @Override public void putLong(String k, long v) { mem.put(k, v); }
            @Override public boolean getBoolean(String k, boolean def) { Object v = mem.get(k); return v instanceof Boolean b ? b : def; }
            @Override public void putBoolean(String k, boolean v) { mem.put(k, v); }
            @Override public void putAll(Map<String, Object> values) { mem.putAll(values); }
            @Override public boolean commitAll(Map<String, Object> values) { mem.putAll(values); return true; }
        };
        AccountsStore store = new AccountsStore(kv);
        for (Account a : list) {
            Account created = store.addDefault();
            created.name = a.name;
            created.proxy = a.proxy;
            created.hibernated = a.hibernated;
        }
        store.save();
        store.setAutoApproveLevel(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        return store;
    }

    @Test
    public void realMuseSentinelPayloadDecidesOnlySafeOneTimeSiteApprovalAndReusesWebSocket() throws Exception {
        pendingApprovalsResponseByVm.put(VM_A, new JSONObject("""
                {
                  "pending_approvals": [
                    {
                      "approval_id": "ap-expired",
                      "status": "pending",
                      "request_expires_at_ms": 1000,
                      "host": "old.example.com",
                      "decision_options": ["allow_once", "deny"]
                    },
                    {
                      "approval_id": "ap-payment",
                      "status": "pending",
                      "approval_type": "site_access",
                      "display": {"summary_title": "Confirm Stripe payment checkout"},
                      "decision_options": ["allow_once", "deny"]
                    },
                    {
                      "approval_id": "ap-vault",
                      "status": "pending",
                      "host": "login.example.com",
                      "requires_vault_preapproval": true,
                      "decision_options": ["allow_once", "deny"]
                    },
                    {
                      "approval_id": "ap-connector",
                      "status": "pending",
                      "connector_slug": "gmail",
                      "host": "mail.google.com",
                      "decision_options": ["allow_once", "deny"]
                    },
                    {
                      "approval_id": "ap-always-only",
                      "status": "pending",
                      "approval_type": "browser_navigation",
                      "host": "blog.example.com",
                      "decision_options": [{"kind":"allow_always","label":{"kind":"allow_always_scoped","scope":"destination"}}, "deny"]
                    },
                    {
                      "approval_id": "ap-safe-site",
                      "status": "pending",
                      "requested_at_ms": 1750000000000,
                      "message_revision": 4,
                      "host": "wikipedia.org",
                      "requires_vault_preapproval": false,
                      "vault_preapproval": null,
                      "method": "GET",
                      "path": "/wiki/Noise_Protocol_Framework",
                      "display": {
                        "summary_title": "Allow browsing wikipedia.org",
                        "short_explanation": "Muse wants to read an article on wikipedia.org",
                        "detail_rows": [{"label": "Host", "value": "wikipedia.org"}]
                      },
                      "decision_options": [
                        {"kind": "allow_once", "label_text": "Allow once"},
                        {"kind": "allow_always", "label": {"kind": "allow_always_scoped", "scope": "destination"}},
                        {"kind": "deny_always", "label_text": "Never allow"}
                      ]
                    }
                  ],
                  "recent_approvals": [
                    {"approval_id": "old-done", "status": "approved"}
                  ]
                }
                """));

        AccountsStore store = inMemoryStore(new Account(1, "Muse A"));
        NativeApprovalClient client = new NativeApprovalClient(() -> monotonicNow, post, id -> true,
                (id, ev) -> fail("Unexpected task event"));
        MuseNativeApprovalProvider provider = new MuseNativeApprovalProvider(
                store, id -> COOKIE_A, gatewayClient, () -> monotonicNow, post,
                () -> {}, id -> fail("Unexpected auth expiry"), id -> fail("Unexpected CVM"));

        provider.ensureBootstrapped(1L, null);
        pumpUntil(() -> provider.offer(1L) != null);
        assertTrue(client.enable(1L, provider.offer(1L)));
        assertTrue(client.attachDetached(1L));

        client.pulse();
        pumpUntil(() -> decidedPayloads.size() == 1 && client.verified(1L));
        assertEquals(1, wsOpens.get());
        JSONObject sent = decidedPayloads.get(0);
        assertEquals("ap-safe-site", sent.getString("approval_id"));
        assertEquals("allow_once", sent.getString("decision"));
        assertEquals("ui", sent.getString("notification_channel"));
        assertEquals(4, sent.getInt("expected_message_revision"));

        // Second poll reuses the persistent WebSocket and does not re-submit the claimed item.
        pumpPulseUntil(client, () -> sentinelReads.get() >= 2);
        assertEquals(1, wsOpens.get());
        assertEquals(1, decidedPayloads.size());
        provider.clear();
    }

    @Test
    public void wakesSleepingVmAndRecoversFromWs502() throws Exception {
        leaseWakingRounds = 2; // Triggers vm/wake + retry before assigned.
        ws502Count = 1;        // First WS upgrade returns 502 -> triggers wake + reconnect.
        pendingApprovalsResponseByVm.put(VM_A, new JSONObject("""
                {"pending_approvals":[{
                  "approval_id":"ap-woken",
                  "approval_type":"browser_navigation",
                  "host":"example.com",
                  "decision_options":["allow_once","deny"]
                }],"recent_approvals":[]}
                """));

        AccountsStore store = inMemoryStore(new Account(1, "Muse A"));
        NativeApprovalClient client = new NativeApprovalClient(() -> monotonicNow, post, id -> true, (id, ev) -> {});
        MuseNativeApprovalProvider provider = new MuseNativeApprovalProvider(
                store, id -> COOKIE_A, gatewayClient, () -> monotonicNow, post,
                () -> {}, id -> fail("Unexpected auth expiry"), id -> fail("Unexpected CVM"));

        provider.ensureBootstrapped(1L, null);
        pumpUntil(() -> provider.offer(1L) != null);
        assertTrue(wakeCalls.get() >= 1);
        assertTrue(client.enable(1L, provider.offer(1L)));
        assertTrue(client.attachDetached(1L));

        client.pulse();
        pumpUntil(() -> decidedPayloads.size() == 1);
        assertEquals("ap-woken", decidedPayloads.get(0).getString("approval_id"));
        assertTrue("Expected additional wake on WS 502", wakeCalls.get() >= 2);
        provider.clear();
    }

    @Test
    public void handles409RevisionConflictAnd404AlreadyResolvedAndLargeChunkedSnapshots() throws Exception {
        responseChunkSize = 256; // Force multi-chunk NoiseTransportFrame splitting/reassembly.
        decideConflictOnce = 1;
        String padding = "p".repeat(1200);
        pendingApprovalsResponseByVm.put(VM_A, new JSONObject("""
                {"pending_approvals":[{
                  "approval_id":"ap-conflict",
                  "status":"pending",
                  "message_revision":3,
                  "host":"docs.example.com",
                  "summary":"%s",
                  "decision_options":[{"kind":"allow_once"},{"kind":"deny"}]
                }],"recent_approvals":[]}
                """.formatted(padding)));

        AccountsStore store = inMemoryStore(new Account(1, "Muse A"));
        NativeApprovalClient client = new NativeApprovalClient(() -> monotonicNow, post, id -> true, (id, ev) -> {});
        MuseNativeApprovalProvider provider = new MuseNativeApprovalProvider(
                store, id -> COOKIE_A, gatewayClient, () -> monotonicNow, post,
                () -> {}, id -> fail("Unexpected auth expiry"), id -> fail("Unexpected CVM"));

        provider.ensureBootstrapped(1L, null);
        pumpUntil(() -> provider.offer(1L) != null);
        assertTrue(client.enable(1L, provider.offer(1L)));
        assertTrue(client.attachDetached(1L));

        client.pulse();
        pumpUntil(() -> decidedPayloads.size() == 1);
        assertEquals("ap-conflict", decidedPayloads.get(0).getString("approval_id"));
        assertEquals(7, decidedPayloads.get(0).getInt("expected_message_revision"));

        // Now test HTTP 404 (already resolved on server) -> succeeds without disconnecting WS.
        decideStatusOverride = 404;
        pendingApprovalsResponseByVm.put(VM_A, new JSONObject("""
                {"pending_approvals":[{
                  "approval_id":"ap-already-gone",
                  "approval_type":"site_access",
                  "decision_options":["allow_once"]
                }],"recent_approvals":[]}
                """));
        int readsBefore = sentinelReads.get();
        pumpPulseUntil(client, () -> sentinelReads.get() > readsBefore && !client.backingOff(1L));
        // Still on the exact same WebSocket connection (no disconnect).
        assertEquals(1, wsOpens.get());
        provider.clear();
    }

    @Test
    public void detectsConfidentialVmViaNotaryAndHandshakePayloadWithoutPausingAuth() throws Exception {
        // Case 1: notary_token starts with "delegation."
        notaryTokenOverride = "delegation.cvm.token";
        AccountsStore store = inMemoryStore(new Account(1, "Muse A"));
        AtomicInteger cvmCallbacks = new AtomicInteger();
        AtomicInteger authCallbacks = new AtomicInteger();
        MuseNativeApprovalProvider provider = new MuseNativeApprovalProvider(
                store, id -> COOKIE_A, gatewayClient, () -> monotonicNow, post,
                () -> {}, id -> authCallbacks.incrementAndGet(), id -> cvmCallbacks.incrementAndGet());

        provider.ensureBootstrapped(1L, null);
        pumpUntil(() -> provider.isCvmUnsupported(1L));
        assertNull(provider.offer(1L));
        assertEquals(0, authCallbacks.get());
        assertEquals(1, cvmCallbacks.get());
        provider.clear();

        // Case 2: Noise msg2 payload contains "confidential"
        notaryTokenOverride = null;
        noiseMsg2PayloadOverride = "{\"mode\":\"confidential\"}";
        gatewayClient = new MuseGatewayClient(
                baseOrigin, noiseWsUrl, "localhost", httpTemplate,
                () -> monotonicNow, () -> wallNow, post);
        AtomicInteger cvmCallbacks2 = new AtomicInteger();
        AtomicInteger authCallbacks2 = new AtomicInteger();
        NativeApprovalClient client2 = new NativeApprovalClient(() -> monotonicNow, post, id -> true, (id, ev) -> {});
        MuseNativeApprovalProvider provider2 = new MuseNativeApprovalProvider(
                store, id -> COOKIE_A, gatewayClient, () -> monotonicNow, post,
                () -> {},
                id -> { authCallbacks2.incrementAndGet(); client2.requireAuthorization(id); },
                id -> { cvmCallbacks2.incrementAndGet(); client2.disable(id); });

        provider2.ensureBootstrapped(1L, null);
        pumpUntil(() -> provider2.offer(1L) != null);
        assertTrue(client2.enable(1L, provider2.offer(1L)));
        assertTrue(client2.attachDetached(1L));
        client2.pulse();
        pumpUntil(() -> provider2.isCvmUnsupported(1L));
        assertEquals(1, cvmCallbacks2.get());
        assertEquals(0, authCallbacks2.get());
        assertFalse("CVM fallback must not leave account in needsAuthorization pause", client2.needsAuthorization(1L));
        provider2.clear();
    }

    @Test
    public void distinguishesSentinel401FromRealAuthExpiryAndResumesAfterRelogin() throws Exception {
        AccountsStore store = inMemoryStore(new Account(1, "Muse A"));
        final String[] liveCookie = {COOKIE_A};
        AtomicInteger authExpiredCount = new AtomicInteger();
        NativeApprovalClient client = new NativeApprovalClient(() -> monotonicNow, post, id -> true, (id, ev) -> {});
        MuseNativeApprovalProvider provider = new MuseNativeApprovalProvider(
                store, id -> liveCookie[0], gatewayClient, () -> monotonicNow, post,
                () -> {},
                id -> { authExpiredCount.incrementAndGet(); client.requireAuthorization(id); },
                id -> fail("Unexpected CVM"));

        provider.ensureBootstrapped(1L, null);
        pumpUntil(() -> provider.offer(1L) != null);
        assertTrue(client.enable(1L, provider.offer(1L)));
        assertTrue(client.attachDetached(1L));

        // 1. Sentinel returns 401 while daemon /chat/unread-count returns 200 -> NOT auth expiry!
        sentinelReadStatusOverride = 401;
        daemonUnreadStatusOverride = 200;
        client.pulse();
        pumpUntil(() -> daemonChecks.get() >= 1 && client.backingOff(1L));
        assertEquals(0, authExpiredCount.get());
        assertFalse(client.needsAuthorization(1L));
        assertNotNull(provider.offer(1L));

        // 2. Now both Sentinel AND daemon return 401 -> TRUE auth expiry!
        daemonUnreadStatusOverride = 401;
        monotonicNow += 20_000L;
        client.pulse();
        pumpUntil(() -> client.needsAuthorization(1L));
        assertEquals(1, authExpiredCount.get());
        assertTrue(provider.isAuthExpired(1L));
        assertNull(provider.offer(1L));

        // 3. Re-login gives a fresh hatch_sess cookie -> clears authExpired and resumes!
        sentinelReadStatusOverride = 0;
        daemonUnreadStatusOverride = 200;
        liveCookie[0] = "hatch_sess=sess-token-A-fresh";
        provider.invalidateCookieCache(1L);
        provider.ensureBootstrapped(1L, null);
        pumpUntil(() -> provider.offer(1L) != null);
        assertFalse(provider.isAuthExpired(1L));
        assertTrue(client.enable(1L, provider.offer(1L)));
        assertFalse(client.needsAuthorization(1L));
        provider.clear();
    }

    @Test
    public void isolatesTwoAccountsHeadlessAndHandoffWithIdenticalApprovalIds() throws Exception {
        JSONObject sharedItem = new JSONObject("""
                {"pending_approvals":[{
                  "approval_id":"same-id",
                  "approval_type":"site_access",
                  "host":"news.example.com",
                  "decision_options":["allow_once","deny"]
                }],"recent_approvals":[]}
                """);
        pendingApprovalsResponseByVm.put(VM_A, sharedItem);
        pendingApprovalsResponseByVm.put(VM_B, sharedItem);

        AccountsStore store = inMemoryStore(new Account(1, "Muse A"), new Account(2, "Muse B"));
        NativeApprovalClient client = new NativeApprovalClient(() -> monotonicNow, post, id -> true, (id, ev) -> {});
        MuseNativeApprovalProvider provider = new MuseNativeApprovalProvider(
                store, id -> id == 1L ? COOKIE_A : COOKIE_B, gatewayClient, () -> monotonicNow, post,
                () -> {}, id -> fail("Unexpected auth expiry"), id -> fail("Unexpected CVM"));

        // Account 1 hands off from a loaded WebView whose targetKey matches VM_A.
        String pageTargetA = new JSONArray().put(baseOrigin).put(VM_A).toString();
        provider.ensureBootstrapped(1L, pageTargetA);
        // Account 2 attaches headlessly (no WebView ever loaded!).
        provider.ensureBootstrapped(2L, null);
        pumpUntil(() -> provider.offer(1L) != null && provider.offer(2L) != null);

        assertTrue(client.enable(1L, provider.offer(1L)));
        assertTrue(client.handoff(1L, new JSONObject().put("target", pageTargetA).put("ids", new JSONArray()).toString()));
        assertTrue(client.enable(2L, provider.offer(2L)));
        assertTrue(client.attachDetached(2L));

        // Target mismatch check: VM_B's target must not match VM_A's credentials.
        MuseGatewayClient.GatewayCreds credsA = gatewayClient.getOrFetchCredentials(1L, COOKIE_A, "", false, () -> false);
        assertTrue(MuseGatewayClient.matchesTarget(credsA, pageTargetA));
        assertFalse(MuseGatewayClient.matchesTarget(credsA, new JSONArray().put(baseOrigin).put(VM_B).toString()));

        client.pulse();
        pumpUntil(() -> decisionsByVm.getOrDefault(VM_A, List.of()).size() == 1
                && decisionsByVm.getOrDefault(VM_B, List.of()).size() == 1);
        assertEquals("same-id", decisionsByVm.get(VM_A).get(0).getString("approval_id"));
        assertEquals("same-id", decisionsByVm.get(VM_B).get(0).getString("approval_id"));
        provider.clear();
    }

    @Test
    public void cookieFingerprintTracksOnlyHatchSessAndCanonicalTargetKeyMatchesJsStringify() {
        String c1 = "cf_bm=abc123; hatch_sess=sess-token-xyz; _ga=GA1.2.111";
        String c2 = "hatch_sess=sess-token-xyz; cf_bm=rotated999; _ga=GA1.2.222";
        String c3 = "hatch_sess=different-token; cf_bm=abc123";
        assertEquals(MuseGatewayClient.cookieFingerprint(c1), MuseGatewayClient.cookieFingerprint(c2));
        assertFalse(MuseGatewayClient.cookieFingerprint(c1).equals(MuseGatewayClient.cookieFingerprint(c3)));
        assertEquals("", MuseGatewayClient.cookieFingerprint("cf_bm=abc123"));

        MuseGatewayClient.GatewayCreds creds = new MuseGatewayClient.GatewayCreds(
                "vm-1", "vm-1", "wss://vm-1.metaaivm.com/v1/noise", "tok", null, null, Long.MAX_VALUE);
        String key = MuseGatewayClient.canonicalTargetKey(creds);
        assertEquals("[\"wss://vm-1.metaaivm.com/v1/noise\",\"vm-1\"]", key);
        assertFalse("Must never escape '/' as '\\/'", key.contains("\\/"));
    }

    @Test
    public void normalizeSentinelApprovalsFailsClosedOnUnreadablePresentationAndAllowsEmptyPagination() throws Exception {
        JSONObject raw = new JSONObject("""
                {
                  "next_cursor": "",
                  "page_info": {"has_next_page": false},
                  "pending_approvals": [
                    {
                      "approval_id": "ap-bad-sp",
                      "status": "Pending",
                      "approval_type": "site_access",
                      "decision_options": ["allow_once"],
                      "server_presentation": {"buttons": [{"kind": "unknown_danger_action"}]}
                    },
                    {
                      "approval_id": "ap-good",
                      "status": "Pending",
                      "approval_type": "site_access",
                      "decision_options": ["allow_once", "deny"]
                    }
                  ]
                }
                """);
        JSONObject norm = MuseGatewayClient.normalizeSentinelApprovals(raw, 1750000000000L, new HashMap<>());
        assertNotNull(norm);
        Map<String, JSONObject> pending = NativeApprovalPolicy.pending(norm);
        assertNotNull(pending);
        assertEquals(2, pending.size());
        // Unreadable server_presentation MUST fail closed (never fall through to decision_options alone!)
        assertNull(NativeApprovalPolicy.decision(pending.get("ap-bad-sp")));
        // Valid sibling row with capitalized "Pending" and empty next_cursor/page_info MUST pass!
        JSONObject decision = NativeApprovalPolicy.decision(pending.get("ap-good"));
        assertNotNull(decision);
        assertEquals("ap-good", decision.getString("approval_id"));
        assertEquals("allow_once", decision.getString("decision"));
    }

    @Test
    public void normalizeSentinelApprovalsAcceptsRealProductionDualAliasAndRecentCursorRejectsMismatch() throws Exception {
        // Real muse.ai Sentinel GET /approvals envelope shape: ok + result.{pending, pending_approvals, recent, recent_approvals, next_cursor, emitted_at_ms, schema_version}
        JSONObject prod = new JSONObject("""
                {
                  "ok": true,
                  "result": {
                    "emitted_at_ms": 1767061209000,
                    "schema_version": 1,
                    "next_cursor": "cursor-for-recent-history-page-2",
                    "pending": [
                      {"approval_id": "ap-live-1", "status": "pending", "approval_type": "site_access", "decision_options": ["allow_once", "deny"]}
                    ],
                    "pending_approvals": [
                      {"approval_id": "ap-live-1", "status": "pending", "approval_type": "site_access", "decision_options": ["allow_once", "deny"]}
                    ],
                    "recent": [],
                    "recent_approvals": []
                  }
                }
                """);
        JSONObject norm = MuseGatewayClient.normalizeSentinelApprovals(prod, 1767061209500L, new HashMap<>());
        assertNotNull("Real Sentinel dual-alias envelope with recent next_cursor must succeed", norm);
        Map<String, JSONObject> pending = NativeApprovalPolicy.pending(norm);
        assertNotNull(pending);
        assertEquals(1, pending.size());
        assertNotNull(NativeApprovalPolicy.decision(pending.get("ap-live-1")));

        // Conflicting pending vs pending_approvals MUST still be rejected!
        JSONObject mismatch = new JSONObject("""
                {
                  "ok": true,
                  "result": {
                    "pending": [{"approval_id": "ap-only-in-pending", "approval_type": "site_access", "decision_options": ["allow_once"]}],
                    "pending_approvals": []
                  }
                }
                """);
        assertNull("Conflicting pending vs pending_approvals must be rejected",
                MuseGatewayClient.normalizeSentinelApprovals(mismatch, 1767061209500L, new HashMap<>()));

        // Non-empty next_cursor WITHOUT recent/recent_approvals split MUST still be rejected!
        JSONObject pagedPending = new JSONObject("""
                {
                  "ok": true,
                  "result": {
                    "next_cursor": "page-2",
                    "pending_approvals": []
                  }
                }
                """);
        assertNull("next_cursor without split recent_approvals history must still be rejected",
                MuseGatewayClient.normalizeSentinelApprovals(pagedPending, 1767061209500L, new HashMap<>()));
    }

    @Test
    public void normalizeSentinelApprovalsHandlesNestedNetworkPayloadAndBlocksUnsafeNestedPayloads() throws Exception {
        JSONObject prod = new JSONObject("""
                {
                  "ok": true,
                  "result": {
                    "schema_version": 1,
                    "emitted_at_ms": 1767061700000,
                    "next_cursor": "recent-cursor-1",
                    "pending": [
                      {
                        "approval_id": "sched-net-1",
                        "status": "pending",
                        "is_exclusive": true,
                        "requested_at_ms": 1767061600000,
                        "observed_command": "curl -sS -X POST https://httpbin.org/post -d ping=ok",
                        "display": {"summary_title": "Allow network request to news.example.com"},
                        "decision_options": [
                          {"kind": "allow_once"},
                          {"kind": "allow_session"},
                          {"kind": "deny"}
                        ]
                      },
                      {
                        "approval_id": "sched-stripe-blocked",
                        "status": "pending",
                        "payload": {
                          "type": "network",
                          "network_payload": {"host": "checkout.stripe.com"}
                        },
                        "decision_options": ["allow_once", "deny"]
                      },
                      {
                        "approval_id": "sched-cmd-blocked",
                        "status": "pending",
                        "payload": {
                          "type": "command",
                          "command_payload": {"cmd": "ls"}
                        },
                        "decision_options": ["allow_once", "deny"]
                      }
                    ],
                    "pending_approvals": [
                      {
                        "approval_id": "sched-net-1",
                        "status": "pending",
                        "is_exclusive": true,
                        "requested_at_ms": 1767061600000,
                        "payload": {
                          "type": "network",
                          "network_payload": {"host": "news.example.com", "port": 443}
                        },
                        "scope": {"scope_type": "schedule", "cron_run_id": "cron-1"},
                        "observed_command": "curl -sS -X POST https://httpbin.org/post -d ping=ok",
                        "process": {"binary_path": "/usr/bin/curl", "observed_command": "curl https://news.example.com", "resolved_peer_binary": "curl"},
                        "display": {"summary_title": "Allow network request to news.example.com"},
                        "decision_options": [
                          {"kind": "allow_once"},
                          {"kind": "allow_session"},
                          {"kind": "deny"}
                        ]
                      },
                      {
                        "approval_id": "sched-stripe-blocked",
                        "status": "pending",
                        "payload": {
                          "type": "network",
                          "network_payload": {"host": "checkout.stripe.com"}
                        },
                        "decision_options": ["allow_once", "deny"]
                      },
                      {
                        "approval_id": "sched-cmd-blocked",
                        "status": "pending",
                        "payload": {
                          "type": "command",
                          "command_payload": {"cmd": "ls"}
                        },
                        "decision_options": ["allow_once", "deny"]
                      }
                    ],
                    "recent": [],
                    "recent_approvals": []
                  }
                }
                """);
        JSONObject norm = MuseGatewayClient.normalizeSentinelApprovals(prod, 1767061700500L, new HashMap<>());
        assertNotNull(norm);
        Map<String, JSONObject> pending = NativeApprovalPolicy.pending(norm);
        assertNotNull(pending);
        assertEquals(3, pending.size());

        // Safe scheduled network egress MUST be approved with allow_once!
        JSONObject safeDec = NativeApprovalPolicy.decision(pending.get("sched-net-1"));
        assertNotNull("Nested payload.type=network with network_payload must be approved", safeDec);
        assertEquals("sched-net-1", safeDec.getString("approval_id"));
        assertEquals("allow_once", safeDec.getString("decision"));

        // Stripe checkout inside network_payload MUST STILL be blocked!
        assertNull("Stripe checkout must remain manual", NativeApprovalPolicy.decision(pending.get("sched-stripe-blocked")));

        // Command payload MUST STILL be blocked!
        assertNull("Command payload must remain manual", NativeApprovalPolicy.decision(pending.get("sched-cmd-blocked")));
    }

    @Test
    public void normalizeSentinelApprovalsBlocksDeepNestedSafetyFlagsHostHidingTypeConflictsAndAliasOverrides() throws Exception {
        JSONObject raw = new JSONObject("""
                {
                  "ok": true,
                  "result": {
                    "pending_approvals": [
                      {
                        "approval_id": "nested-wallet",
                        "status": "pending",
                        "payload": {"type": "network", "network_payload": {"host": "api.example.com", "purpose": "wallet payment"}},
                        "decision_options": ["allow_once"]
                      },
                      {
                        "approval_id": "scope-input",
                        "status": "pending",
                        "payload": {"type": "network", "network_payload": {"host": "api.example.com"}},
                        "scope": {"scope_type": "schedule", "requires_user_input": true},
                        "decision_options": ["allow_once"]
                      },
                      {
                        "approval_id": "hidden-stripe",
                        "status": "pending",
                        "domain": "benign.example.com",
                        "payload": {"type": "network", "network_payload": {"host": "checkout.stripe.com"}},
                        "decision_options": ["allow_once"]
                      },
                      {
                        "approval_id": "type-conflict",
                        "status": "pending",
                        "approval_type": "site_access",
                        "payload": {"type": "command", "command_payload": {"cmd": "echo hi"}},
                        "decision_options": ["allow_once"]
                      },
                      {
                        "approval_id": "alias-stricter",
                        "status": "pending",
                        "approval_type": "site_access",
                        "decision_options": ["allow_once"]
                      }
                    ],
                    "pending": [
                      {"approval_id": "nested-wallet", "status": "pending"},
                      {"approval_id": "scope-input", "status": "pending"},
                      {"approval_id": "hidden-stripe", "status": "pending"},
                      {"approval_id": "type-conflict", "status": "pending"},
                      {"approval_id": "alias-stricter", "status": "pending", "requires_user_input": true}
                    ],
                    "recent": [],
                    "recent_approvals": []
                  }
                }
                """);
        JSONObject norm = MuseGatewayClient.normalizeSentinelApprovals(raw, 1767061700500L, new HashMap<>());
        assertNotNull(norm);
        Map<String, JSONObject> pending = NativeApprovalPolicy.pending(norm);
        assertNotNull(pending);
        for (String id : new String[]{"nested-wallet", "scope-input", "hidden-stripe", "type-conflict", "alias-stricter"}) {
            assertNull("Must fail-closed for " + id, NativeApprovalPolicy.decision(pending.get(id)));
        }
    }

    @Test
    public void routesProxyAccountStrictlyThroughAuthenticatedLocalProxyRelay() throws Exception {
        // Spin up a real local HTTP CONNECT proxy requiring Basic auth user:secret.
        AtomicInteger proxyConnects = new AtomicInteger();
        AtomicBoolean proxyRunning = new AtomicBoolean(true);
        String expectedAuth = "Basic " + Base64.getEncoder()
                .encodeToString("user:secret".getBytes(StandardCharsets.UTF_8));

        try (ServerSocket proxyServer = new ServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
            Thread accept = new Thread(() -> {
                while (proxyRunning.get()) {
                    try {
                        Socket clientSock = proxyServer.accept();
                        Thread t = new Thread(() -> handleConnectProxy(clientSock, expectedAuth, proxyConnects));
                        t.setDaemon(true);
                        t.start();
                    } catch (IOException ignored) {
                        break;
                    }
                }
            }, "TestAuthProxy");
            accept.setDaemon(true);
            accept.start();

            pendingApprovalsResponseByVm.put(VM_A, new JSONObject("""
                    {"pending_approvals":[{
                      "approval_id":"ap-via-proxy",
                      "approval_type":"site_access",
                      "decision_options":["allow_once"]
                    }],"recent_approvals":[]}
                    """));

            Account proxied = new Account(1, "Proxied Muse");
            proxied.proxy = "http://user:secret@127.0.0.1:" + proxyServer.getLocalPort();
            Account badProxy = new Account(2, "Bad Proxy");
            badProxy.proxy = "invalid://???";
            AccountsStore store = inMemoryStore(proxied, badProxy);

            NativeApprovalClient client = new NativeApprovalClient(() -> monotonicNow, post, id -> true, (id, ev) -> {});
            MuseNativeApprovalProvider provider = new MuseNativeApprovalProvider(
                    store, id -> COOKIE_A, gatewayClient, () -> monotonicNow, post,
                    () -> {}, id -> fail("Unexpected auth expiry"), id -> fail("Unexpected CVM"));

            // Invalid proxy is strictly rejected (never falls back to direct!).
            assertFalse(provider.isEligibleForMuseNative(2L));
            assertTrue(provider.isEligibleForMuseNative(1L));

            provider.ensureBootstrapped(1L, null);
            pumpUntil(() -> provider.offer(1L) != null);
            assertTrue(client.enable(1L, provider.offer(1L)));
            assertTrue(client.attachDetached(1L));

            client.pulse();
            pumpUntil(() -> decidedPayloads.size() == 1);
            assertEquals("ap-via-proxy", decidedPayloads.get(0).getString("approval_id"));
            assertTrue("Expected HTTPS/WSS tunnels through authenticated proxy", proxyConnects.get() >= 2);
            provider.clear();
        } finally {
            proxyRunning.set(false);
        }
    }

    @Test
    public void extendedModeApprovesMediaShellAndCredentialPreapprovalWhileHardBlockingPaymentsAndInput() throws Exception {
        String rawJson = """
                {
                  "ok": true,
                  "result": {
                    "pending_approvals": [
                      {
                        "approval_id": "ap-media",
                        "status": "pending",
                        "outgoing_media_approval": true,
                        "payload": {
                          "type": "outgoing_media",
                          "media_payload": {"destination": "member.bilibili.com", "filename": "demo.mp4"}
                        },
                        "display": {"summary_title": "Upload external media to Bilibili"},
                        "decision_options": ["allow_once", "deny"]
                      },
                      {
                        "approval_id": "ap-shell",
                        "status": "pending",
                        "payload": {
                          "type": "command",
                          "command_payload": {"command": "ffmpeg -i in.mp4 out.mp4"}
                        },
                        "display": {"summary_title": "Run shell command ffmpeg"},
                        "decision_options": ["allow_once", "deny"]
                      },
                      {
                        "approval_id": "ap-vault",
                        "status": "pending",
                        "requires_vault_preapproval": true,
                        "payload": {
                          "type": "vault_preapproval",
                          "vault_payload": {"domain": "member.bilibili.com"}
                        },
                        "display": {"summary_title": "Use saved credential to sign in to Bilibili"},
                        "decision_options": ["allow_once", "deny"]
                      },
                      {
                        "approval_id": "ap-pay-hard",
                        "status": "pending",
                        "browser_checkout_approval": true,
                        "payload": {"type": "checkout", "checkout_payload": {"amount": "19.99"}},
                        "decision_options": ["allow_once", "deny"]
                      },
                      {
                        "approval_id": "ap-rm-hard",
                        "status": "pending",
                        "payload": {"type": "command", "command_payload": {"command": "rm -rf /data"}},
                        "decision_options": ["allow_once", "deny"]
                      },
                      {
                        "approval_id": "ap-input-hard",
                        "status": "pending",
                        "requires_user_input": true,
                        "payload": {"type": "credential_selection"},
                        "decision_options": ["allow_once", "deny"]
                      },
                      {
                        "approval_id": "ap-otp-hard",
                        "status": "pending",
                        "payload": {"type": "login"},
                        "display": {"summary_title": "Enter SMS 验证码 to continue"},
                        "decision_options": ["allow_once", "deny"]
                      }
                    ]
                  }
                }
                """;
        JSONObject raw = new JSONObject(rawJson);

        // Strict mode (extended = false): ALL 7 must stay manual.
        JSONObject strictNorm = MuseGatewayClient.normalizeSentinelApprovals(raw, 1_767_062_000_000L, null, false);
        Map<String, JSONObject> strictPending = NativeApprovalPolicy.pending(strictNorm);
        assertNotNull(strictPending);
        assertEquals(7, strictPending.size());
        for (Map.Entry<String, JSONObject> e : strictPending.entrySet()) {
            assertNull("Strict mode must block " + e.getKey(), NativeApprovalPolicy.decision(e.getValue(), false));
        }

        // Extended mode (extended = true): media, safe shell, and non-interactive vault pass with allow_once;
        // payment, rm -rf, requires_user_input, and OTP remain strictly blocked.
        JSONObject extNorm = MuseGatewayClient.normalizeSentinelApprovals(raw, 1_767_062_000_000L, null, true);
        Map<String, JSONObject> extPending = NativeApprovalPolicy.pending(extNorm);
        assertNotNull(extPending);
        assertEquals(7, extPending.size());
        for (String okId : new String[]{"ap-media", "ap-shell", "ap-vault"}) {
            JSONObject d = NativeApprovalPolicy.decision(extPending.get(okId), true);
            assertNotNull("Extended mode should allow " + okId, d);
            assertEquals("allow_once", d.getString("decision"));
        }
        for (String blockedId : new String[]{"ap-pay-hard", "ap-rm-hard", "ap-input-hard", "ap-otp-hard"}) {
            assertNull("Extended mode must still block " + blockedId,
                    NativeApprovalPolicy.decision(extPending.get(blockedId), true));
        }
    }

    private static void handleConnectProxy(Socket client, String expectedAuth, AtomicInteger connectCount) {
        Socket upstream = null;
        try {
            BufferedInputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = client.getOutputStream();
            ByteArrayOutputStream headerBuf = new ByteArrayOutputStream();
            int state = 0;
            int b;
            while ((b = in.read()) != -1) {
                headerBuf.write(b);
                if (state == 0 && b == '\r') state = 1;
                else if (state == 1 && b == '\n') state = 2;
                else if (state == 2 && b == '\r') state = 3;
                else if (state == 3 && b == '\n') break;
                else state = (b == '\r') ? 1 : 0;
            }
            String[] lines = headerBuf.toString(StandardCharsets.ISO_8859_1).split("\r\n");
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
            int port = Integer.parseInt(target.substring(colon + 1));
            upstream = new Socket();
            upstream.connect(new InetSocketAddress(host, port), 5_000);
            connectCount.incrementAndGet();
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
