import Foundation

@MainActor
final class PrivateExports {
    private let directory: URL
    private var generation = 0
    private var tasks: [UUID: Task<Void, Never>] = [:]

    init(directory: URL = FileManager.default.temporaryDirectory.appendingPathComponent("PrivateExports", isDirectory: true)) {
        self.directory = directory
    }

    func run(_ work: @escaping @MainActor (Int) async -> Void) -> Task<Void, Never> {
        let id = UUID()
        let revision = generation
        let task = Task {
            defer { tasks.removeValue(forKey: id) }
            guard revision == generation, !Task.isCancelled else { return }
            await work(revision)
        }
        tasks[id] = task
        return task
    }

    func write(_ name: String, data: Data) throws -> URL {
        try write(name, generation: generation, data: data)
    }

    func write(_ name: String, generation revision: Int, data: Data) throws -> URL {
        guard revision == generation, !Task.isCancelled else { throw CancellationError() }
        let manager = FileManager.default
        var directory = directory
        try manager.createDirectory(at: directory, withIntermediateDirectories: true, attributes: [.protectionKey: FileProtectionType.complete])
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try directory.setResourceValues(values)
        let item = directory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try manager.createDirectory(at: item, withIntermediateDirectories: false, attributes: [.protectionKey: FileProtectionType.complete])
        let file = item.appendingPathComponent(URL(fileURLWithPath: name).lastPathComponent)
        try data.write(to: file, options: [.atomic, .completeFileProtection])
        return file
    }

    func remove(_ file: URL) throws {
        let folder = file.deletingLastPathComponent()
        guard folder.deletingLastPathComponent() == directory else { return }
        do { try FileManager.default.removeItem(at: folder) }
        catch CocoaError.fileNoSuchFile { }
    }

    func clear() async throws {
        generation += 1
        let running = Array(tasks.values)
        for task in running { task.cancel() }
        for task in running { await task.value }
        do { try FileManager.default.removeItem(at: directory) }
        catch CocoaError.fileNoSuchFile { }
    }
}
