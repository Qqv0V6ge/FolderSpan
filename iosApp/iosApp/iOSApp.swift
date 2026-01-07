import SwiftUI
import UIKit
import UserNotifications
import ComposeApp
import WidgetKit

private let deviceWidgetKind = "DeviceWidget"
private let deviceWidgetSnapshotKey = "device_widget_snapshot_json"
private let deviceWidgetThemeKey = "device_widget_theme_json"
private let deviceWidgetAppGroupId = "group.app.filemanager.FileManager"

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) var appDelegate

    var body: some Scene {
        WindowGroup {
            ContentView()
                .onAppear {
                    appDelegate.handlePendingShortcut()
                }
        }
    }
}

class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    private var pendingShortcutItem: UIApplicationShortcutItem?

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        DeviceWidgetTimelineReloader.shared.start()
        if let shortcutItem = launchOptions?[.shortcutItem] as? UIApplicationShortcutItem {
            pendingShortcutItem = shortcutItem
        }
        return true
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        if #available(iOS 14.0, *) {
            completionHandler([.banner, .list, .sound, .badge])
        } else {
            completionHandler([.alert, .sound, .badge])
        }
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let userInfo = response.notification.request.content.userInfo
        let actionId = response.actionIdentifier
        var payload: [String: String] = [:]
        for (key, value) in userInfo {
            let keyString = (key as? String) ?? String(describing: key)
            let valueString = (value as? String) ?? String(describing: value)
            payload[keyString] = valueString
        }
        if actionId == UNNotificationDefaultActionIdentifier {
            payload["notification_action_id"] = "default"
        } else if actionId != UNNotificationDismissActionIdentifier {
            payload["notification_action_id"] = actionId
        }
        NotificationClickBridgeKt.handleNotificationClick(payload: payload)
        completionHandler()
    }

    func application(
        _ application: UIApplication,
        performActionFor shortcutItem: UIApplicationShortcutItem,
        completionHandler: @escaping (Bool) -> Void
    ) {
        let handled = QuickActionHandlerKt.handleQuickAction(type: shortcutItem.type)
        completionHandler(handled)
    }

    func handlePendingShortcut() {
        guard let shortcutItem = pendingShortcutItem else { return }
        pendingShortcutItem = nil
        _ = QuickActionHandlerKt.handleQuickAction(type: shortcutItem.type)
    }

    func applicationDidEnterBackground(_ application: UIApplication) {
        WidgetCenter.shared.reloadTimelines(ofKind: deviceWidgetKind)
    }
}

final class DeviceWidgetTimelineReloader {
    static let shared = DeviceWidgetTimelineReloader()

    private let defaults: UserDefaults
    private var lastSnapshot: String?
    private var lastTheme: String?
    private var scheduledReload: DispatchWorkItem?

    private init() {
        defaults = UserDefaults(suiteName: deviceWidgetAppGroupId) ?? .standard
        lastSnapshot = defaults.string(forKey: deviceWidgetSnapshotKey)
        lastTheme = defaults.string(forKey: deviceWidgetThemeKey)
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(onDefaultsChanged),
            name: UserDefaults.didChangeNotification,
            object: nil
        )
    }

    func start() {}

    @objc private func onDefaultsChanged() {
        let snapshot = defaults.string(forKey: deviceWidgetSnapshotKey)
        let theme = defaults.string(forKey: deviceWidgetThemeKey)
        guard snapshot != lastSnapshot || theme != lastTheme else { return }
        lastSnapshot = snapshot
        lastTheme = theme
        scheduleReload()
    }

    private func scheduleReload() {
        scheduledReload?.cancel()
        let work = DispatchWorkItem {
            WidgetCenter.shared.reloadTimelines(ofKind: deviceWidgetKind)
        }
        scheduledReload = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.2, execute: work)
    }
}
