package com.seekstars.muselauncher;

import static com.seekstars.muselauncher.AndroidTestSupport.await;
import static com.seekstars.muselauncher.AndroidTestSupport.invoke;
import static com.seekstars.muselauncher.AndroidTestSupport.onMain;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.util.SparseArray;
import android.view.ViewGroup;
import android.webkit.WebView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.MonitoringInstrumentation;
import androidx.test.runner.intercepting.InterceptingActivityFactory;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Uses real JS bridge and OS notifications, with an isolated store and no network loads. */
@RunWith(AndroidJUnit4.class)
public class TaskSettingsRuntimeTest {
    private AccountsStore accounts;
    private TaskBoardStore tasks;
    private long sourceId;
    private final AtomicReference<String> navigated = new AtomicReference<>();
    private final Context context = AndroidTestSupport.targetContext();
    private final MonitoringInstrumentation runner = (MonitoringInstrumentation)
            InstrumentationRegistry.getInstrumentation();
    private final String prefsName = "task_test_" + UUID.randomUUID();
    @Rule public final TemporaryFolder files = new TemporaryFolder(context.getCacheDir());
    private ActivityScenario<MainActivity> scenario;
    private MainActivity activity;
    private Intent initialIntent;
    private WebView page;

    @Before public void setUp() throws Exception {
        assumeTrue("Only run on an empty test profile", "[]".equals(context
                .getSharedPreferences("accounts", Context.MODE_PRIVATE).getString("list", "[]")));
        SharedPreferences isolated = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        runner.interceptActivityUsing(new InterceptingActivityFactory() {
            @Override public boolean shouldIntercept(ClassLoader loader, String name, Intent intent) {
                return MainActivity.class.getName().equals(name);
            }
            @Override public Activity create(ClassLoader loader, String name, Intent intent) {
                return new MainActivity() {
                    @Override public File getFilesDir() { return files.getRoot(); }
                    @Override public SharedPreferences getSharedPreferences(String key, int mode) {
                        return "accounts".equals(key) ? isolated : super.getSharedPreferences(key, mode);
                    }
                    @Override protected void onCreate(Bundle state) {
                        AccountsStore fixture = new AccountsStore(this);
                        fixture.setAutoLoadOnStartup(false);
                        fixture.setWebViewCompatNoticeDismissed(true);
                        fixture.setLastUpdateCheckAt(System.currentTimeMillis());
                        super.onCreate(state);
                    }
                };
            }
        });
        scenario = ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(a -> {
            activity = a;
            initialIntent = a.getIntent();
        });
        assertEquals(files.getRoot(), onMain(activity::getFilesDir));
    }

    @After public void tearDown() {
        try {
            if (scenario != null) {
                // ActivityScenario filters lifecycle events by the original launch intent.
                // A real notification tap replaces it in MainActivity.onNewIntent().
                if (activity != null) runner.runOnMainSync(() -> activity.setIntent(initialIntent));
                scenario.close();
            }
        } finally {
            runner.useDefaultInterceptingActivityFactory();
            context.deleteSharedPreferences(prefsName);
            if (sourceId > 0) MuseNotificationManager.cancelTaskNotifications(context, sourceId);
        }
    }

    private Field field(String name) throws NoSuchFieldException {
        Field field = MainActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private String js(String script) throws Exception {
        AtomicReference<String> result = new AtomicReference<>();
        onMain(() -> { page.evaluateJavascript(script, result::set); return null; });
        await(() -> result.get() != null);
        return result.get();
    }

    @SuppressWarnings("unchecked")
    private void installPage(boolean hidden) throws Exception {
        onMain(() -> {
            accounts = (AccountsStore) field("store").get(activity);
            tasks = (TaskBoardStore) field("taskBoard").get(activity);
            sourceId = accounts.addDefault().id;
            if (hidden) accounts.addDefault();
            page = new WebView(activity) {
                @Override public void loadUrl(String url) { navigated.set(url); }
            };
            page.getSettings().setJavaScriptEnabled(true);
            page.getSettings().setBlockNetworkLoads(true);
            var constructor = Class.forName(MainActivity.class.getName() + "$MuseTaskBridge")
                    .getDeclaredConstructor(MainActivity.class, long.class);
            constructor.setAccessible(true);
            page.addJavascriptInterface(constructor.newInstance(activity, sourceId), "MuseTask");
            ((ViewGroup) activity.findViewById(R.id.webContainer)).addView(page);
            ((LruAccountRegistry<WebView>) field("webViews").get(activity)).put(sourceId, page);
            ((SparseArray<Boolean>) field("webLoaded").get(activity)).put((int) sourceId, true);
            if (!hidden) field("currentWebView").set(activity, page);
            page.loadDataWithBaseURL("https://muse.ai/", "<title>ready</title>", "text/html", "UTF-8", "https://muse.ai/");
            return null;
        });
        await(() -> page.getProgress() == 100 && "ready".equals(page.getTitle()));
        assertEquals("https://muse.ai/", onMain(page::getUrl));
    }

    private void configure(boolean panel, boolean history, boolean alerts) throws Exception {
        onMain(() -> {
            Class<?>[] flag = {boolean.class};
            invoke(activity, "setTaskHistoryEnabled", flag, history);
            invoke(activity, "setSystemNotificationsEnabled", flag, alerts);
            invoke(activity, "setTaskBoardEnabled", flag, panel);
            return null;
        });
        assertEquals("panel=" + panel + " history=" + history + " alerts=" + alerts,
                Boolean.toString(panel || history || alerts),
                js("!!(window.__museTaskProbe && window.__museTaskProbe.isRunning())"));
    }

    private void emit(String type, String chat) throws Exception {
        js("MuseTask.onTaskEvent(JSON.stringify({__museTask:true,type:'" + type
                + "',url:'https://muse.ai/chat/" + chat + "',title:'same'}))");
        runner.waitForIdleSync();
    }

    @Test public void allEightModesControlLiveProbeMemoryAndDiskSeparately() throws Exception {
        installPage(false);
        int live = 0, saved = 0;
        for (int mask = 0; mask < 8; mask++) {
            boolean panel = (mask & 1) != 0, history = (mask & 2) != 0;
            configure(panel, history, (mask & 4) != 0);
            emit("started", "test" + mask);
            emit("completed", "test" + mask);
            if (panel || history) live++;
            if (history) saved++;
            assertEquals("live " + mask, live, tasks.snapshot().completedCount);
            assertEquals("saved " + mask, saved, new TaskBoardStore(accounts).snapshot().completedCount);
        }
        configure(false, false, false);
        assertEquals(6, tasks.snapshot().completedCount);
        assertEquals(4, new TaskBoardStore(accounts).snapshot().completedCount);
        assertEquals(0, notices().length);
    }

    private StatusBarNotification[] notices() {
        return Arrays.stream(context.getSystemService(NotificationManager.class).getActiveNotifications())
                .filter(n -> n.getId() == MuseNotificationManager.notificationId(sourceId, MuseNotificationManager.CHANNEL_TASKS))
                .toArray(StatusBarNotification[]::new);
    }

    @Test public void notificationsOnlyKeepOriginalTargetAcrossDuplicateAndSameTitle() throws Exception {
        assumeTrue("POST_NOTIFICATIONS required", MuseNotificationManager.areSystemNotificationsEnabled(context));
        installPage(true);
        configure(false, false, true);
        emit("completed", "one");
        await(() -> notices().length == 1);
        StatusBarNotification first = notices()[0];
        emit("completed", "one?reload=1");
        emit("completed", "two");
        await(() -> notices().length == 2);
        StatusBarNotification original = Arrays.stream(notices()).filter(n -> n.getKey().equals(first.getKey()))
                .findFirst().orElseThrow();
        assertEquals(first.getPostTime(), original.getPostTime());
        assertEquals(0, tasks.snapshot().totalCount());
        assertEquals("", accounts.getTaskBoardSnapshotJson());
        first.getNotification().contentIntent.send();
        await(() -> "https://muse.ai/chat/one".equals(navigated.get()));
        assertEquals(sourceId, accounts.getCurrentId());
        assertEquals(0, tasks.snapshot().totalCount());
    }
}
