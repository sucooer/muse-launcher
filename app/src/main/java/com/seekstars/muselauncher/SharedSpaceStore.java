package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * 跨账号本地共享区核心存储（零登录、零服务器）。
 * 与 Windows 版 MuseLauncher.Core.SharedSpaceStore 共用完全一致的 manifest.json v1 与 .musespace.zip 归档协议。
 * 强隔离约束：每个项目必须在创建/导入时显式指定参与账号集合，创建后永久锁定不可修改（仅允许删除项目重建）。
 */
public final class SharedSpaceStore {

    public static final int CURRENT_SCHEMA_VERSION = 1;
    public static final String DEFAULT_WORKSPACE_NAME_ZH = "共享项目";
    public static final int MAX_ARCHIVE_ENTRIES = 500;
    public static final long MAX_SINGLE_FILE_BYTES = 256L * 1024L * 1024L;
    public static final long MAX_TOTAL_ARCHIVE_BYTES = 1024L * 1024L * 1024L;
    public static final int MAX_RETURN_SUMMARY_CHARS = 1000;
    private static final long BUNDLE_RETENTION_MS = 24L * 60L * 60L * 1000L;
    private static final long HANDOFF_HISTORY_RETENTION_MS = 90L * 24L * 60L * 60L * 1000L;
    private static final int MAX_HANDOFF_RECORDS = 100;
    private static final long MAX_METADATA_BYTES = 16L * 1024L * 1024L;

    private static final SecureRandom RNG = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    public static final class WorkspaceInfo {
        public final String id;
        public final String name;
        public final List<Long> boundAccountIds;
        public final List<String> boundAccountNames;
        public final long createdAtMs;
        public final long updatedAtMs;
        public final int itemCount;
        public final long totalBytes;

        public WorkspaceInfo(String id, String name, List<Long> boundAccountIds,
                             List<String> boundAccountNames, long createdAtMs, long updatedAtMs,
                             int itemCount, long totalBytes) {
            this.id = id;
            this.name = name;
            this.boundAccountIds = Collections.unmodifiableList(new ArrayList<>(boundAccountIds));
            this.boundAccountNames = Collections.unmodifiableList(new ArrayList<>(boundAccountNames));
            this.createdAtMs = createdAtMs;
            this.updatedAtMs = updatedAtMs;
            this.itemCount = itemCount;
            this.totalBytes = totalBytes;
        }
    }

    public static final class ArtifactItem {
        public final String id;
        public final String fileName;
        public final String storedName;
        public final String mimeType;
        public final String kind;
        public final long sizeBytes;
        public final long sourceAccountId;
        public final String sourceAccountName;
        public final String summary;
        public final long createdAtMs;

        public ArtifactItem(String id, String fileName, String storedName, String mimeType,
                            String kind, long sizeBytes, long sourceAccountId,
                            String sourceAccountName, String summary, long createdAtMs) {
            this.id = id;
            this.fileName = fileName;
            this.storedName = storedName;
            this.mimeType = mimeType;
            this.kind = kind;
            this.sizeBytes = sizeBytes;
            this.sourceAccountId = sourceAccountId;
            this.sourceAccountName = sourceAccountName;
            this.summary = summary;
            this.createdAtMs = createdAtMs;
        }

        public ArtifactItem withStoredName(String nextStored) {
            return new ArtifactItem(id, fileName, nextStored, mimeType, kind, sizeBytes,
                    sourceAccountId, sourceAccountName, summary, createdAtMs);
        }

        public ArtifactItem withSizeBytes(long nextSize) {
            return new ArtifactItem(id, fileName, storedName, mimeType, kind, nextSize,
                    sourceAccountId, sourceAccountName, summary, createdAtMs);
        }
    }

    public static final class WorkspaceManifest {
        public final int schemaVersion;
        public final String workspaceId;
        public String workspaceName;
        public final List<Long> boundAccountIds;
        public final List<String> boundAccountNames;
        public final long createdAtMs;
        public long updatedAtMs;
        public final List<ArtifactItem> items;

        public WorkspaceManifest(int schemaVersion, String workspaceId, String workspaceName,
                                 List<Long> boundAccountIds, List<String> boundAccountNames,
                                 long createdAtMs, long updatedAtMs, List<ArtifactItem> items) {
            this.schemaVersion = schemaVersion;
            this.workspaceId = workspaceId;
            this.workspaceName = workspaceName;
            this.boundAccountIds = Collections.unmodifiableList(new ArrayList<>(boundAccountIds));
            this.boundAccountNames = Collections.unmodifiableList(new ArrayList<>(boundAccountNames));
            this.createdAtMs = createdAtMs;
            this.updatedAtMs = updatedAtMs;
            this.items = items;
        }
    }

    public static final class FeedPayload {
        public final File file;
        public final String displayFileName;
        public final boolean bundleZip;
        public final int itemCount;
        public final String handoffPrompt;
        public final List<ArtifactItem> items;

        public FeedPayload(File file, String displayFileName, boolean bundleZip,
                           int itemCount, String handoffPrompt, List<ArtifactItem> items) {
            this.file = file;
            this.displayFileName = displayFileName;
            this.bundleZip = bundleZip;
            this.itemCount = itemCount;
            this.handoffPrompt = handoffPrompt;
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
        }
    }

    public enum HandoffRecordState {
        DRAFT,
        WAITING_FOR_PICKER,
        PREPARING,
        HANDING_TO_PICKER,
        PICKER_RETURNED,
        TARGET_OPENED,
        MISSING_REPORTED,
        VERIFIED_BY_USER,
        SUPPLEMENT_DRAFT,
        SUPERSEDED,
        RETURN_DRAFT_READY
    }

    /** Minimal local references for recovery; this never contains the artifact bytes. */
    public static final class HandoffRecord {
        public final String id;
        public final String workspaceId;
        public final String workspaceName;
        public final long sourceAccountId;
        public final String sourceChatUrl;
        public final String sourceTaskKey;
        public final String sourceTaskTitle;
        public final long targetAccountId;
        public final String targetAccountName;
        public final String targetChatUrl;
        public final String targetTitle;
        public final List<ArtifactItem> items;
        public final HandoffRecordState state;
        public final String parentId;
        public final String returnSummary;
        public final long createdAtMs;
        public final long updatedAtMs;
        private final Map<String, String> digests;

        HandoffRecord(String id, String workspaceId, String workspaceName, long sourceAccountId,
                      String sourceChatUrl, String sourceTaskKey, String sourceTaskTitle,
                      long targetAccountId, String targetAccountName, String targetChatUrl, String targetTitle,
                      List<ArtifactItem> items, Map<String, String> digests, HandoffRecordState state,
                      String parentId, String returnSummary, long createdAtMs, long updatedAtMs) {
            this.id = id == null ? "" : id;
            this.workspaceId = workspaceId == null ? "" : workspaceId;
            this.workspaceName = workspaceName == null ? "" : workspaceName;
            this.sourceAccountId = sourceAccountId;
            this.sourceChatUrl = sourceChatUrl == null ? "" : sourceChatUrl;
            this.sourceTaskKey = sourceTaskKey == null ? "" : sourceTaskKey;
            this.sourceTaskTitle = sourceTaskTitle == null ? "" : sourceTaskTitle;
            this.targetAccountId = targetAccountId;
            this.targetAccountName = targetAccountName == null ? "" : targetAccountName;
            this.targetChatUrl = targetChatUrl == null ? "" : targetChatUrl;
            this.targetTitle = targetTitle == null ? "" : targetTitle;
            List<ArtifactItem> refs = new ArrayList<>();
            for (ArtifactItem item : items) {
                refs.add(new ArtifactItem(item.id, item.fileName, item.storedName, item.mimeType, item.kind,
                        item.sizeBytes, item.sourceAccountId, item.sourceAccountName, "", item.createdAtMs));
            }
            this.items = Collections.unmodifiableList(refs);
            Map<String, String> hashes = new HashMap<>();
            if (digests != null) hashes.putAll(digests);
            this.digests = Collections.unmodifiableMap(hashes);
            this.state = state;
            this.parentId = parentId == null ? "" : parentId;
            this.returnSummary = returnSummary == null ? "" : returnSummary;
            this.createdAtMs = createdAtMs;
            this.updatedAtMs = updatedAtMs;
        }

        public String digestFor(String itemId) {
            return digests.get(itemId);
        }

        public boolean canResume() {
            return state == HandoffRecordState.DRAFT || state == HandoffRecordState.SUPPLEMENT_DRAFT
                    || state == HandoffRecordState.WAITING_FOR_PICKER || state == HandoffRecordState.PREPARING;
        }

        public boolean canInspectTarget() {
            return state == HandoffRecordState.HANDING_TO_PICKER || state == HandoffRecordState.PICKER_RETURNED
                    || state == HandoffRecordState.MISSING_REPORTED || state == HandoffRecordState.TARGET_OPENED;
        }

        public boolean canVerify() {
            return state == HandoffRecordState.TARGET_OPENED;
        }

        public boolean canReportMissing() {
            return state == HandoffRecordState.TARGET_OPENED;
        }

        HandoffRecord withState(HandoffRecordState next, String note, long now) {
            return new HandoffRecord(id, workspaceId, workspaceName, sourceAccountId, sourceChatUrl,
                    sourceTaskKey, sourceTaskTitle, targetAccountId, targetAccountName, targetChatUrl,
                    targetTitle, items, digests, next, parentId, note, createdAtMs, Math.max(updatedAtMs, now));
        }
    }

    public enum FeedFailureReason {
        NO_SELECTION,
        SELECTION_CHANGED,
        FILES_UNAVAILABLE,
        SIZE_LIMIT
    }

    public static final class FeedPreparationException extends IOException {
        public final FeedFailureReason reason;
        public final int selectedCount;
        public final int availableCount;
        public final List<String> affectedNames;

        FeedPreparationException(FeedFailureReason reason, int selectedCount,
                                 int availableCount, List<String> affectedNames) {
            super(reason.name());
            this.reason = reason;
            this.selectedCount = selectedCount;
            this.availableCount = availableCount;
            this.affectedNames = Collections.unmodifiableList(new ArrayList<>(affectedNames));
        }
    }

    private static final class BoundAccounts {
        final List<Long> ids;
        final List<String> names;

        BoundAccounts(List<Long> ids, List<String> names) {
            this.ids = ids;
            this.names = names;
        }
    }

    private static final class IndexEntry {
        String id;
        String sourceWorkspaceId = "";
        String name;
        List<Long> boundAccountIds = new ArrayList<>();
        List<String> boundAccountNames = new ArrayList<>();
        long createdAtMs;
        long updatedAtMs;
    }

    private static final class WorkspaceIndex {
        int schemaVersion = CURRENT_SCHEMA_VERSION;
        String activeWorkspaceId = "";
        final List<IndexEntry> workspaces = new ArrayList<>();
    }

    private final Object gate = new Object();
    private final File rootDir;
    private final File workspacesDir;
    private final File bundlesDir;
    private final File indexFile;
    private final File handoffHistoryFile;

    public SharedSpaceStore(File rootDirectory) throws IOException {
        if (rootDirectory == null) throw new IllegalArgumentException("rootDirectory == null");
        this.rootDir = rootDirectory.getAbsoluteFile();
        this.workspacesDir = new File(this.rootDir, "workspaces");
        this.bundlesDir = new File(this.rootDir, "bundles");
        this.indexFile = new File(this.rootDir, "workspaces.json");
        this.handoffHistoryFile = new File(this.rootDir, "handoffs.json");
        ensureDir(this.workspacesDir);
        ensureDir(this.bundlesDir);
    }

    public File getRootDirectory() {
        return rootDir;
    }

    public HandoffRecord createHandoffRecord(SharedHandoff request, String workspaceName,
                                              long sourceAccountId, String sourceChatUrl,
                                              String sourceTaskTitle, String targetAccountName,
                                              String targetTitle, HandoffRecordState state,
                                              String parentId, long now) {
        Map<String, String> hashes = new HashMap<>();
        for (ArtifactItem item : request.items) {
            byte[] digest = request.digestFor(item.id);
            if (digest != null) hashes.put(item.id, hex(digest));
        }
        return new HandoffRecord(request.batchId, request.target.workspaceId, workspaceName,
                sourceAccountId, sourceChatUrl, request.sourceTaskKey, sourceTaskTitle,
                request.target.accountId, targetAccountName, request.target.chatUrl, targetTitle,
                request.items, hashes, state, parentId, "", now, now);
    }

    public void saveHandoffRecord(HandoffRecord record) throws IOException {
        if (!isValidHandoffRecord(record) || !record.canResume() || !record.parentId.isEmpty()
                || record.state == HandoffRecordState.SUPPLEMENT_DRAFT) {
            throw new IOException("Invalid new handoff record");
        }
        synchronized (gate) {
            List<HandoffRecord> records = loadHandoffRecordsNoLock();
            if (findHandoffRecord(records, record.id) != null) throw new IOException("Handoff record already exists");
            IndexEntry workspace = requireEntryNoLock(loadIndexNoLock(), record.workspaceId);
            ensureAccountBoundNoLock(workspace, record.targetAccountId);
            if (record.sourceAccountId > 0) ensureAccountBoundNoLock(workspace, record.sourceAccountId);
            records.add(0, record);
            List<HandoffRecord> kept = pruneHandoffRecords(records, System.currentTimeMillis());
            if (findHandoffRecord(kept, record.id) == null) throw new IOException("Handoff record has expired");
            saveHandoffRecordsNoLock(kept);
        }
    }

    public HandoffRecord getHandoffRecord(String id) {
        if (id == null || id.isEmpty()) return null;
        synchronized (gate) {
            try {
                return findHandoffRecord(loadHandoffRecordsNoLock(), id);
            } catch (IOException ex) {
                return null;
            }
        }
    }

    public List<HandoffRecord> listHandoffRecords() throws IOException {
        synchronized (gate) {
            return Collections.unmodifiableList(loadHandoffRecordsNoLock());
        }
    }

    public boolean updateHandoffRecordState(String id, HandoffRecordState state, long now) throws IOException {
        return updateHandoffRecord(id, state, null, false, now);
    }

    public boolean updateHandoffReturnDraft(String id, String summary, boolean keepOnDevice,
                                            long now) throws IOException {
        String text = summary == null ? "" : summary.trim();
        if (text.isEmpty() || text.length() > MAX_RETURN_SUMMARY_CHARS) return false;
        return updateHandoffRecord(id, HandoffRecordState.RETURN_DRAFT_READY,
                keepOnDevice ? text : "", true, now);
    }

    public HandoffRecord createSupplementDraft(String parentId, Collection<String> missingItemIds,
                                                long now) throws IOException {
        if (parentId == null || missingItemIds == null || missingItemIds.isEmpty()) {
            throw new IOException("No missing items selected");
        }
        synchronized (gate) {
            List<HandoffRecord> records = loadHandoffRecordsNoLock();
            HandoffRecord parent = findHandoffRecord(records, parentId);
            if (parent == null || parent.state != HandoffRecordState.MISSING_REPORTED) {
                throw new IOException("Handoff is not ready for missing-item review");
            }
            Set<String> wanted = new HashSet<>(missingItemIds);
            for (HandoffRecord existing : records) {
                if (!parentId.equals(existing.parentId) || !existing.canResume()) continue;
                for (ArtifactItem item : existing.items) {
                    if (wanted.contains(item.id)) throw new IOException("A supplement draft already includes this item");
                }
            }
            List<ArtifactItem> selected = new ArrayList<>();
            Map<String, String> hashes = new HashMap<>();
            for (ArtifactItem item : parent.items) {
                if (!wanted.remove(item.id)) continue;
                String digest = parent.digestFor(item.id);
                if (digest == null) throw new IOException("Missing original file digest");
                selected.add(item);
                hashes.put(item.id, digest);
            }
            if (!wanted.isEmpty() || selected.isEmpty()) throw new IOException("Missing item selection changed");
            String childId = generateId("ho");
            long timestamp = Math.max(now, parent.updatedAtMs);
            HandoffRecord child = new HandoffRecord(childId, parent.workspaceId, parent.workspaceName,
                    parent.sourceAccountId, parent.sourceChatUrl, parent.sourceTaskKey, parent.sourceTaskTitle,
                    parent.targetAccountId, parent.targetAccountName, parent.targetChatUrl, parent.targetTitle,
                    selected, hashes, HandoffRecordState.SUPPLEMENT_DRAFT, parent.id, "", timestamp, timestamp);
            removeHandoffRecordNoLock(records, parent.id);
            records.add(0, parent.withState(HandoffRecordState.MISSING_REPORTED, parent.returnSummary, timestamp));
            records.add(0, child);
            List<HandoffRecord> kept = pruneHandoffRecords(records, System.currentTimeMillis());
            if (findHandoffRecord(kept, parentId) == null || findHandoffRecord(kept, childId) == null) {
                throw new IOException("Handoff record has expired");
            }
            saveHandoffRecordsNoLock(kept);
            return child;
        }
    }

    public boolean deleteHandoffRecord(String id) throws IOException {
        if (id == null || id.isEmpty()) return false;
        synchronized (gate) {
            List<HandoffRecord> records = loadHandoffRecordsNoLock();
            int before = records.size();
            removeHandoffRecordNoLock(records, id);
            if (before == records.size()) return false;
            saveHandoffRecordsNoLock(records);
            return true;
        }
    }

    public void clearHandoffRecords() throws IOException {
        synchronized (gate) {
            saveHandoffRecordsNoLock(Collections.emptyList());
        }
    }

    SharedHandoff restoreHandoffRequest(HandoffRecord record, SharedHandoff.Target target) throws IOException {
        if (record == null) throw new IOException("Handoff record is unavailable");
        synchronized (gate) {
            record = findHandoffRecord(loadHandoffRecordsNoLock(), record.id);
            if (record == null || !record.canResume()) throw new IOException("Handoff cannot be resumed");
        }
        if (target == null || !record.workspaceId.equals(target.workspaceId)
                || record.targetAccountId != target.accountId || !record.targetChatUrl.equals(target.chatUrl)) {
            throw new IOException("Handoff target changed");
        }
        Map<String, byte[]> digests = new HashMap<>();
        for (ArtifactItem item : record.items) {
            byte[] digest = parseDigest(record.digestFor(item.id));
            if (digest == null) throw new IOException("Handoff verification data is unavailable");
            digests.put(item.id, digest);
        }
        return SharedHandoff.restore(target, record.items, record.sourceTaskKey,
                record.id, digests);
    }

    private boolean updateHandoffRecord(String id, HandoffRecordState state, String note,
                                        boolean replaceNote, long now) throws IOException {
        if (id == null || id.isEmpty() || state == null) return false;
        synchronized (gate) {
            List<HandoffRecord> records = loadHandoffRecordsNoLock();
            for (int i = 0; i < records.size(); i++) {
                HandoffRecord current = records.get(i);
                if (!id.equals(current.id)) continue;
                if (!canTransitionHandoff(current, state, replaceNote)) return false;
                records.remove(i);
                records.add(0, current.withState(state, replaceNote ? note : current.returnSummary, now));
                if (state == HandoffRecordState.VERIFIED_BY_USER) {
                    closeUnsubmittedSupplements(records, current.id, now);
                }
                List<HandoffRecord> kept = pruneHandoffRecords(records, System.currentTimeMillis());
                if (findHandoffRecord(kept, id) == null) return false;
                saveHandoffRecordsNoLock(kept);
                return true;
            }
            return false;
        }
    }

    private static void closeUnsubmittedSupplements(List<HandoffRecord> records, String parentId, long now) {
        Set<String> descendants = new HashSet<>();
        descendants.add(parentId);
        // Traverse submitted supplements as well: they can have drafts of their own.
        boolean added;
        do {
            added = false;
            for (HandoffRecord record : records) {
                if (descendants.contains(record.parentId)) added |= descendants.add(record.id);
            }
        } while (added);
        descendants.remove(parentId);
        for (int i = 0; i < records.size(); i++) {
            HandoffRecord record = records.get(i);
            if (descendants.contains(record.id) && record.canResume()) {
                records.set(i, record.withState(HandoffRecordState.SUPERSEDED, record.returnSummary, now));
            }
        }
    }

    private static boolean canTransitionHandoff(HandoffRecord current, HandoffRecordState next,
                                                boolean savingReturnDraft) {
        switch (next) {
            case DRAFT:
            case WAITING_FOR_PICKER:
            case PREPARING:
                return current.canResume();
            case HANDING_TO_PICKER:
                return current.state == HandoffRecordState.PREPARING;
            case PICKER_RETURNED:
                return current.state == HandoffRecordState.HANDING_TO_PICKER;
            case TARGET_OPENED:
                return current.state == HandoffRecordState.HANDING_TO_PICKER
                        || current.state == HandoffRecordState.PICKER_RETURNED
                        || current.state == HandoffRecordState.MISSING_REPORTED
                        || current.state == HandoffRecordState.TARGET_OPENED;
            case MISSING_REPORTED:
                return current.canReportMissing();
            case VERIFIED_BY_USER:
                return current.canVerify();
            case RETURN_DRAFT_READY:
                return savingReturnDraft && current.sourceAccountId > 0
                        && (current.state == HandoffRecordState.VERIFIED_BY_USER
                        || current.state == HandoffRecordState.RETURN_DRAFT_READY);
            default:
                return false;
        }
    }

    private static HandoffRecord findHandoffRecord(List<HandoffRecord> records, String id) {
        for (HandoffRecord record : records) if (record.id.equals(id)) return record;
        return null;
    }

    private static void removeHandoffRecordNoLock(List<HandoffRecord> records, String id) {
        for (int i = records.size() - 1; i >= 0; i--) {
            if (id.equals(records.get(i).id)) records.remove(i);
        }
    }

    private static List<HandoffRecord> pruneHandoffRecords(List<HandoffRecord> records, long now) {
        long cutoff = now - HANDOFF_HISTORY_RETENTION_MS;
        List<HandoffRecord> kept = new ArrayList<>();
        for (HandoffRecord record : records) {
            if (record.updatedAtMs >= cutoff) kept.add(record);
        }
        Collections.sort(kept, (a, b) -> Long.compare(b.updatedAtMs, a.updatedAtMs));
        if (kept.size() > MAX_HANDOFF_RECORDS) {
            kept = new ArrayList<>(kept.subList(0, MAX_HANDOFF_RECORDS));
        }
        return kept;
    }

    private static boolean isValidHandoffRecord(HandoffRecord record) {
        if (record == null || record.state == null || !isSafeSingleSegment(record.id) || !isSafeSingleSegment(record.workspaceId)
                || record.targetAccountId <= 0 || record.items.isEmpty()
                || record.items.size() > MAX_ARCHIVE_ENTRIES - 2
                || record.createdAtMs <= 0 || record.updatedAtMs < record.createdAtMs
                || record.targetChatUrl.isEmpty()
                || !record.targetChatUrl.equals(SharedHandoff.Target.conversationUrl(record.targetChatUrl))
                || (!record.parentId.isEmpty() && (!isSafeSingleSegment(record.parentId) || record.parentId.equals(record.id)))
                || ((record.state == HandoffRecordState.SUPPLEMENT_DRAFT
                        || record.state == HandoffRecordState.SUPERSEDED) && record.parentId.isEmpty())
                || record.returnSummary.length() > MAX_RETURN_SUMMARY_CHARS) return false;
        if (record.sourceAccountId > 0) {
            if (record.sourceChatUrl.isEmpty()
                    || !record.sourceChatUrl.equals(SharedHandoff.Target.conversationUrl(record.sourceChatUrl))
                    || !record.sourceTaskKey.equals(TaskBoardStore.buildKey(record.sourceAccountId, record.sourceChatUrl))) {
                return false;
            }
        } else if (record.sourceAccountId != 0 || !record.sourceChatUrl.isEmpty() || !record.sourceTaskKey.isEmpty()
                || record.state == HandoffRecordState.RETURN_DRAFT_READY || !record.returnSummary.isEmpty()) {
            return false;
        }
        Set<String> itemIds = new HashSet<>();
        Set<String> storedNames = new HashSet<>();
        long total = 0L;
        for (ArtifactItem item : record.items) {
            String digest = record.digestFor(item.id);
            if (!isSafeSingleSegment(item.id) || !isSafeSingleSegment(item.storedName)
                    || !itemIds.add(item.id) || !storedNames.add(item.storedName)
                    || item.fileName == null || item.fileName.isEmpty() || item.sizeBytes <= 0
                    || item.sizeBytes > MAX_SINGLE_FILE_BYTES || total > MAX_TOTAL_ARCHIVE_BYTES - item.sizeBytes
                    || digest == null || !digest.matches("[0-9a-f]{64}")) return false;
            total += item.sizeBytes;
        }
        return true;
    }

    public String getActiveWorkspaceId() {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            if (index.workspaces.isEmpty()) return null;
            IndexEntry match = findEntryOrNull(index, index.activeWorkspaceId);
            return match != null ? match.id : index.workspaces.get(0).id;
        }
    }

    public void setActiveWorkspace(String workspaceId) throws IOException {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            if (findEntryOrNull(index, workspaceId) == null) {
                throw new IllegalArgumentException("Workspace not found: " + workspaceId);
            }
            index.activeWorkspaceId = workspaceId;
            saveIndexNoLock(index);
        }
    }

    public List<WorkspaceInfo> listWorkspaces() throws IOException {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            List<WorkspaceInfo> out = new ArrayList<>(index.workspaces.size());
            for (IndexEntry e : index.workspaces) {
                out.add(buildInfoNoLock(e));
            }
            return out;
        }
    }

    /**
     * 新建共享项目并永久锁定参与账号列表（必须至少包含 1 个有效账号 ID；创建后不允许修改，仅可删除项目）。
     */
    public WorkspaceInfo createWorkspace(String name, Collection<Long> boundAccountIds,
                                         Map<Long, String> accountNames) throws IOException {
        BoundAccounts bound = normalizeBoundAccounts(boundAccountIds, accountNames);
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            long now = System.currentTimeMillis();
            IndexEntry e = new IndexEntry();
            e.id = generateId("ws");
            e.name = sanitizeWorkspaceName(name);
            e.boundAccountIds = new ArrayList<>(bound.ids);
            e.boundAccountNames = new ArrayList<>(bound.names);
            e.createdAtMs = now;
            e.updatedAtMs = now;
            ensureWorkspaceFilesNoLock(e);
            index.workspaces.add(e);
            index.activeWorkspaceId = e.id;
            saveIndexNoLock(index);
            return buildInfoNoLock(e);
        }
    }

    public WorkspaceInfo renameWorkspace(String workspaceId, String newName) throws IOException {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            e.name = sanitizeWorkspaceName(newName);
            e.updatedAtMs = System.currentTimeMillis();
            WorkspaceManifest m = loadManifestNoLock(e);
            m.workspaceName = e.name;
            m.updatedAtMs = e.updatedAtMs;
            saveManifestNoLock(e.id, m);
            saveIndexNoLock(index);
            return buildInfoNoLock(e);
        }
    }

    public boolean isAccountBound(String workspaceId, long accountId) {
        if (workspaceId == null || workspaceId.isEmpty() || accountId <= 0L) return false;
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = findEntryOrNull(index, workspaceId);
            return e != null && isAccountBoundNoLock(e, accountId);
        }
    }

    public void ensureAccountBound(String workspaceId, long accountId) throws IOException {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            ensureAccountBoundNoLock(e, accountId);
        }
    }

    public void clearWorkspace(String workspaceId) throws IOException {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            File filesDir = workspaceFilesDir(e.id);
            File[] children = filesDir.listFiles();
            if (children != null) {
                for (File f : children) {
                    if (f.isFile()) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            }
            ensureDir(filesDir);
            long now = System.currentTimeMillis();
            e.updatedAtMs = now;
            WorkspaceManifest m = loadManifestNoLock(e);
            m.items.clear();
            m.updatedAtMs = now;
            saveManifestNoLock(e.id, m);
            saveIndexNoLock(index);
        }
    }

    /** 永久删除整个共享项目及其内全部文件（唯一可解除账号绑定的途径）。 */
    public void deleteWorkspace(String workspaceId) throws IOException {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            index.workspaces.remove(e);
            deleteRecursive(workspaceDir(e.id));

            if (index.workspaces.isEmpty()) {
                index.activeWorkspaceId = "";
            } else if (e.id.equals(index.activeWorkspaceId)) {
                index.activeWorkspaceId = index.workspaces.get(0).id;
            }
            saveIndexNoLock(index);
        }
    }

    public File getWorkspaceDirectory(String workspaceId) throws IOException {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            return workspaceDir(e.id);
        }
    }

    public WorkspaceInfo getWorkspaceInfo(String workspaceId) throws IOException {
        if (workspaceId == null || workspaceId.isEmpty()) return null;
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = findEntryOrNull(index, workspaceId);
            return e == null ? null : buildInfoNoLock(e);
        }
    }

    public WorkspaceManifest getManifest(String workspaceId) throws IOException {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            return loadManifestNoLock(e);
        }
    }

    public File getArtifactFile(String workspaceId, String itemId) throws IOException {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = findEntryOrNull(index, workspaceId);
            if (e == null) return null;
            WorkspaceManifest m = loadManifestNoLock(e);
            for (ArtifactItem item : m.items) {
                if (item.id.equals(itemId) && isSafeSingleSegment(item.storedName)) {
                    File f = new File(workspaceFilesDir(e.id), item.storedName);
                    return f.isFile() ? f : null;
                }
            }
            return null;
        }
    }

    public ArtifactItem addFile(String workspaceId, File sourceFile,
                                long sourceAccountId, String sourceAccountName,
                                String summary, String displayFileName) throws IOException {
        if (sourceFile == null || !sourceFile.isFile()) {
            throw new IOException("Source file does not exist");
        }
        if (sourceFile.length() > MAX_SINGLE_FILE_BYTES) {
            throw new IOException("File exceeds limit (" + formatByteSize(MAX_SINGLE_FILE_BYTES) + ")");
        }
        try (InputStream in = new FileInputStream(sourceFile)) {
            return addFromStream(workspaceId, in,
                    displayFileName != null ? displayFileName : sourceFile.getName(),
                    sourceAccountId, sourceAccountName, summary);
        }
    }

    public ArtifactItem addFromStream(String workspaceId, InputStream in, String displayFileName,
                                      long sourceAccountId, String sourceAccountName,
                                      String summary) throws IOException {
        if (in == null) throw new IllegalArgumentException("InputStream == null");
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            ensureAccountBoundNoLock(e, sourceAccountId);
            ensureWorkspaceFilesNoLock(e);

            String cleanName = sanitizeDisplayFileName(displayFileName, "artifact.bin");
            String itemId = generateId("it");
            String storedName = buildSafeStoredName(itemId, cleanName);
            File dest = new File(workspaceFilesDir(e.id), storedName);
            File tmp = new File(workspaceFilesDir(e.id), storedName + ".tmp." + randomHex(4));
            long written;
            try (OutputStream out = new FileOutputStream(tmp)) {
                written = copyBounded(in, out, MAX_SINGLE_FILE_BYTES);
            } catch (IOException ex) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                throw ex;
            }
            atomicRename(tmp, dest);

            String mime = guessMimeType(cleanName);
            String kind = classifyKind(cleanName, mime);
            long now = System.currentTimeMillis();
            String resolvedSummary = (summary != null && !summary.trim().isEmpty())
                    ? summarizeText(summary, 100)
                    : tryExtractFileSummary(dest, kind);

            ArtifactItem item = new ArtifactItem(
                    itemId,
                    cleanName,
                    storedName,
                    mime,
                    kind,
                    written,
                    sourceAccountId,
                    sourceAccountName == null ? "" : sourceAccountName.trim(),
                    resolvedSummary,
                    now);

            WorkspaceManifest m = loadManifestNoLock(e);
            m.items.add(0, item);
            m.updatedAtMs = now;
            e.updatedAtMs = now;
            saveManifestNoLock(e.id, m);
            saveIndexNoLock(index);
            return item;
        }
    }

    public ArtifactItem addNoteText(String workspaceId, String textContent,
                                    long sourceAccountId, String title,
                                    String sourceAccountName) throws IOException {
        if (textContent == null || textContent.trim().isEmpty()) {
            throw new IllegalArgumentException("Text content is empty");
        }
        String trimmed = textContent.trim();
        boolean isJson = looksLikeJson(trimmed);
        String ext = isJson ? ".json" : ".md";
        String baseTitle = (title == null || title.trim().isEmpty())
                ? deriveTitleFromText(trimmed, isJson ? "data" : "note")
                : title.trim();
        if (!baseTitle.toLowerCase(Locale.ROOT).endsWith(ext)) {
            baseTitle = baseTitle + ext;
        }

        byte[] bytes = textContent.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_SINGLE_FILE_BYTES) {
            throw new IOException("Note exceeds size limit");
        }

        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            ensureAccountBoundNoLock(e, sourceAccountId);
            ensureWorkspaceFilesNoLock(e);

            String cleanName = sanitizeDisplayFileName(baseTitle, isJson ? "data.json" : "note.md");
            String itemId = generateId("it");
            String storedName = buildSafeStoredName(itemId, cleanName);
            File dest = new File(workspaceFilesDir(e.id), storedName);
            atomicWriteBytes(dest, bytes);

            long now = System.currentTimeMillis();
            ArtifactItem item = new ArtifactItem(
                    itemId,
                    cleanName,
                    storedName,
                    isJson ? "application/json" : "text/markdown",
                    isJson ? "json" : "note",
                    bytes.length,
                    sourceAccountId,
                    sourceAccountName == null ? "" : sourceAccountName.trim(),
                    summarizeText(trimmed, 90),
                    now);

            WorkspaceManifest m = loadManifestNoLock(e);
            m.items.add(0, item);
            m.updatedAtMs = now;
            e.updatedAtMs = now;
            saveManifestNoLock(e.id, m);
            saveIndexNoLock(index);
            return item;
        }
    }

    public boolean removeItem(String workspaceId, String itemId) throws IOException {
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            WorkspaceManifest m = loadManifestNoLock(e);
            int idx = -1;
            for (int i = 0; i < m.items.size(); i++) {
                if (m.items.get(i).id.equals(itemId)) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) return false;
            ArtifactItem removed = m.items.remove(idx);
            if (isSafeSingleSegment(removed.storedName)) {
                File f = new File(workspaceFilesDir(e.id), removed.storedName);
                //noinspection ResultOfMethodCallIgnored
                if (f.isFile()) f.delete();
            }
            long now = System.currentTimeMillis();
            m.updatedAtMs = now;
            e.updatedAtMs = now;
            saveManifestNoLock(e.id, m);
            saveIndexNoLock(index);
            return true;
        }
    }

    /**
     * 准备投喂载荷（强校验 targetAccountId 属于该项目绑定账号）：
     * 1 个文件直接暂存为干净原名；多文件自动打包为含 manifest.json 与 README_HANDOFF.txt 的 ZIP。
     */
    public FeedPayload prepareFeedPayload(String workspaceId,
                                          long targetAccountId,
                                          Collection<String> selectedItemIds,
                                          boolean chinesePrompt) throws IOException {
        synchronized (gate) {
            pruneOldBundlesNoLock();
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            ensureAccountBoundNoLock(e, targetAccountId);
            WorkspaceManifest m = loadManifestNoLock(e);

            List<ArtifactItem> picked = new ArrayList<>();
            if (selectedItemIds == null || selectedItemIds.isEmpty()) {
                throw new FeedPreparationException(FeedFailureReason.NO_SELECTION, 0, 0, Collections.emptyList());
            } else {
                Set<String> wanted = new HashSet<>(selectedItemIds);
                for (ArtifactItem item : m.items) {
                    if (wanted.contains(item.id)) picked.add(item);
                }
            }

            List<ArtifactItem> resolvedItems = new ArrayList<>();
            List<File> resolvedFiles = new ArrayList<>();
            for (ArtifactItem item : picked) {
                if (!isSafeSingleSegment(item.storedName)) continue;
                File f = new File(workspaceFilesDir(e.id), item.storedName);
                if (f.isFile()) {
                    resolvedItems.add(item);
                    resolvedFiles.add(f);
                }
            }
            if (resolvedItems.isEmpty()) {
                throw new IOException("No available files in shared workspace");
            }

            return packageFeed(e, resolvedItems, resolvedFiles, chinesePrompt, null);
        }
    }

    // Manual handoffs must match the original selection, not just the surviving manifest rows.
    SharedHandoff reviewHandoff(SharedHandoff request) throws IOException {
        List<File> files = new ArrayList<>();
        synchronized (gate) {
            checkHandoffNoLock(request, files);
        }
        Map<String, byte[]> hashes = new HashMap<>();
        for (int i = 0; i < files.size(); i++) {
            ArtifactItem item = request.items.get(i);
            try (InputStream in = new FileInputStream(files.get(i))) {
                hashes.put(item.id, digest(in, item.sizeBytes));
            } catch (IOException ex) {
                throw unavailable(request.items.size(), item, ex);
            }
        }
        return request.reviewed(hashes);
    }

    private static FeedPreparationException unavailable(int count, ArtifactItem item, IOException cause) {
        FeedPreparationException failure = new FeedPreparationException(FeedFailureReason.FILES_UNAVAILABLE,
                count, count - 1, Collections.singletonList(item.fileName));
        failure.initCause(cause);
        return failure;
    }

    private IndexEntry checkHandoffNoLock(SharedHandoff request, List<File> files) throws IOException {
        WorkspaceIndex index = loadIndexNoLock();
        IndexEntry e = requireEntryNoLock(index, request.target.workspaceId);
        ensureAccountBoundNoLock(e, request.target.accountId);
        List<ArtifactItem> selected = request.items;
        if (selected.isEmpty()) {
            throw new FeedPreparationException(FeedFailureReason.NO_SELECTION, 0, 0, Collections.emptyList());
        }
        Map<String, ArtifactItem> live = new HashMap<>();
        for (ArtifactItem item : loadManifestNoLock(e).items) {
            if (live.put(item.id, item) != null) {
                throw new FeedPreparationException(FeedFailureReason.SELECTION_CHANGED,
                        selected.size(), 0, Collections.singletonList(item.fileName));
            }
        }
        List<String> unavailable = new ArrayList<>();
        long total = 0;
        for (ArtifactItem item : selected) {
            ArtifactItem current = live.remove(item.id);
            File src = new File(workspaceFilesDir(e.id), item.storedName);
            if (current == null || !current.storedName.equals(item.storedName)
                    || !current.fileName.equals(item.fileName) || current.sizeBytes != item.sizeBytes
                    || current.sourceAccountId != item.sourceAccountId || current.createdAtMs != item.createdAtMs
                    || !current.mimeType.equals(item.mimeType) || !current.kind.equals(item.kind)
                    || !current.sourceAccountName.equals(item.sourceAccountName)
                    || !isSafeSingleSegment(item.storedName) || !src.isFile() || !src.canRead()
                    || item.sizeBytes <= 0 || src.length() != item.sizeBytes) {
                unavailable.add(item.fileName);
                continue;
            }
            if (item.sizeBytes > MAX_SINGLE_FILE_BYTES || total > MAX_TOTAL_ARCHIVE_BYTES - item.sizeBytes
                    || selected.size() > MAX_ARCHIVE_ENTRIES - 2) {
                throw new FeedPreparationException(FeedFailureReason.SIZE_LIMIT,
                        selected.size(), files.size(), Collections.singletonList(item.fileName));
            }
            total += item.sizeBytes;
            files.add(src);
        }
        if (!unavailable.isEmpty()) {
            throw new FeedPreparationException(FeedFailureReason.FILES_UNAVAILABLE,
                    selected.size(), files.size(), unavailable);
        }
        return e;
    }

    FeedPayload prepareManualHandoff(SharedHandoff request, boolean chinese) throws IOException {
        List<File> files = new ArrayList<>();
        IndexEntry workspace;
        synchronized (gate) {
            pruneOldBundlesNoLock();
            workspace = checkHandoffNoLock(request, files);
        }
        // Don't hold the workspace lock across large reads, compression or verification.
        return packageFeed(workspace, request.items, files, chinese, request);
    }

    private FeedPayload packageFeed(IndexEntry e, List<ArtifactItem> selected, List<File> files,
                                    boolean chinese, SharedHandoff manual) throws IOException {
        String batch = manual != null ? manual.stageId : generateId("wf");
        ensureDir(bundlesDir);
        File stage = new File(bundlesDir, batch);
        if (!stage.mkdir()) throw new IOException("Cannot create a new handoff batch");
        boolean complete = false;
        try {
            // Pin entry names and contents before writing anything to the bundle.
            Set<String> usedNames = new HashSet<>();
            List<ArtifactItem> entries = new ArrayList<>();
            Map<String, byte[]> digests = new HashMap<>();
            for (int i = 0; i < selected.size(); i++) {
                ArtifactItem item = selected.get(i);
                String name = deduplicateEntryName(sanitizeDisplayFileName(item.fileName, "artifact.bin"), usedNames);
                entries.add(item.withStoredName(name));
                if (manual != null) {
                    byte[] hash = manual.digestFor(item.id);
                    if (hash == null) throw new FeedPreparationException(FeedFailureReason.SELECTION_CHANGED,
                            selected.size(), 0, Collections.singletonList(item.fileName));
                    digests.put(item.id, hash);
                }
            }
            FeedPayload result;
            if (selected.size() == 1) {
                ArtifactItem item = selected.get(0);
                File staged = new File(stage, entries.get(0).storedName);
                try {
                    copyFile(files.get(0), staged);
                    if (manual != null) {
                        try (InputStream in = new FileInputStream(staged)) {
                            verifyEntry(in, item, digests.get(item.id));
                        }
                    }
                } catch (IOException ex) {
                    if (manual == null) throw ex;
                    throw unavailable(1, item, ex);
                }
                result = new FeedPayload(staged, staged.getName(), false, 1,
                        buildSingleFilePrompt(e.name, item, chinese), Collections.singletonList(item));
            } else {
                String zipName = sanitizeSlug(e.name, "shared_space") + "_bundle_" + utcTimestamp()
                        + "_" + batch.substring(0, 8) + ".zip";
                File zipFile = new File(stage, zipName);
                String manifest = serializeManifest(new WorkspaceManifest(CURRENT_SCHEMA_VERSION, e.id, e.name,
                        e.boundAccountIds, e.boundAccountNames, e.createdAtMs, System.currentTimeMillis(), entries));
                String readme = buildHandoffReadme(e, entries);
                try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile))) {
                    for (int i = 0; i < entries.size(); i++) {
                        zos.putNextEntry(new ZipEntry("files/" + entries.get(i).storedName));
                        try (InputStream in = new FileInputStream(files.get(i))) {
                            copyBounded(in, zos, manual != null ? selected.get(i).sizeBytes : MAX_SINGLE_FILE_BYTES);
                        } catch (IOException ex) {
                            if (manual == null) throw ex;
                            throw unavailable(selected.size(), selected.get(i), ex);
                        }
                        zos.closeEntry();
                    }
                    addTextToZip(zos, "manifest.json", manifest);
                    addTextToZip(zos, "README_HANDOFF.txt", readme);
                }
                if (manual != null) verifyFeedBundle(zipFile, entries, digests, manifest, readme);
                result = new FeedPayload(zipFile, zipName, true, entries.size(),
                        buildMultiFilePrompt(e.name, zipName, entries, chinese), entries);
            }
            if (manual != null) {
                // A source may have been changed or removed after its ZIP entry was written.
                for (int i = 0; i < files.size(); i++) {
                    ArtifactItem item = selected.get(i);
                    try (InputStream in = new FileInputStream(files.get(i))) {
                        verifyEntry(in, item, digests.get(item.id));
                    } catch (IOException ex) {
                        throw unavailable(selected.size(), item, ex);
                    }
                }
                synchronized (gate) {
                    checkHandoffNoLock(manual, new ArrayList<>());
                }
            }
            complete = true;
            return result;
        } finally {
            if (!complete) deleteRecursive(stage);
        }
    }

    void discardHandoff(SharedHandoff request) {
        deleteRecursive(new File(bundlesDir, request.stageId));
    }

    private static String buildHandoffReadme(IndexEntry e, List<ArtifactItem> items) {
        StringBuilder handoff = new StringBuilder();
        handoff.append("Workspace: ").append(e.name).append(" (").append(e.id).append(")\n");
        handoff.append("BoundAccounts: ").append(joinStrings(e.boundAccountNames, ", ")).append('\n');
        handoff.append("ExportedAtUtc: ").append(isoUtcNow()).append('\n');
        handoff.append("ItemCount: ").append(items.size()).append("\n\nFiles:\n");
        for (ArtifactItem item : items) {
            String from = item.sourceAccountName.isEmpty() ? "-" : item.sourceAccountName;
            handoff.append("- files/").append(item.storedName)
                    .append("  [").append(item.kind)
                    .append(", ").append(formatByteSize(item.sizeBytes))
                    .append(", from=").append(from).append("]\n");
            if (!item.summary.isEmpty()) handoff.append("  Summary: ").append(item.summary).append('\n');
        }
        return handoff.toString();
    }

    private static byte[] digest(InputStream in, long expectedBytes) throws IOException {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        byte[] buffer = new byte[65536];
        long count = 0L;
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            count += n;
            if (count > expectedBytes) throw new IOException("Handoff file grew during preparation");
            sha.update(buffer, 0, n);
        }
        if (count != expectedBytes || count == 0) throw new IOException("Incomplete handoff file");
        return sha.digest();
    }

    private static void verifyEntry(InputStream in, ArtifactItem item, byte[] expected) throws IOException {
        if (!MessageDigest.isEqual(expected, digest(in, item.sizeBytes))) {
            throw new IOException("Handoff content mismatch: " + item.fileName);
        }
    }

    private static void verifyMetadata(ZipFile zip, String name, String expected) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        byte[] bytes = expected.getBytes(StandardCharsets.UTF_8);
        if (entry == null || entry.getSize() != bytes.length) throw new IOException("Incomplete " + name);
        try (InputStream in = zip.getInputStream(entry)) {
            ByteArrayOutputStream actual = new ByteArrayOutputStream();
            copyBounded(in, actual, bytes.length);
            if (!java.util.Arrays.equals(bytes, actual.toByteArray())) throw new IOException("Invalid " + name);
        }
    }

    static void verifyFeedBundle(File archive, List<ArtifactItem> expected, Map<String, byte[]> digests,
                                 String manifest, String readme) throws IOException {
        try (ZipFile zip = new ZipFile(archive)) {
            if (zip.size() != expected.size() + 2) throw new IOException("Incomplete handoff bundle");
            verifyMetadata(zip, "manifest.json", manifest);
            verifyMetadata(zip, "README_HANDOFF.txt", readme);
            for (ArtifactItem item : expected) {
                ZipEntry entry = zip.getEntry("files/" + item.storedName);
                if (entry == null || entry.isDirectory() || entry.getSize() != item.sizeBytes) {
                    throw unavailable(expected.size(), item, new IOException("Incomplete handoff entry"));
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    verifyEntry(in, item, digests.get(item.id));
                } catch (IOException ex) {
                    throw unavailable(expected.size(), item, ex);
                }
            }
        }
    }

    public void exportWorkspaceArchive(String workspaceId, File destinationZip) throws IOException {
        if (destinationZip == null) throw new IllegalArgumentException("destinationZip == null");
        File parent = destinationZip.getAbsoluteFile().getParentFile();
        if (parent != null) ensureDir(parent);
        File tmp = new File(destinationZip.getAbsolutePath() + ".tmp." + randomHex(4));
        try (OutputStream out = new FileOutputStream(tmp)) {
            exportWorkspaceArchive(workspaceId, out);
        } catch (IOException ex) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw ex;
        }
        atomicRename(tmp, destinationZip);
    }

    public void exportWorkspaceArchive(String workspaceId, OutputStream out) throws IOException {
        if (out == null) throw new IllegalArgumentException("out == null");
        synchronized (gate) {
            WorkspaceIndex index = loadIndexNoLock();
            IndexEntry e = requireEntryNoLock(index, workspaceId);
            WorkspaceManifest m = loadManifestNoLock(e);

            List<ArtifactItem> exportedItems = new ArrayList<>();
            try (ZipOutputStream zos = new ZipOutputStream(out)) {
                for (ArtifactItem item : m.items) {
                    if (!isSafeSingleSegment(item.storedName)) continue;
                    File src = new File(workspaceFilesDir(e.id), item.storedName);
                    if (!src.isFile()) continue;
                    addFileToZip(zos, "files/" + item.storedName, src);
                    exportedItems.add(item.withSizeBytes(src.length()));
                }
                WorkspaceManifest exported = new WorkspaceManifest(
                        CURRENT_SCHEMA_VERSION, e.id, e.name, e.boundAccountIds, e.boundAccountNames,
                        e.createdAtMs, m.updatedAtMs, exportedItems);
                addTextToZip(zos, "manifest.json", serializeManifest(exported));
                File wfFile = new File(workspaceDir(e.id), "workflow.json");
                if (wfFile.isFile()) {
                    addFileToZip(zos, "workflow.json", wfFile);
                }
            }
        }
    }

    public WorkspaceInfo importWorkspaceArchive(InputStream zipInputStream,
                                                Collection<Long> boundAccountIds,
                                                Map<Long, String> accountNames,
                                                String overrideName) throws IOException {
        if (zipInputStream == null) throw new IllegalArgumentException("zipInputStream == null");
        // 先校验绑定账号合法再落临时文件
        normalizeBoundAccounts(boundAccountIds, accountNames);
        ensureDir(bundlesDir);
        File tempZip = new File(bundlesDir, "import_" + System.currentTimeMillis() + "_" + randomHex(4) + ".zip");
        try {
            try (OutputStream out = new FileOutputStream(tempZip)) {
                copyBounded(zipInputStream, out, MAX_TOTAL_ARCHIVE_BYTES);
            }
            return importWorkspaceArchive(tempZip, boundAccountIds, accountNames, overrideName);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tempZip.delete();
        }
    }

    public WorkspaceInfo importWorkspaceArchive(File sourceZip,
                                                Collection<Long> boundAccountIds,
                                                Map<Long, String> accountNames,
                                                String overrideName) throws IOException {
        if (sourceZip == null || !sourceZip.isFile()) {
            throw new IOException("Archive file does not exist");
        }
        BoundAccounts bound = normalizeBoundAccounts(boundAccountIds, accountNames);
        synchronized (gate) {
            String newId = generateId("ws");
            File targetDir = workspaceDir(newId);
            File targetFilesDir = workspaceFilesDir(newId);
            ensureDir(targetFilesDir);

            try (ZipFile zip = new ZipFile(sourceZip)) {
                InspectedArchive archive = inspectArchive(zip);
                WorkspaceManifest imported = archive.manifest;
                ZipEntry workflowEntry = archive.workflowEntry;
                long now = System.currentTimeMillis();
                String wsName = sanitizeWorkspaceName(
                        (overrideName != null && !overrideName.trim().isEmpty())
                                ? overrideName
                                : imported.workspaceName);

                List<ArtifactItem> rebuilt = new ArrayList<>();
                Map<String, String> itemIdMap = new HashMap<>();
                long totalCopied = 0L;
                for (ArtifactItem item : archive.items) {
                    ZipEntry fileEntry = archive.files.get(item.storedName);
                    String newItemId = generateId("it");
                    if (item.id != null && !item.id.isEmpty()) itemIdMap.put(item.id, newItemId);
                    String cleanDisplay = sanitizeDisplayFileName(item.fileName, item.storedName);
                    String newStored = buildSafeStoredName(newItemId, cleanDisplay);
                    File dest = new File(targetFilesDir, newStored);

                    long written;
                    try (InputStream fis = zip.getInputStream(fileEntry);
                         OutputStream fos = new FileOutputStream(dest)) {
                        written = copyBounded(fis, fos, MAX_SINGLE_FILE_BYTES);
                    }
                    totalCopied += written;
                    if (totalCopied > MAX_TOTAL_ARCHIVE_BYTES) {
                        throw new IOException("Extracted archive size exceeds safety limit");
                    }

                    String mime = (item.mimeType == null || item.mimeType.trim().isEmpty())
                            ? guessMimeType(cleanDisplay) : item.mimeType.trim();
                    String kind = (item.kind == null || item.kind.trim().isEmpty())
                            ? classifyKind(cleanDisplay, mime) : item.kind.trim();
                    rebuilt.add(new ArtifactItem(
                            newItemId,
                            cleanDisplay,
                            newStored,
                            mime,
                            kind,
                            written,
                            Math.max(0L, item.sourceAccountId),
                            item.sourceAccountName == null ? "" : item.sourceAccountName.trim(),
                            summarizeText(item.summary == null ? "" : item.summary, 100),
                            item.createdAtMs > 0 ? item.createdAtMs : now));
                }

                WorkspaceManifest finalManifest = new WorkspaceManifest(
                        CURRENT_SCHEMA_VERSION,
                        newId,
                        wsName,
                        bound.ids,
                        bound.names,
                        imported.createdAtMs > 0 ? imported.createdAtMs : now,
                        now,
                        rebuilt);
                saveManifestNoLock(newId, finalManifest);
                if (workflowEntry != null) {
                    ByteArrayOutputStream wfBytes = new ByteArrayOutputStream();
                    try (InputStream wfis = zip.getInputStream(workflowEntry)) {
                        copyBounded(wfis, wfBytes, 8L * 1024L * 1024L);
                    }
                    String rewrittenWf = WorkflowEngine.rewriteImportedWorkflowJson(
                            new String(wfBytes.toByteArray(), StandardCharsets.UTF_8), newId, bound.ids, itemIdMap);
                    if (rewrittenWf != null && !rewrittenWf.isEmpty()) {
                        atomicWriteBytes(new File(targetDir, "workflow.json"), rewrittenWf.getBytes(StandardCharsets.UTF_8));
                    }
                }

                WorkspaceIndex index = loadIndexNoLock();
                IndexEntry e = new IndexEntry();
                e.id = newId;
                e.sourceWorkspaceId = imported.workspaceId.trim();
                e.name = wsName;
                e.boundAccountIds = new ArrayList<>(bound.ids);
                e.boundAccountNames = new ArrayList<>(bound.names);
                e.createdAtMs = finalManifest.createdAtMs;
                e.updatedAtMs = now;
                index.workspaces.add(e);
                index.activeWorkspaceId = newId;
                saveIndexNoLock(index);
                return buildInfoNoLock(e);
            } catch (IOException | RuntimeException ex) {
                deleteRecursive(targetDir);
                if (ex instanceof IOException) throw (IOException) ex;
                throw new IOException(ex.getMessage(), ex);
            }
        }
    }

    private static final class InspectedArchive {
        final WorkspaceManifest manifest;
        final ZipEntry workflowEntry;
        final Map<String, ZipEntry> files;
        final List<ArtifactItem> items;
        final List<String> ignoredSensitiveEntries;

        InspectedArchive(WorkspaceManifest manifest, ZipEntry workflowEntry, Map<String, ZipEntry> files,
                         List<ArtifactItem> items, Set<String> ignored) {
            this.manifest = manifest;
            this.workflowEntry = workflowEntry;
            this.files = files;
            this.items = items;
            this.ignoredSensitiveEntries = new ArrayList<>(ignored);
        }
    }

    // Preview and direct import must agree on which entries can be extracted.
    private static InspectedArchive inspectArchive(ZipFile zip) throws IOException {
        int entryCount = zip.size();
        if (entryCount == 0 || entryCount > MAX_ARCHIVE_ENTRIES) {
            throw new IOException("Invalid archive entry count (max " + MAX_ARCHIVE_ENTRIES + ")");
        }

        ZipEntry manifestEntry = null;
        ZipEntry workflowEntry = null;
        Map<String, ZipEntry> fileEntries = new HashMap<>();
        Set<String> ignored = new LinkedHashSet<>();
        long declaredTotal = 0L;

        java.util.Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry ze = en.nextElement();
            String normalized = normalizeSafeZipEntryName(ze.getName());
            if (normalized.isEmpty()) continue;
            long declaredSize = ze.getSize();
            if (declaredSize > MAX_SINGLE_FILE_BYTES) {
                throw new IOException("Archive contains oversized file");
            }
            if (declaredSize > 0) {
                declaredTotal += declaredSize;
                if (declaredTotal > MAX_TOTAL_ARCHIVE_BYTES) {
                    throw new IOException("Archive total size exceeds safety limit");
                }
            }
            if (isSensitiveCredentialEntry(normalized)) {
                ignored.add(normalized);
                continue;
            }
            if ("manifest.json".equals(normalized)) {
                manifestEntry = ze;
            } else if ("workflow.json".equals(normalized)) {
                workflowEntry = ze;
            } else if (normalized.startsWith("files/")) {
                String seg = normalized.substring("files/".length());
                if (!isSafeSingleSegment(seg)) {
                    throw new IOException("Unsafe file entry: " + ze.getName());
                }
                fileEntries.put(seg, ze);
            }
        }

        if (manifestEntry == null) {
            throw new IOException("Archive missing manifest.json");
        }

        ByteArrayOutputStream manifestBytes = new ByteArrayOutputStream();
        try (InputStream mis = zip.getInputStream(manifestEntry)) {
            copyBounded(mis, manifestBytes, 8L * 1024L * 1024L);
        }
        WorkspaceManifest imported = parseManifestJson(new String(manifestBytes.toByteArray(), StandardCharsets.UTF_8));
        if (imported.schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw new IOException("Unsupported manifest schemaVersion: " + imported.schemaVersion);
        }

        List<ArtifactItem> items = new ArrayList<>();
        for (ArtifactItem item : imported.items) {
            if (item == null || item.storedName == null || item.storedName.isEmpty()) continue;
            if (!isSafeSingleSegment(item.storedName)) {
                throw new IOException("Unsafe storedName in manifest: " + item.storedName);
            }
            if (isSensitiveCredentialEntry(item.storedName) || isSensitiveCredentialEntry(item.fileName)) {
                ignored.add("files/" + item.storedName);
                continue;
            }
            if (!fileEntries.containsKey(item.storedName)) {
                throw new IOException("Missing archived file: " + item.storedName);
            }
            items.add(item);
        }
        return new InspectedArchive(imported, workflowEntry, fileEntries, items, ignored);
    }

    private static final Pattern CREDENTIAL_NAME = Pattern.compile(
            "cookie|credential|musecred|login data|local state|passwd|password|keystore|private_key|secret|proxy"
                    + "|auth_token|access_token|refresh_token|session_token|id_token|tokens?([^a-z]|$)"
                    + "|(^|[^a-z])(oauth2?|auth|authorization|authentication)([^a-z]|$)");

    private static boolean isSensitiveCredentialEntry(String entryName) {
        if (entryName == null) return false;
        String path = entryName.trim().replace('\\', '/').toLowerCase(Locale.ROOT);
        String name = path.substring(path.lastIndexOf('/') + 1);
        return isOneOf(extensionOf(name), ".musecred", ".key", ".pem", ".pfx", ".p12", ".kdbx", ".env")
                || isOneOf(name, "web data", "accounts.json", ".env")
                || CREDENTIAL_NAME.matcher(path).find();
    }

    public enum ConflictPolicy {
        CREATE_NEW,
        SKIP
    }

    public static final class ArchiveImportPreview {
        public final String workspaceName;
        public final String sourceWorkspaceId;
        public final List<String> sourceAccountNames;
        public final int itemCount;
        public final long totalBytes;
        public final boolean hasWorkflow;
        public final boolean nameConflict;
        public final boolean duplicateSourceConflict;
        public final String suggestedNewName;
        public final List<String> fileNames;
        public final List<String> ignoredSensitiveEntries;

        public ArchiveImportPreview(String workspaceName, String sourceWorkspaceId,
                                    List<String> sourceAccountNames, int itemCount, long totalBytes,
                                    boolean hasWorkflow, boolean nameConflict, boolean duplicateSourceConflict,
                                    String suggestedNewName, List<String> fileNames,
                                    List<String> ignoredSensitiveEntries) {
            this.workspaceName = workspaceName == null ? "" : workspaceName;
            this.sourceWorkspaceId = sourceWorkspaceId == null ? "" : sourceWorkspaceId;
            this.sourceAccountNames = Collections.unmodifiableList(new ArrayList<>(sourceAccountNames));
            this.itemCount = itemCount;
            this.totalBytes = totalBytes;
            this.hasWorkflow = hasWorkflow;
            this.nameConflict = nameConflict;
            this.duplicateSourceConflict = duplicateSourceConflict;
            this.suggestedNewName = suggestedNewName == null ? "" : suggestedNewName;
            this.fileNames = Collections.unmodifiableList(new ArrayList<>(fileNames));
            this.ignoredSensitiveEntries = Collections.unmodifiableList(new ArrayList<>(ignoredSensitiveEntries));
        }

        public boolean hasConflict() {
            return nameConflict || duplicateSourceConflict;
        }
    }

    public ArchiveImportPreview previewWorkspaceArchive(InputStream zipInputStream) throws IOException {
        if (zipInputStream == null) throw new IllegalArgumentException("zipInputStream == null");
        ensureDir(bundlesDir);
        File tempZip = new File(bundlesDir, "preview_" + System.currentTimeMillis() + "_" + randomHex(4) + ".zip");
        try {
            try (OutputStream out = new FileOutputStream(tempZip)) {
                copyBounded(zipInputStream, out, MAX_TOTAL_ARCHIVE_BYTES);
            }
            return previewWorkspaceArchive(tempZip);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tempZip.delete();
        }
    }

    /**
     * 离线项目迁移导入前预览：校验归档安全与结构、检测同名/重复来源冲突、列出源账号名称以便映射，
     * 绝不读取或导入任何登录态/Cookie/代理凭据文件。
     */
    public ArchiveImportPreview previewWorkspaceArchive(File sourceZip) throws IOException {
        if (sourceZip == null || !sourceZip.isFile()) {
            throw new IOException("Archive file does not exist");
        }
        synchronized (gate) {
            try (ZipFile zip = new ZipFile(sourceZip)) {
                InspectedArchive archive = inspectArchive(zip);
                WorkspaceManifest imported = archive.manifest;
                List<String> fileNames = new ArrayList<>();
                long totalBytes = 0L;
                for (ArtifactItem item : archive.items) {
                    ZipEntry fe = archive.files.get(item.storedName);
                    fileNames.add(sanitizeDisplayFileName(item.fileName, item.storedName));
                    totalBytes += Math.max(0L, fe.getSize() >= 0L ? fe.getSize() : item.sizeBytes);
                }

                String cleanName = sanitizeWorkspaceName(imported.workspaceName);
                String sourceId = imported.workspaceId.trim();
                WorkspaceIndex index = loadIndexNoLock();
                boolean nameConflict = false;
                boolean dupSource = false;
                Set<String> existingNamesLower = new HashSet<>();
                for (IndexEntry e : index.workspaces) {
                    if (e.name != null) existingNamesLower.add(e.name.trim().toLowerCase(Locale.ROOT));
                    if (e.name != null && e.name.trim().equalsIgnoreCase(cleanName)) {
                        nameConflict = true;
                    }
                    if (!sourceId.isEmpty() && (sourceId.equals(e.id) || sourceId.equals(e.sourceWorkspaceId))) {
                        dupSource = true;
                    }
                }
                String suggested = cleanName;
                for (int n = 2; existingNamesLower.contains(suggested.toLowerCase(Locale.ROOT)); n++) {
                    String suffix = " (" + n + ")";
                    suggested = truncateWorkspaceName(cleanName, 40 - suffix.length()) + suffix;
                }

                return new ArchiveImportPreview(
                        cleanName,
                        sourceId,
                        imported.boundAccountNames,
                        fileNames.size(),
                        totalBytes,
                        archive.workflowEntry != null,
                        nameConflict,
                        dupSource,
                        suggested,
                        fileNames,
                        archive.ignoredSensitiveEntries);
            }
        }
    }

    /**
     * 带冲突策略与显式本机账号映射的离线导入：
     * - 存在同名/重复冲突且 policy == SKIP 时返回 null，绝不静默覆盖；
     * - 仅绑定用户本次显式选择的本机账号 ID，绝不按源设备数字 ID 静默覆盖。
     */
    public WorkspaceInfo importWorkspaceArchiveWithPlan(File sourceZip,
                                                        Collection<Long> boundAccountIds,
                                                        Map<Long, String> accountNames,
                                                        ConflictPolicy policy,
                                                        String overrideName) throws IOException {
        ArchiveImportPreview preview = previewWorkspaceArchive(sourceZip);
        ConflictPolicy effective = policy == null ? ConflictPolicy.CREATE_NEW : policy;
        if (preview.hasConflict() && effective == ConflictPolicy.SKIP) {
            return null;
        }
        String targetName = (overrideName != null && !overrideName.trim().isEmpty())
                ? overrideName.trim()
                : (preview.hasConflict() ? preview.suggestedNewName : preview.workspaceName);
        return importWorkspaceArchive(sourceZip, boundAccountIds, accountNames, targetName);
    }

    // ===== 静态工具方法（与 Windows 端规则完全对齐） =====

    private static BoundAccounts normalizeBoundAccounts(Collection<Long> accountIds, Map<Long, String> accountNames) {
        if (accountIds == null || accountIds.isEmpty()) {
            throw new IllegalArgumentException("At least 1 participating account must be selected");
        }
        Set<Long> unique = new HashSet<>();
        for (Long id : accountIds) {
            if (id != null && id > 0L) unique.add(id);
        }
        if (unique.isEmpty()) {
            throw new IllegalArgumentException("At least 1 valid participating account must be selected");
        }
        List<Long> sorted = new ArrayList<>(unique);
        Collections.sort(sorted);
        List<String> names = new ArrayList<>(sorted.size());
        for (Long id : sorted) {
            String n = accountNames != null ? accountNames.get(id) : null;
            names.add((n != null && !n.trim().isEmpty()) ? n.trim() : ("Muse " + id));
        }
        return new BoundAccounts(sorted, names);
    }

    public static boolean looksLikeJson(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        if (t.length() < 2) return false;
        try {
            if (t.startsWith("{") && t.endsWith("}")) {
                new JSONObject(t);
                return true;
            }
            if (t.startsWith("[") && t.endsWith("]")) {
                new JSONArray(t);
                return true;
            }
        } catch (JSONException ignored) {
        }
        return false;
    }

    public static String sanitizeWorkspaceName(String raw) {
        String c = collapseWhitespace(raw == null ? "" : raw);
        if (c.isEmpty()) return DEFAULT_WORKSPACE_NAME_ZH;
        return truncateWorkspaceName(c, 40);
    }

    private static String truncateWorkspaceName(String name, int limit) {
        if (name.length() <= limit) return name;
        if (Character.isHighSurrogate(name.charAt(limit - 1))) limit--;
        return name.substring(0, limit).trim();
    }

    public static String sanitizeDisplayFileName(String raw, String fallback) {
        String name = raw == null ? "" : raw.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) name = name.substring(slash + 1);
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch < 32 || ch == 127 || ch == '/' || ch == '\\' || ch == ':' || ch == '*'
                    || ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|') {
                sb.append('_');
            } else {
                sb.append(ch);
            }
        }
        String res = trimChar(sb.toString().trim(), '.');
        if (res.isEmpty() || ".".equals(res) || "..".equals(res)) return fallback;
        if (res.length() > 96) {
            String ext = extensionOf(res);
            if (ext.length() > 16) ext = "";
            String stem = res.substring(0, Math.max(1, 96 - ext.length()));
            res = stem + ext;
        }
        return res;
    }

    public static String buildSafeStoredName(String itemId, String displayFileName) {
        String ext = extensionOf(displayFileName);
        if (ext.length() > 16 || !isValidExt(ext)) ext = "";
        String stem = stemOf(displayFileName);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < stem.length(); i++) {
            char ch = stem.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9') || ch == '-' || ch == '_') {
                sb.append(ch);
            } else if (ch == ' ' || ch == '.') {
                sb.append('_');
            }
        }
        String safeStem = trimChar(sb.toString(), '_');
        if (safeStem.length() > 48) safeStem = safeStem.substring(0, 48);
        if (safeStem.isEmpty()) safeStem = "file";
        return itemId + "_" + safeStem + ext.toLowerCase(Locale.ROOT);
    }

    public static boolean isSafeSingleSegment(String segment) {
        if (segment == null || segment.trim().isEmpty()) return false;
        if (".".equals(segment) || "..".equals(segment)) return false;
        if (segment.contains("/") || segment.contains("\\") || segment.contains("..")) return false;
        if (segment.length() > 140) return false;
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (c < 32 || c == 127) return false;
        }
        return true;
    }

    public static String classifyKind(String fileName, String mimeType) {
        String ext = extensionOf(fileName).toLowerCase(Locale.ROOT);
        String mime = mimeType == null ? "" : mimeType.toLowerCase(Locale.ROOT);
        if (mime.startsWith("image/") || isOneOf(ext, ".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".svg", ".heic", ".avif")) {
            return "image";
        }
        if (mime.startsWith("video/") || isOneOf(ext, ".mp4", ".mov", ".webm", ".mkv", ".avi", ".m4v")) {
            return "video";
        }
        if (mime.startsWith("audio/") || isOneOf(ext, ".mp3", ".wav", ".m4a", ".ogg", ".flac", ".aac")) {
            return "audio";
        }
        if (".json".equals(ext) || "application/json".equals(mime)) return "json";
        if (isOneOf(ext, ".md", ".txt", ".log")) return "note";
        if (isOneOf(ext, ".cs", ".java", ".kt", ".py", ".js", ".ts", ".tsx", ".jsx", ".go", ".rs",
                ".cpp", ".c", ".h", ".html", ".css", ".xml", ".yaml", ".yml", ".sql", ".sh", ".ps1")) {
            return "code";
        }
        if (isOneOf(ext, ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".csv")) {
            return "document";
        }
        if (isOneOf(ext, ".zip", ".tar", ".gz", ".7z", ".rar")) return "archive";
        return "file";
    }

    public static String guessMimeType(String fileName) {
        String ext = extensionOf(fileName).toLowerCase(Locale.ROOT);
        switch (ext) {
            case ".png": return "image/png";
            case ".jpg":
            case ".jpeg": return "image/jpeg";
            case ".webp": return "image/webp";
            case ".gif": return "image/gif";
            case ".svg": return "image/svg+xml";
            case ".bmp": return "image/bmp";
            case ".mp4":
            case ".m4v": return "video/mp4";
            case ".webm": return "video/webm";
            case ".mov": return "video/quicktime";
            case ".mp3": return "audio/mpeg";
            case ".wav": return "audio/wav";
            case ".json": return "application/json";
            case ".md": return "text/markdown";
            case ".txt":
            case ".log": return "text/plain";
            case ".csv": return "text/csv";
            case ".pdf": return "application/pdf";
            case ".zip": return "application/zip";
            case ".html":
            case ".htm": return "text/html";
            case ".xml": return "application/xml";
            default: return "application/octet-stream";
        }
    }

    public static String formatByteSize(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public static String summarizeText(String raw, int maxChars) {
        String c = collapseWhitespace(raw == null ? "" : raw);
        if (c.length() <= maxChars) return c;
        return c.substring(0, Math.max(1, maxChars - 1)) + "…";
    }

    // ===== 内部实现 =====

    private static boolean isAccountBoundNoLock(IndexEntry e, long accountId) {
        if (accountId <= 0L || e.boundAccountIds == null) return false;
        for (Long id : e.boundAccountIds) {
            if (id != null && id == accountId) return true;
        }
        return false;
    }

    private static void ensureAccountBoundNoLock(IndexEntry e, long accountId) {
        if (!isAccountBoundNoLock(e, accountId)) {
            throw new SecurityException("Account #" + accountId + " is not bound to workspace " + e.name);
        }
    }

    private File workspaceDir(String id) {
        return new File(workspacesDir, id);
    }

    private File workspaceFilesDir(String id) {
        return new File(workspaceDir(id), "files");
    }

    private File manifestFile(String id) {
        return new File(workspaceDir(id), "manifest.json");
    }

    private void ensureWorkspaceFilesNoLock(IndexEntry e) throws IOException {
        ensureDir(workspaceFilesDir(e.id));
        File mf = manifestFile(e.id);
        if (!mf.isFile()) {
            WorkspaceManifest m = new WorkspaceManifest(
                    CURRENT_SCHEMA_VERSION, e.id, e.name, e.boundAccountIds, e.boundAccountNames,
                    e.createdAtMs, e.updatedAtMs, new ArrayList<>());
            saveManifestNoLock(e.id, m);
        }
    }

    private WorkspaceIndex loadIndexNoLock() {
        WorkspaceIndex idx = new WorkspaceIndex();
        if (!indexFile.isFile()) return idx;
        try {
            String raw = readUtf8(indexFile);
            JSONObject obj = new JSONObject(raw);
            idx.schemaVersion = obj.optInt("schemaVersion", CURRENT_SCHEMA_VERSION);
            idx.activeWorkspaceId = obj.optString("activeWorkspaceId", "");
            JSONArray arr = obj.optJSONArray("workspaces");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject w = arr.optJSONObject(i);
                    if (w == null) continue;
                    String id = w.optString("id", "").trim();
                    if (!isSafeSingleSegment(id)) continue;
                    IndexEntry e = new IndexEntry();
                    e.id = id;
                    e.sourceWorkspaceId = w.optString("sourceWorkspaceId", "").trim();
                    e.name = sanitizeWorkspaceName(w.optString("name", DEFAULT_WORKSPACE_NAME_ZH));
                    e.boundAccountIds = readLongArray(w.optJSONArray("boundAccountIds"));
                    e.boundAccountNames = readStringArray(w.optJSONArray("boundAccountNames"));
                    e.createdAtMs = w.optLong("createdAtMs", System.currentTimeMillis());
                    e.updatedAtMs = w.optLong("updatedAtMs", e.createdAtMs);
                    idx.workspaces.add(e);
                }
            }
        } catch (Exception ignored) {
        }
        return idx;
    }

    private void saveIndexNoLock(WorkspaceIndex idx) throws IOException {
        try {
            JSONObject root = new JSONObject();
            root.put("schemaVersion", CURRENT_SCHEMA_VERSION);
            root.put("activeWorkspaceId", idx.activeWorkspaceId == null ? "" : idx.activeWorkspaceId);
            JSONArray arr = new JSONArray();
            for (IndexEntry e : idx.workspaces) {
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("sourceWorkspaceId", e.sourceWorkspaceId);
                o.put("name", e.name);
                o.put("boundAccountIds", toLongJsonArray(e.boundAccountIds));
                o.put("boundAccountNames", toStringJsonArray(e.boundAccountNames));
                o.put("createdAtMs", e.createdAtMs);
                o.put("updatedAtMs", e.updatedAtMs);
                arr.put(o);
            }
            root.put("workspaces", arr);
            atomicWriteBytes(indexFile, root.toString(2).getBytes(StandardCharsets.UTF_8));
        } catch (JSONException ex) {
            throw new IOException("Failed to serialize workspace index", ex);
        }
    }

    private static IndexEntry findEntryOrNull(WorkspaceIndex idx, String id) {
        if (id == null || id.isEmpty()) return null;
        for (IndexEntry e : idx.workspaces) {
            if (id.equals(e.id)) return e;
        }
        return null;
    }

    private static IndexEntry requireEntryNoLock(WorkspaceIndex idx, String id) throws IOException {
        IndexEntry e = findEntryOrNull(idx, id);
        if (e == null) throw new IOException("Workspace not found: " + id);
        return e;
    }

    private WorkspaceManifest loadManifestNoLock(IndexEntry e) throws IOException {
        ensureWorkspaceFilesNoLock(e);
        File mf = manifestFile(e.id);
        try {
            WorkspaceManifest parsed = parseManifestJson(readUtf8(mf));
            String name = (parsed.workspaceName == null || parsed.workspaceName.trim().isEmpty())
                    ? e.name : parsed.workspaceName;
            return new WorkspaceManifest(
                    CURRENT_SCHEMA_VERSION, e.id, name, e.boundAccountIds, e.boundAccountNames,
                    parsed.createdAtMs, parsed.updatedAtMs, parsed.items);
        } catch (Exception ignored) {
            return new WorkspaceManifest(
                    CURRENT_SCHEMA_VERSION, e.id, e.name, e.boundAccountIds, e.boundAccountNames,
                    e.createdAtMs, e.updatedAtMs, new ArrayList<>());
        }
    }

    private void saveManifestNoLock(String workspaceId, WorkspaceManifest manifest) throws IOException {
        ensureDir(workspaceDir(workspaceId));
        atomicWriteBytes(manifestFile(workspaceId), serializeManifest(manifest).getBytes(StandardCharsets.UTF_8));
    }

    private static String serializeManifest(WorkspaceManifest m) throws IOException {
        try {
            JSONObject root = new JSONObject();
            root.put("schemaVersion", CURRENT_SCHEMA_VERSION);
            root.put("workspaceId", m.workspaceId);
            root.put("workspaceName", m.workspaceName);
            root.put("boundAccountIds", toLongJsonArray(m.boundAccountIds));
            root.put("boundAccountNames", toStringJsonArray(m.boundAccountNames));
            root.put("createdAtMs", m.createdAtMs);
            root.put("updatedAtMs", m.updatedAtMs);
            JSONArray arr = new JSONArray();
            for (ArtifactItem item : m.items) {
                JSONObject o = new JSONObject();
                o.put("id", item.id);
                o.put("fileName", item.fileName);
                o.put("storedName", item.storedName);
                o.put("mimeType", item.mimeType);
                o.put("kind", item.kind);
                o.put("sizeBytes", item.sizeBytes);
                o.put("sourceAccountId", item.sourceAccountId);
                o.put("sourceAccountName", item.sourceAccountName);
                o.put("summary", item.summary);
                o.put("createdAtMs", item.createdAtMs);
                arr.put(o);
            }
            root.put("items", arr);
            return root.toString(2);
        } catch (JSONException ex) {
            throw new IOException("Failed to serialize manifest", ex);
        }
    }

    private List<HandoffRecord> loadHandoffRecordsNoLock() throws IOException {
        if (!handoffHistoryFile.exists()) return new ArrayList<>();
        try {
            JSONObject root = new JSONObject(readUtf8(handoffHistoryFile));
            if (root.optInt("schemaVersion", 0) != 1) throw new IOException("Unknown handoff history version");
            JSONArray array = root.getJSONArray("records");
            List<HandoffRecord> records = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            Set<String> duplicateIds = new HashSet<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                String id = object.optString("id", "");
                if (!ids.add(id)) duplicateIds.add(id);
                try {
                    HandoffRecord record = parseHandoffRecord(object);
                    if (isValidHandoffRecord(record)) records.add(record);
                } catch (JSONException | IllegalArgumentException ignored) {
                    // Discard the entire row; never recover a subset of the selected files.
                }
            }
            records.removeIf(record -> duplicateIds.contains(record.id));
            List<HandoffRecord> kept = pruneHandoffRecords(records, System.currentTimeMillis());
            if (kept.size() != array.length()) saveHandoffRecordsNoLock(kept);
            return kept;
        } catch (JSONException ex) {
            throw new IOException("Invalid handoff history", ex);
        }
    }

    private void saveHandoffRecordsNoLock(List<HandoffRecord> records) throws IOException {
        try {
            JSONObject root = new JSONObject();
            root.put("schemaVersion", 1);
            JSONArray array = new JSONArray();
            for (HandoffRecord record : records) {
                if (!isValidHandoffRecord(record)) throw new IOException("Invalid handoff record");
                JSONObject object = new JSONObject();
                object.put("id", record.id);
                object.put("workspaceId", record.workspaceId);
                object.put("workspaceName", record.workspaceName);
                object.put("sourceAccountId", record.sourceAccountId);
                object.put("sourceChatUrl", record.sourceChatUrl);
                object.put("sourceTaskKey", record.sourceTaskKey);
                object.put("sourceTaskTitle", record.sourceTaskTitle);
                object.put("targetAccountId", record.targetAccountId);
                object.put("targetAccountName", record.targetAccountName);
                object.put("targetChatUrl", record.targetChatUrl);
                object.put("targetTitle", record.targetTitle);
                object.put("state", record.state.name());
                object.put("parentId", record.parentId);
                object.put("returnSummary", record.returnSummary);
                object.put("createdAtMs", record.createdAtMs);
                object.put("updatedAtMs", record.updatedAtMs);
                JSONArray items = new JSONArray();
                for (ArtifactItem item : record.items) {
                    JSONObject ref = new JSONObject();
                    ref.put("id", item.id);
                    ref.put("fileName", item.fileName);
                    ref.put("storedName", item.storedName);
                    ref.put("mimeType", item.mimeType);
                    ref.put("kind", item.kind);
                    ref.put("sizeBytes", item.sizeBytes);
                    ref.put("sourceAccountId", item.sourceAccountId);
                    ref.put("sourceAccountName", item.sourceAccountName);
                    ref.put("createdAtMs", item.createdAtMs);
                    ref.put("sha256", record.digestFor(item.id));
                    items.put(ref);
                }
                object.put("items", items);
                array.put(object);
            }
            root.put("records", array);
            writeHandoffHistoryAtomically(root.toString().getBytes(StandardCharsets.UTF_8));
        } catch (JSONException ex) {
            throw new IOException("Failed to serialize handoff history", ex);
        }
    }

    private void writeHandoffHistoryAtomically(byte[] json) throws IOException {
        if (json.length > MAX_METADATA_BYTES) throw new IOException("Handoff history exceeds the storage limit");
        File temp = File.createTempFile("handoffs-", ".tmp", rootDir);
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(json);
                out.getFD().sync();
            }
            Files.move(temp.toPath(), handoffHistoryFile.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    private static HandoffRecord parseHandoffRecord(JSONObject object) throws JSONException {
        String id = object.optString("id", "");
        HandoffRecordState state = HandoffRecordState.valueOf(object.getString("state"));
        List<ArtifactItem> items = new ArrayList<>();
        Map<String, String> digests = new HashMap<>();
        JSONArray array = object.getJSONArray("items");
        if (array.length() > MAX_ARCHIVE_ENTRIES - 2) throw new JSONException("Too many handoff items");
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.getJSONObject(i);
            String itemId = item.getString("id");
            items.add(new ArtifactItem(itemId, item.getString("fileName"), item.getString("storedName"),
                    item.getString("mimeType"), item.getString("kind"), item.getLong("sizeBytes"),
                    item.getLong("sourceAccountId"), item.getString("sourceAccountName"), "", item.getLong("createdAtMs")));
            digests.put(itemId, item.getString("sha256"));
        }
        return new HandoffRecord(id, object.optString("workspaceId", ""),
                object.optString("workspaceName", ""), object.optLong("sourceAccountId", 0L),
                object.optString("sourceChatUrl", ""), object.optString("sourceTaskKey", ""),
                object.optString("sourceTaskTitle", ""), object.optLong("targetAccountId", 0L),
                object.optString("targetAccountName", ""), object.optString("targetChatUrl", ""),
                object.optString("targetTitle", ""), items, digests, state,
                object.optString("parentId", ""), object.optString("returnSummary", ""),
                object.optLong("createdAtMs", 0L), object.optLong("updatedAtMs", 0L));
    }

    static byte[] parseDigest(String hex) {
        if (hex == null || !hex.matches("[0-9a-f]{64}")) return null;
        byte[] out = new byte[32];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(HEX[(b >>> 4) & 0x0f]);
            out.append(HEX[b & 0x0f]);
        }
        return out.toString();
    }

    private static WorkspaceManifest parseManifestJson(String json) throws IOException {
        try {
            JSONObject obj = new JSONObject(json);
            int ver = obj.optInt("schemaVersion", 0);
            String wsId = obj.optString("workspaceId", "");
            String wsName = obj.optString("workspaceName", DEFAULT_WORKSPACE_NAME_ZH);
            List<Long> boundIds = readLongArray(obj.optJSONArray("boundAccountIds"));
            List<String> boundNames = readStringArray(obj.optJSONArray("boundAccountNames"));
            long created = obj.optLong("createdAtMs", System.currentTimeMillis());
            long updated = obj.optLong("updatedAtMs", created);
            List<ArtifactItem> items = new ArrayList<>();
            JSONArray arr = obj.optJSONArray("items");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("id", "").trim();
                    String fileName = o.optString("fileName", "");
                    String storedName = o.optString("storedName", "");
                    if (storedName.isEmpty()) continue;
                    items.add(new ArtifactItem(
                            id.isEmpty() ? generateId("it") : id,
                            fileName.isEmpty() ? storedName : fileName,
                            storedName,
                            o.optString("mimeType", ""),
                            o.optString("kind", ""),
                            o.optLong("sizeBytes", 0L),
                            o.optLong("sourceAccountId", 0L),
                            o.optString("sourceAccountName", ""),
                            o.optString("summary", ""),
                            o.optLong("createdAtMs", updated)));
                }
            }
            return new WorkspaceManifest(ver, wsId, wsName, boundIds, boundNames, created, updated, items);
        } catch (JSONException ex) {
            throw new IOException("Invalid manifest.json", ex);
        }
    }

    private static List<Long> readLongArray(JSONArray arr) {
        List<Long> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            long v = arr.optLong(i, -1L);
            if (v > 0L) out.add(v);
        }
        return out;
    }

    private static List<String> readStringArray(JSONArray arr) {
        List<String> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, "");
            out.add(s);
        }
        return out;
    }

    private static JSONArray toLongJsonArray(List<Long> list) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (Long v : list) {
                if (v != null && v > 0L) arr.put(v.longValue());
            }
        }
        return arr;
    }

    private static JSONArray toStringJsonArray(List<String> list) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (String s : list) arr.put(s == null ? "" : s);
        }
        return arr;
    }

    private static String joinStrings(List<String> list, String sep) {
        if (list == null || list.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private WorkspaceInfo buildInfoNoLock(IndexEntry e) throws IOException {
        WorkspaceManifest m = loadManifestNoLock(e);
        long total = 0L;
        for (ArtifactItem item : m.items) total += Math.max(0L, item.sizeBytes);
        return new WorkspaceInfo(e.id, e.name, e.boundAccountIds, e.boundAccountNames,
                e.createdAtMs, Math.max(e.updatedAtMs, m.updatedAtMs), m.items.size(), total);
    }

    private void pruneOldBundlesNoLock() {
        long cutoff = System.currentTimeMillis() - BUNDLE_RETENTION_MS;
        File[] list = bundlesDir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.lastModified() < cutoff) {
                deleteRecursive(f);
            }
        }
    }

    private static String buildSingleFilePrompt(String wsName, ArtifactItem item, boolean chinese) {
        String src = item.sourceAccountName == null ? "" : item.sourceAccountName.trim();
        if (chinese) {
            String fromPart = src.isEmpty() ? "" : "（来源：" + src + "）";
            return "[共享区接力 · " + wsName + "] 本机已备齐前置产物「" + item.fileName + "」" + fromPart + "。请在附件提交后检查该文件，再继续完成后续任务。";
        }
        String fromEn = src.isEmpty() ? "" : " (from " + src + ")";
        return "[Shared Space · " + wsName + "] The local handoff has prepared upstream artifact '" + item.fileName + "'" + fromEn + ". After attaching it, inspect the file and continue the task.";
    }

    private static String buildMultiFilePrompt(String wsName, String zipName, List<ArtifactItem> items, boolean chinese) {
        StringBuilder names = new StringBuilder();
        int limit = Math.min(5, items.size());
        for (int i = 0; i < limit; i++) {
            if (i > 0) names.append(", ");
            names.append(items.get(i).storedName);
        }
        if (items.size() > 5) names.append(" ... (+").append(items.size() - 5).append(')');
        if (chinese) {
            return "[共享区接力 · " + wsName + "] 本机已核对交接包「" + zipName + "」（共 " + items.size()
                    + " 个所选文件：" + names + "）。附件提交后，请解压并阅读 manifest.json / README_HANDOFF.txt，再基于这些前置产物继续执行任务。";
        }
        return "[Shared Space · " + wsName + "] The local handoff bundle '" + zipName + "' is verified (" + items.size()
                + " selected files: " + names + "). After attaching it, unzip it, read manifest.json / README_HANDOFF.txt, and continue the task.";
    }

    private static String tryExtractFileSummary(File file, String kind) {
        if (!isOneOf(kind, "note", "json", "code")) return "";
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[512];
            int n = in.read(buf);
            if (n <= 0) return "";
            return summarizeText(new String(buf, 0, n, StandardCharsets.UTF_8), 90);
        } catch (IOException ignored) {
            return "";
        }
    }

    private static String deriveTitleFromText(String trimmed, String fallback) {
        String first = trimmed.split("[\\r\\n]+", 2)[0].trim();
        while (!first.isEmpty() && "#-*> ".indexOf(first.charAt(0)) >= 0) {
            first = first.substring(1).trim();
        }
        String cleaned = sanitizeSlug(first, "");
        if (cleaned.isEmpty()) {
            SimpleDateFormat fmt = new SimpleDateFormat("HHmmss", Locale.US);
            return fallback + "_" + fmt.format(new Date());
        }
        return cleaned.length() > 28 ? cleaned.substring(0, 28) : cleaned;
    }

    private static String sanitizeSlug(String raw, String fallback) {
        StringBuilder sb = new StringBuilder();
        if (raw != null) {
            for (int i = 0; i < raw.length(); i++) {
                char ch = raw.charAt(i);
                if (Character.isLetterOrDigit(ch) || ch == '-' || ch == '_') {
                    sb.append(ch);
                } else if (Character.isWhitespace(ch) && sb.length() > 0 && sb.charAt(sb.length() - 1) != '_') {
                    sb.append('_');
                }
            }
        }
        String s = trimChar(sb.toString(), '_');
        return s.isEmpty() ? fallback : s;
    }

    private static String deduplicateEntryName(String candidate, Set<String> usedLower) {
        if (usedLower.add(candidate.toLowerCase(Locale.ROOT))) return candidate;
        String ext = extensionOf(candidate);
        String stem = stemOf(candidate);
        for (int n = 2; n < 10000; n++) {
            String next = stem + "_" + n + ext;
            if (usedLower.add(next.toLowerCase(Locale.ROOT))) return next;
        }
        String unique = stem + "_" + randomHex(4) + ext;
        usedLower.add(unique.toLowerCase(Locale.ROOT));
        return unique;
    }

    private static String normalizeSafeZipEntryName(String raw) throws IOException {
        if (raw == null || raw.isEmpty()) throw new IOException("Empty zip entry name");
        if (raw.contains("\\") || raw.startsWith("/") || raw.contains(":")) {
            throw new IOException("Unsafe zip entry path: " + raw);
        }
        if (raw.endsWith("/")) return "";
        String[] parts = raw.split("/");
        for (String seg : parts) {
            if (seg.isEmpty() || ".".equals(seg) || "..".equals(seg)) {
                throw new IOException("Zip traversal detected: " + raw);
            }
            for (int i = 0; i < seg.length(); i++) {
                char c = seg.charAt(i);
                if (c < 32 || c == 127) throw new IOException("Control char in zip entry: " + raw);
            }
        }
        return raw;
    }

    private static void addFileToZip(ZipOutputStream zos, String entryName, File src) throws IOException {
        ZipEntry ze = new ZipEntry(entryName);
        zos.putNextEntry(ze);
        try (InputStream in = new FileInputStream(src)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
        }
        zos.closeEntry();
    }

    private static void addTextToZip(ZipOutputStream zos, String entryName, String text) throws IOException {
        ZipEntry ze = new ZipEntry(entryName);
        zos.putNextEntry(ze);
        zos.write(text.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static long copyBounded(InputStream in, OutputStream out, long maxBytes) throws IOException {
        byte[] buf = new byte[65536];
        long total = 0L;
        int n;
        while ((n = in.read(buf)) > 0) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            total += n;
            if (total > maxBytes) throw new IOException("Stream exceeds safety limit");
            out.write(buf, 0, n);
        }
        return total;
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            copyBounded(in, out, MAX_SINGLE_FILE_BYTES);
        }
    }

    private static void atomicWriteBytes(File target, byte[] bytes) throws IOException {
        File parent = target.getParentFile();
        if (parent != null) ensureDir(parent);
        File tmp = new File(target.getAbsolutePath() + ".tmp." + randomHex(4));
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(bytes);
            fos.flush();
        } catch (IOException ex) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw ex;
        }
        atomicRename(tmp, target);
    }

    private static void atomicRename(File tmp, File dst) throws IOException {
        if (tmp.renameTo(dst)) return;
        //noinspection ResultOfMethodCallIgnored
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) {
            copyFile(tmp, dst);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = new FileInputStream(file)) {
            copyBounded(in, out, MAX_METADATA_BYTES);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void ensureDir(File dir) throws IOException {
        if (dir.isDirectory()) return;
        if (!dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("Unable to create directory: " + dir.getAbsolutePath());
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteRecursive(k);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static String extensionOf(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (dot > slash && dot < name.length() - 1) return name.substring(dot);
        return "";
    }

    private static String stemOf(String name) {
        if (name == null) return "";
        String ext = extensionOf(name);
        return ext.isEmpty() ? name : name.substring(0, name.length() - ext.length());
    }

    private static boolean isValidExt(String ext) {
        for (int i = 0; i < ext.length(); i++) {
            char c = ext.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '.')) return false;
        }
        return true;
    }

    private static String trimChar(String s, char target) {
        int start = 0;
        int end = s.length();
        while (start < end && s.charAt(start) == target) start++;
        while (end > start && s.charAt(end - 1) == target) end--;
        return s.substring(start, end);
    }

    private static String collapseWhitespace(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        boolean prevSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (Character.isWhitespace(ch)) {
                if (!prevSpace && sb.length() > 0) sb.append(' ');
                prevSpace = true;
            } else {
                sb.append(ch);
                prevSpace = false;
            }
        }
        return sb.toString().trim();
    }

    private static boolean isOneOf(String val, String... opts) {
        for (String o : opts) {
            if (o.equals(val)) return true;
        }
        return false;
    }

    private static String utcTimestamp() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date());
    }

    private static String isoUtcNow() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date());
    }

    private static String generateId(String prefix) {
        return prefix + "_" + System.currentTimeMillis() + "_" + randomHex(4);
    }

    private static String randomHex(int byteCount) {
        byte[] bytes = new byte[byteCount];
        RNG.nextBytes(bytes);
        char[] out = new char[byteCount * 2];
        for (int i = 0; i < byteCount; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }
}
