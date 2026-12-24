import CryptoKit
import Foundation

public enum PairingProgress: Equatable, Sendable {
  case connecting
  case awaitingApproval
}

public enum PairingError: Error, Equatable, Sendable {
  case expired
  case rejected
  case unexpected
}

public protocol RemoteLink: Sendable {
  func pair(_ offer: PairingOffer, progress: @escaping @Sendable (PairingProgress) -> Void) async throws -> PairedDesktop
  func hello(_ desktop: PairedDesktop) async throws -> DesktopHello
  func connect(_ desktop: PairedDesktop) async throws -> DesktopConnection
}

public struct RemoteClient: RemoteLink {
  let opener: SocketOpener
  let identity: Curve25519.KeyAgreement.PrivateKey
  let phoneName: String
  let pushToken: @Sendable () -> String?
  let now: @Sendable () -> Date

  public init(
    opener: SocketOpener = URLSessionSocketOpener(),
    identity: Curve25519.KeyAgreement.PrivateKey,
    phoneName: String,
    pushToken: @escaping @Sendable () -> String? = { nil },
    now: @escaping @Sendable () -> Date = Date.init
  ) {
    self.opener = opener
    self.identity = identity
    self.phoneName = phoneName
    self.pushToken = pushToken
    self.now = now
  }

  public func pair(_ offer: PairingOffer, progress: @escaping @Sendable (PairingProgress) -> Void) async throws -> PairedDesktop {
    guard offer.isOpen(at: now()) else { throw PairingError.expired }
    progress(.connecting)
    let socket = try await opener.open(relay: offer.relay, token: offer.token, desktopId: offer.desktopId)
    defer { socket.close() }
    var session = try await handshake(.pair, socket: socket, desktopKey: offer.publicKey, secret: offer.secret)
    // Proves the phone knew the code's secret: only then does the desktop ask.
    try await socket.send(session.encrypt(Message.notification("pairing.ready").encoded()))
    progress(.awaitingApproval)
    let answer = try await receive(&session, from: socket)
    switch answer.method {
    case "pairing.accepted":
      try await socket.send(session.encrypt(Message.notification("pairing.confirmed").encoded()))
      return PairedDesktop(offer: offer, pairedAt: now())
    case "pairing.rejected":
      throw PairingError.rejected
    default:
      throw PairingError.unexpected
    }
  }

  public func hello(_ desktop: PairedDesktop) async throws -> DesktopHello {
    let connection = try await connect(desktop)
    defer { Task { await connection.close() } }
    return try await connection.call("hello", as: DesktopHello.self)
  }

  public func connect(_ desktop: PairedDesktop) async throws -> DesktopConnection {
    let socket = try await opener.open(relay: desktop.relay, token: desktop.token, desktopId: desktop.desktopId)
    do {
      let session = try await handshake(.connect, socket: socket, desktopKey: desktop.publicKey, secret: nil)
      let connection = DesktopConnection(socket: socket, session: session)
      await connection.start()
      return connection
    } catch {
      socket.close()
      throw error
    }
  }

  private func handshake(_ mode: Handshake.Mode, socket: PhoneSocket, desktopKey: Data, secret: Data?) async throws -> Session {
    var handshake = try Handshake(mode: mode, phone: identity, desktopKey: desktopKey, secret: secret)
    let intro = try JSONEncoder().encode(PhoneIntro(name: phoneName, pushToken: pushToken()))
    try await socket.send(handshake.firstFrame(payload: intro))
    let reply = try await socket.receive()
    let (session, _) = try handshake.readReply(reply)
    return session
  }

  private func receive(_ session: inout Session, from socket: PhoneSocket) async throws -> Message {
    let data = try await socket.receive()
    guard let message = Message.decode(try session.decrypt(data)) else { throw PairingError.unexpected }
    return message
  }
}
