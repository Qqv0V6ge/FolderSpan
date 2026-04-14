import UIKit
import SwiftUI
import ComposeApp
import WidgetKit

private let widgetScheme = "app.filemanager"
private let widgetHost = "widget"
private let widgetKind = "DeviceWidget"
private let widgetViewAction = "view"
private let widgetSelectedTabKey = "device_widget_selected_tab"
private let widgetAppGroupId = "group.app.filemanager.FileManager"

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct ContentView: View {
    private let acceptedDropTypes = [
        "public.folder",
        "public.file-url",
        "public.content",
        "public.item",
        "public.data",
    ]

    var body: some View {
        ComposeView()
            .ignoresSafeArea()
            .onDrop(of: acceptedDropTypes, isTargeted: nil, perform: IosDropImportCoordinator.handle)
            .onOpenURL { url in
                if url.isFileURL {
                    IosDocumentOpenHandlerKt.handleIosDocumentOpen(url: url)
                    return
                }
                if !handleDeviceWidgetViewUrl(url) {
                    WidgetUrlHandlerKt.handleWidgetUrl(url: url.absoluteString)
                }
                WidgetCenter.shared.reloadTimelines(ofKind: widgetKind)
            }
    }

    private func handleDeviceWidgetViewUrl(_ url: URL) -> Bool {
        guard url.scheme == widgetScheme, url.host == widgetHost else { return false }
        guard let components = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return false }
        let action = components.queryItems?.first(where: { $0.name == "action" })?.value
        guard action == widgetViewAction else { return false }

        let tabValue = components.queryItems?.first(where: { $0.name == "tab" })?.value
        let resolvedTab = tabValue == "unconnected" ? 1 : 0
        let defaults = UserDefaults(suiteName: widgetAppGroupId)
        defaults?.set(resolvedTab, forKey: widgetSelectedTabKey)
        defaults?.synchronize()
        return true
    }
}
