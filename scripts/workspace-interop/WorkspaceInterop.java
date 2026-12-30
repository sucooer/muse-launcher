package com.seekstars.muselauncher;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

public final class WorkspaceInterop {
    private static final String TITLE = "跨端项目";
    private static final String TEXT = "第一行\nUTF-8: 中文 ✓";
    private static final byte[] BINARY = {0, 1, 127, -128, -1, 13, 10};

    public static void main(String[] args) throws Exception {
        if (args[0].equals("verify")) {
            verifyRoundtrip(new File(args[1]));
            return;
        }
        File root = new File(args[0]);
        long id = Long.parseLong(args[1]);
        var ids = List.of(id + 1, id, id);
        var names = Map.of(id, "甲" + id, id + 1, "乙" + id);
        var store = new SharedSpaceStore(root);
        File input = args.length > 2 ? new File(args[2]) : null;
        SharedSpaceStore.WorkspaceInfo ws;
        if (input == null) {
            ws = store.createWorkspace(TITLE, ids, names);
            File file = new File(root, "附件.bin");
            Files.write(file.toPath(), BINARY);
            var binary = store.addFile(ws.id, file, id, names.get(id), "binary", file.getName());
            store.addNoteText(ws.id, TEXT, id + 1, "author-notes", names.get(id + 1));
            var engine = new WorkflowEngine(store);
            engine.initWorkflow(ws.id, "迁移目标", id, null);
            engine.compileDagFromJson(ws.id, """
                    {"nodes":[{"node_id":"N-01","title":"一","deps":[],"required_fields":["summary"]},
                              {"node_id":"N-02","title":"二","deps":["N-01"]}]}
                    """);
            engine.claimAndBuildDispatch(ws.id, "N-01", id, true);
            engine.submitNodeOutput(ws.id, "N-01", "{\"summary\":\"完成一\"}", id, names.get(id), List.of(binary.id), true);
            engine.claimAndBuildDispatch(ws.id, "N-02", id + 1, true);
        } else {
            var preview = store.previewWorkspaceArchive(input);
            check(!preview.hasConflict() && preview.hasWorkflow && preview.itemCount == 3
                    && preview.ignoredSensitiveEntries.isEmpty(), "Android preview");
            ws = store.importWorkspaceArchiveWithPlan(input, ids, names, SharedSpaceStore.ConflictPolicy.CREATE_NEW, null);
            check(ws.totalBytes == preview.totalBytes, "Android preview size");
        }
        store.exportWorkspaceArchive(ws.id, new File(args[0] + ".musespace.zip"));
        if (input != null) {
            store.renameWorkspace(ws.id, "重命名");
            var reopened = new SharedSpaceStore(root);
            var preview = reopened.previewWorkspaceArchive(input);
            check(!preview.nameConflict && preview.duplicateSourceConflict, "Android lost duplicate source after rename");
            check(reopened.importWorkspaceArchiveWithPlan(input, ids, names, SharedSpaceStore.ConflictPolicy.SKIP, null) == null
                    && reopened.listWorkspaces().size() == 1, "Android skip changed project count");
        }
    }

    // Check the actual exported bytes on every hop, independently of either store's in-memory state.
    private static void verifyRoundtrip(File base) throws Exception {
        Set<String> allIds = new HashSet<>();
        Map<String, byte[]> original = new HashMap<>();
        long account = 0;
        for (String stage : List.of("seed", "relay", "return")) {
            account += 10;
            try (var zip = new ZipFile(new File(base, stage + ".musespace.zip"))) {
                var manifest = readJson(zip, "manifest.json");
                var ws = manifest.getString("workspaceId");
                check(allIds.add(ws) && TITLE.equals(manifest.getString("workspaceName")), stage + " workspace");
                check(manifest.getJSONArray("boundAccountIds").toString().equals("[" + account + "," + (account + 1) + "]")
                        && manifest.getJSONArray("boundAccountNames").toList().equals(List.of("甲" + account, "乙" + account)),
                        stage + " local mapping");
                var items = manifest.getJSONArray("items");
                check(items.length() == 3 && zip.size() == 5, stage + " entry count");
                Map<String, byte[]> byId = new HashMap<>();
                for (int i = 0; i < items.length(); i++) {
                    var item = items.getJSONObject(i);
                    String name = item.getString("fileName");
                    String id = item.getString("id");
                    byte[] bytes = zip.getInputStream(zip.getEntry("files/" + item.getString("storedName"))).readAllBytes();
                    check(allIds.add(id) && bytes.length == item.getLong("sizeBytes"), stage + " item " + name);
                    if (stage.equals("seed")) original.put(name, bytes);
                    check(Arrays.equals(bytes, original.get(name)), stage + " bytes " + name);
                    check(item.getLong("sourceAccountId") == (name.equals("author-notes.md") ? 11 : 10), stage + " origin");
                    byId.put(id, bytes);
                }
                check(Arrays.equals(BINARY, original.get("附件.bin"))
                        && Arrays.equals(TEXT.getBytes(StandardCharsets.UTF_8), original.get("author-notes.md")), "seed bytes");
                var workflow = readJson(zip, "workflow.json");
                var profiles = workflow.getJSONArray("accountProfiles");
                check(ws.equals(workflow.getString("workspaceId")) && workflow.getLong("plannerAccountId") == account
                        && profiles.length() == 2 && profiles.getJSONObject(0).getLong("accountId") == account
                        && profiles.getJSONObject(1).getLong("accountId") == account + 1, stage + " workflow binding");
                var nodes = workflow.getJSONArray("nodes");
                var first = nodes.getJSONObject(0);
                var next = nodes.getJSONObject(1);
                var refs = first.getJSONArray("artifactItemIds");
                check(first.getString("status").equals("COMMITTED") && refs.length() == 2
                        && Arrays.equals(BINARY, byId.get(refs.getString(1)))
                        && next.getJSONArray("deps").getString(0).equals(first.getString("nodeId")), stage + " DAG");
                byte[] output = byId.get(refs.getString(0));
                check(output != null && new JSONObject(new String(output, StandardCharsets.UTF_8)).getString("summary").equals("完成一"),
                        stage + " output reference");
                check(stage.equals("seed") ? next.getString("status").equals("RUNNING") && next.getLong("leaseExpireAtMs") > 0
                        : next.getString("status").equals("READY") && next.getLong("leaseExpireAtMs") == 0
                        && first.getLong("assignedAccountId") == 0 && next.getLong("assignedAccountId") == 0, stage + " lease");
            }
        }
    }

    private static JSONObject readJson(ZipFile zip, String name) throws Exception {
        return new JSONObject(new String(zip.getInputStream(zip.getEntry(name)).readAllBytes(), StandardCharsets.UTF_8));
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
