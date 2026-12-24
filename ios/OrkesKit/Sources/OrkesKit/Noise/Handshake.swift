import CryptoKit
import Foundation

/// The phone's side of the handshakes: it pairs with
/// `Noise_IKpsk2_25519_ChaChaPoly_SHA256`, the QR code's secret the
/// pre-shared key, and connects afterwards with
/// `Noise_IK_25519_ChaChaPoly_SHA256`. It knows the desktop's key from the
/// QR code, so it authenticates the desktop from the first message.
public struct Handshake {
  public enum Mode: UInt8, Sendable {
    case pair = 1
    case connect = 2

    var protocolName: String {
      switch self {
      case .pair: "Noise_IKpsk2_25519_ChaChaPoly_SHA256"
      case .connect: "Noise_IK_25519_ChaChaPoly_SHA256"
      }
    }
  }

  public let mode: Mode
  private var state: SymmetricState
  private let localStatic: Curve25519.KeyAgreement.PrivateKey
  private let ephemeral: Curve25519.KeyAgreement.PrivateKey
  private let remoteStatic: Curve25519.KeyAgreement.PublicKey
  private let psk: Data?

  /// `secret` is for pairing; `ephemeral` and `prologue` are for tests
  /// against published vectors.
  public init(
    mode: Mode,
    phone: Curve25519.KeyAgreement.PrivateKey,
    desktopKey: Data,
    secret: Data? = nil,
    ephemeral: Curve25519.KeyAgreement.PrivateKey = .init(),
    prologue: Data = Data()
  ) throws {
    guard let remote = try? Curve25519.KeyAgreement.PublicKey(rawRepresentation: desktopKey) else {
      throw NoiseError.invalidKey
    }
    if mode == .pair, secret?.count != 32 { throw NoiseError.invalidKey }
    self.mode = mode
    localStatic = phone
    self.ephemeral = ephemeral
    remoteStatic = remote
    psk = mode == .pair ? secret : nil
    state = SymmetricState(protocolName: mode.protocolName)
    state.mixHash(prologue)
    // <- s
    state.mixHash(remote.rawRepresentation)
  }

  /// The first message, `-> e, es, s, ss`, carrying `payload` encrypted.
  /// Not prefixed with the mode's byte: see [`firstFrame`].
  public mutating func writeFirst(payload: Data) throws -> Data {
    let publicEphemeral = ephemeral.publicKey.rawRepresentation
    var message = publicEphemeral
    state.mixHash(publicEphemeral)
    if psk != nil { state.mixKey(publicEphemeral) }
    state.mixKey(try dh(ephemeral, remoteStatic))
    message += try state.encryptAndHash(localStatic.publicKey.rawRepresentation)
    state.mixKey(try dh(localStatic, remoteStatic))
    message += try state.encryptAndHash(payload)
    return message
  }

  public mutating func firstFrame(payload: Data) throws -> Data {
    Data([mode.rawValue]) + (try writeFirst(payload: payload))
  }

  /// Reads the desktop's answer, `<- e, ee, se` (and `psk`), ending the
  /// handshake: the session and the answer's payload.
  public mutating func readReply(_ message: Data) throws -> (Session, Data) {
    guard message.count >= 32 + 16 else { throw NoiseError.truncated }
    let remoteEphemeralBytes = message.prefix(32)
    guard let remoteEphemeral = try? Curve25519.KeyAgreement.PublicKey(rawRepresentation: remoteEphemeralBytes) else {
      throw NoiseError.rejected
    }
    state.mixHash(Data(remoteEphemeralBytes))
    if psk != nil { state.mixKey(Data(remoteEphemeralBytes)) }
    state.mixKey(try dh(ephemeral, remoteEphemeral))
    state.mixKey(try dh(localStatic, remoteEphemeral))
    if let psk { state.mixKeyAndHash(psk) }
    let payload = try state.decryptAndHash(Data(message.dropFirst(32)))
    let (send, receive) = state.split()
    return (Session(send: send, receive: receive, handshakeHash: state.hash), payload)
  }

  private func dh(_ local: Curve25519.KeyAgreement.PrivateKey, _ remote: Curve25519.KeyAgreement.PublicKey) throws -> Data {
    let secret = try local.sharedSecretFromKeyAgreement(with: remote)
    return secret.withUnsafeBytes { Data($0) }
  }
}

/// An established session: each message encrypted and authenticated, in
/// order. A changed, replayed, reordered or lost message fails, and the
/// connection ends.
public struct Session {
  private var send: CipherState
  private var receive: CipherState
  public let handshakeHash: Data

  public static let maxPayload = 65_535 - 16

  init(send: CipherState, receive: CipherState, handshakeHash: Data) {
    self.send = send
    self.receive = receive
    self.handshakeHash = handshakeHash
  }

  public mutating func encrypt(_ payload: Data) throws -> Data {
    guard payload.count <= Self.maxPayload else { throw NoiseError.tooLarge }
    return try send.encrypt(ad: Data(), plaintext: payload)
  }

  public mutating func decrypt(_ message: Data) throws -> Data {
    try receive.decrypt(ad: Data(), ciphertext: message)
  }
}
