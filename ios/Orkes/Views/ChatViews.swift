import OrkesKit
import SwiftUI

struct ChatsView: View {
  let model: ChatsViewModel
  @State private var started: Started?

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
      Menu {
        Button("New Chat", systemImage: "bubble.left") { started = Started(model: model.newChat()) }
        Button("New Orchestrator Session", systemImage: "list.bullet.clipboard") {
          started = Started(model: model.newSession())
        }
      } label: {
        Label("New", systemImage: "square.and.pencil")
      }
    }
    .navigationDestination(item: $started) { ChatView(model: $0.model) }
    .task { await model.load() }
    .refreshable { await model.load() }
  }
}

private struct Started: Identifiable, Hashable {
  let id = UUID()
  let model: ChatViewModel

  static func == (left: Started, right: Started) -> Bool { left.id == right.id }
  func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

struct ChatView: View {
  @Bindable var model: ChatViewModel
  /// Below the last entry.
  private static let end = "end"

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
          ForEach(Array(model.pending.enumerated()), id: \.offset) { _, text in
            EntryView(entry: ChatEntry(kind: "user", text: text)) { _ in }.opacity(0.6)
          }
          if let activity = model.activity {
            HStack(spacing: 8) {
              ProgressView().controlSize(.small)
              Text(activity).font(.caption).foregroundStyle(.secondary)
            }
          }
          Color.clear.frame(height: 1).id(Self.end)
        }
        .padding()
      }
      // Follows a reply as it grows, unless scrolled up to read.
      .defaultScrollAnchor(.bottom)
      .onChange(of: model.pending.count) { before, now in
        if now > before { proxy.scrollTo(Self.end, anchor: .bottom) }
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
        if let choices = model.choices {
          ChoicesBar(model: model, choices: choices)
        } else if model.desktopTooOld, model.error == nil {
          Text("Update Orkes on the computer to choose the model here.")
            .font(.caption)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        HStack {
          TextField("Message", text: $model.draft, axis: .vertical)
            .textFieldStyle(.roundedBorder)
            .lineLimit(1...5)
          if model.working {
            Button("Stop", systemImage: "stop.circle") { Task { await model.stop() } }
          }
          Button("Send", systemImage: "arrow.up.circle.fill") { Task { await model.send() } }
            .disabled(!model.canSend)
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

private struct ChoicesBar: View {
  let model: ChatViewModel
  let choices: ChatChoices

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      if let next = choices.next {
        Picker(
          "Next message",
          selection: Binding(get: { next }, set: { role in Task { await model.sendNext(to: role) } })
        ) {
          Text("Plan").tag("planning")
          Text("Execute").tag("execution")
        }
        .pickerStyle(.segmented)
      }
      if choices.reading {
        Text("Reading models…").foregroundStyle(.secondary)
      } else {
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(spacing: 16) {
            ForEach(choices.pickers) { picker in
              Menu(title(picker)) {
                ForEach(picker.groups) { group in
                  Section(group.name ?? "") { options(group.options, for: picker) }
                }
              }
              if let effort = picker.effort {
                Menu(effort) { options(picker.efforts, for: picker) }
              }
            }
          }
        }
      }
    }
    .font(.caption)
    .labelStyle(.titleAndIcon)
    .frame(maxWidth: .infinity, alignment: .leading)
  }

  private func title(_ picker: ChoicePicker) -> String {
    switch picker.role {
    case "planning": "Plan · \(picker.label)"
    case "execution": "Execute · \(picker.label)"
    case "review": "Review · \(picker.label)"
    default: picker.label
    }
  }

  private func options(_ options: [ChoiceOption], for picker: ChoicePicker) -> some View {
    ForEach(Array(options.enumerated()), id: \.offset) { _, option in
      Button {
        Task { await model.choose(option, for: picker) }
      } label: {
        if option.chosen { Label(option.label, systemImage: "checkmark") } else { Text(option.label) }
      }
    }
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
