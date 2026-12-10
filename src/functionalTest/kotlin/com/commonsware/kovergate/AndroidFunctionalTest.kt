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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/**
 * Covers `xmlReportTask` naming one of Kover's Android variant tasks, which Kover registers after koverGate's own
 * `afterEvaluate` has run, on both AGP 8.13.2 and AGP 9.5.0. Skipped when no Android SDK can be found.
 */
@Suppress("FunctionNaming", "MagicNumber", "TooManyFunctions")
class AndroidFunctionalTest {

  /**
   * An Android Gradle Plugin line to test against.
   *
   * @property agpVersion the `com.android.library` version the fixture applies
   * @property kotlinAndroidVersion the `org.jetbrains.kotlin.android` version, or `null` when the AGP version has
   *   built-in Kotlin and the fixture applies no Kotlin plugin
   * @property gradleVersion the Gradle version the fixture runs on, or `null` to use the build's own Gradle
   */
  enum class AndroidToolchain(val agpVersion: String, val kotlinAndroidVersion: String?, val gradleVersion: String?) {
    AGP_8("8.13.2", "2.2.21", "9.5.0"),
    AGP_9("9.5.0", null, null),
  }

  @TempDir lateinit var projectDir: File

  private fun findAndroidSdk(): File? {
    val home = System.getProperty("user.home")
    val candidates =
      listOfNotNull(
        System.getenv("ANDROID_HOME"),
        System.getenv("ANDROID_SDK_ROOT"),
        "$home/Library/Android/sdk",
        "$home/Android/Sdk",
      )

    return candidates.map { File(it) }.firstOrNull { it.isDirectory }
  }

  private fun writeAndroidProject(toolchain: AndroidToolchain, xmlReportTask: String) {
    val sdk = findAndroidSdk()

    assumeTrue(sdk != null, "No Android SDK found (ANDROID_HOME, ANDROID_SDK_ROOT, or the default location)")

    File(projectDir, "local.properties").writeText("sdk.dir=${sdk?.absolutePath}\n")
    writeAndroidBuildFiles(toolchain, xmlReportTask)
    writeAndroidSources()
  }

  private fun writeAndroidBuildFiles(toolchain: AndroidToolchain, xmlReportTask: String) {
    val kotlinPlugin =
      toolchain.kotlinAndroidVersion?.let { "id(\"org.jetbrains.kotlin.android\") version \"$it\"" }.orEmpty()

    File(projectDir, "settings.gradle.kts")
      .writeText(
        """
        pluginManagement {
            repositories {
                google()
                mavenCentral()
                gradlePluginPortal()
            }
        }
        dependencyResolutionManagement {
            repositories {
                google()
                mavenCentral()
            }
        }
        rootProject.name = "android-test"
        """
          .trimIndent()
      )
    File(projectDir, "build.gradle.kts")
      .writeText(
        """
        plugins {
            id("com.android.library") version "${toolchain.agpVersion}"
            $kotlinPlugin
            id("org.jetbrains.kotlinx.kover") version "$TEST_KOVER_VERSION"
            id("com.commonsware.kovergate")
        }
        android {
            namespace = "com.example.lib"
            compileSdk = 35
            defaultConfig { minSdk = 24 }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
        }
        dependencies { testImplementation("junit:junit:4.13.2") }
        koverGate {
            minLineCoverage.set(0)
            minBranchCoverage.set(0)
            minInstructionCoverage.set(0)
            minMethodCoverage.set(0)
            minClassCoverage.set(0)
            xmlReportTask.set("$xmlReportTask")
        }
        """
          .trimIndent()
      )
  }

  private fun writeAndroidSources() {
    val mainDir = File(projectDir, "src/main/kotlin/com/example/lib").apply { mkdirs() }
    val testDir = File(projectDir, "src/test/kotlin/com/example/lib").apply { mkdirs() }

    File(mainDir, "Calculator.kt")
      .writeText(
        """
        package com.example.lib
        class Calculator {
            fun add(a: Int, b: Int): Int = a + b
        }
        """
          .trimIndent()
      )
    File(testDir, "CalculatorTest.kt")
      .writeText(
        """
        package com.example.lib
        import org.junit.Assert.assertEquals
        import org.junit.Test
        class CalculatorTest {
            @Test fun add() = assertEquals(5, Calculator().add(2, 3))
        }
        """
          .trimIndent()
      )
  }

  private fun writeDebugSource(withUncovered: Boolean) {
    val debugDir = File(projectDir, "src/debug/kotlin/com/example/lib").apply { mkdirs() }
    val uncovered = if (withUncovered) "\n    fun uncovered(): String = \"uncovered\"" else ""

    File(debugDir, "DebugHelper.kt")
      .writeText("package com.example.lib\n\nclass DebugHelper {\n    fun label(): String = \"debug\"$uncovered\n}\n")
  }

  private fun git(vararg args: String) {
    val process = ProcessBuilder(listOf("git") + args).directory(projectDir).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().readText()
    val code = process.waitFor()

    check(code == 0) { "git ${args.joinToString(" ")} failed ($code): $output" }
  }

  private fun runner(toolchain: AndroidToolchain, vararg args: String): GradleRunner =
    GradleRunner.create().withProjectDir(projectDir).withArguments(*args, "--stacktrace").withPluginClasspath().apply {
      toolchain.gradleVersion?.let { withGradleVersion(it) }
    }

  @ParameterizedTest(name = "{displayName} [{0}]")
  @EnumSource(AndroidToolchain::class)
  fun `xmlReportTask naming a Kover Android variant task is resolved`(toolchain: AndroidToolchain) {
    writeAndroidProject(toolchain, "koverXmlReportDebug")

    val doctor = runner(toolchain, "koverGateDoctor").build()

    assertEquals(TaskOutcome.SUCCESS, doctor.task(":koverGateDoctor")?.outcome)
    assertTrue(doctor.output.contains("reportDebug.xml"), "Doctor output:\n${doctor.output}")
    assertTrue(doctor.output.contains("Report-contention guard: FULL"), "Doctor output:\n${doctor.output}")

    val result = runner(toolchain, "koverGateReport").build()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverXmlReportDebug")?.outcome)
    assertNull(result.task(":koverXmlReport"))
    assertNull(result.task(":testReleaseUnitTest"))

    val report = Json.decodeFromString<GapReport>(File(projectDir, "build/reports/kover/gap-report.json").readText())

    assertNotNull(report.source)
    assertTrue(report.source?.xmlPath.orEmpty().endsWith("reportDebug.xml"), "Source: ${report.source}")
  }

  @ParameterizedTest(name = "{displayName} [{0}]")
  @EnumSource(AndroidToolchain::class)
  fun `scoped report includes changed files from a build-type source directory`(toolchain: AndroidToolchain) {
    writeAndroidProject(toolchain, "koverXmlReportDebug")
    writeDebugSource(withUncovered = false)
    git("init", "-b", "main")
    git("config", "user.email", "test@example.com")
    git("config", "user.name", "Test User")
    git("add", ".")
    git("commit", "-m", "base")
    git("checkout", "-b", "feature")
    writeDebugSource(withUncovered = true)
    git("add", "src/debug/kotlin")
    git("commit", "-m", "add uncovered debug function")

    runner(toolchain, "koverGateReport").build()
    val result = runner(toolchain, "koverGateScopedReport", "-PkoverGateBase=main").build()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateScopedReport")?.outcome)
    val report =
      Json.decodeFromString<GapReport>(File(projectDir, "build/reports/kover/scoped-gap-report.json").readText())

    assertEquals(listOf("DebugHelper.kt"), report.files.map { it.name }, "Output:\n${result.output}")
  }

  @ParameterizedTest(name = "{displayName} [{0}]")
  @EnumSource(AndroidToolchain::class)
  fun `root library with an app subproject is gated as a hybrid`(toolchain: AndroidToolchain) {
    writeAndroidProject(toolchain, "koverXmlReportDebug")
    File(projectDir, "settings.gradle.kts").appendText("\ninclude(\":app\")\n")
    File(projectDir, "app").mkdirs()
    File(projectDir, "app/build.gradle.kts").writeText("")

    val result = runner(toolchain, "koverGateReport").build()

    assertEquals(TaskOutcome.SUCCESS, result.task(":koverGateReport")?.outcome)
    assertEquals(TaskOutcome.SUCCESS, result.task(":koverXmlReportDebug")?.outcome)
  }

  @ParameterizedTest(name = "{displayName} [{0}]")
  @EnumSource(AndroidToolchain::class)
  fun `misspelled Android variant task fails the gate listing the available tasks`(toolchain: AndroidToolchain) {
    writeAndroidProject(toolchain, "koverXmlReportDebg")

    val help = runner(toolchain, "help").build()

    assertEquals(TaskOutcome.SUCCESS, help.task(":help")?.outcome)

    val result = runner(toolchain, "koverGateReport").buildAndFail()

    assertTrue(
      result.output.contains("KoverGate: xmlReportTask 'koverXmlReportDebg' not found"),
      "Output:\n${result.output}",
    )
    assertTrue(result.output.contains("koverXmlReportDebug"), "Output:\n${result.output}")
  }
}
