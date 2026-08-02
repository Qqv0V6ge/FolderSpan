import UIKit
import UniformTypeIdentifiers

private enum ShareLocalization {
    private static let appGroupIdentifier = "group.com.folderspan.FolderSpan"
    private static let languageKey = "settings.appearance.language"

    private static var languageCode: String {
        let mode = UserDefaults(suiteName: appGroupIdentifier)?.string(forKey: languageKey)
        switch mode {
        case "SimplifiedChinese":
            return "zh-Hans"
        case "English":
            return "en"
        default:
            let preferred = Locale.preferredLanguages.first?.replacingOccurrences(of: "_", with: "-").lowercased() ?? ""
            let components = preferred.split(separator: "-").map(String.init)
            let isSimplified = components.first == "zh"
                && !components.contains("hant")
                && !components.contains(where: { ["tw", "hk", "mo"].contains($0) })
                && (components.count == 1
                    || components.contains("hans")
                    || components.contains(where: { ["cn", "sg"].contains($0) }))
            return isSimplified ? "zh-Hans" : "en"
        }
    }

    private static var bundle: Bundle {
        guard let path = Bundle.main.path(forResource: languageCode, ofType: "lproj"),
              let localizedBundle = Bundle(path: path) else {
            return Bundle.main
        }
        return localizedBundle
    }

    static func text(_ key: String) -> String {
        bundle.localizedString(forKey: key, value: key, table: nil)
    }

    static func format(_ key: String, _ arguments: CVarArg...) -> String {
        String(
            format: text(key),
            locale: Locale(identifier: languageCode),
            arguments: arguments
        )
    }
}

final class ShareViewController: UIViewController {
    private static let maximumProviderCount = 32

    private enum Palette {
        static let brand = UIColor { traits in
            traits.userInterfaceStyle == .dark
                ? UIColor(red: 0.65, green: 0.84, blue: 0.34, alpha: 1)
                : UIColor(red: 0.24, green: 0.40, blue: 0.00, alpha: 1)
        }
        static let brandSurface = UIColor { traits in
            traits.userInterfaceStyle == .dark
                ? UIColor(red: 0.13, green: 0.18, blue: 0.08, alpha: 1)
                : UIColor(red: 0.94, green: 0.98, blue: 0.88, alpha: 1)
        }
    }

    private let appIconImageView = UIImageView()
    private let brandLabel = UILabel()
    private let stateIconContainer = UIView()
    private let stateIcon = UIImageView()
    private let statusLabel = UILabel()
    private let detailLabel = UILabel()
    private let activityIndicator = UIActivityIndicatorView(style: .medium)
    private let doneButton = UIButton(type: .system)
    private let footnoteLabel = UILabel()

    override func viewDidLoad() {
        super.viewDidLoad()
        configureView()
        importAttachments()
    }

    private func configureView() {
        view.backgroundColor = UIColor { traits in
            traits.userInterfaceStyle == .dark ? .systemBackground : UIColor(red: 0.98, green: 0.99, blue: 0.96, alpha: 1)
        }

        configureBrandIcon()

        brandLabel.font = .preferredFont(forTextStyle: .title2).withWeight(.bold)
        brandLabel.textColor = Palette.brand
        brandLabel.text = "FolderSpan"
        brandLabel.textAlignment = .center
        brandLabel.adjustsFontForContentSizeCategory = true

        let brandStack = UIStackView(arrangedSubviews: [appIconImageView, brandLabel])
        brandStack.axis = .horizontal
        brandStack.alignment = .center
        brandStack.spacing = 14

        stateIconContainer.backgroundColor = Palette.brandSurface
        stateIconContainer.layer.cornerRadius = 40
        stateIconContainer.translatesAutoresizingMaskIntoConstraints = false

        stateIcon.contentMode = .scaleAspectFit
        stateIcon.tintColor = Palette.brand
        stateIcon.translatesAutoresizingMaskIntoConstraints = false
        stateIconContainer.addSubview(stateIcon)

        activityIndicator.color = Palette.brand
        activityIndicator.hidesWhenStopped = true
        activityIndicator.translatesAutoresizingMaskIntoConstraints = false
        stateIconContainer.addSubview(activityIndicator)
        activityIndicator.startAnimating()

        statusLabel.font = .preferredFont(forTextStyle: .title2).withWeight(.bold)
        statusLabel.text = ShareLocalization.text("share_importing_title")
        statusLabel.textAlignment = .center
        statusLabel.adjustsFontForContentSizeCategory = true

        detailLabel.font = .preferredFont(forTextStyle: .subheadline)
        detailLabel.textColor = .secondaryLabel
        detailLabel.numberOfLines = 0
        detailLabel.textAlignment = .center
        detailLabel.text = ShareLocalization.text("share_reading_files")
        detailLabel.adjustsFontForContentSizeCategory = true

        doneButton.setTitle(ShareLocalization.text("share_done"), for: .normal)
        doneButton.backgroundColor = Palette.brand
        doneButton.tintColor = .white
        doneButton.setTitleColor(.white, for: .normal)
        doneButton.layer.cornerRadius = 16
        doneButton.layer.cornerCurve = .continuous
        doneButton.contentEdgeInsets = UIEdgeInsets(top: 15, left: 24, bottom: 15, right: 24)
        doneButton.titleLabel?.font = .preferredFont(forTextStyle: .headline).withWeight(.semibold)
        doneButton.accessibilityIdentifier = "share-extension-done-button"
        doneButton.isHidden = true
        doneButton.addTarget(self, action: #selector(finish), for: .touchUpInside)

        footnoteLabel.font = .preferredFont(forTextStyle: .footnote)
        footnoteLabel.textColor = .tertiaryLabel
        footnoteLabel.numberOfLines = 0
        footnoteLabel.textAlignment = .center
        footnoteLabel.adjustsFontForContentSizeCategory = true
        footnoteLabel.isHidden = true

        let stack = UIStackView(arrangedSubviews: [
            brandStack,
            stateIconContainer,
            statusLabel,
            detailLabel,
            doneButton,
            footnoteLabel,
        ])
        stack.axis = .vertical
        stack.alignment = .center
        stack.spacing = 12
        stack.setCustomSpacing(30, after: brandStack)
        stack.setCustomSpacing(24, after: stateIconContainer)
        stack.setCustomSpacing(8, after: statusLabel)
        stack.setCustomSpacing(28, after: detailLabel)
        stack.setCustomSpacing(12, after: doneButton)
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)

        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor, constant: 28),
            stack.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -28),
            stack.centerYAnchor.constraint(equalTo: view.safeAreaLayoutGuide.centerYAnchor, constant: -8),
            stack.topAnchor.constraint(greaterThanOrEqualTo: view.safeAreaLayoutGuide.topAnchor, constant: 32),
            stack.bottomAnchor.constraint(lessThanOrEqualTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -24),
            appIconImageView.widthAnchor.constraint(equalToConstant: 56),
            appIconImageView.heightAnchor.constraint(equalToConstant: 56),
            detailLabel.widthAnchor.constraint(equalTo: stack.widthAnchor),
            doneButton.widthAnchor.constraint(equalTo: stack.widthAnchor),
            footnoteLabel.widthAnchor.constraint(equalTo: stack.widthAnchor),
            stateIconContainer.widthAnchor.constraint(equalToConstant: 80),
            stateIconContainer.heightAnchor.constraint(equalToConstant: 80),
            stateIconContainer.centerXAnchor.constraint(equalTo: stack.centerXAnchor),
            stateIcon.widthAnchor.constraint(equalToConstant: 44),
            stateIcon.heightAnchor.constraint(equalToConstant: 44),
            stateIcon.centerXAnchor.constraint(equalTo: stateIconContainer.centerXAnchor),
            stateIcon.centerYAnchor.constraint(equalTo: stateIconContainer.centerYAnchor),
            activityIndicator.centerXAnchor.constraint(equalTo: stateIconContainer.centerXAnchor),
            activityIndicator.centerYAnchor.constraint(equalTo: stateIconContainer.centerYAnchor),
            doneButton.heightAnchor.constraint(greaterThanOrEqualToConstant: 52),
        ])
    }

    private func configureBrandIcon() {
        appIconImageView.contentMode = .scaleAspectFill
        appIconImageView.clipsToBounds = true
        appIconImageView.layer.cornerRadius = 14
        appIconImageView.layer.cornerCurve = .continuous
        appIconImageView.isAccessibilityElement = true
        appIconImageView.accessibilityLabel = ShareLocalization.text("share_app_icon")

        if let appIcon = Self.loadContainingAppIcon() {
            appIconImageView.image = appIcon
        } else {
            appIconImageView.image = UIImage(systemName: "folder.fill")
            appIconImageView.contentMode = .center
            appIconImageView.backgroundColor = Palette.brand
            appIconImageView.tintColor = .white
            appIconImageView.preferredSymbolConfiguration = UIImage.SymbolConfiguration(pointSize: 25, weight: .semibold)
        }
    }

    private static func loadContainingAppIcon() -> UIImage? {
        let containingAppURL = Bundle.main.bundleURL
            .deletingLastPathComponent()
            .deletingLastPathComponent()
        guard let fileNames = try? FileManager.default.contentsOfDirectory(
            at: containingAppURL,
            includingPropertiesForKeys: nil
        ) else {
            return nil
        }

        return fileNames
            .filter { $0.lastPathComponent.hasPrefix("AppIcon") && $0.pathExtension.lowercased() == "png" }
            .compactMap { UIImage(contentsOfFile: $0.path) }
            .max { lhs, rhs in
                lhs.size.width * lhs.size.height < rhs.size.width * rhs.size.height
            }
    }

    private func importAttachments() {
        var providers: [NSItemProvider] = []
        var providerLimitExceeded = false
        outerLoop: for item in extensionContext?.inputItems ?? [] {
            guard let extensionItem = item as? NSExtensionItem else { continue }
            for provider in extensionItem.attachments ?? [] {
                guard ShareAttachmentLoader.typeIdentifier(for: provider) != nil else { continue }
                if providers.count >= Self.maximumProviderCount {
                    providerLimitExceeded = true
                    break outerLoop
                }
                providers.append(provider)
            }
        }

        guard !providers.isEmpty, !providerLimitExceeded else {
            showResult(
                importedCount: 0,
                failedCount: providers.count,
                errorMessage: ShareLocalization.text(
                    providerLimitExceeded ? "share_staging_failed" : "share_no_files"
                )
            )
            return
        }

        detailLabel.text = ShareLocalization.format("share_reading_count", providers.count)
        guard let writer = SharedImportBatchWriter() else {
            showResult(
                importedCount: 0,
                failedCount: providers.count,
                errorMessage: ShareLocalization.text("share_group_unavailable")
            )
            return
        }

        var importedCount = 0
        var failedCount = 0

        func loadNext(_ index: Int) {
            guard index < providers.count, !writer.isExpired else {
                let finalized = importedCount > 0 && !writer.isExpired && writer.finish()
                if !finalized {
                    writer.cancel()
                }
                DispatchQueue.main.async { [weak self] in
                    self?.showResult(
                        importedCount: finalized ? importedCount : 0,
                        failedCount: finalized ? failedCount : providers.count,
                        errorMessage: finalized ? nil : ShareLocalization.text("share_staging_failed")
                    )
                }
                return
            }

            ShareAttachmentLoader.load(providers[index], writer: writer) { succeeded in
                if succeeded {
                    importedCount += 1
                } else {
                    failedCount += 1
                }
                loadNext(index + 1)
            }
        }

        loadNext(0)
    }

    private func showResult(importedCount: Int, failedCount: Int, errorMessage: String?) {
        activityIndicator.stopAnimating()
        stateIcon.isHidden = false
        doneButton.isHidden = false
        footnoteLabel.isHidden = false

        if importedCount > 0 {
            stateIcon.image = UIImage(systemName: failedCount > 0 ? "exclamationmark.circle.fill" : "checkmark.circle.fill")
            stateIcon.tintColor = failedCount > 0 ? .systemOrange : Palette.brand
            statusLabel.text = ShareLocalization.format("share_received_count", importedCount)
            detailLabel.text = failedCount > 0
                ? ShareLocalization.format("share_partial_failure", failedCount)
                : ShareLocalization.text("share_saved")
            footnoteLabel.text = ShareLocalization.text("share_finish_hint")
        } else {
            stateIcon.image = UIImage(systemName: "xmark.circle.fill")
            stateIcon.tintColor = .systemRed
            statusLabel.text = ShareLocalization.text("share_import_failed")
            detailLabel.text = errorMessage ?? ShareLocalization.text("share_read_failed")
            footnoteLabel.text = ShareLocalization.text("share_retry_hint")
        }

        UIAccessibility.post(notification: .screenChanged, argument: statusLabel)
    }

    @objc private func finish() {
        extensionContext?.completeRequest(returningItems: [], completionHandler: nil)
    }
}

private extension UIFont {
    func withWeight(_ weight: UIFont.Weight) -> UIFont {
        UIFont.systemFont(ofSize: pointSize, weight: weight)
    }
}

private enum ShareAttachmentLoader {
    private static let fallbackTypeIdentifiers = [
        UTType.folder.identifier,
        UTType.fileURL.identifier,
        UTType.content.identifier,
        UTType.item.identifier,
        UTType.data.identifier,
    ]

    static func typeIdentifier(for provider: NSItemProvider) -> String? {
        provider.registeredTypeIdentifiers.first { identifier in
            UTType(identifier)?.conforms(to: .item) == true
        } ?? fallbackTypeIdentifiers.first { provider.hasItemConformingToTypeIdentifier($0) }
    }

    static func load(
        _ provider: NSItemProvider,
        writer: SharedImportBatchWriter,
        completion: @escaping (Bool) -> Void
    ) {
        guard let typeIdentifier = typeIdentifier(for: provider) else {
            completion(false)
            return
        }

        let gate = ShareAttachmentLoadGate(deadline: writer.deadline, completion: completion)
        let inPlaceProgress = provider.loadInPlaceFileRepresentation(forTypeIdentifier: typeIdentifier) { url, _, _ in
            guard gate.isOpen else { return }
            if let url, writer.copyItem(from: url, suggestedName: provider.suggestedName) {
                gate.finish(true)
                return
            }

            let fileProgress = provider.loadFileRepresentation(forTypeIdentifier: typeIdentifier) { url, _ in
                guard gate.isOpen else { return }
                if let url, writer.copyItem(from: url, suggestedName: provider.suggestedName) {
                    gate.finish(true)
                    return
                }
                gate.finish(false)
            }
            gate.track(fileProgress)
        }
        gate.track(inPlaceProgress)
    }
}

private final class ShareAttachmentLoadGate {
    private let lock = NSLock()
    private let completion: (Bool) -> Void
    private var progresses: [Progress] = []
    private var completed = false
    private var timeoutWorkItem: DispatchWorkItem?

    init(deadline: Date, completion: @escaping (Bool) -> Void) {
        self.completion = completion
        let workItem = DispatchWorkItem { [weak self] in
            self?.finish(false)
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

    func finish(_ succeeded: Bool) {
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
        completion(succeeded)
    }
}

private final class SharedImportBatchWriter {
    private static let appGroupIdentifier = "group.com.folderspan.FolderSpan"
    private static let importDirectoryName = "share-import"
    private static let maximumBytes: Int64 = 512 * 1024 * 1024
    private static let maximumEntries = 10_000
    private static let maximumDuration: TimeInterval = 5 * 60

    private let fileManager = FileManager.default
    private let lock = NSLock()
    private let stagingURL: URL
    private let pendingURL: URL
    private var reservedNames = Set<String>()
    private var reservedBytes: Int64 = 0
    private var reservedEntries = 0
    let deadline: Date

    var isExpired: Bool {
        Date() >= deadline
    }

    init?() {
        deadline = Date().addingTimeInterval(Self.maximumDuration)
        guard let groupURL = fileManager.containerURL(
            forSecurityApplicationGroupIdentifier: Self.appGroupIdentifier
        ) else {
            return nil
        }

        let importRoot = groupURL.appendingPathComponent(Self.importDirectoryName, isDirectory: true)
        let stagingRoot = importRoot.appendingPathComponent("staging", isDirectory: true)
        let pendingRoot = importRoot.appendingPathComponent("pending", isDirectory: true)
        let batchID = UUID().uuidString
        stagingURL = stagingRoot.appendingPathComponent(batchID, isDirectory: true)
        pendingURL = pendingRoot.appendingPathComponent(batchID, isDirectory: true)

        do {
            try fileManager.createDirectory(at: stagingRoot, withIntermediateDirectories: true)
            try fileManager.createDirectory(at: pendingRoot, withIntermediateDirectories: true)
            try fileManager.createDirectory(at: stagingURL, withIntermediateDirectories: true)
        } catch {
            NSLog("Share extension staging setup failed: %@", error.localizedDescription)
            return nil
        }
    }

    func copyItem(from sourceURL: URL, suggestedName: String?) -> Bool {
        let accessed = sourceURL.startAccessingSecurityScopedResource()
        defer {
            if accessed {
                sourceURL.stopAccessingSecurityScopedResource()
            }
        }
        guard let reservation = reserve(sourceURL: sourceURL) else {
            return false
        }
        let destinationURL = reserveDestination(
            sourceName: sourceURL.lastPathComponent,
            suggestedName: suggestedName
        )

        guard copyReservedItem(
            from: sourceURL,
            to: destinationURL,
            within: reservation
        ) else {
            try? fileManager.removeItem(at: destinationURL)
            return false
        }
        guard !isExpired,
              validateCopiedItem(destinationURL, within: reservation) else {
            try? fileManager.removeItem(at: destinationURL)
            return false
        }
        return true
    }

    func finish() -> Bool {
        guard !isExpired else { return false }
        do {
            try fileManager.moveItem(at: stagingURL, to: pendingURL)
            return true
        } catch {
            NSLog("Share extension finalize failed: %@", error.localizedDescription)
            return false
        }
    }

    func cancel() {
        try? fileManager.removeItem(at: stagingURL)
    }

    private func reserve(sourceURL: URL) -> (entries: Int, bytes: Int64)? {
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

    private func validateCopiedItem(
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

    private func copyReservedItem(
        from sourceURL: URL,
        to destinationURL: URL,
        within reservation: (entries: Int, bytes: Int64)
    ) -> Bool {
        ShareBoundedFileCopier.copy(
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
        guard let enumerator = fileManager.enumerator(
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

    private func reserveDestination(sourceName: String?, suggestedName: String?) -> URL {
        lock.lock()
        defer { lock.unlock() }

        let requestedName = sanitize(sourceName) ?? sanitize(suggestedName) ?? "shared-file"
        let requestedURL = URL(fileURLWithPath: requestedName)
        let baseName = requestedURL.deletingPathExtension().lastPathComponent
        let pathExtension = requestedURL.pathExtension
        var candidate = requestedName
        var suffix = 2

        while reservedNames.contains(candidate) || fileManager.fileExists(atPath: stagingURL.appendingPathComponent(candidate).path) {
            candidate = pathExtension.isEmpty
                ? "\(baseName)-\(suffix)"
                : "\(baseName)-\(suffix).\(pathExtension)"
            suffix += 1
        }

        reservedNames.insert(candidate)
        return stagingURL.appendingPathComponent(candidate)
    }

    private func sanitize(_ name: String?) -> String? {
        let trimmed = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !trimmed.isEmpty,
              trimmed != ".",
              trimmed != "..",
              trimmed.lengthOfBytes(using: .utf8) <= 255 else {
            return nil
        }
        let invalid = CharacterSet.controlCharacters.union(CharacterSet(charactersIn: "/\\:"))
        let cleaned = trimmed.unicodeScalars.map { invalid.contains($0) ? "-" : String($0) }.joined()
        guard !cleaned.isEmpty,
              cleaned != ".",
              cleaned != "..",
              cleaned.lengthOfBytes(using: .utf8) <= 255 else {
            return nil
        }
        return cleaned
    }
}

private enum ShareBoundedFileCopier {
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
