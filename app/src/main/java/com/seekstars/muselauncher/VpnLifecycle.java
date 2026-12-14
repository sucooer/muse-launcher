package com.seekstars.muselauncher;

/** VPN 服务线程安全状态机。 */
public final class VpnLifecycle {

    public enum Phase { DOWN, STARTING, UP, FAILED, REVOKED }

    public enum Failure { NONE, EMPTY_LINK, PERMISSION_DENIED, CORE, ESTABLISH_NULL, HEV, FOREGROUND, CANCELLED, UNKNOWN }

    /** 不可变快照。 */
    public static final class Snapshot {
        public final long generation;
        public final Phase phase;
        public final Failure failure;
        public final String detail; // 永不为 null
        public final Boolean udpDnsOk;

        public Snapshot(long generation, Phase phase, Failure failure, String detail, Boolean udpDnsOk) {
            this.generation = generation;
            this.phase = phase;
            this.failure = failure;
            this.detail = detail == null ? "" : detail;
            this.udpDnsOk = udpDnsOk;
        }

        /** 启动是否已结束（非 STARTING）。 */
        public boolean isTerminalStart() { return phase != Phase.STARTING; }

        @Override public String toString() {
            // 安全输出：不含 detail
            return "Snapshot{gen=" + generation + ",phase=" + phase + ",failure=" + failure + ",udp=" + udpDnsOk + "}";
        }
    }

    private long generation = 0L;
    private Phase phase = Phase.DOWN;
    private Failure failure = Failure.NONE;
    private String detail = "";
    private Boolean udpDnsOk = null;
    private boolean revoked = false;

    /** 开始一次启动，递增代次。 */
    public synchronized long begin() {
        generation++;
        phase = Phase.STARTING;
        failure = Failure.NONE;
        detail = "";
        udpDnsOk = null;
        revoked = false; // 显式新启动解除本进程 revoke 抑制
        return generation;
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(generation, phase, failure, detail, udpDnsOk);
    }

    public synchronized boolean isStarting(long gen) {
        return gen == generation && phase == Phase.STARTING;
    }

    public synchronized boolean markUp(long gen) {
        if (!isStarting(gen)) return false;
        phase = Phase.UP;
        failure = Failure.NONE;
        detail = "";
        return true;
    }

    public synchronized boolean markFailed(long gen, Failure f, String d) {
        if (!isStarting(gen)) return false;
        phase = Phase.FAILED;
        failure = (f == null) ? Failure.UNKNOWN : f;
        detail = d == null ? "" : d;
        return true;
    }

    /** 用户取消：STARTING/UP -> DOWN(CANCELLED)；FAILED -> DOWN(NONE)；REVOKED 保持；DOWN 保持。 */
    public synchronized Snapshot cancel(String d) {
        String det = d == null ? "" : d;
        if (phase == Phase.REVOKED) {
            // 保持 REVOKED
        } else if (phase == Phase.FAILED) {
            phase = Phase.DOWN;
            failure = Failure.NONE;
            detail = det;
        } else if (phase == Phase.STARTING || phase == Phase.UP) {
            phase = Phase.DOWN;
            failure = Failure.CANCELLED;
            detail = det;
        } else { // DOWN
            phase = Phase.DOWN;
            failure = Failure.NONE;
            detail = det;
        }
        return snapshot();
    }

    /** 系统撤销：任意阶段 -> REVOKED，同代次。 */
    public synchronized Snapshot markRevoked(String d) {
        phase = Phase.REVOKED;
        failure = Failure.NONE;
        detail = d == null ? "" : d;
        revoked = true;
        return snapshot();
    }

    /** 服务销毁：只有 UP/STARTING 变 DOWN；FAILED 原因与 REVOKED 必须保留给 UI/onResume。 */
    public synchronized Snapshot markDown() {
        if (phase == Phase.UP || phase == Phase.STARTING) {
            phase = Phase.DOWN;
            failure = Failure.NONE;
            detail = "";
            udpDnsOk = null;
        }
        return snapshot();
    }

    public synchronized boolean setUdpDns(long gen, boolean ok) {
        if (gen != generation || phase != Phase.UP) return false;
        udpDnsOk = ok;
        return true;
    }

    public synchronized boolean wasRevoked() { return revoked; }

    // ---- 自启动决策 ----

    public enum Action { SKIP, START_VPN, START_APP_CORE, NO_CORE }

    public static final class Decision {
        public final Action action;
        public final String reason;
        public final boolean warnUnauthorized;

        public Decision(Action action, String reason, boolean warnUnauthorized) {
            this.action = action;
            this.reason = reason;
            this.warnUnauthorized = warnUnauthorized;
        }
    }

    public static Decision decideAutostart(boolean autoStartAllowed, boolean scopeVpn, boolean globalEmpty,
                                           boolean vpnAuthorized, boolean vpnUpOrStarting,
                                           boolean effectiveEmpty, boolean needsCore) {
        if (!autoStartAllowed) return new Decision(Action.SKIP, "safe-mode", false);
        if (scopeVpn && !globalEmpty && vpnUpOrStarting) return new Decision(Action.SKIP, "vpn-already", false);
        if (scopeVpn && !globalEmpty && vpnAuthorized) return new Decision(Action.START_VPN, "vpn-authorized", false);
        if (scopeVpn && !globalEmpty && !vpnAuthorized) return new Decision(Action.START_APP_CORE, "vpn-unauthorized", true);
        if (effectiveEmpty) return new Decision(Action.SKIP, scopeVpn ? "vpn-empty-global" : "empty", false);
        if (!needsCore) return new Decision(Action.NO_CORE, scopeVpn ? "vpn-empty-global-no-core" : "no-core", false);
        return new Decision(Action.START_APP_CORE, scopeVpn ? "vpn-empty-global" : "app", false);
    }

    /** 恢复时是否应重新拉起（本进程内被撤销则不打扰用户）。 */
    public static boolean shouldRelaunchOnResume(boolean autoStartAllowed, boolean scopeVpn, boolean globalEmpty,
                                                 boolean vpnAuthorized, boolean vpnUpOrStarting,
                                                 boolean revokedInProcess) {
        return autoStartAllowed && scopeVpn && !globalEmpty && vpnAuthorized
                && !vpnUpOrStarting && !revokedInProcess;
    }

    /** 启动失败后回滚作用域到尝试前。 */
    public static boolean scopeAfterFailedStart(boolean previousScope) {
        return previousScope;
    }
}
