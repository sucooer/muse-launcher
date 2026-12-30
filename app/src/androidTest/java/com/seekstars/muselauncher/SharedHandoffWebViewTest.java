package com.seekstars.muselauncher;

import static com.seekstars.muselauncher.AndroidTestSupport.await;
import static com.seekstars.muselauncher.AndroidTestSupport.click;
import static com.seekstars.muselauncher.AndroidTestSupport.dialogWith;
import static com.seekstars.muselauncher.AndroidTestSupport.invoke;
import static com.seekstars.muselauncher.AndroidTestSupport.onMain;
import static com.seekstars.muselauncher.AndroidTestSupport.text;
import static com.seekstars.muselauncher.AndroidTestSupport.widget;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.DRAFT;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.PICKER_RETURNED;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.TARGET_OPENED;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.WAITING_FOR_PICKER;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.ListView;

import androidx.core.content.FileProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.MonitoringInstrumentation;
import androidx.test.runner.intercepting.InterceptingActivityFactory;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;

/** Real WebChromeClient + file input, with local HTML, an empty account and no network or clipboard. */
@RunWith(AndroidJUnit4.class)
public class SharedHandoffWebViewTest {
    private static final String URL = "https://muse.ai/thread/local-review";
    private static final String HTML = "<meta name=viewport content='width=device-width'>"
            + "<title>ready</title><input type=file style='position:fixed;inset:0;width:100%;height:100%'>"
            + "<script>const picker=document.querySelector('input');"
            // A cancelled re-selection can fire change with an empty list or cancel with the
            // previous list intact. Count actual deliveries across both WebView behaviours.
            + "let deliveries=0;picker.onclick=()=>document.title='choosing';"
            + "const cancelled=()=>document.title='cancelled:'+deliveries;"
            + "picker.oncancel=cancelled;picker.onchange=async()=>{const files=[...picker.files];"
            + "if(!files.length)return cancelled();const f=files[0];const body=await f.text();"
            + "deliveries+=files.length;document.title=deliveries+':'+f.name+':'+body};</script>";

    private final Context context = AndroidTestSupport.targetContext();
    private final MonitoringInstrumentation runner = (MonitoringInstrumentation)
            InstrumentationRegistry.getInstrumentation();
    private ActivityScenario<MainActivity> scenario;
    private MainActivity activity;
    private WebView page;
    private SharedSpaceStore store;
    private TemporaryFolder files;
    private Account account;
    private boolean autoLoad, shared;
    private long lastCheck;

    @Before public void setUp() throws Exception {
        AccountsStore accounts = new AccountsStore(context);
        assumeTrue("Use a clean test installation", accounts.all().isEmpty());
        autoLoad = accounts.isAutoLoadOnStartup();
        shared = accounts.isSharedSpaceEnabled();
        lastCheck = accounts.getLastUpdateCheckAt();
        account = accounts.addDefault();
        accounts.setAutoLoadOnStartup(false);
        accounts.setSharedSpaceEnabled(true);
        accounts.setLastUpdateCheckAt(System.currentTimeMillis());

        // Keep the real FileProvider authority and roots, but isolate the index, history and drafts.
        File parent = new File(context.getFilesDir(), "shared_space");
        Files.createDirectories(parent.toPath());
        files = new TemporaryFolder(parent);
        files.create();
        // AndroidX caches paths per authority. Resolve them with the real app context, not the
        // fixture Activity, so later tests in this process can use their own temporary folders.
        FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".fileprovider", files.getRoot());
        store = new SharedSpaceStore(files.newFolder("shared_space"));
        String ws = store.createWorkspace("Local review", Collections.singletonList(account.id), null).id;
        store.addNoteText(ws, "Local brief", account.id, "brief", account.name);
        runner.interceptActivityUsing(new InterceptingActivityFactory() {
            @Override public boolean shouldIntercept(ClassLoader loader, String name, Intent intent) {
                return MainActivity.class.getName().equals(name);
            }
            @Override public Activity create(ClassLoader loader, String name, Intent intent) {
                return new MainActivity() {
                    @Override public File getFilesDir() { return files.getRoot(); }
                    @Override public Object getSystemService(String service) {
                        return CLIPBOARD_SERVICE.equals(service) ? null : super.getSystemService(service);
                    }
                };
            }
        });
        scenario = ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(a -> activity = a);
        page = onMain(() -> {
            assertEquals(files.getRoot(), activity.getFilesDir());
            assertNull(activity.getSystemService(Context.CLIPBOARD_SERVICE));
            assertEquals(0, ((ViewGroup) activity.findViewById(R.id.webContainer)).getChildCount());
            WebView view = (WebView) invoke(activity, "getOrCreateWebView",
                    new Class<?>[]{Account.class, String.class, boolean.class}, account, "about:blank", false);
            assertNotNull(view);
            view.getSettings().setBlockNetworkLoads(true);
            view.setKeepScreenOn(true);
            return view;
        });
        await(() -> "about:blank".equals(page.getUrl()) && page.getProgress() == 100);
        onMain(() -> {
            assertEquals(true, invoke(activity, "switchTo", new Class<?>[]{long.class, boolean.class}, account.id, false));
            page.loadDataWithBaseURL(URL, HTML, "text/html", "UTF-8", URL);
            return null;
        });
        await(() -> URL.equals(page.getUrl()) && "ready".equals(page.getTitle())
                && page.getProgress() == 100 && page.isShown() && page.getWidth() > 0);
    }

    @After public void tearDown() {
        try {
            if (scenario != null) scenario.close();
        } finally {
            runner.useDefaultInterceptingActivityFactory();
            if (account != null) {
                AccountsStore accounts = new AccountsStore(context);
                accounts.remove(account.id);
                accounts.setAutoLoadOnStartup(autoLoad);
                accounts.setSharedSpaceEnabled(shared);
                accounts.setLastUpdateCheckAt(lastCheck);
            }
            if (files != null) files.delete();
        }
    }

    @Test public void confirmedFileIsReadOnceAndReviewRequiresOpeningTheTarget() throws Exception {
        confirmFromDrawer();
        tapFileInput();
        await(() -> "1:brief.md:Local brief".equals(page.getTitle()));
        SharedSpaceStore.HandoffRecord picked = record();
        assertEquals(PICKER_RETURNED, picked.state);
        assertEquals(URL, picked.targetChatUrl);
        assertFalse(picked.canVerify());
        assertFalse(picked.canReportMissing());
        cancelFreshPicker(1);
        scenario.onActivity(a -> {
            assertTrue(a.findViewById(R.id.btnSharedSubHandoffs).performClick());
            ViewGroup list = a.findViewById(R.id.sharedHandoffList);
            assertEquals(1, list.getChildCount());
            assertTrue(list.getChildAt(0).performClick());
        });
        View detail = dialogWith(activity.getString(R.string.shared_handoffs_open_target));
        scenario.onActivity(a -> click(detail, android.R.id.button1));
        await(() -> record().state == TARGET_OPENED);
        assertTrue(record().canVerify());
        assertTrue(record().canReportMissing());
    }

    @Test public void cancelDuringReviewReturnsNoFileAndCreatesNoRecord() throws Exception {
        tapFileInput();
        chooseFirst(R.string.shared_chooser_title);
        chooseFirst(R.string.shared_pick_items_title);
        View items = dialogWith(activity.getString(R.string.shared_pick_items_title));
        scenario.onActivity(a -> click(items, android.R.id.button1));
        View review = dialogWith(URL);
        scenario.onActivity(a -> click(review, android.R.id.button2));
        await(() -> "cancelled:0".equals(page.getTitle()));
        assertTrue(store.listHandoffRecords().isEmpty());
        cancelFreshPicker(0);
    }

    @Test public void changingConversationDropsTheArmedSelection() throws Exception {
        confirmFromDrawer();
        scenario.onActivity(a -> page.evaluateJavascript(
                "try { history.pushState({},'', '/thread/next'); document.title=location.href; }"
                        + "catch (error) { document.title=String(error); }", null));
        await(() -> !"ready".equals(page.getTitle()));
        assertEquals("https://muse.ai/thread/next", onMain(page::getTitle));
        await(() -> record().state == DRAFT);
        cancelFreshPicker(0);
        assertEquals(DRAFT, record().state);
    }

    @Test public void afterFortyFiveSecondsThePickerDoesNotReceiveTheOldSelection() throws Exception {
        confirmFromDrawer();
        // Exercise the real delayed callback, not a test-only timeout or a manual state transition.
        SystemClock.sleep(45_000);
        await(() -> record().state == DRAFT);
        cancelFreshPicker(0);
        assertEquals(DRAFT, record().state);
    }

    private void confirmFromDrawer() throws Exception {
        scenario.onActivity(a -> {
            assertTrue(a.findViewById(R.id.tabShared).performClick());
            assertTrue(a.findViewById(R.id.btnSharedSelectAll).performClick());
            assertTrue(a.findViewById(R.id.btnSharedFeed).isEnabled());
            assertTrue(a.findViewById(R.id.btnSharedFeed).performClick());
        });
        View review = dialogWith(URL);
        scenario.onActivity(a -> {
            assertNotNull(text(review, "brief.md"));
            assertNotNull(text(review, account.name));
            click(review, android.R.id.button1);
        });
        await(() -> !review.isAttachedToWindow());
        assertEquals(WAITING_FOR_PICKER, record().state);
    }

    private SharedSpaceStore.HandoffRecord record() throws Exception {
        List<SharedSpaceStore.HandoffRecord> records = store.listHandoffRecords();
        assertEquals(1, records.size());
        return records.get(0);
    }

    private void chooseFirst(int title) throws Exception {
        View dialog = dialogWith(activity.getString(title));
        scenario.onActivity(a -> {
            ListView choices = widget(dialog, ListView.class);
            assertTrue(choices.performItemClick(choices.getChildAt(0), 0, choices.getItemIdAtPosition(0)));
        });
    }

    private void cancelFreshPicker(int expectedDeliveries) throws Exception {
        tapFileInput();
        View dialog = dialogWith(activity.getString(R.string.shared_chooser_title));
        scenario.onActivity(a -> click(dialog, android.R.id.button2));
        await(() -> ("cancelled:" + expectedDeliveries).equals(page.getTitle()) && !dialog.isAttachedToWindow());
    }

    private void tapFileInput() throws Exception {
        await(() -> page.hasWindowFocus());
        scenario.onActivity(a -> {
            // Deliver a real gesture to this WebView only, never to another foreground app.
            long now = SystemClock.uptimeMillis();
            for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                MotionEvent event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action,
                        page.getWidth() / 2f, page.getHeight() / 2f, 0);
                try { assertTrue(page.dispatchTouchEvent(event)); }
                finally { event.recycle(); }
            }
        });
    }
}
