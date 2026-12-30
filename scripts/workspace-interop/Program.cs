using MuseLauncher.Core;

var root = args[0];
var id = long.Parse(args[1]);
long[] ids = [id + 1, id, id];
var names = new Dictionary<long, string> { [id] = "甲" + id, [id + 1] = "乙" + id };
var store = new SharedSpaceStore(root);
var input = args.Length > 2 ? args[2] : null;
SharedWorkspaceInfo ws;
if (input == null)
{
    ws = store.CreateWorkspace("跨端项目", ids, names);
    var file = Path.Combine(root, "附件.bin");
    File.WriteAllBytes(file, [0, 1, 127, 128, 255, 13, 10]);
    var binary = store.AddFile(ws.Id, file, id, names[id], "binary");
    store.AddNoteText(ws.Id, "第一行\nUTF-8: 中文 ✓", id + 1, "author-notes", names[id + 1]);
    var engine = new WorkflowEngine(store);
    engine.InitWorkflow(ws.Id, "迁移目标", id);
    engine.CompileDagFromJson(ws.Id, """
        {"nodes":[{"node_id":"N-01","title":"一","deps":[],"required_fields":["summary"]},
                  {"node_id":"N-02","title":"二","deps":["N-01"]}]}
        """);
    engine.ClaimAndBuildDispatch(ws.Id, "N-01", id);
    engine.SubmitNodeOutput(ws.Id, "N-01", "{\"summary\":\"完成一\"}", id, names[id], [binary.Id]);
    engine.ClaimAndBuildDispatch(ws.Id, "N-02", id + 1);
}
else
{
    var preview = store.PreviewWorkspaceArchive(input);
    if (preview.NameConflict || preview.DuplicateSourceConflict || !preview.HasWorkflow
        || preview.ItemCount != 3 || preview.ContainsSensitiveData)
        throw new InvalidDataException("Windows preview");
    ws = store.ImportWorkspaceArchiveWithPlan(input, ids, names, ArchiveConflictPolicy.CreateNew)
         ?? throw new InvalidDataException("Windows import unexpectedly skipped");
    if (ws.TotalBytes != preview.TotalBytes) throw new InvalidDataException("Windows preview size");
}
store.ExportWorkspaceArchive(ws.Id, root + ".musespace.zip");
if (input != null)
{
    store.RenameWorkspace(ws.Id, "重命名");
    var reopened = new SharedSpaceStore(root);
    var preview = reopened.PreviewWorkspaceArchive(input);
    if (preview.NameConflict || !preview.DuplicateSourceConflict)
        throw new InvalidDataException("Windows lost duplicate source after rename");
    if (reopened.ImportWorkspaceArchiveWithPlan(input, ids, names, ArchiveConflictPolicy.Skip) != null
        || reopened.ListWorkspaces().Count != 1)
        throw new InvalidDataException("Windows skip changed project count");
}
