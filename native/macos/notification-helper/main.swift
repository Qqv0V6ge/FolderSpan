import AppKit
import Foundation
import UserNotifications

private enum MessageKey {
    static let type = "type"
    static let id = "id"
    static let title = "title"
    static let body = "body"
    static let payload = "payload"
    static let hasActions = "hasActions"
    static let actionId = "actionId"
}

private enum MessageType {
    static let notify = "notify"
    static let remove = "remove"
    static let click = "click"
    static let error = "error"
}

@available(macOS 10.14, *)
final class NotificationHelper: NSObject, UNUserNotificationCenterDelegate {
    private let center = UNUserNotificationCenter.current()
    private let categoryId = "request_actions"
    private let approveId = "approve"
    private let rejectId = "reject"
    private var authorizationRequested = false
    private var authorizationGranted = false
    private var pendingNotifications: [[String: Any]] = []

    func run() {
        let app = NSApplication.shared
        app.setActivationPolicy(.accessory)
        center.delegate = self
        registerCategories()
        startInputLoop()
        requestAuthorizationIfNeeded()
        app.run()
    }

    private func registerCategories() {
        let approve = UNNotificationAction(
            identifier: approveId,
            title: "Approve",
            options: [.foreground]
        )
        let reject = UNNotificationAction(
            identifier: rejectId,
            title: "Reject",
            options: [.foreground, .destructive]
        )
        let category = UNNotificationCategory(
            identifier: categoryId,
            actions: [approve, reject],
            intentIdentifiers: [],
            options: []
        )
        center.setNotificationCategories([category])
    }

    private func requestAuthorizationIfNeeded() {
        if authorizationRequested {
            return
        }
        authorizationRequested = true
        let options: UNAuthorizationOptions = [.alert, .sound, .badge]
        center.requestAuthorization(options: options) { granted, error in
            DispatchQueue.main.async {
                self.authorizationGranted = granted
                if let error = error {
                    self.log("Authorization error: \(error.localizedDescription)")
                }
                if granted {
                    self.flushPendingNotifications()
                } else {
                    self.log("Authorization denied for notifications.")
                }
            }
        }
    }

    private func startInputLoop() {
        DispatchQueue.global(qos: .background).async {
            while let line = readLine(strippingNewline: true) {
                self.handleLine(line)
            }
        }
    }

    private func handleLine(_ line: String) {
        guard let data = line.data(using: .utf8),
              let raw = try? JSONSerialization.jsonObject(with: data, options: []),
              let message = raw as? [String: Any],
              let type = message[MessageKey.type] as? String else {
            return
        }
        switch type {
        case MessageType.notify:
            DispatchQueue.main.async {
                self.handleNotify(message)
            }
        case MessageType.remove:
            DispatchQueue.main.async {
                self.handleRemove(message)
            }
        default:
            break
        }
    }

    private func handleNotify(_ message: [String: Any]) {
        if !authorizationGranted {
            pendingNotifications.append(message)
            requestAuthorizationIfNeeded()
            return
        }
        let id = stringValue(message[MessageKey.id])
        let title = stringValue(message[MessageKey.title])
        let body = stringValue(message[MessageKey.body])
        let payload = message[MessageKey.payload] as? [String: Any] ?? [:]
        let hasActions = message[MessageKey.hasActions] as? Bool ?? false

        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.userInfo = payload
        if hasActions {
            content.categoryIdentifier = categoryId
        }

        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: 0.1, repeats: false)
        let request = UNNotificationRequest(identifier: id, content: content, trigger: trigger)
        center.add(request) { error in
            if let error = error {
                self.log("Failed to schedule notification: \(error.localizedDescription)")
                self.sendEvent([MessageKey.type: MessageType.error, "message": error.localizedDescription])
            }
        }
    }

    private func handleRemove(_ message: [String: Any]) {
        let id = stringValue(message[MessageKey.id])
        center.removeDeliveredNotifications(withIdentifiers: [id])
        center.removePendingNotificationRequests(withIdentifiers: [id])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        if #available(macOS 11.0, *) {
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
        let action = response.actionIdentifier
        if action == UNNotificationDismissActionIdentifier {
            completionHandler()
            return
        }

        var payload: [String: String] = [:]
        let userInfo = response.notification.request.content.userInfo
        for (key, value) in userInfo {
            payload[String(describing: key)] = String(describing: value)
        }

        let actionId: String
        if action == UNNotificationDefaultActionIdentifier {
            actionId = "default"
        } else {
            actionId = action
        }

        let event: [String: Any] = [
            MessageKey.type: MessageType.click,
            MessageKey.id: response.notification.request.identifier,
            MessageKey.actionId: actionId,
            MessageKey.payload: payload
        ]
        sendEvent(event)
        completionHandler()
    }

    private func sendEvent(_ event: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: event, options: []),
              let line = String(data: data, encoding: .utf8) else {
            return
        }
        let output = line + "\n"
        if let outputData = output.data(using: .utf8) {
            FileHandle.standardOutput.write(outputData)
        }
    }

    private func stringValue(_ value: Any?) -> String {
        if let string = value as? String {
            return string
        }
        if let number = value as? NSNumber {
            return number.stringValue
        }
        return value.map { String(describing: $0) } ?? ""
    }

    private func flushPendingNotifications() {
        if pendingNotifications.isEmpty {
            return
        }
        let pending = pendingNotifications
        pendingNotifications.removeAll()
        pending.forEach { handleNotify($0) }
    }

    private func log(_ message: String) {
        let line = "[notification-helper] \(message)\n"
        if let data = line.data(using: .utf8) {
            FileHandle.standardError.write(data)
        }
    }
}

if #available(macOS 10.14, *) {
    NotificationHelper().run()
}
