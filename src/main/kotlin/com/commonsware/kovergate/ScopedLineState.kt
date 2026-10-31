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

/**
 * Types and construction for scoped-line-state.json, the internal record of one scoped run that the next scoped run
 * compares itself against. This file format is not a documented contract.
 */
package com.commonsware.kovergate

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What one scoped run saw: the scope it used, the content of the files in that scope, and their in-scope lines.
 *
 * @param mergeBase the full SHA of the commit the diff was taken from
 * @param ignoreSpaceChange true if lines whose only change was the amount of whitespace were left out of the scope
 * @param sourceHashes map from git-root-relative path to the SHA-256 of that file's bytes, for every file in the diff
 *   that exists under a source root, whether or not it has Kover data
 * @param files the files with at least one in-scope instrumented line
 */
@Serializable
internal data class ScopedLineState(
  val mergeBase: String,
  val ignoreSpaceChange: Boolean,
  val sourceHashes: Map<String, String>,
  val files: List<ScopedFileState>,
)

/**
 * The in-scope lines of one source file in a [ScopedLineState].
 *
 * @param path the git-root-relative path of the file, matching a key of [ScopedLineState.sourceHashes]
 * @param name the simple file name (e.g., "Foo.kt")
 * @param packageName the package of the file (e.g., "com/example"), serialized as the JSON key `"package"`
 * @param instrumentedLines the in-scope lines holding at least one instruction, covered or not
 * @param gaps the in-scope lines that have a coverage gap
 */
@Serializable
internal data class ScopedFileState(
  val path: String,
  val name: String,
  @SerialName("package") val packageName: String,
  val instrumentedLines: List<Int>,
  val gaps: List<LineGapState>,
)

/**
 * The coverage gap on one source line in a [ScopedFileState].
 *
 * @param line the 1-based source line number
 * @param coverage the state of the line's gap
 */
@Serializable internal data class LineGapState(val line: Int, val coverage: ScopedLineCoverage)

/** Returns the lowercase hex SHA-256 of [file]'s bytes, or `null` if it cannot be read, which leaves it unhashed. */
private fun sha256Of(file: File): String? =
  try {
    MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
  } catch (_: IOException) {
    null
  }

private fun hashSources(gitDiff: GitDiffResult, sourceRoots: List<File>): Map<String, String> {
  val paths = gitDiff.changedLinesByPath.keys + gitDiff.untrackedPaths

  return paths
    .mapNotNull { path ->
      val file = File(gitDiff.gitRoot, path)
      val underSourceRoot = sourceRoots.any { file.toPath().startsWith(it.toPath()) }
      val hash = if (underSourceRoot && file.isFile) sha256Of(file) else null

      hash?.let { path to it }
    }
    .toMap()
}

private fun gapsOf(file: FileCoverage, inScope: (Int) -> Boolean): List<LineGapState> {
  val uncovered = file.uncoveredLines.toSet()
  val partiallyCovered = file.partiallyCoveredLines.toSet()
  val branches = file.branchLines.associateBy { it.line }

  return (uncovered + partiallyCovered + branches.keys).filter(inScope).sorted().map { line ->
    val instructions =
      when (line) {
        in uncovered -> ScopedInstructionCoverage.UNCOVERED
        in partiallyCovered -> ScopedInstructionCoverage.PARTIALLY_COVERED
        else -> ScopedInstructionCoverage.COVERED
      }
    val branch = branches[line]

    LineGapState(line, ScopedLineCoverage(instructions, branch?.missed ?: 0, branch?.total ?: 0))
  }
}

/**
 * Builds the record of one scoped run from its Kover data and git diff.
 *
 * A line's scope is decided by [lineScopeOf], the same way [BranchDiffScopeFilter] decides it, so the recorded gaps
 * agree with the scoped report as long as [files] has the same excludes applied as the full report.
 *
 * @param files the module's per-file coverage, with excludes applied
 * @param gitDiff the git root, changed lines, untracked paths and merge-base of this run
 * @param ignoreSpaceChange true if lines whose only change was the amount of whitespace were left out of the diff
 * @param sourceRoots the module's source-root directories, in priority order
 * @return the state of this run, with its files sorted by path
 */
internal fun buildScopedLineState(
  files: List<FileCoverage>,
  gitDiff: GitDiffResult,
  ignoreSpaceChange: Boolean,
  sourceRoots: List<File>,
): ScopedLineState {
  val fileStates = files.mapNotNull { file ->
    val path = resolveGitRelativePath(file.packageName, file.name, sourceRoots, gitDiff.gitRoot)
    val inScope = path?.let { lineScopeOf(it, gitDiff.changedLinesByPath, gitDiff.untrackedPaths) }
    val instrumentedLines = inScope?.let { file.instrumentedLines.filter(it) }.orEmpty()

    if (path == null || inScope == null || instrumentedLines.isEmpty()) {
      null
    } else {
      ScopedFileState(
        path = path,
        name = file.name,
        packageName = file.packageName,
        instrumentedLines = instrumentedLines,
        gaps = gapsOf(file, inScope),
      )
    }
  }

  return ScopedLineState(
    mergeBase = gitDiff.mergeBase,
    ignoreSpaceChange = ignoreSpaceChange,
    sourceHashes = hashSources(gitDiff, sourceRoots),
    files = fileStates.sortedBy { it.path },
  )
}
