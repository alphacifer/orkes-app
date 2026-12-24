package com.orkes.remote.protocol

import kotlinx.serialization.Serializable

/** A file or folder in a project, as `files.list` gives it; `path` is its full path on the desktop. */
@Serializable
data class FileEntry(val name: String, val path: String, val folder: Boolean)

@Serializable
data class FileList(val entries: List<FileEntry>)

@Serializable
data class FileText(val text: String)

@Serializable
data class FileChange(val path: String, val from: String? = null, val kind: String)

@Serializable
data class RepositoryChanges(
    val name: String,
    val root: String,
    val branch: String,
    val staged: List<FileChange>,
    val unstaged: List<FileChange>,
    val conflicts: List<FileChange>,
)

@Serializable
data class ChangeList(val repositories: List<RepositoryChanges>)

/** A line of a diff: `context`, `added`, `removed`, or `gap` where unchanged lines are left out. */
@Serializable
data class DiffLine(val kind: String, val text: String)

@Serializable
data class Diff(val lines: List<DiffLine>)

object FileErrorCode {
    const val BINARY = -32_001
    const val TOO_LARGE = -32_002
    const val OUTSIDE = -32_003
    const val NOT_FOUND = -32_004
}
