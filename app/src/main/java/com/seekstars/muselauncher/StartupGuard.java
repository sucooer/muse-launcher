package com.seekstars.muselauncher;

/**
 * 纯决策逻辑：启动保护。
 *
 * 背景：旧版本从未持久化 last-seen versionCode 与"连续未完成启动"计数，
 * 升级后这些键缺失（读到 0）。历史上曾因已失效的代理阻塞启动、加上持久化
 * 的全屏标志把所有 chrome 隐藏，导致黑屏。
 *
 * 本类只做决策，Activity 负责持久化结果。绝不清理账号/登录/代理配置，
 * 只清理"恢复性质"的状态（全屏标志）和临时安全模式。
 */
public final class StartupGuard {

    /** 连续这么多次启动都没到达首帧，则下一次启动进入安全模式。 */
    public static final int SAFE_MODE_THRESHOLD = 2;

    /** 连续启动计数的上限，避免无限增长。 */
    private static final int STREAK_CAP = 99;

    private StartupGuard() {
    }

    public static final class Plan {
        /** 上次记录的版本 != 当前版本（包括旧版本缺失的 0 与全新安装）。 */
        public final boolean firstRunOfVersion;
        /** firstRunOfVersion 且存在既有用户状态 => 清理了坏的恢复状态，UI 应提示 Toast。 */
        public final boolean healedLegacyState;
        /** 连续未完成启动达到阈值 => 进入安全模式。 */
        public final boolean safeMode;
        /** 需要清除持久化的全屏标志。 */
        public final boolean clearPersistedFullscreen;
        /** 本次启动结束后是否应恢复全屏。 */
        public final boolean restoreFullscreen;
        /** 是否自动启动代理（代理路径已改为非阻塞）。 */
        public final boolean autoStartProxy;
        /** 启动时是否扫描插件。 */
        public final boolean scanPluginsAtStartup;
        /** 现在应写入的未完成启动计数（本次计为 pending）；Activity 在首帧后写 0。 */
        public final int streakToPersist;
        /** 应写入的版本号。 */
        public final long versionToPersist;

        Plan(boolean firstRunOfVersion,
             boolean healedLegacyState,
             boolean safeMode,
             boolean clearPersistedFullscreen,
             boolean restoreFullscreen,
             boolean autoStartProxy,
             boolean scanPluginsAtStartup,
             int streakToPersist,
             long versionToPersist) {
            this.firstRunOfVersion = firstRunOfVersion;
            this.healedLegacyState = healedLegacyState;
            this.safeMode = safeMode;
            this.clearPersistedFullscreen = clearPersistedFullscreen;
            this.restoreFullscreen = restoreFullscreen;
            this.autoStartProxy = autoStartProxy;
            this.scanPluginsAtStartup = scanPluginsAtStartup;
            this.streakToPersist = streakToPersist;
            this.versionToPersist = versionToPersist;
        }
    }

    public static Plan decide(long storedVersionCode,
                              long currentVersionCode,
                              int incompleteStreak,
                              boolean persistedFullscreen,
                              boolean hasExistingState) {
        // 1. 清理输入：负的连续计数归零；currentVersionCode <= 0 视作无版本变化，避免死循环。
        int streak = incompleteStreak < 0 ? 0 : incompleteStreak;
        long effectiveCurrent = currentVersionCode <= 0 ? storedVersionCode : currentVersionCode;

        // 2. 版本变化判定（旧版本缺失键读到 0，会与当前版本不同）。
        boolean firstRunOfVersion = storedVersionCode != effectiveCurrent;

        if (firstRunOfVersion) {
            // 3. 版本变化：给一次干净的正常尝试，清除恢复性质状态；安全模式让位。
            //    旧版本可能残留全屏标志，先清掉；仅清理恢复状态，不动账号/登录/代理配置。
            boolean healed = hasExistingState;
            return new Plan(
                    true,                       // firstRunOfVersion
                    healed,                     // healedLegacyState
                    false,                      // safeMode：版本变化获得一次干净尝试
                    persistedFullscreen,        // clearPersistedFullscreen
                    false,                      // restoreFullscreen：绝不在版本变化时恢复全屏
                    true,                       // autoStartProxy：代理路径已非阻塞
                    true,                       // scanPluginsAtStartup
                    1,                          // streakToPersist：本次 pending，丢弃旧计数
                    effectiveCurrent            // versionToPersist
            );
        }

        if (streak >= SAFE_MODE_THRESHOLD) {
            // 4. 安全模式：代理阻塞曾导致黑屏，故不自动启动代理、不扫描插件、不恢复全屏。
            //    清除持久化全屏标志，避免再次把 chrome 藏起来。
            int nextStreak = Math.min(streak + 1, STREAK_CAP);
            return new Plan(
                    false,                      // firstRunOfVersion
                    false,                      // healedLegacyState
                    true,                       // safeMode
                    persistedFullscreen,        // clearPersistedFullscreen
                    false,                      // restoreFullscreen
                    false,                      // autoStartProxy
                    false,                      // scanPluginsAtStartup
                    nextStreak,                 // streakToPersist
                    effectiveCurrent            // versionToPersist
            );
        }

        // 5. 正常启动路径。
        int nextStreak = Math.min(streak + 1, STREAK_CAP);
        return new Plan(
                false,                          // firstRunOfVersion
                false,                          // healedLegacyState
                false,                          // safeMode
                false,                          // clearPersistedFullscreen
                persistedFullscreen,            // restoreFullscreen
                true,                           // autoStartProxy
                true,                           // scanPluginsAtStartup
                nextStreak,                     // streakToPersist
                effectiveCurrent                // versionToPersist
        );
    }

    /** 首帧到达后 Activity 应写入的连续未完成启动计数。 */
    public static int streakAfterSuccessfulStartup() {
        return 0;
    }
}
