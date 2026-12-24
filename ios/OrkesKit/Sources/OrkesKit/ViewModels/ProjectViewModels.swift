import Foundation
import Observation

public actor DesktopSession {
  private let link: RemoteLink
  public let desktop: PairedDesktop
  private var connection: DesktopConnection?

  public init(link: RemoteLink, desktop: PairedDesktop) {
    self.link = link
    self.desktop = desktop
  }

  /// Sends `method`, connecting first when needed; a request on a session
  /// that ended is tried once more on a new one.
  public func call<T: Decodable & Sendable>(_ method: String, _ params: JSONValue, as type: T.Type) async throws -> T {
    do {
      return try await open().call(method, params).decode(type)
    } catch let error as RPCError {
      throw error
    } catch {
      connection = nil
      return try await open().call(method, params).decode(type)
    }
  }

  public func open() async throws -> DesktopConnection {
    if let connection { return connection }
    let connection = try await link.connect(desktop)
    self.connection = connection
    return connection
  }

  public func close() async {
    await connection?.close()
    connection = nil
  }
}

public enum Loaded<Value: Equatable & Sendable>: Equatable, Sendable {
  case loading
  case loaded(Value)
  case failed(String)
}

func explain(_ error: Error) -> String {
  switch error {
  case let error as RPCError:
    switch error.code {
    case FileErrorCode.binary: "This file is not text."
    case FileErrorCode.tooLarge: "This file is larger than 1 MB."
    case FileErrorCode.outside: "This file is outside the project."
    case FileErrorCode.notFound: "This file is gone."
    default: error.message
    }
  case ConnectionError.offline: "The desktop is offline."
  case ConnectionError.refused: "The tunnel refused this phone's token."
  case ConnectionError.closedByDesktop: "The desktop ended the connection."
  case ConnectionError.failed(let reason): reason
  default: "The desktop could not be reached."
  }
}

@MainActor
@Observable
public final class FolderViewModel {
  public private(set) var state: Loaded<[FileEntry]> = .loading
  public let title: String
  private let session: DesktopSession
  private let project: String
  private let path: String?

  /// `path` nil is the project's top.
  public init(session: DesktopSession, project: Project, path: String? = nil, title: String? = nil) {
    self.session = session
    self.project = project.id
    self.path = path
    self.title = title ?? project.name
  }

  public func load() async {
    var params: [String: JSONValue] = ["project": .string(project)]
    if let path { params["path"] = .string(path) }
    do {
      state = .loaded(try await session.call("files.list", .object(params), as: FileList.self).entries)
    } catch {
      state = .failed(explain(error))
    }
  }

  public func folder(_ entry: FileEntry) -> FolderViewModel {
    FolderViewModel(session: session, project: Project(id: project, name: title), path: entry.path, title: entry.name)
  }

  public func file(_ entry: FileEntry) -> FileViewModel {
    FileViewModel(session: session, project: project, path: entry.path, title: entry.name)
  }
}

@MainActor
@Observable
public final class FileViewModel {
  public private(set) var state: Loaded<String> = .loading
  public let title: String
  private let session: DesktopSession
  private let project: String
  private let path: String

  public init(session: DesktopSession, project: String, path: String, title: String) {
    self.session = session
    self.project = project
    self.path = path
    self.title = title
  }

  public func load() async {
    do {
      let file = try await session.call(
        "files.read", .object(["project": .string(project), "path": .string(path)]), as: FileText.self)
      state = .loaded(file.text)
    } catch {
      state = .failed(explain(error))
    }
  }
}

@MainActor
@Observable
public final class ChangesViewModel {
  public private(set) var state: Loaded<[RepositoryChanges]> = .loading
  private let session: DesktopSession
  private let project: String

  public init(session: DesktopSession, project: Project) {
    self.session = session
    self.project = project.id
  }

  public func load() async {
    do {
      let list = try await session.call("changes.list", .object(["project": .string(project)]), as: ChangeList.self)
      state = .loaded(list.repositories)
    } catch {
      state = .failed(explain(error))
    }
  }

  public func diff(_ change: FileChange, staged: Bool) -> DiffViewModel {
    DiffViewModel(session: session, project: project, change: change, staged: staged)
  }
}

@MainActor
@Observable
public final class DiffViewModel {
  public private(set) var state: Loaded<[DiffLine]> = .loading
  public let change: FileChange
  public let staged: Bool
  private let session: DesktopSession
  private let project: String

  init(session: DesktopSession, project: String, change: FileChange, staged: Bool) {
    self.session = session
    self.project = project
    self.change = change
    self.staged = staged
  }

  public var title: String { URL(fileURLWithPath: change.path).lastPathComponent }

  public func load() async {
    do {
      let diff = try await session.call(
        "changes.diff",
        .object(["project": .string(project), "path": .string(change.path), "staged": .bool(staged)]),
        as: Diff.self)
      state = .loaded(diff.lines)
    } catch {
      state = .failed(explain(error))
    }
  }
}
