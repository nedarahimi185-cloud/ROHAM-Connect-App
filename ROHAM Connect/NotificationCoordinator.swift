import Foundation
import UserNotifications

final class NotificationCoordinator: NSObject {
    var onTap: ((String) -> Void)?
    var onAuthorization: ((Bool) -> Void)?

    override init() {
        super.init()
        UNUserNotificationCenter.current().delegate = self
    }

    func requestAuthorization() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { [weak self] granted, _ in
            DispatchQueue.main.async {
                self?.onAuthorization?(granted)
            }
        }
    }

    func postSMS(identifier: String, title: String, body: String, address: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.userInfo = ["address": address]
        content.threadIdentifier = "roham.sms"
        let request = UNNotificationRequest(identifier: identifier, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request, withCompletionHandler: nil)
    }

    func postMissedCall(identifier: String, title: String, body: String, number: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.userInfo = ["number": number]
        content.threadIdentifier = "roham.calls"
        let request = UNNotificationRequest(identifier: identifier, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request, withCompletionHandler: nil)
    }

    func clearSMSNotifications(address: String? = nil) {
        if let address = address {
            UNUserNotificationCenter.current().getDeliveredNotifications { notifications in
                let identifiers = notifications.filter { $0.request.content.userInfo["address"] as? String == address }
                    .map { $0.request.identifier }
                UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: identifiers)
            }
        } else {
            UNUserNotificationCenter.current().removeAllDeliveredNotifications()
        }
    }
}

extension NotificationCoordinator: UNUserNotificationCenterDelegate {
    func userNotificationCenter(_ center: UNUserNotificationCenter,
                                willPresent notification: UNNotification,
                                withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .sound, .list])
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter,
                                didReceive response: UNNotificationResponse,
                                withCompletionHandler completionHandler: @escaping () -> Void) {
        if let address = response.notification.request.content.userInfo["address"] as? String {
            DispatchQueue.main.async { [weak self] in
                self?.onTap?(address)
            }
        }
        completionHandler()
    }
}
