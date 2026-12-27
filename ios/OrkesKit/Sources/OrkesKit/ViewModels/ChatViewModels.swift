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
    ChatViewModel(session: session, project: project, chat: summary.id, kind: summary.kind, title: summary.title)
  }

  public func newChat() -> ChatViewModel {
    ChatViewModel(session: session, project: project, chat: nil, title: "New Chat")
  }

  /// A new Orchestrator session, planned and then executed, started by its first message.
  public func newSession() -> ChatViewModel {
    ChatViewModel(session: session, project: project, chat: nil, kind: "orchestrator", title: "New Session")
  }
}

/// Each request that changes something carries an id made once, so a repeat
/// after a reconnect runs once.
@MainActor
@Observable
public final class ChatViewModel {
  public private(set) var entries: [ChatEntry] = []
  /// The messages sent that the desktop's chat does not show yet: on their
  /// way, or waiting there for the turn under way to end.
  public private(set) var pending: [String] = []
  /// `idle`, `working` or `waiting`.
  public private(set) var state = "idle"
  public private(set) var loading = true
  public private(set) var error: String?
  public private(set) var sending = false
  public private(set) var choices: ChatChoices?
  /// The desktop is too old to say what can be chosen.
  public private(set) var desktopTooOld = false
  public var draft = ""
  public let title: String
  private(set) var chat: String?
  /// `chat` or `orchestrator`.
  private let kind: String
  /// The index of `entries[0]` in the desktop's chat.
  private var first = 0
  private let session: DesktopSession
  private let project: Project

  init(session: DesktopSession, project: Project, chat: String?, kind: String = "chat", title: String) {
    self.session = session
    self.project = project
    self.chat = chat
    self.kind = kind
    self.title = title
  }

  public var working: Bool { state != "idle" }

  /// What goes on while no reply is being written; nil when nothing does,
  /// or the agent waits for leave.
  public var activity: String? {
    if state == "idle" { return pending.isEmpty ? nil : "Sending…" }
    if state == "waiting" { return nil }
    switch entries.last?.kind {
    case "agent": return nil
    case "thought": return "Thinking…"
    default: return "Working…"
    }
  }

  /// A new session waits for its choices: a desktop that has none to give
  /// is too old to start one, and would start a chat.
  public var canSend: Bool {
    !sending && !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
      && (chat != nil || kind == "chat" || choices != nil)
  }

  public static func opening(session: DesktopSession, chat: String) -> ChatViewModel {
    ChatViewModel(session: session, project: Project(id: "", name: ""), chat: chat, title: "Chat")
  }

  public func follow() async {
    var settled = false
    while !Task.isCancelled {
      guard let chat else {
        loading = false
        if !settled { settled = await loadChoices() }
        try? await Task.sleep(for: settled ? .milliseconds(300) : .seconds(1))
        continue
      }
      do {
        let connection = try await session.open()
        let opened = try await connection.call("chat.open", .object(["chat": .string(chat)]), as: OpenedChat.self)
        first = opened.first
        entries = opened.entries
        state = opened.state
        for entry in entries { arrived(entry) }
        loading = false
        error = nil
        // Beside the entries, which do not wait for them.
        Task { await loadChoices() }
        for await message in connection.notifications {
          if message.method == "chat.choices_changed" {
            Task { await loadChoices() }
          } else {
            apply(message)
          }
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
    guard canSend else { return }
    sending = true
    defer { sending = false }
    // It shows at once, before the desktop has it.
    pending.append(text)
    draft = ""
    var params = target
    params["text"] = .string(text)
    params["op"] = .string(UUID().uuidString)
    do {
      let answer = try await session.call("chat.send", .object(params), as: ChatId.self)
      chat = answer.chat
      error = nil
    } catch {
      if let sent = pending.lastIndex(of: text) { pending.remove(at: sent) }
      if draft.isEmpty { draft = text }
      self.error = explain(error)
    }
  }

  /// The chat a request is about: this one, or the new one it would start.
  private var target: [String: JSONValue] {
    if let chat { return ["chat": .string(chat)] }
    return ["project": .string(project.id), "kind": .string(kind)]
  }

  /// Reads what can be chosen; false to ask again later: the desktop is
  /// out of reach, or still reads its accounts. A desktop too old to say
  /// leaves a chat without choices.
  @discardableResult
  public func loadChoices() async -> Bool {
    do {
      let read = try await session.call("chat.choices", .object(target), as: ChatChoices.self)
      choices = read
      desktopTooOld = false
      if chat == nil { error = nil }
      return !read.reading
    } catch let error as RPCError {
      desktopTooOld = error.code == RPCError.methodNotFound
      if !desktopTooOld {
        self.error = explain(error)
      } else if chat == nil, kind != "chat" {
        self.error = "Update Orkes on the desktop to start a session from here."
      }
      return true
    } catch {
      self.error = explain(error)
      return false
    }
  }

  public func choose(_ option: ChoiceOption, for picker: ChoicePicker) async {
    var params = target
    params["role"] = .string(picker.role)
    params["choice"] = (try? JSONValue(encoding: option.choice)) ?? .null
    await change("chat.choose", params)
  }

  /// Has `role`, `planning` or `execution`, get the next message.
  public func sendNext(to role: String) async {
    var params = target
    params["role"] = .string(role)
    await change("chat.next", params)
  }

  private func change(_ method: String, _ params: [String: JSONValue]) async {
    var params = params
    params["op"] = .string(UUID().uuidString)
    do {
      choices = try await session.call(method, .object(params), as: ChatChoices.self)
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

  /// The desktop's chat has `entry`: a message sent from here is no longer
  /// on its way.
  private func arrived(_ entry: ChatEntry) {
    if entry.kind == "user", let sent = pending.firstIndex(of: entry.text) { pending.remove(at: sent) }
  }

  func apply(_ message: Message) {
    switch message.method {
    case "chat.entry":
      guard let event = try? message.params?.decode(ChatEntryEvent.self), event.chat == chat else { return }
      let position = event.index - first
      if position >= 0, position < entries.count {
        if entries[position] != event.entry { arrived(event.entry) }
        entries[position] = event.entry
      } else if position == entries.count {
        arrived(event.entry)
        entries.append(event.entry)
      }
    case "chat.delta":
      guard let event = try? message.params?.decode(ChatDeltaEvent.self), event.chat == chat else { return }
      let position = event.index - first
      // One told before the chat was opened is in its entries already.
      guard entries.indices.contains(position), entries[position].text.utf16.count == event.at else { return }
      entries[position].text += event.text
    case "chat.status":
      guard let event = try? message.params?.decode(ChatStatusEvent.self), event.chat == chat else { return }
      state = event.state
      // A message the desktop took out of its queue never arrives.
      if state == "idle" { pending = [] }
    default:
      break
    }
  }
}

public enum PermissionErrorCode {
  public static let alreadyAnswered = -32_010
}
