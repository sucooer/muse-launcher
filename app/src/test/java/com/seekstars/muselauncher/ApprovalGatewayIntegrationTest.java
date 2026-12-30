package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URLDecoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.tls.HandshakeCertificates;
import okhttp3.tls.HeldCertificate;

import static org.junit.Assert.*;

/** Real loopback HTTPS, including OAuth form encoding, RPC correlation and native handoff. */
public class ApprovalGatewayIntegrationTest {
    private static final String SCOPE = "egress.approvals egress.approval.decide";
    private static final String TARGET = "test-account-7";
    private final MockWebServer server = new MockWebServer();
    private final BlockingQueue<Runnable> callbacks = new LinkedBlockingQueue<>();
    private final Thread owner = Thread.currentThread();
    private final Consumer<Runnable> post = task -> {
        if (Thread.currentThread() == owner) task.run();
        else callbacks.add(task);
    };
    private long now;
    private String base;
    private ApprovalGateway gateway;
    private OkHttpClient http;

    @Before public void start() throws Exception {
        HeldCertificate cert = new HeldCertificate.Builder().addSubjectAlternativeName("localhost").build();
        HandshakeCertificates identity = new HandshakeCertificates.Builder().heldCertificate(cert).build();
        HandshakeCertificates trust = new HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate()).build();
        InetAddress loopback = InetAddress.getLoopbackAddress();
        server.useHttps(identity.sslSocketFactory(), false);
        server.start(loopback, 0);
        base = "https://localhost:" + server.getPort() + "/";
        http = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns(host -> {
            if (!"localhost".equals(host)) throw new UnknownHostException(host);
            return List.of(loopback);
        }).sslSocketFactory(trust.sslSocketFactory(), trust.trustManager()).build();
        gateway = new ApprovalGateway(base, "fixture-launcher", http, () -> now, post);
    }

    @After public void stop() throws IOException {
        if (gateway != null) gateway.clear();
        if (http != null) {
            http.dispatcher().cancelAll();
            http.connectionPool().evictAll();
            http.dispatcher().executorService().shutdownNow();
        }
        server.shutdown();
    }

    private static MockResponse json(int status, JSONObject body) {
        return new MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json")
                .setBody(body.toString());
    }

    private RecordedRequest take(String path) throws InterruptedException {
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull("Expected " + path, request);
        assertEquals("POST", request.getMethod());
        assertEquals(path, request.getPath());
        assertNotNull(request.getHandshake());
        assertNull(request.getHeader("Cookie"));
        return request;
    }

    private void form(String path, String... fields) throws InterruptedException {
        RecordedRequest request = take(path);
        assertNull(request.getHeader("Authorization"));
        assertTrue(request.getHeader("Content-Type").startsWith("application/x-www-form-urlencoded"));
        List<String> parts = Arrays.asList(URLDecoder.decode(request.getBody().readUtf8(), StandardCharsets.UTF_8).split("&"));
        assertTrue(parts.contains("client_id=fixture-launcher"));
        for (String field : fields) assertTrue(parts.contains(field));
    }

    private MockResponse codes(String verificationUri) throws Exception {
        return json(200, new JSONObject().put("device_code", "fixture-device+1").put("user_code", "LAB-1234")
                .put("verification_uri", verificationUri).put("expires_in", 300).put("interval", 5));
    }

    private ApprovalGateway.Device begin() throws Exception {
        server.enqueue(codes(base + "activate"));
        ApprovalGateway.Device device = gateway.start(7);
        device.begin();
        form("/oauth/device_authorization", "scope=" + SCOPE);
        assertEquals("LAB-1234", device.userCode());
        assertEquals(base + "activate", device.verificationUri());
        return device;
    }

    private NativeApprovalClient.Grant poll(ApprovalGateway.Device device, MockResponse response) throws Exception {
        server.enqueue(response);
        now += device.intervalSeconds() * 1_000L;
        NativeApprovalClient.Grant grant = device.poll();
        form("/oauth/token", "device_code=fixture-device+1", "grant_type=urn:ietf:params:oauth:grant-type:device_code");
        return grant;
    }

    private MockResponse token(String scope) throws Exception {
        return json(200, new JSONObject()
                .put("access_token", "fixture-access").put("token_type", "Bearer").put("expires_in", 600)
                .put("target_key", TARGET).put("scope", scope));
    }

    private NativeApprovalClient.Grant authorize(ApprovalGateway.Device device) throws Exception {
        NativeApprovalClient.Grant grant = poll(device, token(SCOPE));
        assertNotNull(grant);
        assertNull(gateway.offer(7));
        return grant;
    }

    private NativeApprovalClient handoff(String previous) throws Exception {
        assertTrue(gateway.bind(7, TARGET, authorize(begin())));
        NativeApprovalClient client = new NativeApprovalClient(() -> now, post, id -> id == 7,
                (id, event) -> fail("Unexpected task event"));
        assertTrue(client.enable(7, gateway.offer(7)));
        assertTrue(client.handoff(7, new JSONObject().put("target", TARGET)
                .put("ids", new JSONArray().put(previous)).toString()));
        return client;
    }

    private void pump() throws InterruptedException {
        Runnable task = callbacks.poll(5, TimeUnit.SECONDS);
        assertNotNull("Timed out waiting for HTTPS response", task);
        task.run();
    }

    // Keep returning the same complete queue, even after a successful decision.
    private void serveQueue(String mismatch, boolean unavailable) {
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                try {
                    JSONObject call = new JSONObject(request.getBody().clone().readUtf8());
                    boolean read = "egress.approvals".equals(call.getString("method"));
                    if (!read && unavailable) {
                        return new MockResponse().setResponseCode(503).setHeader("Retry-After", "0");
                    }
                    JSONObject result = read ? new JSONObject("""
                            {"pending_approvals":[
                              {"approval_id":"old","approval_type":"site_access","decision_options":["allow_once"]},
                              {"approval_id":"fresh","approval_type":"site_access","decision_options":["allow_once"]}]}
                            """) : new JSONObject().put("ok", true);
                    JSONObject reply = new JSONObject().put("jsonrpc", "2.0").put("id", call.getString("id"))
                            .put("target_key", TARGET).put("result", result);
                    if (mismatch != null) reply.put(mismatch, "other");
                    return json(200, reply);
                } catch (org.json.JSONException malformed) {
                    return new MockResponse().setResponseCode(400);
                }
            }
        });
    }

    private JSONObject rpc(String method) throws Exception {
        RecordedRequest request = take("/rpc");
        assertEquals("Bearer fixture-access", request.getHeader("Authorization"));
        JSONObject call = new JSONObject(request.getBody().readUtf8());
        assertEquals("2.0", call.getString("jsonrpc"));
        assertEquals(TARGET, call.getString("target_key"));
        assertEquals(method, call.getString("method"));
        assertFalse(call.getString("id").isEmpty());
        return call;
    }

    @Test public void pageAndNativeWritesAreNotRepeatedAcrossPulses() throws Exception {
        NativeApprovalClient client = handoff("old");
        serveQueue(null, false);
        client.pulse();
        pump();
        pump();
        JSONObject read = rpc("egress.approvals");
        assertEquals(0, read.getJSONObject("params").length());
        JSONObject write = rpc("egress.approval.decide");
        assertNotEquals(read.getString("id"), write.getString("id"));
        assertEquals("fresh", write.getJSONObject("params").getString("approval_id"));
        assertEquals("allow_once", write.getJSONObject("params").getString("decision"));
        client.pulse();
        pump();
        rpc("egress.approvals");
        // A duplicate write would occupy the next request slot instead of this read.
        client.pulse();
        pump();
        rpc("egress.approvals");
        client.pageOpening(7);
        assertTrue(client.restoreScript(7).contains("fresh"));
    }

    @Test public void pendingAndSlowDownDoNotBindAnotherTarget() throws Exception {
        ApprovalGateway.Device device = begin();
        assertNull(poll(device, json(400, new JSONObject().put("error", "authorization_pending"))));
        int previous = device.intervalSeconds();
        assertNull(poll(device, json(400, new JSONObject().put("error", "slow_down"))));
        assertTrue(device.intervalSeconds() >= previous + 5);
        assertFalse(gateway.bind(7, "other-account", authorize(device)));
        assertNull(gateway.offer(7));
    }

    @Test public void forgottenDeviceCannotBeginEvenIfAlreadyQueued() throws Exception {
        ApprovalGateway.Device device = gateway.start(7);
        gateway.forget(7);
        server.enqueue(codes(base + "activate"));
        assertThrows(IOException.class, device::begin);
        assertEquals(0, server.getRequestCount());
    }

    @Test public void clearedDeviceCannotPollAndForgottenGrantCannotBind() throws Exception {
        ApprovalGateway.Device device = begin();
        gateway.clear();
        now += 5_000;
        assertThrows(IOException.class, device::poll);
        assertEquals(1, server.getRequestCount());
        NativeApprovalClient.Grant stale = authorize(begin());
        gateway.forget(7);
        assertFalse(gateway.bind(7, TARGET, stale));
        assertNull(gateway.offer(7));
    }

    @Test public void grantCannotBeBoundToAnotherLocalAccount() throws Exception {
        assertFalse(gateway.bind(8, TARGET, authorize(begin())));
        assertNull(gateway.offer(7));
        assertNull(gateway.offer(8));
    }

    @Test public void bindingIsRequiredAndOnlyOneTimeSiteRequestsCanBeSent() throws Exception {
        NativeApprovalClient.Grant grant = authorize(begin());
        assertFalse(grant.authorizedForSharedQueue());
        assertNull(grant.open(event -> fail()));
        assertTrue(gateway.bind(7, TARGET, grant));
        NativeApprovalClient.Channel channel = grant.open(event -> fail());
        assertThrows(IllegalStateException.class, () -> channel.request("other", new JSONObject(), TARGET, r -> fail()));
        assertThrows(IllegalStateException.class, () -> channel.request("egress.approvals", new JSONObject(), "other", r -> fail()));
        JSONObject permanent = new JSONObject().put("approval_id", "item").put("decision", "allow_always")
                .put("notification_channel", "ui");
        assertThrows(IllegalStateException.class, () -> channel.request("egress.approval.decide", permanent, TARGET, r -> fail()));
        assertEquals(2, server.getRequestCount());
    }

    @Test public void pageReopenDropsQueuedNetworkResponseWithoutClaimingAWrite() throws Exception {
        NativeApprovalClient client = handoff("old");
        serveQueue(null, false);
        client.pulse();
        rpc("egress.approvals");
        Runnable pending = callbacks.poll(5, TimeUnit.SECONDS);
        assertNotNull(pending);
        client.pageOpening(7);
        pending.run();
        assertFalse(client.restoreScript(7).contains("fresh"));
        assertEquals(3, server.getRequestCount());
    }

    @Test public void devicePollingIsRateLimitedEvenWhenCalledEarly() throws Exception {
        ApprovalGateway.Device device = begin();
        assertNull(device.poll());
        assertNull(poll(device, json(400, new JSONObject().put("error", "slow_down"))));
        now += 5_000;
        assertNull(device.poll());
        assertEquals(2, server.getRequestCount());
    }

    @Test public void nonRootDeploymentKeepsAllRequestsUnderTheConfiguredDirectory() throws Exception {
        gateway = new ApprovalGateway(base + "v1/", "fixture-launcher", http, () -> now, post);
        server.enqueue(codes(base + "activate"));
        ApprovalGateway.Device device = gateway.start(7);
        device.begin();
        take("/v1/oauth/device_authorization");
        now += 5_000;
        server.enqueue(token(SCOPE));
        NativeApprovalClient.Grant grant = device.poll();
        take("/v1/oauth/token");
        assertTrue(gateway.bind(7, TARGET, grant));
        server.enqueue(new MockResponse().setResponseCode(403));
        grant.open(event -> fail()).request("egress.approvals", new JSONObject(), TARGET, r -> assertNull(r));
        take("/v1/rpc");
        pump();
        assertNull(gateway.offer(7));
    }

    @Test public void expirationStopsDevicePollingAndInvalidatesARegisteredGrant() throws Exception {
        ApprovalGateway.Device device = begin();
        now += 300_001;
        assertThrows(IOException.class, device::poll);
        assertEquals(1, server.getRequestCount());
        NativeApprovalClient.Grant grant = authorize(begin());
        assertTrue(gateway.bind(7, TARGET, grant));
        now += 600_001;
        assertNull(gateway.offer(7));
        assertFalse(grant.authorizedForSharedQueue());
        assertEquals(3, server.getRequestCount());
    }

    private void rejectAuthorization(MockResponse reply) throws Exception {
        ApprovalGateway.Device device = begin();
        assertThrows(IOException.class, () -> poll(device, reply));
        assertNull(gateway.offer(7));
        assertEquals(2, server.getRequestCount());
    }

    @Test public void rejectsMissingDecisionScope() throws Exception {
        rejectAuthorization(token("egress.approvals"));
    }

    @Test public void rejectsScopesBeyondTheTwoApprovedMethods() throws Exception {
        rejectAuthorization(token(SCOPE + " extra"));
    }

    @Test public void oversizedAuthorizationResponseIsRejected() throws Exception {
        rejectAuthorization(new MockResponse().setResponseCode(200)
                .setChunkedBody(new JSONObject().put("padding", "x".repeat(262144)).toString(), 8192));
    }

    @Test public void denialIsNotPending() throws Exception {
        rejectAuthorization(json(400, new JSONObject().put("error", "access_denied")));
    }

    @Test public void verificationMustRemainOnTheConfiguredOrigin() throws Exception {
        server.enqueue(codes("https://localhost:" + (server.getPort() == 443 ? 444 : 443) + "/activate"));
        assertThrows(IOException.class, gateway.start(7)::begin);
        assertEquals(1, server.getRequestCount());
    }

    @Test public void retryAfterZeroCannotReplayAnUnconfirmedDecision() throws Exception {
        NativeApprovalClient client = handoff("old");
        serveQueue(null, true);
        client.pulse();
        pump();
        pump();
        rpc("egress.approvals");
        rpc("egress.approval.decide");
        assertEquals("Two OAuth posts, one read, one write", 4, server.getRequestCount());
        now += 20_000;
        client.pulse();
        pump();
        rpc("egress.approvals");
        assertTrue(client.restoreScript(7).contains("fresh"));
        client.pulse();
        pump();
        rpc("egress.approvals");
        assertEquals(6, server.getRequestCount());
    }

    private void rejectMismatchedReply(String field) throws Exception {
        NativeApprovalClient client = handoff("old");
        serveQueue(field, false);
        client.pulse();
        pump();
        rpc("egress.approvals");
        assertFalse(client.restoreScript(7).contains("fresh"));
    }

    @Test public void rejectsAnotherRequestIdBeforeClaimingAWrite() throws Exception {
        rejectMismatchedReply("id");
    }

    @Test public void rejectsAnotherTargetBeforeClaimingAWrite() throws Exception {
        rejectMismatchedReply("target_key");
    }

    @Test public void unauthorizedRpcInvalidatesTheBoundGrant() throws Exception {
        NativeApprovalClient client = handoff("old");
        int[] wakes = {0};
        client.setWakeup(() -> wakes[0]++);
        server.enqueue(json(401, new JSONObject().put("error", "invalid_token")));
        client.pulse();
        pump();
        rpc("egress.approvals");
        assertTrue("Revocation must wake the service before the request times out", wakes[0] > 0);
        assertNull(gateway.offer(7));
        assertFalse(client.enabled(7));
        assertTrue(client.needsAuthorization(7));
    }

    @Test public void authorizationDoesNotFollowRedirects() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", base + "other"));
        server.enqueue(json(400, new JSONObject().put("error", "access_denied")));
        assertThrows(IOException.class, gateway.start(7)::begin);
        assertEquals(1, server.getRequestCount());
    }
}
