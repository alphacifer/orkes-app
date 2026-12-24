import Foundation
import Testing

@testable import OrkesKit

@MainActor
struct ChatViewModelTests {
  let desktop = FakeDesktop()
  let project = Project(id: "/work/orkes", name: "orkes")

  func model(chat: String?, tunnel: FakeTunnel) -> ChatViewModel {
    let client = RemoteClient(opener: FakeOpener(tunnel: tunnel), identity: .init(), phoneName: "Lily's iPhone")
    let session = DesktopSession(link: client, desktop: PairedDesktop(offer: desktop.offer, pairedAt: Date()))
    return ChatViewModel(session: session, project: project, chat: chat, title: "Fix the build")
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
