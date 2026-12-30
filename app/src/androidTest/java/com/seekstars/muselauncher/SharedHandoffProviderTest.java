package com.seekstars.muselauncher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import androidx.core.content.FileProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@RunWith(AndroidJUnit4.class)
public class SharedHandoffProviderTest {
    private final Context context = AndroidTestSupport.targetContext();
    private final ContentResolver resolver = context.getContentResolver();
    private TemporaryFolder folder;
    private SharedSpaceStore store;
    private SharedHandoff.Target target;
    private SharedSpaceStore.ArtifactItem first, second;

    @Before
    public void setUp() throws IOException {
        // Exercise the app's real FileProvider root without touching the user's workspace index.
        File parent = new File(context.getFilesDir(), "shared_space");
        Files.createDirectories(parent.toPath());
        folder = new TemporaryFolder(parent);
        folder.create();
        store = new SharedSpaceStore(folder.getRoot());
        String ws = store.createWorkspace("Provider", Collections.singletonList(1L), null).id;
        target = new SharedHandoff.Target(ws, 1L, "https://muse.ai/thread/target", new Object(), 1L);
        first = store.addNoteText(ws, "first", 1L, "same", "A");
        second = store.addNoteText(ws, "other", 1L, "same", "A");
    }

    @After
    public void tearDown() {
        if (folder != null) folder.delete();
    }

    @Test
    public void sameDisplayName_separateUrisAndIndependentCancellation() throws IOException {
        SharedHandoff original = review(first);
        Uri a = prepare(original);
        Uri b = prepare(review(second));
        assertEquals("same.md", a.getLastPathSegment());
        assertEquals(a.getLastPathSegment(), b.getLastPathSegment());
        assertNotEquals(a, b);
        try (InputStream in = resolver.openInputStream(a)) {
            assertContent(in, "first");
        }
        store.discardHandoff(original);
        assertThrows(FileNotFoundException.class, () -> {
            try (InputStream ignored = resolver.openInputStream(a)) {
                // Closing here also covers an unexpectedly readable stale URI.
            }
        });
        try (InputStream in = resolver.openInputStream(b)) {
            assertContent(in, "other");
        }
    }

    @Test
    public void oneZipUri_containsBothReviewedFiles() throws IOException {
        Uri uri = prepare(review(first, second));
        assertTrue(uri.getLastPathSegment().endsWith(".zip"));
        Map<String, String> remaining = new HashMap<>();
        remaining.put("files/same.md", "first");
        remaining.put("files/same_2.md", "other");
        try (ZipInputStream zip = new ZipInputStream(resolver.openInputStream(uri))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().startsWith("files/")) {
                    String expected = remaining.remove(entry.getName());
                    assertNotNull(entry.getName(), expected);
                    assertContent(zip, expected);
                }
            }
        }
        assertTrue(remaining.isEmpty());
    }

    private SharedHandoff review(SharedSpaceStore.ArtifactItem... items) throws IOException {
        return store.reviewHandoff(new SharedHandoff(target, Arrays.asList(items), null));
    }

    private Uri prepare(SharedHandoff request) throws IOException {
        SharedSpaceStore.FeedPayload payload = store.prepareManualHandoff(request, false);
        Uri uri = FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".fileprovider", payload.file);
        String[] columns = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        try (Cursor cursor = resolver.query(uri, columns, null, null, null)) {
            assertNotNull(cursor);
            assertTrue(cursor.moveToFirst());
            assertEquals(payload.displayFileName, cursor.getString(0));
            assertEquals(payload.file.length(), cursor.getLong(1));
        }
        return uri;
    }

    private static void assertContent(InputStream in, String text) throws IOException {
        assertNotNull(in);
        byte[] expected = text.getBytes(StandardCharsets.UTF_8);
        byte[] actual = new byte[expected.length];
        new DataInputStream(in).readFully(actual);
        assertArrayEquals(expected, actual);
        assertEquals(-1, in.read());
    }
}
