package com.seekstars.muselauncher;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;

import okhttp3.Call;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Response;

/** One interactive device flow, independent short-lived grants for each local account. */
final class ApprovalGateway implements NativeApprovalClient.Provider {
    private static final String SCOPE = "egress.approvals egress.approval.decide";
    private final ApprovalHttp http;
    private final String clientId;
    private final LongSupplier clock;
    private final Consumer<Runnable> post;
    private final Map<Long, Ticket> grants = new HashMap<>();
    private Device pending;

    ApprovalGateway(String baseUrl, String clientId, OkHttpClient client, LongSupplier elapsedMillis,
                    Consumer<Runnable> post) {
        http = new ApprovalHttp(baseUrl, client);
        this.clientId = clientId;
        clock = elapsedMillis;
        this.post = post;
    }

    // Registry, binding and channel ownership live on the same looper as NativeApprovalClient.
    Device start(long id) {
        if (id <= 0) throw new IllegalArgumentException("Missing account");
        if (pending != null) pending.cancel();
        pending = new Device(id);
        return pending;
    }

    boolean bind(long id, String expectedTarget, NativeApprovalClient.Grant grant) {
        if (pending == null || grant == null || grant != pending.issued) return false;
        Ticket ticket = pending.issued;
        pending = null;
        if (id != ticket.id || !ticket.target.equals(expectedTarget) || clock.getAsLong() >= ticket.until) {
            ticket.revoke();
            return false;
        }
        forget(id);
        grants.put(id, ticket);
        return true;
    }

    @Override public NativeApprovalClient.Grant offer(long id) {
        Ticket ticket = grants.get(id);
        if (ticket != null && clock.getAsLong() >= ticket.until) {
            revoke(ticket);
            return null;
        }
        return ticket;
    }

    long remainingMillis(long id) {
        Ticket ticket = grants.get(id);
        return ticket == null ? 0 : Math.max(0L, ticket.until - clock.getAsLong());
    }

    private void revoke(Ticket ticket) {
        if (grants.remove(ticket.id, ticket)) ticket.revoke();
    }

    void forget(long id) {
        if (pending != null && pending.id == id) {
            pending.cancel();
            pending = null;
        }
        Ticket ticket = grants.remove(id);
        if (ticket != null) ticket.revoke();
    }

    void retainEligible(LongPredicate eligible) {
        for (long id : new ArrayList<>(grants.keySet())) {
            if (!eligible.test(id) || remainingMillis(id) == 0) forget(id);
        }
    }

    void clear() {
        if (pending != null) forget(pending.id);
        for (long id : new ArrayList<>(grants.keySet())) forget(id);
    }

    private static String field(JSONObject json, String name, int max) throws IOException {
        if (json.opt(name) instanceof String s && s.length() <= max && !s.trim().isEmpty()
                && s.equals(s.trim()) && s.chars().noneMatch(Character::isISOControl)) return s;
        throw new IOException("Invalid authorization field");
    }

    private static int seconds(JSONObject json, String name) throws IOException {
        Object value = json.opt(name);
        if (value instanceof Integer n && n > 0) return n;
        throw new IOException("Invalid authorization duration");
    }

    /** Only begin() and poll() run on the serial worker. Never hold a lock during network I/O. */
    final class Device {
        private final long id;
        private boolean cancelled;
        private Call active;
        private String deviceCode;
        private String userCode;
        private String verificationUri;
        private int interval;
        private long expires;
        private long nextPoll;
        private volatile Ticket issued;

        private Device(long id) { this.id = id; }
        String userCode() { return userCode; }
        String verificationUri() { return verificationUri; }
        int intervalSeconds() { return interval; }
        long remainingMillis() { return Math.max(0, expires - clock.getAsLong()); }

        private synchronized void cancel() {
            cancelled = true;
            if (active != null) active.cancel();
            if (issued != null) issued.revoke();
            deviceCode = null;
        }

        private void checkActive() throws IOException {
            if (cancelled || issued != null || (expires != 0 && remainingMillis() == 0)) {
                throw new IOException("Authorization no longer active");
            }
        }

        void begin() throws IOException { exchange(false); }
        NativeApprovalClient.Grant poll() throws IOException { return exchange(true); }

        private Ticket exchange(boolean polling) throws IOException {
            long now = clock.getAsLong();
            Call call;
            synchronized (this) {
                checkActive();
                if (active != null || polling != (deviceCode != null)) throw new IOException("Invalid device step");
                if (polling && now < nextPoll) return null;
                FormBody.Builder form = new FormBody.Builder().add("client_id", clientId);
                if (polling) {
                    form.add("grant_type", "urn:ietf:params:oauth:grant-type:device_code").add("device_code", deviceCode);
                } else {
                    form.add("scope", SCOPE);
                }
                call = http.post(polling ? "oauth/token" : "oauth/device_authorization", form.build(), null);
                active = call;
            }
            try (Response response = call.execute()) {
                JSONObject json = ApprovalHttp.read(response);
                synchronized (this) {
                    checkActive();
                    if (polling && response.code() == 400) {
                        if ("slow_down".equals(json.opt("error"))) interval += 5;
                        else if (!"authorization_pending".equals(json.opt("error"))) throw new IOException("Denied");
                    } else if (response.code() != 200 || json.has("error")) {
                        throw new IOException("Device authorization failed");
                    } else if (polling) {
                        issued = new Ticket(id, json, now);
                        deviceCode = null;
                        return issued;
                    } else {
                        deviceCode = field(json, "device_code", 4096);
                        userCode = field(json, "user_code", 64);
                        verificationUri = http.verificationUri(field(json, "verification_uri", 2048));
                        expires = now + Math.min(900, seconds(json, "expires_in")) * 1000L;
                        interval = json.has("interval") ? seconds(json, "interval") : 5;
                        if (interval > 900 || remainingMillis() == 0) throw new IOException("Expired device code");
                    }
                    nextPoll = clock.getAsLong() + interval * 1000L;
                    return null;
                }
            } catch (InterruptedIOException timeout) {
                synchronized (this) {
                    checkActive();
                    if (!polling) throw timeout;
                    interval = Math.min(900, interval * 2);
                    nextPoll = clock.getAsLong() + interval * 1000L;
                    return null;
                }
            } catch (IOException failure) {
                cancel();
                throw failure;
            } finally {
                synchronized (this) { active = null; }
            }
        }
    }

    private final class Ticket implements NativeApprovalClient.Grant {
        final long id;
        final long until;
        final String target;
        String bearer;
        ApprovalRpcChannel channel;

        Ticket(long id, JSONObject json, long requestedAt) throws IOException {
            this.id = id;
            target = field(json, "target_key", 1024);
            until = requestedAt + Math.min(3600, seconds(json, "expires_in")) * 1000L;
            String scope = field(json, "scope", 128);
            bearer = field(json, "access_token", 8192);
            if (!"Bearer".equalsIgnoreCase(field(json, "token_type", 32))
                    || !bearer.matches("[A-Za-z0-9._~+/-]+=*") || clock.getAsLong() >= until
                    || !(SCOPE.equals(scope) || "egress.approval.decide egress.approvals".equals(scope))) {
                throw new IOException("Invalid approval grant");
            }
        }

        @Override public long accountId() { return id; }
        @Override public String targetKey() { return target; }
        @Override public boolean authorizedForSharedQueue() { return offer(id) == this; }
        @Override public NativeApprovalClient.Channel open(Consumer<NativeApprovalClient.Reply> taskEvents) {
            if (!authorizedForSharedQueue()) return null;
            if (channel != null) channel.close();
            channel = new ApprovalRpcChannel(http, target, () -> authorizedForSharedQueue() ? bearer : null,
                    () -> ApprovalGateway.this.revoke(this), post);
            return channel;
        }

        void revoke() {
            bearer = null;
            if (channel != null) channel.close();
            channel = null;
        }
    }
}
