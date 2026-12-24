import OrkesKit
import SwiftUI

struct ChatsView: View {
  let model: ChatsViewModel

  var body: some View {
    LoadedView(state: model.state) { chats in
      List(chats) { chat in
        NavigationLink {
          ChatView(model: model.chat(chat))
        } label: {
          VStack(alignment: .leading, spacing: 4) {
            Text(chat.title.isEmpty ? "Untitled" : chat.title).lineLimit(1)
            HStack {
              Text(chat.kind == "orchestrator" ? "Orchestrator" : "Chat")
              if chat.state != "idle" {
                Text(chat.state == "waiting" ? "· Waiting for you" : "· Working")
                  .foregroundStyle(chat.state == "waiting" ? .orange : .green)
              }
            }
            .font(.caption)
            .foregroundStyle(.secondary)
          }
        }
      }
      .overlay {
        if chats.isEmpty { ContentUnavailableView("No Chats", systemImage: "bubble.left.and.bubble.right") }
      }
    }
    .navigationTitle("Chats")
    .toolbar {
      NavigationLink {
        ChatView(model: model.newChat())
      } label: {
        Label("New Chat", systemImage: "square.and.pencil")
      }
    }
    .task { await model.load() }
    .refreshable { await model.load() }
  }
}

struct ChatView: View {
  @Bindable var model: ChatViewModel

  var body: some View {
    ScrollViewReader { proxy in
      ScrollView {
        LazyVStack(alignment: .leading, spacing: 12) {
          ForEach(Array(model.entries.enumerated()), id: \.offset) { position, entry in
            EntryView(entry: entry) { option in
              Task { await model.answer(position, option: option) }
            }
            .id(position)
          }
        }
        .padding()
      }
      .onChange(of: model.entries.count) {
        proxy.scrollTo(model.entries.count - 1, anchor: .bottom)
      }
    }
    .overlay {
      if model.loading { ProgressView() }
    }
    .safeAreaInset(edge: .bottom) {
      VStack(spacing: 6) {
        if let error = model.error {
          Text(error).font(.caption).foregroundStyle(.red)
        }
        HStack {
          TextField("Message", text: $model.draft, axis: .vertical)
            .textFieldStyle(.roundedBorder)
            .lineLimit(1...5)
          if model.working {
            Button("Stop", systemImage: "stop.circle") { Task { await model.stop() } }
          }
          Button("Send", systemImage: "arrow.up.circle.fill") { Task { await model.send() } }
            .disabled(model.sending || model.draft.isEmpty)
        }
        .labelStyle(.iconOnly)
        .font(.title2)
      }
      .padding()
      .background(.bar)
    }
    .navigationTitle(model.title)
    .navigationBarTitleDisplayMode(.inline)
    .task { await model.follow() }
    .onDisappear { Task { await model.close() } }
  }
}

struct EntryView: View {
  let entry: ChatEntry
  let answer: (String) -> Void

  var body: some View {
    switch entry.kind {
    case "user":
      Text(entry.text)
        .padding(10)
        .background(.tint.opacity(0.15), in: .rect(cornerRadius: 12))
        .frame(maxWidth: .infinity, alignment: .trailing)
    case "agent":
      Text(markdown(entry.text)).textSelection(.enabled)
    case "tool":
      Label(entry.text, systemImage: toolIcon)
        .font(.caption)
        .foregroundStyle(.secondary)
    case "phase":
      VStack(spacing: 2) {
        Divider()
        Text(entry.text).font(.caption.bold())
        if let detail = entry.detail { Text(detail).font(.caption2).foregroundStyle(.secondary) }
      }
    case "permission":
      VStack(alignment: .leading, spacing: 8) {
        Label(entry.text, systemImage: "hand.raised").font(.subheadline.bold())
        if let chosen = entry.chosen {
          Text("Answered: \(entry.options?.first { $0.id == chosen }?.name ?? chosen)")
            .font(.caption).foregroundStyle(.secondary)
        } else {
          ForEach(entry.options ?? []) { option in
            Button(option.name) { answer(option.id) }
              .buttonStyle(.bordered)
              .tint(option.kind.hasPrefix("reject") ? .red : .accentColor)
          }
        }
      }
      .padding(10)
      .background(.orange.opacity(0.12), in: .rect(cornerRadius: 12))
    case "thought":
      // The agent's reasoning, kept by the desktop but not shown.
      EmptyView()
    default:
      Text(entry.text).font(.caption).foregroundStyle(.secondary)
    }
  }

  private var toolIcon: String {
    switch entry.detail {
    case "done": "checkmark.circle"
    case "failed": "xmark.circle"
    default: "gearshape"
    }
  }

  private func markdown(_ text: String) -> AttributedString {
    (try? AttributedString(
      markdown: text, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)))
      ?? AttributedString(text)
  }
}
