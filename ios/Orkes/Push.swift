import OrkesKit
import SwiftUI
import UIKit
import UserNotifications

struct OpenedChat: Identifiable, Equatable {
  let desktop: String
  let chat: String
  var id: String { desktop + "/" + chat }
}

@MainActor
@Observable
final class Push: NSObject, UNUserNotificationCenterDelegate {
  static let shared = Push()
  nonisolated private static let tokenKey = "pushToken"

  var opened: OpenedChat?

  /// Hex; read from any thread.
  nonisolated static var token: String? { UserDefaults.standard.string(forKey: tokenKey) }

  func start() {
    let center = UNUserNotificationCenter.current()
    center.delegate = self
    center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
      guard granted else { return }
      Task { @MainActor in UIApplication.shared.registerForRemoteNotifications() }
    }
  }

  func registered(_ token: Data) {
    UserDefaults.standard.set(token.map { String(format: "%02x", $0) }.joined(), forKey: Self.tokenKey)
  }

  nonisolated func userNotificationCenter(
    _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse
  ) async {
    let info = response.notification.request.content.userInfo
    guard let desktop = info["desktop"] as? String, let chat = info["chat"] as? String else { return }
    await MainActor.run { opened = OpenedChat(desktop: desktop, chat: chat) }
  }

  nonisolated func userNotificationCenter(
    _ center: UNUserNotificationCenter, willPresent notification: UNNotification
  ) async -> UNNotificationPresentationOptions {
    [.banner, .sound]
  }
}

final class AppDelegate: NSObject, UIApplicationDelegate {
  func application(
    _ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil
  ) -> Bool {
    Push.shared.start()
    return true
  }

  func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
    Push.shared.registered(deviceToken)
  }
}
