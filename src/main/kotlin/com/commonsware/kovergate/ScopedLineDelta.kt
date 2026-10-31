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
 * Serialization-only DTOs and pure computation for scoped-gap-delta.json, describing how in-scope lines moved between
 * the previous scoped run and the current one.
 */
package com.commonsware.kovergate

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Whether the current scoped run could be compared with a previous one. */
@Serializable
public enum class ScopedBaselineStatus {
  /** A previous run with the same scope was found, and lines are compared against it. */
  @SerialName("present") PRESENT,

  /**
   * No usable previous run was found (first run, a run after `clean`, or an unreadable record); nothing is compared.
   */
  @SerialName("absent") ABSENT,

  /** The previous run used a different merge-base or whitespace setting, so its line numbers are not comparable. */
  @SerialName("scopeChanged") SCOPE_CHANGED,
}

/** How much of a gap line's instructions are covered. */
@Serializable
public enum class ScopedInstructionCoverage {
  /** None of the line's instructions are covered. */
  @SerialName("uncovered") UNCOVERED,

  /** Some of the line's instructions are covered. */
  @SerialName("partiallyCovered") PARTIALLY_COVERED,

  /** All of the line's instructions are covered, so the line's only gap is a missed branch. */
  @SerialName("covered") COVERED,
}

/**
 * Top-level structure written to scoped-gap-delta.json.
 *
 * No property has a default, so all are always written to the JSON, including an empty [files].
 *
 * @param module the Gradle project path (e.g., `:app`) of the module being reported
 * @param baseline whether a previous scoped run could be compared with this one
 * @param files the files with something to report, sorted by package and then name; empty unless [baseline] is
 *   [ScopedBaselineStatus.PRESENT]
 */
@Serializable
public data class ScopedGapDeltaReport(
  val module: String,
  val baseline: ScopedBaselineStatus,
  val files: List<ScopedFileDelta>,
)

/**
 * How one file's in-scope lines moved since the previous scoped run. All line lists are sorted ascending.
 *
 * No property has a default, so all are always written to the JSON, including a [sourceChanged] of `false` and empty
 * lists.
 *
 * @param name the simple file name (e.g., "Foo.kt")
 * @param packageName the package of the file (e.g., "com/example"), serialized as the JSON key `"package"`
 * @param sourceChanged true if the file's content differs from the previous run or could not be compared, in which case
 *   its line numbers are not comparable and every list is empty
 * @param newlyCovered lines that had a gap and are now instrumented with no gap
 * @param stillReported lines with a gap in the same state on both runs
 * @param changed lines with a gap on both runs, in a different state
 * @param regressed lines that were instrumented with no gap and now have a gap
 * @param newlyReported lines with a gap now that were not in the previous run's coverage data
 * @param noLongerReported lines that had a gap and are not in the current run's coverage data
 */
@Serializable
public data class ScopedFileDelta(
  val name: String,
  @SerialName("package") val packageName: String,
  val sourceChanged: Boolean,
  val newlyCovered: List<Int>,
  val stillReported: List<Int>,
  val changed: List<ScopedLineChange>,
  val regressed: List<Int>,
  val newlyReported: List<Int>,
  val noLongerReported: List<Int>,
)

/**
 * A line with a coverage gap on both runs, whose gap differs between them.
 *
 * @param line the 1-based source line number
 * @param before the state of the gap on the previous run
 * @param after the state of the gap on the current run
 */
@Serializable
public data class ScopedLineChange(val line: Int, val before: ScopedLineCoverage, val after: ScopedLineCoverage)

/**
 * The state of a coverage gap on one source line.
 *
 * @param instructions how much of the line's instructions are covered
 * @param missedBranches the number of branches on this line with no coverage, or 0 if the line has no missed branch
 * @param totalBranches the total number of branches on this line, or 0 if the line has no missed branch
 */
@Serializable
public data class ScopedLineCoverage(
  val instructions: ScopedInstructionCoverage,
  val missedBranches: Int,
  val totalBranches: Int,
)

private fun baselineStatus(baseline: ScopedLineState?, current: ScopedLineState) =
  when {
    baseline == null -> ScopedBaselineStatus.ABSENT
    baseline.mergeBase != current.mergeBase || baseline.ignoreSpaceChange != current.ignoreSpaceChange ->
      ScopedBaselineStatus.SCOPE_CHANGED
    else -> ScopedBaselineStatus.PRESENT
  }

/** Classifies each line that has a gap on either side, per the table of outcomes on [computeScopedLineDelta]. */
private fun compareLines(
  baseline: ScopedFileState?,
  current: ScopedFileState?,
  template: ScopedFileDelta,
): ScopedFileDelta {
  val before = baseline?.gaps.orEmpty().associate { it.line to it.coverage }
  val after = current?.gaps.orEmpty().associate { it.line to it.coverage }
  val baselineInstrumented = baseline?.instrumentedLines.orEmpty().toSet()
  val currentInstrumented = current?.instrumentedLines.orEmpty().toSet()
  val (same, different) = before.keys.filter { it in after }.sorted().partition { before[it] == after[it] }
  val (newlyCovered, noLongerReported) = (before.keys - after.keys).sorted().partition { it in currentInstrumented }
  val (regressed, newlyReported) = (after.keys - before.keys).sorted().partition { it in baselineInstrumented }

  return template.copy(
    newlyCovered = newlyCovered,
    stillReported = same,
    changed = different.map { ScopedLineChange(it, before.getValue(it), after.getValue(it)) },
    regressed = regressed,
    newlyReported = newlyReported,
    noLongerReported = noLongerReported,
  )
}

private fun ScopedFileDelta.hasContent() =
  sourceChanged ||
    newlyCovered.isNotEmpty() ||
    stillReported.isNotEmpty() ||
    changed.isNotEmpty() ||
    regressed.isNotEmpty() ||
    newlyReported.isNotEmpty() ||
    noLongerReported.isNotEmpty()

private fun compareFiles(baseline: ScopedLineState, current: ScopedLineState): List<ScopedFileDelta> {
  val baselineByPath = baseline.files.associateBy { it.path }
  val currentByPath = current.files.associateBy { it.path }
  val paths = baselineByPath.keys + currentByPath.keys

  return paths
    .map { path ->
      val baselineFile = baselineByPath[path]
      val currentFile = currentByPath[path]
      val identity = currentFile ?: baselineByPath.getValue(path)
      val baselineHash = baseline.sourceHashes[path]
      val sourceChanged = baselineHash == null || baselineHash != current.sourceHashes[path]
      val empty =
        ScopedFileDelta(
          name = identity.name,
          packageName = identity.packageName,
          sourceChanged = sourceChanged,
          newlyCovered = emptyList(),
          stillReported = emptyList(),
          changed = emptyList(),
          regressed = emptyList(),
          newlyReported = emptyList(),
          noLongerReported = emptyList(),
        )

      path to if (sourceChanged) empty else compareLines(baselineFile, currentFile, empty)
    }
    .filter { (_, delta) -> delta.hasContent() }
    .sortedWith(compareBy({ (_, delta) -> delta.packageName }, { (_, delta) -> delta.name }, { (path, _) -> path }))
    .map { (_, delta) -> delta }
}

/**
 * Computes how in-scope lines moved between [baseline] (the previous scoped run) and [current] (this one).
 *
 * Line numbers mean the same thing on both runs only if the scope and the source are the same, so nothing is compared
 * when [baseline] is `null` or has a different merge-base or whitespace setting. A file whose source hash differs, or
 * is missing from either side, is flagged [ScopedFileDelta.sourceChanged] with empty lists. A file missing from one
 * side's [ScopedLineState.files], with matching hashes, is compared as having no instrumented lines on that side.
 *
 * Each line in a comparable file is classified as follows, and a line not listed here is left out: | Baseline | Current
 * | List | |----------------------|-------------------------|-------------------------------------| | Gap |
 * Instrumented, no gap | [ScopedFileDelta.newlyCovered] | | Gap, same state | Gap, same state |
 * [ScopedFileDelta.stillReported] | | Gap | Gap, different state | [ScopedFileDelta.changed] | | Instrumented, no gap |
 * Gap | [ScopedFileDelta.regressed] | | Not instrumented | Gap | [ScopedFileDelta.newlyReported] | | Gap | Not
 * instrumented | [ScopedFileDelta.noLongerReported] |
 *
 * @param module the Gradle project path (e.g., `:app`) of the module being reported
 * @param baseline the previous scoped run's state, or `null` if none is available
 * @param current this scoped run's state
 * @return the computed delta between the two runs
 */
internal fun computeScopedLineDelta(
  module: String,
  baseline: ScopedLineState?,
  current: ScopedLineState,
): ScopedGapDeltaReport {
  val status = baselineStatus(baseline, current)
  val files =
    if (baseline != null && status == ScopedBaselineStatus.PRESENT) compareFiles(baseline, current) else emptyList()

  return ScopedGapDeltaReport(module = module, baseline = status, files = files)
}

private fun renderMovement(report: ScopedGapDeltaReport): String {
  val files = report.files
  val sourceChanged = files.count { it.sourceChanged }
  val noLongerReported = files.sumOf { it.noLongerReported.size }
  val fileNoun = if (sourceChanged == 1) "file" else "files"

  return buildList {
    add("${files.sumOf { it.newlyCovered.size }} newly covered")
    add("${files.sumOf { it.changed.size }} changed")
    add("${files.sumOf { it.stillReported.size }} still reported")
    add("${files.sumOf { it.regressed.size }} regressed")
    add("${files.sumOf { it.newlyReported.size }} newly reported")

    if (sourceChanged > 0) add("$sourceChanged $fileNoun with changed source")

    if (noLongerReported > 0) add("$noLongerReported no longer reported")
  }
    .joinToString()
}

/**
 * Renders the one-line lifecycle summary of a scoped delta.
 *
 * @param report the delta to summarize
 * @return the summary, with no trailing newline
 */
internal fun renderScopedDeltaSummary(report: ScopedGapDeltaReport): String =
  when (report.baseline) {
    ScopedBaselineStatus.PRESENT ->
      "Scoped delta for ${report.module} since the previous run: ${renderMovement(report)}"
    ScopedBaselineStatus.ABSENT ->
      "Scoped delta for ${report.module}: no previous run to compare (first run, or a run after clean)"
    ScopedBaselineStatus.SCOPE_CHANGED ->
      "Scoped delta for ${report.module}: scope changed since the previous run " +
        "(merge-base or --ignore-space-change), so lines were not compared"
  }
