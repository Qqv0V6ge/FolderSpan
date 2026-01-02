import SwiftUI
import UIKit
import ComposeApp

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

class AppDelegate: NSObject, UIApplicationDelegate {
    private var pendingShortcutItem: UIApplicationShortcutItem?

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        if let shortcutItem = launchOptions?[.shortcutItem] as? UIApplicationShortcutItem {
            pendingShortcutItem = shortcutItem
        }
        return true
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
}
