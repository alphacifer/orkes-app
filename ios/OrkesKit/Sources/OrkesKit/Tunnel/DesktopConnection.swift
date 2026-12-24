import Foundation

/// An open session with a paired desktop: requests answered by id, an
/// answer too large for one message joined from its `rpc.part`s, and the
/// desktop's notifications in order. A message the session cannot read
/// ends it, and every request waiting fails.
public actor DesktopConnection {
  private let socket: PhoneSocket
  private var session: Session
  private var nextId = 1
  private var waiting: [Int: CheckedContinuation<JSONValue, Error>] = [:]
  private var parts: [Int: [Int: String]] = [:]
  private var ended: Error?
  private var reader: Task<Void, Never>?
  private let notify: AsyncStream<Message>.Continuation
  public nonisolated let notifications: AsyncStream<Message>

  init(socket: PhoneSocket, session: Session) {
    self.socket = socket
    self.session = session
    (notifications, notify) = AsyncStream.makeStream(of: Message.self)
  }

  func start() {
    reader = Task { await self.read() }
  }

  public func call(_ method: String, _ params: JSONValue = .object([:])) async throws -> JSONValue {
    if let ended { throw ended }
    let id = nextId
    nextId += 1
    let frame = try session.encrypt(Message.request(id: id, method: method, params: params).encoded())
    return try await withCheckedThrowingContinuation { continuation in
      waiting[id] = continuation
      Task {
        do { try await self.socket.send(frame) } catch { self.end(error) }
      }
    }
  }

  public func call<T: Decodable & Sendable>(_ method: String, _ params: JSONValue = .object([:]), as type: T.Type) async throws -> T {
    try await call(method, params).decode(type)
  }

  public func close() {
    end(ConnectionError.closedByDesktop)
    socket.close()
  }

  private func read() async {
    while ended == nil {
      do {
        let data = try await socket.receive()
        guard let message = Message.decode(try session.decrypt(data)) else { throw PairingError.unexpected }
        try receive(message)
      } catch {
        end(error)
      }
    }
  }

  private func receive(_ message: Message) throws {
    if message.method == "rpc.part" {
      let part = try (message.params ?? .null).decode(Part.self)
      var pieces = parts[part.id, default: [:]]
      pieces[part.index] = part.data
      guard pieces.count == part.count else {
        parts[part.id] = pieces
        return
      }
      parts[part.id] = nil
      let text = (0..<part.count).compactMap { pieces[$0] }.joined()
      guard let whole = Message.decode(Data(text.utf8)) else { throw PairingError.unexpected }
      return try receive(whole)
    }
    guard let id = message.id, message.method == nil else {
      notify.yield(message)
      return
    }
    guard let continuation = waiting.removeValue(forKey: id) else { return }
    if let error = message.error {
      continuation.resume(throwing: error)
    } else {
      continuation.resume(returning: message.result ?? .null)
    }
  }

  private func end(_ error: Error) {
    guard ended == nil else { return }
    ended = error
    for continuation in waiting.values { continuation.resume(throwing: error) }
    waiting = [:]
    notify.finish()
    reader?.cancel()
  }

  private struct Part: Decodable {
    let id: Int
    let index: Int
    let count: Int
    let data: String
  }
}
