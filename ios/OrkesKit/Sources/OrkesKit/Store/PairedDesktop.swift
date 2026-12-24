import Foundation

public struct PairedDesktop: Codable, Equatable, Sendable, Identifiable {
  public var id: String { desktopId }
  public let desktopId: String
  public var name: String
  public let relay: URL
  public let token: String
  public let publicKey: Data
  public let pairedAt: Date

  public init(offer: PairingOffer, pairedAt: Date) {
    desktopId = offer.desktopId
    name = offer.name
    relay = offer.relay
    token = offer.token
    publicKey = offer.publicKey
    self.pairedAt = pairedAt
  }
}

public protocol DesktopStore: Sendable {
  func load() throws -> [PairedDesktop]
  func save(_ desktops: [PairedDesktop]) throws
}
