import CryptoKit
import Foundation

@testable import OrkesKit

struct FakeDesktop: Sendable {
  let key = Curve25519.KeyAgreement.PrivateKey()
  let secret = Data((0..<32).map { _ in UInt8.random(in: 0...255) })

  var offer: PairingOffer {
    PairingOffer(
      link: "orkes://pair?v=1&relay=https%3A%2F%2Ftunnel.test&token=ork_abc&name=Mac&desktop=abcdefghijklmnopqrstuvwxyz"
        + "&key=\(key.publicKey.rawRepresentation.base64URL)&secret=\(secret.base64URL)&expires=4000000000"
    )!
  }

  func answer(_ frame: Data) throws -> (session: Session, intro: Data, reply: Data) {
    guard let byte = frame.first, let mode = Handshake.Mode(rawValue: byte) else { throw NoiseError.rejected }
    let psk = mode == .pair ? secret : nil
    let message = Data(frame.dropFirst())
    guard message.count >= 32 + 48 + 16 else { throw NoiseError.truncated }
    var state = SymmetricState(protocolName: mode.protocolName)
    state.mixHash(Data())
    state.mixHash(key.publicKey.rawRepresentation)

    // -> e, es, s, ss
    let remoteEphemeral = try Curve25519.KeyAgreement.PublicKey(rawRepresentation: message.prefix(32))
    state.mixHash(remoteEphemeral.rawRepresentation)
    if psk != nil { state.mixKey(remoteEphemeral.rawRepresentation) }
    state.mixKey(try dh(key, remoteEphemeral))
    let remoteStatic = try Curve25519.KeyAgreement.PublicKey(
      rawRepresentation: state.decryptAndHash(Data(message.dropFirst(32).prefix(48)))
    )
    state.mixKey(try dh(key, remoteStatic))
    let intro = try state.decryptAndHash(Data(message.dropFirst(80)))

    // <- e, ee, se (, psk)
    let ephemeral = Curve25519.KeyAgreement.PrivateKey()
    var reply = ephemeral.publicKey.rawRepresentation
    state.mixHash(reply)
    if psk != nil { state.mixKey(reply) }
    state.mixKey(try dh(ephemeral, remoteEphemeral))
    state.mixKey(try dh(ephemeral, remoteStatic))
    if let psk { state.mixKeyAndHash(psk) }
    reply += try state.encryptAndHash(Data())
    let (phoneSends, desktopSends) = state.split()
    return (Session(send: desktopSends, receive: phoneSends, handshakeHash: state.hash), intro, reply)
  }

  private func dh(_ local: Curve25519.KeyAgreement.PrivateKey, _ remote: Curve25519.KeyAgreement.PublicKey) throws -> Data {
    try local.sharedSecretFromKeyAgreement(with: remote).withUnsafeBytes { Data($0) }
  }
}

enum Hostility: Sendable {
  case none
  case otherKey
  case change
  case replay
  case reorder
  case drop
}

/// The tunnel with `desktop` behind it, as the phone's socket. `script`
/// is what the desktop sends once the handshake ends (given nil) and after
/// each message it reads.
actor FakeTunnel: PhoneSocket {
  let desktop: FakeDesktop
  let hostility: Hostility
  let script: @Sendable (Message?) -> [Message]
  private var session: Session?
  private var inbox: [Data] = []
  private var readers: [CheckedContinuation<Data, Error>] = []
  private var closed = false
  private(set) var intro: PhoneIntro?
  private(set) var heard: [Message] = []

  init(desktop: FakeDesktop, hostility: Hostility = .none, script: @escaping @Sendable (Message?) -> [Message]) {
    self.desktop = desktop
    self.hostility = hostility
    self.script = script
  }

  func send(_ data: Data) async throws {
    guard session != nil else {
      if hostility == .otherKey {
        inbox.append(Curve25519.KeyAgreement.PrivateKey().publicKey.rawRepresentation + Data(repeating: 1, count: 16))
        hand()
        return
      }
      let (session, intro, reply) = try desktop.answer(data)
      self.session = session
      self.intro = try JSONDecoder().decode(PhoneIntro.self, from: intro)
      inbox.append(reply)
      hand()
      try deliver(script(nil))
      return
    }
    guard let message = Message.decode(try session!.decrypt(data)) else { throw NoiseError.rejected }
    heard.append(message)
    try deliver(script(message))
  }

  func receive() async throws -> Data {
    if !inbox.isEmpty { return inbox.removeFirst() }
    if closed { throw ConnectionError.closedByDesktop }
    return try await withCheckedThrowingContinuation { readers.append($0) }
  }

  nonisolated func close() {
    Task { await self.shut() }
  }

  private func shut() {
    closed = true
    for reader in readers { reader.resume(throwing: ConnectionError.closedByDesktop) }
    readers = []
  }

  private func hand() {
    while !readers.isEmpty, !inbox.isEmpty {
      readers.removeFirst().resume(returning: inbox.removeFirst())
    }
  }

  private func deliver(_ messages: [Message]) throws {
    var frames: [Data] = []
    for message in messages {
      frames.append(try session!.encrypt(message.encoded()))
    }
    switch hostility {
    case .none, .otherKey: break
    case .change: if var last = frames.popLast() { last[last.endIndex - 1] ^= 1; frames.append(last) }
    case .replay: if let first = frames.first { frames.insert(first, at: 1) }
    case .reorder: frames.reverse()
    case .drop: if !frames.isEmpty { frames.removeFirst() }
    }
    inbox += frames
    hand()
  }
}

struct FakeOpener: SocketOpener {
  let tunnel: FakeTunnel
  func open(relay: URL, token: String, desktopId: String) async throws -> PhoneSocket { tunnel }
}
