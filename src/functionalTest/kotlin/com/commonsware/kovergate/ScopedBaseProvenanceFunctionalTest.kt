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

@Suppress("FunctionNaming", "TooManyFunctions")
class ScopedBaseProvenanceFunctionalTest {

  @TempDir lateinit var projectDir: File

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
        rootProject.name = "test-project"
        """
          .trimIndent()
      )
  }

  private fun writeBuildFile() {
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
        koverGate {
            minLineCoverage.set(0)
            minBranchCoverage.set(0)
            minInstructionCoverage.set(0)
            minMethodCoverage.set(0)
            minClassCoverage.set(0)
        }
        """
          .trimIndent()
      )
  }

  private fun git(vararg args: String): String {
    val process = ProcessBuilder(listOf("git") + args).directory(projectDir).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().readText()
    val code = process.waitFor()

    check(code == 0) { "git ${args.joinToString(" ")} failed ($code): $output" }

    return output.trim()
  }

  private fun runner(vararg args: String): GradleRunner =
    GradleRunner.create().withProjectDir(projectDir).withArguments(*args, "--stacktrace").withPluginClasspath()

  /** Commits a tested `Calculator` on `main`, then a `feature` commit that adds an untested `multiply`. */
  private fun setUpBranchWithUntestedChange() {
    val srcDir = File(projectDir, "src/main/kotlin/com/example")
    val testDir = File(projectDir, "src/test/kotlin/com/example")

    writeSettingsFile()
    writeBuildFile()
    srcDir.mkdirs()
    testDir.mkdirs()
    File(srcDir, "Calculator.kt")
      .writeText(
        """
        package com.example
        class Calculator {
            fun add(a: Int, b: Int): Int = a + b
        }
        """
          .trimIndent()
      )
    File(testDir, "CalculatorTest.kt")
      .writeText(
        """
        package com.example
        import kotlin.test.Test
        import kotlin.test.assertEquals
        class CalculatorTest {
            @Test fun add() = assertEquals(5, Calculator().add(2, 3))
        }
        """
          .trimIndent()
      )

    git("init", "-b", "main")
    git("config", "user.email", "test@example.com")
    git("config", "user.name", "Test User")
    git("add", ".")
    git("commit", "-m", "Initial commit")

    git("checkout", "-b", "feature")
    File(srcDir, "Calculator.kt")
      .writeText(
        """
        package com.example
        class Calculator {
            fun add(a: Int, b: Int): Int = a + b
            fun multiply(a: Int, b: Int): Int = a * b
        }
        """
          .trimIndent()
      )
    git("add", "src/main/kotlin/com/example/Calculator.kt")
    git("commit", "-m", "Add untested multiply")

    runner("test", "koverGateReport").build()
  }

  private fun readScopedReport(): GapReport =
    Json.decodeFromString<GapReport>(File(projectDir, "build/reports/kover/scoped-gap-report.json").readText())

  /**
   * Runs the scoped report with `main` as the base, moves `main` onto `feature` so the merge-base becomes `HEAD`, and
   * runs it again, returning the second result.
   */
  private fun rerunAfterMergeBaseMoves(vararg extraArgs: String): BuildResult {
    runner("koverGateScopedReport", "-PkoverGateBase=main", *extraArgs).build()

    assertFalse(readScopedReport().passed, "Before the move, the untested multiply should be in scope")

    git("branch", "-f", "main", "feature")

    return runner("koverGateScopedReport", "-PkoverGateBase=main", *extraArgs).build()
  }

  private fun assertReportReflectsMovedMergeBase(result: BuildResult) {
    val report = readScopedReport()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateScopedReport")?.outcome, "Output:\n${result.output}")
    assertTrue(report.passed, "After the move, nothing should be in scope. Got: $report")
    assertTrue(report.files.isEmpty(), "After the move, no files should be in scope. Got: ${report.files}")
  }

  @Test
  fun `scoped report reruns when the merge-base moves`() {
    setUpBranchWithUntestedChange()

    val second = rerunAfterMergeBaseMoves()

    assertReportReflectsMovedMergeBase(second)
    assertEquals(git("rev-parse", "HEAD"), readScopedReport().scope?.mergeBase)
  }

  @Test
  fun `scoped report reruns when the merge-base moves under the configuration cache`() {
    setUpBranchWithUntestedChange()

    val second = rerunAfterMergeBaseMoves("--configuration-cache")

    assertReportReflectsMovedMergeBase(second)
  }

  @Test
  fun `scoped report records a named base`() {
    setUpBranchWithUntestedChange()

    runner("koverGateScopedReport", "-PkoverGateBase=main").build()

    val scope = readScopedReport().scope

    assertEquals("main", scope?.baseRef)
    assertEquals("refs/heads/main", scope?.resolvedBaseRef)
    assertEquals(git("merge-base", "main", "HEAD"), scope?.mergeBase)
  }

  @Test
  fun `scoped report records a remote-tracking base`() {
    setUpBranchWithUntestedChange()
    git("update-ref", "refs/remotes/origin/main", git("rev-parse", "main"))

    runner("koverGateScopedReport", "-PkoverGateBase=origin/main").build()

    val scope = readScopedReport().scope

    assertEquals("origin/main", scope?.baseRef)
    assertEquals("refs/remotes/origin/main", scope?.resolvedBaseRef)
    assertEquals(git("merge-base", "origin/main", "HEAD"), scope?.mergeBase)
  }

  @Test
  fun `scoped report records a SHA base with no resolved ref`() {
    setUpBranchWithUntestedChange()

    val sha = git("rev-parse", "main")

    runner("koverGateScopedReport", "-PkoverGateBase=$sha").build()

    val scope = readScopedReport().scope

    assertEquals(sha, scope?.baseRef)
    assertNull(scope?.resolvedBaseRef)
    assertEquals(sha, scope?.mergeBase)
  }
}
