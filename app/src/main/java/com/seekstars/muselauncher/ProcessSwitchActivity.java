package com.seekstars.muselauncher;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Process;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 轻量独立进程（{@code android:process=":switcher"}）切换跳板页。
 *
 * 1. 只转发一次性内部交接令牌（{@link #EXTRA_HANDOFF_TOKEN}），目标账号与 URL 由主进程从内部
 *    {@link WebViewIsolationManager} 校验消费，防止外部 Intent 伪造；
 * 2. 终止旧主进程并等待其 {@code /proc/<pid>} 退出（最长 2000ms）；
 * 3. 若用户交接中途按 Home 切到后台，挂起重启并在用户回到前台（{@link #onResume()}）时自动完成拉起，
 *    避免被中断后应用卡死或无响应。
 *
 * 关键约束：本进程绝不实例化任何 WebView 或访问 android.webkit.*。
 */
public class ProcessSwitchActivity extends AppCompatActivity {

    public static final String EXTRA_MAIN_PID = "switch_main_pid";
    public static final String EXTRA_HANDOFF_TOKEN = "switch_handoff_token";
    public static final String EXTRA_DARK_THEME = "switch_dark_theme";

    private static final long MAX_WAIT_EXIT_MS = 2000L;
    private static final long POLL_INTERVAL_MS = 20L;

    private final AtomicBoolean workerDone = new AtomicBoolean(false);
    private final AtomicBoolean relaunched = new AtomicBoolean(false);
    private volatile boolean resumed = false;
    private String handoffToken = "";

    public static Intent buildIntent(Context context, int mainPid, String handoffToken, boolean darkTheme) {
        Intent i = new Intent(context, ProcessSwitchActivity.class);
        i.putExtra(EXTRA_MAIN_PID, mainPid);
        i.putExtra(EXTRA_HANDOFF_TOKEN, handoffToken == null ? "" : handoffToken);
        i.putExtra(EXTRA_DARK_THEME, darkTheme);
        i.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        return i;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean dark = getIntent().getBooleanExtra(EXTRA_DARK_THEME, true);
        int bgColor = dark ? 0xFF0D0F14 : 0xFFF7F8FA;
        if (getWindow() != null) {
            getWindow().setBackgroundDrawable(new ColorDrawable(bgColor));
        }
        View blank = new View(this);
        blank.setBackgroundColor(bgColor);
        setContentView(blank);

        final int mainPid = getIntent().getIntExtra(EXTRA_MAIN_PID, -1);
        handoffToken = getIntent().getStringExtra(EXTRA_HANDOFF_TOKEN);
        if (handoffToken == null) handoffToken = "";

        new Thread(() -> {
            if (mainPid > 0 && mainPid != Process.myPid()) {
                try {
                    Process.killProcess(mainPid);
                } catch (Throwable ignored) {
                }
                long deadline = System.currentTimeMillis() + MAX_WAIT_EXIT_MS;
                File procEntry = new File("/proc/" + mainPid);
                while (procEntry.exists() && System.currentTimeMillis() < deadline) {
                    try {
                        Thread.sleep(POLL_INTERVAL_MS);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            }
            workerDone.set(true);
            runOnUiThread(this::tryRelaunchMainIfForeground);
        }, "muse-process-switch").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        tryRelaunchMainIfForeground();
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    private void tryRelaunchMainIfForeground() {
        if (!workerDone.get() || !resumed || isFinishing() || isDestroyed()) return;
        if (!relaunched.compareAndSet(false, true)) return;
        Intent relaunch = new Intent(ProcessSwitchActivity.this, MainActivity.class);
        relaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TASK
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        if (!handoffToken.isEmpty()) {
            relaunch.putExtra(EXTRA_HANDOFF_TOKEN, handoffToken);
        }
        startActivity(relaunch);
        overridePendingTransition(0, 0);
        finish();
        overridePendingTransition(0, 0);
    }
}
