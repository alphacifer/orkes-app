import Foundation

public struct PairingOffer: Equatable, Sendable {
  public let relay: URL
  public let token: String
  public let name: String
  public let desktopId: String
  public let publicKey: Data
  public let secret: Data
  public let expiresAt: Date

  public init?(link: String) {
    guard let components = URLComponents(string: link),
      components.scheme == "orkes", components.host == "pair"
    else { return nil }
    let items = components.queryItems ?? []
    func field(_ name: String) -> String? { items.first { $0.name == name }?.value }
    guard field("v") == "1",
      let relay = field("relay").flatMap(URL.init(string:)),
      let token = field("token"), let name = field("name"),
      let desktopId = field("desktop"),
      let publicKey = field("key").flatMap(Data.init(base64URL:)), publicKey.count == 32,
      let secret = field("secret").flatMap(Data.init(base64URL:)), secret.count == 32,
      let expires = field("expires").flatMap(TimeInterval.init)
    else { return nil }
    self.relay = relay
    self.token = token
    self.name = name
    self.desktopId = desktopId
    self.publicKey = publicKey
    self.secret = secret
    expiresAt = Date(timeIntervalSince1970: expires)
  }

  public func isOpen(at now: Date) -> Bool { now < expiresAt }
}

extension Data {
  init?(base64URL text: String) {
    var base64 = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
    base64 += String(repeating: "=", count: (4 - base64.count % 4) % 4)
    self.init(base64Encoded: base64)
  }
}
