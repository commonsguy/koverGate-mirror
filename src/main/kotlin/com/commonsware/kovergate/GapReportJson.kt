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
 * Serialization-only DTOs for gap-report.json.
 *
 * These are separate from the computation types (MetricResult, FileCoverage) to keep serialization concerns out of the
 * domain model. FileCoverage carries additional fields (missedBranches, totalBranches) used by buildConsoleOutput that
 * are intentionally not written to JSON.
 */
@file:Suppress("unused")

package com.commonsware.kovergate

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Top-level structure written to gap-report.json, describing whether a module passed its coverage thresholds and which
 * lines were missed.
 *
 * @param module the Gradle project path (e.g., `:app`) of the module being reported
 * @param passed true if every metric met or exceeded its threshold; false otherwise
 * @param metrics map from metric name (e.g., `"LINE"`, `"BRANCH"`) to its coverage details
 * @param files list of source files that have uncovered lines or missed branch lines
 * @param source provenance describing the XML the report was computed from and its freshness, or null if unset
 * @param scope the scope settings the report was filtered with; set only on scoped reports, null otherwise
 */
@Serializable
public data class GapReport(
  val module: String,
  val passed: Boolean,
  val metrics: Map<String, MetricJson>,
  val files: List<FileGap>,
  val source: SourceProvenance? = null,
  val scope: ScopeProvenance? = null,
)

/**
 * Coverage details for a single metric (e.g., line or branch coverage) within a module.
 *
 * @param covered the number of covered units (lines or branches)
 * @param total the total number of instrumented units
 * @param percent the coverage percentage, computed as `covered / total * 100`
 * @param threshold the minimum required coverage percentage for this metric
 * @param passed true if [percent] is greater than or equal to [threshold]
 * @param headroom covered units separating this metric from [threshold] — positive when passing with room to spare,
 *   negative when short by that many, `null` when [total] is zero (nothing instrumented)
 */
@Serializable
public data class MetricJson(
  val covered: Int,
  val total: Int,
  val percent: Double,
  val threshold: Int,
  val passed: Boolean,
  val headroom: Int? = null,
)

/**
 * Identifies uncovered and missed-branch lines within a single source file.
 *
 * @param name the simple file name (e.g., "Foo.kt")
 * @param packageName the package of the file (e.g., "com.example.app"), serialized as the JSON key `"package"`
 * @param uncoveredLines line numbers within the file that have no coverage
 * @param missedBranchLines per-line branch detail (missed of total) for lines with at least one missed branch
 * @param partiallyCoveredLines line numbers with both covered and missed instructions — mostly exercised, the residual
 *   often produced by synthetic duplicate bytecode (inlined lambdas, coroutine state machines) that no ordinary test
 *   can close
 * @param missedInstructionsCold missed instructions summed over [uncoveredLines] — instructions on lines that never
 *   executed. In a scoped report this covers only the in-scope lines, so it will not match the same file in the full
 *   report; it is `null` only when the Kover XML has no entry for the file
 * @param missedInstructionsResidual missed instructions summed over [partiallyCoveredLines] — instructions on lines
 *   that did execute, frequently synthetic duplicate bytecode. Scoped and `null` in the same way as
 *   [missedInstructionsCold]
 * @param gapKind the structural shape of this file's gap, derived from which of [uncoveredLines] and
 *   [partiallyCoveredLines] are non-empty. Scoped and `null` in the same way as [missedInstructionsCold]
 * @param dominantGapKind [COLD][GapKind.COLD] or [RESIDUAL][GapKind.RESIDUAL] depending on which of
 *   [missedInstructionsCold] and [missedInstructionsResidual] is larger; `null` when the two are equal (including when
 *   both are zero) or in the same cases as [missedInstructionsCold]
 * @param lines per-line instruction and branch counts for each gap line. Written only in a scoped report, where it
 *   holds the in-scope gap lines; empty, and therefore omitted from the JSON, in the full report
 */
@Serializable
public data class FileGap(
  val name: String,
  @SerialName("package") val packageName: String,
  val uncoveredLines: List<Int>,
  val missedBranchLines: List<BranchGap>,
  val partiallyCoveredLines: List<Int> = emptyList(),
  val missedInstructionsCold: Int? = null,
  val missedInstructionsResidual: Int? = null,
  val gapKind: GapKind? = null,
  val dominantGapKind: GapKind? = null,
  val lines: List<LineCounts> = emptyList(),
)

/**
 * Instruction and branch counts for one source line, as JaCoCo reports them.
 *
 * No property has a default, so zero counts are always written.
 *
 * @param line the 1-based source line number
 * @param mi the number of missed instructions on the line
 * @param ci the number of covered instructions on the line
 * @param mb the number of missed branches on the line
 * @param cb the number of covered branches on the line
 */
@Serializable public data class LineCounts(val line: Int, val mi: Int, val ci: Int, val mb: Int, val cb: Int)

/**
 * Top-level structure written to gap-line-counts.json: per-line counts for every gap line in a module.
 *
 * @param module the Gradle project path (e.g., `:app`) of the module being reported
 * @param files the source files that have gap lines, in the same order as the module's gap report
 */
@Serializable public data class GapLineCountsReport(val module: String, val files: List<FileLineCounts>)

/**
 * The gap lines of one source file within a [GapLineCountsReport].
 *
 * @param name the simple file name (e.g., "Foo.kt")
 * @param packageName the package of the file (e.g., "com/example"), serialized as the JSON key `"package"`
 * @param lines counts for each line with a missed instruction or branch, sorted by line
 */
@Serializable
public data class FileLineCounts(
  val name: String,
  @SerialName("package") val packageName: String,
  val lines: List<LineCounts>,
)

/**
 * The structural shape of a file's coverage gap, derived from which line buckets are non-empty.
 *
 * [COLD] and [RESIDUAL] describe a gap confined to one bucket; [MIXED] a gap spanning both; [BRANCH_ARMS_ONLY] a gap
 * with no uncovered or partially covered lines at all — every missed instruction is on an otherwise fully-covered line,
 * and only a branch arm is missed.
 */
@Serializable
public enum class GapKind {
  /** Every missed instruction is on a line that never executed ([FileGap.uncoveredLines] non-empty, no residual). */
  @SerialName("cold") COLD,

  /** Every missed instruction is on a line that did execute ([FileGap.partiallyCoveredLines] non-empty, no cold). */
  @SerialName("residual") RESIDUAL,

  /** The gap spans both cold and residual lines. */
  @SerialName("mixed") MIXED,

  /** No uncovered or partially covered lines; the gap is entirely missed branch arms. */
  @SerialName("branchArmsOnly") BRANCH_ARMS_ONLY,
}

/**
 * Per-line branch coverage detail within a [FileGap]: how many of a source line's branches were missed out of its
 * total.
 *
 * @param line the 1-based source line number containing the branches
 * @param missed the number of branches on this line with no coverage
 * @param total the total number of branches on this line (missed plus covered)
 * @param fullyInstructionCovered true when every instruction on the line is covered (`mi == 0`) and only a branch arm
 *   is missed — frequently a synthetic or unreachable arm rather than untested logic
 */
@Serializable
public data class BranchGap(
  val line: Int,
  val missed: Int,
  val total: Int,
  val fullyInstructionCovered: Boolean = false,
)

/**
 * Top-level structure for the root-level aggregate gap-report.json in multi-module projects.
 *
 * @param passed true if every module passed its coverage thresholds; false if any failed
 * @param modules list of per-module gap reports, one entry per submodule that ran koverGateReport
 */
@Serializable public data class AggregateGapReport(val passed: Boolean, val modules: List<GapReport>)

/**
 * Provenance for the coverage data a [GapReport] was computed from: which Kover XML file was read, when that file and
 * the module's build scripts were last modified, and whether the XML appears stale relative to those build scripts.
 *
 * All timestamps are ISO-8601 instants in UTC (e.g. `2026-06-18T14:03:11Z`). A `true` [stale] flag means the newest
 * build script is newer than the XML report, so the on-disk coverage may predate the current build configuration; the
 * gap report was still computed faithfully from whatever the XML contained.
 *
 * @param xmlPath absolute path of the Kover XML report the gap report was computed from
 * @param xmlModified ISO-8601 UTC instant the XML report was last modified
 * @param stale true if the newest build script is newer than the XML report
 * @param newestBuildScriptModified ISO-8601 UTC instant of the most recently modified build script, or null if no build
 *   scripts were found
 * @param rewrittenBeforeRead true if some task other than the declared producer wrote this XML after the producer
 *   finished but before the gate read it, meaning this build's verdict may not reflect the module's own coverage
 *   configuration
 */
@Serializable
public data class SourceProvenance(
  val xmlPath: String,
  val xmlModified: String,
  val stale: Boolean,
  val newestBuildScriptModified: String? = null,
  val rewrittenBeforeRead: Boolean = false,
)

/**
 * The settings a scoped [GapReport] was filtered with.
 *
 * No property has a default, so all are always written to the JSON, including an `ignoreSpaceChange` of `false` and a
 * [resolvedBaseRef] of `null`.
 *
 * @param type the name of the scope filter, lowercase (e.g., `"branch"`)
 * @param ignoreSpaceChange true if lines whose only change was the amount of whitespace were left out of the scope
 * @param baseRef the base ref the diff was taken against, exactly as configured (e.g., `"main"` or `"origin/main"`)
 * @param resolvedBaseRef the full ref name git resolved [baseRef] to (e.g., `"refs/heads/main"`), or null when it has
 *   no single ref name (a commit SHA, `HEAD~1`, or a name that is ambiguous between a branch and a tag)
 * @param mergeBase the full SHA of the merge-base of [baseRef] and `HEAD`, which is the commit the diff was taken from
 */
@Serializable
public data class ScopeProvenance(
  val type: String,
  val ignoreSpaceChange: Boolean,
  val baseRef: String,
  val resolvedBaseRef: String?,
  val mergeBase: String,
)
