import Foundation

@testable import OrkesKit

let key = Data(repeating: 7, count: 32).base64URL
let secret = Data(repeating: 9, count: 32).base64URL

func link(expires: Int = 4_000_000_000, version: String = "1") -> String {
  "orkes://pair?v=\(version)&relay=https%3A%2F%2Forkes-tunnel.tachyon.cyou&token=ork_abc&name=Lily%27s%20Mac&desktop=abcdefghijklmnopqrstuvwxyz&key=\(key)&secret=\(secret)&expires=\(expires)"
}

extension Data {
  var base64URL: String {
    base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
      .replacingOccurrences(of: "=", with: "")
  }
}

final class MemoryStore: DesktopStore, @unchecked Sendable {
  var desktops: [PairedDesktop]
  init(_ desktops: [PairedDesktop] = []) { self.desktops = desktops }
  func load() throws -> [PairedDesktop] { desktops }
  func save(_ desktops: [PairedDesktop]) throws { self.desktops = desktops }
}

struct FakeLink: RemoteLink {
  var pairing: @Sendable (PairingOffer) throws -> PairedDesktop = { PairedDesktop(offer: $0, pairedAt: Date()) }
  var hellos: [String: Result<DesktopHello, Error>] = [:]

  func pair(_ offer: PairingOffer, progress: @escaping @Sendable (PairingProgress) -> Void) async throws -> PairedDesktop {
    progress(.connecting)
    progress(.awaitingApproval)
    return try pairing(offer)
  }

  func hello(_ desktop: PairedDesktop) async throws -> DesktopHello {
    try (hellos[desktop.desktopId] ?? .failure(ConnectionError.offline)).get()
  }

  func connect(_ desktop: PairedDesktop) async throws -> DesktopConnection {
    throw ConnectionError.offline
  }
}

func desktop(_ id: String, name: String = "Mac") -> PairedDesktop {
  let text = link().replacingOccurrences(of: "abcdefghijklmnopqrstuvwxyz", with: id)
    .replacingOccurrences(of: "Lily%27s%20Mac", with: name)
  return PairedDesktop(offer: PairingOffer(link: text)!, pairedAt: Date(timeIntervalSince1970: 0))
}
