package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * Native Muse protocol client: per-account {@code hatch_sess} cookie bootstrap ->
 * {@code /api/hatch/lease-vm} & {@code /api/hatch/token} -> WebSocket {@code /v1/noise}
 * ({@code Noise_XX_25519_AESGCM_SHA256}) -> Sentinel {@code GET /approvals} &
 * {@code POST /approvals/{id}/decide}.
 *
 * <p>Never logs cookies, gateway tokens, or WebSocket URLs. Supports strict per-account proxy
 * routing via dedicated {@link LocalProxyRelay} instances without silent direct fallback.
 */
final class MuseGatewayClient {
    static final String DEFAULT_MUSE_ORIGIN = "https://muse.ai";
    static final String DEFAULT_NOISE_WS = "wss://hatch.metaaivm.com/v1/noise";
    static final String HATCH_APP_ID = "hatch-web";
    static final long CREDS_CACHE_TTL_MS = 240_000L;

    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36";
    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");
    private static final int MAX_BOOTSTRAP_BYTES = 256 * 1024;
    private static final int MAX_APPROVALS_BYTES = 4 * 1024 * 1024;
    private static final Pattern UUID_SUBDOMAIN = Pattern.compile(
            "^([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|[0-9a-f]{32})$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EXTRA_DANGEROUS = Pattern.compile(
            "rm\\s+-rf|format_disk|delete\\s+(?:my\\s+)?(?:account|file|this\\s+file|data|database|permanently)|"
                    + "billing|charge\\s+card|bank\\s+transfer|wire\\s+transfer|transfer\\s+money|"
                    + "deactivate|reset\\s+account|log\\s*out|sign\\s*out|vault_preapproval|"
                    + "oauth_revoke|fill_envelope|card_?fill|payment_checkout|"
                    + "充值|转账|立即购买|确认购买|确认订阅|付费订阅|购买订阅|停用账[号户]|更改邮箱|修改密码|重置密码|输入密码",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HARD_DANGEROUS = Pattern.compile(
            "rm\\s+-rf|format_disk|delete\\s+(?:my\\s+)?(?:account|database|permanently)|"
                    + "billing|charge\\s+card|bank\\s+transfer|wire\\s+transfer|transfer\\s+money|"
                    + "deactivate|reset\\s+account|log\\s*out|sign\\s*out|"
                    + "oauth_revoke|card_?fill|payment_checkout|"
                    + "充值|转账|立即购买|确认购买|确认订阅|付费订阅|购买订阅|停用账[号户]|更改邮箱|修改密码|重置密码|输入密码",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HARD_BLOCKED_TYPE = Pattern.compile(
            "^(checkout|payment|billing|purchase|delete_account|peer_|contact_|sharing_rule|muse_network)",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> TERMINAL_STATUSES = Set.of(
            "approved", "auto_allowed", "auto_allow", "denied", "rejected", "resolved",
            "timed_out", "timeout", "cancelled", "canceled", "completed", "expired",
            "dismissed", "closed", "skipped", "ignored", "superseded", "stale");
    private static final Set<String> SITE_APPROVAL_TYPES = Set.of(
            "browser_navigation", "browser_site_access", "browser_access", "site_access",
            "website_access", "domain_access", "url_access", "web_access",
            "egress", "network_egress", "http_egress", "egress_domain", "domain_egress", "browser_egress",
            "network");
    private static final Set<String> SAFE_INFERRED_CATEGORIES = Set.of(
            "", "egress", "web", "browser", "network", "site", "http", "https", "navigation", "domain");
    private static final Set<String> FATAL_VM_STATUSES = Set.of(
            "error", "failed", "disconnected", "suspended", "banned", "denied", "disabled");

    private final String museOrigin;
    private final String fallbackNoiseWsUrl;
    private final String allowedTestHost;
    private final OkHttpClient baseClient;
    private final LongSupplier monotonicClock;
    private final LongSupplier wallClock;
    private final Consumer<Runnable> post;
    private final ProxyPool proxyPool;
    private final ExecutorService ioExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "MuseNativeApproval-IO");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, GatewayCreds> credsCache = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile BooleanSupplier extendedApprovalsSupplier = () -> false;

    void setExtendedApprovalsSupplier(BooleanSupplier supplier) {
        this.extendedApprovalsSupplier = supplier != null ? supplier : () -> false;
    }

    boolean isExtendedApprovalsEnabled() {
        try {
            return extendedApprovalsSupplier.getAsBoolean();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static final class GatewayCreds {
        final String vmId;
        final String vmName;
        final String gatewayUrl;
        final String authToken;
        final String notaryToken;
        final String accessToken;
        final long expiresAtMs;

        GatewayCreds(String vmId, String vmName, String gatewayUrl, String authToken,
                     String notaryToken, String accessToken, long expiresAtMs) {
            this.vmId = vmId;
            this.vmName = vmName;
            this.gatewayUrl = gatewayUrl;
            this.authToken = authToken;
            this.notaryToken = notaryToken;
            this.accessToken = accessToken;
            this.expiresAtMs = expiresAtMs;
        }
    }

    static class GatewayException extends IOException {
        final int httpStatus;
        GatewayException(String message) { this(message, -1); }
        GatewayException(String message, int httpStatus) {
            super(message);
            this.httpStatus = httpStatus;
        }
    }

    static final class AuthExpiredException extends GatewayException {
        AuthExpiredException(String message) { super(message, 401); }
    }

    static final class UnsupportedVmException extends GatewayException {
        UnsupportedVmException(String message) { super(message, -1); }
    }

    static final class TargetChangedException extends GatewayException {
        TargetChangedException(String message) { super(message, -1); }
    }

    static final class ProxyConfigException extends GatewayException {
        ProxyConfigException(String message) { super(message, -1); }
    }

    /** Per-proxy LocalProxyRelay + OkHttpClient pool so proxy accounts never bypass their proxy. */
    private static final class ProxyPool {
        private final OkHttpClient base;
        private final Map<String, Entry> entries = new HashMap<>();

        private record Entry(LocalProxyRelay relay, OkHttpClient client) {}

        ProxyPool(OkHttpClient base) {
            this.base = base;
        }

        synchronized OkHttpClient clientFor(String rawProxy) throws IOException {
            if (rawProxy == null || rawProxy.trim().isEmpty()) return base;
            LocalProxyRelay.UpstreamSpec spec = LocalProxyRelay.UpstreamSpec.parse(rawProxy);
            if (spec == null) throw new ProxyConfigException("Invalid proxy configuration");
            if (spec.isDirect()) return base;
            Entry existing = entries.get(spec.rawNormalized);
            if (existing != null && existing.relay.isRunning()) return existing.client;
            if (existing != null) existing.relay.stop();
            LocalProxyRelay relay = new LocalProxyRelay();
            if (!relay.start() || !relay.setUpstream(spec.rawNormalized)) {
                relay.stop();
                throw new ProxyConfigException("Unable to start local proxy relay");
            }
            int port = relay.getPort();
            if (port <= 0) {
                relay.stop();
                throw new ProxyConfigException("Invalid local proxy relay port");
            }
            OkHttpClient proxied = base.newBuilder()
                    .proxy(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", port)))
                    .proxyAuthenticator(Authenticator.NONE)
                    .build();
            entries.put(spec.rawNormalized, new Entry(relay, proxied));
            return proxied;
        }

        void resetConnections() {
            final List<Entry> snapshot;
            synchronized (this) {
                snapshot = new ArrayList<>(entries.values());
            }
            runOffMain("MuseProxyReset", () -> {
                base.connectionPool().evictAll();
                for (Entry entry : snapshot) {
                    entry.relay.resetConnections();
                    entry.client.connectionPool().evictAll();
                }
            });
        }

        void shutdown() {
            final List<Entry> snapshot;
            synchronized (this) {
                snapshot = new ArrayList<>(entries.values());
                entries.clear();
            }
            runOffMain("MuseProxyShutdown", () -> {
                base.dispatcher().cancelAll();
                base.connectionPool().evictAll();
                for (Entry entry : snapshot) {
                    entry.client.dispatcher().cancelAll();
                    entry.client.connectionPool().evictAll();
                    entry.relay.stop();
                }
            });
        }

        private static void runOffMain(String name, Runnable task) {
            Thread t = new Thread(() -> {
                try { task.run(); } catch (RuntimeException ignored) {}
            }, name);
            t.setDaemon(true);
            t.start();
        }
    }

    MuseGatewayClient(OkHttpClient templateClient, LongSupplier monotonicClock,
                      LongSupplier wallClock, Consumer<Runnable> post) {
        this(DEFAULT_MUSE_ORIGIN, DEFAULT_NOISE_WS, null, templateClient, monotonicClock, wallClock, post);
    }

    /** Test-injectable constructor allowing loopback HTTPS/WSS mock origins. */
    MuseGatewayClient(String museOrigin, String fallbackNoiseWsUrl, String allowedTestHost,
                      OkHttpClient templateClient, LongSupplier monotonicClock,
                      LongSupplier wallClock, Consumer<Runnable> post) {
        this.museOrigin = stripTrailingSlash(museOrigin);
        this.fallbackNoiseWsUrl = fallbackNoiseWsUrl;
        this.allowedTestHost = allowedTestHost == null ? null : allowedTestHost.toLowerCase(Locale.ROOT);
        this.monotonicClock = monotonicClock;
        this.wallClock = wallClock;
        this.post = post;
        this.baseClient = (templateClient != null ? templateClient : new OkHttpClient()).newBuilder()
                .cookieJar(CookieJar.NO_COOKIES)
                .cache(null)
                .authenticator(Authenticator.NONE)
                .proxyAuthenticator(Authenticator.NONE)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .pingInterval(25, TimeUnit.SECONDS)
                .build();
        this.proxyPool = new ProxyPool(this.baseClient);
    }

    static String extractAuthCookieValue(String cookieHeader) {
        if (cookieHeader == null || cookieHeader.isEmpty()) return "";
        for (String part : cookieHeader.split(";")) {
            String trimmed = part.trim();
            int eq = trimmed.indexOf('=');
            if (eq <= 0) continue;
            if ("hatch_sess".equals(trimmed.substring(0, eq).trim())) {
                return trimmed.substring(eq + 1).trim();
            }
        }
        return "";
    }

    static boolean hasAuthCookie(String cookieHeader) {
        return !extractAuthCookieValue(cookieHeader).isEmpty();
    }

    /** Hashes ONLY the hatch_sess session cookie so telemetry/WAF cookie rotation never invalidates grants. */
    static String cookieFingerprint(String cookieHeader) {
        String sess = extractAuthCookieValue(cookieHeader);
        if (sess.isEmpty()) return "";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(sess.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b & 0xFF));
            return sb.toString();
        } catch (GeneralSecurityException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** Matches muse.ai web client JSON.stringify([gatewayUrl, vmName]) without Android org.json escaping '/'. */
    static String canonicalTargetKey(GatewayCreds creds) {
        return "[" + jsonStringLiteral(creds.gatewayUrl) + "," + jsonStringLiteral(creds.vmName) + "]";
    }

    private static String jsonStringLiteral(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /** Verify that a page's {@code tr.targetKey} identifies the same VM as {@code creds}. */
    static boolean matchesTarget(GatewayCreds creds, String pageTargetKey) {
        if (creds == null || pageTargetKey == null || pageTargetKey.trim().isEmpty()) return false;
        String trimmed = pageTargetKey.trim();
        if (trimmed.equals(canonicalTargetKey(creds))) return true;
        Set<String> credIds = new LinkedHashSet<>();
        addVmIdentifiers(credIds, creds.vmId);
        addVmIdentifiers(credIds, creds.vmName);
        addVmIdentifiers(credIds, creds.gatewayUrl);
        Set<String> pageIds = new LinkedHashSet<>();
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            try {
                JSONArray arr = new JSONArray(trimmed);
                for (int i = 0; i < arr.length(); i++) {
                    if (arr.opt(i) instanceof String s) addVmIdentifiers(pageIds, s);
                }
            } catch (JSONException ignored) {}
        }
        addVmIdentifiers(pageIds, trimmed);
        for (String id : pageIds) {
            if (credIds.contains(id)) return true;
        }
        return false;
    }

    private static void addVmIdentifiers(Set<String> out, String raw) {
        if (raw == null) return;
        String s = raw.trim();
        if (s.isEmpty()) return;
        String low = s.toLowerCase(Locale.ROOT);
        if (UUID_SUBDOMAIN.matcher(low).matches()) {
            out.add(low);
            return;
        }
        String candidateUrl = low.contains("://") ? s : "https://" + s;
        String httpUrl = candidateUrl.replaceFirst("(?i)^wss://", "https://").replaceFirst("(?i)^ws://", "http://");
        HttpUrl parsed = HttpUrl.parse(httpUrl);
        if (parsed != null && parsed.host() != null) {
            String host = parsed.host().toLowerCase(Locale.ROOT);
            for (String suffix : new String[]{".test-only.metaaivm.com", ".metaaivm.com"}) {
                if (host.endsWith(suffix)) {
                    String prefix = host.substring(0, host.length() - suffix.length());
                    if (!prefix.isEmpty() && !prefix.contains(".")) out.add(prefix);
                }
            }
            if (!"hatch.metaaivm.com".equals(host) && host.contains(".")) {
                out.add("host:" + host);
            }
        }
        if (!s.contains("/") && !s.contains(":") && !s.contains(" ") && s.length() <= 128) {
            out.add(low);
        }
    }

    void resetConnections() {
        proxyPool.resetConnections();
    }

    void clearCredsCache() {
        credsCache.clear();
    }

    void evictCreds(long accountId) {
        String prefix = accountId + "|";
        credsCache.keySet().removeIf(k -> k.startsWith(prefix));
    }

    void shutdown() {
        if (!closed.compareAndSet(false, true)) return;
        credsCache.clear();
        proxyPool.shutdown();
        ioExecutor.shutdownNow();
    }

    private String credsCacheKey(long accountId, String cookieHeader, String proxyUrl) {
        String normProxy = proxyUrl == null ? "" : proxyUrl.trim();
        return accountId + "|" + cookieFingerprint(cookieHeader) + "|" + normProxy;
    }

    GatewayCreds getOrFetchCredentials(long accountId, String cookieHeader, String proxyUrl,
                                       boolean forceRefresh, BooleanSupplier cancelled) throws IOException {
        if (closed.get() || cancelled.getAsBoolean()) throw new GatewayException("Cancelled");
        if (!hasAuthCookie(cookieHeader)) throw new AuthExpiredException("Missing hatch_sess cookie");
        String key = credsCacheKey(accountId, cookieHeader, proxyUrl);
        if (!forceRefresh) {
            GatewayCreds cached = credsCache.get(key);
            if (cached != null && monotonicClock.getAsLong() < cached.expiresAtMs) return cached;
        }
        credsCache.remove(key);
        long t0 = monotonicClock.getAsLong();
        GatewayCreds fresh = fetchCredentials(accountId, cookieHeader, proxyUrl, cancelled);
        if (!closed.get()) {
            credsCache.put(key, fresh);
        }
        MuseL3Log.i("bootstrap acct=" + accountId + " ok ms=" + (monotonicClock.getAsLong() - t0)
                + " hasNotary=" + (fresh.notaryToken != null));
        return fresh;
    }

    GatewayCreds fetchCredentials(String cookieHeader, String proxyUrl, BooleanSupplier cancelled) throws IOException {
        return fetchCredentials(0L, cookieHeader, proxyUrl, cancelled);
    }

    GatewayCreds fetchCredentials(long accountId, String cookieHeader, String proxyUrl, BooleanSupplier cancelled)
            throws IOException {
        if (!hasAuthCookie(cookieHeader)) throw new AuthExpiredException("Missing hatch_sess cookie");
        OkHttpClient http = proxyPool.clientFor(proxyUrl);

        // Step 1: Discover and wake VM if sleeping.
        String vmId = null;
        String vmName = null;
        String gatewayUrl = null;
        long deadline = monotonicClock.getAsLong() + 25_000L;
        IOException lastError = null;
        boolean saw403 = false;

        for (int round = 0; round < 6; round++) {
            checkCancelled(cancelled);
            if (monotonicClock.getAsLong() >= deadline) break;

            for (String vmType : new String[]{"standard", "hatch_vm"}) {
                checkCancelled(cancelled);
                try {
                    HttpReply r = postMuseJson(http, "/api/hatch/lease-vm", cookieHeader, null,
                            new JSONObject().put("vmType", vmType), 10_000, cancelled);
                    if (r.code == 401) throw new AuthExpiredException("Muse login expired (HTTP 401)");
                    if (r.code == 403) {
                        saw403 = true;
                        MuseL3Log.w("lease-vm acct=" + accountId + " vmType=" + vmType
                                + " http=403 waf=" + isWafHtml(r.bodyText));
                        lastError = new GatewayException("Muse lease-vm HTTP 403", 403);
                        continue;
                    }
                    if (r.code >= 200 && r.code < 300) {
                        JSONObject json = parseJsonObjectOrNull(r.bodyText);
                        if (json != null) {
                            String status = json.optString("status", "").trim();
                            String gw = json.optString("gatewayUrl", "").trim();
                            String name = json.optString("vmName", "").trim();
                            String id = json.optString("vmId", "").trim();
                            if (id.isEmpty()) id = name;
                            if (name.isEmpty()) name = id;
                            if ("assigned".equals(status) && !gw.isEmpty() && !id.isEmpty()) {
                                vmId = id;
                                vmName = name;
                                gatewayUrl = gw;
                                break;
                            }
                            MuseL3Log.i("lease-vm acct=" + accountId + " round=" + round + " vmType=" + vmType
                                    + " http=" + r.code + " status=" + status);
                            if (FATAL_VM_STATUSES.contains(status.toLowerCase(Locale.ROOT))) {
                                throw new GatewayException("Muse VM unavailable: " + status);
                            }
                        }
                    } else {
                        MuseL3Log.w("lease-vm acct=" + accountId + " round=" + round + " vmType=" + vmType
                                + " http=" + r.code);
                    }
                } catch (AuthExpiredException auth) {
                    throw auth;
                } catch (JSONException ignored) {
                } catch (IOException err) {
                    lastError = err;
                }
            }
            if (vmId != null) break;

            // Fallback: GET /api/session fast path.
            try {
                checkCancelled(cancelled);
                HttpReply s = getMuse(http, "/api/session", cookieHeader, 8_000, cancelled);
                if (s.code == 401) throw new AuthExpiredException("Muse login expired (HTTP 401)");
                if (s.code == 403) {
                    saw403 = true;
                    MuseL3Log.w("session acct=" + accountId + " http=403 waf=" + isWafHtml(s.bodyText));
                    lastError = new GatewayException("Muse session HTTP 403", 403);
                } else if (s.code >= 200 && s.code < 300) {
                    JSONObject json = parseJsonObjectOrNull(s.bodyText);
                    if (json != null) {
                        String id = json.optString("vm_id", "").trim();
                        if (!id.isEmpty()) {
                            vmId = id;
                            vmName = json.optString("vm_name", "").trim();
                            if (vmName.isEmpty()) vmName = id;
                            gatewayUrl = json.optString("gateway_url", "").trim();
                            if (gatewayUrl.isEmpty()) gatewayUrl = "wss://" + vmId + ".metaaivm.com/";
                            break;
                        }
                    }
                } else {
                    MuseL3Log.w("session acct=" + accountId + " round=" + round + " http=" + s.code);
                }
            } catch (AuthExpiredException auth) {
                throw auth;
            } catch (IOException err) {
                lastError = err;
            }

            if (round < 5 && monotonicClock.getAsLong() < deadline) {
                bestEffortWakeVm(http, cookieHeader, null, null, round, cancelled);
                sleepInterruptible(Math.min(1_500L, Math.max(100L, deadline - monotonicClock.getAsLong())), cancelled);
            }
        }

        if (vmId == null || gatewayUrl == null) {
            if (saw403 && !isSessionStillAuthenticated(cookieHeader, proxyUrl, cancelled)) {
                throw new AuthExpiredException("Muse login expired (HTTP 403)");
            }
            if (lastError != null) throw lastError;
            throw new GatewayException("Muse VM not assigned");
        }

        // Step 2: Check auth / obtain optional Bearer access_token.
        String accessToken = null;
        try {
            checkCancelled(cancelled);
            HttpReply check = postMuseJson(http, "/api/auth/check", cookieHeader, null, new JSONObject(), 8_000, cancelled);
            checkAuthStatus(check.code, check.bodyText);
            if (check.code >= 200 && check.code < 300) {
                JSONObject json = parseJsonObjectOrNull(check.bodyText);
                if (json != null) {
                    if (Boolean.FALSE.equals(json.opt("ok"))) {
                        throw new AuthExpiredException("Muse session not logged in");
                    }
                    String tok = json.optString("access_token", "").trim();
                    if (!tok.isEmpty()) accessToken = tok;
                }
            }
        } catch (AuthExpiredException auth) {
            throw auth;
        } catch (IOException ignored) {
            // /api/hatch/token can still succeed with Cookie alone.
        }

        // Step 3: Obtain gateway auth_token (+ optional notary_token).
        checkCancelled(cancelled);
        JSONObject tokenReq;
        try {
            tokenReq = new JSONObject().put("vmAddress", gatewayUrl).put("vmName", vmName);
        } catch (JSONException impossible) {
            throw new AssertionError(impossible);
        }
        HttpReply tokResp = postMuseJson(http, "/api/hatch/token", cookieHeader, accessToken, tokenReq, 12_000, cancelled);
        checkAuthStatus(tokResp.code, tokResp.bodyText);
        if (tokResp.code < 200 || tokResp.code >= 300) {
            throw new GatewayException("Token request failed", tokResp.code);
        }
        JSONObject tokJson = parseJsonObjectOrNull(tokResp.bodyText);
        String authToken = tokJson != null ? tokJson.optString("token", "").trim() : "";
        if (authToken.isEmpty()) throw new GatewayException("Missing gateway token");

        String notaryToken = tokJson.optString("notary_token", "").trim();
        if (notaryToken.isEmpty()) notaryToken = tokJson.optString("notaryToken", "").trim();
        if (notaryToken.isEmpty()) {
            try {
                checkCancelled(cancelled);
                HttpReply nr = postMuseJson(http, "/api/hatch/noise-notary-token", cookieHeader, accessToken,
                        new JSONObject().put("vmName", vmName), 8_000, cancelled);
                if (nr.code >= 200 && nr.code < 300) {
                    JSONObject nj = parseJsonObjectOrNull(nr.bodyText);
                    if (nj != null) {
                        String nt = nj.optString("notaryToken", "").trim();
                        if (nt.isEmpty()) nt = nj.optString("notary_token", "").trim();
                        if (!nt.isEmpty()) notaryToken = nt;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (notaryToken.startsWith("delegation.")) {
            MuseL3Log.i("bootstrap acct=" + accountId + " cvm=delegation_notary");
            throw new UnsupportedVmException("Confidential VM requires WebView attestation");
        }

        return new GatewayCreds(vmId, vmName, gatewayUrl, authToken,
                notaryToken.isEmpty() ? null : notaryToken, accessToken,
                monotonicClock.getAsLong() + CREDS_CACHE_TTL_MS);
    }

    private void bestEffortWakeVm(OkHttpClient http, String cookieHeader, String accessToken,
                                  String vmId, int retryCount, BooleanSupplier cancelled) {
        try {
            JSONObject body = new JSONObject().put("retry_count", retryCount);
            if (vmId != null && !vmId.isEmpty()) body.put("vm_id", vmId);
            postMuseJson(http, "/api/hatch/vm/wake", cookieHeader, accessToken, body, 4_000, cancelled);
        } catch (Exception ignored) {
        }
    }

    boolean isSessionStillAuthenticated(String cookieHeader, String proxyUrl, BooleanSupplier cancelled) {
        if (!hasAuthCookie(cookieHeader)) return false;
        try {
            OkHttpClient http = proxyPool.clientFor(proxyUrl);
            HttpReply check = postMuseJson(http, "/api/auth/check", cookieHeader, null, new JSONObject(), 5_000, cancelled);
            if (check.code == 401) return false;
            if (check.code == 403) return isWafHtml(check.bodyText);
            if (check.code >= 200 && check.code < 300) {
                JSONObject json = parseJsonObjectOrNull(check.bodyText);
                return json == null || !Boolean.FALSE.equals(json.opt("ok"));
            }
            return true; // Transient server error is not proof of auth expiry.
        } catch (IOException transientError) {
            return true;
        }
    }

    String resolveNoiseWsUrl(GatewayCreds creds, boolean useFallback) throws IOException {
        String base = useFallback ? fallbackNoiseWsUrl : normalizeGatewayToNoiseUrl(creds.gatewayUrl);
        if (base == null) base = fallbackNoiseWsUrl;
        String httpForm = base.replaceFirst("(?i)^wss://", "https://").replaceFirst("(?i)^ws://", "http://");
        HttpUrl parsed = HttpUrl.parse(httpForm);
        if (parsed == null || !isAllowedGatewayHost(parsed.host(), parsed.isHttps())) {
            throw new GatewayException("Disallowed gateway host");
        }
        HttpUrl.Builder builder = parsed.newBuilder()
                .query(null)
                .addQueryParameter("vm_id", creds.vmId)
                .addQueryParameter("auth_token", creds.authToken);
        if (creds.notaryToken != null && !creds.notaryToken.isEmpty()) {
            builder.addQueryParameter("notary_token", creds.notaryToken);
        }
        builder.addQueryParameter("app_id", HATCH_APP_ID)
                .addQueryParameter("request_id", UUID.randomUUID().toString());
        String built = builder.build().toString();
        return parsed.isHttps()
                ? built.replaceFirst("^https://", "wss://")
                : built.replaceFirst("^http://", "ws://");
    }

    private String normalizeGatewayToNoiseUrl(String gatewayUrl) {
        if (gatewayUrl == null) return null;
        String trimmed = gatewayUrl.trim();
        if (trimmed.isEmpty()) return null;
        String normalized;
        if (trimmed.startsWith("wss://") || trimmed.startsWith("ws://")) normalized = trimmed;
        else if (trimmed.startsWith("https://")) normalized = "wss://" + trimmed.substring("https://".length());
        else if (trimmed.startsWith("http://")) normalized = "ws://" + trimmed.substring("http://".length());
        else if (trimmed.contains(".")) normalized = "wss://" + trimmed;
        else return null;

        String httpForm = normalized.replaceFirst("(?i)^wss://", "https://").replaceFirst("(?i)^ws://", "http://");
        HttpUrl parsed = HttpUrl.parse(httpForm);
        if (parsed == null || !isAllowedGatewayHost(parsed.host(), parsed.isHttps())) return null;
        String path = parsed.encodedPath();
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        String nextPath = path.endsWith("/v1/noise") ? path : "/v1/noise";
        HttpUrl rebuilt = parsed.newBuilder().encodedPath(nextPath).query(null).fragment(null).build();
        return parsed.isHttps()
                ? rebuilt.toString().replaceFirst("^https://", "wss://")
                : rebuilt.toString().replaceFirst("^http://", "ws://");
    }

    private boolean isAllowedGatewayHost(String host, boolean https) {
        if (host == null || host.isEmpty()) return false;
        String low = host.toLowerCase(Locale.ROOT);
        if (allowedTestHost != null && low.equals(allowedTestHost)) return true;
        if (!https) return false;
        return "hatch.metaaivm.com".equals(low)
                || low.endsWith(".metaaivm.com")
                || low.endsWith(".muse.ai")
                || low.endsWith(".meta.ai");
    }

    /** Create a lazy, persistent Noise-XX approval channel bound to one account and target. */
    NativeApprovalClient.Channel openChannel(long accountId, String expectedTarget,
                                             java.util.function.Supplier<String> cookieSupplier,
                                             java.util.function.Supplier<String> proxySupplier,
                                             Runnable onAuthExpired,
                                             Runnable onUnsupportedVm) {
        return openChannel(accountId, expectedTarget, cookieSupplier, proxySupplier,
                onAuthExpired, onUnsupportedVm, null);
    }

    NativeApprovalClient.Channel openChannel(long accountId, String expectedTarget,
                                             java.util.function.Supplier<String> cookieSupplier,
                                             java.util.function.Supplier<String> proxySupplier,
                                             Runnable onAuthExpired,
                                             Runnable onUnsupportedVm,
                                             Runnable onTargetChanged) {
        return new MuseApprovalChannel(accountId, expectedTarget, cookieSupplier, proxySupplier,
                onAuthExpired, onUnsupportedVm, onTargetChanged);
    }

    private final class MuseApprovalChannel implements NativeApprovalClient.Channel {
        private final long accountId;
        private final String target;
        private final java.util.function.Supplier<String> cookieSupplier;
        private final java.util.function.Supplier<String> proxySupplier;
        private final Runnable onAuthExpired;
        private final Runnable onUnsupportedVm;
        private final Runnable onTargetChanged;
        private final AtomicBoolean channelClosed = new AtomicBoolean(false);
        private final Object sessionLock = new Object();
        private final Map<String, Long> revisionsByApprovalId = new ConcurrentHashMap<>();
        private MuseNoiseSession session;
        private boolean inFlight;

        MuseApprovalChannel(long accountId, String target,
                            java.util.function.Supplier<String> cookieSupplier,
                            java.util.function.Supplier<String> proxySupplier,
                            Runnable onAuthExpired,
                            Runnable onUnsupportedVm,
                            Runnable onTargetChanged) {
            this.accountId = accountId;
            this.target = target;
            this.cookieSupplier = cookieSupplier;
            this.proxySupplier = proxySupplier;
            this.onAuthExpired = onAuthExpired;
            this.onUnsupportedVm = onUnsupportedVm;
            this.onTargetChanged = onTargetChanged;
        }

        @Override
        public void request(String method, JSONObject params, String expectedTarget,
                            Consumer<NativeApprovalClient.Reply> result) {
            boolean read = "egress.approvals".equals(method) && params != null && params.length() == 0;
            boolean write = "egress.approval.decide".equals(method) && params != null
                    && NativeApprovalPolicy.isOneTimePayload(params);
            if (channelClosed.get() || !target.equals(expectedTarget) || !(read || write)) {
                throw new IllegalStateException("Invalid Muse native approval request");
            }
            synchronized (sessionLock) {
                if (inFlight) throw new IllegalStateException("Concurrent approval request on single channel");
                inFlight = true;
            }
            String cookie = cookieSupplier.get();
            String proxy = proxySupplier.get();
            JSONObject paramsCopy;
            try {
                paramsCopy = new JSONObject(params.toString());
            } catch (JSONException invalid) {
                synchronized (sessionLock) { inFlight = false; }
                throw new IllegalArgumentException("Invalid approval payload");
            }
            ioExecutor.execute(() -> {
                NativeApprovalClient.Reply reply = null;
                boolean authExpired = false;
                boolean unsupportedVm = false;
                boolean targetChanged = false;
                long t0 = monotonicClock.getAsLong();
                try {
                    if (!channelClosed.get()) {
                        reply = read
                                ? executeRead(cookie, proxy)
                                : executeWrite(cookie, proxy, paramsCopy);
                    }
                } catch (AuthExpiredException expired) {
                    authExpired = true;
                    MuseL3Log.w("rpc acct=" + accountId + " method=" + method + " authExpired ms="
                            + (monotonicClock.getAsLong() - t0));
                    evictCreds(accountId);
                    closeSession();
                } catch (UnsupportedVmException cvm) {
                    unsupportedVm = true;
                    MuseL3Log.i("rpc acct=" + accountId + " method=" + method + " cvmFallback ms="
                            + (monotonicClock.getAsLong() - t0));
                    evictCreds(accountId);
                    closeSession();
                } catch (TargetChangedException changed) {
                    targetChanged = true;
                    MuseL3Log.w("rpc acct=" + accountId + " method=" + method + " targetChanged ms="
                            + (monotonicClock.getAsLong() - t0));
                    evictCreds(accountId);
                    closeSession();
                } catch (Exception failure) {
                    int httpCode = failure instanceof GatewayException ge ? ge.httpStatus : -1;
                    MuseL3Log.w("rpc acct=" + accountId + " method=" + method + " err="
                            + failure.getClass().getSimpleName() + " http=" + httpCode
                            + " ms=" + (monotonicClock.getAsLong() - t0));
                    if (failure instanceof GatewayException ge && isRetryableStatus(ge.httpStatus)) {
                        evictCreds(accountId);
                    }
                    closeSession();
                } finally {
                    synchronized (sessionLock) { inFlight = false; }
                }
                final NativeApprovalClient.Reply finalReply = reply;
                final boolean finalAuthExpired = authExpired;
                final boolean finalUnsupportedVm = unsupportedVm;
                final boolean finalTargetChanged = targetChanged;
                post.accept(() -> {
                    if (channelClosed.get()) return;
                    if (finalAuthExpired && onAuthExpired != null) onAuthExpired.run();
                    else if (finalUnsupportedVm && onUnsupportedVm != null) onUnsupportedVm.run();
                    else if (finalTargetChanged && onTargetChanged != null) onTargetChanged.run();
                    if (!channelClosed.get()) {
                        result.accept((finalAuthExpired || finalUnsupportedVm || finalTargetChanged) ? null : finalReply);
                    }
                });
            });
        }

        private NativeApprovalClient.Reply executeRead(String cookie, String proxy) throws IOException {
            long t0 = monotonicClock.getAsLong();
            MuseNoiseSession live = ensureSession(cookie, proxy);
            UnaryResponse resp = live.unaryCall(MuseNoiseProtobuf.SERVICE_SENTINEL, "GET", "/approvals", null, 7_000L);
            if (resp.status == 401 || resp.status == 403) {
                MuseL3Log.w("sentinel-read acct=" + accountId + " http=" + resp.status);
                verifyAuthOrThrow(live, cookie, proxy, resp.status);
                throw new GatewayException("Sentinel unavailable", resp.status);
            }
            if (resp.status < 200 || resp.status >= 300) {
                MuseL3Log.w("sentinel-read acct=" + accountId + " http=" + resp.status);
                throw new GatewayException("Sentinel GET /approvals failed", resp.status);
            }
            JSONObject raw = parseJsonObject(resp.body, MAX_APPROVALS_BYTES);
            Map<String, Long> freshRevisions = new HashMap<>();
            boolean extended = isExtendedApprovalsEnabled();
            JSONObject normalized = normalizeSentinelApprovals(raw, wallClock.getAsLong(), freshRevisions, extended);
            if (normalized == null) {
                JSONObject resObj = raw.optJSONObject("result");
                MuseL3Log.w("sentinel-read acct=" + accountId + " rejected reason="
                        + diagnoseRejectReason(raw)
                        + " rawKeys=" + keyTypesSummary(raw)
                        + " resultKeys=" + keyTypesSummary(resObj));
                throw new GatewayException("Malformed or partial Sentinel approval snapshot");
            }
            JSONArray rows = normalized.optJSONArray("pending_approvals");
            int count = rows != null ? rows.length() : 0;
            if (count > 0) {
                MuseL3Log.i("sentinel-read acct=" + accountId + " ok rows=" + count
                        + " ms=" + (monotonicClock.getAsLong() - t0) + " keys=" + keyTypesSummary(raw));
            }
            revisionsByApprovalId.clear();
            revisionsByApprovalId.putAll(freshRevisions);
            return new NativeApprovalClient.Reply(target, normalized);
        }

        private NativeApprovalClient.Reply executeWrite(String cookie, String proxy, JSONObject params) throws IOException {
            Object rawId = params.opt("approval_id");
            String idStr = rawId == null ? "" : String.valueOf(rawId).trim();
            if (!isSafeApprovalIdSegment(idStr)) throw new GatewayException("Invalid approval_id");
            MuseNoiseSession live = ensureSession(cookie, proxy);
            Long rev = revisionsByApprovalId.get(idStr);
            UnaryResponse resp = sendDecide(live, idStr, rawId, rev);
            if (resp.status == 409) {
                // Revision conflict: re-read snapshot once before deciding.
                UnaryResponse reread = live.unaryCall(MuseNoiseProtobuf.SERVICE_SENTINEL, "GET", "/approvals", null, 5_000L);
                if (reread.status >= 200 && reread.status < 300) {
                    Map<String, Long> freshRevs = new HashMap<>();
                    boolean extended = isExtendedApprovalsEnabled();
                    JSONObject norm = normalizeSentinelApprovals(
                            parseJsonObject(reread.body, MAX_APPROVALS_BYTES), wallClock.getAsLong(), freshRevs, extended);
                    if (norm != null) {
                        revisionsByApprovalId.clear();
                        revisionsByApprovalId.putAll(freshRevs);
                        Map<String, JSONObject> pending = NativeApprovalPolicy.pending(norm);
                        if (pending != null && !pending.containsKey(idStr)) {
                            return okReply();
                        }
                        if (pending != null && pending.containsKey(idStr)
                                && NativeApprovalPolicy.decision(pending.get(idStr), extended) != null) {
                            resp = sendDecide(live, idStr, rawId, freshRevs.get(idStr));
                        }
                    }
                }
            }
            if (resp.status == 401 || resp.status == 403) {
                verifyAuthOrThrow(live, cookie, proxy, resp.status);
                throw new GatewayException("Sentinel decide denied", resp.status);
            }
            if (resp.status == 404 || resp.status == 410) {
                // Already resolved on the server.
                return okReply();
            }
            if (resp.status < 200 || resp.status >= 300) {
                throw new GatewayException("Sentinel decide failed", resp.status);
            }
            if (resp.body.length > 0) {
                JSONObject json = parseJsonObject(resp.body, MAX_BOOTSTRAP_BYTES);
                JSONObject inner = json.optJSONObject("approval");
                if (Boolean.FALSE.equals(json.opt("ok"))
                        || Boolean.FALSE.equals(json.opt("success"))
                        || !json.isNull("error")
                        || (inner != null && Boolean.FALSE.equals(inner.opt("ok")))) {
                    throw new GatewayException("Sentinel rejected approval decision");
                }
            }
            return okReply();
        }

        private UnaryResponse sendDecide(MuseNoiseSession live, String idStr, Object rawId, Long revision)
                throws IOException {
            JSONObject body;
            try {
                body = new JSONObject()
                        .put("approval_id", rawId)
                        .put("decision", "allow_once")
                        .put("notification_channel", "ui");
                if (revision != null && revision >= 0L) {
                    body.put("expected_message_revision", revision);
                }
            } catch (JSONException impossible) {
                throw new AssertionError(impossible);
            }
            String path = "/approvals/" + urlEncodePathSegment(idStr) + "/decide";
            return live.unaryCall(MuseNoiseProtobuf.SERVICE_SENTINEL, "POST", path,
                    body.toString().getBytes(StandardCharsets.UTF_8), 7_000L);
        }

        private void verifyAuthOrThrow(MuseNoiseSession live, String cookie, String proxy, int sentinelStatus)
                throws AuthExpiredException {
            // Sentinel is an optional VM service: confirm auth expiry via daemon or /api/auth/check.
            try {
                UnaryResponse check = live.unaryCall(MuseNoiseProtobuf.SERVICE_DAEMON, "GET",
                        "/chat/unread-count", null, 3_000L);
                if (check.status == 401 || check.status == 403) {
                    throw new AuthExpiredException("Muse daemon session expired");
                }
                if (check.status >= 200 && check.status < 300) {
                    return; // Core daemon session is valid; Sentinel itself returned 401/403.
                }
            } catch (AuthExpiredException auth) {
                throw auth;
            } catch (IOException ignored) {
            }
            if (!isSessionStillAuthenticated(cookie, proxy, channelClosed::get)) {
                throw new AuthExpiredException("Muse session expired (HTTP " + sentinelStatus + ")");
            }
        }

        private NativeApprovalClient.Reply okReply() {
            try {
                return new NativeApprovalClient.Reply(target, new JSONObject().put("ok", true));
            } catch (JSONException impossible) {
                throw new AssertionError(impossible);
            }
        }

        private MuseNoiseSession ensureSession(String cookie, String proxy) throws IOException {
            synchronized (sessionLock) {
                if (session != null && session.isOpen()) return session;
                if (session != null) {
                    session.close();
                    session = null;
                }
            }
            BooleanSupplier cancelled = () -> channelClosed.get() || closed.get();
            OkHttpClient http = proxyPool.clientFor(proxy);
            IOException lastErr = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                checkCancelled(cancelled);
                GatewayCreds creds = getOrFetchCredentials(accountId, cookie, proxy, attempt > 0, cancelled);
                if (!matchesTarget(creds, target)) {
                    throw new TargetChangedException("Muse VM target changed");
                }
                boolean useFallback = (allowedTestHost == null) ? (attempt == 0) : (attempt > 0);
                String wsUrl = resolveNoiseWsUrl(creds, useFallback);
                MuseNoiseSession candidate = new MuseNoiseSession(http, wsUrl);
                long ct0 = monotonicClock.getAsLong();
                try {
                    candidate.connect(12_000L, cancelled);
                    MuseL3Log.i("noise-connect acct=" + accountId + " ok attempt=" + attempt
                            + " fallback=" + useFallback + " ms=" + (monotonicClock.getAsLong() - ct0));
                    synchronized (sessionLock) {
                        if (channelClosed.get()) {
                            candidate.close();
                            throw new GatewayException("Channel closed during connect");
                        }
                        session = candidate;
                    }
                    return candidate;
                } catch (UnsupportedVmException cvm) {
                    candidate.close();
                    throw cvm;
                } catch (GatewayException err) {
                    candidate.close();
                    lastErr = err;
                    MuseL3Log.w("noise-connect acct=" + accountId + " fail attempt=" + attempt
                            + " fallback=" + useFallback + " http=" + err.httpStatus
                            + " err=" + err.getClass().getSimpleName() + " ms=" + (monotonicClock.getAsLong() - ct0));
                    if (err.httpStatus == 401 || err.httpStatus == 403) {
                        evictCreds(accountId);
                        if (!isSessionStillAuthenticated(cookie, proxy, cancelled)) {
                            throw new AuthExpiredException("Muse gateway rejected auth");
                        }
                        continue;
                    }
                    if (isRetryableStatus(err.httpStatus) && attempt == 0) {
                        bestEffortWakeVm(http, cookie, creds.accessToken, creds.vmId, 0, cancelled);
                        evictCreds(accountId);
                        sleepInterruptible(1_000L, cancelled);
                        continue;
                    }
                } catch (IOException err) {
                    candidate.close();
                    lastErr = err;
                    MuseL3Log.w("noise-connect acct=" + accountId + " iofail attempt=" + attempt
                            + " fallback=" + useFallback + " err=" + err.getClass().getSimpleName()
                            + " ms=" + (monotonicClock.getAsLong() - ct0));
                }
            }
            throw lastErr != null ? lastErr : new GatewayException("Unable to open Muse Noise session");
        }

        private void closeSession() {
            MuseNoiseSession old;
            synchronized (sessionLock) {
                old = session;
                session = null;
            }
            if (old != null) old.close();
        }

        @Override
        public void close() {
            channelClosed.set(true);
            closeSession();
        }
    }

    private record UnaryResponse(int status, byte[] body) {}

    /** Persistent WebSocket + Noise_XX_25519_AESGCM_SHA256 multiplexed unary session. */
    private static final class MuseNoiseSession {
        private final OkHttpClient client;
        private final String wsUrl;
        private final Object sendLock = new Object();
        private final AtomicLong nextStreamId = new AtomicLong(2L);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final CompletableFuture<Void> handshakeDone = new CompletableFuture<>();
        private final Map<Long, InFlightStream> streams = new ConcurrentHashMap<>();
        private final MuseNoiseProtobuf.Reassembler reassembler = new MuseNoiseProtobuf.Reassembler();
        private volatile WebSocket webSocket;
        private volatile NoiseXXCrypto.Transport transport;
        private NoiseXXCrypto.Handshake handshake;

        private static final class InFlightStream {
            final CompletableFuture<UnaryResponse> future = new CompletableFuture<>();
            final ByteArrayOutputStream body = new ByteArrayOutputStream();
            int status = -1;
        }

        MuseNoiseSession(OkHttpClient client, String wsUrl) {
            this.client = client;
            this.wsUrl = wsUrl;
        }

        boolean isOpen() {
            return !closed.get() && transport != null && webSocket != null;
        }

        void connect(long timeoutMs, BooleanSupplier cancelled) throws IOException {
            try {
                handshake = NoiseXXCrypto.Handshake.initiator(NoiseXXCrypto.generateKeyPair());
            } catch (GeneralSecurityException e) {
                throw new GatewayException("Noise init failed");
            }
            Request req = new Request.Builder()
                    .url(wsUrl)
                    .header("Origin", DEFAULT_MUSE_ORIGIN)
                    .header("User-Agent", USER_AGENT)
                    .build();
            webSocket = client.newWebSocket(req, new WebSocketListener() {
                @Override
                public void onOpen(WebSocket ws, Response response) {
                    try {
                        byte[] msg1 = handshake.writeMessage(new byte[0]);
                        if (!ws.send(ByteString.of(msg1))) {
                            failAll(new GatewayException("Noise msg1 send failed"));
                        }
                    } catch (GeneralSecurityException e) {
                        failAll(new GatewayException("Noise msg1 failed"));
                    }
                }

                @Override
                public void onMessage(WebSocket ws, ByteString bytes) {
                    if (closed.get()) return;
                    byte[] data = bytes.toByteArray();
                    if (transport == null) {
                        handleHandshakeMsg2(ws, data);
                    } else {
                        handleTransportMessage(data);
                    }
                }

                @Override
                public void onClosing(WebSocket ws, int code, String reason) {
                    ws.close(1000, null);
                    failAll(new GatewayException("Muse Noise WebSocket closing (" + code + ")"));
                }

                @Override
                public void onClosed(WebSocket ws, int code, String reason) {
                    failAll(new GatewayException("Muse Noise WebSocket closed (" + code + ")"));
                }

                @Override
                public void onFailure(WebSocket ws, Throwable t, Response response) {
                    int code = response != null ? response.code() : -1;
                    // Never embed Throwable message directly if it might echo the WS URL/auth_token.
                    String msg = code > 0 ? ("Muse Noise WebSocket HTTP " + code) : "Muse Noise WebSocket failed";
                    failAll(new GatewayException(msg, code));
                }
            });

            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            while (true) {
                if (cancelled.getAsBoolean()) {
                    close();
                    throw new GatewayException("Cancelled");
                }
                long remMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remMs <= 0) {
                    close();
                    throw new GatewayException("Muse Noise handshake timed out");
                }
                try {
                    handshakeDone.get(Math.min(250L, remMs), TimeUnit.MILLISECONDS);
                    return;
                } catch (TimeoutException waiting) {
                    // Poll cancellation periodically.
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    close();
                    throw new GatewayException("Interrupted");
                } catch (ExecutionException ee) {
                    close();
                    Throwable cause = ee.getCause();
                    if (cause instanceof IOException ioe) throw ioe;
                    throw new GatewayException("Muse Noise handshake failed");
                }
            }
        }

        private void handleHandshakeMsg2(WebSocket ws, byte[] msg2) {
            try {
                byte[] payload2 = handshake.readMessage(msg2);
                if (containsAscii(payload2, "confidential")) {
                    failAll(new UnsupportedVmException("Confidential VM requires WebView"));
                    return;
                }
                byte[] msg3 = handshake.writeMessage(new byte[0]);
                if (!ws.send(ByteString.of(msg3))) {
                    failAll(new GatewayException("Noise msg3 send failed"));
                    return;
                }
                transport = handshake.split();
                handshake = null;
                handshakeDone.complete(null);
            } catch (GeneralSecurityException e) {
                failAll(new GatewayException("Noise handshake verification failed"));
            }
        }

        private void handleTransportMessage(byte[] ciphertext) {
            try {
                byte[] plain = transport.decrypt(ciphertext);
                byte[] assembled = reassembler.acceptTransportFrame(plain);
                if (assembled == null) return;
                MuseNoiseProtobuf.StreamEvent ev = MuseNoiseProtobuf.decodeServiceResponse(assembled);
                if (ev == null) return;
                InFlightStream stream = streams.get(ev.streamId);
                if (stream == null) return;
                switch (ev.kind) {
                    case RESPONSE -> {
                        stream.status = ev.status;
                        if (ev.data.length > 0) {
                            if (stream.body.size() + ev.data.length > MAX_APPROVALS_BYTES) {
                                streams.remove(ev.streamId);
                                stream.future.completeExceptionally(new GatewayException("Response exceeds limit"));
                                return;
                            }
                            stream.body.write(ev.data, 0, ev.data.length);
                        }
                        if (ev.endBody) {
                            streams.remove(ev.streamId);
                            stream.future.complete(new UnaryResponse(stream.status, stream.body.toByteArray()));
                        }
                    }
                    case BODY_CHUNK -> {
                        if (stream.status < 0) return;
                        if (ev.data.length > 0) {
                            if (stream.body.size() + ev.data.length > MAX_APPROVALS_BYTES) {
                                streams.remove(ev.streamId);
                                stream.future.completeExceptionally(new GatewayException("Response exceeds limit"));
                                return;
                            }
                            stream.body.write(ev.data, 0, ev.data.length);
                        }
                        if (ev.endBody) {
                            streams.remove(ev.streamId);
                            stream.future.complete(new UnaryResponse(stream.status, stream.body.toByteArray()));
                        }
                    }
                    case RESET -> {
                        streams.remove(ev.streamId);
                        stream.future.completeExceptionally(new GatewayException(
                                "Noise stream reset (" + ev.resetCode + ")"));
                    }
                }
            } catch (Exception e) {
                failAll(new GatewayException("Noise transport decode failed"));
            }
        }

        UnaryResponse unaryCall(int service, String verb, String path, byte[] body, long timeoutMs) throws IOException {
            if (!isOpen()) throw new GatewayException("Noise session not open");
            long sid = nextStreamId.getAndIncrement();
            InFlightStream stream = new InFlightStream();
            streams.put(sid, stream);
            try {
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("x-request-id", UUID.randomUUID().toString());
                headers.put("Accept-Encoding", "identity");
                if (!"GET".equals(verb) || (body != null && body.length > 0)) {
                    headers.put("content-type", "application/json");
                }
                List<byte[]> plainFrames = MuseNoiseProtobuf.encodeRequestFrames(sid, service, verb, path, headers, body);
                synchronized (sendLock) {
                    NoiseXXCrypto.Transport liveTransport = transport;
                    WebSocket ws = webSocket;
                    if (closed.get() || liveTransport == null || ws == null) {
                        throw new GatewayException("Noise session closed");
                    }
                    for (byte[] plain : plainFrames) {
                        byte[] ct = liveTransport.encrypt(plain);
                        if (!ws.send(ByteString.of(ct))) {
                            throw new GatewayException("Noise frame send failed");
                        }
                    }
                }
                return stream.future.get(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (GeneralSecurityException e) {
                streams.remove(sid);
                throw new GatewayException("Noise encryption failed");
            } catch (TimeoutException te) {
                streams.remove(sid);
                throw new GatewayException("Noise unary request timed out");
            } catch (InterruptedException ie) {
                streams.remove(sid);
                Thread.currentThread().interrupt();
                throw new GatewayException("Interrupted");
            } catch (ExecutionException ee) {
                streams.remove(sid);
                Throwable cause = ee.getCause();
                if (cause instanceof IOException ioe) throw ioe;
                throw new GatewayException("Noise unary request failed");
            }
        }

        private void failAll(IOException err) {
            if (!closed.compareAndSet(false, true)) return;
            handshakeDone.completeExceptionally(err);
            for (Long sid : new ArrayList<>(streams.keySet())) {
                InFlightStream s = streams.remove(sid);
                if (s != null) s.future.completeExceptionally(err);
            }
            if (handshake != null) {
                handshake.clear();
                handshake = null;
            }
            if (transport != null) {
                transport.clear();
                transport = null;
            }
            reassembler.clear();
            WebSocket ws = webSocket;
            webSocket = null;
            if (ws != null) {
                Thread closer = new Thread(() -> {
                    try { ws.cancel(); } catch (RuntimeException ignored) {}
                }, "MuseNoiseClose");
                closer.setDaemon(true);
                closer.start();
            }
        }

        void close() {
            failAll(new GatewayException("Muse Noise session closed"));
        }
    }

    /**
     * Normalize real Muse Sentinel {@code GET /approvals} wire payloads into the canonical strict
     * queue shape consumed by {@link NativeApprovalPolicy}, preserving all safety flags and
     * extracting {@code message_revision} per approval ID.
     */
    static JSONObject normalizeSentinelApprovals(JSONObject raw, long nowMs, Map<String, Long> revisionsOut) {
        return normalizeSentinelApprovals(raw, nowMs, revisionsOut, false);
    }

    static JSONObject normalizeSentinelApprovals(JSONObject raw, long nowMs,
                                                 Map<String, Long> revisionsOut,
                                                 boolean extended) {
        if (raw == null || isIncompleteEnvelope(raw)) return null;
        JSONObject container = raw.optJSONObject("result") != null ? raw.optJSONObject("result") : raw;
        if (container == null || isIncompleteEnvelope(container)) return null;

        JSONArray sourceRows = selectSentinelRows(container);
        if (sourceRows == null) return null;
        boolean pendingOnly = container.has("pending_approvals") || container.has("pending");
        // If both pending_approvals and pending alias arrays exist, index pending rows by ID so
        // any stricter/unsafe flag present only in the alias array is never ignored.
        Map<String, JSONObject> aliasById = null;
        if (container.has("pending_approvals") && container.has("pending")) {
            JSONArray aliasArr = container.optJSONArray("pending");
            if (aliasArr != null) {
                aliasById = new HashMap<>();
                for (int i = 0; i < aliasArr.length(); i++) {
                    JSONObject e = aliasArr.optJSONObject(i);
                    String k = rowIdKey(e);
                    if (k != null) {
                        JSONObject it = e.optJSONObject("approval") != null ? e.optJSONObject("approval") : e;
                        aliasById.put(k, it);
                    }
                }
            }
        }

        // Deduplicate by approval_id (newest requested_at_ms wins).
        Map<String, JSONObject> latestById = new LinkedHashMap<>();
        Map<String, Long> requestedAtById = new HashMap<>();
        for (int i = 0; i < sourceRows.length(); i++) {
            JSONObject entry = sourceRows.optJSONObject(i);
            if (entry == null) continue;
            JSONObject item = entry.optJSONObject("approval") != null ? entry.optJSONObject("approval") : entry;
            if (isResolvedOrExpired(item, entry, pendingOnly, nowMs)) continue;
            Object id = extractApprovalId(item);
            if (id == null) id = extractApprovalId(entry);
            if (id == null) return null;
            String idKey = id.toString();
            long reqAt = Math.max(0L, item.optLong("requested_at_ms", entry.optLong("requested_at_ms", 0L)));
            Long prevAt = requestedAtById.get(idKey);
            if (prevAt == null || reqAt >= prevAt) {
                latestById.put(idKey, item);
                requestedAtById.put(idKey, reqAt);
            }
        }

        JSONArray normalizedRows = new JSONArray();
        for (Map.Entry<String, JSONObject> entry : latestById.entrySet()) {
            String idKey = entry.getKey();
            JSONObject item = entry.getValue();
            Object revObj = item.opt("message_revision");
            if (revObj instanceof Integer || revObj instanceof Long) {
                long rev = ((Number) revObj).longValue();
                if (rev >= 0L && revisionsOut != null) revisionsOut.put(idKey, rev);
            }
            JSONObject aliasItem = aliasById != null ? aliasById.get(idKey) : null;
            JSONObject canonical = normalizeSentinelItem(item, aliasItem, extended);
            if (canonical == null) {
                // Fail-closed per row rather than discarding the entire queue.
                try {
                    canonical = new JSONObject()
                            .put("approval_id", extractApprovalId(item) != null ? extractApprovalId(item) : idKey)
                            .put("status", "pending")
                            .put("approval_type", "manual_only");
                } catch (JSONException ignored) {
                    return null;
                }
            }
            normalizedRows.put(canonical);
        }
        try {
            return new JSONObject().put("pending_approvals", normalizedRows);
        } catch (JSONException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String keyTypesSummary(JSONObject obj) {
        if (obj == null) return "null";
        StringBuilder sb = new StringBuilder("{");
        int n = 0;
        for (Iterator<String> it = obj.keys(); it.hasNext() && n < 16; n++) {
            String k = it.next();
            Object v = obj.opt(k);
            String t = v == null || v == JSONObject.NULL ? "null"
                    : v instanceof JSONArray a ? ("arr[" + a.length() + "]")
                    : v instanceof JSONObject ? "obj"
                    : v instanceof Boolean ? ("bool:" + v)
                    : v instanceof Number ? "num"
                    : "str";
            if (n > 0) sb.append(',');
            sb.append(k).append('=').append(t);
        }
        return sb.append('}').toString();
    }

    /**
     * Real Muse Sentinel returns both {@code pending_approvals} and its compatibility alias
     * {@code pending}. Accept that pair when both arrays agree on length and IDs; reject any
     * conflicting or ambiguous multi-field envelope.
     */
    private static JSONArray selectSentinelRows(JSONObject container) {
        if (container == null) return null;
        boolean hasPA = container.has("pending_approvals");
        boolean hasP = container.has("pending");
        boolean hasA = container.has("approvals");
        boolean hasI = container.has("items");
        int otherCount = (hasA ? 1 : 0) + (hasI ? 1 : 0);
        if ((hasPA || hasP) && otherCount > 0) return null;
        if (otherCount > 1) return null;
        if (hasPA && hasP) {
            JSONArray pa = container.optJSONArray("pending_approvals");
            JSONArray p = container.optJSONArray("pending");
            if (pa == null || p == null || !sameApprovalIdMultiset(pa, p)) return null;
            return pa;
        }
        if (hasPA) return container.optJSONArray("pending_approvals");
        if (hasP) return container.optJSONArray("pending");
        if (hasA) return container.optJSONArray("approvals");
        if (hasI) return container.optJSONArray("items");
        return null;
    }

    private static boolean sameApprovalIdMultiset(JSONArray a, JSONArray b) {
        if (a.length() != b.length()) return false;
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < a.length(); i++) {
            String key = rowIdKey(a.optJSONObject(i));
            if (key == null) return false;
            counts.put(key, counts.getOrDefault(key, 0) + 1);
        }
        for (int i = 0; i < b.length(); i++) {
            String key = rowIdKey(b.optJSONObject(i));
            if (key == null) return false;
            int rem = counts.getOrDefault(key, 0) - 1;
            if (rem < 0) return false;
            if (rem == 0) counts.remove(key);
            else counts.put(key, rem);
        }
        return counts.isEmpty();
    }

    private static String rowIdKey(JSONObject entry) {
        if (entry == null) return null;
        JSONObject item = entry.optJSONObject("approval") != null ? entry.optJSONObject("approval") : entry;
        Object id = extractApprovalId(item);
        if (id == null) id = extractApprovalId(entry);
        return id == null ? null : id.toString();
    }

    private static String diagnoseRejectReason(JSONObject raw) {
        if (raw == null) return "raw_null";
        if (isIncompleteEnvelope(raw)) return "incomplete_raw";
        JSONObject container = raw.optJSONObject("result") != null ? raw.optJSONObject("result") : raw;
        if (container == null) return "container_null";
        if (isIncompleteEnvelope(container)) return "incomplete_container";
        JSONArray sourceRows = selectSentinelRows(container);
        if (sourceRows == null) return "invalid_or_ambiguous_rows";
        for (int i = 0; i < sourceRows.length(); i++) {
            JSONObject entry = sourceRows.optJSONObject(i);
            if (entry == null) continue;
            JSONObject item = entry.optJSONObject("approval") != null ? entry.optJSONObject("approval") : entry;
            if (extractApprovalId(item) == null && extractApprovalId(entry) == null) {
                return "missing_or_conflict_id_row_" + i + "_keys=" + keyTypesSummary(item);
            }
        }
        return "other";
    }

    private static boolean isIncompleteEnvelope(JSONObject obj) {
        if (Boolean.FALSE.equals(obj.opt("ok")) || Boolean.FALSE.equals(obj.opt("success"))
                || Boolean.FALSE.equals(obj.opt("complete"))) return true;
        if (Boolean.TRUE.equals(obj.opt("partial")) || Boolean.TRUE.equals(obj.opt("truncated"))
                || Boolean.TRUE.equals(obj.opt("has_more"))) return true;
        if (!obj.isNull("error")) return true;
        // Sentinel GET /approvals returns next_cursor to paginate recent_approvals history while
        // pending_approvals contains the full active pending queue.
        boolean splitRecentHistory = obj.optJSONArray("pending_approvals") != null
                && (obj.optJSONArray("recent_approvals") != null || obj.optJSONArray("recent") != null);
        if (!obj.isNull("next_cursor") && !splitRecentHistory) {
            Object nc = obj.opt("next_cursor");
            if (!(nc instanceof String s) || !s.trim().isEmpty()) return true;
        }
        if (!obj.isNull("page_info")) {
            Object pi = obj.opt("page_info");
            if (!(pi instanceof JSONObject pObj)) return true;
            if (Boolean.TRUE.equals(pObj.opt("has_next_page"))
                    || Boolean.TRUE.equals(pObj.opt("hasNextPage"))
                    || Boolean.TRUE.equals(pObj.opt("has_more"))
                    || (!splitRecentHistory && !pObj.isNull("next_cursor")
                    && optNonEmptyString(pObj, "next_cursor") != null)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isResolvedOrExpired(JSONObject item, JSONObject outer, boolean pendingOnly, long nowMs) {
        String status = optNonEmptyString(item, "status");
        if (status == null) status = optNonEmptyString(outer, "status");
        if (status != null) {
            String low = status.toLowerCase(Locale.ROOT);
            if (TERMINAL_STATUSES.contains(low)) return true;
            if (!"pending".equals(low)) return false; // Leave non-pending/unknown to fail strict validation downstream.
        } else if (!pendingOnly) {
            return false;
        }
        if (!item.isNull("decision") || !item.isNull("decided_at") || !item.isNull("resolved_at")) return true;
        long exp = item.optLong("request_expires_at_ms", item.optLong("expires_at_ms", 0L));
        return exp > 0L && nowMs > 0L && exp <= nowMs;
    }

    private static Object extractApprovalId(JSONObject item) {
        Object id = null;
        for (String k : new String[]{"approval_id", "approvalId", "id"}) {
            if (!item.has(k) || item.isNull(k)) continue;
            Object v = item.opt(k);
            if (id != null && !id.equals(v)) return null;
            id = v;
        }
        if (id instanceof String s && !s.trim().isEmpty()) return s.trim();
        if (id instanceof Integer || id instanceof Long) {
            long n = ((Number) id).longValue();
            if (n > 0L && n <= 9_007_199_254_740_991L) return id;
        }
        return null;
    }

    private static JSONObject normalizeSentinelItem(JSONObject item, JSONObject aliasItem, boolean extended) {
        Object id = extractApprovalId(item);
        if (id == null) return null;
        try {
            JSONObject out = new JSONObject();
            out.put("approval_id", id);
            String status = optNonEmptyString(item, "status");
            if (status != null) {
                String lowStatus = status.toLowerCase(Locale.ROOT);
                out.put("status", "pending".equals(lowStatus) ? "pending" : status);
            }

            boolean isNet = isNetworkPayloadItem(item);
            String unsafeWhy = sentinelUnsafeReason(item, isNet, extended);
            if (unsafeWhy == null && aliasItem != null && aliasItem != item) {
                unsafeWhy = sentinelUnsafeReason(aliasItem, isNet || isNetworkPayloadItem(aliasItem), extended);
            }
            boolean unsafe = unsafeWhy != null;
            String classifiedType = unsafe ? "manual_only" : classifySentinelType(item, extended);

            if (Boolean.TRUE.equals(item.opt("disabled"))) out.put("disabled", true);
            if (Boolean.FALSE.equals(item.opt("enabled"))) out.put("enabled", false);
            if (Boolean.TRUE.equals(item.opt("requires_user_input"))) out.put("requires_user_input", true);

            String title = extractReadableTitle(item);
            if (title != null) out.put("title", title);
            String summary = extractReadableSummary(item);
            if (summary != null) out.put("summary", summary);
            JSONObject payloadObj = item.optJSONObject("payload");
            JSONObject networkPayload = payloadObj != null ? payloadObj.optJSONObject("network_payload") : null;
            String url = firstNonEmpty(item, "url");
            if (url == null) url = firstNonEmpty(networkPayload, "url", "request_url", "target_url");
            if (url == null) url = firstNonEmpty(payloadObj, "url", "request_url", "target_url");
            if (url != null) out.put("url", url);
            String domain = firstNonEmpty(item, "domain", "host", "hostname", "origin", "policy_subject", "destination");
            if (domain == null) {
                domain = firstNonEmpty(networkPayload, "domain", "host", "hostname", "destination",
                        "target_host", "sni", "origin", "policy_subject", "remote_host");
            }
            if (domain == null) {
                domain = firstNonEmpty(payloadObj, "domain", "host", "hostname", "destination",
                        "target_host", "sni", "origin", "policy_subject");
            }
            if (domain != null) out.put("domain", domain);

            if (!unsafe) {
                JSONArray opts = normalizeDecisionOptions(item.optJSONArray("decision_options"));
                if (opts != null) out.put("decision_options", opts);

                if (item.has("server_presentation") && !item.isNull("server_presentation")) {
                    JSONObject sp = item.optJSONObject("server_presentation");
                    JSONObject normSp = sp != null ? normalizeServerPresentation(sp) : null;
                    if (normSp != null) {
                        out.put("server_presentation", normSp);
                    } else {
                        // Fail-closed: an unreadable server_presentation must NEVER be omitted to let decision_options pass!
                        classifiedType = "manual_only";
                        MuseL3Log.w("normalize-item id=" + MuseL3Log.shortHash(id.toString())
                                + " failClosed=bad_server_presentation");
                    }
                }
            }
            out.put("approval_type", classifiedType);
            MuseL3Log.i("normalize-item id=" + MuseL3Log.shortHash(id.toString())
                    + " rawType=" + firstNonEmpty(item, "approval_type", "type", "kind")
                    + " payloadType=" + firstNonEmpty(payloadObj, "approval_type", "type", "kind")
                    + " hasNetPay=" + (networkPayload != null)
                    + " ext=" + extended
                    + " classified=" + classifiedType + " unsafe=" + unsafe
                    + (unsafeWhy != null ? " why=" + unsafeWhy : "")
                    + " hasOpts=" + out.has("decision_options") + " hasSp=" + out.has("server_presentation"));
            return out;
        } catch (JSONException invalid) {
            return null;
        }
    }

    private static boolean isNetworkPayloadItem(JSONObject item) {
        if (item == null) return false;
        JSONObject payload = item.optJSONObject("payload");
        if (payload == null) return false;
        String payloadType = firstNonEmpty(payload, "approval_type", "type", "kind");
        return payloadType != null && "network".equalsIgnoreCase(payloadType)
                && payload.optJSONObject("network_payload") != null;
    }

    private static String unsafeFlagReason(JSONObject obj, String path, boolean insideProcess,
                                           boolean allowTopObservedCommand, boolean extended) {
        if (obj == null) return null;
        // Always-blocked financial, account-destruction, and interactive flags.
        for (String flag : new String[]{
                "browser_checkout_approval", "shopify_checkout_approval", "stripe_link_checkout_approval",
                "requires_user_input", "disabled",
                "payment_checkout", "card_fill", "oauth_revoke"
        }) {
            if (Boolean.TRUE.equals(obj.opt(flag))) return "flag:" + path + "." + flag;
        }
        if (Boolean.FALSE.equals(obj.opt("enabled"))) return "flag:" + path + ".enabled=false";
        for (String forbidden : new String[]{
                "peer_id", "contact_id", "editable_message",
                "checkout_payload", "payment_payload",
                "card_fill", "payment_checkout", "oauth_revoke"
        }) {
            Object v = obj.opt(forbidden);
            if (v instanceof String s && !s.trim().isEmpty()) return "forb:" + path + "." + forbidden;
            if (v instanceof JSONObject || Boolean.TRUE.equals(v)) return "forb:" + path + "." + forbidden;
        }
        if (extended) return null;

        for (String flag : new String[]{
                "browser_credential_selection", "credential_selection_required", "credentialSelectionRequired",
                "requires_vault_preapproval", "outgoing_media_approval", "fill_envelope"
        }) {
            if (Boolean.TRUE.equals(obj.opt(flag))) return "flag:" + path + "." + flag;
        }
        Object vault = obj.opt("vault_preapproval");
        if (Boolean.TRUE.equals(vault) || vault instanceof JSONObject) return "flag:" + path + ".vault_preapproval";
        for (String forbidden : new String[]{
                "connector_slug", "connector",
                "credential_payload", "vault_payload", "command_payload", "fill_envelope"
        }) {
            Object v = obj.opt(forbidden);
            if (v instanceof String s && !s.trim().isEmpty()) return "forb:" + path + "." + forbidden;
            if (v instanceof JSONObject || Boolean.TRUE.equals(v)) return "forb:" + path + "." + forbidden;
        }
        if (!insideProcess) {
            Object cmd = obj.opt("command");
            if ((cmd instanceof String s && !s.trim().isEmpty()) || cmd instanceof JSONObject || Boolean.TRUE.equals(cmd)) {
                return "cmd:" + path + ".command";
            }
            if (!(allowTopObservedCommand && "$".equals(path))) {
                Object obs = obj.opt("observed_command");
                if ((obs instanceof String s && !s.trim().isEmpty()) || obs instanceof JSONObject || Boolean.TRUE.equals(obs)) {
                    return "cmd:" + path + ".observed_command";
                }
            }
        }
        return null;
    }

    /**
     * Recursively inspects the raw Sentinel item before normalization narrows its fields:
     * - Flags unsafe boolean/object markers at ANY depth (including payload, network_payload, scope, display).
     * - Scans ALL decoded string values against either strict or hard-blocked keyword rules
     *   (never scanning structural key names like process.resolved_peer_binary or false-valued schema fields).
     * Returns a zero-secret reason code (key path + rule kind) or null if safe.
     */
    private static String inspectUnsafeRecursive(Object node, String path, int depth, boolean insideProcess,
                                                 boolean allowTopObservedCommand, boolean extended) {
        if (node == null || node == JSONObject.NULL) return null;
        if (depth > 8) return "depth:" + path; // Fail-closed on unexpectedly deep nesting.
        if (node instanceof String s) {
            if (extended) {
                if (HARD_DANGEROUS.matcher(s).find()) return "hard:" + path;
                if (!insideProcess && NativeApprovalPolicy.containsHardManualKeyword(s)) return "hard_manual:" + path;
            } else {
                if (EXTRA_DANGEROUS.matcher(s).find()) return "extra:" + path;
                if (!insideProcess && NativeApprovalPolicy.containsManualKeyword(s)) return "manual:" + path;
            }
            return null;
        }
        if (node instanceof JSONArray arr) {
            for (int i = 0; i < arr.length(); i++) {
                String why = inspectUnsafeRecursive(arr.opt(i), path + "[]", depth + 1,
                        insideProcess, allowTopObservedCommand, extended);
                if (why != null) return why;
            }
            return null;
        }
        if (node instanceof JSONObject obj) {
            String flagWhy = unsafeFlagReason(obj, path, insideProcess, allowTopObservedCommand, extended);
            if (flagWhy != null) return flagWhy;
            for (Iterator<String> keys = obj.keys(); keys.hasNext();) {
                String k = keys.next();
                // decision_options / server_presentation carry button metadata handled separately.
                if (depth == 0 && ("decision_options".equals(k) || "server_presentation".equals(k))) continue;
                boolean nextProcess = insideProcess || (depth == 0 && "process".equals(k));
                String childPath = path.isEmpty() ? k : (path + "." + k);
                String why = inspectUnsafeRecursive(obj.opt(k), childPath, depth + 1,
                        nextProcess, allowTopObservedCommand, extended);
                if (why != null) return why;
            }
            return null;
        }
        return null;
    }

    private static String sentinelUnsafeReason(JSONObject item, boolean allowTopObservedCommand, boolean extended) {
        if (item == null) return "null_item";
        return inspectUnsafeRecursive(item, "$", 0, false, allowTopObservedCommand, extended);
    }

    private static String classifySentinelType(JSONObject item, boolean extended) {
        String rawType = firstNonEmpty(item, "approval_type", "type", "kind");
        JSONObject payload = item.optJSONObject("payload");
        String payloadType = payload != null ? firstNonEmpty(payload, "approval_type", "type", "kind") : null;

        if (extended) {
            if ((rawType != null && HARD_BLOCKED_TYPE.matcher(rawType).find())
                    || (payloadType != null && HARD_BLOCKED_TYPE.matcher(payloadType).find())) {
                return "manual_only";
            }
        }

        // Fail-closed if top-level type and nested payload.type disagree.
        if (rawType != null && payloadType != null) {
            String lowRaw = rawType.toLowerCase(Locale.ROOT);
            String lowPay = payloadType.toLowerCase(Locale.ROOT);
            boolean rawIsSite = SITE_APPROVAL_TYPES.contains(lowRaw);
            boolean payIsSite = "network".equals(lowPay)
                    ? payload.optJSONObject("network_payload") != null
                    : SITE_APPROVAL_TYPES.contains(lowPay);
            if (!lowRaw.equals(lowPay) && !(rawIsSite && payIsSite)) {
                return extended ? NativeApprovalPolicy.EXTENDED_TYPE : "manual_only";
            }
        }
        if (rawType != null) {
            String low = rawType.toLowerCase(Locale.ROOT);
            if (SITE_APPROVAL_TYPES.contains(low)) return "site_access";
            return extended ? NativeApprovalPolicy.EXTENDED_TYPE : rawType;
        }
        // Sentinel v1 nests type inside payload.{type, network_payload}.
        if (payload != null) {
            if (payloadType != null) {
                String low = payloadType.toLowerCase(Locale.ROOT);
                if ("network".equals(low)) {
                    // Require network_payload object so non-network payloads can never sneak in.
                    if (payload.optJSONObject("network_payload") != null) return "site_access";
                    return extended ? NativeApprovalPolicy.EXTENDED_TYPE : "manual_only";
                }
                if (SITE_APPROVAL_TYPES.contains(low)) return "site_access";
                return extended ? NativeApprovalPolicy.EXTENDED_TYPE : payloadType;
            }
            JSONObject np = payload.optJSONObject("network_payload");
            if (np != null) {
                String npHost = firstNonEmpty(np, "host", "domain", "hostname", "destination",
                        "target_host", "sni", "url", "origin");
                if (npHost != null && looksLikeWebTarget(npHost)) return "site_access";
            }
        }
        // Fallback: egress requests omitting approval_type but carrying top-level host/url/domain.
        String category = firstNonEmpty(item, "category", "tool_name", "action_type");
        if (category != null && !SAFE_INFERRED_CATEGORIES.contains(category.toLowerCase(Locale.ROOT))) {
            return extended && !HARD_BLOCKED_TYPE.matcher(category).find()
                    ? NativeApprovalPolicy.EXTENDED_TYPE : category;
        }
        String hostLike = firstNonEmpty(item, "host", "domain", "hostname", "origin", "url", "policy_subject");
        if (hostLike != null && looksLikeWebTarget(hostLike)) {
            return "site_access";
        }
        return extended ? NativeApprovalPolicy.EXTENDED_TYPE : "manual_only";
    }

    private static boolean looksLikeWebTarget(String value) {
        String s = value.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("http://") || s.startsWith("https://")) return true;
        return s.contains(".") && !s.contains(" ") && !s.contains("@");
    }

    private static JSONArray normalizeDecisionOptions(JSONArray raw) {
        if (raw == null) return null;
        Set<String> kinds = new LinkedHashSet<>();
        for (int i = 0; i < raw.length(); i++) {
            Object entry = raw.opt(i);
            if (entry == null || entry == JSONObject.NULL) continue;
            if (entry instanceof String s) {
                String k = mapDecisionKind(s);
                if (k == null) return null;
                kinds.add(k);
            } else if (entry instanceof JSONObject obj) {
                String rawKind = firstNonEmpty(obj, "kind", "decision", "value", "id");
                if (rawKind == null) continue;
                String k = mapDecisionKind(rawKind);
                if (k == null) return null;
                if ("allow_once".equals(k)) {
                    if (Boolean.TRUE.equals(obj.opt("disabled"))
                            || Boolean.FALSE.equals(obj.opt("enabled"))
                            || Boolean.TRUE.equals(obj.opt("requires_user_input"))
                            || optNonEmptyString(obj, "scope") != null) {
                        continue;
                    }
                    JSONObject label = obj.optJSONObject("label");
                    if (label != null && optNonEmptyString(label, "scope") != null) continue;
                }
                kinds.add(k);
            } else {
                return null;
            }
        }
        return new JSONArray(kinds);
    }

    private static JSONObject normalizeServerPresentation(JSONObject sp) throws JSONException {
        JSONObject out = new JSONObject();
        if (Boolean.TRUE.equals(sp.opt("disabled"))) out.put("disabled", true);
        if (Boolean.FALSE.equals(sp.opt("enabled"))) out.put("enabled", false);
        if (Boolean.TRUE.equals(sp.opt("requires_user_input"))) out.put("requires_user_input", true);
        JSONArray src = null;
        for (String key : new String[]{"decision_buttons", "buttons", "actions", "decision_options"}) {
            if (sp.has(key) && sp.optJSONArray(key) != null) {
                if (src != null) return null;
                src = sp.optJSONArray(key);
            }
        }
        if (src == null) return out.length() == 0 ? null : out;
        JSONArray buttons = new JSONArray();
        Set<String> seenKinds = new HashSet<>();
        for (int i = 0; i < src.length(); i++) {
            Object entry = src.opt(i);
            String rawKind = null;
            boolean disabled = false;
            boolean needsInput = false;
            boolean scoped = false;
            if (entry instanceof String s) {
                rawKind = s;
            } else if (entry instanceof JSONObject obj) {
                rawKind = firstNonEmpty(obj, "kind", "decision", "value");
                disabled = Boolean.TRUE.equals(obj.opt("disabled")) || Boolean.FALSE.equals(obj.opt("enabled"));
                needsInput = Boolean.TRUE.equals(obj.opt("requires_user_input"));
                scoped = optNonEmptyString(obj, "scope") != null
                        || (obj.optJSONObject("label") != null
                        && optNonEmptyString(obj.optJSONObject("label"), "scope") != null);
            } else {
                return null;
            }
            if (rawKind == null) continue;
            String k = mapDecisionKind(rawKind);
            if (k == null) return null;
            if ("allow_once".equals(k) && (disabled || needsInput || scoped)) continue;
            if (seenKinds.add(k)) {
                buttons.put(new JSONObject().put("kind", k));
            }
        }
        out.put("buttons", buttons);
        return out;
    }

    private static String mapDecisionKind(String raw) {
        String low = raw.trim().toLowerCase(Locale.ROOT);
        return switch (low) {
            case "allow_once" -> "allow_once";
            case "allow_session" -> "allow_session";
            case "allow_always", "allow_always_scoped" -> "allow_always";
            case "deny", "deny_always", "reject", "cancel" -> "deny";
            default -> null;
        };
    }

    private static String extractReadableTitle(JSONObject item) {
        JSONObject display = item.optJSONObject("display");
        if (display != null) {
            String t = firstNonEmpty(display, "summary_title", "title", "heading", "action_label", "display_name");
            if (t != null) return t;
        }
        return firstNonEmpty(item, "title", "action_label", "display_name");
    }

    private static String extractReadableSummary(JSONObject item) {
        List<String> parts = new ArrayList<>();
        JSONObject display = item.optJSONObject("display");
        if (display != null) {
            addIfPresent(parts, firstNonEmpty(display, "short_explanation", "purpose_summary",
                    "summary", "description", "action_description", "reason"));
            JSONArray rows = display.optJSONArray("detail_rows");
            if (rows != null) {
                for (int i = 0; i < rows.length() && i < 8; i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row != null) {
                        addIfPresent(parts, optNonEmptyString(row, "label"));
                        addIfPresent(parts, optNonEmptyString(row, "value"));
                    }
                }
            }
        }
        addIfPresent(parts, firstNonEmpty(item, "summary", "short_explanation", "purpose_summary",
                "description", "reason", "action_description"));
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    private static void addIfPresent(List<String> out, String value) {
        if (value != null && !value.isEmpty() && !out.contains(value)) out.add(value);
    }

    private static String firstNonEmpty(JSONObject obj, String... keys) {
        for (String key : keys) {
            String v = optNonEmptyString(obj, key);
            if (v != null) return v;
        }
        return null;
    }

    private static String optNonEmptyString(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null;
        Object v = obj.opt(key);
        if (v instanceof String s) {
            String t = s.trim();
            return t.isEmpty() ? null : t;
        }
        return null;
    }

    private record HttpReply(int code, String bodyText) {}

    private HttpReply getMuse(OkHttpClient http, String path, String cookieHeader, long timeoutMs,
                              BooleanSupplier cancelled) throws IOException {
        Request req = baseMuseHeaders(museOrigin + path, cookieHeader, null).get().build();
        return executeHttp(http, req, timeoutMs, cancelled);
    }

    private HttpReply postMuseJson(OkHttpClient http, String path, String cookieHeader, String bearer,
                                   JSONObject body, long timeoutMs, BooleanSupplier cancelled) throws IOException {
        RequestBody rb = RequestBody.create(body.toString().getBytes(StandardCharsets.UTF_8), JSON_MEDIA);
        Request req = baseMuseHeaders(museOrigin + path, cookieHeader, bearer).post(rb).build();
        return executeHttp(http, req, timeoutMs, cancelled);
    }

    private Request.Builder baseMuseHeaders(String url, String cookieHeader, String bearer) {
        Request.Builder b = new Request.Builder()
                .url(url)
                .header("Cookie", cookieHeader)
                .header("Origin", museOrigin)
                .header("Referer", museOrigin + "/")
                .header("Accept", "application/json")
                .header("Cache-Control", "no-store")
                .header("User-Agent", USER_AGENT)
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Dest", "empty");
        if (bearer != null && !bearer.isEmpty()) b.header("Authorization", "Bearer " + bearer);
        return b;
    }

    private HttpReply executeHttp(OkHttpClient http, Request req, long timeoutMs, BooleanSupplier cancelled)
            throws IOException {
        checkCancelled(cancelled);
        OkHttpClient callClient = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build();
        Call call = callClient.newCall(req);
        try (Response resp = call.execute()) {
            ResponseBody rb = resp.body();
            String text = "";
            if (rb != null) {
                if (rb.contentLength() > MAX_BOOTSTRAP_BYTES || rb.source().request(MAX_BOOTSTRAP_BYTES + 1L)) {
                    throw new GatewayException("Muse HTTP response too large", resp.code());
                }
                text = rb.source().readString(StandardCharsets.UTF_8);
            }
            return new HttpReply(resp.code(), text);
        }
    }

    private static void checkAuthStatus(int code, String bodyText) throws AuthExpiredException, GatewayException {
        if (code == 401) throw new AuthExpiredException("Muse login expired (HTTP 401)");
        if (code == 403) {
            if (isWafHtml(bodyText)) throw new GatewayException("Muse request blocked by WAF (HTTP 403)", 403);
            throw new AuthExpiredException("Muse login expired (HTTP 403)");
        }
    }

    private static boolean isWafHtml(String bodyText) {
        if (bodyText == null) return false;
        String trimmed = bodyText.trim();
        if (trimmed.startsWith("<")) return true;
        String low = trimmed.toLowerCase(Locale.ROOT);
        return low.contains("<!doctype html") || low.contains("<html") || low.contains("just a moment")
                || low.contains("cloudflare") || low.contains("attention required")
                || low.contains("captcha") || low.contains("access denied");
    }

    private static boolean isRetryableStatus(int code) {
        return code == 429 || code == 502 || code == 503 || code == 504;
    }

    private static boolean isSafeApprovalIdSegment(String id) {
        return !id.isEmpty() && id.length() <= 256
                && !id.contains("/") && !id.contains("\\") && !id.contains("?")
                && !id.contains("#") && !id.contains("..");
    }

    private static String urlEncodePathSegment(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static JSONObject parseJsonObjectOrNull(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        try {
            JSONTokener tok = new JSONTokener(text);
            Object v = tok.nextValue();
            return (v instanceof JSONObject obj && tok.nextClean() == 0) ? obj : null;
        } catch (JSONException ignored) {
            return null;
        }
    }

    private static JSONObject parseJsonObject(byte[] bytes, int maxBytes) throws IOException {
        if (bytes == null || bytes.length > maxBytes) throw new GatewayException("Invalid JSON response size");
        JSONObject obj = parseJsonObjectOrNull(new String(bytes, StandardCharsets.UTF_8));
        if (obj == null) throw new GatewayException("Invalid JSON response");
        return obj;
    }

    private static boolean containsAscii(byte[] haystack, String needle) {
        if (haystack == null || needle == null || needle.isEmpty()) return false;
        byte[] target = needle.getBytes(StandardCharsets.US_ASCII);
        outer:
        for (int i = 0; i <= haystack.length - target.length; i++) {
            for (int j = 0; j < target.length; j++) {
                if (haystack[i + j] != target[j]) continue outer;
            }
            return true;
        }
        return false;
    }

    private static String stripTrailingSlash(String url) {
        String s = url == null ? "" : url.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws GatewayException {
        if (cancelled != null && cancelled.getAsBoolean()) throw new GatewayException("Cancelled");
    }

    private static void sleepInterruptible(long ms, BooleanSupplier cancelled) throws GatewayException {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, ms));
        while (System.nanoTime() < end) {
            checkCancelled(cancelled);
            long rem = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime());
            if (rem <= 0L) break;
            try {
                Thread.sleep(Math.min(100L, rem));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new GatewayException("Interrupted");
            }
        }
    }
}
