import Foundation
import ComposeApp

enum IosDropImportCoordinator {
    private static let stagingDirectoryName = "ios-drop-import"
    private static let acceptedTypeIdentifiers = [
        "public.folder",
        "public.file-url",
        "public.content",
        "public.item",
        "public.data",
    ]

    static func handle(providers: [NSItemProvider]) -> Bool {
        let supportedProviders = providers.filter { provider in
            preferredTypeIdentifier(for: provider) != nil || provider.canLoadObject(ofClass: URL.self)
        }
        guard !supportedProviders.isEmpty else {
            return false
        }

        let group = DispatchGroup()
        let resultLock = NSLock()
        var stagedURLs = Array<URL?>(repeating: nil, count: supportedProviders.count)
        for (index, provider) in supportedProviders.enumerated() {
            group.enter()
            loadDroppedItem(from: provider) { stagedURL in
                resultLock.lock()
                stagedURLs[index] = stagedURL
                resultLock.unlock()
                group.leave()
            }
        }
        group.notify(queue: .main) {
            let completedURLs = stagedURLs.compactMap { $0 }
            guard !completedURLs.isEmpty else { return }
            IosDropImportHandlerKt.handleIosDroppedFiles(
                urls: completedURLs.map { $0 as Any }
            )
        }
        return true
    }

    private static func loadDroppedItem(
        from provider: NSItemProvider,
        completion: @escaping (URL?) -> Void
    ) {
        if let typeIdentifier = preferredTypeIdentifier(for: provider) {
            loadDroppedURL(from: provider, typeIdentifier: typeIdentifier, completion: completion)
            return
        }

        loadURLObjectFallback(from: provider, completion: completion)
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
        completion: @escaping (URL?) -> Void
    ) {
        provider.loadInPlaceFileRepresentation(forTypeIdentifier: typeIdentifier) { url, _, _ in
            if let stagedURL = stageDroppedItem(from: url, suggestedName: provider.suggestedName) {
                completion(stagedURL)
                return
            }
            loadFileRepresentationFallback(from: provider, typeIdentifier: typeIdentifier, completion: completion)
        }
    }

    private static func loadFileRepresentationFallback(
        from provider: NSItemProvider,
        typeIdentifier: String,
        completion: @escaping (URL?) -> Void
    ) {
        provider.loadFileRepresentation(forTypeIdentifier: typeIdentifier) { url, _ in
            if let stagedURL = stageDroppedItem(from: url, suggestedName: provider.suggestedName) {
                completion(stagedURL)
                return
            }
            loadDataRepresentationFallback(from: provider, typeIdentifier: typeIdentifier, completion: completion)
        }
    }

    private static func loadDataRepresentationFallback(
        from provider: NSItemProvider,
        typeIdentifier: String,
        completion: @escaping (URL?) -> Void
    ) {
        provider.loadDataRepresentation(forTypeIdentifier: typeIdentifier) { data, _ in
            if let stagedURL = stageDroppedData(data, suggestedName: provider.suggestedName) {
                completion(stagedURL)
                return
            }
            loadURLObjectFallback(from: provider, completion: completion)
        }
    }

    private static func loadURLObjectFallback(
        from provider: NSItemProvider,
        completion: @escaping (URL?) -> Void
    ) {
        guard provider.canLoadObject(ofClass: URL.self) else {
            completion(nil)
            return
        }

        _ = provider.loadObject(ofClass: URL.self) { object, _ in
            completion(stageDroppedItem(from: object, suggestedName: provider.suggestedName))
        }
    }

    private static func stageDroppedItem(from sourceURL: URL?, suggestedName: String?) -> URL? {
        guard let sourceURL, let targetURL = makeStagingURL(sourceName: sourceURL.lastPathComponent, suggestedName: suggestedName) else {
            return nil
        }

        let accessed = sourceURL.startAccessingSecurityScopedResource()
        defer {
            if accessed {
                sourceURL.stopAccessingSecurityScopedResource()
            }
        }

        do {
            try FileManager.default.copyItem(at: sourceURL, to: targetURL)
            return targetURL
        } catch {
            NSLog("iOS drop import staging copy failed: %@", error.localizedDescription)
            return nil
        }
    }

    private static func stageDroppedData(_ data: Data?, suggestedName: String?) -> URL? {
        guard let data, let targetURL = makeStagingURL(sourceName: nil, suggestedName: suggestedName) else {
            return nil
        }

        do {
            try data.write(to: targetURL, options: .atomic)
            return targetURL
        } catch {
            NSLog("iOS drop import staging write failed: %@", error.localizedDescription)
            return nil
        }
    }

    private static func makeStagingURL(sourceName: String?, suggestedName: String?) -> URL? {
        let fileManager = FileManager.default
        let stagingRoot = URL(fileURLWithPath: NSTemporaryDirectory(), isDirectory: true)
            .appendingPathComponent(stagingDirectoryName, isDirectory: true)
        let containerURL = stagingRoot.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let resolvedName = sanitize(name: sourceName) ?? sanitize(name: suggestedName) ?? "dropped"

        do {
            try fileManager.createDirectory(at: containerURL, withIntermediateDirectories: true, attributes: nil)
            return containerURL.appendingPathComponent(resolvedName)
        } catch {
            NSLog("iOS drop import staging directory creation failed: %@", error.localizedDescription)
            return nil
        }
    }

    private static func sanitize(name: String?) -> String? {
        let trimmed = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !trimmed.isEmpty else {
            return nil
        }
        return trimmed.replacingOccurrences(of: "/", with: "-")
    }
}
