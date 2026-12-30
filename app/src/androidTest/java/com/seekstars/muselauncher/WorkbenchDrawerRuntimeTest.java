package com.seekstars.muselauncher;

import static com.seekstars.muselauncher.AndroidTestSupport.await;
import static com.seekstars.muselauncher.AndroidTestSupport.click;
import static com.seekstars.muselauncher.AndroidTestSupport.dialogWith;
import static com.seekstars.muselauncher.AndroidTestSupport.find;
import static com.seekstars.muselauncher.AndroidTestSupport.onMain;
import static com.seekstars.muselauncher.AndroidTestSupport.text;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import androidx.drawerlayout.widget.DrawerLayout;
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
import java.util.Collection;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Exercise the real drawer and its popup without ever opening an account WebView. */
@RunWith(AndroidJUnit4.class)
public class WorkbenchDrawerRuntimeTest {
    private final Context context = AndroidTestSupport.targetContext();
    private final MonitoringInstrumentation runner = (MonitoringInstrumentation)
            InstrumentationRegistry.getInstrumentation();
    @Rule public final TemporaryFolder files = new TemporaryFolder(context.getCacheDir());
    private final String prefsName = "drawer_test_" + UUID.randomUUID();
    private final AtomicInteger warmUps = new AtomicInteger();
    private final AtomicInteger sends = new AtomicInteger();
    private ActivityScenario<MainActivity> scenario;
    private MainActivity activity;
    private DrawerLayout drawer;
    private View content;
    private View list;
    private EditText search;
    private final Account soon = new Account(801, "Amber");
    private final Account unknown = new Account(802, "Birch");
    private final Account limited = new Account(803, "Cedar");
    private final Account sleeping = new Account(804, "Dune");

    @Before public void setUp() throws Exception {
        assumeTrue("Only run on an empty test profile", new AccountsStore(context).all().isEmpty());
        // Keep both the account snapshot and the local favorites/templates outside the app profile.
        SharedPreferences isolated = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        runner.interceptActivityUsing(new InterceptingActivityFactory() {
            @Override public boolean shouldIntercept(ClassLoader loader, String name, Intent intent) {
                return MainActivity.class.getName().equals(name);
            }
            @Override public Activity create(ClassLoader loader, String name, Intent intent) {
                return new MainActivity() {
                    // Observe even short-lived requests and do not let a regression reach the network.
                    @Override public void pinTextChannelAccounts(String ownerTag, Collection<Long> accountIds) {
                        warmUps.incrementAndGet();
                    }
                    @Override public String sendTextChannelTurn(String requestId, long accountId,
                            String prompt, boolean newChat, String stopMarker, String ownerTag,
                            TextChannelCallback callback) {
                        sends.incrementAndGet();
                        return "offline";
                    }
                    @Override public File getFilesDir() { return files.getRoot(); }
                    @Override public SharedPreferences getSharedPreferences(String key, int mode) {
                        return "accounts".equals(key) ? isolated : super.getSharedPreferences(key, mode);
                    }
                    @Override protected void onCreate(android.os.Bundle state) {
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
        scenario.onActivity(a -> activity = a);
        onMain(() -> {
            assertEquals(files.getRoot(), activity.getFilesDir());
            AccountsStore store = (AccountsStore) activityField("store");
            assertTrue(store.all().isEmpty());
            drawer = activity.findViewById(R.id.drawerLayout);
            content = activity.findViewById(R.id.drawerContent);
            list = activity.findViewById(R.id.accountList);
            search = activity.findViewById(R.id.drawerSearch);
            return null;
        });
        openDrawer();
    }

    private void addOfflineAccounts() throws Exception {
        onMain(() -> {
            AccountsStore store = (AccountsStore) activityField("store");
            // Insert after startup so even the first login probe has no account to inspect.
            soon.weeklyResetAtMs = System.currentTimeMillis() + 3_600_000L;
            soon.tags.add("shared");
            unknown.tags.add("shared");
            limited.weeklyPercentUsed = 100;
            sleeping.hibernated = true;
            for (Account account : Arrays.asList(soon, unknown, limited, sleeping)) {
                account.avatar = account.name.substring(0, 1);
                store.all().add(account);
            }
            search.setText("");
            return null;
        });
    }

    private Object activityField(String name) throws ReflectiveOperationException {
        Field field = MainActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(activity);
    }

    private void enableAllWorkbenchShortcuts() throws Exception {
        onMain(() -> {
            AccountsStore store = (AccountsStore) activityField("store");
            store.setQuickAskEnabled(true);
            store.setDualCompareEnabled(true);
            store.setFavoritesEnabled(true);
            store.setTemplatesEnabled(true);
            java.lang.reflect.Method refresh = MainActivity.class.getDeclaredMethod("refreshWorkbenchBarVisibility");
            refresh.setAccessible(true);
            refresh.invoke(activity);
            return null;
        });
    }

    @Test public void workbenchShortcutsHiddenByDefaultAndControlledFromGlobalSettings() throws Exception {
        scenario.onActivity(a -> {
            View bar = content.findViewById(R.id.drawerWorkbenchBar);
            assertEquals(View.GONE, bar.getVisibility());
            assertFalse(bar.isShown());
        });

        android.app.Dialog settings = onMain(() -> {
            java.lang.reflect.Method m = MainActivity.class.getDeclaredMethod("showGlobalSettingsDialog");
            m.setAccessible(true);
            m.invoke(activity);
            return (android.app.Dialog) activityField("globalSettingsDialog");
        });
        try {
            onMain(() -> {
                assertEquals(View.VISIBLE, settings.findViewById(R.id.gsPageHome).getVisibility());
                assertEquals(View.GONE, settings.findViewById(R.id.gsPageWorkbench).getVisibility());
                assertEquals(View.GONE, settings.findViewById(R.id.gsBtnBack).getVisibility());
                TextView summary = settings.findViewById(R.id.gsWorkbenchHomeVal);
                assertEquals(activity.getString(R.string.gs_state_off), summary.getText().toString());

                // Enter Quick Toolbar sub-page
                settings.findViewById(R.id.gsRowWorkbench).performClick();
                assertEquals(View.GONE, settings.findViewById(R.id.gsPageHome).getVisibility());
                assertEquals(View.VISIBLE, settings.findViewById(R.id.gsPageWorkbench).getVisibility());
                assertEquals(View.VISIBLE, settings.findViewById(R.id.gsBtnBack).getVisibility());

                // Enable only Quick Ask and Dual Compare
                settings.findViewById(R.id.gsBtnFeatQuickAsk).performClick();
                settings.findViewById(R.id.gsBtnFeatCompare).performClick();
                assertEquals(View.VISIBLE, content.findViewById(R.id.drawerWorkbenchBar).getVisibility());
                assertEquals(View.VISIBLE, content.findViewById(R.id.btnDrawerQuickAsk).getVisibility());
                assertEquals(View.VISIBLE, content.findViewById(R.id.btnDrawerCompare).getVisibility());
                assertEquals(View.GONE, content.findViewById(R.id.btnDrawerFavorites).getVisibility());
                assertEquals(View.GONE, content.findViewById(R.id.btnDrawerTemplates).getVisibility());

                // Back to Home updates summary count
                settings.findViewById(R.id.gsBtnBack).performClick();
                assertEquals(View.VISIBLE, settings.findViewById(R.id.gsPageHome).getVisibility());
                assertEquals(activity.getString(R.string.gs_workbench_count_fmt, 2, 4),
                        summary.getText().toString());
                return null;
            });
        } finally {
            onMain(() -> { settings.dismiss(); return null; });
        }
    }

    @Test public void builtInComparisonLoadsOfflineWithoutOpeningOrSendingToAccounts() throws Exception {
        enableAllWorkbenchShortcuts();
        ViewGroup container = onMain(() -> activity.findViewById(R.id.pluginWebContainer));
        View overlay = onMain(() -> activity.findViewById(R.id.pluginOverlay));
        scenario.onActivity(a -> {
            assertEquals(0, container.getChildCount());
            click(content, R.id.btnDrawerCompare);
        });
        await(() -> overlay.isShown() && !drawer.isDrawerVisible(content) && container.getChildCount() == 1);
        WebView page = onMain(() -> (WebView) container.getChildAt(0));
        String entry = "https://" + BuiltinDualReview.HOST + "/" + BuiltinDualReview.MANIFEST.entry;
        await(() -> page.isShown() && page.getProgress() == 100 && entry.equals(page.getUrl()));
        // The shim can arrive after onPageFinished on WebViews without document-start scripts.
        AtomicReference<String> ready = new AtomicReference<>();
        await(() -> {
            if ("true".equals(ready.get())) return true;
            page.evaluateJavascript("""
                    (() => {
                      const host = window.MusePluginHost;
                      if (!host || !host.textChannel || !host.textChannel.isSupported()) return false;
                      const ctx = host.getContext();
                      const a = document.getElementById('selectA'), b = document.getElementById('selectB');
                      const banner = document.getElementById('capBanner');
                      return ctx.platform === 'android' && ctx.multiAccountAllowed === true &&
                          host.textChannel.listAccounts().length === 0 && !!window.DualReviewCore &&
                          !!document.getElementById('btnPrimaryRun') && a && a.disabled && b && b.disabled &&
                          banner && banner.getClientRects().length > 0 &&
                          document.getElementById('capBannerText').textContent.trim().length > 0;
                    })()
                    """, ready::set);
            return false;
        });
        onMain(() -> {
            assertEquals(BuiltinDualReview.MANIFEST, activityField("activePlugin"));
            assertEquals(page, activityField("activePluginWebView"));
            assertNotNull(activityField("activePluginStorage"));
            assertFalse(overlay.findViewById(R.id.btnPluginFuel).isShown());
            assertFalse(overlay.findViewById(R.id.btnPluginPeek).isShown());
            assertIdleAccounts();
            click(overlay, R.id.btnPluginClose);
            return null;
        });
        await(() -> !overlay.isShown() && !page.isAttachedToWindow() && container.getChildCount() == 0);
        onMain(() -> {
            assertNull(activityField("activePlugin"));
            assertNull(activityField("activePluginWebView"));
            assertNull(activityField("activePluginStorage"));
            assertFalse(activity.findViewById(R.id.btnReturnToPlugin).isShown());
            assertIdleAccounts();
            return null;
        });
    }

    private void assertIdleAccounts() throws ReflectiveOperationException {
        assertEquals(0, warmUps.get());
        assertEquals(0, sends.get());
        assertTrue(((AccountsStore) activityField("store")).all().isEmpty());
        assertEquals(0, ((ViewGroup) activity.findViewById(R.id.webContainer)).getChildCount());
        assertEquals(-1L, (long) activityField("activeFuelAccountId"));
        assertNull(activityField("activeFuelRequestId"));
        MuseTextChannelRouter router = (MuseTextChannelRouter) activityField("textChannelRouter");
        assertTrue(router.getProtectedAccountIds().isEmpty());
        assertEquals(0, router.getTotalInFlightCount());
    }

    @After public void tearDown() {
        try {
            if (scenario != null) scenario.close();
        } finally {
            runner.useDefaultInterceptingActivityFactory();
            context.deleteSharedPreferences(prefsName);
        }
    }

    private void openDrawer() throws Exception {
        scenario.onActivity(a -> click(a.findViewById(R.id.rail), R.id.btnRailExpand));
        await(() -> drawer.isDrawerOpen(content));
    }

    @Test public void shortcutsAreAboveSearchAndOpenTheirOwnSheets() throws Exception {
        enableAllWorkbenchShortcuts();
        addOfflineAccounts();
        scenario.onActivity(a -> {
            ViewGroup bar = content.findViewById(R.id.drawerWorkbenchBar);
            assertTrue(bar.isShown());
            assertEquals(4, bar.getChildCount());
            assertTrue(bar.getBottom() <= content.findViewById(R.id.searchBox).getTop());
            int[] ids = {R.id.btnDrawerQuickAsk, R.id.btnDrawerCompare,
                    R.id.btnDrawerFavorites, R.id.btnDrawerTemplates};
            int[] labels = {R.string.prod_nav_quick_ask, R.string.prod_nav_compare,
                    R.string.prod_nav_favorites, R.string.prod_nav_templates};
            for (int i = 0; i < ids.length; i++) {
                TextView button = bar.findViewById(ids[i]);
                assertTrue(button.isShown() && button.hasOnClickListeners());
                assertEquals(a.getString(labels[i]), button.getText().toString());
                assertNotNull(button.getCompoundDrawables()[1]);
            }
        });
        // The embedded comparison page has its own WebView test.
        checkSheet(R.id.btnDrawerQuickAsk, R.string.prod_quick_ask_title);
        openDrawer();
        checkSheet(R.id.btnDrawerFavorites, R.string.prod_fav_title);
        openDrawer();
        checkSheet(R.id.btnDrawerTemplates, R.string.prod_pm_title);
    }

    private void checkSheet(int shortcut, int title) throws Exception {
        scenario.onActivity(a -> click(content, shortcut));
        View root = dialogWith(activity.getString(title));
        onMain(() -> {
            TextView heading = root.findViewById(R.id.workTitle);
            assertEquals(activity.getString(title), heading.getText().toString());
            click(root, android.R.id.button2);
            return null;
        });
        await(() -> !root.isAttachedToWindow() && !drawer.isDrawerVisible(content));
    }

    @Test public void filtersIntersectSearchAndLeaveTheRailAndSleepingAccountAlone() throws Exception {
        addOfflineAccounts();
        assertRail("ABC");
        selectFilter(R.string.work_soon);
        assertOnly(soon);
        assertRail("ABC");
        scenario.onActivity(a -> search.setText("SHARED"));
        assertOnly(soon);
        assertRail("AB");
        selectFilter(R.string.work_unknown);
        assertOnly(unknown);
        assertRail("AB");
        scenario.onActivity(a -> search.setText("AMBER"));
        scenario.onActivity(a -> {
            assertEquals(0, ((ViewGroup) list).getChildCount());
            assertTrue(content.findViewById(R.id.drawerEmpty).isShown());
        });
        selectFilter(R.string.work_soon);
        assertOnly(soon);
        scenario.onActivity(a -> search.setText(""));
        selectFilter(R.string.work_limited);
        assertOnly(limited);
        selectFilter(R.string.work_sleeping);
        assertOnly(sleeping);
        assertRail("ABC");
        selectFilter(R.string.work_all_accounts);
        assertRail("ABC");
        scenario.onActivity(a -> {
            assertFalse(content.findViewById(R.id.btnFilterAccounts).isSelected());
            assertNotNull(text(list, soon.name));
            assertNotNull(text(list, unknown.name));
            assertNotNull(text(list, limited.name));
            assertTrue(sleeping.hibernated);
            assertEquals(0, ((ViewGroup) a.findViewById(R.id.webContainer)).getChildCount());
        });
    }

    private void assertOnly(Account expected) {
        scenario.onActivity(a -> {
            assertTrue(content.findViewById(R.id.btnFilterAccounts).isSelected());
            assertFalse(content.findViewById(R.id.drawerEmpty).isShown());
            for (Account account : Arrays.asList(soon, unknown, limited, sleeping)) {
                if (account == expected) assertNotNull(text(list, account.name));
                else assertNull(text(list, account.name));
            }
            assertTrue(sleeping.hibernated);
        });
    }

    private void assertRail(String expected) {
        scenario.onActivity(a -> {
            ViewGroup rail = a.findViewById(R.id.railAvatars);
            assertEquals(expected.length(), rail.getChildCount());
            for (int i = 0; i < expected.length(); i++) {
                assertNotNull(text(rail.getChildAt(i), expected.substring(i, i + 1)));
            }
        });
    }

    private void selectFilter(int label) throws Exception {
        scenario.onActivity(a -> click(content, R.id.btnFilterAccounts));
        String title = activity.getString(label);
        AtomicReference<View> popup = new AtomicReference<>();
        await(() -> {
            for (View root : WindowInspector.getGlobalWindowViews()) {
                if (root == content.getRootView() || !root.isShown() || !root.hasWindowFocus()) continue;
                ListView menu = find(root, ListView.class, View::isShown);
                if (menu == null) continue;
                for (int i = 0; i < menu.getCount(); i++) {
                    if (!(menu.getItemAtPosition(i) instanceof MenuItem item)
                            || !title.contentEquals(item.getTitle())) continue;
                    View row = menu.getChildAt(i - menu.getFirstVisiblePosition());
                    if (row == null) {
                        menu.setSelection(i);
                        return false;
                    }
                    popup.set(root);
                    assertTrue(menu.performItemClick(row, i, menu.getItemIdAtPosition(i)));
                    return true;
                }
            }
            return false;
        });
        // The activity can regain focus while the previous menu is still animating out.
        await(() -> !popup.get().isAttachedToWindow() && activity.hasWindowFocus());
    }
}
