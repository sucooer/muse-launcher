package com.seekstars.muselauncher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;

/**
 * Real Muse account native approval provider.
 *
 * <p>Reads each account's {@code hatch_sess} cookie on-demand on the main looper from its isolated
 * WebView Profile CookieManager (never persisting cookies to prefs/disk), bootstraps Muse VM
 * gateway credentials over the account's direct or dedicated {@link LocalProxyRelay} route, and
 * supplies target-verified {@link NativeApprovalClient.Grant} instances that survive WebView
 * eviction and Activity destruction.
 */
final class MuseNativeApprovalProvider implements NativeApprovalClient.Provider {
    private static final long COOKIE_CACHE_MS = 5_000L;
    private static final long RETRY_BASE_MS = 15_000L;
    private static final long RETRY_MAX_MS = 120_000L;

    private final AccountsStore store;
    private final LongFunction<String> cookieReader;
    private final MuseGatewayClient gateway;
    private final LongSupplier clock;
    private final Consumer<Runnable> post;
    private final Runnable onStateChanged;
    private final LongConsumer onAuthExpired;
    private final LongConsumer onUnsupportedVm;
    private final Map<Long, Slot> slots = new HashMap<>();
    private final Map<Long, CachedCookie> cookieCache = new HashMap<>();
    private boolean cleared;

    private record CachedCookie(String value, String hash, long readAtMs) {}

    private static final class Slot {
        final long accountId;
        String cookieHash;
        String proxyNormalized;
        MuseGatewayClient.GatewayCreds creds;
        String targetKey;
        MuseGrant grant;
        boolean bootstrapping;
        long bootstrapGeneration;
        int bootstrapFailures;
        long retryBootstrapAt;
        String lastBootstrapError;
        boolean authExpired;
        boolean cvmUnsupported;
        String blockedCookieHash;
        boolean userOptedOut;

        Slot(long accountId) {
            this.accountId = accountId;
        }
    }

    MuseNativeApprovalProvider(AccountsStore store,
                               LongFunction<String> cookieReader,
                               MuseGatewayClient gateway,
                               LongSupplier monotonicClock,
                               Consumer<Runnable> post,
                               Runnable onStateChanged,
                               LongConsumer onAuthExpired,
                               LongConsumer onUnsupportedVm) {
        this.store = store;
        this.cookieReader = cookieReader;
        this.gateway = gateway;
        if (this.gateway != null && this.store != null) {
            this.gateway.setExtendedApprovalsSupplier(this.store::isAutoApproveExtendedEnabled);
        }
        this.clock = monotonicClock;
        this.post = post;
        this.onStateChanged = onStateChanged;
        this.onAuthExpired = onAuthExpired;
        this.onUnsupportedVm = onUnsupportedVm;
    }

    static boolean isProxyRouteValid(String rawProxy) {
        if (rawProxy == null || rawProxy.trim().isEmpty()) return true;
        return LocalProxyRelay.UpstreamSpec.parse(rawProxy) != null;
    }

    static String normalizeProxyKey(String rawProxy) {
        if (rawProxy == null || rawProxy.trim().isEmpty()) return "";
        LocalProxyRelay.UpstreamSpec spec = LocalProxyRelay.UpstreamSpec.parse(rawProxy);
        return spec == null ? rawProxy.trim() : spec.rawNormalized;
    }

    /** Must be called on the main looper (ProfileStore thread requirement). */
    private CachedCookie readCookie(long accountId, boolean forceRefresh) {
        long now = clock.getAsLong();
        if (!forceRefresh) {
            CachedCookie cached = cookieCache.get(accountId);
            if (cached != null && now - cached.readAtMs < COOKIE_CACHE_MS) return cached;
        }
        String raw;
        try {
            raw = cookieReader != null ? cookieReader.apply(accountId) : null;
        } catch (RuntimeException unavailable) {
            raw = null;
        }
        String clean = raw == null ? "" : raw.trim();
        String hash = MuseGatewayClient.hasAuthCookie(clean) ? MuseGatewayClient.cookieFingerprint(clean) : "";
        CachedCookie entry = new CachedCookie(clean, hash, now);
        cookieCache.put(accountId, entry);
        return entry;
    }

    void invalidateCookieCache(long accountId) {
        if (accountId <= 0) cookieCache.clear();
        else cookieCache.remove(accountId);
    }

    boolean hasSignedInCookie(long accountId) {
        return !readCookie(accountId, false).hash.isEmpty();
    }

    boolean isEligibleForMuseNative(long accountId) {
        if (cleared || store == null || store.getAutoApproveLevel() != AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            return false;
        }
        Account account = store.findById(accountId);
        if (account == null || account.hibernated || !isProxyRouteValid(account.proxy)) return false;
        return hasSignedInCookie(accountId);
    }

    boolean isBootstrapping(long accountId) {
        Slot slot = slots.get(accountId);
        return slot != null && slot.bootstrapping;
    }

    boolean isCvmUnsupported(long accountId) {
        Slot slot = slots.get(accountId);
        return slot != null && slot.cvmUnsupported;
    }

    boolean isAuthExpired(long accountId) {
        Slot slot = slots.get(accountId);
        return slot != null && slot.authExpired;
    }

    boolean isUserOptedOut(long accountId) {
        Slot slot = slots.get(accountId);
        return slot != null && slot.userOptedOut;
    }

    String lastBootstrapError(long accountId) {
        Slot slot = slots.get(accountId);
        return slot != null ? slot.lastBootstrapError : null;
    }

    void setUserOptedOut(long accountId, boolean optedOut) {
        Slot slot = slots.computeIfAbsent(accountId, Slot::new);
        slot.userOptedOut = optedOut;
        if (optedOut) {
            revokeSlotGrant(slot);
            slot.bootstrapping = false;
            slot.bootstrapGeneration++;
            slot.retryBootstrapAt = 0L;
            gateway.evictCreds(accountId);
        } else {
            slot.authExpired = false;
            slot.cvmUnsupported = false;
            slot.blockedCookieHash = null;
            slot.bootstrapFailures = 0;
            slot.retryBootstrapAt = 0L;
            invalidateCookieCache(accountId);
        }
    }

    /**
     * Reconcile a single account: verify live cookie/proxy, match optional loaded page targetKey,
     * and start asynchronous VM bootstrap when eligible and not yet ready.
     */
    void ensureBootstrapped(long accountId, String preferredPageTargetKey) {
        if (cleared || store == null || store.getAutoApproveLevel() != AutoApproveHelper.LEVEL_FULL_BACKGROUND) return;
        Account account = store.findById(accountId);
        if (account == null || account.hibernated || !isProxyRouteValid(account.proxy)) {
            forget(accountId);
            return;
        }
        CachedCookie cookie = readCookie(accountId, false);
        if (cookie.hash.isEmpty()) {
            Slot existing = slots.get(accountId);
            if (existing != null && existing.grant != null) {
                revokeSlotGrant(existing);
                existing.authExpired = true;
                if (onAuthExpired != null) onAuthExpired.accept(accountId);
            }
            return;
        }
        Slot slot = slots.computeIfAbsent(accountId, Slot::new);
        if (slot.userOptedOut) return;

        // If the user re-authenticated and got a fresh hatch_sess cookie, clear previous auth/CVM block.
        if ((slot.authExpired || slot.cvmUnsupported)
                && !cookie.hash.equals(slot.blockedCookieHash)) {
            slot.authExpired = false;
            slot.cvmUnsupported = false;
            slot.blockedCookieHash = null;
            slot.bootstrapFailures = 0;
            slot.retryBootstrapAt = 0L;
        }
        if (slot.authExpired || slot.cvmUnsupported) return;

        String normProxy = normalizeProxyKey(account.proxy);
        if (slot.grant != null) {
            if (!cookie.hash.equals(slot.cookieHash) || !Objects.equals(normProxy, slot.proxyNormalized)) {
                MuseL3Log.w("grant-invalidate acct=" + accountId + " reason="
                        + (!cookie.hash.equals(slot.cookieHash) ? "hatch_sess_changed" : "proxy_changed"));
                revokeSlotGrant(slot);
                gateway.evictCreds(accountId);
            } else {
                // If a loaded page reports a compatible targetKey format, align before handoff.
                if (preferredPageTargetKey != null && !preferredPageTargetKey.equals(slot.targetKey)
                        && MuseGatewayClient.matchesTarget(slot.creds, preferredPageTargetKey)) {
                    MuseL3Log.i("target-align acct=" + accountId + " pageEscSlash="
                            + preferredPageTargetKey.contains("\\/") + " slotEscSlash="
                            + (slot.targetKey != null && slot.targetKey.contains("\\/")));
                    MuseGrant oldGrant = slot.grant;
                    slot.targetKey = preferredPageTargetKey;
                    slot.grant = new MuseGrant(slot, preferredPageTargetKey, slot.cookieHash, slot.proxyNormalized);
                    if (oldGrant != null) oldGrant.revoke();
                }
                return;
            }
        }

        long now = clock.getAsLong();
        if (slot.bootstrapping || now < slot.retryBootstrapAt) return;

        slot.bootstrapping = true;
        final long gen = ++slot.bootstrapGeneration;
        final String rawCookie = cookie.value;
        final String cookieHash = cookie.hash;
        final String rawProxy = account.proxy == null ? "" : account.proxy.trim();

        Thread worker = new Thread(() -> {
            MuseGatewayClient.GatewayCreds creds = null;
            boolean authFailed = false;
            boolean cvm = false;
            boolean failed = false;
            String errSummary = null;
            try {
                creds = gateway.getOrFetchCredentials(accountId, rawCookie, rawProxy, false,
                        () -> cleared || slot.bootstrapGeneration != gen);
            } catch (MuseGatewayClient.AuthExpiredException auth) {
                authFailed = true;
            } catch (MuseGatewayClient.UnsupportedVmException unsupported) {
                cvm = true;
            } catch (IOException | RuntimeException err) {
                failed = true;
                errSummary = err.getClass().getSimpleName();
            }
            final MuseGatewayClient.GatewayCreds finalCreds = creds;
            final boolean finalAuthFailed = authFailed;
            final boolean finalCvm = cvm;
            final boolean finalFailed = failed;
            final String finalErrSummary = errSummary;
            post.accept(() -> finishBootstrap(slot, gen, cookieHash, normProxy, preferredPageTargetKey,
                    finalCreds, finalAuthFailed, finalCvm, finalFailed, finalErrSummary));
        }, "MuseBootstrap-" + accountId);
        worker.setDaemon(true);
        worker.start();
    }

    private void finishBootstrap(Slot slot, long gen, String cookieHash, String normProxy,
                                 String preferredPageTargetKey, MuseGatewayClient.GatewayCreds creds,
                                 boolean authFailed, boolean cvm, boolean failed, String errSummary) {
        if (cleared || slot.bootstrapGeneration != gen) return;
        slot.bootstrapping = false;
        if (slot.userOptedOut) return;

        if (authFailed) {
            MuseL3Log.w("bootstrap-done acct=" + slot.accountId + " result=auth_expired");
            revokeSlotGrant(slot);
            slot.authExpired = true;
            slot.blockedCookieHash = cookieHash;
            slot.lastBootstrapError = "auth_expired";
            if (onAuthExpired != null) onAuthExpired.accept(slot.accountId);
            notifyStateChanged();
            return;
        }
        if (cvm) {
            MuseL3Log.i("bootstrap-done acct=" + slot.accountId + " result=cvm_unsupported");
            revokeSlotGrant(slot);
            slot.cvmUnsupported = true;
            slot.blockedCookieHash = cookieHash;
            slot.lastBootstrapError = "cvm_unsupported";
            if (onUnsupportedVm != null) onUnsupportedVm.accept(slot.accountId);
            notifyStateChanged();
            return;
        }
        if (failed || creds == null) {
            slot.bootstrapFailures = Math.min(4, slot.bootstrapFailures + 1);
            long delay = Math.min(RETRY_MAX_MS, RETRY_BASE_MS << (slot.bootstrapFailures - 1));
            slot.retryBootstrapAt = clock.getAsLong() + delay;
            slot.lastBootstrapError = errSummary;
            MuseL3Log.w("bootstrap-done acct=" + slot.accountId + " result=failed err=" + errSummary
                    + " failures=" + slot.bootstrapFailures + " retryMs=" + delay);
            notifyStateChanged();
            return;
        }
        slot.lastBootstrapError = null;

        // Confirm account still exists, eligible, and cookie/proxy did not change mid-flight.
        Account account = store.findById(slot.accountId);
        CachedCookie latest = readCookie(slot.accountId, true);
        if (account == null || account.hibernated
                || store.getAutoApproveLevel() != AutoApproveHelper.LEVEL_FULL_BACKGROUND
                || !cookieHash.equals(latest.hash)
                || !Objects.equals(normProxy, normalizeProxyKey(account.proxy))) {
            MuseL3Log.w("bootstrap-discard acct=" + slot.accountId + " cookieMatch=" + cookieHash.equals(latest.hash));
            notifyStateChanged();
            return;
        }

        String canonical = MuseGatewayClient.canonicalTargetKey(creds);
        boolean pageMatched = preferredPageTargetKey != null
                && MuseGatewayClient.matchesTarget(creds, preferredPageTargetKey);
        String targetKey = pageMatched ? preferredPageTargetKey : canonical;
        MuseL3Log.i("bootstrap-done acct=" + slot.accountId + " result=ready pageTargetPresent="
                + (preferredPageTargetKey != null) + " exactMatch=" + canonical.equals(preferredPageTargetKey)
                + " idMatch=" + pageMatched + " escSlash=" + targetKey.contains("\\/"));
        slot.cookieHash = cookieHash;
        slot.proxyNormalized = normProxy;
        slot.creds = creds;
        slot.targetKey = targetKey;
        slot.bootstrapFailures = 0;
        slot.retryBootstrapAt = 0L;
        slot.grant = new MuseGrant(slot, targetKey, cookieHash, normProxy);
        notifyStateChanged();
    }

    /** True only while at least one bootstrap network thread is actively executing right now. */
    boolean hasActiveBootstrap() {
        if (cleared || store == null
                || store.getAutoApproveLevel() != AutoApproveHelper.LEVEL_FULL_BACKGROUND) return false;
        for (Slot slot : slots.values()) {
            if (!slot.bootstrapping || slot.userOptedOut || slot.authExpired || slot.cvmUnsupported) continue;
            Account account = store.findById(slot.accountId);
            if (account != null && !account.hibernated && isProxyRouteValid(account.proxy)) return true;
        }
        return false;
    }

    /** True if any eligible account is either actively bootstrapping or waiting for a scheduled bootstrap retry. */
    boolean hasPendingBootstrap() {
        return hasActiveBootstrap() || nextRetryDelayMs(null) < Long.MAX_VALUE;
    }

    long nextRetryDelayMs() {
        return nextRetryDelayMs(null);
    }

    long nextRetryDelayMs(java.util.function.LongPredicate extraSkip) {
        if (cleared || store == null
                || store.getAutoApproveLevel() != AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            return Long.MAX_VALUE;
        }
        long now = clock.getAsLong();
        long minDelay = Long.MAX_VALUE;
        for (Slot slot : slots.values()) {
            if (slot.userOptedOut || slot.authExpired || slot.cvmUnsupported || slot.grant != null || slot.bootstrapping) {
                continue;
            }
            if (slot.retryBootstrapAt <= 0L) continue;
            Account account = store.findById(slot.accountId);
            if (account == null || account.hibernated || !isProxyRouteValid(account.proxy)
                    || (extraSkip != null && extraSkip.test(slot.accountId))
                    || !hasSignedInCookie(slot.accountId)) {
                slot.retryBootstrapAt = 0L;
                continue;
            }
            minDelay = Math.min(minDelay, Math.max(1L, slot.retryBootstrapAt - now));
        }
        return minDelay;
    }

    @Override
    public NativeApprovalClient.Grant offer(long accountId) {
        if (cleared) return null;
        Slot slot = slots.get(accountId);
        if (slot == null || slot.grant == null) return null;
        if (!slot.grant.authorizedForSharedQueue()) return null;
        return slot.grant;
    }

    void onNetworkChanged(boolean offline) {
        gateway.resetConnections();
        if (!offline) {
            for (Slot slot : slots.values()) {
                slot.retryBootstrapAt = 0L;
                slot.bootstrapFailures = 0;
            }
        }
    }

    void forget(long accountId) {
        cookieCache.remove(accountId);
        gateway.evictCreds(accountId);
        Slot slot = slots.remove(accountId);
        if (slot != null) {
            slot.bootstrapGeneration++;
            slot.bootstrapping = false;
            revokeSlotGrant(slot);
        }
    }

    void clear() {
        cleared = true;
        cookieCache.clear();
        for (Slot slot : new ArrayList<>(slots.values())) {
            slot.bootstrapGeneration++;
            slot.bootstrapping = false;
            revokeSlotGrant(slot);
        }
        slots.clear();
        gateway.shutdown();
    }

    private void revokeSlotGrant(Slot slot) {
        MuseGrant old = slot.grant;
        slot.grant = null;
        slot.creds = null;
        slot.targetKey = null;
        if (old != null) old.revoke();
    }

    private void notifyStateChanged() {
        if (onStateChanged != null) onStateChanged.run();
    }

    private final class MuseGrant implements NativeApprovalClient.Grant {
        private final Slot slot;
        private final String target;
        private final String expectedCookieHash;
        private final String expectedProxy;
        private volatile boolean revoked;
        private NativeApprovalClient.Channel activeChannel;

        MuseGrant(Slot slot, String target, String expectedCookieHash, String expectedProxy) {
            this.slot = slot;
            this.target = target;
            this.expectedCookieHash = expectedCookieHash;
            this.expectedProxy = expectedProxy;
        }

        @Override
        public long accountId() {
            return slot.accountId;
        }

        @Override
        public String targetKey() {
            return target;
        }

        @Override
        public boolean authorizedForSharedQueue() {
            if (cleared || revoked || slot.grant != this || slot.userOptedOut || slot.authExpired || slot.cvmUnsupported) {
                return false;
            }
            if (store == null || store.getAutoApproveLevel() != AutoApproveHelper.LEVEL_FULL_BACKGROUND) return false;
            Account account = store.findById(slot.accountId);
            if (account == null || account.hibernated || !isProxyRouteValid(account.proxy)) return false;
            if (!Objects.equals(expectedProxy, normalizeProxyKey(account.proxy))) return false;
            CachedCookie cookie = readCookie(slot.accountId, false);
            return expectedCookieHash.equals(cookie.hash);
        }

        @Override
        public long connectTimeoutMs() {
            return 25_000L;
        }

        @Override
        public long requestTimeoutMs() {
            return 20_000L;
        }

        @Override
        public NativeApprovalClient.Channel open(Consumer<NativeApprovalClient.Reply> taskEvents) {
            if (!authorizedForSharedQueue()) return null;
            if (activeChannel != null) activeChannel.close();
            activeChannel = gateway.openChannel(
                    slot.accountId,
                    target,
                    () -> readCookie(slot.accountId, true).value,
                    () -> {
                        Account a = store != null ? store.findById(slot.accountId) : null;
                        return a == null || a.proxy == null ? "" : a.proxy.trim();
                    },
                    () -> handleChannelAuthExpired(this),
                    () -> handleChannelUnsupportedVm(this),
                    () -> handleChannelTargetChanged(this));
            return activeChannel;
        }

        void revoke() {
            revoked = true;
            if (activeChannel != null) {
                try { activeChannel.close(); } catch (RuntimeException ignored) {}
                activeChannel = null;
            }
        }
    }

    private void handleChannelAuthExpired(MuseGrant grant) {
        if (cleared || grant.slot.grant != grant) return;
        revokeSlotGrant(grant.slot);
        grant.slot.authExpired = true;
        grant.slot.blockedCookieHash = grant.expectedCookieHash;
        invalidateCookieCache(grant.slot.accountId);
        if (onAuthExpired != null) onAuthExpired.accept(grant.slot.accountId);
        notifyStateChanged();
    }

    private void handleChannelUnsupportedVm(MuseGrant grant) {
        if (cleared || grant.slot.grant != grant) return;
        revokeSlotGrant(grant.slot);
        grant.slot.cvmUnsupported = true;
        grant.slot.blockedCookieHash = grant.expectedCookieHash;
        if (onUnsupportedVm != null) onUnsupportedVm.accept(grant.slot.accountId);
        notifyStateChanged();
    }

    private void handleChannelTargetChanged(MuseGrant grant) {
        if (cleared || grant.slot.grant != grant) return;
        MuseL3Log.w("target-changed acct=" + grant.slot.accountId + " re-bootstrapping");
        revokeSlotGrant(grant.slot);
        grant.slot.bootstrapFailures = 0;
        grant.slot.retryBootstrapAt = 0L;
        if (onUnsupportedVm != null) onUnsupportedVm.accept(grant.slot.accountId);
        notifyStateChanged();
    }
}
