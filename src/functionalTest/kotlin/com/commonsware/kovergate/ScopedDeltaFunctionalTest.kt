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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@Suppress("FunctionNaming", "TooManyFunctions")
class ScopedDeltaFunctionalTest {

  @TempDir lateinit var projectDir: File

  private val calculatorFile
    get() = File(projectDir, "src/main/kotlin/com/example/Calculator.kt")

  private val testFile
    get() = File(projectDir, "src/test/kotlin/com/example/CalculatorTest.kt")

  private val stateFile
    get() = File(projectDir, "build/reports/kover/scoped-line-state.json")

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

  private fun writeBuildFile(excludesBlock: String = "") {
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
            $excludesBlock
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

  private fun scopedRun(vararg extraArgs: String): BuildResult =
    runner("test", "koverGateScopedReport", "-PkoverGateBase=main", *extraArgs).build()

  private fun writeCalculator(extraLine: String = "") {
    calculatorFile.writeText(
      """
      package com.example
      class Calculator {
          fun add(a: Int, b: Int): Int = a + b
          fun multiply(a: Int, b: Int): Int = a * b
          fun subtract(a: Int, b: Int): Int = a - b
      }
      $extraLine
      """
        .trimIndent()
    )
  }

  private fun writeCalculatorTest(assertions: List<String>) {
    testFile.writeText(
      """
      package com.example
      import kotlin.test.Test
      import kotlin.test.assertEquals
      class CalculatorTest {
          @Test fun calculator() {
              ${assertions.joinToString("\n        ")}
          }
      }
      """
        .trimIndent()
    )
  }

  /**
   * Commits a `main` whose `Calculator` has only `add`, then a `feature` commit that adds `multiply` (line 4) and
   * `subtract` (line 5), the two lines in scope. The tests call [testedCalls].
   */
  private fun setUpBranch(testedCalls: List<String> = listOf(ADD_ASSERTION), excludesBlock: String = "") {
    File(projectDir, "src/main/kotlin/com/example").mkdirs()
    File(projectDir, "src/test/kotlin/com/example").mkdirs()
    writeSettingsFile()
    writeBuildFile(excludesBlock)
    calculatorFile.writeText(
      """
      package com.example
      class Calculator {
          fun add(a: Int, b: Int): Int = a + b
      }
      """
        .trimIndent()
    )
    writeCalculatorTest(testedCalls)

    git("init", "-b", "main")
    git("config", "user.email", "test@example.com")
    git("config", "user.name", "Test User")
    git("add", ".")
    git("commit", "-m", "Initial commit")

    git("checkout", "-b", "feature")
    writeCalculator()
    git("add", "src/main/kotlin/com/example/Calculator.kt")
    git("commit", "-m", "Add multiply and subtract")
  }

  private fun readDelta(): ScopedGapDeltaReport =
    Json.decodeFromString<ScopedGapDeltaReport>(
      File(projectDir, "build/reports/kover/scoped-gap-delta.json").readText()
    )

  private fun ScopedGapDeltaReport.calculator(): ScopedFileDelta = files.single {
    it.name == "Calculator.kt" && it.packageName == "com/example"
  }

  @Test
  fun `first run has no baseline and writes the state file`() {
    setUpBranch()

    val result = scopedRun()
    val delta = readDelta()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateScopedReport")?.outcome, "Output:\n${result.output}")
    assertEquals(ScopedBaselineStatus.ABSENT, delta.baseline)
    assertTrue(delta.files.isEmpty(), "Nothing is compared on a first run. Got: ${delta.files}")
    assertTrue(stateFile.isFile, "The state file should be written for the next run")
    assertTrue(result.output.contains("no previous run to compare"), "Output:\n${result.output}")
  }

  @Test
  fun `a test added between runs moves its line to newlyCovered`() {
    setUpBranch()
    scopedRun()

    writeCalculatorTest(listOf(ADD_ASSERTION, MULTIPLY_ASSERTION))

    val result = scopedRun()
    val delta = readDelta()
    val calculator = delta.calculator()

    assertEquals(ScopedBaselineStatus.PRESENT, delta.baseline, "Output:\n${result.output}")
    assertEquals(listOf(MULTIPLY_LINE), calculator.newlyCovered)
    assertEquals(listOf(SUBTRACT_LINE), calculator.stillReported)
    assertTrue(calculator.regressed.isEmpty())
    assertFalse(calculator.sourceChanged)
  }

  @Test
  fun `a test removed between runs moves its line to regressed`() {
    setUpBranch(testedCalls = listOf(ADD_ASSERTION, MULTIPLY_ASSERTION))
    scopedRun()

    writeCalculatorTest(listOf(ADD_ASSERTION))

    val result = scopedRun()
    val calculator = readDelta().calculator()

    assertEquals(listOf(MULTIPLY_LINE), calculator.regressed, "Output:\n${result.output}")
    assertEquals(listOf(SUBTRACT_LINE), calculator.stillReported)
    assertTrue(calculator.newlyReported.isEmpty())
  }

  @Test
  fun `a class excluded and then included is newlyReported rather than regressed`() {
    setUpBranch(excludesBlock = """excludes { classes("com.example.Calculator") }""")

    val first = scopedRun()

    assertEquals(ScopedBaselineStatus.ABSENT, readDelta().baseline, "Output:\n${first.output}")

    writeBuildFile()

    val second = scopedRun()
    val delta = readDelta()
    val calculator = delta.calculator()

    assertEquals(ScopedBaselineStatus.PRESENT, delta.baseline, "Output:\n${second.output}")
    assertEquals(listOf(MULTIPLY_LINE, SUBTRACT_LINE), calculator.newlyReported)
    assertTrue(calculator.regressed.isEmpty())
    assertFalse(calculator.sourceChanged)
  }

  @Test
  fun `a production edit between runs flags the file and the next unchanged run compares again`() {
    setUpBranch()
    scopedRun()

    writeCalculator(extraLine = "// edited")

    val second = scopedRun()
    val edited = readDelta().calculator()

    assertTrue(edited.sourceChanged, "Output:\n${second.output}")
    assertTrue(edited.newlyCovered.isEmpty() && edited.stillReported.isEmpty() && edited.regressed.isEmpty())

    scopedRun()

    val third = readDelta()

    assertEquals(ScopedBaselineStatus.PRESENT, third.baseline)
    assertEquals(listOf(MULTIPLY_LINE, SUBTRACT_LINE), third.calculator().stillReported)
    assertFalse(third.calculator().sourceChanged)
  }

  @Test
  fun `a different merge-base reports scopeChanged`() {
    setUpBranch()
    scopedRun()

    val result = runner("test", "koverGateScopedReport", "-PkoverGateBase=${git("rev-parse", "HEAD")}").build()
    val delta = readDelta()

    assertEquals(ScopedBaselineStatus.SCOPE_CHANGED, delta.baseline, "Output:\n${result.output}")
    assertTrue(delta.files.isEmpty())
    assertTrue(result.output.contains("scope changed since the previous run"), "Output:\n${result.output}")
  }

  @Test
  fun `a malformed state file is treated as absent`() {
    setUpBranch()
    scopedRun()
    stateFile.writeText("{ not json")

    val result = scopedRun()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateScopedReport")?.outcome, "Output:\n${result.output}")
    assertEquals(ScopedBaselineStatus.ABSENT, readDelta().baseline)
  }

  @Test
  fun `two runs under the configuration cache compare against each other`() {
    setUpBranch()

    val first = scopedRun("--configuration-cache")
    val second = scopedRun("--configuration-cache")

    assertEquals(TaskOutcome.SUCCESS, first.task(":koverGateScopedReport")?.outcome, "Output:\n${first.output}")
    assertEquals(TaskOutcome.SUCCESS, second.task(":koverGateScopedReport")?.outcome, "Output:\n${second.output}")
    assertEquals(ScopedBaselineStatus.PRESENT, readDelta().baseline)
  }

  private companion object {
    const val MULTIPLY_LINE = 4
    const val SUBTRACT_LINE = 5
    const val ADD_ASSERTION = "assertEquals(5, Calculator().add(2, 3))"
    const val MULTIPLY_ASSERTION = "assertEquals(6, Calculator().multiply(2, 3))"
  }
}
