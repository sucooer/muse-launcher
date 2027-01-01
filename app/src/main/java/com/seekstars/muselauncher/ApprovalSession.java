package com.seekstars.muselauncher;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.function.LongPredicate;

/** Process-local state held by the started service. No Activity or WebView reference. */
final class ApprovalSession {
    final Handler handler = new Handler(Looper.getMainLooper());
    final TaskBoardStore tasks = new TaskBoardStore();
    final NativeApprovalClient approvals = new NativeApprovalClient(SystemClock::elapsedRealtime,
            handler::post, this::canPoll, this::onTask);
    AccountsStore store;
    ApprovalGateway gateway;
    MuseNativeApprovalProvider museProvider;
    BackgroundApprovalService host;
    Runnable uiObserver;
    LongPredicate networkPoolRequired;
    boolean offline;

    ApprovalSession(AccountsStore store) {
        this.store = store;
        approvals.setExtendedPolicy(() -> this.store != null && this.store.isAutoApproveExtendedEnabled());
        // A process restart is not consent to silently fall back to a page writer.
        if (store.getAutoApproveLevel() == AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            for (Account account : store.all()) {
                if (store.hasNativeApprovalSelection(account.id)) approvals.requireAuthorization(account.id);
            }
        }
    }

    boolean enable(long id, NativeApprovalClient.Grant grant) {
        if (!eligible(id) || !approvals.enable(id, grant)) return false;
        if (museProvider == null || museProvider.offer(id) != grant) {
            store.setNativeApprovalSelected(id, true);
        }
        return true;
    }

    /** External OAuth gateway builds do not implement per-account proxies; never silently go direct. */
    boolean eligibleForGateway(long id) {
        Account a = store.findById(id);
        return store.getAutoApproveLevel() == AutoApproveHelper.LEVEL_FULL_BACKGROUND
                && a != null && !a.hibernated && (a.proxy == null || a.proxy.trim().isEmpty());
    }

    boolean eligible(long id) {
        Account a = store.findById(id);
        if (store.getAutoApproveLevel() != AutoApproveHelper.LEVEL_FULL_BACKGROUND
                || a == null || a.hibernated) return false;
        if (a.proxy == null || a.proxy.trim().isEmpty()) return true;
        return museProvider != null
                && MuseNativeApprovalProvider.isProxyRouteValid(a.proxy)
                && (museProvider.offer(id) != null || museProvider.isEligibleForMuseNative(id));
    }

    boolean isNetworkPoolProtected(long id) {
        return networkPoolRequired != null && networkPoolRequired.test(id);
    }

    void notifyChanged() {
        if (host != null) host.wake();
        else if (uiObserver != null) uiObserver.run();
    }

    void handleMuseAuthExpired(long id) {
        if (approvals.enabled(id) || store.hasNativeApprovalSelection(id)) {
            approvals.requireAuthorization(id);
        }
    }

    void handleMuseUnsupportedVm(long id) {
        // CVM accounts require browser attestation; cleanly fall back to WebView without pausing.
        approvals.disable(id);
    }

    /** Reconcile headless Muse accounts when no Activity is bound. */
    void reconcileHeadlessMuseAccounts() {
        if (museProvider == null || offline
                || store.getAutoApproveLevel() != AutoApproveHelper.LEVEL_FULL_BACKGROUND) return;
        for (Account account : store.all()) {
            if (account.hibernated || isNetworkPoolProtected(account.id)) continue;
            if (!museProvider.isEligibleForMuseNative(account.id)
                    || museProvider.isUserOptedOut(account.id)
                    || museProvider.isCvmUnsupported(account.id)) continue;
            museProvider.ensureBootstrapped(account.id, null);
            NativeApprovalClient.Grant grant = museProvider.offer(account.id);
            if (grant != null && !approvals.owns(account.id)) {
                if (enable(account.id, grant)) approvals.attachDetached(account.id);
            }
        }
    }

    private boolean canPoll(long id) {
        return host != null && !offline && eligible(id) && host.canPoll(id);
    }

    private void onTask(long id, TaskBoardStore.ParsedTaskEvent event) {
        if (host == null || host.deliverTask(id, event)) return;
        if (store.isTaskBoardEnabled() || store.isTaskHistoryEnabled()) {
            tasks.reportEvent(id, event.type, event.url, event.title, event.summary, System.currentTimeMillis());
        }
    }

    void networkChanged(boolean unavailable) {
        offline = unavailable;
        approvals.pause();
        if (museProvider != null) museProvider.onNetworkChanged(unavailable);
        notifyChanged();
    }

    /** Called when CPU wakes after a long Doze/sleep gap to drop stale idle sockets without aborting in-flight writes. */
    void onCpuWakeFromSleep() {
        approvals.pauseIdle();
        if (museProvider != null) museProvider.onNetworkChanged(false);
    }

    void wakeAtExpiry(long delay) {
        handler.postDelayed(() -> {
            if (host != null) host.wake();
            else approvals.hasWork(this::eligible);
        }, delay);
    }

    void clear() {
        handler.removeCallbacksAndMessages(null);
        approvals.disableAll();
        if (gateway != null) gateway.clear();
        if (museProvider != null) {
            museProvider.clear();
            museProvider = null;
        }
    }
}
