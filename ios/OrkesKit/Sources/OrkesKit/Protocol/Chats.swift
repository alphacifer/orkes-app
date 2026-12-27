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
  public internal(set) var text: String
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

/// `chat.entry`: entry `index` added or changed.
public struct ChatEntryEvent: Codable, Equatable, Sendable {
  public let chat: String
  public let index: Int
  public let entry: ChatEntry
}

/// `chat.delta`: the reply of entry `index` goes on with `text`, after its
/// first `at` UTF-16 units.
public struct ChatDeltaEvent: Codable, Equatable, Sendable {
  public let chat: String
  public let index: Int
  public let at: Int
  public let text: String
}

public struct ChatStatusEvent: Codable, Equatable, Sendable {
  public let chat: String
  public let state: String
}

public struct ChatId: Codable, Equatable, Sendable {
  public let chat: String
}

/// An agent, its account, its model (none for the CLI's default) and its
/// effort (none for the model's default), as the desktop names them.
public struct ModelChoice: Codable, Equatable, Sendable {
  public let agent: String
  public let account: String
  public let model: String?
  public let effort: String?

  public init(agent: String, account: String, model: String? = nil, effort: String? = nil) {
    self.agent = agent
    self.account = account
    self.model = model
    self.effort = effort
  }
}

/// A line of a menu; picking it sends its `choice` back, none for a role's Auto.
public struct ChoiceOption: Codable, Equatable, Sendable {
  public let label: String
  public let group: String?
  public let choice: ModelChoice?
  public let chosen: Bool

  public init(label: String, group: String? = nil, choice: ModelChoice?, chosen: Bool = false) {
    self.label = label
    self.group = group
    self.choice = choice
    self.chosen = chosen
  }
}

/// Who answers: a chat's model, or the agent of an Orchestrator's role.
public struct ChoicePicker: Codable, Equatable, Sendable, Identifiable {
  /// `chat`, `planning`, `execution` or `review`.
  public let role: String
  public let label: String
  public let options: [ChoiceOption]
  /// The effort in use, for a model that has efforts.
  public let effort: String?
  public let efforts: [ChoiceOption]

  public var id: String { role }

  public init(role: String, label: String, options: [ChoiceOption], effort: String? = nil, efforts: [ChoiceOption] = []) {
    self.role = role
    self.label = label
    self.options = options
    self.effort = effort
    self.efforts = efforts
  }

  /// The options under each account, in the desktop's order.
  public var groups: [ChoiceGroup] {
    var groups: [ChoiceGroup] = []
    for option in options {
      if let last = groups.indices.last, groups[last].name == option.group {
        groups[last].options.append(option)
      } else {
        groups.append(ChoiceGroup(id: groups.count, name: option.group, options: [option]))
      }
    }
    return groups
  }
}

public struct ChoiceGroup: Equatable, Sendable, Identifiable {
  public let id: Int
  public let name: String?
  public internal(set) var options: [ChoiceOption]
}

/// `chat.choices`' answer: what can be chosen for a chat or session.
public struct ChatChoices: Codable, Equatable, Sendable {
  /// The desktop is still reading its accounts: ask again.
  public let reading: Bool
  public let pickers: [ChoicePicker]
  /// Who gets a session's next message, `planning` or `execution`, while
  /// that can be chosen.
  public let next: String?

  public init(reading: Bool = false, pickers: [ChoicePicker], next: String? = nil) {
    self.reading = reading
    self.pickers = pickers
    self.next = next
  }
}
