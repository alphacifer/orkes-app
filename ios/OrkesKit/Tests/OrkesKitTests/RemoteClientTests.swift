import CryptoKit
import Foundation
import Testing

@testable import OrkesKit

struct RemoteClientTests {
  let desktop = FakeDesktop()

  func client(_ tunnel: FakeTunnel) -> RemoteClient {
    RemoteClient(opener: FakeOpener(tunnel: tunnel), identity: .init(), phoneName: "Lily's iPhone")
  }

  static let hello = DesktopHello(name: "Mac", version: "0.1.3", protocol: 1, projects: [Project(id: "p", name: "orkes")])

  static let answersHello: @Sendable (Message?) -> [Message] = { message in
    guard let message, message.method == "hello", let id = message.id else { return [] }
    var answer = Message(id: id)
    answer.result = try? JSONDecoder().decode(JSONValue.self, from: JSONEncoder().encode(hello))
    return [.notification("chat.updated"), answer]
  }

  @Test func pairsWhenTheDesktopAllows() async throws {
    let tunnel = FakeTunnel(desktop: desktop) { message in message == nil ? [.notification("pairing.accepted")] : [] }
    let paired = try await client(tunnel).pair(desktop.offer) { _ in }
    #expect(paired.desktopId == "abcdefghijklmnopqrstuvwxyz")
    #expect(await tunnel.intro == PhoneIntro(name: "Lily's iPhone"))
    #expect(await tunnel.heard.map(\.method) == ["pairing.ready", "pairing.confirmed"])
  }

  @Test func aDeniedPairingThrows() async {
    let tunnel = FakeTunnel(desktop: desktop) { message in message == nil ? [.notification("pairing.rejected")] : [] }
    await #expect(throws: PairingError.rejected) { try await client(tunnel).pair(desktop.offer) { _ in } }
  }

  @Test func saysHello() async throws {
    let tunnel = FakeTunnel(desktop: desktop, script: Self.answersHello)
    let paired = PairedDesktop(offer: desktop.offer, pairedAt: Date())
    #expect(try await client(tunnel).hello(paired) == Self.hello)
  }

  @Test(arguments: [Hostility.otherKey, .change])
  func aHostileTunnelPairsNothing(_ hostility: Hostility) async {
    let tunnel = FakeTunnel(desktop: desktop, hostility: hostility) { message in
      message == nil ? [.notification("pairing.accepted")] : []
    }
    await #expect(throws: NoiseError.self) { try await client(tunnel).pair(desktop.offer) { _ in } }
    #expect(await !tunnel.heard.contains { $0.method == "pairing.confirmed" })
  }

  @Test(arguments: [Hostility.otherKey, .change, .replay, .reorder, .drop])
  func aHostileTunnelEndsTheSession(_ hostility: Hostility) async {
    let tunnel = FakeTunnel(desktop: desktop, hostility: hostility, script: Self.answersHello)
    let paired = PairedDesktop(offer: desktop.offer, pairedAt: Date())
    await #expect(throws: NoiseError.self) { try await client(tunnel).hello(paired) }
  }
}
