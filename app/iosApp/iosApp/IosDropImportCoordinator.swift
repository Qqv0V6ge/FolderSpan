import Foundation
import ComposeApp

enum IosDropImportCoordinator {
    private static let stagingDirectoryName = "ios-drop-import"
    private static let maximumProviderCount = 32
    private static let acceptedTypeIdentifiers = [
        "public.folder",
        "public.file-url",
        "public.content",
        "public.item",
        "public.data",
    ]

    static func handle(providers: [NSItemProvider]) -> Bool {
        guard providers.count <= maximumProviderCount else {
            return false
        }
        let supportedProviders = providers.filter { provider in
            preferredTypeIdentifier(for: provider) != nil || provider.canLoadObject(ofClass: URL.self)
        }
        guard !supportedProviders.isEmpty else {
            return false
        }
        loadDroppedItems(
            supportedProviders,
            index: 0,
            budget: IosDropImportBudget()
        )
        return true
    }

    private static func loadDroppedItems(
        _ providers: [NSItemProvider],
        index: Int,
        budget: IosDropImportBudget
    ) {
        guard index < providers.count, !budget.isExpired else {
            return
        }
        loadDroppedItem(from: providers[index], budget: budget) { stagedURL in
            if let stagedURL {
                DispatchQueue.main.async {
                    IosDropImportHandlerKt.handleIosDroppedFile(url: stagedURL)
                }
            }
            loadDroppedItems(providers, index: index + 1, budget: budget)
        }
    }

    private static func loadDroppedItem(
        from provider: NSItemProvider,
        budget: IosDropImportBudget,
        completion: @escaping (URL?) -> Void
    ) {
        let gate = IosDropLoadGate(deadline: budget.deadline, completion: completion)

        if let typeIdentifier = preferredTypeIdentifier(for: provider) {
            loadDroppedURL(
                from: provider,
                typeIdentifier: typeIdentifier,
                budget: budget,
                gate: gate
            )
            return
        }

        loadURLObjectFallback(from: provider, budget: budget, gate: gate)
    }

    private static func preferredTypeIdentifier(for provider: NSItemProvider) -> String? {
        for typeIdentifier in acceptedTypeIdentifiers where provider.hasItemConformingToTypeIdentifier(typeIdentifier) {
            return typeIdentifier
        }
        return nil
    }

    private static func loadDroppedURL(
        from provider: NSItemProvider,
        typeIdentifier: String,
        budget: IosDropImportBudget,
        gate: IosDropLoadGate
    ) {
        let progress = provider.loadInPlaceFileRepresentation(forTypeIdentifier: typeIdentifier) { url, _, _ in
            guard gate.isOpen else { return }
            if let stagedURL = stageDroppedItem(
                from: url,
                suggestedName: provider.suggestedName,
                budget: budget
            ) {
                gate.finish(stagedURL)
                return
            }
            loadFileRepresentationFallback(
                from: provider,
                typeIdentifier: typeIdentifier,
                budget: budget,
                gate: gate
            )
        }
        gate.track(progress)
    }

    private static func loadFileRepresentationFallback(
        from provider: NSItemProvider,
        typeIdentifier: String,
        budget: IosDropImportBudget,
        gate: IosDropLoadGate
    ) {
        let progress = provider.loadFileRepresentation(forTypeIdentifier: typeIdentifier) { url, _ in
            guard gate.isOpen else { return }
            if let stagedURL = stageDroppedItem(
                from: url,
                suggestedName: provider.suggestedName,
                budget: budget
            ) {
                gate.finish(stagedURL)
                return
            }
            loadURLObjectFallback(from: provider, budget: budget, gate: gate)
        }
        gate.track(progress)
    }

    private static func loadURLObjectFallback(
        from provider: NSItemProvider,
        budget: IosDropImportBudget,
        gate: IosDropLoadGate
    ) {
        guard gate.isOpen, provider.canLoadObject(ofClass: URL.self) else {
            gate.finish(nil)
            return
        }

        let progress = provider.loadObject(ofClass: URL.self) { object, _ in
            guard gate.isOpen else { return }
            gate.finish(
                stageDroppedItem(
                    from: object,
                    suggestedName: provider.suggestedName,
                    budget: budget
                )
            )
        }
        gate.track(progress)
    }

    private static func stageDroppedItem(
        from sourceURL: URL?,
        suggestedName: String?,
        budget: IosDropImportBudget
    ) -> URL? {
        guard let sourceURL,
              let destination = makeStagingDestination(
                sourceName: sourceURL.lastPathComponent,
                suggestedName: suggestedName
              ) else {
            return nil
        }
        let targetURL = destination.targetURL

        let accessed = sourceURL.startAccessingSecurityScopedResource()
        defer {
            if accessed {
                sourceURL.stopAccessingSecurityScopedResource()
            }
        }

        guard let reservation = budget.reserve(sourceURL: sourceURL) else {
            try? FileManager.default.removeItem(at: destination.containerURL)
            return nil
        }
        guard budget.copyReservedItem(
            from: sourceURL,
            to: targetURL,
            within: reservation
        ) else {
            try? FileManager.default.removeItem(at: destination.containerURL)
            return nil
        }
        guard !budget.isExpired,
              budget.validateCopiedItem(targetURL, within: reservation) else {
            try? FileManager.default.removeItem(at: destination.containerURL)
            return nil
        }
        return targetURL
    }

    private static func makeStagingDestination(
        sourceName: String?,
        suggestedName: String?
    ) -> IosDropStagingDestination? {
        let fileManager = FileManager.default
        let stagingRoot = URL(fileURLWithPath: NSTemporaryDirectory(), isDirectory: true)
            .appendingPathComponent(stagingDirectoryName, isDirectory: true)
        let containerURL = stagingRoot.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let resolvedName = sanitize(name: sourceName) ?? sanitize(name: suggestedName) ?? "dropped"

        do {
            try fileManager.createDirectory(at: containerURL, withIntermediateDirectories: true, attributes: nil)
            let targetURL = containerURL.appendingPathComponent(resolvedName, isDirectory: false)
            guard targetURL.deletingLastPathComponent().standardizedFileURL ==
                    containerURL.standardizedFileURL else {
                try? fileManager.removeItem(at: containerURL)
                return nil
            }
            return IosDropStagingDestination(
                containerURL: containerURL,
                targetURL: targetURL
            )
        } catch {
            NSLog("iOS drop import staging directory creation failed: %@", error.localizedDescription)
            return nil
        }
    }

    private static func sanitize(name: String?) -> String? {
        let trimmed = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !trimmed.isEmpty,
              trimmed != ".",
              trimmed != "..",
              trimmed.lengthOfBytes(using: .utf8) <= 255 else {
            return nil
        }
        let invalid = CharacterSet.controlCharacters.union(
            CharacterSet(charactersIn: "/\\:")
        )
        let cleaned = trimmed.unicodeScalars
            .map { invalid.contains($0) ? "-" : String($0) }
            .joined()
        guard !cleaned.isEmpty,
              cleaned != ".",
              cleaned != "..",
              cleaned.lengthOfBytes(using: .utf8) <= 255 else {
            return nil
        }
        return cleaned
    }
}

private struct IosDropStagingDestination {
    let containerURL: URL
    let targetURL: URL
}

private final class IosDropLoadGate {
    private let lock = NSLock()
    private let completion: (URL?) -> Void
    private var progresses: [Progress] = []
    private var completed = false
    private var timeoutWorkItem: DispatchWorkItem?

    init(deadline: Date, completion: @escaping (URL?) -> Void) {
        self.completion = completion
        let workItem = DispatchWorkItem { [weak self] in
            self?.finish(nil)
        }
        timeoutWorkItem = workItem
        DispatchQueue.global(qos: .utility).asyncAfter(
            deadline: .now() + max(0, deadline.timeIntervalSinceNow),
            execute: workItem
        )
    }

    var isOpen: Bool {
        lock.lock()
        defer { lock.unlock() }
        return !completed
    }

    func track(_ progress: Progress) {
        lock.lock()
        if completed {
            lock.unlock()
            progress.cancel()
            return
        }
        progresses.append(progress)
        lock.unlock()
    }

    func finish(_ url: URL?) {
        lock.lock()
        guard !completed else {
            lock.unlock()
            return
        }
        completed = true
        let activeProgresses = progresses
        progresses.removeAll()
        let timeout = timeoutWorkItem
        timeoutWorkItem = nil
        lock.unlock()

        timeout?.cancel()
        activeProgresses.forEach { $0.cancel() }
        completion(url)
    }
}

private final class IosDropImportBudget {
    private static let maximumBytes: Int64 = 512 * 1024 * 1024
    private static let maximumEntries = 10_000
    private static let maximumDuration: TimeInterval = 5 * 60

    private let lock = NSLock()
    let deadline: Date
    private var reservedBytes: Int64 = 0
    private var reservedEntries = 0

    init() {
        deadline = Date().addingTimeInterval(Self.maximumDuration)
    }

    var isExpired: Bool {
        Date() >= deadline
    }

    func reserve(sourceURL: URL) -> (entries: Int, bytes: Int64)? {
        guard !isExpired,
              let usage = boundedUsage(of: sourceURL) else {
            return nil
        }
        lock.lock()
        defer { lock.unlock() }
        guard Date() < deadline,
              usage.entries <= Self.maximumEntries - reservedEntries,
              usage.bytes <= Self.maximumBytes - reservedBytes else {
            return nil
        }
        reservedEntries += usage.entries
        reservedBytes += usage.bytes
        return usage
    }

    func validateCopiedItem(
        _ copiedURL: URL,
        within reservation: (entries: Int, bytes: Int64)
    ) -> Bool {
        guard !isExpired,
              let copiedUsage = boundedUsage(of: copiedURL) else {
            return false
        }
        return copiedUsage.entries <= reservation.entries &&
            copiedUsage.bytes <= reservation.bytes
    }

    func copyReservedItem(
        from sourceURL: URL,
        to destinationURL: URL,
        within reservation: (entries: Int, bytes: Int64)
    ) -> Bool {
        IosDropBoundedFileCopier.copy(
            from: sourceURL,
            to: destinationURL,
            deadline: deadline,
            maximumEntries: reservation.entries,
            maximumBytes: reservation.bytes
        )
    }

    private func boundedUsage(of sourceURL: URL) -> (entries: Int, bytes: Int64)? {
        let keys: Set<URLResourceKey> = [
            .isDirectoryKey,
            .isRegularFileKey,
            .isSymbolicLinkKey,
            .fileSizeKey,
            .totalFileAllocatedSizeKey,
        ]
        guard let rootValues = try? sourceURL.resourceValues(forKeys: keys),
              rootValues.isSymbolicLink != true else {
            return nil
        }
        if rootValues.isDirectory != true {
            guard rootValues.isRegularFile == true else { return nil }
            let bytes = Int64(max(
                max(rootValues.totalFileAllocatedSize ?? 0, rootValues.fileSize ?? 0),
                0
            ))
            return bytes <= Self.maximumBytes ? (1, bytes) : nil
        }

        var enumerationFailed = false
        guard let enumerator = FileManager.default.enumerator(
            at: sourceURL,
            includingPropertiesForKeys: Array(keys),
            options: [],
            errorHandler: { _, _ in
                enumerationFailed = true
                return false
            }
        ) else {
            return nil
        }
        var entries = 1
        var bytes: Int64 = 0
        for case let itemURL as URL in enumerator {
            guard Date() < deadline,
                  entries < Self.maximumEntries,
                  let values = try? itemURL.resourceValues(forKeys: keys),
                  values.isSymbolicLink != true else {
                return nil
            }
            entries += 1
            if values.isRegularFile == true {
                let itemBytes = Int64(max(
                    max(values.totalFileAllocatedSize ?? 0, values.fileSize ?? 0),
                    0
                ))
                guard itemBytes <= Self.maximumBytes - bytes else {
                    return nil
                }
                bytes += itemBytes
            }
        }
        guard !enumerationFailed else { return nil }
        return (entries, bytes)
    }
}

private enum IosDropBoundedFileCopier {
    private static let bufferSize = 1024 * 1024
    private static let resourceKeys: Set<URLResourceKey> = [
        .isDirectoryKey,
        .isRegularFileKey,
        .isSymbolicLinkKey,
    ]

    static func copy(
        from sourceURL: URL,
        to destinationURL: URL,
        deadline: Date,
        maximumEntries: Int,
        maximumBytes: Int64
    ) -> Bool {
        guard Date() < deadline,
              maximumEntries > 0,
              maximumBytes >= 0,
              let values = try? sourceURL.resourceValues(forKeys: resourceKeys),
              values.isSymbolicLink != true else {
            return false
        }
        if values.isDirectory == true {
            return copyDirectory(
                from: sourceURL,
                to: destinationURL,
                deadline: deadline,
                maximumEntries: maximumEntries,
                maximumBytes: maximumBytes
            )
        }
        guard values.isRegularFile == true else { return false }
        return copyRegularFile(
            from: sourceURL,
            to: destinationURL,
            deadline: deadline,
            maximumBytes: maximumBytes
        ) != nil
    }

    private static func copyDirectory(
        from sourceURL: URL,
        to destinationURL: URL,
        deadline: Date,
        maximumEntries: Int,
        maximumBytes: Int64
    ) -> Bool {
        let fileManager = FileManager.default
        do {
            try fileManager.createDirectory(
                at: destinationURL,
                withIntermediateDirectories: false
            )
        } catch {
            return false
        }
        var enumerationFailed = false
        guard let enumerator = fileManager.enumerator(
            at: sourceURL,
            includingPropertiesForKeys: Array(resourceKeys),
            options: [],
            errorHandler: { _, _ in
                enumerationFailed = true
                return false
            }
        ) else {
            return false
        }

        let sourceComponents = sourceURL.standardizedFileURL.pathComponents
        var entries = 1
        var copiedBytes: Int64 = 0
        for case let itemURL as URL in enumerator {
            guard Date() < deadline,
                  entries < maximumEntries,
                  let relativeComponents = relativePathComponents(
                    of: itemURL,
                    beneath: sourceComponents
                  ),
                  !relativeComponents.isEmpty,
                  let values = try? itemURL.resourceValues(forKeys: resourceKeys),
                  values.isSymbolicLink != true else {
                return false
            }
            entries += 1
            let targetURL = relativeComponents.reduce(destinationURL) { partial, component in
                partial.appendingPathComponent(component)
            }
            guard isContained(targetURL, by: destinationURL) else {
                return false
            }
            if values.isDirectory == true {
                do {
                    try fileManager.createDirectory(
                        at: targetURL,
                        withIntermediateDirectories: false
                    )
                } catch {
                    return false
                }
            } else if values.isRegularFile == true {
                let remainingBytes = maximumBytes - copiedBytes
                guard remainingBytes >= 0,
                      let written = copyRegularFile(
                        from: itemURL,
                        to: targetURL,
                        deadline: deadline,
                        maximumBytes: remainingBytes
                      ) else {
                    return false
                }
                copiedBytes += written
            } else {
                return false
            }
        }
        return !enumerationFailed &&
            entries <= maximumEntries &&
            copiedBytes <= maximumBytes &&
            Date() < deadline
    }

    private static func copyRegularFile(
        from sourceURL: URL,
        to destinationURL: URL,
        deadline: Date,
        maximumBytes: Int64
    ) -> Int64? {
        guard maximumBytes >= 0,
              let input = InputStream(url: sourceURL),
              let output = OutputStream(url: destinationURL, append: false) else {
            return nil
        }
        input.open()
        output.open()
        defer {
            input.close()
            output.close()
        }

        var totalBytes: Int64 = 0
        var buffer = [UInt8](repeating: 0, count: bufferSize)
        while true {
            guard Date() < deadline else { return nil }
            let readCount = buffer.withUnsafeMutableBufferPointer { pointer in
                input.read(pointer.baseAddress!, maxLength: pointer.count)
            }
            if readCount < 0 {
                return nil
            }
            if readCount == 0 {
                return totalBytes
            }
            guard Int64(readCount) <= maximumBytes - totalBytes else {
                return nil
            }
            var offset = 0
            while offset < readCount {
                guard Date() < deadline else { return nil }
                let written = buffer.withUnsafeBufferPointer { pointer in
                    output.write(
                        pointer.baseAddress!.advanced(by: offset),
                        maxLength: readCount - offset
                    )
                }
                if written <= 0 {
                    return nil
                }
                offset += written
            }
            totalBytes += Int64(readCount)
        }
    }

    private static func relativePathComponents(
        of itemURL: URL,
        beneath sourceComponents: [String]
    ) -> [String]? {
        let itemComponents = itemURL.standardizedFileURL.pathComponents
        guard itemComponents.count > sourceComponents.count,
              Array(itemComponents.prefix(sourceComponents.count)) == sourceComponents else {
            return nil
        }
        let relative = Array(itemComponents.dropFirst(sourceComponents.count))
        guard relative.allSatisfy({ component in
            !component.isEmpty && component != "." && component != ".." && component != "/"
        }) else {
            return nil
        }
        return relative
    }

    private static func isContained(_ childURL: URL, by rootURL: URL) -> Bool {
        let rootPath = rootURL.standardizedFileURL.path
        let childPath = childURL.standardizedFileURL.path
        let prefix = rootPath.hasSuffix("/") ? rootPath : rootPath + "/"
        return childPath.hasPrefix(prefix)
    }
}
