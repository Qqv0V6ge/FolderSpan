import UIKit
import UniformTypeIdentifiers

final class ShareViewController: UIViewController {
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

    private let brandLabel = UILabel()
    private let stateIconContainer = UIView()
    private let stateIcon = UIImageView()
    private let statusLabel = UILabel()
    private let detailLabel = UILabel()
    private let activityIndicator = UIActivityIndicatorView(style: .medium)
    private let destinationCard = UIView()
    private let destinationIcon = UIImageView()
    private let destinationTitleLabel = UILabel()
    private let destinationValueLabel = UILabel()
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

        brandLabel.font = .preferredFont(forTextStyle: .subheadline).withWeight(.semibold)
        brandLabel.textColor = Palette.brand
        brandLabel.text = "FolderSpan"
        brandLabel.textAlignment = .center
        brandLabel.adjustsFontForContentSizeCategory = true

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
        statusLabel.text = "正在导入文件"
        statusLabel.textAlignment = .center
        statusLabel.adjustsFontForContentSizeCategory = true

        detailLabel.font = .preferredFont(forTextStyle: .subheadline)
        detailLabel.textColor = .secondaryLabel
        detailLabel.numberOfLines = 0
        detailLabel.textAlignment = .center
        detailLabel.text = "正在读取所选文件"
        detailLabel.adjustsFontForContentSizeCategory = true

        configureDestinationCard()

        var buttonConfiguration = UIButton.Configuration.filled()
        buttonConfiguration.title = "完成"
        buttonConfiguration.baseBackgroundColor = Palette.brand
        buttonConfiguration.baseForegroundColor = .white
        buttonConfiguration.cornerStyle = .large
        buttonConfiguration.contentInsets = NSDirectionalEdgeInsets(top: 15, leading: 24, bottom: 15, trailing: 24)
        doneButton.configuration = buttonConfiguration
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
            brandLabel,
            stateIconContainer,
            statusLabel,
            detailLabel,
            destinationCard,
            doneButton,
            footnoteLabel,
        ])
        stack.axis = .vertical
        stack.alignment = .center
        stack.spacing = 12
        stack.setCustomSpacing(28, after: brandLabel)
        stack.setCustomSpacing(24, after: stateIconContainer)
        stack.setCustomSpacing(8, after: statusLabel)
        stack.setCustomSpacing(24, after: detailLabel)
        stack.setCustomSpacing(20, after: destinationCard)
        stack.setCustomSpacing(12, after: doneButton)
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)

        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor, constant: 28),
            stack.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -28),
            stack.centerYAnchor.constraint(equalTo: view.safeAreaLayoutGuide.centerYAnchor, constant: -8),
            stack.topAnchor.constraint(greaterThanOrEqualTo: view.safeAreaLayoutGuide.topAnchor, constant: 32),
            stack.bottomAnchor.constraint(lessThanOrEqualTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -24),
            detailLabel.widthAnchor.constraint(equalTo: stack.widthAnchor),
            destinationCard.widthAnchor.constraint(equalTo: stack.widthAnchor),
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

    private func configureDestinationCard() {
        destinationCard.backgroundColor = Palette.brandSurface
        destinationCard.layer.cornerRadius = 18
        destinationCard.layer.cornerCurve = .continuous
        destinationCard.isHidden = true

        destinationIcon.image = UIImage(systemName: "folder.fill")
        destinationIcon.tintColor = Palette.brand
        destinationIcon.contentMode = .scaleAspectFit
        destinationIcon.setContentHuggingPriority(.required, for: .horizontal)

        destinationTitleLabel.font = .preferredFont(forTextStyle: .caption1).withWeight(.medium)
        destinationTitleLabel.textColor = .secondaryLabel
        destinationTitleLabel.text = "保存位置"
        destinationTitleLabel.adjustsFontForContentSizeCategory = true

        destinationValueLabel.font = .preferredFont(forTextStyle: .body).withWeight(.semibold)
        destinationValueLabel.textColor = .label
        destinationValueLabel.text = "open://  收件箱"
        destinationValueLabel.adjustsFontForContentSizeCategory = true

        let labels = UIStackView(arrangedSubviews: [destinationTitleLabel, destinationValueLabel])
        labels.axis = .vertical
        labels.spacing = 3

        let row = UIStackView(arrangedSubviews: [destinationIcon, labels])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = 14
        row.translatesAutoresizingMaskIntoConstraints = false
        destinationCard.addSubview(row)

        NSLayoutConstraint.activate([
            destinationIcon.widthAnchor.constraint(equalToConstant: 28),
            destinationIcon.heightAnchor.constraint(equalToConstant: 28),
            row.leadingAnchor.constraint(equalTo: destinationCard.leadingAnchor, constant: 18),
            row.trailingAnchor.constraint(equalTo: destinationCard.trailingAnchor, constant: -18),
            row.topAnchor.constraint(equalTo: destinationCard.topAnchor, constant: 16),
            row.bottomAnchor.constraint(equalTo: destinationCard.bottomAnchor, constant: -16),
        ])
    }

    private func importAttachments() {
        let providers = extensionContext?.inputItems
            .compactMap { $0 as? NSExtensionItem }
            .flatMap { $0.attachments ?? [] }
            .filter { ShareAttachmentLoader.typeIdentifier(for: $0) != nil } ?? []

        guard !providers.isEmpty else {
            showResult(importedCount: 0, failedCount: 0, errorMessage: "没有找到可导入的文件")
            return
        }

        detailLabel.text = "正在读取 \(providers.count) 个文件"
        guard let writer = SharedImportBatchWriter() else {
            showResult(importedCount: 0, failedCount: providers.count, errorMessage: "无法访问共享存储，请检查 App Group 配置")
            return
        }

        let group = DispatchGroup()
        let resultLock = NSLock()
        var importedCount = 0
        var failedCount = 0

        providers.forEach { provider in
            group.enter()
            ShareAttachmentLoader.load(provider, writer: writer) { succeeded in
                resultLock.lock()
                if succeeded {
                    importedCount += 1
                } else {
                    failedCount += 1
                }
                resultLock.unlock()
                group.leave()
            }
        }

        group.notify(queue: .global(qos: .userInitiated)) { [weak self] in
            let finalized = importedCount > 0 && writer.finish()
            if !finalized {
                writer.cancel()
            }
            DispatchQueue.main.async {
                self?.showResult(
                    importedCount: finalized ? importedCount : 0,
                    failedCount: finalized ? failedCount : providers.count,
                    errorMessage: finalized ? nil : "文件暂存失败"
                )
            }
        }
    }

    private func showResult(importedCount: Int, failedCount: Int, errorMessage: String?) {
        activityIndicator.stopAnimating()
        stateIcon.isHidden = false
        doneButton.isHidden = false
        footnoteLabel.isHidden = false

        if importedCount > 0 {
            stateIcon.image = UIImage(systemName: failedCount > 0 ? "exclamationmark.circle.fill" : "checkmark.circle.fill")
            stateIcon.tintColor = failedCount > 0 ? .systemOrange : Palette.brand
            destinationCard.isHidden = false
            statusLabel.text = "已接收 \(importedCount) 个文件"
            detailLabel.text = failedCount > 0
                ? "另有 \(failedCount) 个文件读取失败，其余文件已安全保存。"
                : "文件已安全保存，打开 FolderSpan 后即可查看。"
            footnoteLabel.text = "点击“完成”返回，然后打开 FolderSpan。"
        } else {
            stateIcon.image = UIImage(systemName: "xmark.circle.fill")
            stateIcon.tintColor = .systemRed
            destinationCard.isHidden = true
            statusLabel.text = "导入失败"
            detailLabel.text = errorMessage ?? "无法读取所选文件"
            footnoteLabel.text = "请返回后重新选择文件再试。"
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

        provider.loadInPlaceFileRepresentation(forTypeIdentifier: typeIdentifier) { url, _, _ in
            if let url, writer.copyItem(from: url, suggestedName: provider.suggestedName) {
                completion(true)
                return
            }

            provider.loadFileRepresentation(forTypeIdentifier: typeIdentifier) { url, _ in
                if let url, writer.copyItem(from: url, suggestedName: provider.suggestedName) {
                    completion(true)
                    return
                }

                provider.loadDataRepresentation(forTypeIdentifier: typeIdentifier) { data, _ in
                    completion(writer.write(data: data, suggestedName: provider.suggestedName))
                }
            }
        }
    }
}

private final class SharedImportBatchWriter {
    private static let appGroupIdentifier = "group.com.folderspan.FolderSpan"
    private static let importDirectoryName = "share-import"

    private let fileManager = FileManager.default
    private let lock = NSLock()
    private let stagingURL: URL
    private let pendingURL: URL
    private var reservedNames = Set<String>()

    init?() {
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
        let destinationURL = reserveDestination(
            sourceName: sourceURL.lastPathComponent,
            suggestedName: suggestedName
        )
        let accessed = sourceURL.startAccessingSecurityScopedResource()
        defer {
            if accessed {
                sourceURL.stopAccessingSecurityScopedResource()
            }
        }

        do {
            try fileManager.copyItem(at: sourceURL, to: destinationURL)
            return true
        } catch {
            NSLog("Share extension copy failed for %@: %@", sourceURL.path, error.localizedDescription)
            return false
        }
    }

    func write(data: Data?, suggestedName: String?) -> Bool {
        guard let data else { return false }
        let destinationURL = reserveDestination(sourceName: nil, suggestedName: suggestedName)
        do {
            try data.write(to: destinationURL, options: .atomic)
            return true
        } catch {
            NSLog("Share extension data write failed: %@", error.localizedDescription)
            return false
        }
    }

    func finish() -> Bool {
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
        guard !trimmed.isEmpty else { return nil }
        let invalid = CharacterSet.controlCharacters.union(CharacterSet(charactersIn: "/:"))
        let cleaned = trimmed.unicodeScalars.map { invalid.contains($0) ? "-" : String($0) }.joined()
        return cleaned.isEmpty ? nil : cleaned
    }
}
