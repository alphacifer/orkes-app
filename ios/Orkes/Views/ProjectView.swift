import OrkesKit
import SwiftUI

struct ProjectView: View {
  let session: DesktopSession
  let project: Project

  var body: some View {
    List {
      NavigationLink("Chats") {
        ChatsView(model: ChatsViewModel(session: session, project: project))
      }
      NavigationLink("Files") {
        FolderView(model: FolderViewModel(session: session, project: project))
      }
      NavigationLink("Source Control") {
        ChangesView(model: ChangesViewModel(session: session, project: project))
      }
    }
    .navigationTitle(project.name)
  }
}

struct LoadedView<Value: Equatable & Sendable, Content: View>: View {
  let state: Loaded<Value>
  @ViewBuilder let content: (Value) -> Content

  var body: some View {
    switch state {
    case .loading: ProgressView()
    case .loaded(let value): content(value)
    case .failed(let reason):
      ContentUnavailableView("Not Available", systemImage: "exclamationmark.triangle", description: Text(reason))
    }
  }
}

struct FolderView: View {
  let model: FolderViewModel

  var body: some View {
    LoadedView(state: model.state) { entries in
      List(entries) { entry in
        if entry.folder {
          NavigationLink {
            FolderView(model: model.folder(entry))
          } label: {
            Label(entry.name, systemImage: "folder")
          }
        } else {
          NavigationLink {
            FileView(model: model.file(entry))
          } label: {
            Label(entry.name, systemImage: "doc.text")
          }
        }
      }
      .overlay {
        if entries.isEmpty { ContentUnavailableView("Empty Folder", systemImage: "folder") }
      }
    }
    .navigationTitle(model.title)
    .task { await model.load() }
    .refreshable { await model.load() }
  }
}

struct FileView: View {
  let model: FileViewModel

  var body: some View {
    LoadedView(state: model.state) { text in
      ScrollView([.vertical, .horizontal]) {
        Text(text)
          .font(.system(.footnote, design: .monospaced))
          .textSelection(.enabled)
          .padding()
          .frame(maxWidth: .infinity, alignment: .leading)
      }
    }
    .navigationTitle(model.title)
    .navigationBarTitleDisplayMode(.inline)
    .task { await model.load() }
  }
}

struct ChangesView: View {
  let model: ChangesViewModel

  var body: some View {
    LoadedView(state: model.state) { repositories in
      List {
        ForEach(repositories) { repository in
          Section("\(repository.name) · \(repository.branch)") {
            changes("Staged", repository.staged, staged: true)
            changes("Changes", repository.unstaged, staged: false)
            changes("Conflicts", repository.conflicts, staged: false)
            if repository.staged.isEmpty, repository.unstaged.isEmpty, repository.conflicts.isEmpty {
              Text("No changes").foregroundStyle(.secondary)
            }
          }
        }
      }
      .overlay {
        if repositories.isEmpty {
          ContentUnavailableView("No Repository", systemImage: "arrow.triangle.branch")
        }
      }
    }
    .navigationTitle("Source Control")
    .task { await model.load() }
    .refreshable { await model.load() }
  }

  @ViewBuilder
  private func changes(_ title: String, _ changes: [FileChange], staged: Bool) -> some View {
    if !changes.isEmpty {
      Text(title).font(.caption).foregroundStyle(.secondary)
      ForEach(changes, id: \.self) { change in
        NavigationLink {
          DiffView(model: model.diff(change, staged: staged))
        } label: {
          HStack {
            Text(URL(fileURLWithPath: change.path).lastPathComponent)
            Spacer()
            Text(change.kind.replacingOccurrences(of: "_", with: " ")).font(.caption).foregroundStyle(.secondary)
          }
        }
      }
    }
  }
}

struct DiffView: View {
  let model: DiffViewModel

  var body: some View {
    LoadedView(state: model.state) { lines in
      ScrollView([.vertical, .horizontal]) {
        LazyVStack(alignment: .leading, spacing: 0) {
          ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
            Text(prefix(line.kind) + line.text)
              .font(.system(.footnote, design: .monospaced))
              .padding(.horizontal)
              .frame(maxWidth: .infinity, alignment: .leading)
              .background(color(line.kind))
          }
        }
      }
      .overlay {
        if lines.isEmpty { ContentUnavailableView("No Differences", systemImage: "equal") }
      }
    }
    .navigationTitle(model.title)
    .navigationBarTitleDisplayMode(.inline)
    .task { await model.load() }
  }

  private func prefix(_ kind: String) -> String {
    switch kind {
    case "added": "+ "
    case "removed": "- "
    default: "  "
    }
  }

  private func color(_ kind: String) -> Color {
    switch kind {
    case "added": .green.opacity(0.15)
    case "removed": .red.opacity(0.15)
    default: .clear
    }
  }
}
