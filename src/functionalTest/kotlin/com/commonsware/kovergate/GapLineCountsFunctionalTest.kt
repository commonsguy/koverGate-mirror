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
class GapLineCountsFunctionalTest {

  @TempDir lateinit var projectDir: File

  private val peerFile
    get() = File(projectDir, "build/reports/kover/gap-line-counts.json")

  private fun writeProject(gateBlock: String = "") {
    File(projectDir, "src/main/kotlin/com/example").mkdirs()
    File(projectDir, "src/test/kotlin/com/example").mkdirs()
    writeBuildScripts(gateBlock)
    writeSources()
  }

  private fun writeBuildScripts(gateBlock: String) {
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
            $gateBlock
        }
        """
          .trimIndent()
      )
  }

  private fun writeSources() {
    File(projectDir, "src/main/kotlin/com/example/Calculator.kt")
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
    File(projectDir, "src/main/kotlin/com/example/Fixture.kt")
      .writeText(
        """
        package com.example
        class Fixture {
            fun unused(): Int = 1
        }
        """
          .trimIndent()
      )
    File(projectDir, "src/test/kotlin/com/example/CalculatorTest.kt")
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
  }

  private fun run(vararg extraArgs: String): BuildResult =
    GradleRunner.create()
      .withProjectDir(projectDir)
      .withArguments("test", "koverGateReport", *extraArgs, "--stacktrace")
      .withPluginClasspath()
      .build()

  private fun readPeer(): GapLineCountsReport = Json.decodeFromString(peerFile.readText())

  @Test
  fun `no peer file by default`() {
    writeProject()

    run()

    assertFalse(peerFile.exists())
  }

  @Test
  fun `the DSL flag writes the peer file with the gap lines`() {
    writeProject("lineCountsReport.set(true)")

    val result = run()
    val calculator = readPeer().files.single { it.name == "Calculator.kt" }

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateGenerateReport")?.outcome, "Output:\n${result.output}")
    assertTrue(calculator.lines.any { it.line == MULTIPLY_LINE && it.mi > 0 && it.ci == 0 }, "Got: ${calculator.lines}")
    assertFalse(
      Json.parseToJsonElement(File(projectDir, "build/reports/kover/gap-report.json").readText())
        .toString()
        .contains("\"lines\"")
    )
  }

  @Test
  fun `the Gradle property writes the peer file`() {
    writeProject()

    run("-PkoverGateLineCountsReport=true")

    assertTrue(peerFile.isFile)
  }

  @Test
  fun `a build-script false beats the Gradle property`() {
    writeProject("lineCountsReport.set(false)")

    run("-PkoverGateLineCountsReport=true")

    assertFalse(peerFile.exists())
  }

  @Test
  fun `turning the flag off deletes an existing file`() {
    writeProject()
    run("-PkoverGateLineCountsReport=true")

    assertTrue(peerFile.isFile)

    run()

    assertFalse(peerFile.exists())
  }

  @Test
  fun `excludes are honored`() {
    writeProject("lineCountsReport.set(true)\n excludes { classes(\"com.example.Fixture\") }")

    run()

    val names = readPeer().files.map { it.name }

    assertFalse("Fixture.kt" in names, "Fixture.kt should be excluded. Got: $names")
    assertTrue("Calculator.kt" in names)
  }

  @Test
  fun `two runs under the configuration cache both write the file`() {
    writeProject("lineCountsReport.set(true)")

    run("--configuration-cache")
    peerFile.delete()

    val second = run("--configuration-cache")

    assertTrue(second.output.contains("Reusing configuration cache"), "Output:\n${second.output}")
    assertTrue(peerFile.isFile)
  }

  private companion object {
    const val MULTIPLY_LINE = 4
  }
}
