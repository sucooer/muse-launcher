package com.seekstars.muselauncher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;

import androidx.core.content.FileProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.concurrent.Callable;

@RunWith(AndroidJUnit4.class)
public class OfflineMigrationRuntimeTest {
    private static final String PROJECT = "P1 Offline";
    private static final String COPY = PROJECT + " (2)";
    private final Instrumentation runner = InstrumentationRegistry.getInstrumentation();
    private final Context context = AndroidTestSupport.targetContext();

    @Before public void requireEmptyProfile() {
        assumeTrue("Only run on an empty test profile", new AccountsStore(context).all().isEmpty());
    }

    @Test public void skipThenImportAsNewRequiresExplicitLocalBinding() throws Exception {
        File provider = new File(context.getFilesDir(), "shared_space");
        Files.createDirectories(provider.toPath());
        TemporaryFolder files = new TemporaryFolder(provider);
        files.create();
        AccountsStore accounts = new AccountsStore(context);
        boolean autoLoad = accounts.isAutoLoadOnStartup();
        boolean enabled = accounts.isSharedSpaceEnabled();
        Account local = accounts.addDefault();
        try {
            accounts.setAutoLoadOnStartup(false);
            accounts.setSharedSpaceEnabled(true);
            SharedSpaceStore source = new SharedSpaceStore(files.newFolder("source"));
            long remoteId = local.id + 100;
            String sourceId = source.createWorkspace(PROJECT, Collections.singletonList(remoteId),
                    Collections.singletonMap(remoteId, "Remote author")).id;
            source.addNoteText(sourceId, "Imported brief", remoteId, "brief", "Remote author");
            File zip = files.newFile("p1.musespace.zip");
            source.exportWorkspaceArchive(sourceId, zip);
            Uri uri = FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".fileprovider", zip);
            SharedSpaceStore target = new SharedSpaceStore(files.newFolder("target"));
            String original = target.createWorkspace(PROJECT, Collections.singletonList(local.id),
                    Collections.singletonMap(local.id, local.name)).id;
            SharedSpaceStore.ArtifactItem prior = target.addNoteText(original, "Local brief", local.id,
                    "brief", local.name);
            try (ActivityScenario<MainActivity> app = ActivityScenario.launch(MainActivity.class)) {
                // Keep the activity's uploader and importer real, but point its store at the fixture.
                Field store = MainActivity.class.getDeclaredField("sharedSpace");
                store.setAccessible(true);
                app.onActivity(activity -> {
                    try {
                        store.set(activity, target);
                    } catch (IllegalAccessException ex) {
                        throw new AssertionError(ex);
                    }
                });
                chooseArchive(app, uri, android.R.id.button2);
                assertEquals(1, target.listWorkspaces().size());
                assertEquals(original, target.getActiveWorkspaceId());
                chooseArchive(app, uri, android.R.id.button1);
                View bind = awaitDialog(CheckBox.class, local.name);
                AndroidTestSupport.onMain(() -> {
                    assertNotNull(find(bind, EditText.class, COPY));
                    View confirm = bind.findViewById(android.R.id.button1);
                    assertFalse(confirm.isEnabled());
                    CheckBox box = find(bind, CheckBox.class, local.name);
                    assertFalse(box.isChecked());
                    box.performClick();
                    assertTrue(confirm.isEnabled());
                    assertTrue(confirm.performClick());
                    return null;
                });
                await("Import did not finish", () -> target.listWorkspaces().size() == 2);
                runner.waitForIdleSync();
            }
            SharedSpaceStore reopened = new SharedSpaceStore(target.getRootDirectory());
            SharedSpaceStore.WorkspaceInfo copy = reopened.listWorkspaces().stream()
                    .filter(w -> w.name.equals(COPY)).findFirst().orElseThrow(AssertionError::new);
            assertNotEquals(original, copy.id);
            assertNotEquals(sourceId, copy.id);
            assertEquals(Collections.singletonList(local.id), copy.boundAccountIds);
            assertEquals(Collections.singletonList(local.name), copy.boundAccountNames);
            assertEquals(1, copy.itemCount);
            String copiedId = reopened.getManifest(copy.id).items.get(0).id;
            assertArrayEquals("Imported brief".getBytes(StandardCharsets.UTF_8),
                    Files.readAllBytes(reopened.getArtifactFile(copy.id, copiedId).toPath()));
            assertArrayEquals("Local brief".getBytes(StandardCharsets.UTF_8),
                    Files.readAllBytes(reopened.getArtifactFile(original, prior.id).toPath()));
        } finally {
            AccountsStore cleanup = new AccountsStore(context);
            cleanup.remove(local.id);
            cleanup.setSharedSpaceEnabled(enabled);
            cleanup.setAutoLoadOnStartup(autoLoad);
            files.delete();
        }
    }

    private void chooseArchive(ActivityScenario<MainActivity> app, Uri uri, int choice) throws Exception {
        // Stub only DocumentsUI: the launcher still issues ACTION_OPEN_DOCUMENT and gets an activity result.
        IntentFilter filter = new IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);
        filter.addDataType("*/*");
        Instrumentation.ActivityMonitor monitor = runner.addMonitor(filter,
                new Instrumentation.ActivityResult(Activity.RESULT_OK, new Intent().setData(uri)), true);
        try {
            app.onActivity(activity -> assertTrue(activity.findViewById(R.id.btnSharedImportWs).performClick()));
            assertEquals(1, monitor.getHits());
            View preview = awaitDialog(TextView.class, "Remote author");
            AndroidTestSupport.onMain(() -> {
                assertNotNull(find(preview, TextView.class, COPY));
                assertTrue(preview.findViewById(choice).performClick());
                return null;
            });
            await("Preview is still open", () -> AndroidTestSupport.onMain(() -> !preview.isAttachedToWindow()));
        } finally {
            runner.removeMonitor(monitor);
        }
    }

    private static View awaitDialog(Class<? extends TextView> type, String marker) throws Exception {
        View[] result = new View[1];
        await("No dialog containing " + marker, () -> AndroidTestSupport.onMain(() -> {
            for (View root : WindowInspector.getGlobalWindowViews()) {
                if (root.isShown() && root.findViewById(android.R.id.button1) != null
                        && find(root, type, marker) != null) {
                    result[0] = root;
                    return true;
                }
            }
            return false;
        }));
        return result[0];
    }

    private static void await(String message, Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 8_000;
        while (!condition.call()) {
            if (SystemClock.uptimeMillis() >= deadline) throw new AssertionError(message);
            SystemClock.sleep(40);
        }
    }

    private static <T extends TextView> T find(View view, Class<T> type, String marker) {
        if (type.isInstance(view) && type.cast(view).getText().toString().contains(marker)) return type.cast(view);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                T found = find(group.getChildAt(i), type, marker);
                if (found != null) return found;
            }
        }
        return null;
    }
}
