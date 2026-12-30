package com.seekstars.muselauncher;

import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.HANDING_TO_PICKER;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.MISSING_REPORTED;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.PICKER_RETURNED;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.PREPARING;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.RETURN_DRAFT_READY;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.SUPPLEMENT_DRAFT;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.TARGET_OPENED;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.VERIFIED_BY_USER;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.WAITING_FOR_PICKER;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;

import androidx.core.content.FileProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.DataInputStream;
import java.io.File;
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
public class SharedHandoffClosureTest {
    private static final String SOURCE_URL = "https://muse.ai/thread/source";
    private static final String TARGET_URL = "https://muse.ai/thread/review";
    private final Context context = AndroidTestSupport.targetContext();

    @Test
    public void reopenVerifySupplementAndReturnToTheSourceWithoutSavingTheSummary() throws IOException {
        // Use the real provider root but do not access the app's own workspace index or history.
        File providerRoot = new File(context.getFilesDir(), "shared_space");
        Files.createDirectories(providerRoot.toPath());
        TemporaryFolder folder = new TemporaryFolder(providerRoot);
        folder.create();
        try {
            exerciseClosure(folder.getRoot());
        } finally {
            folder.delete();
        }
    }

    private void exerciseClosure(File root) throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(root);
        String workspaceId = store.createWorkspace("Poster", Arrays.asList(1L, 2L), null).id;
        SharedSpaceStore.ArtifactItem brief = store.addNoteText(workspaceId, "Review brief", 1L, "brief", "A");
        SharedSpaceStore.ArtifactItem logo = store.addNoteText(workspaceId, "Logo notes", 1L, "logo", "A");
        SharedSpaceStore.ArtifactItem price = store.addNoteText(workspaceId, "Price list", 1L, "price", "A");
        String sourceKey = TaskBoardStore.buildKey(1L, SOURCE_URL);
        SharedHandoff selection = store.reviewHandoff(new SharedHandoff(target(workspaceId, TARGET_URL),
                Arrays.asList(brief, logo, price), sourceKey));
        SharedSpaceStore.HandoffRecord initial = store.createHandoffRecord(selection, "Poster", 1L,
                SOURCE_URL, "Campaign poster", "B", "Poster review", WAITING_FOR_PICKER, null, now());
        store.saveHandoffRecord(initial);

        SharedSpaceStore reopened = new SharedSpaceStore(root);
        SharedSpaceStore.HandoffRecord waiting = reopened.getHandoffRecord(initial.id);
        assertNotNull(waiting);
        assertEquals(WAITING_FOR_PICKER, waiting.state);
        assertEquals(sourceKey, waiting.sourceTaskKey);
        assertEquals(3, waiting.items.size());
        assertThrows(IOException.class, () -> reopened.restoreHandoffRequest(waiting,
                target(workspaceId, "https://muse.ai/thread/other")));
        assertThrows(IOException.class, () -> reopened.restoreHandoffRequest(waiting,
                new SharedHandoff.Target(workspaceId, 1L, TARGET_URL, new Object(), 1L)));
        SharedHandoff resumed = reopened.restoreHandoffRequest(waiting, target(workspaceId, TARGET_URL));
        assertTrue(reopened.updateHandoffRecordState(waiting.id, PREPARING, now()));
        SharedSpaceStore.FeedPayload bundle = reopened.prepareManualHandoff(resumed, false);
        assertEquals(3, bundle.itemCount);
        Uri abandonedUri = providerUri(bundle);

        // Preparation finished, but the process stopped before the URI reached the chooser.
        SharedSpaceStore afterInterruption = new SharedSpaceStore(root);
        SharedSpaceStore.HandoffRecord interrupted = afterInterruption.getHandoffRecord(waiting.id);
        assertNotNull(interrupted);
        assertEquals(PREPARING, interrupted.state);
        SharedHandoff retry = afterInterruption.restoreHandoffRequest(interrupted, target(workspaceId, TARGET_URL));
        Uri firstUri = providerUri(afterInterruption.prepareManualHandoff(retry, false));
        assertNotEquals(abandonedUri, firstUri);
        assertBundle(firstUri);
        assertTrue(afterInterruption.updateHandoffRecordState(waiting.id, HANDING_TO_PICKER, now()));

        // If interrupted around the callback itself, delivery to the picker is uncertain.
        SharedSpaceStore duringHandoff = new SharedSpaceStore(root);
        SharedSpaceStore.HandoffRecord uncertain = duringHandoff.getHandoffRecord(waiting.id);
        assertNotNull(uncertain);
        assertEquals(HANDING_TO_PICKER, uncertain.state);
        assertThrows(IOException.class, () -> duringHandoff.restoreHandoffRequest(uncertain,
                target(workspaceId, TARGET_URL)));
        assertTrue(afterInterruption.updateHandoffRecordState(waiting.id, PICKER_RETURNED, now()));

        SharedSpaceStore afterPicker = new SharedSpaceStore(root);
        SharedSpaceStore.HandoffRecord handedOff = afterPicker.getHandoffRecord(initial.id);
        assertNotNull(handedOff);
        assertEquals(PICKER_RETURNED, handedOff.state);
        assertFalse(afterPicker.updateHandoffReturnDraft(initial.id, "Not verified", false, now()));
        assertThrows(IOException.class, () -> afterPicker.restoreHandoffRequest(handedOff,
                target(workspaceId, TARGET_URL)));
        assertTrue(afterPicker.updateHandoffRecordState(initial.id, TARGET_OPENED, now()));
        assertTrue(afterPicker.updateHandoffRecordState(initial.id, MISSING_REPORTED, now()));
        SharedSpaceStore.HandoffRecord supplement = afterPicker.createSupplementDraft(initial.id,
                Collections.singletonList(price.id), now());
        assertEquals(MISSING_REPORTED, afterPicker.getHandoffRecord(initial.id).state);
        assertEquals(initial.id, supplement.parentId);
        assertEquals(initial.digestFor(price.id), supplement.digestFor(price.id));

        SharedSpaceStore afterSupplementDraft = new SharedSpaceStore(root);
        SharedSpaceStore.HandoffRecord missing = afterSupplementDraft.getHandoffRecord(supplement.id);
        assertNotNull(missing);
        assertEquals(SUPPLEMENT_DRAFT, missing.state);
        assertEquals(sourceKey, missing.sourceTaskKey);
        assertEquals(TARGET_URL, missing.targetChatUrl);
        assertEquals(1, missing.items.size());
        assertEquals(price.id, missing.items.get(0).id);
        SharedHandoff supplementRequest = afterSupplementDraft.restoreHandoffRequest(missing,
                target(workspaceId, TARGET_URL));
        assertTrue(afterSupplementDraft.updateHandoffRecordState(missing.id, WAITING_FOR_PICKER, now()));
        assertTrue(afterSupplementDraft.updateHandoffRecordState(missing.id, PREPARING, now()));
        SharedSpaceStore.FeedPayload single = afterSupplementDraft.prepareManualHandoff(supplementRequest, false);
        assertEquals(1, single.itemCount);
        Uri singleUri = providerUri(single);
        assertNotEquals(firstUri, singleUri);
        assertEquals(price.fileName, singleUri.getLastPathSegment());
        try (InputStream content = context.getContentResolver().openInputStream(singleUri)) {
            assertContent(content, "Price list");
        }
        assertTrue(afterSupplementDraft.updateHandoffRecordState(missing.id, HANDING_TO_PICKER, now()));
        assertTrue(afterSupplementDraft.updateHandoffRecordState(missing.id, PICKER_RETURNED, now()));
        assertTrue(afterSupplementDraft.updateHandoffRecordState(missing.id, TARGET_OPENED, now()));
        assertTrue(afterSupplementDraft.updateHandoffRecordState(missing.id, VERIFIED_BY_USER, now()));
        assertTrue(afterSupplementDraft.updateHandoffRecordState(initial.id, TARGET_OPENED, now()));
        assertTrue(afterSupplementDraft.updateHandoffRecordState(initial.id, VERIFIED_BY_USER, now()));
        assertTrue(afterSupplementDraft.updateHandoffReturnDraft(initial.id, "Use the revised price.", false, now()));

        SharedSpaceStore afterReturn = new SharedSpaceStore(root);
        SharedSpaceStore.HandoffRecord returned = afterReturn.getHandoffRecord(initial.id);
        assertNotNull(returned);
        assertEquals(RETURN_DRAFT_READY, returned.state);
        assertEquals(1L, returned.sourceAccountId);
        assertEquals(SOURCE_URL, returned.sourceChatUrl);
        assertEquals("", returned.returnSummary);
        afterReturn.clearHandoffRecords();
        SharedSpaceStore afterClear = new SharedSpaceStore(root);
        assertTrue(afterClear.listHandoffRecords().isEmpty());
        assertEquals(3, afterClear.getManifest(workspaceId).items.size());
        assertSource(afterClear, workspaceId, brief, "Review brief");
        assertSource(afterClear, workspaceId, logo, "Logo notes");
        assertSource(afterClear, workspaceId, price, "Price list");
    }

    private Uri providerUri(SharedSpaceStore.FeedPayload payload) {
        return FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".fileprovider", payload.file);
    }

    private void assertBundle(Uri uri) throws IOException {
        Map<String, String> expected = new HashMap<>();
        expected.put("files/brief.md", "Review brief");
        expected.put("files/logo.md", "Logo notes");
        expected.put("files/price.md", "Price list");
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            assertNotNull(in);
            try (ZipInputStream zip = new ZipInputStream(in)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (!entry.getName().startsWith("files/")) continue;
                    String text = expected.remove(entry.getName());
                    assertNotNull(entry.getName(), text);
                    assertContent(zip, text);
                }
            }
        }
        assertTrue(expected.isEmpty());
    }

    private static void assertSource(SharedSpaceStore store, String workspaceId,
                                     SharedSpaceStore.ArtifactItem item, String text) throws IOException {
        File source = store.getArtifactFile(workspaceId, item.id);
        assertNotNull(source);
        try (InputStream in = Files.newInputStream(source.toPath())) {
            assertContent(in, text);
        }
    }

    private static void assertContent(InputStream in, String text) throws IOException {
        assertNotNull(in);
        byte[] expected = text.getBytes(StandardCharsets.UTF_8);
        byte[] actual = new byte[expected.length];
        new DataInputStream(in).readFully(actual);
        assertArrayEquals(expected, actual);
        assertEquals(-1, in.read());
    }

    private static SharedHandoff.Target target(String workspaceId, String url) {
        return new SharedHandoff.Target(workspaceId, 2L, url, new Object(), 1L);
    }

    private static long now() {
        return System.currentTimeMillis();
    }
}
