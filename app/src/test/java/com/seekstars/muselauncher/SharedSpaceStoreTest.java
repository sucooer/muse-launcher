package com.seekstars.muselauncher;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;
import static com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState.*;

public class SharedSpaceStoreTest {

    private File tempDir;

    @Before
    public void setUp() throws IOException {
        tempDir = Files.createTempDirectory("muse_shared_android_test_").toFile();
    }

    @After
    public void tearDown() {
        deleteRec(tempDir);
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteRec(k);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    @Test
    public void freshStoreHasNoDefaultAndCreateRequiresBoundAccounts() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        assertTrue(store.listWorkspaces().isEmpty());
        assertNull(store.getActiveWorkspaceId());

        try {
            store.createWorkspace("空项目", Collections.emptyList(), null);
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
        }

        Map<Long, String> names = new HashMap<>();
        names.put(1L, "主力号");
        names.put(3L, "生图号");
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("调研项目", Arrays.asList(3L, 1L, 3L), names);
        assertEquals(Arrays.asList(1L, 3L), ws.boundAccountIds);
        assertEquals(Arrays.asList("主力号", "生图号"), ws.boundAccountNames);
        assertTrue(store.isAccountBound(ws.id, 1L));
        assertTrue(store.isAccountBound(ws.id, 3L));
        assertFalse(store.isAccountBound(ws.id, 2L));
    }

    @Test
    public void boundAccountsEnforcedOnWriteAndFeed() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        Map<Long, String> names = new HashMap<>();
        names.put(1L, "Muse 1");
        names.put(2L, "Muse 2");
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("隔离项目", Arrays.asList(1L, 2L), names);

        SharedSpaceStore.ArtifactItem note = store.addNoteText(
                ws.id, "# 调研结论\nA 比 B 快 2 倍", 1L, "research", "Muse 1");
        assertEquals("note", note.kind);

        SharedSpaceStore.ArtifactItem json = store.addNoteText(
                ws.id, "{\"node\":\"N-01\",\"done\":true}", 2L, "dag", "Muse 2");
        assertEquals("json", json.kind);

        try {
            store.addNoteText(ws.id, "leak", 9L, "bad", "Muse 9");
            fail("Expected SecurityException for unbound account write");
        } catch (SecurityException expected) {
        }

        try {
            store.prepareFeedPayload(ws.id, 9L, null, true);
            fail("Expected SecurityException for unbound account feed");
        } catch (SecurityException expected) {
        }

        SharedSpaceStore reloaded = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceManifest manifest = reloaded.getManifest(ws.id);
        assertEquals(Arrays.asList(1L, 2L), manifest.boundAccountIds);
        assertEquals(2, manifest.items.size());
    }

    @Test
    public void prepareFeedPayload_SingleDirectAndMultiZipBundle() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        Map<Long, String> names = new HashMap<>();
        names.put(1L, "账号A");
        names.put(2L, "账号B");
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("设计项目", Arrays.asList(1L, 2L), names);

        File img = new File(tempDir, "draft_banner.png");
        Files.write(img.toPath(), new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 1, 2, 3});

        SharedSpaceStore.ArtifactItem i1 = store.addFile(ws.id, img, 1L, "账号A", null, null);
        SharedSpaceStore.ArtifactItem i2 = store.addNoteText(ws.id, "设计说明正文", 2L, "design_spec", "账号B");

        SharedSpaceStore.FeedPayload single = store.prepareFeedPayload(
                ws.id, 2L, Collections.singletonList(i1.id), true);
        assertFalse(single.bundleZip);
        assertEquals("draft_banner.png", single.displayFileName);
        assertTrue(single.file.isFile());

        SharedSpaceStore.FeedPayload multi = store.prepareFeedPayload(
                ws.id, 1L, Arrays.asList(i1.id, i2.id), false);
        assertTrue(multi.bundleZip);
        assertEquals(2, multi.itemCount);

        try (ZipFile zf = new ZipFile(multi.file)) {
            Set<String> entryNames = new HashSet<>();
            java.util.Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) entryNames.add(en.nextElement().getName());
            assertTrue(entryNames.contains("manifest.json"));
            assertTrue(entryNames.contains("README_HANDOFF.txt"));
            assertTrue(entryNames.contains("files/draft_banner.png"));
            assertTrue(entryNames.contains("files/design_spec.md"));
            assertEquals(7L, zf.getEntry("files/draft_banner.png").getSize());
            assertTrue(multi.handoffPrompt.contains("local handoff bundle"));
            assertFalse(multi.handoffPrompt.contains("Attached workspace bundle"));
        }
    }

    @Test
    public void prepareFeedPayload_RequiresExplicitSelection() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("明确选择", Collections.singletonList(1L), null);
        store.addNoteText(ws.id, "one", 1L, "one", "Muse 1");
        store.addNoteText(ws.id, "two", 1L, "two", "Muse 1");

        for (List<String> selection : Arrays.<List<String>>asList(null, Collections.emptyList())) {
            try {
                store.prepareFeedPayload(ws.id, 1L, selection, true);
                fail("Expected empty handoff selection to be rejected");
            } catch (SharedSpaceStore.FeedPreparationException expected) {
                assertEquals(SharedSpaceStore.FeedFailureReason.NO_SELECTION, expected.reason);
            }
        }
        File bundles = new File(tempDir, "bundles");
        assertTrue(!bundles.exists() || bundles.list() == null || bundles.list().length == 0);
    }

    @Test
    public void prepareFeedPayload_BlocksMissingAndEmptySelectedFiles() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("漏件检查", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem brief = store.addNoteText(ws.id, "brief", 1L, "需求书", "Muse 1");
        SharedSpaceStore.ArtifactItem logo = store.addNoteText(ws.id, "logo", 1L, "品牌标志", "Muse 1");
        File emptyFile = new File(tempDir, "empty.pdf");
        Files.write(emptyFile.toPath(), new byte[0]);
        SharedSpaceStore.ArtifactItem price = store.addFile(ws.id, emptyFile, 1L, "Muse 1", null, null);
        File briefFile = store.getArtifactFile(ws.id, brief.id);
        assertNotNull(briefFile);
        assertTrue(briefFile.delete());

        try {
            store.prepareManualHandoff(store.reviewHandoff(handoff(ws, brief, logo, price)), true);
            fail("Expected incomplete selection to be rejected");
        } catch (SharedSpaceStore.FeedPreparationException expected) {
            assertEquals(SharedSpaceStore.FeedFailureReason.FILES_UNAVAILABLE, expected.reason);
            assertEquals(3, expected.selectedCount);
            assertEquals(1, expected.availableCount);
            assertTrue(expected.affectedNames.contains("需求书.md"));
            assertTrue(expected.affectedNames.contains("empty.pdf"));
        }

        File bundles = new File(tempDir, "bundles");
        assertTrue(!bundles.exists() || bundles.list() == null || bundles.list().length == 0);
    }

    @Test
    public void prepareFeedPayload_BlocksChangedAndStaleSelections() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("状态变化", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem item = store.addNoteText(ws.id, "short", 1L, "价目表", "Muse 1");
        File stored = store.getArtifactFile(ws.id, item.id);
        assertNotNull(stored);
        Files.write(stored.toPath(), "longer data".getBytes(StandardCharsets.UTF_8));
        try {
            store.prepareManualHandoff(store.reviewHandoff(handoff(ws, item)), true);
            fail("Expected changed file to be rejected");
        } catch (SharedSpaceStore.FeedPreparationException expected) {
            assertEquals(SharedSpaceStore.FeedFailureReason.FILES_UNAVAILABLE, expected.reason);
            assertTrue(expected.affectedNames.contains("价目表.md"));
        }

        Files.write(stored.toPath(), "short".getBytes(StandardCharsets.UTF_8));
        SharedHandoff pending = store.reviewHandoff(handoff(ws, item));
        store.removeItem(ws.id, item.id);
        try {
            store.prepareManualHandoff(pending, true);
            fail("Expected stale selection id to be rejected");
        } catch (SharedSpaceStore.FeedPreparationException expected) {
            assertEquals(SharedSpaceStore.FeedFailureReason.FILES_UNAVAILABLE, expected.reason);
            assertEquals(Collections.singletonList(item.fileName), expected.affectedNames);
        }
    }

    private SharedHandoff handoff(SharedSpaceStore.WorkspaceInfo workspace, SharedSpaceStore.ArtifactItem... items) {
        SharedHandoff.Target target = new SharedHandoff.Target(workspace.id, 1L,
                "https://muse.ai/thread/target", new Object(), 0);
        return new SharedHandoff(target, Arrays.asList(items), "1:https://muse.ai/thread/source");
    }

    @Test
    public void prepareFeedPayload_AdjacentBundlesDoNotOverwriteAndAreVerified() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("交接批次", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem one = store.addNoteText(ws.id, "one", 1L, "same", "Muse 1");
        SharedSpaceStore.ArtifactItem two = store.addNoteText(ws.id, "two", 1L, "same", "Muse 1");
        SharedSpaceStore.FeedPayload first = store.prepareManualHandoff(
                store.reviewHandoff(handoff(ws, one, two)), true);
        SharedSpaceStore.FeedPayload second = store.prepareManualHandoff(
                store.reviewHandoff(handoff(ws, two, one)), true);

        assertNotEquals(first.file.getName(), second.file.getName());
        assertTrue(first.file.isFile());
        assertTrue(second.file.isFile());
        assertEquals(2, first.itemCount);
        assertEquals(2, second.itemCount);
        try (ZipFile zf = new ZipFile(first.file)) {
            assertEquals(4, zf.size());
            assertEquals("one", new String(zf.getInputStream(zf.getEntry("files/same.md")).readAllBytes(), StandardCharsets.UTF_8));
            assertEquals("two", new String(zf.getInputStream(zf.getEntry("files/same_2.md")).readAllBytes(), StandardCharsets.UTF_8));
            assertEquals(3L, zf.getEntry("files/same.md").getSize());
            assertEquals(3L, zf.getEntry("files/same_2.md").getSize());
        }
    }

    @Test
    public void prepareManualHandoff_RejectsEqualLengthContentChangeAfterReview() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("内容复核", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem first = store.addNoteText(ws.id, "alpha", 1L, "first", "Muse 1");
        SharedSpaceStore.ArtifactItem second = store.addNoteText(ws.id, "bravo", 1L, "second", "Muse 1");
        SharedHandoff reviewed = store.reviewHandoff(handoff(ws, first, second));
        File changed = store.getArtifactFile(ws.id, first.id);
        Files.write(changed.toPath(), "omega".getBytes(StandardCharsets.UTF_8));

        try {
            store.prepareManualHandoff(reviewed, true);
            fail("Expected the digest pinned at confirmation to reject changed content");
        } catch (SharedSpaceStore.FeedPreparationException expected) {
            assertEquals(SharedSpaceStore.FeedFailureReason.FILES_UNAVAILABLE, expected.reason);
            assertTrue(expected.affectedNames.contains(first.fileName));
        }
        File bundles = new File(tempDir, "bundles");
        assertTrue(bundles.list() == null || bundles.list().length == 0);
    }

    @Test
    public void manualHandoff_ThreeReviewedFilesRequireAllThreeAtPackaging() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("Poster", Arrays.asList(1L, 2L), null);
        SharedSpaceStore.ArtifactItem brief = store.addNoteText(ws.id, "brief", 2L, "brief", "A");
        SharedSpaceStore.ArtifactItem logo = store.addNoteText(ws.id, "logo", 2L, "logo", "A");
        SharedSpaceStore.ArtifactItem price = store.addNoteText(ws.id, "price", 2L, "price", "A");
        SharedHandoff reviewed = store.reviewHandoff(handoff(ws, brief, logo, price));
        File file = store.getArtifactFile(ws.id, price.id);
        assertTrue(file.delete());
        SharedSpaceStore.FeedPreparationException missing = assertThrows(
                SharedSpaceStore.FeedPreparationException.class, () -> store.prepareManualHandoff(reviewed, true));
        assertEquals(3, missing.selectedCount);
        assertEquals(2, missing.availableCount);
        assertEquals(Collections.singletonList(price.fileName), missing.affectedNames);
        Files.write(file.toPath(), "price".getBytes(StandardCharsets.UTF_8));
        SharedSpaceStore.FeedPayload payload = store.prepareManualHandoff(reviewed, true);
        assertTrue(payload.bundleZip);
        assertEquals(3, payload.itemCount);
        assertEquals(1, new File(tempDir, "bundles").list().length);
        assertEquals(1, payload.file.getParentFile().list().length);
        try (ZipFile zip = new ZipFile(payload.file)) {
            assertEquals(5, zip.size());
            for (String name : Arrays.asList("manifest.json", "README_HANDOFF.txt")) {
                String contents = new String(zip.getInputStream(zip.getEntry(name)).readAllBytes(), StandardCharsets.UTF_8);
                assertFalse(contents.contains(reviewed.sourceTaskKey));
                assertFalse(contents.contains(reviewed.target.chatUrl));
            }
        }
    }

    @Test
    public void manualHandoff_RejectsUnreviewedOrChangedSingleFileAndCleansStage() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("test", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem item = store.addNoteText(ws.id, "old", 1L, "price", "A");
        SharedHandoff selection = handoff(ws, item);
        assertEquals(SharedSpaceStore.FeedFailureReason.NO_SELECTION, assertThrows(
                SharedSpaceStore.FeedPreparationException.class, () -> store.reviewHandoff(handoff(ws))).reason);
        assertEquals(SharedSpaceStore.FeedFailureReason.SELECTION_CHANGED, assertThrows(
                SharedSpaceStore.FeedPreparationException.class, () -> store.prepareManualHandoff(selection, true)).reason);
        SharedHandoff reviewed = store.reviewHandoff(selection);
        Files.write(store.getArtifactFile(ws.id, item.id).toPath(), "new".getBytes(StandardCharsets.UTF_8));
        assertEquals(Collections.singletonList(item.fileName), assertThrows(SharedSpaceStore.FeedPreparationException.class,
                () -> store.prepareManualHandoff(reviewed, false)).affectedNames);
        assertEquals(0, new File(tempDir, "bundles").list().length);
    }

    @Test
    public void prepareManualHandoff_RecreatesMissingBundlesDirectory() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("目录恢复", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem item = store.addNoteText(ws.id, "one", 1L, "one", "Muse 1");
        File bundles = new File(tempDir, "bundles");
        assertTrue(bundles.delete());

        SharedSpaceStore.FeedPayload result = store.prepareManualHandoff(
                store.reviewHandoff(handoff(ws, item)), true);

        assertTrue(bundles.isDirectory());
        assertTrue(result.file.isFile());
    }

    @Test
    public void handoffHistory_recoversBeforePickerWithoutReusingStaleStaging() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("Review", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem file = store.addNoteText(ws.id, "one", 1L, "one", "A");
        SharedHandoff request = store.reviewHandoff(handoff(ws, file));
        long now = System.currentTimeMillis();
        store.saveHandoffRecord(historyRecord(store, request, PREPARING, now));
        // A crash after preparation may leave a complete staged file behind.
        SharedSpaceStore.FeedPayload old = store.prepareManualHandoff(request, false);

        SharedSpaceStore reopened = new SharedSpaceStore(tempDir);
        SharedSpaceStore.HandoffRecord draft = reopened.getHandoffRecord(request.batchId);
        assertEquals(PREPARING, draft.state);
        assertTrue(draft.canResume());
        assertFalse(draft.canInspectTarget());
        assertThrows(IOException.class, () -> reopened.restoreHandoffRequest(draft,
                new SharedHandoff.Target(ws.id, 1L, "https://muse.ai/thread/other", new Object(), 1)));
        SharedHandoff restored = reopened.restoreHandoffRequest(draft, request.target);
        assertEquals(request.batchId, restored.batchId);
        assertArrayEquals(request.digestFor(file.id), restored.digestFor(file.id));
        assertTrue(reopened.updateHandoffRecordState(draft.id, WAITING_FOR_PICKER, now + 1));
        assertTrue(reopened.updateHandoffRecordState(draft.id, PREPARING, now + 2));
        SharedSpaceStore.FeedPayload fresh = reopened.prepareManualHandoff(restored, false);
        assertNotEquals(old.file, fresh.file);
        assertEquals(old.displayFileName, fresh.displayFileName);
        reopened.discardHandoff(restored);
        assertFalse(fresh.file.exists());
        assertTrue(old.file.isFile());
        assertFalse(reopened.updateHandoffRecordState(draft.id, PICKER_RETURNED, now + 3));
        assertTrue(reopened.updateHandoffRecordState(draft.id, HANDING_TO_PICKER, now + 4));
        SharedSpaceStore afterCallbackInterruption = new SharedSpaceStore(tempDir);
        SharedSpaceStore.HandoffRecord uncertain = afterCallbackInterruption.getHandoffRecord(draft.id);
        assertEquals(HANDING_TO_PICKER, uncertain.state);
        assertFalse(uncertain.canResume());
        assertTrue(uncertain.canInspectTarget());
        assertFalse(uncertain.canVerify());
        assertFalse(uncertain.canReportMissing());
        assertThrows(IOException.class, () -> afterCallbackInterruption.restoreHandoffRequest(draft, request.target));
        assertFalse(afterCallbackInterruption.updateHandoffRecordState(draft.id, DRAFT, now + 5));
        assertFalse(afterCallbackInterruption.updateHandoffRecordState(draft.id, VERIFIED_BY_USER, now + 6));
        assertTrue(afterCallbackInterruption.updateHandoffRecordState(draft.id, TARGET_OPENED, now + 6));
        SharedSpaceStore.HandoffRecord opened = new SharedSpaceStore(tempDir).getHandoffRecord(draft.id);
        assertEquals(TARGET_OPENED, opened.state);
        assertTrue(opened.canVerify());
        assertTrue(opened.canReportMissing());
        assertTrue(afterCallbackInterruption.updateHandoffRecordState(draft.id, VERIFIED_BY_USER, now + 6));
    }

    @Test
    public void handoffHistory_onlySelectedMissingItemAndExplicitSummaryPersist() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("Review", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem a = store.addNoteText(ws.id, "one", 1L, "one", "A");
        SharedSpaceStore.ArtifactItem b = store.addNoteText(ws.id, "two", 1L, "two", "A");
        SharedSpaceStore.ArtifactItem c = store.addNoteText(ws.id, "three", 1L, "three", "A");
        SharedHandoff request = store.reviewHandoff(handoff(ws, a, b, c));
        long now = System.currentTimeMillis();
        String id = request.batchId;
        store.saveHandoffRecord(historyRecord(store, request, PREPARING, now));
        assertThrows(IOException.class, () -> store.createSupplementDraft(id, Collections.singletonList(c.id), now));
        assertTrue(store.updateHandoffRecordState(id, HANDING_TO_PICKER, now + 1));
        assertThrows(IOException.class, () -> store.createSupplementDraft(id, Collections.singletonList(b.id), now + 2));
        assertFalse(store.updateHandoffRecordState(id, MISSING_REPORTED, now + 2));
        assertFalse(store.updateHandoffRecordState(id, VERIFIED_BY_USER, now + 2));
        assertTrue(store.updateHandoffRecordState(id, PICKER_RETURNED, now + 2));
        assertThrows(IOException.class, () -> store.createSupplementDraft(id, Collections.singletonList(b.id), now + 3));
        assertTrue(store.updateHandoffRecordState(id, TARGET_OPENED, now + 3));
        assertThrows(IOException.class, () -> store.createSupplementDraft(id, Collections.singletonList(b.id), now + 4));
        assertTrue(store.updateHandoffRecordState(id, MISSING_REPORTED, now + 4));
        assertThrows(IOException.class, () -> store.createSupplementDraft(id, Collections.emptyList(), now + 2));
        assertThrows(IOException.class, () -> store.createSupplementDraft(id, Arrays.asList(b.id, "outside"), now + 4));
        assertEquals(MISSING_REPORTED, store.getHandoffRecord(id).state);
        SharedSpaceStore.HandoffRecord supplement = store.createSupplementDraft(id, Collections.singletonList(b.id), now + 4);
        assertThrows(IOException.class, () -> store.createSupplementDraft(id, Collections.singletonList(b.id), now + 5));
        SharedSpaceStore reopened = new SharedSpaceStore(tempDir);
        SharedSpaceStore.HandoffRecord parent = reopened.getHandoffRecord(id);
        SharedSpaceStore.HandoffRecord child = reopened.getHandoffRecord(supplement.id);
        assertEquals(MISSING_REPORTED, parent.state);
        assertEquals(3, parent.items.size());
        assertEquals(SUPPLEMENT_DRAFT, child.state);
        assertEquals(id, child.parentId);
        assertEquals(parent.targetChatUrl, child.targetChatUrl);
        assertEquals(parent.sourceTaskKey, child.sourceTaskKey);
        assertEquals(1, child.items.size());
        assertEquals(b.id, child.items.get(0).id);
        assertEquals(parent.digestFor(b.id), child.digestFor(b.id));
        assertFalse(reopened.updateHandoffReturnDraft(id, "waiting", true, now + 4));
        assertTrue(reopened.updateHandoffRecordState(id, TARGET_OPENED, now + 5));
        assertTrue(reopened.updateHandoffRecordState(id, VERIFIED_BY_USER, now + 6));
        assertEquals(SUPERSEDED, reopened.getHandoffRecord(child.id).state);
        assertFalse(reopened.updateHandoffReturnDraft(id, "  ", false, now + 7));
        assertTrue(reopened.updateHandoffReturnDraft(id, "transient review", false, now + 7));
        assertEquals(RETURN_DRAFT_READY, reopened.getHandoffRecord(id).state);
        assertEquals("", reopened.getHandoffRecord(id).returnSummary);
        assertFalse(readHistory().contains("transient review"));
        assertTrue(reopened.updateHandoffReturnDraft(id, "review\nwith line breaks", true, now + 8));
        assertEquals("review\nwith line breaks", new SharedSpaceStore(tempDir).getHandoffRecord(id).returnSummary);
        reopened.clearHandoffRecords();
        assertTrue(reopened.listHandoffRecords().isEmpty());
        assertEquals(3, reopened.getManifest(ws.id).items.size());
        assertTrue(reopened.getArtifactFile(ws.id, b.id).isFile());
    }

    @Test
    public void handoffHistory_verifyingParentClosesOnlyUnsubmittedDescendants() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("Review", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem a = store.addNoteText(ws.id, "one", 1L, "one", "A");
        SharedSpaceStore.ArtifactItem b = store.addNoteText(ws.id, "two", 1L, "two", "A");
        SharedSpaceStore.ArtifactItem c = store.addNoteText(ws.id, "three", 1L, "three", "A");
        SharedHandoff request = store.reviewHandoff(handoff(ws, a, b, c));
        SharedHandoff unrelated = store.reviewHandoff(handoff(ws, b));
        long now = System.currentTimeMillis();
        String id = request.batchId;
        store.saveHandoffRecord(historyRecord(store, request, PREPARING, now));
        store.saveHandoffRecord(historyRecord(store, unrelated, DRAFT, now));
        assertTrue(store.updateHandoffRecordState(id, HANDING_TO_PICKER, now + 1));
        assertTrue(store.updateHandoffRecordState(id, PICKER_RETURNED, now + 2));
        assertThrows(IOException.class, () -> store.createSupplementDraft(id, Collections.singletonList(a.id), now + 2));
        assertTrue(store.updateHandoffRecordState(id, TARGET_OPENED, now + 2));
        assertTrue(store.updateHandoffRecordState(id, MISSING_REPORTED, now + 2));

        SharedSpaceStore.HandoffRecord sent = store.createSupplementDraft(id, Collections.singletonList(a.id), now + 3);
        assertTrue(store.updateHandoffRecordState(sent.id, PREPARING, now + 4));
        assertTrue(store.updateHandoffRecordState(sent.id, HANDING_TO_PICKER, now + 5));
        assertTrue(store.updateHandoffRecordState(sent.id, PICKER_RETURNED, now + 6));
        assertTrue(store.updateHandoffRecordState(sent.id, TARGET_OPENED, now + 7));
        assertTrue(store.updateHandoffRecordState(sent.id, MISSING_REPORTED, now + 7));
        SharedSpaceStore.HandoffRecord nested = store.createSupplementDraft(sent.id, Collections.singletonList(a.id), now + 7);
        assertTrue(store.updateHandoffRecordState(nested.id, PREPARING, now + 8));
        assertTrue(store.updateHandoffRecordState(id, TARGET_OPENED, now + 8));
        assertTrue(store.updateHandoffRecordState(id, MISSING_REPORTED, now + 8));
        SharedSpaceStore.HandoffRecord waiting = store.createSupplementDraft(id, Collections.singletonList(b.id), now + 9);
        assertTrue(store.updateHandoffRecordState(waiting.id, WAITING_FOR_PICKER, now + 10));
        assertTrue(store.updateHandoffRecordState(id, TARGET_OPENED, now + 10));
        assertTrue(store.updateHandoffRecordState(id, MISSING_REPORTED, now + 10));
        SharedSpaceStore.HandoffRecord uncertain = store.createSupplementDraft(id, Collections.singletonList(c.id), now + 11);
        assertTrue(store.updateHandoffRecordState(uncertain.id, PREPARING, now + 12));
        assertTrue(store.updateHandoffRecordState(uncertain.id, HANDING_TO_PICKER, now + 13));
        assertTrue(store.updateHandoffRecordState(id, TARGET_OPENED, now + 13));
        assertTrue(store.updateHandoffRecordState(id, VERIFIED_BY_USER, now + 14));

        SharedSpaceStore reopened = new SharedSpaceStore(tempDir);
        assertEquals(VERIFIED_BY_USER, reopened.getHandoffRecord(id).state);
        assertEquals(MISSING_REPORTED, reopened.getHandoffRecord(sent.id).state);
        assertEquals(HANDING_TO_PICKER, reopened.getHandoffRecord(uncertain.id).state);
        assertEquals(DRAFT, reopened.getHandoffRecord(unrelated.batchId).state);
        for (String draftId : Arrays.asList(waiting.id, nested.id)) {
            SharedSpaceStore.HandoffRecord closed = reopened.getHandoffRecord(draftId);
            assertEquals(SUPERSEDED, closed.state);
            assertFalse(closed.canResume());
            assertFalse(closed.canInspectTarget());
            assertFalse(reopened.updateHandoffRecordState(draftId, PREPARING, now + 15));
            assertThrows(IOException.class, () -> reopened.restoreHandoffRequest(closed, request.target));
        }
        assertTrue(reopened.updateHandoffRecordState(uncertain.id, PICKER_RETURNED, now + 16));
    }

    @Test
    public void handoffHistory_canClearInvalidFileAndStartAgainWithoutTouchingWorkspace() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("Review", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem item = store.addNoteText(ws.id, "file", 1L, "brief", "A");
        SharedHandoff request = store.reviewHandoff(handoff(ws, item));
        long now = System.currentTimeMillis();
        SharedSpaceStore.HandoffRecord record = historyRecord(store, request, DRAFT, now);
        store.saveHandoffRecord(record);
        File history = new File(tempDir, "handoffs.json");

        for (String invalid : Arrays.asList("{", "{\"schemaVersion\":2,\"records\":[]}")) {
            Files.write(history.toPath(), invalid.getBytes(StandardCharsets.UTF_8));
            assertThrows(IOException.class, store::listHandoffRecords);
            assertThrows(IOException.class, () -> store.saveHandoffRecord(record));

            store.clearHandoffRecords();
            SharedSpaceStore reopened = new SharedSpaceStore(tempDir);
            assertTrue(reopened.listHandoffRecords().isEmpty());
            assertTrue(reopened.getArtifactFile(ws.id, item.id).isFile());
            reopened.saveHandoffRecord(record);
            assertEquals(DRAFT, reopened.getHandoffRecord(record.id).state);
        }
    }

    @Test
    public void handoffHistory_prunesExpiredAndCorruptRecordsWithoutPartialSelection() throws Exception {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("Review", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem a = store.addNoteText(ws.id, "one", 1L, "one", "A");
        SharedSpaceStore.ArtifactItem b = store.addNoteText(ws.id, "two", 1L, "two", "A");
        SharedHandoff request = store.reviewHandoff(handoff(ws, a, b));
        long now = System.currentTimeMillis();
        store.saveHandoffRecord(historyRecord(store, request, DRAFT, now));
        File file = new File(tempDir, "handoffs.json");
        JSONObject root = new JSONObject(readHistory());
        JSONObject valid = root.getJSONArray("records").getJSONObject(0);
        JSONObject expired = new JSONObject(valid.toString()).put("id", "expired");
        long past = now - 91L * 24 * 60 * 60 * 1000;
        expired.put("createdAtMs", past).put("updatedAtMs", past);
        JSONObject corruptItem = new JSONObject(valid.toString()).put("id", "corrupt-item");
        corruptItem.getJSONArray("items").getJSONObject(1).put("sha256", "invalid");
        JSONObject unknownState = new JSONObject(valid.toString()).put("id", "unknown-state").put("state", "UNKNOWN");
        JSONObject duplicate = new JSONObject(valid.toString()).put("id", "duplicate");
        root.put("records", new JSONArray().put(expired).put(corruptItem).put(unknownState)
                .put(duplicate).put(valid).put(duplicate));
        Files.write(file.toPath(), root.toString().getBytes(StandardCharsets.UTF_8));

        SharedSpaceStore reopened = new SharedSpaceStore(tempDir);
        List<SharedSpaceStore.HandoffRecord> list = reopened.listHandoffRecords();
        assertEquals(1, list.size());
        assertEquals(request.batchId, list.get(0).id);
        assertEquals(2, list.get(0).items.size());
        assertEquals(1, new JSONObject(readHistory()).getJSONArray("records").length());
        assertTrue(reopened.getArtifactFile(ws.id, a.id).isFile());
        assertTrue(reopened.getArtifactFile(ws.id, b.id).isFile());
    }

    private String readHistory() throws IOException {
        return new String(Files.readAllBytes(new File(tempDir, "handoffs.json").toPath()), StandardCharsets.UTF_8);
    }

    private static SharedSpaceStore.HandoffRecord historyRecord(SharedSpaceStore store, SharedHandoff request,
            SharedSpaceStore.HandoffRecordState state, long now) {
        return store.createHandoffRecord(request, "Review", 1L, "https://muse.ai/thread/source", "Source task",
                "B", "Review task", state, null, now);
    }

    @Test
    public void exportAndImportArchive_RequiresLocalBoundAccounts() throws IOException {
        SharedSpaceStore a = new SharedSpaceStore(new File(tempDir, "a"));
        SharedSpaceStore.WorkspaceInfo ws = a.createWorkspace("跨端同步测试", Collections.singletonList(1L), null);
        a.addNoteText(ws.id, "hello from android", 1L, "hello", "Muse 1");

        File archive = new File(tempDir, "sync.musespace.zip");
        a.exportWorkspaceArchive(ws.id, archive);
        assertTrue(archive.isFile());

        SharedSpaceStore b = new SharedSpaceStore(new File(tempDir, "b"));
        try {
            b.importWorkspaceArchive(archive, Collections.emptyList(), null, null);
            fail("Expected IllegalArgumentException for empty bound accounts");
        } catch (IllegalArgumentException expected) {
        }

        SharedSpaceStore.WorkspaceInfo imported = b.importWorkspaceArchive(archive, Arrays.asList(5L, 7L), null, null);
        assertEquals("跨端同步测试", imported.name);
        assertEquals(Arrays.asList(5L, 7L), imported.boundAccountIds);
        assertFalse(b.isAccountBound(imported.id, 1L));
        assertTrue(b.isAccountBound(imported.id, 5L));

        SharedSpaceStore.ArtifactItem item = b.getManifest(imported.id).items.get(0);
        File file = b.getArtifactFile(imported.id, item.id);
        assertNotNull(file);
        assertEquals("hello from android", new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void importedSourceSurvivesRenameAndRestartWithoutOverwritingLocalProject() throws IOException {
        SharedSpaceStore source = new SharedSpaceStore(new File(tempDir, "src"));
        SharedSpaceStore.WorkspaceInfo ws = source.createWorkspace("迁移", Collections.singletonList(7L), null);
        File zip = new File(tempDir, "source.musespace.zip");
        source.exportWorkspaceArchive(ws.id, zip);

        File target = new File(tempDir, "target");
        SharedSpaceStore store = new SharedSpaceStore(target);
        SharedSpaceStore.WorkspaceInfo copy = store.importWorkspaceArchive(zip, Collections.singletonList(9L), null, null);
        store.renameWorkspace(copy.id, "本机副本");
        SharedSpaceStore reopened = new SharedSpaceStore(target);
        SharedSpaceStore.ArchiveImportPreview preview = reopened.previewWorkspaceArchive(zip);
        assertTrue(preview.duplicateSourceConflict);
        assertFalse(preview.nameConflict);
        assertEquals("迁移", preview.suggestedNewName);
        assertNull(reopened.importWorkspaceArchiveWithPlan(zip, Collections.singletonList(13L), null,
                SharedSpaceStore.ConflictPolicy.SKIP, null));
        assertEquals(1, reopened.listWorkspaces().size());
        assertEquals(copy.id, reopened.getActiveWorkspaceId());
        assertEquals(Collections.singletonList(9L), reopened.getManifest(copy.id).boundAccountIds);
    }

    @Test
    public void archiveConflictReservesSuffixWithoutSplittingSurrogatePairs() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        String stem = "12345678901234567890123456789012345";
        List<Long> ids = Collections.singletonList(1L);
        SharedSpaceStore.WorkspaceInfo original = store.createWorkspace(stem + "🌏abc", ids, null);
        File zip = new File(tempDir, "long.musespace.zip");
        store.exportWorkspaceArchive(original.id, zip);
        assertEquals(stem + " (2)", store.importWorkspaceArchiveWithPlan(zip, ids, null,
                SharedSpaceStore.ConflictPolicy.CREATE_NEW, null).name);
        assertEquals(stem + " (3)", store.previewWorkspaceArchive(zip).suggestedNewName);
    }

    @Test
    public void suggestedConflictSuffixRemainsWithinNameLimitAndKeepsEmoji() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        String stem = "1234567890123456789012345678901234🌏";
        File zip = new File(tempDir, "long-name.musespace.zip");
        SharedSpaceStore.WorkspaceInfo original = store.createWorkspace(stem + "abcd", Collections.singletonList(1L), null);
        store.exportWorkspaceArchive(original.id, zip);
        SharedSpaceStore.WorkspaceInfo copy = store.importWorkspaceArchiveWithPlan(zip,
                Collections.singletonList(1L), null, SharedSpaceStore.ConflictPolicy.CREATE_NEW, null);
        assertEquals(stem + " (2)", copy.name);
        assertEquals(40, copy.name.length());
        assertEquals(stem + " (3)", store.previewWorkspaceArchive(zip).suggestedNewName);
    }

    @Test
    public void previewAndDirectImportAgreeOnOrdinaryAndSensitiveAttachments() throws Exception {
        File zip = new File(tempDir, "mixed.musespace.zip");
        JSONArray items = new JSONArray();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            for (String name : Arrays.asList("author-notes.md", "tokenizer.md", "cookies.db", "login.PEM",
                    "auth.json", "access_token.json", "proxy.json", "unremarkable.bin")) {
                String display = name.equals("unremarkable.bin") ? "accounts.json" : name;
                items.put(new JSONObject().put("id", name).put("fileName", display).put("storedName", name));
                out.putNextEntry(new ZipEntry("files/" + name));
                out.write(1);
                out.closeEntry();
            }
            out.putNextEntry(new ZipEntry("manifest.json"));
            out.write(new JSONObject().put("schemaVersion", 1).put("workspaceId", "ws_1").put("items", items)
                    .toString().getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.ArchiveImportPreview preview = store.previewWorkspaceArchive(zip);
        assertEquals(Arrays.asList("author-notes.md", "tokenizer.md"), preview.fileNames);
        assertEquals(2, preview.totalBytes);
        assertEquals(6, preview.ignoredSensitiveEntries.size());
        SharedSpaceStore.WorkspaceInfo copy = store.importWorkspaceArchive(zip, Collections.singletonList(9L), null, null);
        assertEquals(2, copy.itemCount);
        assertEquals(2, copy.totalBytes);
        for (SharedSpaceStore.ArtifactItem item : store.getManifest(copy.id).items) {
            assertTrue(preview.fileNames.contains(item.fileName));
            assertTrue(store.getArtifactFile(copy.id, item.id).isFile());
        }
    }

    @Test
    public void importRejectsZipSlipTraversal() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        File evil = new File(tempDir, "evil.musespace.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(evil))) {
            zos.putNextEntry(new ZipEntry("../pwn.txt"));
            zos.write("bad".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        try {
            store.importWorkspaceArchive(evil, Collections.singletonList(1L), null, null);
            fail("Expected IOException for zip-slip");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("traversal") || expected.getMessage().contains("Unsafe"));
        }
    }

    @Test
    public void deleteLastWorkspaceLeavesStoreEmpty() throws IOException {
        SharedSpaceStore store = new SharedSpaceStore(tempDir);
        SharedSpaceStore.WorkspaceInfo ws = store.createWorkspace("临时", Collections.singletonList(1L), null);
        SharedSpaceStore.ArtifactItem item = store.addNoteText(ws.id, "temp", 1L, "t", "");
        File file = store.getArtifactFile(ws.id, item.id);
        assertNotNull(file);
        assertTrue(file.isFile());

        store.deleteWorkspace(ws.id);
        assertTrue(store.listWorkspaces().isEmpty());
        assertNull(store.getActiveWorkspaceId());
        assertFalse(file.exists());
    }
}
