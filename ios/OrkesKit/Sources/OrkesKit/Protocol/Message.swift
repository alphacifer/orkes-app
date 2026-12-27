import Foundation

public struct Message: Codable, Equatable, Sendable {
  public var jsonrpc = "2.0"
  public var id: Int?
  public var method: String?
  public var params: JSONValue?
  public var result: JSONValue?
  public var error: RPCError?

  public static func request(id: Int, method: String, params: JSONValue = .object([:])) -> Message {
    Message(id: id, method: method, params: params)
  }

  public static func notification(_ method: String, params: JSONValue = .object([:])) -> Message {
    Message(method: method, params: params)
  }

  public func encoded() -> Data {
    (try? JSONEncoder().encode(self)) ?? Data()
  }

  public static func decode(_ data: Data) -> Message? {
    guard let message = try? JSONDecoder().decode(Message.self, from: data), message.jsonrpc == "2.0" else { return nil }
    return message
  }
}

public struct RPCError: Codable, Equatable, Sendable, Error {
  static let methodNotFound = -32_601

  public let code: Int
  public let message: String
}

public enum JSONValue: Codable, Equatable, Sendable {
  case null
  case bool(Bool)
  case number(Double)
  case string(String)
  case array([JSONValue])
  case object([String: JSONValue])

  public init(from decoder: Decoder) throws {
    let container = try decoder.singleValueContainer()
    if container.decodeNil() { self = .null }
    else if let value = try? container.decode(Bool.self) { self = .bool(value) }
    else if let value = try? container.decode(Double.self) { self = .number(value) }
    else if let value = try? container.decode(String.self) { self = .string(value) }
    else if let value = try? container.decode([JSONValue].self) { self = .array(value) }
    else { self = .object(try container.decode([String: JSONValue].self)) }
  }

  public func encode(to encoder: Encoder) throws {
    var container = encoder.singleValueContainer()
    switch self {
    case .null: try container.encodeNil()
    case .bool(let value): try container.encode(value)
    case .number(let value): try container.encode(value)
    case .string(let value): try container.encode(value)
    case .array(let value): try container.encode(value)
    case .object(let value): try container.encode(value)
    }
  }

  init(encoding value: some Encodable) throws {
    self = try JSONDecoder().decode(JSONValue.self, from: JSONEncoder().encode(value))
  }

  public func decode<T: Decodable>(_ type: T.Type) throws -> T {
    try JSONDecoder().decode(type, from: JSONEncoder().encode(self))
  }
}

public struct PhoneIntro: Codable, Equatable, Sendable {
  public let name: String
  public let platform: String
  public let push_token: String?

  public init(name: String, pushToken: String? = nil) {
    self.name = name
    platform = "ios"
    push_token = pushToken
  }
}

public struct DesktopHello: Codable, Equatable, Sendable {
  public let name: String
  public let version: String
  public let `protocol`: Int
  public let projects: [Project]
}

public struct Project: Codable, Equatable, Sendable, Identifiable {
  public let id: String
  public let name: String
}
