/*
 * Copyright 2026 Mark L. Murphy
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.commonsware.kovergate

import java.io.File

/** The most unresolved file names [unresolvedSourcesWarning] lists before summarizing the rest as "and N more". */
private const val MAX_LISTED_UNRESOLVED = 5

/**
 * Resolves a [FileGap] to a path relative to the git repository root, matching the path form emitted by `git diff`.
 *
 * Combines each source root with the gap's slash-separated package and simple file name, returning the first candidate
 * that exists on disk. Returns `null` when the file is not found under any source root.
 *
 * @param fileGap the coverage gap whose source file should be located
 * @param sourceRoots the module's source-root directories, in priority order
 * @param gitRoot the git repository root, used to relativize the resolved path
 * @return the git-root-relative path with `/` separators, or `null` if not found
 */
internal fun resolveGitRelativePath(fileGap: FileGap, sourceRoots: List<File>, gitRoot: File): String? =
  resolveGitRelativePath(fileGap.packageName, fileGap.name, sourceRoots, gitRoot)

/**
 * Resolves a source file to a path relative to the git repository root, matching the path form emitted by `git diff`.
 *
 * Combines each source root with the slash-separated package and simple file name, returning the first candidate that
 * exists on disk. Returns `null` when the file is not found under any source root.
 *
 * @param packageName the slash-separated package of the source file
 * @param name the simple name of the source file
 * @param sourceRoots the module's source-root directories, in priority order
 * @param gitRoot the git repository root, used to relativize the resolved path
 * @return the git-root-relative path with `/` separators, or `null` if not found
 */
internal fun resolveGitRelativePath(
  packageName: String,
  name: String,
  sourceRoots: List<File>,
  gitRoot: File,
): String? {
  val relativeWithinRoot = "$packageName/$name"

  for (root in sourceRoots) {
    val candidate = File(root, relativeWithinRoot)

    if (candidate.exists()) {
      return gitRoot.toPath().relativize(candidate.toPath()).joinToString("/")
    }
  }

  return null
}

/**
 * Returns [file]'s path relative to [projectDir] with `/` separators, for display; `.` when they are the same
 * directory, and a `../` path when [file] lies outside [projectDir].
 *
 * @param projectDir the module's project directory
 * @param file the file or directory to show
 * @return the display path
 */
internal fun projectRelativePath(projectDir: File, file: File): String =
  projectDir.toPath().relativize(file.toPath()).joinToString("/").ifEmpty { "." }

/**
 * Builds the warning `koverGateScopedReport` logs when files in the coverage report cannot be found under the source
 * roots, and so cannot be included in the scoped report.
 *
 * @param projectPath the Gradle project path (e.g., `:app`)
 * @param unresolved the unresolved files, each as `package/Name.kt`, in any order
 * @param rootsSearched the source roots that were searched, as project-relative paths
 * @return the warning text, or `null` when [unresolved] is empty
 */
internal fun unresolvedSourcesWarning(
  projectPath: String,
  unresolved: Collection<String>,
  rootsSearched: List<String>,
): String? {
  if (unresolved.isEmpty()) return null

  val sorted = unresolved.sorted()
  val noun = if (sorted.size == 1) "source file" else "source files"
  val roots = if (rootsSearched.isEmpty()) "(none)" else rootsSearched.joinToString(", ")

  return buildString {
    append("KoverGate [$projectPath]: ${sorted.size} $noun in the coverage report ")
    appendLine("could not be found under the source roots, so the scoped report cannot include them:")

    for (name in sorted.take(MAX_LISTED_UNRESOLVED)) {
      appendLine("  $name")
    }

    if (sorted.size > MAX_LISTED_UNRESOLVED) {
      appendLine("  and ${sorted.size - MAX_LISTED_UNRESOLVED} more")
    }

    appendLine("Source roots searched: $roots")
    append("If these files live in other directories, list those directories with koverGate { sourceRoots.from(...) }.")
  }
}
