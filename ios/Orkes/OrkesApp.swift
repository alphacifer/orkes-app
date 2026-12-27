import OrkesKit
import SwiftUI
import UIKit

@main
struct OrkesApp: App {
  @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
  @State private var desktops: DesktopsViewModel
  private let link: RemoteLink

  init() {
    let name = phoneName(given: UIDevice.current.name)
    let link: RemoteLink
    do {
      link = RemoteClient(identity: try PhoneIdentity.load(), phoneName: name, pushToken: { Push.token })
    } catch {
      // Without its key the phone can pair with nothing; the list says so
      // when it fails to reach a desktop.
      link = RemoteClient(identity: .init(), phoneName: name, pushToken: { Push.token })
    }
    self.link = link
    _desktops = State(initialValue: DesktopsViewModel(link: link, store: KeychainDesktopStore()))
  }

  var body: some Scene {
    WindowGroup {
      DesktopsView(model: desktops, link: link)
    }
  }
}
