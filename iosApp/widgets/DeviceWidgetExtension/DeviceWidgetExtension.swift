import AppIntents
import UIKit
import SwiftUI
import WidgetKit

private let appGroupId = "group.app.filemanager.FileManager"
private let snapshotKey = "device_widget_snapshot_json"
private let themeKey = "device_widget_theme_json"
private let selectedTabKey = "device_widget_selected_tab"

private let widgetScheme = "app.filemanager"
private let widgetHost = "widget"
private let widgetKind = "DeviceWidget"
private let actionScan = "scan"
private let actionDevice = "device"
private let actionView = "view"

enum DeviceWidgetTab: Int {
    case connected = 0
    case unconnected = 1

    static func defaultTab(snapshot: DeviceWidgetSnapshot?) -> DeviceWidgetTab {
        let devices = snapshot?.devices ?? []
        if devices.contains(where: { $0.connectType == "Connect" }) {
            return .connected
        }
        return .unconnected
    }
}

@available(iOSApplicationExtension 17.0, *)
struct ShowConnectedDevicesIntent: AppIntent {
    static var title: LocalizedStringResource = "Show Connected Devices"
    static var openAppWhenRun: Bool = false

    func perform() async throws -> some IntentResult {
        DeviceWidgetSelectionStore.write(tab: .connected)
        WidgetCenter.shared.reloadTimelines(ofKind: widgetKind)
        return .result()
    }
}

@available(iOSApplicationExtension 17.0, *)
struct ShowUnconnectedDevicesIntent: AppIntent {
    static var title: LocalizedStringResource = "Show Unconnected Devices"
    static var openAppWhenRun: Bool = false

    func perform() async throws -> some IntentResult {
        DeviceWidgetSelectionStore.write(tab: .unconnected)
        WidgetCenter.shared.reloadTimelines(ofKind: widgetKind)
        return .result()
    }
}

private enum DeviceWidgetSelectionStore {
    static func read(snapshot: DeviceWidgetSnapshot?) -> DeviceWidgetTab {
        let defaults = UserDefaults(suiteName: appGroupId)
        if let raw = defaults?.object(forKey: selectedTabKey) as? NSNumber,
           let tab = DeviceWidgetTab(rawValue: raw.intValue) {
            return tab
        }
        return DeviceWidgetTab.defaultTab(snapshot: snapshot)
    }

    static func write(tab: DeviceWidgetTab) {
        let defaults = UserDefaults(suiteName: appGroupId)
        defaults?.set(tab.rawValue, forKey: selectedTabKey)
        defaults?.synchronize()
    }
}

@main
struct DeviceWidgetExtension: WidgetBundle {
    var body: some Widget {
        DeviceWidget()
    }
}

struct DeviceWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: widgetKind, provider: Provider()) { entry in
            DeviceWidgetView(entry: entry)
        }
        .configurationDisplayName("设备")
        .description("扫描与设备状态快捷入口")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
    }
}

struct Provider: TimelineProvider {
    func placeholder(in context: Context) -> Entry {
        Entry(date: Date(), snapshot: nil, selectedTab: .connected, theme: nil)
    }

    func getSnapshot(in context: Context, completion: @escaping (Entry) -> Void) {
        let snapshot = loadSnapshot()
        let theme = loadTheme()
        completion(Entry(date: Date(), snapshot: snapshot, selectedTab: DeviceWidgetSelectionStore.read(snapshot: snapshot), theme: theme))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<Entry>) -> Void) {
        let snapshot = loadSnapshot()
        let theme = loadTheme()
        let entry = Entry(date: Date(), snapshot: snapshot, selectedTab: DeviceWidgetSelectionStore.read(snapshot: snapshot), theme: theme)
        // System may coalesce updates; we keep a modest refresh interval.
        let next = Calendar.current.date(byAdding: .minute, value: 15, to: Date()) ?? Date().addingTimeInterval(900)
        completion(Timeline(entries: [entry], policy: .after(next)))
    }

    private func loadSnapshot() -> DeviceWidgetSnapshot? {
        let defaults = UserDefaults(suiteName: appGroupId)
        guard let raw = defaults?.string(forKey: snapshotKey) else { return nil }
        return try? JSONDecoder().decode(DeviceWidgetSnapshot.self, from: Data(raw.utf8))
    }

    private func loadTheme() -> DeviceWidgetThemeSnapshot? {
        let defaults = UserDefaults(suiteName: appGroupId)
        guard let raw = defaults?.string(forKey: themeKey) else { return nil }
        return try? JSONDecoder().decode(DeviceWidgetThemeSnapshot.self, from: Data(raw.utf8))
    }
}

struct Entry: TimelineEntry {
    let date: Date
    let snapshot: DeviceWidgetSnapshot?
    let selectedTab: DeviceWidgetTab
    let theme: DeviceWidgetThemeSnapshot?
}

struct DeviceWidgetView: View {
    let entry: Entry
    @Environment(\.colorScheme) private var systemColorScheme
    @Environment(\.widgetFamily) private var widgetFamily

    var body: some View {
        let devices = entry.snapshot?.devices ?? []
        let connected = devices.filter { $0.connectType == "Connect" }
        let unconnected = devices.filter { $0.connectType != "Connect" }
        let visibleDevices = entry.selectedTab == .connected ? connected : unconnected
        let colors = resolveWidgetColors(theme: entry.theme, systemScheme: systemColorScheme)
        let typography = resolveWidgetTypography(theme: entry.theme)
        let maxItems = maxDeviceCount(for: widgetFamily)
        let limited = limitDevices(visibleDevices, maxItems: maxItems)

        let content = VStack(alignment: .leading, spacing: 10) {
            header(
                connectedCount: connected.count,
                unconnectedCount: unconnected.count,
                selectedTab: entry.selectedTab,
                isScanning: entry.snapshot?.isScanning == true,
                colors: colors,
                typography: typography
            )

            deviceGrid(
                devices: limited.devices,
                overflowCount: limited.overflowCount,
                isConnectedSection: entry.selectedTab == .connected,
                colors: colors,
                typography: typography
            )
        }
        .padding(12)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)

        if #available(iOSApplicationExtension 17.0, *) {
            content
                .containerBackground(for: .widget) {
                    colors.background
                }
        } else {
            ZStack(alignment: .topLeading) {
                colors.background
                content
            }
        }
    }

    @ViewBuilder
    private func header(
        connectedCount: Int,
        unconnectedCount: Int,
        selectedTab: DeviceWidgetTab,
        isScanning: Bool,
        colors: WidgetColorScheme,
        typography: WidgetTypography
    ) -> some View {
        let totalCount = connectedCount + unconnectedCount
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("设备(\(totalCount))")
                        .font(.system(size: typography.bodyMedium, weight: .semibold))
                        .foregroundColor(colors.onSurface)
                    Text("已连接 \(connectedCount) · 未连接 \(unconnectedCount)")
                        .font(.system(size: typography.labelSmall))
                        .foregroundColor(colors.onSurfaceVariant)
                }

                Spacer(minLength: 0)

                scanChip(isScanning: isScanning, colors: colors, typography: typography)
            }

            HStack(spacing: 0) {
                tabChip(
                    title: "已连接",
                    count: connectedCount,
                    selected: selectedTab == .connected,
                    tab: .connected,
                    colors: colors,
                    typography: typography
                )
                tabChip(
                    title: "未连接",
                    count: unconnectedCount,
                    selected: selectedTab == .unconnected,
                    tab: .unconnected,
                    colors: colors,
                    typography: typography
                )
            }
            .padding(2)
            .background(colors.surfaceVariant)
            .clipShape(Capsule())
        }
    }

    @ViewBuilder
    private func deviceGrid(
        devices: [DeviceWidgetSnapshotDevice],
        overflowCount: Int,
        isConnectedSection: Bool,
        colors: WidgetColorScheme,
        typography: WidgetTypography
    ) -> some View {
        if devices.isEmpty && overflowCount == 0 {
            Text(isConnectedSection ? "暂无已连接设备" : "暂无未连接设备")
                .font(.system(size: typography.bodySmall))
                .foregroundColor(colors.onSurfaceVariant)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
        } else {
            let columns = [GridItem(.flexible()), GridItem(.flexible())]
            LazyVGrid(columns: columns, alignment: .leading, spacing: 8) {
                ForEach(devices) { device in
                    deviceTile(
                        device: device,
                        isConnectedSection: isConnectedSection,
                        colors: colors,
                        typography: typography
                    )
                }
                if overflowCount > 0 {
                    moreTile(
                        hiddenCount: overflowCount,
                        colors: colors,
                        typography: typography
                    )
                }
            }
        }
    }

    @ViewBuilder
    private func deviceTile(
        device: DeviceWidgetSnapshotDevice,
        isConnectedSection: Bool,
        colors: WidgetColorScheme,
        typography: WidgetTypography
    ) -> some View {
        let cardColors = deviceCardColors(connectType: device.connectType, colors: colors)
        let background = RoundedRectangle(cornerRadius: 12, style: .continuous)
            .fill(cardColors.background)
        let iconSize = max(typography.bodyMedium, 18)

        if isConnectedSection {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    deviceTypeIcon(type: device.type, tint: cardColors.content, size: iconSize)
                    Link(device.name, destination: deviceURL(deviceId: device.id, verb: "open"))
                        .font(.system(size: typography.bodyMedium, weight: .semibold))
                        .foregroundColor(cardColors.content)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                    Link("断开", destination: deviceURL(deviceId: device.id, verb: "disconnect"))
                        .font(.system(size: typography.labelSmall, weight: .semibold))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(colors.secondaryContainer)
                        .foregroundColor(colors.onSecondaryContainer)
                        .clipShape(Capsule())
                }

                Text(statusLabel(connectType: device.connectType))
                    .font(.system(size: typography.labelSmall))
                    .foregroundColor(cardColors.secondary)
                    .lineLimit(1)
            }
            .padding(10)
            .background(background)
        } else {
            let verb = verbForUnconnected(connectType: device.connectType)
            Link(destination: deviceURL(deviceId: device.id, verb: verb)) {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 6) {
                        deviceTypeIcon(type: device.type, tint: cardColors.content, size: iconSize)
                        Text(device.name)
                            .font(.system(size: typography.bodyMedium, weight: .semibold))
                            .foregroundColor(cardColors.content)
                            .lineLimit(1)
                    }
                    Text(statusLabel(connectType: device.connectType))
                        .font(.system(size: typography.labelSmall))
                        .foregroundColor(cardColors.secondary)
                        .lineLimit(1)
                }
                .padding(10)
                .background(background)
            }
        }
    }

    @ViewBuilder
    private func moreTile(
        hiddenCount: Int,
        colors: WidgetColorScheme,
        typography: WidgetTypography
    ) -> some View {
        let background = RoundedRectangle(cornerRadius: 12, style: .continuous)
            .fill(colors.surfaceVariant)
        Link(destination: openAppURL()) {
            VStack(spacing: 6) {
                Text("查看更多")
                    .font(.system(size: typography.bodyMedium, weight: .semibold))
                    .foregroundColor(colors.onSurfaceVariant)
                Text("还有\(hiddenCount)台")
                    .font(.system(size: typography.labelSmall))
                    .foregroundColor(colors.onSurfaceVariant)
            }
            .frame(maxWidth: .infinity)
            .padding(10)
            .background(background)
        }
    }

    @ViewBuilder
    private func tabChip(
        title: String,
        count: Int,
        selected: Bool,
        tab: DeviceWidgetTab,
        colors: WidgetColorScheme,
        typography: WidgetTypography
    ) -> some View {
        let label = Text("\(title)(\(count))")
            .font(.system(size: typography.labelMedium, weight: .semibold))
            .lineLimit(1)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .foregroundColor(selected ? colors.onPrimaryContainer : colors.onSurfaceVariant)
            .background(selected ? colors.primaryContainer : Color.clear)
            .clipShape(Capsule())

        if #available(iOSApplicationExtension 17.0, *) {
            if tab == .connected {
                Button(intent: ShowConnectedDevicesIntent()) { label }
                    .buttonStyle(.plain)
            } else {
                Button(intent: ShowUnconnectedDevicesIntent()) { label }
                    .buttonStyle(.plain)
            }
        } else {
            Link(destination: tabURL(tab: tab)) { label }
        }
    }

    @ViewBuilder
    private func scanChip(
        isScanning: Bool,
        colors: WidgetColorScheme,
        typography: WidgetTypography
    ) -> some View {
        if isScanning {
            Text("扫描中")
                .font(.system(size: typography.labelMedium, weight: .semibold))
                .foregroundColor(colors.onSurfaceVariant)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(colors.surfaceVariant)
                .clipShape(Capsule())
        } else {
            Link(destination: scanURL()) {
                Text("扫描")
                    .font(.system(size: typography.labelMedium, weight: .semibold))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(colors.primaryContainer)
                    .foregroundColor(colors.onPrimaryContainer)
                    .clipShape(Capsule())
            }
        }
    }

    private func statusLabel(connectType: String) -> String {
        switch connectType {
        case "UnConnect": return "未连接"
        case "Fail": return "连接失败"
        case "Loading": return "连接中"
        case "New": return "新"
        case "Rejected": return "拒绝连接"
        case "Connect": return "已连接"
        default: return connectType
        }
    }

    @ViewBuilder
    private func deviceTypeIcon(type: String, tint: Color, size: CGFloat) -> some View {
        Image(systemName: deviceTypeSymbolName(type: type))
            .font(.system(size: size, weight: .semibold))
            .foregroundColor(tint)
            .frame(width: size + 2, height: size + 2, alignment: .center)
    }

    private func deviceTypeSymbolName(type: String) -> String {
        switch type {
        case "Android": return "phone"
        case "IOS": return "iphone"
        case "JVM": return "desktopcomputer"
        case "JS": return "chevron.left.slash.chevron.right"
        default: return "questionmark.circle"
        }
    }

    private func resolveWidgetColors(
        theme: DeviceWidgetThemeSnapshot?,
        systemScheme: ColorScheme
    ) -> WidgetColorScheme {
        guard let theme else { return WidgetColorScheme.fallback() }
        let useDark: Bool
        switch theme.themeMode {
        case "Light":
            useDark = false
        case "Dark":
            useDark = true
        default:
            useDark = systemScheme == .dark
        }
        let scheme = useDark ? theme.dark : theme.light
        return WidgetColorScheme(scheme: scheme)
    }

    private func resolveWidgetTypography(theme: DeviceWidgetThemeSnapshot?) -> WidgetTypography {
        WidgetTypography(snapshot: theme?.typography)
    }

    private func deviceCardColors(
        connectType: String,
        colors: WidgetColorScheme
    ) -> DeviceWidgetCardColors {
        switch connectType {
        case "Connect":
            return DeviceWidgetCardColors(
                background: colors.primaryContainer,
                content: colors.onPrimaryContainer,
                secondary: colors.onPrimaryContainer
            )
        case "Loading":
            return DeviceWidgetCardColors(
                background: colors.tertiaryContainer,
                content: colors.onTertiaryContainer,
                secondary: colors.onTertiaryContainer
            )
        case "Fail", "Rejected":
            return DeviceWidgetCardColors(
                background: colors.errorContainer,
                content: colors.onErrorContainer,
                secondary: colors.onErrorContainer
            )
        case "New":
            return DeviceWidgetCardColors(
                background: colors.secondaryContainer,
                content: colors.onSecondaryContainer,
                secondary: colors.onSecondaryContainer
            )
        default:
            return DeviceWidgetCardColors(
                background: colors.surfaceVariant,
                content: colors.onSurface,
                secondary: colors.onSurfaceVariant
            )
        }
    }

    private func verbForUnconnected(connectType: String) -> String {
        switch connectType {
        case "New": return "new"
        case "Loading": return "cancel"
        default: return "connect"
        }
    }

    private func maxDeviceCount(for family: WidgetFamily) -> Int {
        switch family {
        case .systemSmall: return 2
        case .systemMedium: return 4
        case .systemLarge: return 6
        default: return 4
        }
    }

    private func limitDevices(
        _ devices: [DeviceWidgetSnapshotDevice],
        maxItems: Int
    ) -> (devices: [DeviceWidgetSnapshotDevice], overflowCount: Int) {
        guard maxItems > 0 else { return ([], devices.count) }
        if devices.count > maxItems {
            let visible = Array(devices.prefix(maxItems - 1))
            return (visible, devices.count - visible.count)
        }
        return (Array(devices.prefix(maxItems)), 0)
    }

    private func openAppURL() -> URL {
        URL(string: "\(widgetScheme)://\(widgetHost)")!
    }

    private func scanURL() -> URL {
        var components = URLComponents()
        components.scheme = widgetScheme
        components.host = widgetHost
        components.queryItems = [
            URLQueryItem(name: "action", value: actionScan),
        ]
        return components.url!
    }

    private func tabURL(tab: DeviceWidgetTab) -> URL {
        var components = URLComponents()
        components.scheme = widgetScheme
        components.host = widgetHost
        components.queryItems = [
            URLQueryItem(name: "action", value: actionView),
            URLQueryItem(name: "tab", value: tab == .unconnected ? "unconnected" : "connected"),
        ]
        return components.url!
    }

    private func deviceURL(deviceId: String, verb: String) -> URL {
        var components = URLComponents()
        components.scheme = widgetScheme
        components.host = widgetHost
        components.queryItems = [
            URLQueryItem(name: "action", value: actionDevice),
            URLQueryItem(name: "verb", value: verb),
            URLQueryItem(name: "deviceId", value: deviceId),
        ]
        return components.url!
    }
}

private struct WidgetColorScheme {
    let background: Color
    let surface: Color
    let onSurface: Color
    let surfaceVariant: Color
    let onSurfaceVariant: Color
    let primaryContainer: Color
    let onPrimaryContainer: Color
    let secondaryContainer: Color
    let onSecondaryContainer: Color
    let tertiaryContainer: Color
    let onTertiaryContainer: Color
    let errorContainer: Color
    let onErrorContainer: Color

    init(scheme: SerializableColorScheme) {
        background = colorFromArgb(scheme.background)
        surface = colorFromArgb(scheme.surface)
        onSurface = colorFromArgb(scheme.onSurface)
        surfaceVariant = colorFromArgb(scheme.surfaceVariant)
        onSurfaceVariant = colorFromArgb(scheme.onSurfaceVariant)
        primaryContainer = colorFromArgb(scheme.primaryContainer)
        onPrimaryContainer = colorFromArgb(scheme.onPrimaryContainer)
        secondaryContainer = colorFromArgb(scheme.secondaryContainer)
        onSecondaryContainer = colorFromArgb(scheme.onSecondaryContainer)
        tertiaryContainer = colorFromArgb(scheme.tertiaryContainer)
        onTertiaryContainer = colorFromArgb(scheme.onTertiaryContainer)
        errorContainer = colorFromArgb(scheme.errorContainer)
        onErrorContainer = colorFromArgb(scheme.onErrorContainer)
    }

    static func fallback() -> WidgetColorScheme {
        WidgetColorScheme(
            background: Color(UIColor.systemBackground),
            surface: Color(UIColor.systemBackground),
            onSurface: Color.primary,
            surfaceVariant: Color(UIColor.secondarySystemBackground),
            onSurfaceVariant: Color.secondary,
            primaryContainer: Color(UIColor.secondarySystemBackground),
            onPrimaryContainer: Color.primary,
            secondaryContainer: Color(UIColor.tertiarySystemFill),
            onSecondaryContainer: Color.primary,
            tertiaryContainer: Color(UIColor.tertiarySystemFill),
            onTertiaryContainer: Color.primary,
            errorContainer: Color(UIColor.systemRed.withAlphaComponent(0.15)),
            onErrorContainer: Color(UIColor.systemRed)
        )
    }

    private init(
        background: Color,
        surface: Color,
        onSurface: Color,
        surfaceVariant: Color,
        onSurfaceVariant: Color,
        primaryContainer: Color,
        onPrimaryContainer: Color,
        secondaryContainer: Color,
        onSecondaryContainer: Color,
        tertiaryContainer: Color,
        onTertiaryContainer: Color,
        errorContainer: Color,
        onErrorContainer: Color
    ) {
        self.background = background
        self.surface = surface
        self.onSurface = onSurface
        self.surfaceVariant = surfaceVariant
        self.onSurfaceVariant = onSurfaceVariant
        self.primaryContainer = primaryContainer
        self.onPrimaryContainer = onPrimaryContainer
        self.secondaryContainer = secondaryContainer
        self.onSecondaryContainer = onSecondaryContainer
        self.tertiaryContainer = tertiaryContainer
        self.onTertiaryContainer = onTertiaryContainer
        self.errorContainer = errorContainer
        self.onErrorContainer = onErrorContainer
    }
}

private struct DeviceWidgetCardColors {
    let background: Color
    let content: Color
    let secondary: Color
}

private struct WidgetTypography {
    let labelSmall: CGFloat
    let labelMedium: CGFloat
    let bodySmall: CGFloat
    let bodyMedium: CGFloat

    init(snapshot: DeviceWidgetTypographySnapshot?) {
        let fallback = WidgetTypography.fallback()
        labelSmall = resolveFontSize(snapshot?.labelSmallSp, fallback: fallback.labelSmall)
        labelMedium = resolveFontSize(snapshot?.labelMediumSp, fallback: fallback.labelMedium)
        bodySmall = resolveFontSize(snapshot?.bodySmallSp, fallback: fallback.bodySmall)
        bodyMedium = resolveFontSize(snapshot?.bodyMediumSp, fallback: fallback.bodyMedium)
    }

    static func fallback() -> WidgetTypography {
        WidgetTypography(
            labelSmall: 12,
            labelMedium: 12,
            bodySmall: 13,
            bodyMedium: 15
        )
    }

    private init(
        labelSmall: CGFloat,
        labelMedium: CGFloat,
        bodySmall: CGFloat,
        bodyMedium: CGFloat
    ) {
        self.labelSmall = labelSmall
        self.labelMedium = labelMedium
        self.bodySmall = bodySmall
        self.bodyMedium = bodyMedium
    }
}

private func resolveFontSize(_ value: Double?, fallback: CGFloat) -> CGFloat {
    guard let value, value.isFinite, value > 0 else { return fallback }
    return CGFloat(value)
}

private func colorFromArgb(_ value: Int64) -> Color {
    let argb = UInt32(bitPattern: Int32(truncatingIfNeeded: value))
    let alpha = CGFloat((argb >> 24) & 0xFF) / 255.0
    let red = CGFloat((argb >> 16) & 0xFF) / 255.0
    let green = CGFloat((argb >> 8) & 0xFF) / 255.0
    let blue = CGFloat(argb & 0xFF) / 255.0
    return Color(UIColor(red: red, green: green, blue: blue, alpha: alpha))
}

struct DeviceWidgetSnapshot: Codable {
    let updatedAtEpochMs: Int64
    let isScanning: Bool
    let devices: [DeviceWidgetSnapshotDevice]
}

struct DeviceWidgetSnapshotDevice: Codable, Identifiable {
    let id: String
    let name: String
    let pathSeparator: String
    let host: String
    let port: Int
    let type: String
    let connectType: String
}

struct DeviceWidgetThemeSnapshot: Codable {
    let updatedAtEpochMs: Int64
    let themeMode: String
    let light: SerializableColorScheme
    let dark: SerializableColorScheme
    let typography: DeviceWidgetTypographySnapshot?
}

struct DeviceWidgetTypographySnapshot: Codable {
    let labelSmallSp: Double
    let labelMediumSp: Double
    let bodySmallSp: Double
    let bodyMediumSp: Double
}

struct SerializableColorScheme: Codable {
    let primary: Int64
    let onPrimary: Int64
    let primaryContainer: Int64
    let onPrimaryContainer: Int64
    let secondary: Int64
    let onSecondary: Int64
    let secondaryContainer: Int64
    let onSecondaryContainer: Int64
    let tertiary: Int64
    let onTertiary: Int64
    let tertiaryContainer: Int64
    let onTertiaryContainer: Int64
    let error: Int64
    let onError: Int64
    let errorContainer: Int64
    let onErrorContainer: Int64
    let background: Int64
    let onBackground: Int64
    let surface: Int64
    let onSurface: Int64
    let surfaceVariant: Int64
    let onSurfaceVariant: Int64
    let outline: Int64
    let outlineVariant: Int64
    let scrim: Int64
    let inverseSurface: Int64
    let inverseOnSurface: Int64
    let inversePrimary: Int64
    let surfaceDim: Int64
    let surfaceBright: Int64
    let surfaceContainerLowest: Int64
    let surfaceContainerLow: Int64
    let surfaceContainer: Int64
    let surfaceContainerHigh: Int64
    let surfaceContainerHighest: Int64
}
