import Foundation
import Observation

@MainActor
@Observable
public final class PairingViewModel {
  public enum State: Equatable {
    case scanning
    case connecting
    case awaitingApproval(desktop: String)
    case paired(desktop: String)
    case failed(String)
  }

  public private(set) var state: State = .scanning
  private let link: RemoteLink
  private let desktops: DesktopsViewModel

  public init(link: RemoteLink, desktops: DesktopsViewModel) {
    self.link = link
    self.desktops = desktops
  }

  public func scanned(_ text: String) async {
    guard state == .scanning else { return }
    guard let offer = PairingOffer(link: text) else {
      state = .failed("This QR code is not an Orkes pairing code.")
      return
    }
    state = .connecting
    do {
      let desktop = try await link.pair(offer) { [weak self] progress in
        Task { @MainActor in
          if progress == .awaitingApproval, self?.state == .connecting {
            self?.state = .awaitingApproval(desktop: offer.name)
          }
        }
      }
      desktops.add(desktop)
      state = .paired(desktop: desktop.name)
    } catch {
      state = .failed(Self.describe(error))
    }
  }

  public func scanAgain() {
    state = .scanning
  }

  nonisolated static func describe(_ error: Error) -> String {
    switch error {
    case PairingError.expired, ConnectionError.closedByDesktop:
      "The code expired or was already used. Show a new one in Orkes."
    case PairingError.rejected: "Pairing was refused in Orkes."
    case ConnectionError.offline: "The desktop is not connected to its tunnel."
    case ConnectionError.refused: "The tunnel refused the code's token."
    case ConnectionError.failed(let reason): "Pairing failed: \(reason)"
    default: "Pairing failed."
    }
  }
}
