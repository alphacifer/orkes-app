import Foundation
import Observation

@MainActor
@Observable
public final class DesktopsViewModel {
  public enum Status: Equatable, Sendable {
    case checking
    case online([Project])
    case offline
    case notPaired
    case failed(String)
  }

  public struct Row: Identifiable, Equatable {
    public var id: String { desktop.id }
    public let desktop: PairedDesktop
    public var status: Status
  }

  public private(set) var rows: [Row] = []
  public private(set) var error: String?
  private let link: RemoteLink
  private let store: DesktopStore

  public init(link: RemoteLink, store: DesktopStore) {
    self.link = link
    self.store = store
    do {
      rows = try store.load().map { Row(desktop: $0, status: .checking) }
    } catch {
      self.error = "The paired desktops could not be read."
    }
  }

  public func refresh() async {
    for index in rows.indices { rows[index].status = .checking }
    await withTaskGroup(of: (String, Status).self) { group in
      for row in rows {
        let desktop = row.desktop
        let link = link
        group.addTask { (desktop.id, await Self.status(of: desktop, link: link)) }
      }
      for await (id, status) in group {
        if let index = rows.firstIndex(where: { $0.id == id }) {
          rows[index].status = status
        }
      }
    }
  }

  public func add(_ desktop: PairedDesktop) {
    rows.removeAll { $0.id == desktop.id }
    rows.append(Row(desktop: desktop, status: .checking))
    save()
  }

  public func remove(_ id: String) {
    rows.removeAll { $0.id == id }
    save()
  }

  private func save() {
    do {
      try store.save(rows.map(\.desktop))
      error = nil
    } catch {
      self.error = "The paired desktops could not be saved."
    }
  }

  nonisolated static func status(of desktop: PairedDesktop, link: RemoteLink) async -> Status {
    do {
      return .online(try await link.hello(desktop).projects)
    } catch ConnectionError.offline {
      return .offline
    } catch ConnectionError.closedByDesktop {
      return .notPaired
    } catch NoiseError.rejected {
      return .notPaired
    } catch {
      return .failed(PairingViewModel.describe(error))
    }
  }
}
