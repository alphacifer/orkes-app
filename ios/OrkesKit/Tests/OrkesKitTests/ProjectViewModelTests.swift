import Foundation
import Testing

@testable import OrkesKit

@MainActor
struct ProjectViewModelTests {
  let desktop = FakeDesktop()
  let project = Project(id: "/work/orkes", name: "orkes")

  func session(_ answer: @escaping @Sendable (Message) -> [Message]) -> DesktopSession {
    let tunnel = FakeTunnel(desktop: desktop) { message in message.map(answer) ?? [] }
    let client = RemoteClient(opener: FakeOpener(tunnel: tunnel), identity: .init(), phoneName: "Lily's iPhone")
    return DesktopSession(link: client, desktop: PairedDesktop(offer: desktop.offer, pairedAt: Date()))
  }

  nonisolated static func result(_ message: Message, _ value: some Encodable) -> Message {
    var answer = Message(id: message.id)
    answer.result = try? JSONDecoder().decode(JSONValue.self, from: JSONEncoder().encode(value))
    return answer
  }

  @Test func listsAFolder() async {
    let entries = [FileEntry(name: "src", path: "/work/orkes/src", folder: true)]
    let model = FolderViewModel(session: session { [Self.result($0, FileList(entries: entries))] }, project: project)
    await model.load()
    #expect(model.state == .loaded(entries))
  }

  @Test func aLargeAnswerIsJoinedFromItsParts() async {
    let text = String(repeating: "line of text\n", count: 20_000)
    let model = FileViewModel(
      session: session { message in
        let whole = String(decoding: Self.result(message, FileText(text: text)).encoded(), as: UTF8.self)
        let pieces = stride(from: 0, to: whole.count, by: 8_000).map { start in
          String(whole.dropFirst(start).prefix(8_000))
        }
        // In reverse, to show the order comes from their index.
        return pieces.enumerated().reversed().map { index, piece in
          Message.notification(
            "rpc.part",
            params: .object([
              "id": .number(Double(message.id!)), "index": .number(Double(index)),
              "count": .number(Double(pieces.count)), "data": .string(piece),
            ]))
        }
      },
      project: project.id, path: "/work/orkes/big.txt", title: "big.txt")
    await model.load()
    #expect(model.state == .loaded(text))
  }

  @Test func aBinaryFileSaysSo() async {
    let model = FileViewModel(
      session: session { message in
        var answer = Message(id: message.id)
        answer.error = RPCError(code: FileErrorCode.binary, message: "binary")
        return [answer]
      },
      project: project.id, path: "/work/orkes/logo.png", title: "logo.png")
    await model.load()
    #expect(model.state == .failed("This file is not text."))
  }

  @Test func showsADiff() async {
    let lines = [DiffLine(kind: "removed", text: "old"), DiffLine(kind: "added", text: "new")]
    let changes = ChangesViewModel(session: session { [Self.result($0, Diff(lines: lines))] }, project: project)
    let diff = changes.diff(FileChange(path: "/work/orkes/a.txt", from: nil, kind: "modified"), staged: false)
    await diff.load()
    #expect(diff.state == .loaded(lines))
    #expect(diff.title == "a.txt")
  }
}
