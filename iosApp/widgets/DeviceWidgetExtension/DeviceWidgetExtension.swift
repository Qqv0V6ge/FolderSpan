import AppIntents
import UIKit
import SwiftUI
import WidgetKit

private let appGroupId = "group.app.filemanager.FileManager"
private let snapshotKey = "device_widget_snapshot_json"
private let selectedTabKey = "device_widget_selected_tab"

private let widgetScheme = "app.filemanager"
private let widgetHost = "widget"
private let widgetKind = "DeviceWidget"
private let actionScan = "scan"
private let actionDevice = "device"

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
        Entry(date: Date(), snapshot: nil, selectedTab: .connected)
    }

    func getSnapshot(in context: Context, completion: @escaping (Entry) -> Void) {
        let snapshot = loadSnapshot()
        completion(Entry(date: Date(), snapshot: snapshot, selectedTab: DeviceWidgetSelectionStore.read(snapshot: snapshot)))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<Entry>) -> Void) {
        let snapshot = loadSnapshot()
        let entry = Entry(date: Date(), snapshot: snapshot, selectedTab: DeviceWidgetSelectionStore.read(snapshot: snapshot))
        // System may coalesce updates; we keep a modest refresh interval.
        let next = Calendar.current.date(byAdding: .minute, value: 15, to: Date()) ?? Date().addingTimeInterval(900)
        completion(Timeline(entries: [entry], policy: .after(next)))
    }

    private func loadSnapshot() -> DeviceWidgetSnapshot? {
        let defaults = UserDefaults(suiteName: appGroupId)
        guard let raw = defaults?.string(forKey: snapshotKey) else { return nil }
        return try? JSONDecoder().decode(DeviceWidgetSnapshot.self, from: Data(raw.utf8))
    }
}

struct Entry: TimelineEntry {
    let date: Date
    let snapshot: DeviceWidgetSnapshot?
    let selectedTab: DeviceWidgetTab
}

struct DeviceWidgetView: View {
    let entry: Entry

    var body: some View {
        let devices = entry.snapshot?.devices ?? []
        let connected = devices.filter { $0.connectType == "Connect" }
        let unconnected = devices.filter { $0.connectType != "Connect" }
        let visibleDevices = entry.selectedTab == .connected ? connected : unconnected

        let content = VStack(alignment: .leading, spacing: 10) {
            header(
                connectedCount: connected.count,
                unconnectedCount: unconnected.count,
                selectedTab: entry.selectedTab,
                isScanning: entry.snapshot?.isScanning == true
            )

            deviceGrid(
                devices: visibleDevices,
                isConnectedSection: entry.selectedTab == .connected
            )
        }
        .padding(12)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)

        if #available(iOSApplicationExtension 17.0, *) {
            content
                .containerBackground(for: .widget) {
                    Color(UIColor.systemBackground)
                }
        } else {
            ZStack(alignment: .topLeading) {
                Color(UIColor.systemBackground)
                content
            }
        }
    }

    @ViewBuilder
    private func header(
        connectedCount: Int,
        unconnectedCount: Int,
        selectedTab: DeviceWidgetTab,
        isScanning: Bool
    ) -> some View {
        HStack(spacing: 8) {
            HStack(spacing: 0) {
                tabChip(
                    title: "已连接",
                    count: connectedCount,
                    selected: selectedTab == .connected,
                    tab: .connected
                )
                tabChip(
                    title: "未连接",
                    count: unconnectedCount,
                    selected: selectedTab == .unconnected,
                    tab: .unconnected
                )
            }
            .padding(2)
            .background(Color(UIColor.tertiarySystemFill))
            .clipShape(Capsule())

            Spacer(minLength: 0)

            scanChip(isScanning: isScanning)
        }
    }

    @ViewBuilder
    private func deviceGrid(devices: [DeviceWidgetSnapshotDevice], isConnectedSection: Bool) -> some View {
        if devices.isEmpty {
            Text(isConnectedSection ? "暂无已连接设备" : "暂无未连接设备")
                .font(.footnote)
                .foregroundColor(.secondary)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
        } else {
            let columns = [GridItem(.flexible()), GridItem(.flexible())]
            LazyVGrid(columns: columns, alignment: .leading, spacing: 8) {
                ForEach(devices) { device in
                    deviceTile(device: device, isConnectedSection: isConnectedSection)
                }
            }
        }
    }

    @ViewBuilder
    private func deviceTile(device: DeviceWidgetSnapshotDevice, isConnectedSection: Bool) -> some View {
        let background = RoundedRectangle(cornerRadius: 12, style: .continuous)
            .fill(Color(UIColor.secondarySystemBackground))

        if isConnectedSection {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    Link(device.name, destination: deviceURL(deviceId: device.id, verb: "open"))
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                    Spacer(minLength: 0)
                    Link("断开", destination: deviceURL(deviceId: device.id, verb: "disconnect"))
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Color(UIColor.tertiarySystemFill))
                        .clipShape(Capsule())
                }

                Text(statusLabel(connectType: device.connectType))
                    .font(.caption)
                    .foregroundColor(.secondary)
                    .lineLimit(1)
            }
            .padding(10)
            .background(background)
        } else {
            let verb = verbForUnconnected(connectType: device.connectType)
            Link(destination: deviceURL(deviceId: device.id, verb: verb)) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(device.name)
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                    Text(statusLabel(connectType: device.connectType))
                        .font(.caption)
                        .foregroundColor(.secondary)
                        .lineLimit(1)
                }
                .padding(10)
                .background(background)
            }
        }
    }

    @ViewBuilder
    private func tabChip(title: String, count: Int, selected: Bool, tab: DeviceWidgetTab) -> some View {
        let label = Text("\(title)(\(count))")
            .font(.caption.weight(.semibold))
            .lineLimit(1)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .foregroundColor(selected ? .primary : .secondary)
            .background(selected ? Color(UIColor.secondarySystemBackground) : Color.clear)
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
            label
        }
    }

    @ViewBuilder
    private func scanChip(isScanning: Bool) -> some View {
        if isScanning {
            Text("扫描中")
                .font(.caption.weight(.semibold))
                .foregroundColor(.secondary)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(Color(UIColor.tertiarySystemFill))
                .clipShape(Capsule())
        } else {
            Link(destination: scanURL()) {
                Text("扫描")
                    .font(.caption.weight(.semibold))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(UIColor.tertiarySystemFill))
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

    private func verbForUnconnected(connectType: String) -> String {
        switch connectType {
        case "New": return "new"
        case "Loading": return "cancel"
        default: return "connect"
        }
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
