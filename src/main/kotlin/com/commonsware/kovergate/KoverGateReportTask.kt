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
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

// ─── Pure data + functions (unit-testable without Gradle) ──────────────────

private const val PERCENT_SCALE = 100.0
private const val ONE_DECIMAL_SCALE = 10.0

/** Result of computing coverage for a single metric. */
internal data class MetricResult(
  /** Number of instrumented units that have test coverage. */
  val covered: Int,
  /** Total number of instrumented units (covered + missed). */
  val total: Int,
  /** Coverage percentage, rounded to 1 decimal place. */
  val percent: Double,
  /** Minimum required coverage percentage. */
  val threshold: Int,
  /** True if covered meets or exceeds the threshold. */
  val passed: Boolean,
  /** Covered units separating this metric from its threshold; see [computeHeadroom]. */
  val headroom: Int? = null,
)

/**
 * Computes coverage percentage from covered and missed counts. Returns `PERCENT_SCALE` when both counts are zero (no
 * lines to cover). Result is rounded to 1 decimal place.
 */
internal fun computePercent(covered: Int, missed: Int): Double {
  if (covered == 0 && missed == 0) return PERCENT_SCALE

  val total = covered + missed
  // Compute percentage and round to 1 decimal place
  return ((covered * PERCENT_SCALE / total) * ONE_DECIMAL_SCALE).roundToInt() / ONE_DECIMAL_SCALE
}

/** Creates a MetricResult by calculating percent and determining pass status. */
internal fun computeMetricResult(covered: Int, missed: Int, threshold: Int): MetricResult {
  val percent = computePercent(covered, missed)
  val total = covered + missed

  return MetricResult(
    covered = covered,
    total = total,
    percent = percent,
    threshold = threshold,
    passed = percent >= threshold,
    headroom = computeHeadroom(covered, total, threshold),
  )
}

/**
 * Orders [files] by instruction-leverage: cold missed instructions descending (untested logic first), then residual
 * missed instructions descending, then file name ascending as a deterministic tie-break — required because
 * [KoverGateCheckTask] is `@CacheableTask` with the gap report JSON as an input, so a nondeterministic order would
 * defeat its up-to-date checks.
 */
internal fun sortFilesByInstructionLeverage(files: List<FileCoverage>): List<FileCoverage> =
  files.sortedWith(
    compareByDescending<FileCoverage> { it.missedInstructionsCold }
      .thenByDescending { it.missedInstructionsResidual }
      .thenBy { it.name }
  )

/**
 * Renders the bracketed instruction-leverage annotation for a single file's header line in the console output, or an
 * empty string when there is nothing to annotate.
 *
 * A file whose gap is entirely missed branch arms on otherwise fully-covered lines (no uncovered or partially covered
 * lines at all) renders as `[branch arms only]`, since its cold/residual counts are both zero by construction and a
 * bare `0 cold` would misleadingly suggest nothing needs testing. Otherwise, the non-zero cold/residual counts are
 * rendered, e.g. `[43 cold]` or `[4 cold, 27 residual]`.
 */
private fun leverageAnnotation(file: FileCoverage): String {
  if (file.uncoveredLines.isEmpty() && file.partiallyCoveredLines.isEmpty()) {
    return "  [branch arms only]"
  }

  val parts = mutableListOf<String>()

  if (file.missedInstructionsCold > 0) parts += "${file.missedInstructionsCold} cold"
  if (file.missedInstructionsResidual > 0) parts += "${file.missedInstructionsResidual} residual"

  return if (parts.isNotEmpty()) "  [${parts.joinToString(", ")}]" else ""
}

/**
 * Renders the headroom suffix for a metric's console line: `[not instrumented]` when [headroom] is `null` (the metric
 * has no instrumented units), a deficit (`needs N more <unit>`) when negative, or spare units (`headroom: N <unit>`)
 * otherwise. The unit word is singular for a magnitude of exactly one and plural otherwise.
 */
private fun renderHeadroomSuffix(metric: CoverageMetric, headroom: Int?): String =
  when {
    headroom == null -> "  [not instrumented]"
    headroom < 0 -> "  needs ${-headroom} more ${unitFor(metric, -headroom)}"
    else -> "  headroom: $headroom ${unitFor(metric, headroom)}"
  }

/** The singular or plural unit word for [metric], chosen by whether [count] is exactly one. */
private fun unitFor(metric: CoverageMetric, count: Int): String =
  if (count == 1) metric.unitSingular else metric.unitPlural

/**
 * Builds a human-readable console summary of coverage results. Shows passed/failed status for each metric with counts,
 * thresholds, and details about uncovered lines and missed branches per file.
 */
internal fun buildConsoleOutput(
  /** The Gradle project path (e.g., `:app`). */
  projectPath: String,
  /** Computed results for each coverage metric. */
  metricResults: Map<CoverageMetric, MetricResult>,
  /** Source files that have uncovered lines or missed branch lines. */
  filesWithGaps: List<FileCoverage>,
  /** True if the coverage gate passed overall. */
  passed: Boolean,
): String = buildString {
  val status = if (passed) "PASSED" else "FAILED"

  appendLine("Coverage gate $status for $projectPath")

  for ((metric, result) in metricResults) {
    val tag = if (result.passed) "[PASS]" else "[FAIL]"
    val minSuffix = if (!result.passed) "  [min: ${result.threshold}%]" else ""
    val headroomSuffix = renderHeadroomSuffix(metric, result.headroom)

    appendLine(
      "  ${metric.name.lowercase().replaceFirstChar { it.uppercase() }}: " +
        "${result.percent}% (${result.covered}/${result.total}) $tag$minSuffix$headroomSuffix"
    )
  }

  if (filesWithGaps.isNotEmpty()) {
    appendLine()
    appendLine("Files with gaps (most missed instructions first):")

    for (file in filesWithGaps) {
      appendLine("  ${file.name}${leverageAnnotation(file)}")

      if (file.uncoveredLines.isNotEmpty()) {
        val plural = if (file.uncoveredLines.size == 1) "Line" else "Lines"
        appendLine("    $plural ${file.uncoveredLines.joinToString(", ")} uncovered")
      }

      if (file.partiallyCoveredLines.isNotEmpty()) {
        val plural = if (file.partiallyCoveredLines.size == 1) "Line" else "Lines"
        appendLine("    $plural ${file.partiallyCoveredLines.joinToString(", ")} partially covered")
      }

      if (file.branchLines.isNotEmpty()) {
        val countSuffix = if (file.totalBranches > 0) " (${file.missedBranches} of ${file.totalBranches})" else ""
        val rendered = file.branchLines.joinToString(", ") { "${it.line} (${it.missed}/${it.total})" }

        appendLine("    Branches $rendered missed$countSuffix")
      }
    }
  }
}

/**
 * Parameters for building JSON output.
 *
 * @param projectPath the Gradle project path (e.g., `:app`)
 * @param passed true if the coverage gate passed overall
 * @param metricResults computed results for each coverage metric
 * @param filesWithGaps source files that have uncovered lines or missed branch lines
 * @param prettyPrint whether to format the JSON output with indentation, defaults to `false`
 * @param source provenance of the source XML, or null to omit the `source` block from the report
 */
internal data class JsonOutputParams(
  val projectPath: String,
  val passed: Boolean,
  val metricResults: Map<CoverageMetric, MetricResult>,
  val filesWithGaps: List<FileCoverage>,
  val prettyPrint: Boolean = false,
  val source: SourceProvenance? = null,
)

/**
 * Builds a JSON-formatted gap report from coverage results. Converts metrics to MetricJson DTOs and includes only files
 * with gaps.
 *
 * @param params the parameters for building JSON output
 * @return the JSON-formatted gap report
 */
internal fun buildJsonOutput(params: JsonOutputParams): String {
  val projectPath = params.projectPath
  val passed = params.passed
  val metricResults = params.metricResults
  val filesWithGaps = params.filesWithGaps
  val prettyPrint = params.prettyPrint
  val source = params.source
  val json = Json { this.prettyPrint = prettyPrint }
  val report =
    GapReport(
      module = projectPath,
      passed = passed,
      metrics =
        metricResults.entries.associate { (metric, r) ->
          metric.name to MetricJson(r.covered, r.total, r.percent, r.threshold, r.passed, r.headroom)
        },
      files =
        filesWithGaps.map { file ->
          FileGap(
            file.name,
            file.packageName,
            file.uncoveredLines,
            file.branchLines.map { BranchGap(it.line, it.missed, it.total, it.fullyInstructionCovered) },
            file.partiallyCoveredLines,
            file.missedInstructionsCold,
            file.missedInstructionsResidual,
            classifyGapKind(file),
            classifyDominantGapKind(file),
          )
        },
      source = source,
    )

  return json.encodeToString<GapReport>(report)
}

/**
 * Builds the JSON for `gap-line-counts.json`: each file in [files] with the counts for its gap lines, in the order
 * given. Zero counts are written explicitly.
 *
 * @param projectPath the Gradle project path of the module
 * @param files the files with gaps, already in report order
 * @param prettyPrint whether to indent the JSON
 * @return the JSON-formatted line counts report
 */
internal fun buildLineCountsJson(projectPath: String, files: List<FileCoverage>, prettyPrint: Boolean): String {
  val json = Json { this.prettyPrint = prettyPrint }
  val report =
    GapLineCountsReport(
      module = projectPath,
      files = files.map { FileLineCounts(it.name, it.packageName, it.gapLineCounts) },
    )

  return json.encodeToString<GapLineCountsReport>(report)
}

// ─── The Gradle task ────────────────────────────────────────────────────────

/**
 * Gradle task that validates Kotlin/Kotlin-JVM coverage against configured thresholds and reports gaps in both
 * human-readable and JSON formats.
 */
@DisableCachingByDefault(because = "Configured to always generate a fresh report and freshness provenance")
public abstract class KoverGateReportTask : DefaultTask() {
  /** The Kover XML report file input (path-sensitive, cacheable). */
  @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) public abstract val xmlReportFile: RegularFileProperty

  /** Minimum required line coverage percentage. Defaults to `100`. */
  @get:Input public abstract val minLineCoverage: Property<Int>

  /** Minimum required branch coverage percentage. Defaults to `100`. */
  @get:Input public abstract val minBranchCoverage: Property<Int>

  /** Minimum required instruction coverage percentage. Defaults to `100`. */
  @get:Input public abstract val minInstructionCoverage: Property<Int>

  /** Minimum required method coverage percentage. Defaults to `100`. */
  @get:Input public abstract val minMethodCoverage: Property<Int>

  /** Minimum required class coverage percentage. Defaults to `100`. */
  @get:Input public abstract val minClassCoverage: Property<Int>

  /** Metrics to exclude from coverage validation. Defaults to empty set. */
  @get:Input public abstract val disabledMetrics: SetProperty<CoverageMetric>

  /**
   * Kover-style class-name wildcard patterns to exclude from coverage at parse time, from
   * [CoverageGateExtension.excludePatterns]. Applied independent of whatever exclusions Kover itself was configured
   * with, so the gate does not depend on Kover's own filters surviving to the XML this task reads.
   */
  @get:Input public abstract val excludePatterns: SetProperty<String>

  /**
   * Whether to pretty-print the JSON gap report output.
   *
   * When `true`, the JSON is formatted with indentation for human readability. When `false` (the default), compact JSON
   * is emitted.
   */
  @get:Input public abstract val prettyPrintJson: Property<Boolean>

  /** Output path for the JSON gap report. Defaults to `build/reports/kover/gap-report.json`. */
  @get:OutputFile public abstract val jsonReportFile: RegularFileProperty

  /**
   * Output path for the previous build's gap report, rotated aside before the new one is written. Defaults to
   * `build/reports/kover/gap-report-baseline.json`. Consumed by `koverGateDelta` to compute how coverage moved since
   * the last build.
   */
  @get:OutputFile public abstract val baselineReportFile: RegularFileProperty

  /**
   * Whether to also write [lineCountsReportFile]. When `false`, any existing file is deleted so a stale one cannot be
   * mistaken for current data.
   */
  @get:Input public abstract val lineCountsReport: Property<Boolean>

  /**
   * Output path for the per-line counts of every gap line. Defaults to `build/reports/kover/gap-line-counts.json`; only
   * present when [lineCountsReport] is `true`.
   */
  @get:OutputFile public abstract val lineCountsReportFile: RegularFileProperty

  /**
   * Gradle project path (e.g., `:app`), set by the plugin from [org.gradle.api.Project.getPath]. Used as the module
   * identifier in console and JSON output.
   */
  @get:Internal public abstract val projectPath: Property<String>

  /**
   * Build scripts whose modification times are compared against the Kover XML report's modification time to detect a
   * stale report. Wired by the plugin to the module's and root project's build scripts, the settings file, and the
   * version catalog. Declared `@Internal` because the task is configured to always run, so these files do not
   * participate in up-to-date checking.
   */
  @get:Internal public abstract val buildScripts: ConfigurableFileCollection

  /**
   * Path to the stamp file written by the resolved Kover XML producer task's `doLast` action, recording the XML's
   * identity (build id, mtime, size) at the instant the producer finished. Compared against the XML's identity at read
   * time to detect a before-read report-contention rewrite. Always wired to `build/reports/kover/producer-stamp.txt`;
   * the file may not exist on disk when no producer stamped this build (no known producer, or the producer was reused).
   */
  @get:Internal public abstract val producerStampFile: RegularFileProperty

  /**
   * Fully-qualified path of the task that produces the Kover XML this task reads, used to name the producer in a
   * before-read contention warning. Unset when no producer task is known.
   */
  @get:Internal public abstract val producerTaskPath: Property<String>

  /**
   * Whether a detected before-read report-contention rewrite fails the build, from
   * [CoverageGateExtension.failOnContendedReport]. Defaults to `false`.
   */
  @get:Input public abstract val failOnContendedReport: Property<Boolean>

  /**
   * The freshness service of the plugin classloader this task was loaded through, set where the task is registered, so
   * [KoverFreshnessService.buildId] can be read synchronously to detect a producer stamp left over from a previous
   * build.
   */
  @get:Internal internal abstract val freshnessService: Property<KoverFreshnessService>

  @TaskAction
  public fun generate() {
    val xmlFile = xmlReportFile.get().asFile

    if (!xmlFile.exists()) {
      throw GradleException(
        "Kover XML report not found at ${xmlFile.absolutePath}. " +
          "Ensure tests were executed and the Kover XML report task ran successfully."
      )
    }

    val readIdentity = XmlIdentity(modifiedEpochMs = xmlFile.lastModified(), sizeBytes = xmlFile.length())
    val service = freshnessService.get()
    val contentionState = resolveContentionState(xmlFile, readIdentity, service)

    service.recordGateRead(
      GateReadObservation(
        projectPath = projectPath.get(),
        xmlPath = xmlFile.absolutePath,
        modifiedEpochMs = readIdentity.modifiedEpochMs,
        sizeBytes = readIdentity.sizeBytes,
      )
    )

    val parseResult = parseFilteredCoverage(xmlFile, excludePatterns.get())
    val thresholds =
      mapOf(
        CoverageMetric.LINE to minLineCoverage.get(),
        CoverageMetric.BRANCH to minBranchCoverage.get(),
        CoverageMetric.INSTRUCTION to minInstructionCoverage.get(),
        CoverageMetric.METHOD to minMethodCoverage.get(),
        CoverageMetric.CLASS to minClassCoverage.get(),
      )
    val metricResults = computeMetricResults(parseResult, disabledMetrics.get(), thresholds)
    val overallPassed = metricResults.values.all { it.passed }
    val filesWithGaps =
      sortFilesByInstructionLeverage(
        parseResult.files.filter {
          it.uncoveredLines.isNotEmpty() || it.partiallyCoveredLines.isNotEmpty() || it.branchLines.isNotEmpty()
        }
      )
    val buildScriptTimes = buildScripts.files.filter { it.exists() }.map { it.lastModified() }
    val provenance =
      computeProvenance(
        xmlFile.absolutePath,
        xmlFile.lastModified(),
        buildScriptTimes,
        contentionState.rewrittenBeforeRead,
      )

    writeJsonReport(metricResults, filesWithGaps, overallPassed, provenance)
    writeLineCountsReport(filesWithGaps)

    val summary = buildConsoleOutput(projectPath.get(), metricResults, filesWithGaps, overallPassed)

    logger.lifecycle(summary)

    emitWarnings(provenance, contentionState.warning)
  }

  /** Reads and parses [producerStampFile], or returns `null` when no stamp exists on disk. */
  private fun readProducerStamp(): ProducerStamp? {
    val stampFile = producerStampFile.orNull?.asFile

    return stampFile?.takeIf { it.exists() }?.let { parseStamp(it.readText()) }
  }

  /**
   * Resolves the before-read report-contention state for [xmlFile]: whether the gate's [readIdentity] differs from what
   * [service]'s producer stamp recorded, and the warning text when it does (§4).
   */
  private fun resolveContentionState(
    xmlFile: File,
    readIdentity: XmlIdentity,
    service: KoverFreshnessService,
  ): ContentionState {
    val stamp = readProducerStamp()
    val verdict = detectBeforeReadRewrite(stamp, service.buildId, readIdentity.modifiedEpochMs, readIdentity.sizeBytes)
    val rewrittenBeforeRead = verdict == ContentionVerdict.REWRITTEN
    val warning =
      if (rewrittenBeforeRead && stamp != null) {
        buildBeforeReadWarning(
          projectPath = projectPath.get(),
          xmlPath = xmlFile.absolutePath,
          producerTaskPath = producerTaskPath.getOrElse("<unknown producer>"),
          stamp = stamp,
          actual = readIdentity,
        )
      } else {
        null
      }

    return ContentionState(rewrittenBeforeRead, warning)
  }

  /**
   * Rotates the existing [jsonFile] aside to [baselineReportFile] before it is overwritten with the new report, so
   * `koverGateDelta` can compare this build's coverage against the previous one.
   *
   * Copies bytes verbatim rather than parsing and re-serializing, so the baseline is never silently rewritten under
   * this build's [prettyPrintJson] setting and a malformed leftover [jsonFile] cannot fail the build. If no prior
   * report exists (first build, or a build immediately after `clean`), any stale baseline left over from before a
   * `clean` is deleted rather than compared against a fresh report. Never throws: rotation is not part of the gate's
   * verdict, so any I/O failure is logged at `warn` and otherwise ignored.
   */
  private fun rotateBaseline(jsonFile: File) {
    val baselineFile = baselineReportFile.get().asFile

    try {
      if (jsonFile.exists()) {
        baselineFile.parentFile.mkdirs()
        jsonFile.copyTo(baselineFile, overwrite = true)
      } else if (baselineFile.exists()) {
        baselineFile.delete()
      }
    } catch (e: IOException) {
      logger.warn("KoverGate: failed to rotate coverage baseline: ${e.message}")
    } catch (e: SecurityException) {
      logger.warn("KoverGate: failed to rotate coverage baseline: ${e.message}")
    }
  }

  /** Writes the JSON gap report to [jsonReportFile], rotating the previous report to [baselineReportFile] first. */
  private fun writeJsonReport(
    metricResults: Map<CoverageMetric, MetricResult>,
    filesWithGaps: List<FileCoverage>,
    overallPassed: Boolean,
    provenance: SourceProvenance,
  ) {
    val jsonFile = jsonReportFile.get().asFile

    rotateBaseline(jsonFile)
    jsonFile.parentFile.mkdirs()
    jsonFile.writeText(
      buildJsonOutput(
        JsonOutputParams(
          projectPath = projectPath.get(),
          passed = overallPassed,
          metricResults = metricResults,
          filesWithGaps = filesWithGaps,
          prettyPrint = prettyPrintJson.get(),
          source = provenance,
        )
      )
    )
  }

  /**
   * Writes [lineCountsReportFile] for [filesWithGaps] when [lineCountsReport] is on, and deletes it when off. Never
   * throws: the file is not part of the gate's verdict, so any I/O failure is logged at `warn` and otherwise ignored.
   */
  private fun writeLineCountsReport(filesWithGaps: List<FileCoverage>) {
    val file = lineCountsReportFile.get().asFile

    try {
      if (lineCountsReport.get()) {
        file.parentFile.mkdirs()
        file.writeText(buildLineCountsJson(projectPath.get(), filesWithGaps, prettyPrintJson.get()))
      } else if (file.exists()) {
        file.delete()
      }
    } catch (e: IOException) {
      logger.warn("KoverGate: failed to update the line counts report: ${e.message}")
    } catch (e: SecurityException) {
      logger.warn("KoverGate: failed to update the line counts report: ${e.message}")
    }
  }

  /** Logs the freshness warning (if any) and either logs or fails the build on [contentionWarning] (if any). */
  private fun emitWarnings(provenance: SourceProvenance, contentionWarning: String?) {
    val freshnessWarning = buildFreshnessWarning(provenance)

    if (freshnessWarning != null) {
      logger.warn(freshnessWarning)
    }

    if (contentionWarning != null) {
      if (failOnContendedReport.get()) {
        throw GradleException(contentionWarning)
      } else {
        logger.warn(contentionWarning)
      }
    }
  }

  /** Before-read report-contention outcome for a single [generate] run (§4). */
  private data class ContentionState(val rewrittenBeforeRead: Boolean, val warning: String?)
}

/**
 * Computes a [MetricResult] per enabled [CoverageMetric], vacuously passing at 100% when a metric is absent from the
 * XML.
 */
private fun computeMetricResults(
  parseResult: ParseResult,
  disabled: Set<CoverageMetric>,
  thresholds: Map<CoverageMetric, Int>,
): Map<CoverageMetric, MetricResult> =
  CoverageMetric.entries
    .filter { it !in disabled }
    .associate { metric ->
      val counter = parseResult.moduleCounters[metric]
      val result =
        if (counter != null) {
          computeMetricResult(counter.covered, counter.missed, thresholds[metric]!!)
        } else {
          computeMetricResult(0, 0, thresholds[metric]!!)
        }
      metric to result
    }
