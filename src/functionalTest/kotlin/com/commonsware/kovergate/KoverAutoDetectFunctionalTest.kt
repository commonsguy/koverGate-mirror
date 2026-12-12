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
import kotlinx.serialization.json.Json
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * Covers auto-detection of the Kover XML producer (blank `xmlReportTask`) when koverGate is applied before the Kotlin
 * and Kover plugins: it must still choose `koverXmlReportJvm`, as it does when koverGate is applied last, and the
 * report of a renamed Kotlin Multiplatform JVM target such as `jvm("desktop")`.
 */
@Suppress("FunctionNaming", "TooManyFunctions")
class KoverAutoDetectFunctionalTest {

  @TempDir lateinit var projectDir: File

  private val zeroThresholds =
    """
    koverGate {
        minLineCoverage.set(0)
        minBranchCoverage.set(0)
        minInstructionCoverage.set(0)
        minMethodCoverage.set(0)
        minClassCoverage.set(0)
    }
    """
      .trimIndent()

  private fun writeSettingsFile() {
    File(projectDir, "settings.gradle.kts")
      .writeText(
        """
        pluginManagement {
            repositories {
                gradlePluginPortal()
                mavenCentral()
            }
        }
        rootProject.name = "auto-detect-test"
        """
          .trimIndent()
      )
  }

  private fun writeJvmBuildFile(extraConfig: String = "") {
    File(projectDir, "build.gradle.kts")
      .writeText(
        """
        plugins {
            id("com.commonsware.kovergate")
            kotlin("jvm") version "2.0.21"
            id("org.jetbrains.kotlinx.kover") version "$TEST_KOVER_VERSION"
        }
        repositories { mavenCentral() }
        dependencies { testImplementation(kotlin("test")) }
        tasks.test { useJUnitPlatform() }
        """
          .trimIndent() + "\n" + zeroThresholds + "\n" + extraConfig
      )
    writeSourceAndTest("src/main/kotlin", "src/test/kotlin")
  }

  private fun writeKmpBuildFile(jvmTargetName: String? = null) {
    val jvmTarget = if (jvmTargetName == null) "jvm()" else "jvm(\"$jvmTargetName\")"

    File(projectDir, "build.gradle.kts")
      .writeText(
        """
        plugins {
            id("com.commonsware.kovergate")
            kotlin("multiplatform") version "2.0.21"
            id("org.jetbrains.kotlinx.kover") version "$TEST_KOVER_VERSION"
        }
        repositories { mavenCentral() }
        kotlin {
            $jvmTarget
            sourceSets {
                commonTest.dependencies { implementation(kotlin("test")) }
            }
        }
        """
          .trimIndent() + "\n" + zeroThresholds
      )
    writeSourceAndTest("src/commonMain/kotlin", "src/commonTest/kotlin")
  }

  private fun writeSourceAndTest(sourceRoot: String, testRoot: String) {
    val sourceDir = File(projectDir, "$sourceRoot/com/example")
    val testDir = File(projectDir, "$testRoot/com/example")

    sourceDir.mkdirs()
    testDir.mkdirs()
    File(sourceDir, "Covered.kt")
      .writeText("package com.example\n\nclass Covered {\n    fun covered(): String = \"covered\"\n}\n")
    File(testDir, "CoveredTest.kt")
      .writeText(
        "package com.example\n\nimport kotlin.test.Test\nimport kotlin.test.assertEquals\n\n" +
          "class CoveredTest {\n    @Test fun test() = assertEquals(\"covered\", Covered().covered())\n}\n"
      )
  }

  private fun runner(vararg args: String): GradleRunner =
    GradleRunner.create().withProjectDir(projectDir).withArguments(*args, "--stacktrace").withPluginClasspath()

  private fun readXmlPath(): String {
    val jsonFile = File(projectDir, "build/reports/kover/gap-report.json")

    assertTrue(jsonFile.exists(), "Gap report should be written")

    return Json.decodeFromString<GapReport>(jsonFile.readText()).source?.xmlPath.orEmpty().replace('\\', '/')
  }

  private fun assertReportWasGated(
    result: BuildResult,
    taskName: String = "koverXmlReportJvm",
    reportFileName: String = "reportJvm.xml",
  ) {
    assertEquals(TaskOutcome.SUCCESS, result.task(":$taskName")?.outcome, result.output)
    assertNull(result.task(":koverXmlReport"), "The total report should not run:\n${result.output}")
    assertTrue(readXmlPath().endsWith(reportFileName), "Gap report read '${readXmlPath()}'")
    assertTrue(File(projectDir, "build/reports/kover/producer-stamp.txt").exists(), "Producer stamp should be written")
  }

  @Test
  fun `JVM module with koverGate applied first gates koverXmlReportJvm`() {
    writeSettingsFile()
    writeJvmBuildFile()

    val result = runner("koverGateReport").build()

    assertReportWasGated(result)

    val doctor = runner("koverGateDoctor").build()

    assertTrue(doctor.output.contains("reportJvm.xml"), doctor.output)
    assertTrue(doctor.output.contains("Report-contention guard: FULL"), doctor.output)
  }

  @Test
  fun `KMP jvm module with koverGate applied first gates koverXmlReportJvm`() {
    writeSettingsFile()
    writeKmpBuildFile()

    val result = runner("koverGateReport").build()

    assertReportWasGated(result)

    val doctor = runner("koverGateDoctor").build()

    assertTrue(doctor.output.contains("reportJvm.xml"), doctor.output)
    assertTrue(doctor.output.contains("Report-contention guard: FULL"), doctor.output)
  }

  @Test
  fun `an unselected Kover producer running in the same build does not overwrite the producer stamp`() {
    writeSettingsFile()
    writeJvmBuildFile("tasks.named(\"koverXmlReport\") { mustRunAfter(\"koverXmlReportJvm\") }")

    val result = runner("koverXmlReport", "koverGateReport").build()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverXmlReport")?.outcome, result.output)
    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateReport")?.outcome, result.output)
    assertTrue(readXmlPath().endsWith("reportJvm.xml"), "Gap report read '${readXmlPath()}'")
    assertFalse(result.output.contains("REWRITTEN"), "Unexpected contention warning:\n${result.output}")
    assertFalse(result.output.contains("verdict may be wrong"), "Unexpected contention warning:\n${result.output}")
  }

  @Test
  fun `JVM module with koverGate applied first reuses the configuration cache`() {
    writeSettingsFile()
    writeJvmBuildFile()

    runner("koverGateReport", "--configuration-cache").build()

    val result = runner("koverGateReport", "--configuration-cache").build()

    assertTrue(
      result.output.contains("Reusing configuration cache"),
      "Expected configuration cache to be reused on second run. Output:\n${result.output}",
    )
    assertNull(result.task(":koverXmlReport"), "The total report should not run:\n${result.output}")
    assertTrue(readXmlPath().endsWith("reportJvm.xml"), "Gap report read '${readXmlPath()}'")
  }

  @Test
  fun `KMP module with a renamed jvm target gates its own report`() {
    writeSettingsFile()
    writeKmpBuildFile("desktop")

    val result = runner("koverGateReport").build()

    assertReportWasGated(result, "koverXmlReportDesktop", "reportDesktop.xml")

    val doctor = runner("koverGateDoctor").build()

    assertTrue(doctor.output.contains("reportDesktop.xml"), doctor.output)
    assertTrue(doctor.output.contains("Report-contention guard: FULL"), doctor.output)
  }

  @Test
  fun `KMP module with a renamed jvm target reuses the configuration cache`() {
    writeSettingsFile()
    writeKmpBuildFile("desktop")

    runner("koverGateReport", "--configuration-cache").build()

    val result = runner("koverGateReport", "--configuration-cache").build()

    assertTrue(
      result.output.contains("Reusing configuration cache"),
      "Expected configuration cache to be reused on second run. Output:\n${result.output}",
    )
    assertNull(result.task(":koverXmlReport"), "The total report should not run:\n${result.output}")
    assertTrue(readXmlPath().endsWith("reportDesktop.xml"), "Gap report read '${readXmlPath()}'")
  }
}
