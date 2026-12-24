import CryptoKit
import Foundation

/// Noise's CipherState with ChaChaPoly: a key and a counter, the nonce being
/// four zero bytes then the counter, little endian.
struct CipherState {
  private(set) var key: SymmetricKey?
  private var nonce: UInt64 = 0

  init(key: SymmetricKey? = nil) {
    self.key = key
  }

  var hasKey: Bool { key != nil }

  mutating func encrypt(ad: Data, plaintext: Data) throws -> Data {
    guard let key else { return plaintext }
    let box = try ChaChaPoly.seal(plaintext, using: key, nonce: nextNonce(), authenticating: ad)
    return box.ciphertext + box.tag
  }

  mutating func decrypt(ad: Data, ciphertext: Data) throws -> Data {
    guard let key else { return ciphertext }
    guard ciphertext.count >= 16 else { throw NoiseError.truncated }
    let nonce = try nextNonce()
    let box = try ChaChaPoly.SealedBox(
      nonce: nonce,
      ciphertext: ciphertext.prefix(ciphertext.count - 16),
      tag: ciphertext.suffix(16)
    )
    do {
      return try ChaChaPoly.open(box, using: key, authenticating: ad)
    } catch {
      throw NoiseError.rejected
    }
  }

  private mutating func nextNonce() throws -> ChaChaPoly.Nonce {
    guard nonce < UInt64.max else { throw NoiseError.rejected }
    var bytes = Data(count: 4)
    withUnsafeBytes(of: nonce.littleEndian) { bytes.append(contentsOf: $0) }
    nonce += 1
    return try ChaChaPoly.Nonce(data: bytes)
  }
}
