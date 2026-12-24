import Foundation

public struct ChatSummary: Codable, Equatable, Sendable, Identifiable {
  public let id: String
  public let title: String
  /// `chat` or `orchestrator`.
  public let kind: String
  /// Seconds since 1970.
  public let updated: Int
  /// `idle`, `working` or `waiting` (for the developer's leave).
  public let state: String
}

public struct ChatList: Codable, Equatable, Sendable {
  public let chats: [ChatSummary]
}

public struct PermissionChoice: Codable, Equatable, Sendable, Identifiable {
  public let id: String
  public let name: String
  /// `allow_once`, `allow_always`, `reject_once` or `reject_always`.
  public let kind: String
}

/// An entry of a chat: the developer's message, the agent's reply
/// (Markdown), a tool line, a notice, a phase divider or a permission request.
public struct ChatEntry: Codable, Equatable, Sendable {
  public let kind: String
  public let text: String
  /// A tool's `running`, `done` or `failed`; a phase's detail.
  public let detail: String?
  public let options: [PermissionChoice]?
  public let chosen: String?

  public init(kind: String, text: String, detail: String? = nil, options: [PermissionChoice]? = nil, chosen: String? = nil) {
    self.kind = kind
    self.text = text
    self.detail = detail
    self.options = options
    self.chosen = chosen
  }
}

/// `chat.open`'s answer: the latest entries, numbered from `first`.
public struct OpenedChat: Codable, Equatable, Sendable {
  public let first: Int
  public let entries: [ChatEntry]
  public let state: String
}

/// `chat.entry`: entry `index` added, or changed as a reply streams.
public struct ChatEntryEvent: Codable, Equatable, Sendable {
  public let chat: String
  public let index: Int
  public let entry: ChatEntry
}

public struct ChatStatusEvent: Codable, Equatable, Sendable {
  public let chat: String
  public let state: String
}

public struct ChatId: Codable, Equatable, Sendable {
  public let chat: String
}
