import Foundation
import Observation

@MainActor
@Observable
public final class ChatsViewModel {
  public private(set) var state: Loaded<[ChatSummary]> = .loading
  public let project: Project
  let session: DesktopSession

  public init(session: DesktopSession, project: Project) {
    self.session = session
    self.project = project
  }

  public func load() async {
    do {
      let list = try await session.call("chats.list", .object(["project": .string(project.id)]), as: ChatList.self)
      state = .loaded(list.chats)
    } catch {
      state = .failed(explain(error))
    }
  }

  public func chat(_ summary: ChatSummary) -> ChatViewModel {
    ChatViewModel(session: session, project: project, chat: summary.id, title: summary.title)
  }

  public func newChat() -> ChatViewModel {
    ChatViewModel(session: session, project: project, chat: nil, title: "New Chat")
  }
}

/// Each request that changes something carries an id made once, so a repeat
/// after a reconnect runs once.
@MainActor
@Observable
public final class ChatViewModel {
  public private(set) var entries: [ChatEntry] = []
  /// `idle`, `working` or `waiting`.
  public private(set) var state = "idle"
  public private(set) var loading = true
  public private(set) var error: String?
  public private(set) var sending = false
  public var draft = ""
  public let title: String
  private(set) var chat: String?
  /// The index of `entries[0]` in the desktop's chat.
  private var first = 0
  private let session: DesktopSession
  private let project: Project

  init(session: DesktopSession, project: Project, chat: String?, title: String) {
    self.session = session
    self.project = project
    self.chat = chat
    self.title = title
  }

  public var working: Bool { state != "idle" }

  public static func opening(session: DesktopSession, chat: String) -> ChatViewModel {
    ChatViewModel(session: session, project: Project(id: "", name: ""), chat: chat, title: "Chat")
  }

  public func follow() async {
    while !Task.isCancelled {
      guard let chat else {
        loading = false
        try? await Task.sleep(for: .milliseconds(300))
        continue
      }
      do {
        let connection = try await session.open()
        let opened = try await connection.call("chat.open", .object(["chat": .string(chat)]), as: OpenedChat.self)
        first = opened.first
        entries = opened.entries
        state = opened.state
        loading = false
        error = nil
        for await message in connection.notifications {
          apply(message)
        }
        await session.close()
      } catch is CancellationError {
        return
      } catch {
        loading = false
        self.error = explain(error)
        await session.close()
      }
      try? await Task.sleep(for: .seconds(2))
    }
  }

  public func close() async {
    guard let chat else { return }
    _ = try? await session.call("chat.close", .object(["chat": .string(chat)]), as: JSONValue.self)
  }

  public func send() async {
    let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty else { return }
    sending = true
    defer { sending = false }
    var params: [String: JSONValue] = [
      "project": .string(project.id), "text": .string(text), "op": .string(UUID().uuidString),
    ]
    if let chat { params["chat"] = .string(chat) }
    do {
      let answer = try await session.call("chat.send", .object(params), as: ChatId.self)
      draft = ""
      chat = answer.chat
      error = nil
    } catch {
      self.error = explain(error)
    }
  }

  public func stop() async {
    guard let chat else { return }
    do {
      _ = try await session.call(
        "chat.stop", .object(["chat": .string(chat), "op": .string(UUID().uuidString)]), as: JSONValue.self)
    } catch {
      self.error = explain(error)
    }
  }

  public func answer(_ position: Int, option: String) async {
    guard let chat else { return }
    do {
      _ = try await session.call(
        "permission.answer",
        .object([
          "chat": .string(chat), "index": .number(Double(first + position)), "option": .string(option),
          "op": .string(UUID().uuidString),
        ]),
        as: JSONValue.self)
    } catch let error as RPCError where error.code == PermissionErrorCode.alreadyAnswered {
      self.error = "It was already answered."
    } catch {
      self.error = explain(error)
    }
  }

  func apply(_ message: Message) {
    switch message.method {
    case "chat.entry":
      guard let event = try? message.params?.decode(ChatEntryEvent.self), event.chat == chat else { return }
      let position = event.index - first
      if position >= 0, position < entries.count {
        entries[position] = event.entry
      } else if position == entries.count {
        entries.append(event.entry)
      }
    case "chat.status":
      guard let event = try? message.params?.decode(ChatStatusEvent.self), event.chat == chat else { return }
      state = event.state
    default:
      break
    }
  }
}

public enum PermissionErrorCode {
  public static let alreadyAnswered = -32_010
}
