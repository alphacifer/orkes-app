import Foundation

public struct FileEntry: Codable, Equatable, Sendable, Identifiable, Hashable {
  public let name: String
  /// Its full path on the desktop, which `files.list` and `files.read` take back.
  public let path: String
  public let folder: Bool
  public var id: String { path }
}

public struct FileList: Codable, Equatable, Sendable {
  public let entries: [FileEntry]
}

public struct FileText: Codable, Equatable, Sendable {
  public let text: String
}

public struct FileChange: Codable, Equatable, Sendable, Hashable {
  public let path: String
  public let from: String?
  /// `modified`, `added`, `deleted`, `renamed`, `copied`, `type_changed`, `untracked` or `conflict`.
  public let kind: String
}

public struct RepositoryChanges: Codable, Equatable, Sendable, Identifiable {
  public let name: String
  public let root: String
  public let branch: String
  public let staged: [FileChange]
  public let unstaged: [FileChange]
  public let conflicts: [FileChange]
  public var id: String { root }
}

public struct ChangeList: Codable, Equatable, Sendable {
  public let repositories: [RepositoryChanges]
}

public struct DiffLine: Codable, Equatable, Sendable {
  /// `context`, `added` or `removed`.
  public let kind: String
  public let text: String
}

public struct Diff: Codable, Equatable, Sendable {
  public let lines: [DiffLine]
}

public enum FileErrorCode {
  public static let binary = -32_001
  public static let tooLarge = -32_002
  public static let outside = -32_003
  public static let notFound = -32_004
}
