import CryptoKit
import Foundation
import Testing

@testable import OrkesKit

/// The published Noise vectors (cacophony) for the two handshakes, replayed
/// as the initiator: every message, both ways, must match byte for byte.
struct NoiseVectorTests {
  struct Vectors: Decodable {
    let vectors: [Vector]
  }

  struct Vector: Decodable {
    let protocol_name: String
    let init_prologue: String
    let init_static: String
    let init_ephemeral: String
    let init_remote_static: String
    let init_psks: [String]?
    let handshake_hash: String
    let messages: [Message]
  }

  struct Message: Decodable {
    let payload: String
    let ciphertext: String
  }

  static func load() throws -> [Vector] {
    let url = try #require(Bundle.module.url(forResource: "noise-vectors", withExtension: "json"))
    return try JSONDecoder().decode(Vectors.self, from: Data(contentsOf: url)).vectors
  }

  @Test(arguments: ["Noise_IK_25519_ChaChaPoly_SHA256", "Noise_IKpsk2_25519_ChaChaPoly_SHA256"])
  func replaysTheVector(name: String) throws {
    let vector = try #require(try Self.load().first { $0.protocol_name == name })
    var handshake = try Handshake(
      mode: name.contains("psk") ? .pair : .connect,
      phone: .init(rawRepresentation: hex(vector.init_static)),
      desktopKey: hex(vector.init_remote_static),
      secret: vector.init_psks?.first.map(hex),
      ephemeral: .init(rawRepresentation: hex(vector.init_ephemeral)),
      prologue: hex(vector.init_prologue)
    )
    let first = try handshake.writeFirst(payload: hex(vector.messages[0].payload))
    #expect(first == hex(vector.messages[0].ciphertext))

    var (session, payload) = try handshake.readReply(hex(vector.messages[1].ciphertext))
    #expect(payload == hex(vector.messages[1].payload))
    #expect(session.handshakeHash == hex(vector.handshake_hash))

    for (index, message) in vector.messages.enumerated().dropFirst(2) {
      if index % 2 == 0 {
        #expect(try session.encrypt(hex(message.payload)) == hex(message.ciphertext))
      } else {
        #expect(try session.decrypt(hex(message.ciphertext)) == hex(message.payload))
      }
    }
  }
}

func hex(_ text: String) -> Data {
  var data = Data(capacity: text.count / 2)
  var index = text.startIndex
  while index < text.endIndex {
    let next = text.index(index, offsetBy: 2)
    data.append(UInt8(text[index..<next], radix: 16)!)
    index = next
  }
  return data
}
