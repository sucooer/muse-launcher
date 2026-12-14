package com.seekstars.muselauncher;

import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;

/**
 * 代理核心启动的单飞（singleflight）仲裁：纯逻辑，不依赖 Android，
 * 也不关心核心具体是谁（Xray/mihomo 都一样），只管请求之间怎么合并/取代。
 *
 * 1.7.3 真机 bug：冷启动时 autostart 后台先阻塞 ensure(同一链接)，
 * 40–60ms 后 apply 又 ensureAsync(同一链接)。旧代码阻塞版不登记
 * pendingLink、且每个请求无条件递增代次，于是第一个启动被自己人
 * supersede 并返回「已被新的代理请求取代」，UI 当失败弹 toast，
 * 第二个 100ms 后却成功。节点没问题，是代次无条件取代。
 *
 * 规则：
 * 1. 同一配置（同一 target 字符串）并发只启动一次，后到者合并到同一次
 *    启动、共享真实成功/失败结果，绝不取代、绝不重启核心。
 * 2. 只有配置真的变了（不同 target）或 stop 才取代旧请求。旧 owner
 *    在轮询/拿到工作锁时发现自己不再是 current，自行清理并以
 *    {@link #SUPERSEDED_ERROR} 完成，等待者拿到可区分的结果。
 * 3. stop 记一代 pending stop：stop 之后来的新启动递增代次，旧 stop
 *    拿到工作锁时发现不 current 就跳过，不会杀掉新核心；stop 进行中
 *    同链接请求不会走「已在运行」快捷（旧核心还活着但马上要被停），
 *    而是排队重新启动。
 *
 * 状态全部由本对象 monitor 保护；这里绝不拿 ProxyCore 的工作锁，
 * 等待者等 latch 时也不持任何锁，所以不会和持锁启动的 owner 死锁。
 */
final class ProxyStartSingleflight {

    /** 被不同配置/stop 取代时的固定文案；UI 用 isSuperseded 判定，不要当失败。 */
    static final String SUPERSEDED_ERROR = "已被新的代理请求取代";

    static boolean isSuperseded(String err) {
        return SUPERSEDED_ERROR.equals(err);
    }

    /** 一次启动：owner 负责跑并 complete，合并进来的等待者共享结果。 */
    static final class Flight {
        final String target;
        final long generation;
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile String result;
        private volatile boolean completed;
        /** 真正新启动成功（端口就绪）才置位；「已在运行」快捷不算，用于决定是否通知 ready。 */
        volatile boolean freshStart;

        Flight(String target, long generation) {
            this.target = target;
            this.generation = generation;
        }

        /** 等 owner 的真实结果（null=成功）。被中断也继续等，最后恢复中断标志。 */
        String awaitResult() {
            boolean interrupted = false;
            for (;;) {
                try {
                    done.await();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
            return result;
        }

        /** 只生效一次；result 在 countDown 之前写，保证等待者可见。 */
        synchronized void complete(String r) {
            if (completed) return;
            result = r;
            completed = true;
            done.countDown();
        }
    }

    static final class Claim {
        enum Kind { OWNER, JOINED, ALREADY_RUNNING }

        final Kind kind;
        /** ALREADY_RUNNING 时为 null。 */
        final Flight flight;

        Claim(Kind kind, Flight flight) {
            this.kind = kind;
            this.flight = flight;
        }
    }

    private long generation;
    private Flight current;
    /** 0 = 无 pending stop。 */
    private long pendingStopGeneration;

    /**
     * 认领一次启动。alreadyRunning 只在「无 in-flight 且无 pending stop」
     * 时调用（调用方保证它快速、不拿工作锁）：有 in-flight 说明有更新请求
     * 正在换核心，有 pending stop 说明旧核心马上要被停，这两种情况旧核心
     * 就算还活着也不能走「已在运行」快捷。
     */
    synchronized Claim claim(String target, BooleanSupplier alreadyRunning) {
        String t = target == null ? "" : target;
        if (current != null && current.target.equals(t)) {
            // 同配置合并：不递增代次、不重启，共享同一次启动
            return new Claim(Claim.Kind.JOINED, current);
        }
        if (current == null && pendingStopGeneration == 0 && alreadyRunning.getAsBoolean()) {
            return new Claim(Claim.Kind.ALREADY_RUNNING, null);
        }
        // 不同配置（或 stop 之后）：新一代取代旧的。旧 Flight 不在这里
        // complete——它的 owner 会发现不再 current 并自行清理完成，
        // owner 的 finally 保证等待者不会挂死。
        generation++;
        pendingStopGeneration = 0;
        current = new Flight(t, generation);
        return new Claim(Claim.Kind.OWNER, current);
    }

    /** 正在启动的 target（无 in-flight 为 null）；订阅更新后判断是否要重启。 */
    synchronized String currentTarget() {
        return current == null ? null : current.target;
    }

    synchronized boolean isCurrent(Flight f) {
        return current == f;
    }

    /** 这一代之后没有更新的启动/stop（flight 完成后 current 已清，只能比代次）。 */
    synchronized boolean isLatestGeneration(long gen) {
        return generation == gen;
    }

    /**
     * 完成一次启动：结果共享给等待者；失败也清 current，下一次同配置
     * 请求能重新认领重试。旧 flight 的 complete 不会清掉更新的 current。
     */
    synchronized void complete(Flight f, String result) {
        if (current == f) current = null;
        f.complete(result);
    }

    synchronized long requestStop() {
        generation++;
        current = null;
        pendingStopGeneration = generation;
        return generation;
    }

    synchronized boolean isStopCurrent(long gen) {
        return generation == gen && pendingStopGeneration == gen;
    }

    synchronized void finishStop(long gen) {
        // 只清自己这一代，不能清掉更新的 stop
        if (pendingStopGeneration == gen) pendingStopGeneration = 0;
    }
}
