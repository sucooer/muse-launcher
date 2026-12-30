import Foundation

@main
enum WorkspaceInterop {
    static func main() throws {
        let args = CommandLine.arguments
        let root = URL(fileURLWithPath: args[1], isDirectory: true)
        let id = Int64(args[2])!
        let ids = [id + 1, id, id]
        let names = ["乙\(id)", "甲\(id)", "duplicate"]
        let source = try Data(contentsOf: URL(fileURLWithPath: args[3]))
        let store = SharedSpaceStore(rootDirectory: root)
        let preview = try store.previewArchive(data: source)
        precondition(!preview.hasConflict && preview.hasWorkflow && preview.itemCount == 3, "Swift preview")
        guard let imported = try store.importArchive(data: source, boundAccountIds: ids, boundAccountNames: names),
              imported.items.reduce(Int64(0), { $0 + $1.sizeBytes }) == preview.totalBytes else {
            fatalError("Swift import disagrees with preview")
        }
        let reopened = SharedSpaceStore(rootDirectory: root)
        let repeatPreview = try reopened.previewArchive(data: source)
        precondition(repeatPreview.nameConflict && repeatPreview.duplicateSourceConflict, "Swift duplicate")
        let skipped = try reopened.importArchive(data: source, boundAccountIds: ids, boundAccountNames: names,
                                                 conflictPolicy: .skip)
        precondition(skipped == nil && reopened.listWorkspaces().count == 1, "Swift skip changed project count")
        let archive = try reopened.exportArchive(workspaceId: imported.workspaceId)
        try archive.write(to: URL(fileURLWithPath: args[1] + ".musespace.zip"))
    }
}
