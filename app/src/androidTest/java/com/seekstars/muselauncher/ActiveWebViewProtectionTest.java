package com.seekstars.muselauncher;

import static com.seekstars.muselauncher.AndroidTestSupport.invoke;
import static com.seekstars.muselauncher.AndroidTestSupport.onMain;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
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
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Real Activity and WebViews; no account login, network, microphone or file I/O for transfers. */
@RunWith(AndroidJUnit4.class)
public class ActiveWebViewProtectionTest {
    private final Context context = AndroidTestSupport.targetContext();
    private final MonitoringInstrumentation runner = (MonitoringInstrumentation)
            InstrumentationRegistry.getInstrumentation();
    private final String prefsName = "page_protection_" + UUID.randomUUID();
    @Rule public final TemporaryFolder files = new TemporaryFolder(context.getCacheDir());
    private ActivityScenario<MainActivity> scenario;
    private MainActivity activity;
    private LruAccountRegistry<WebView> pages;
    private long hiddenId, currentId;
    private WebView hidden, current;
    private boolean recording;

    private Field field(String name) throws Exception {
        Field field = MainActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private WebView page(long id) {
        WebView page = new WebView(activity);
        page.getSettings().setBlockNetworkLoads(true);
        ((ViewGroup) activity.findViewById(R.id.webContainer)).addView(page);
        pages.put(id, page);
        return page;
    }

    @Before @SuppressWarnings("unchecked") public void setUp() throws Exception {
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
                    @Override boolean hasActiveAudioRecording() { return recording; }
                    @Override protected void onCreate(Bundle state) {
                        AccountsStore store = new AccountsStore(this);
                        store.setAutoLoadOnStartup(false);
                        store.setWebViewCompatNoticeDismissed(true);
                        store.setLastUpdateCheckAt(System.currentTimeMillis());
                        super.onCreate(state);
                    }
                };
            }
        });
        scenario = ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(a -> activity = a);
        onMain(() -> {
            assertEquals(files.getRoot(), activity.getFilesDir());
            AccountsStore store = (AccountsStore) field("store").get(activity);
            assertEquals(AutoApproveHelper.LEVEL_OFF, store.getAutoApproveLevel());
            assertFalse(store.isSystemNotificationsEnabled());
            pages = (LruAccountRegistry<WebView>) field("webViews").get(activity);
            hiddenId = store.addDefault().id;
            currentId = store.addDefault().id;
            hidden = page(hiddenId);
            hidden.setVisibility(View.INVISIBLE);
            current = page(currentId);
            field("currentWebView").set(activity, current);
            return null;
        });
    }

    @After public void tearDown() throws Exception {
        try {
            if (scenario != null) {
                // pauseTimers is process-wide; restore it even after a failed assertion.
                if (current != null) runner.runOnMainSync(current::resumeTimers);
                AndroidTestSupport.closeScenario(scenario, activity);
            }
        } finally {
            runner.useDefaultInterceptingActivityFactory();
            context.deleteSharedPreferences(prefsName);
        }
    }

    private boolean protectedFromLru() throws Exception {
        return ((Set<?>) invoke(activity, "collectProtectedWebViewAccountIds", new Class<?>[0]))
                .contains(hiddenId);
    }

    private void checkProtection(Runnable release) throws Exception {
        AndroidTestSupport.backgroundTask(activity);
        onMain(() -> {
            assertTrue(field("inBackground").getBoolean(activity));
            assertFalse(field("timersPaused").getBoolean(activity));
            assertTrue(protectedFromLru());
            assertEquals(true, invoke(activity, "shouldKeepInactiveWebViewAlive",
                    new Class<?>[]{long.class}, hiddenId));
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
            assertSame(hidden, pages.get(hiddenId));
            assertNotNull(hidden.getParent());

            // L3 must neither cancel an independent protection nor pin idle pages under pressure.
            invoke(activity, "setAutoApproveLevel", new Class<?>[]{int.class},
                    AutoApproveHelper.LEVEL_FULL_BACKGROUND);
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE);
            assertSame(hidden, pages.get(hiddenId));
            release.run();
            assertFalse(protectedFromLru());
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
            assertFalse(pages.contains(hiddenId));
            assertNull(hidden.getParent());
            assertSame(current, pages.get(currentId));
            assertNotNull(current.getParent());
            return null;
        });
    }

    @Test public void activeRecordingKeepsTheHiddenCallAlive() throws Exception {
        onMain(() -> recording = true);
        checkProtection(() -> recording = false);
    }

    @Test public void endingRecordingRestoresIdlePolicyWithoutResumingActivity() throws Exception {
        onMain(() -> recording = true);
        AndroidTestSupport.backgroundTask(activity);
        onMain(() -> {
            android.os.Handler handler = (android.os.Handler) field("mainHandler").get(activity);
            Runnable recheck = (Runnable) field("recheckBackgroundResources").get(activity);
            assertTrue(handler.hasCallbacks(recheck));
            assertFalse(field("timersPaused").getBoolean(activity));
            recheck.run();
            assertTrue(handler.hasCallbacks(recheck));
            assertSame(hidden, pages.get(hiddenId));
            recording = false;
            recheck.run();
            assertFalse(handler.hasCallbacks(recheck));
            assertTrue(field("timersPaused").getBoolean(activity));
            assertTrue(field("delayedEvictPending").getBoolean(activity));
            ((Runnable) field("delayedEvictRunnable").get(activity)).run();
            assertFalse(pages.contains(hiddenId));
            assertSame(current, pages.get(currentId));
            return null;
        });
    }

    @Test public void activeNetworkGroupKeepsItsHiddenMemberAlive() throws Exception {
        MergedPoolStore pools = onMain(() -> (MergedPoolStore) field("mergedPools").get(activity));
        String id = pools.createPool("Offline", Arrays.asList(currentId, hiddenId), true,
                System.currentTimeMillis()).id;
        checkProtection(() -> assertTrue(pools.deletePool(id)));
    }

    @Test @SuppressWarnings("unchecked") public void downloadKeepsItsSourceAlive() throws Exception {
        Map<String, Object> downloads = onMain(() -> {
            var constructor = Class.forName(MainActivity.class.getName() + "$WebDownloadSession")
                    .getDeclaredConstructor(String.class, long.class, String.class, String.class,
                            String.class, String.class, String.class, CookieManager.class,
                            String.class, String.class, String.class);
            constructor.setAccessible(true);
            Map<String, Object> active = (Map<String, Object>) field("activeWebDownloads").get(activity);
            active.put("offline", constructor.newInstance("offline", hiddenId, "blob:offline", "", "",
                    "", "application/octet-stream", null, "", "", "offline.bin"));
            return active;
        });
        checkProtection(() -> downloads.remove("offline"));
    }
}
