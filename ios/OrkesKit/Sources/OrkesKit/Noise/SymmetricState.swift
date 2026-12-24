import CryptoKit
import Foundation

struct SymmetricState {
  private(set) var chainingKey: Data
  private(set) var hash: Data
  var cipher = CipherState()

  init(protocolName: String) {
    let name = Data(protocolName.utf8)
    hash = name.count <= 32 ? name + Data(count: 32 - name.count) : Data(SHA256.hash(data: name))
    chainingKey = hash
  }

  mutating func mixHash(_ data: Data) {
    hash = Data(SHA256.hash(data: hash + data))
  }

  mutating func mixKey(_ material: Data) {
    let (chainingKey, key) = hkdf2(material)
    self.chainingKey = chainingKey
    cipher = CipherState(key: SymmetricKey(data: key))
  }

  mutating func mixKeyAndHash(_ material: Data) {
    let outputs = hkdf(chainingKey, material, count: 3)
    chainingKey = outputs[0]
    mixHash(outputs[1])
    cipher = CipherState(key: SymmetricKey(data: outputs[2]))
  }

  mutating func encryptAndHash(_ plaintext: Data) throws -> Data {
    let ciphertext = try cipher.encrypt(ad: hash, plaintext: plaintext)
    mixHash(ciphertext)
    return ciphertext
  }

  mutating func decryptAndHash(_ ciphertext: Data) throws -> Data {
    let plaintext = try cipher.decrypt(ad: hash, ciphertext: ciphertext)
    mixHash(ciphertext)
    return plaintext
  }

  /// The two transport ciphers, the initiator's sending one first.
  func split() -> (CipherState, CipherState) {
    let (first, second) = hkdf2(Data())
    return (CipherState(key: SymmetricKey(data: first)), CipherState(key: SymmetricKey(data: second)))
  }

  private func hkdf2(_ material: Data) -> (Data, Data) {
    let outputs = hkdf(chainingKey, material, count: 2)
    return (outputs[0], outputs[1])
  }
}

func hkdf(_ chainingKey: Data, _ material: Data, count: Int) -> [Data] {
  let temp = SymmetricKey(data: Data(HMAC<SHA256>.authenticationCode(for: material, using: SymmetricKey(data: chainingKey))))
  var outputs: [Data] = []
  var previous = Data()
  for index in 1...count {
    previous = Data(HMAC<SHA256>.authenticationCode(for: previous + [UInt8(index)], using: temp))
    outputs.append(previous)
  }
  return outputs
}
