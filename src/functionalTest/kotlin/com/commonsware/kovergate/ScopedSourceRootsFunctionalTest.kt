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
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@Suppress("FunctionNaming", "TooManyFunctions")
class ScopedSourceRootsFunctionalTest {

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
        rootProject.name = "source-roots-test"
        """
          .trimIndent()
      )
  }

  private fun writeJvmBuildFile(extraConfig: String) {
    File(projectDir, "build.gradle.kts")
      .writeText(
        """
        plugins {
            kotlin("jvm") version "2.0.21"
            id("org.jetbrains.kotlinx.kover") version "$TEST_KOVER_VERSION"
            id("com.commonsware.kovergate")
        }
        repositories { mavenCentral() }
        dependencies { testImplementation(kotlin("test")) }
        tasks.test { useJUnitPlatform() }
        """
          .trimIndent() + "\n" + zeroThresholds + "\n" + extraConfig
      )
  }

  /**
   * Writes a Kotlin Multiplatform build with one JVM target named [targetName] (`jvm()` for the default name), followed
   * by [extraConfig].
   */
  private fun writeKmpBuildFile(targetName: String = "jvm", extraConfig: String = "") {
    val target = if (targetName == "jvm") "jvm()" else "jvm(\"$targetName\")"

    File(projectDir, "build.gradle.kts")
      .writeText(
        """
        plugins {
            kotlin("multiplatform") version "2.0.21"
            id("org.jetbrains.kotlinx.kover") version "$TEST_KOVER_VERSION"
            id("com.commonsware.kovergate")
        }
        repositories { mavenCentral() }
        kotlin {
            $target
            sourceSets {
                commonTest.dependencies { implementation(kotlin("test")) }
            }
        }
        """
          .trimIndent() + "\n" + zeroThresholds + "\n" + extraConfig
      )
  }

  /**
   * Writes an `expect fun platform()` in `commonMain` and its `actual` in `desktopMain`, both in `Platform.kt` of
   * package `com.example`, plus a `commonTest` test that calls it. When [withUncovered] is `true`, the `desktopMain`
   * file also holds an uncovered top-level function, which only the `actual` file can contain.
   */
  private fun writePlatformSources(withUncovered: Boolean) {
    val commonDir = File(projectDir, "src/commonMain/kotlin/com/example")
    val desktopDir = File(projectDir, "src/desktopMain/kotlin/com/example")
    val uncovered = if (withUncovered) "\nfun uncoveredPlatform(): String = \"uncovered\"\n" else ""

    commonDir.mkdirs()
    desktopDir.mkdirs()
    File(commonDir, "Platform.kt").writeText("package com.example\n\nexpect fun platform(): String\n")
    File(desktopDir, "Platform.kt")
      .writeText("package com.example\n\nactual fun platform(): String = \"desktop\"\n$uncovered")
    writePlatformTest()
  }

  private fun writePlatformTest() {
    val dir = File(projectDir, "src/commonTest/kotlin/com/example")

    dir.mkdirs()
    File(dir, "PlatformTest.kt")
      .writeText(
        "package com.example\n\nimport kotlin.test.Test\nimport kotlin.test.assertEquals\n\n" +
          "class PlatformTest {\n    @Test fun testPlatform() = assertEquals(\"desktop\", platform())\n}\n"
      )
  }

  /**
   * Writes a class named [className] under [sourceRoot] in package `com.example`, with a covered `covered()` function
   * and, when [withUncovered] is `true`, an uncovered `uncovered()` function.
   */
  private fun writeSource(sourceRoot: String, className: String, withUncovered: Boolean) {
    val dir = File(projectDir, "$sourceRoot/com/example")
    val uncovered = if (withUncovered) "\n    fun uncovered(): String = \"uncovered\"" else ""

    dir.mkdirs()
    File(dir, "$className.kt")
      .writeText("package com.example\n\nclass $className {\n    fun covered(): String = \"covered\"$uncovered\n}\n")
  }

  /**
   * Writes a test under [testRoot] that calls `covered()` on each of [classNames], named after those classes so test
   * roots compiled together (KMP's `commonTest` and `jvmTest`) do not clash.
   */
  private fun writeTest(testRoot: String, classNames: List<String>) {
    val dir = File(projectDir, "$testRoot/com/example")
    val testClassName = classNames.joinToString("") + "Test"
    val tests = classNames.joinToString("\n") { "    @Test fun test$it() = assertEquals(\"covered\", $it().covered())" }

    dir.mkdirs()
    File(dir, "$testClassName.kt")
      .writeText(
        "package com.example\n\nimport kotlin.test.Test\nimport kotlin.test.assertEquals\n\n" +
          "class $testClassName {\n$tests\n}\n"
      )
  }

  private fun git(vararg args: String) {
    val process = ProcessBuilder(listOf("git") + args).directory(projectDir).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().readText()
    val code = process.waitFor()

    check(code == 0) { "git ${args.joinToString(" ")} failed ($code): $output" }
  }

  private fun commitBaseAndBranch() {
    git("init", "-b", "main")
    git("config", "user.email", "test@example.com")
    git("config", "user.name", "Test User")
    git("add", ".")
    git("commit", "-m", "base")
    git("checkout", "-b", "feature")
  }

  private fun commitBranchChanges() {
    git("add", ".")
    git("commit", "-m", "add uncovered functions")
  }

  private fun runner(vararg args: String): GradleRunner =
    GradleRunner.create().withProjectDir(projectDir).withArguments(*args, "--stacktrace").withPluginClasspath()

  private fun readScopedReport(): GapReport {
    val jsonFile = File(projectDir, "build/reports/kover/scoped-gap-report.json")

    assertTrue(jsonFile.exists(), "Scoped report should be written")

    return Json.decodeFromString<GapReport>(jsonFile.readText())
  }

  @Test
  fun `KMP scoped report includes changed files from commonMain and jvmMain`() {
    writeSettingsFile()
    writeKmpBuildFile()
    writeSource("src/commonMain/kotlin", "Shared", withUncovered = false)
    writeSource("src/jvmMain/kotlin", "JvmOnly", withUncovered = false)
    writeTest("src/commonTest/kotlin", listOf("Shared"))
    writeTest("src/jvmTest/kotlin", listOf("JvmOnly"))
    commitBaseAndBranch()
    writeSource("src/commonMain/kotlin", "Shared", withUncovered = true)
    writeSource("src/jvmMain/kotlin", "JvmOnly", withUncovered = true)
    commitBranchChanges()

    runner("jvmTest", "koverGateReport").build()
    val result = runner("koverGateScopedReport", "-PkoverGateBase=main").build()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateScopedReport")?.outcome)
    val report = readScopedReport()

    assertEquals(setOf("Shared.kt", "JvmOnly.kt"), report.files.map { it.name }.toSet(), "files: ${report.files}")
  }

  @Test
  fun `scoped report includes changed files from an extra Kotlin srcDir`() {
    writeSettingsFile()
    writeJvmBuildFile("kotlin { sourceSets.named(\"main\") { kotlin.srcDir(\"src/extra/kotlin\") } }")
    writeSource("src/main/kotlin", "Standard", withUncovered = false)
    writeSource("src/extra/kotlin", "Extra", withUncovered = false)
    writeTest("src/test/kotlin", listOf("Standard", "Extra"))
    commitBaseAndBranch()
    writeSource("src/extra/kotlin", "Extra", withUncovered = true)
    commitBranchChanges()

    runner("test", "koverGateReport").build()
    val result = runner("koverGateScopedReport", "-PkoverGateBase=main").build()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateScopedReport")?.outcome)
    val report = readScopedReport()

    assertEquals(listOf("Extra.kt"), report.files.map { it.name }, "files: ${report.files}")
  }

  @Test
  fun `sourceRoots override replaces the derived roots`() {
    writeSettingsFile()
    writeJvmBuildFile("koverGate { sourceRoots.from(\"src/empty\") }")
    writeSource("src/main/kotlin", "Standard", withUncovered = false)
    writeTest("src/test/kotlin", listOf("Standard"))
    commitBaseAndBranch()
    writeSource("src/main/kotlin", "Standard", withUncovered = true)
    commitBranchChanges()
    File(projectDir, "src/empty").mkdirs()

    runner("test", "koverGateReport").build()
    val result = runner("koverGateScopedReport", "-PkoverGateBase=main").build()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateScopedReport")?.outcome)
    val report = readScopedReport()

    assertTrue(report.files.isEmpty(), "override root holds no sources, so nothing resolves: ${report.files}")
    assertTrue(result.output.contains("could not be found under the source roots"), result.output)
    assertTrue(result.output.contains("com/example/Standard.kt"), result.output)
    assertTrue(result.output.contains("Source roots searched: src/empty"), result.output)
    assertTrue(result.output.contains("koverGate { sourceRoots.from(...) }"), result.output)
  }

  @Test
  fun `default source roots produce no unresolved-file warning`() {
    writeSettingsFile()
    writeJvmBuildFile("")
    writeSource("src/main/kotlin", "Standard", withUncovered = false)
    writeTest("src/test/kotlin", listOf("Standard"))
    commitBaseAndBranch()
    writeSource("src/main/kotlin", "Standard", withUncovered = true)
    commitBranchChanges()

    runner("test", "koverGateReport").build()
    val result = runner("koverGateScopedReport", "-PkoverGateBase=main").build()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateScopedReport")?.outcome)
    assertEquals(listOf("Standard.kt"), readScopedReport().files.map { it.name })
    assertFalse(result.output.contains("could not be found under the source roots"), result.output)
  }

  @Test
  fun `KMP scoped report resolves an actual file ahead of its expect file for the gated JVM target`() {
    writeSettingsFile()
    writeKmpBuildFile(targetName = "desktop")
    writePlatformSources(withUncovered = false)
    commitBaseAndBranch()
    writePlatformSources(withUncovered = true)
    commitBranchChanges()

    runner("desktopTest", "koverGateReport").build()
    val result = runner("koverGateScopedReport", "-PkoverGateBase=main").build()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateScopedReport")?.outcome)
    val report = readScopedReport()

    assertEquals(listOf("Platform.kt"), report.files.map { it.name }, "files: ${report.files}")
    assertTrue(report.files.single().uncoveredLines.isNotEmpty(), "files: ${report.files}")
  }

  @Test
  fun `KMP scoped report resolves an actual file with the configuration cache`() {
    writeSettingsFile()
    writeKmpBuildFile(targetName = "desktop")
    writePlatformSources(withUncovered = false)
    commitBaseAndBranch()
    writePlatformSources(withUncovered = true)
    commitBranchChanges()

    runner("desktopTest", "koverGateReport").build()
    runner("koverGateScopedReport", "-PkoverGateBase=main", "--configuration-cache").build()
    val result = runner("koverGateScopedReport", "-PkoverGateBase=main", "--configuration-cache").build()

    assertTrue(
      result.output.contains("Reusing configuration cache"),
      "Expected configuration cache to be reused on second run. Output:\n${result.output}",
    )
    val report = readScopedReport()

    assertEquals(listOf("Platform.kt"), report.files.map { it.name }, "files: ${report.files}")
    assertTrue(report.files.single().uncoveredLines.isNotEmpty(), "files: ${report.files}")
  }

  @Test
  fun `KMP scoped report resolves most specific first when no single JVM target is gated`() {
    writeSettingsFile()
    writeKmpBuildFile(targetName = "desktop", extraConfig = "koverGate { xmlReportTask.set(\"koverXmlReport\") }")
    writePlatformSources(withUncovered = false)
    commitBaseAndBranch()
    writePlatformSources(withUncovered = true)
    commitBranchChanges()

    runner("desktopTest", "koverGateReport").build()
    val result = runner("koverGateScopedReport", "-PkoverGateBase=main").build()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateScopedReport")?.outcome)
    val report = readScopedReport()

    assertEquals(listOf("Platform.kt"), report.files.map { it.name }, "files: ${report.files}")
    assertTrue(report.files.single().uncoveredLines.isNotEmpty(), "files: ${report.files}")
  }
}
