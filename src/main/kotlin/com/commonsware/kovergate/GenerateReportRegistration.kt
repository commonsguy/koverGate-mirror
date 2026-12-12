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

import org.gradle.api.Project
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider

/**
 * Registers `koverGateGenerateReport`, which parses the Kover XML and writes the gap report JSON.
 *
 * @param project the module the plugin is applied to
 * @param extension the `koverGate {}` extension supplying thresholds and report options
 * @param producerStampFileProvider the producer-stamp file's location
 * @return the provider for the registered [KoverGateReportTask]
 */
internal fun registerGenerateReport(
  project: Project,
  extension: CoverageGateExtension,
  producerStampFileProvider: Provider<RegularFile>,
): org.gradle.api.tasks.TaskProvider<KoverGateReportTask> {
  val freshnessServiceProvider = freshnessServiceProvider(project)

  return project.tasks.register("koverGateGenerateReport", KoverGateReportTask::class.java) {
    usesService(freshnessServiceProvider)
    freshnessService.set(freshnessServiceProvider)
    group = "verification"
    description = "Parses Kover XML coverage and writes the gap report JSON"
    projectPath.set(project.path)
    minLineCoverage.set(extension.minLineCoverage)
    minBranchCoverage.set(extension.minBranchCoverage)
    minInstructionCoverage.set(extension.minInstructionCoverage)
    minMethodCoverage.set(extension.minMethodCoverage)
    minClassCoverage.set(extension.minClassCoverage)
    disabledMetrics.set(extension.disabledMetrics)
    excludePatterns.set(extension.excludePatterns)
    prettyPrintJson.set(extension.prettyPrintJson)
    jsonReportFile.set(project.layout.buildDirectory.file("reports/kover/gap-report.json"))
    baselineReportFile.set(project.layout.buildDirectory.file("reports/kover/gap-report-baseline.json"))
    lineCountsReport.set(extension.lineCountsReport)
    lineCountsReportFile.set(project.layout.buildDirectory.file("reports/kover/gap-line-counts.json"))
    buildScripts.from(buildScriptFiles(project))
    producerStampFile.set(producerStampFileProvider)
    failOnContendedReport.set(extension.failOnContendedReport)
    // Always re-run this cheap (XML→JSON) step so the freshness check is re-evaluated every build and a
    // stale gap report can never be served from an up-to-date or cached result.
    outputs.upToDateWhen { false }
  }
}

/**
 * Returns the build scripts whose modification times the generate and doctor tasks compare against the Kover XML to
 * detect a stale report: this module's build script, the root project's build script, the root settings file, and the
 * version catalog. Only files that currently exist are returned.
 *
 * @param project the module the plugin is applied to
 * @return the existing build-script files relevant to this module's coverage configuration
 */
internal fun buildScriptFiles(project: Project): List<java.io.File> {
  val rootDir = project.rootProject.projectDir
  val candidates =
    listOf(
      project.buildFile,
      project.rootProject.buildFile,
      java.io.File(rootDir, "settings.gradle.kts"),
      java.io.File(rootDir, "settings.gradle"),
      java.io.File(rootDir, "gradle/libs.versions.toml"),
    )

  return candidates.filter { it.exists() }
}
