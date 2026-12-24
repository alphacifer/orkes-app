import Foundation

public protocol PhoneSocket: Sendable {
  func send(_ data: Data) async throws
  func receive() async throws -> Data
  func close()
}

public protocol SocketOpener: Sendable {
  func open(relay: URL, token: String, desktopId: String) async throws -> PhoneSocket
}

public enum ConnectionError: Error, Equatable, Sendable {
  case offline
  case refused
  /// The desktop ended the connection: it does not know this phone, or the
  /// pairing code was used or expired.
  case closedByDesktop
  case failed(String)
}

public struct URLSessionSocketOpener: SocketOpener {
  public init() {}

  public func open(relay: URL, token: String, desktopId: String) async throws -> PhoneSocket {
    guard var components = URLComponents(url: relay, resolvingAgainstBaseURL: false) else {
      throw ConnectionError.failed("invalid tunnel address")
    }
    components.scheme = components.scheme == "http" ? "ws" : "wss"
    components.path = (components.path.hasSuffix("/") ? String(components.path.dropLast()) : components.path) + "/v1/phone"
    components.queryItems = [URLQueryItem(name: "desktop", value: desktopId)]
    guard let url = components.url else { throw ConnectionError.failed("invalid tunnel address") }
    var request = URLRequest(url: url)
    request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
    let task = URLSession.shared.webSocketTask(with: request)
    task.maximumMessageSize = 70_000
    task.resume()
    return URLSessionSocket(task: task)
  }
}

final class URLSessionSocket: PhoneSocket, @unchecked Sendable {
  // URLSessionWebSocketTask is thread-safe; it is only held here.
  private let task: URLSessionWebSocketTask

  init(task: URLSessionWebSocketTask) {
    self.task = task
  }

  func send(_ data: Data) async throws {
    do {
      try await task.send(.data(data))
    } catch {
      throw describe(error)
    }
  }

  func receive() async throws -> Data {
    do {
      switch try await task.receive() {
      case .data(let data): return data
      case .string(let text): return Data(text.utf8)
      @unknown default: throw ConnectionError.failed("unknown message")
      }
    } catch {
      throw describe(error)
    }
  }

  func close() {
    task.cancel(with: .normalClosure, reason: nil)
  }

  private func describe(_ error: Error) -> ConnectionError {
    if let response = task.response as? HTTPURLResponse {
      switch response.statusCode {
      case 404: return .offline
      case 401: return .refused
      case 101: break
      default: return .failed("the tunnel answered \(response.statusCode)")
      }
    }
    switch task.closeCode {
    case .normalClosure: return .closedByDesktop
    case .invalid: return .failed(error.localizedDescription)
    default:
      // 4410: the desktop left the tunnel.
      return task.closeCode.rawValue == 4410 ? .offline : .failed(error.localizedDescription)
    }
  }
}
