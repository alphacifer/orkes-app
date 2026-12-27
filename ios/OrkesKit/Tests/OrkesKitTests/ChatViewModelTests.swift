import Foundation
import Testing

@testable import OrkesKit

@MainActor
struct ChatViewModelTests {
  let desktop = FakeDesktop()
  let project = Project(id: "/work/orkes", name: "orkes")

  func model(chat: String?, kind: String = "chat", tunnel: FakeTunnel) -> ChatViewModel {
    let client = RemoteClient(opener: FakeOpener(tunnel: tunnel), identity: .init(), phoneName: "Lily's iPhone")
    let session = DesktopSession(link: client, desktop: PairedDesktop(offer: desktop.offer, pairedAt: Date()))
    return ChatViewModel(session: session, project: project, chat: chat, kind: kind, title: "Fix the build")
  }

  nonisolated static func value(_ value: some Encodable) -> JSONValue {
    (try? JSONDecoder().decode(JSONValue.self, from: JSONEncoder().encode(value))) ?? .null
  }

  nonisolated static func answer(_ message: Message, _ value: some Encodable) -> Message {
    var answer = Message(id: message.id)
    answer.result = Self.value(value)
    return answer
  }

  @Test func followsAReplyAsItStreams() async throws {
    let tunnel = FakeTunnel(desktop: desktop) { message in
      guard let message, message.method == "chat.open" else { return [] }
      return [
        Self.answer(message, OpenedChat(first: 3, entries: [ChatEntry(kind: "user", text: "Fix it")], state: "working")),
        .notification("chat.entry", params: Self.value(ChatEntryEvent(chat: "c1", index: 4, entry: ChatEntry(kind: "agent", text: "On")))),
        .notification(
          "chat.entry", params: Self.value(ChatEntryEvent(chat: "c1", index: 4, entry: ChatEntry(kind: "agent", text: "On it.")))),
        .notification("chat.entry", params: Self.value(ChatEntryEvent(chat: "other", index: 4, entry: ChatEntry(kind: "agent", text: "No")))),
        .notification("chat.status", params: Self.value(ChatStatusEvent(chat: "c1", state: "idle"))),
      ]
    }
    let model = model(chat: "c1", tunnel: tunnel)
    let following = Task { await model.follow() }
    defer { following.cancel() }

    for _ in 0..<100 where model.state != "idle" || model.loading { try await Task.sleep(for: .milliseconds(10)) }

    #expect(model.entries == [ChatEntry(kind: "user", text: "Fix it"), ChatEntry(kind: "agent", text: "On it.")])
    #expect(model.state == "idle")
  }

  @Test func aReplyGoesOnByWhatItGained() async throws {
    let delta = { @Sendable (at: Int, text: String) in
      Message.notification("chat.delta", params: Self.value(ChatDeltaEvent(chat: "c1", index: 0, at: at, text: text)))
    }
    let tunnel = FakeTunnel(desktop: desktop) { message in
      guard let message, message.method == "chat.open" else { return [] }
      return [
        Self.answer(message, OpenedChat(first: 0, entries: [ChatEntry(kind: "agent", text: "\u{1F600} On")], state: "working")),
        // Told before the chat was opened, so it is there already.
        delta(3, "On"),
        delta(5, " it"),
        delta(8, "."),
        .notification("chat.status", params: Self.value(ChatStatusEvent(chat: "c1", state: "idle"))),
      ]
    }
    let model = model(chat: "c1", tunnel: tunnel)
    let following = Task { await model.follow() }
    defer { following.cancel() }

    for _ in 0..<100 where model.state != "idle" || model.loading { try await Task.sleep(for: .milliseconds(10)) }

    #expect(model.entries.map(\.text) == ["\u{1F600} On it."])
  }

  @Test func aMessageShowsUntilTheDesktopHasIt() async {
    let tunnel = FakeTunnel(desktop: desktop) { message in
      guard let message, message.method == "chat.send" else { return [] }
      return [Self.answer(message, ChatId(chat: "c1"))]
    }
    let model = model(chat: "c1", tunnel: tunnel)
    model.draft = "Add tests"
    await model.send()
    #expect(model.pending == ["Add tests"])
    #expect(model.activity == "Sending…")

    let entry = ChatEntryEvent(chat: "c1", index: 0, entry: ChatEntry(kind: "user", text: "Add tests"))
    model.apply(.notification("chat.entry", params: Self.value(entry)))
    #expect(model.pending.isEmpty)
    #expect(model.entries == [ChatEntry(kind: "user", text: "Add tests")])
  }

  @Test func aMessageNotSentIsWrittenAgain() async {
    let tunnel = FakeTunnel(desktop: desktop) { message in
      guard let message, message.method == "chat.send" else { return [] }
      var answer = Message(id: message.id)
      answer.error = RPCError(code: -32_602, message: "no agent is set up")
      return [answer]
    }
    let model = model(chat: nil, tunnel: tunnel)
    model.draft = "Add tests"
    await model.send()

    #expect(model.pending.isEmpty)
    #expect(model.draft == "Add tests")
    #expect(model.error == "no agent is set up")
  }

  @Test func sendingStartsAChatOnce() async {
    let tunnel = FakeTunnel(desktop: desktop) { message in
      guard let message, message.method == "chat.send" else { return [] }
      return [Self.answer(message, ChatId(chat: "c9"))]
    }
    let model = model(chat: nil, tunnel: tunnel)
    model.draft = "Add tests"
    await model.send()

    #expect(model.chat == "c9")
    #expect(model.draft.isEmpty)
    let sent = await tunnel.heard.first { $0.method == "chat.send" }
    guard case .object(let params) = sent?.params else { Issue.record("no params"); return }
    #expect(params["text"] == .string("Add tests"))
    #expect(params["chat"] == nil)
    #expect(params["op"] != nil)
  }

  static let opus = ModelChoice(agent: "claude", account: "work", model: "opus")

  nonisolated static func choices(next: String? = nil) -> ChatChoices {
    ChatChoices(
      pickers: [
        ChoicePicker(
          role: "planning", label: "Auto",
          options: [
            ChoiceOption(label: "Auto", choice: nil, chosen: true),
            ChoiceOption(label: "Opus", choice: ModelChoice(agent: "claude", account: "work", model: "opus")),
          ])
      ], next: next)
  }

  @Test func aNewSessionStartsOnceItsChoicesAreRead() async {
    let tunnel = FakeTunnel(desktop: desktop) { message in
      switch message?.method {
      case "chat.choices": [Self.answer(message!, Self.choices())]
      case "chat.send": [Self.answer(message!, ChatId(chat: "s1"))]
      default: []
      }
    }
    let model = model(chat: nil, kind: "orchestrator", tunnel: tunnel)
    model.draft = "Add tests"
    #expect(!model.canSend)

    await model.loadChoices()
    #expect(model.canSend)
    await model.send()

    #expect(model.chat == "s1")
    let sent = await tunnel.heard.first { $0.method == "chat.send" }
    guard case .object(let params) = sent?.params else { Issue.record("no params"); return }
    #expect(params["kind"] == .string("orchestrator"))
    #expect(params["project"] == .string("/work/orkes"))
  }

  @Test func anOldDesktopStartsNoSession() async {
    let tunnel = FakeTunnel(desktop: desktop) { message in
      guard let message, message.method == "chat.choices" else { return [] }
      var answer = Message(id: message.id)
      answer.error = RPCError(code: -32_601, message: "unknown method")
      return [answer]
    }
    let model = model(chat: nil, kind: "orchestrator", tunnel: tunnel)
    model.draft = "Add tests"
    await model.loadChoices()

    #expect(!model.canSend)
    #expect(model.error != nil)
  }

  @Test func anOldDesktopsChatSaysWhyThereIsNoChoice() async {
    let tunnel = FakeTunnel(desktop: desktop) { message in
      guard let message, message.method == "chat.choices" else { return [] }
      var answer = Message(id: message.id)
      answer.error = RPCError(code: -32_601, message: "unknown method")
      return [answer]
    }
    let model = model(chat: "c1", tunnel: tunnel)
    await model.loadChoices()

    #expect(model.desktopTooOld)
    #expect(model.error == nil)
  }

  @Test func choosingSendsTheOptionBack() async throws {
    let tunnel = FakeTunnel(desktop: desktop) { message in
      switch message?.method {
      case "chat.choices": [Self.answer(message!, Self.choices())]
      case "chat.choose": [Self.answer(message!, Self.choices(next: "planning"))]
      default: []
      }
    }
    let model = model(chat: "s1", kind: "orchestrator", tunnel: tunnel)
    await model.loadChoices()
    guard let picker = model.choices?.pickers.first else { Issue.record("no picker"); return }
    await model.choose(picker.options[1], for: picker)
    await model.choose(picker.options[0], for: picker)

    #expect(model.choices?.next == "planning")
    let sent = await tunnel.heard.filter { $0.method == "chat.choose" }.compactMap { message -> [String: JSONValue]? in
      guard case .object(let params) = message.params else { return nil }
      return params
    }
    #expect(sent.first?["role"] == .string("planning"))
    #expect(sent.first?["chat"] == .string("s1"))
    #expect(try sent.first?["choice"]?.decode(ModelChoice.self) == Self.opus)
    #expect(sent.last?["choice"] == .null)
  }

  @Test func answersAPermissionByItsIndex() async {
    let tunnel = FakeTunnel(desktop: desktop) { message in
      guard let message, message.method == "permission.answer" else { return [] }
      return [Self.answer(message, JSONValue.object([:]))]
    }
    let model = model(chat: "c1", tunnel: tunnel)
    await model.answer(2, option: "allow")
    let sent = await tunnel.heard.first { $0.method == "permission.answer" }
    guard case .object(let params) = sent?.params else { Issue.record("no params"); return }
    #expect(params["index"] == .number(2))
    #expect(params["option"] == .string("allow"))
  }
}
