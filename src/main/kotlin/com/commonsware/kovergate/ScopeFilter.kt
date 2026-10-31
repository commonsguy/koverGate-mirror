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

/** Selects which subset of coverage gaps the scoped report retains. */
internal enum class ScopeType {
  /** Keep only gap lines that were added or changed on the current branch relative to a base ref. */
  BRANCH
}

/** Filters a full [GapReport] down to a scope-specific subset of gaps. */
internal interface ScopeFilter {
  /**
   * Applies the scope to [report], returning a new [GapReport] containing only the in-scope files and gap lines.
   *
   * @param report the full, unfiltered gap report
   * @return a scoped [GapReport] with `metrics` empty and `passed` reflecting whether any in-scope gaps remain
   */
  fun apply(report: GapReport): GapReport
}

/**
 * Decides which lines of a file are in a branch scope: every line of an untracked file, otherwise the file's changed
 * lines.
 *
 * @param path the file's git-root-relative path
 * @param changedLinesByPath map from git-root-relative path to the set of lines changed on the branch
 * @param untrackedPaths git-root-relative paths of files that are untracked and not gitignored
 * @return a predicate that is true for a 1-based line number in scope
 */
internal fun lineScopeOf(
  path: String,
  changedLinesByPath: Map<String, Set<Int>>,
  untrackedPaths: Set<String>,
): (Int) -> Boolean {
  val changed = changedLinesByPath[path].orEmpty()

  return { line -> path in untrackedPaths || line in changed }
}

/**
 * A [ScopeFilter] that retains only the uncovered, partially covered, and missed-branch lines that fall within the
 * lines changed on the current branch, plus every gap line in a file that is untracked (never `git add`-ed) and not
 * gitignored.
 *
 * @param changedLinesByPath map from git-root-relative path to the set of lines changed on the branch
 * @param untrackedPaths git-root-relative paths of files that are untracked and not gitignored; every gap line in a
 *   matched file is retained unfiltered, since an untracked file has no "changed lines" to diff against
 * @param resolvePath resolves a [FileGap] to its git-root-relative path, or `null` if the file cannot be located
 * @param lineCountsOf supplies the gap-line counts for a [FileGap], or `null` if the Kover XML has no entry for it.
 *   When present, the scoped file's `lines`, missed-instruction counts, `gapKind` and `dominantGapKind` are recomputed
 *   from the in-scope lines alone; when `null`, those fields are left unset rather than reported wrongly
 */
internal class BranchDiffScopeFilter(
  private val changedLinesByPath: Map<String, Set<Int>>,
  private val untrackedPaths: Set<String> = emptySet(),
  private val resolvePath: (FileGap) -> String?,
  private val lineCountsOf: (FileGap) -> List<LineCounts>? = { null },
) : ScopeFilter {
  override fun apply(report: GapReport): GapReport {
    val scopedFiles =
      report.files.mapNotNull { file ->
        val path = resolvePath(file) ?: return@mapNotNull null
        val inScope = lineScopeOf(path, changedLinesByPath, untrackedPaths)
        val uncovered = file.uncoveredLines.filter(inScope)
        val missedBranch = file.missedBranchLines.filter { inScope(it.line) }
        val partiallyCovered = file.partiallyCoveredLines.filter(inScope)

        if (uncovered.isEmpty() && missedBranch.isEmpty() && partiallyCovered.isEmpty()) {
          null
        } else {
          val scoped =
            FileGap(
              name = file.name,
              packageName = file.packageName,
              uncoveredLines = uncovered,
              missedBranchLines = missedBranch,
              partiallyCoveredLines = partiallyCovered,
            )

          withLineCounts(scoped, lineCountsOf(file)?.filter { inScope(it.line) })
        }
      }

    return GapReport(
      module = report.module,
      passed = scopedFiles.isEmpty(),
      metrics = emptyMap(),
      files = scopedFiles.sortedWith(leverageOrder),
    )
  }

  /**
   * Returns [file] with [lines] and the four per-file fields derived from them, or [file] unchanged when [lines] is
   * `null`.
   */
  private fun withLineCounts(file: FileGap, lines: List<LineCounts>?): FileGap =
    if (lines == null) {
      file
    } else {
      val cold = file.uncoveredLines.toSet()
      val residual = file.partiallyCoveredLines.toSet()
      val missedCold = lines.filter { it.line in cold }.sumOf { it.mi }
      val missedResidual = lines.filter { it.line in residual }.sumOf { it.mi }

      file.copy(
        missedInstructionsCold = missedCold,
        missedInstructionsResidual = missedResidual,
        gapKind = classifyGapKind(hasCold = cold.isNotEmpty(), hasResidual = residual.isNotEmpty()),
        dominantGapKind = classifyDominantGapKind(missedCold, missedResidual),
        lines = lines,
      )
    }

  private companion object {
    /** Cold descending, residual descending, then name ascending, treating an unset count as zero. */
    val leverageOrder: Comparator<FileGap> =
      compareByDescending<FileGap> { it.missedInstructionsCold ?: 0 }
        .thenByDescending { it.missedInstructionsResidual ?: 0 }
        .thenBy { it.name }
  }
}
