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
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.options.Option
import org.gradle.work.DisableCachingByDefault

/**
 * Gradle task that reads a full gap report and emits a scoped version filtered to a selectable scope (e.g., lines
 * changed on the current branch).
 *
 * The task does not fail the build on in-scope gaps — it is a reporting task, not a gate. Output is written to
 * `build/reports/kover/scoped-gap-report.json` with the same `GapReport` shape, but `metrics` is empty and `passed` is
 * `true` only when no in-scope gaps remain. Each file entry carries `lines` and the missed-instruction counts,
 * `gapKind` and `dominantGapKind`, all recomputed from its in-scope lines alone, and files are ordered by that in-scope
 * leverage.
 */
@DisableCachingByDefault(because = "Git working-tree state is an untracked input; caching would produce stale results")
public abstract class KoverGateScopedReportTask : DefaultTask() {
  /** The input gap-report JSON file produced by `koverGateReport`. */
  @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) public abstract val gapReportFile: RegularFileProperty

  /**
   * The module's source-root directories, searched to map each coverage-report file to its `git diff` path.
   *
   * Defaults to the module's effective roots: `koverGate { sourceRoots }` when set, otherwise the roots derived from
   * the module's production source sets. Directories added here with `from(...)` are searched in addition to those.
   */
  @get:InputFiles
  @get:PathSensitive(PathSensitivity.RELATIVE)
  public abstract val sourceRoots: ConfigurableFileCollection

  /**
   * The base git reference to diff against (e.g., `main`).
   *
   * Defaults to the Gradle property `koverGateBase` if set, otherwise `main`. Can be overridden with the `--base` task
   * option for single-module invocations.
   */
  @get:Input public abstract val baseRef: Property<String>

  /**
   * Whether to leave out lines whose only change on the branch is the amount of whitespace, such as re-indentation from
   * wrapping a block (`git diff --ignore-space-change`).
   *
   * Defaults to the Gradle property `koverGateIgnoreSpaceChange` if set to `true`, otherwise `false`. Can be enabled
   * with the `--ignore-space-change` task option for single-module invocations.
   */
  @get:Input
  @get:Option(
    option = "ignore-space-change",
    description = "Ignore whitespace-amount changes when computing changed lines (default: false)",
  )
  public abstract val ignoreSpaceChange: Property<Boolean>

  /**
   * The scope filter to apply as a string (e.g., `"branch"`). Corresponds to a [ScopeType] name, case-insensitive.
   *
   * Stored as a `String` rather than `Property<ScopeType>` so the abstract property does not carry an `internal` type
   * in its signature, which would cause Gradle's bytecode generator to fail. Defaults to `"branch"`. Can be overridden
   * with the `--scope` task option.
   */
  @get:Input public abstract val scope: Property<String>

  /**
   * The git diff result: git root and changed lines per file.
   *
   * Set by the plugin from a `ValueSource` to ensure configuration-cache safety. Marked `@Internal` because it is not a
   * tracked input, so Gradle cannot tell when it changes (for example, when the base ref moves); the plugin therefore
   * marks the task as never up to date.
   */
  @get:Internal public abstract val gitDiff: Property<GitDiffResult>

  /**
   * The output scoped-gap-report JSON file.
   *
   * Defaults to `build/reports/kover/scoped-gap-report.json`.
   */
  @get:OutputFile public abstract val scopedReportFile: RegularFileProperty

  /**
   * The Kover XML report that the gap report was generated from, re-read to find each in-scope instrumented line for
   * the line-level delta.
   */
  @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) public abstract val xmlReportFile: RegularFileProperty

  /**
   * Class-name patterns excluded from the report, applied to [xmlReportFile] exactly as the generate task applies them,
   * so the line-level delta agrees with the gap report.
   */
  @get:Input public abstract val excludePatterns: SetProperty<String>

  /**
   * The output line-level delta JSON file, comparing this run's in-scope lines with the previous run's.
   *
   * Defaults to `build/reports/kover/scoped-gap-delta.json`.
   */
  @get:OutputFile public abstract val scopedDeltaFile: RegularFileProperty

  /**
   * The output file recording this run's in-scope lines for the next run to compare against. Its format is internal.
   *
   * Defaults to `build/reports/kover/scoped-line-state.json`.
   */
  @get:OutputFile public abstract val lineStateFile: RegularFileProperty

  /**
   * Whether to pretty-print the JSON gap report output.
   *
   * When `true`, the JSON is formatted with indentation for human readability. When `false` (the default), compact JSON
   * is emitted.
   */
  @get:Input public abstract val prettyPrintJson: Property<Boolean>

  /**
   * Gradle project path (e.g., `:app`), set by the plugin from [org.gradle.api.Project.getPath]. Used as the module
   * identifier in JSON output.
   */
  @get:Internal public abstract val projectPath: Property<String>

  /** The module's project directory, against which source roots are shown as relative paths in the log. */
  @get:Internal internal abstract val projectDirectory: DirectoryProperty

  /**
   * Sets the base git reference (supports task option `--base`).
   *
   * @param value the base ref to set
   */
  @Option(option = "base", description = "Base git ref to diff against (default: main)")
  internal fun setBase(value: String) {
    baseRef.set(value)
  }

  /**
   * Sets the scope type (supports task option `--scope`).
   *
   * @param value the scope name to set (e.g., `"branch"`)
   */
  @Option(option = "scope", description = "Scope filter to apply (default: branch)")
  internal fun setScope(value: String) {
    scope.set(value)
  }

  @TaskAction
  internal fun generate() {
    val gapReportJsonFile = gapReportFile.get().asFile
    val fullReport = Json.decodeFromString<GapReport>(gapReportJsonFile.readText())

    // Build path resolver from source roots and git root
    val gitRoot = gitDiff.get().gitRoot
    val sourceRootsList = sourceRoots.files.toList()
    val resolvePath = { gap: FileGap -> resolveGitRelativePath(gap, sourceRootsList, gitRoot) }

    // Parse the Kover XML once; the gap-line counts and the line-level delta both read it
    val coverageFiles = parseFilteredCoverage(xmlReportFile.get().asFile, excludePatterns.get()).files
    val gapLineCounts = coverageFiles.associate { (it.packageName to it.name) to it.gapLineCounts }

    // Select and apply the scope filter
    val untrackedPaths = gitDiff.get().untrackedPaths
    val filter =
      when (ScopeType.valueOf(scope.get().uppercase())) {
        ScopeType.BRANCH ->
          BranchDiffScopeFilter(
            changedLinesByPath = gitDiff.get().changedLinesByPath,
            untrackedPaths = untrackedPaths,
            resolvePath = resolvePath,
            lineCountsOf = { gap -> gapLineCounts[gap.packageName to gap.name] },
          )
      }

    val provenance =
      ScopeProvenance(
        type = scope.get().lowercase(),
        ignoreSpaceChange = ignoreSpaceChange.get(),
        baseRef = baseRef.get(),
        resolvedBaseRef = gitDiff.get().resolvedBaseRef,
        mergeBase = gitDiff.get().mergeBase,
      )
    val scoped = filter.apply(fullReport).copy(scope = provenance)

    // Write scoped report JSON
    val scopedFile = scopedReportFile.get().asFile

    scopedFile.parentFile.mkdirs()
    val json = Json { prettyPrint = prettyPrintJson.get() }
    scopedFile.writeText(json.encodeToString<GapReport>(scoped))

    // Log a concise console summary (no throw on failure for a reporting task)
    val status = if (scoped.passed) "PASSED" else "FAILED"
    val gapCount = scoped.files.size
    val fileSuffix = if (gapCount == 1) "file" else "files"
    val untrackedCount = scoped.files.count { resolvePath(it) in untrackedPaths }
    val untrackedNote = if (untrackedCount > 0) ", $untrackedCount untracked" else ""
    val summary =
      "Scoped coverage gate [$status] for ${projectPath.get()} ($gapCount $fileSuffix with in-scope gaps$untrackedNote)"

    logger.lifecycle(summary)

    warnAboutUnresolvedSources(coverageFiles, sourceRootsList, gitRoot)

    writeLineDelta(coverageFiles, sourceRootsList)
  }

  /**
   * Logs a warning naming the coverage-report files that could not be found under any source root, which the scoped
   * report silently leaves out. Logs nothing when every file resolved.
   *
   * @param files the parsed coverage of every file in the Kover XML
   * @param sourceRootsList the module's source roots
   * @param gitRoot the git repository root
   */
  private fun warnAboutUnresolvedSources(files: List<FileCoverage>, sourceRootsList: List<File>, gitRoot: File) {
    val unresolved =
      files
        .filter { resolveGitRelativePath(it.packageName, it.name, sourceRootsList, gitRoot) == null }
        .map { if (it.packageName.isEmpty()) it.name else "${it.packageName}/${it.name}" }
    val projectDir = projectDirectory.get().asFile
    val rootsSearched = sourceRootsList.map { projectRelativePath(projectDir, it) }
    val warning = unresolvedSourcesWarning(projectPath.get(), unresolved, rootsSearched)

    if (warning != null) logger.warn(warning)
  }

  /**
   * Compares this run's in-scope lines with the previous run's, writes the delta and then this run's state for the next
   * run, and logs a one-line summary.
   *
   * @param files the parsed coverage of every file in the Kover XML
   * @param sourceRootsList the module's source roots
   */
  private fun writeLineDelta(files: List<FileCoverage>, sourceRootsList: List<File>) {
    val current = buildScopedLineState(files, gitDiff.get(), ignoreSpaceChange.get(), sourceRootsList)
    val stateFile = lineStateFile.get().asFile
    val baseline = readLineState(stateFile)
    val delta = computeScopedLineDelta(projectPath.get(), baseline, current)
    val deltaFile = scopedDeltaFile.get().asFile

    deltaFile.parentFile.mkdirs()
    val json = Json { prettyPrint = prettyPrintJson.get() }

    deltaFile.writeText(json.encodeToString(delta))

    stateFile.parentFile.mkdirs()
    stateFile.writeText(Json.encodeToString(current))

    logger.lifecycle(renderScopedDeltaSummary(delta))
  }

  private fun readLineState(file: File): ScopedLineState? {
    if (!file.exists()) return null

    return try {
      Json.decodeFromString<ScopedLineState>(file.readText())
    } catch (e: SerializationException) {
      logger.warn("KoverGate: scoped line state at $file is malformed, treating as absent: ${e.message}")
      null
    }
  }
}
