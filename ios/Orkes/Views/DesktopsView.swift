import OrkesKit
import SwiftUI

struct DesktopsView: View {
  @Bindable var model: DesktopsViewModel
  let link: RemoteLink
  @State private var pairing: PairingViewModel?
  @State private var push = Push.shared

  var body: some View {
    NavigationStack {
      List {
        if let error = model.error {
          Text(error).foregroundStyle(.red)
        }
        ForEach(model.rows) { row in
          NavigationLink {
            DesktopView(row: row, session: DesktopSession(link: link, desktop: row.desktop))
          } label: {
            DesktopRow(row: row)
          }
        }
        .onDelete { offsets in
          for index in offsets { model.remove(model.rows[index].id) }
        }
      }
      .overlay {
        if model.rows.isEmpty {
          ContentUnavailableView(
            "No Desktops",
            systemImage: "desktopcomputer",
            description: Text("In Orkes, open Orchestrator Settings, choose Show QR Code, and scan it.")
          )
        }
      }
      .navigationTitle("Desktops")
      .toolbar {
        Button("Pair", systemImage: "qrcode.viewfinder") {
          pairing = PairingViewModel(link: link, desktops: model)
        }
      }
      .refreshable { await model.refresh() }
      .task { await model.refresh() }
      .sheet(item: $pairing, onDismiss: { Task { await model.refresh() } }) { pairing in
        PairingView(model: pairing)
      }
      .sheet(item: $push.opened) { opened in
        if let desktop = model.rows.first(where: { $0.desktop.desktopId == opened.desktop })?.desktop {
          NavigationStack {
            ChatView(model: ChatViewModel.opening(
              session: DesktopSession(link: link, desktop: desktop), chat: opened.chat))
          }
        } else {
          ContentUnavailableView("Desktop Not Paired", systemImage: "desktopcomputer")
        }
      }
    }
  }
}

extension PairingViewModel: @retroactive Identifiable {}

struct DesktopRow: View {
  let row: DesktopsViewModel.Row

  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      Text(row.desktop.name).font(.headline)
      Label(status.text, systemImage: status.icon)
        .font(.subheadline)
        .foregroundStyle(status.color)
    }
  }

  private var status: (text: String, icon: String, color: Color) {
    switch row.status {
    case .checking: ("Checking…", "ellipsis", .secondary)
    case .online(let projects): ("Online · \(projects.count) project\(projects.count == 1 ? "" : "s")", "circle.fill", .green)
    case .offline: ("Offline", "circle", .secondary)
    case .notPaired: ("Removed in Orkes: pair again or delete it", "exclamationmark.triangle", .orange)
    case .failed(let reason): (reason, "exclamationmark.triangle", .orange)
    }
  }
}

struct DesktopView: View {
  let row: DesktopsViewModel.Row
  let session: DesktopSession

  var body: some View {
    List {
      switch row.status {
      case .online(let projects):
        Section("Projects") {
          ForEach(projects) { project in
            NavigationLink(project.name) { ProjectView(session: session, project: project) }
          }
        }
      default:
        DesktopRow(row: row)
      }
    }
    .navigationTitle(row.desktop.name)
    .onDisappear { Task { await session.close() } }
  }
}
