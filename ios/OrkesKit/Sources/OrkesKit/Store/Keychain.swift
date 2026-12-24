import CryptoKit
import Foundation
import Security

/// One item in the Keychain, readable after the phone's first unlock so the
/// app reconnects in the background, never synced to other devices.
struct KeychainItem: Sendable {
  let account: String
  static let service = "orkes.remote"

  func read() throws -> Data? {
    var result: AnyObject?
    let status = SecItemCopyMatching(query.merging([
      kSecReturnData as String: true,
      kSecMatchLimit as String: kSecMatchLimitOne,
    ]) { $1 } as CFDictionary, &result)
    if status == errSecItemNotFound { return nil }
    guard status == errSecSuccess else { throw KeychainError(status: status) }
    return result as? Data
  }

  func write(_ data: Data) throws {
    let status = SecItemUpdate(query as CFDictionary, [kSecValueData as String: data] as CFDictionary)
    if status == errSecItemNotFound {
      let added = SecItemAdd(query.merging([
        kSecValueData as String: data,
        kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
      ]) { $1 } as CFDictionary, nil)
      guard added == errSecSuccess else { throw KeychainError(status: added) }
    } else if status != errSecSuccess {
      throw KeychainError(status: status)
    }
  }

  private var query: [String: Any] {
    [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: Self.service,
      kSecAttrAccount as String: account,
    ]
  }
}

public struct KeychainError: Error, Equatable {
  public let status: OSStatus
}

public struct KeychainDesktopStore: DesktopStore {
  private let item = KeychainItem(account: "desktops")

  public init() {}

  public func load() throws -> [PairedDesktop] {
    guard let data = try item.read() else { return [] }
    return try JSONDecoder().decode([PairedDesktop].self, from: data)
  }

  public func save(_ desktops: [PairedDesktop]) throws {
    try item.write(JSONEncoder().encode(desktops))
  }
}

public enum PhoneIdentity {
  public static func load() throws -> Curve25519.KeyAgreement.PrivateKey {
    let item = KeychainItem(account: "identity")
    if let data = try item.read() {
      return try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: data)
    }
    let key = Curve25519.KeyAgreement.PrivateKey()
    try item.write(key.rawRepresentation)
    return key
  }
}
