import Foundation
import Testing

@testable import OrkesKit

@MainActor
struct PairingViewModelTests {
  @Test func pairingKeepsTheDesktop() async {
    let store = MemoryStore()
    let desktops = DesktopsViewModel(link: FakeLink(), store: store)
    let pairing = PairingViewModel(link: FakeLink(), desktops: desktops)

    await pairing.scanned(link())

    #expect(pairing.state == .paired(desktop: "Lily's Mac"))
    #expect(store.desktops.map(\.desktopId) == ["abcdefghijklmnopqrstuvwxyz"])
    #expect(desktops.rows.count == 1)
  }

  @Test func aRefusedPairingKeepsNothing() async {
    let store = MemoryStore()
    let link = FakeLink(pairing: { _ in throw PairingError.rejected })
    let pairing = PairingViewModel(link: link, desktops: DesktopsViewModel(link: link, store: store))

    await pairing.scanned(OrkesKitTests.link())

    #expect(pairing.state == .failed("Pairing was refused in Orkes."))
    #expect(store.desktops.isEmpty)
    pairing.scanAgain()
    #expect(pairing.state == .scanning)
  }

  @Test func anExpiredOrUsedCodeSaysSo() async {
    let link = FakeLink(pairing: { _ in throw ConnectionError.closedByDesktop })
    let pairing = PairingViewModel(link: link, desktops: DesktopsViewModel(link: link, store: MemoryStore()))
    await pairing.scanned(OrkesKitTests.link())
    #expect(pairing.state == .failed("The code expired or was already used. Show a new one in Orkes."))
  }

  @Test func anotherQRCodeIsNotPaired() async {
    let pairing = PairingViewModel(link: FakeLink(), desktops: DesktopsViewModel(link: FakeLink(), store: MemoryStore()))
    await pairing.scanned("https://example.com")
    #expect(pairing.state == .failed("This QR code is not an Orkes pairing code."))
  }
}

@MainActor
struct DesktopsViewModelTests {
  @Test func eachDesktopShowsWhetherItIsOnline() async {
    let hello = DesktopHello(name: "Mac", version: "0.1.3", protocol: 1, projects: [Project(id: "p", name: "orkes")])
    let link = FakeLink(hellos: [
      "online": .success(hello),
      "removed": .failure(ConnectionError.closedByDesktop),
    ])
    let model = DesktopsViewModel(
      link: link,
      store: MemoryStore([desktop("online"), desktop("offline"), desktop("removed")])
    )

    await model.refresh()

    #expect(model.rows.map(\.status) == [.online(hello.projects), .offline, .notPaired])
  }

  @Test func removingADesktopForgetsIt() {
    let store = MemoryStore([desktop("one"), desktop("two")])
    let model = DesktopsViewModel(link: FakeLink(), store: store)
    model.remove("one")
    #expect(store.desktops.map(\.desktopId) == ["two"])
  }
}
