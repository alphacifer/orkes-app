import Foundation
import Testing

@testable import OrkesKit

struct PairingOfferTests {
  @Test func readsTheDesktopsLink() throws {
    let offer = try #require(PairingOffer(link: link(expires: 1_000)))
    #expect(offer.relay.absoluteString == "https://orkes-tunnel.tachyon.cyou")
    #expect(offer.token == "ork_abc")
    #expect(offer.name == "Lily's Mac")
    #expect(offer.desktopId == "abcdefghijklmnopqrstuvwxyz")
    #expect(offer.publicKey == Data(repeating: 7, count: 32))
    #expect(offer.secret == Data(repeating: 9, count: 32))
    #expect(offer.isOpen(at: Date(timeIntervalSince1970: 999)))
    #expect(!offer.isOpen(at: Date(timeIntervalSince1970: 1_000)))
  }

  @Test func otherLinksAreNotOffers() {
    #expect(PairingOffer(link: "https://example.com") == nil)
    #expect(PairingOffer(link: link(version: "2")) == nil)
    #expect(PairingOffer(link: link().replacingOccurrences(of: "&key=\(key)", with: "&key=AAAA")) == nil)
  }
}
