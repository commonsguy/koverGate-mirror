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
import java.util.Properties
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * Covers sibling subprojects that load the plugin in different classloaders. `withPluginClasspath()` is deliberately
 * not used: each subproject puts the plugin on its own `buildscript` classpath, and `:b` applies an extra plugin so
 * that it gets a classloader of its own while `:a` and `:c` share one.
 */
@Suppress("FunctionNaming", "SpreadOperator")
class SiblingClassLoaderFunctionalTest {

  @TempDir lateinit var projectDir: File

  private val modules = listOf("a", "b", "c")

  private val reportTasks = modules.map { ":$it:koverGateReport" }.toTypedArray()

  private fun pluginClasspath(): String {
    val resource =
      requireNotNull(javaClass.classLoader.getResourceAsStream("plugin-under-test-metadata.properties")) {
        "plugin-under-test-metadata.properties is missing from the functionalTest classpath"
      }
    val properties = Properties().apply { resource.use { load(it) } }
    val classpath = requireNotNull(properties.getProperty("implementation-classpath"))

    return classpath.split(File.pathSeparator).joinToString(", ") { "\"${it.replace("\\", "/")}\"" }
  }

  private fun writeFixture(threshold: Int) {
    File(projectDir, "settings.gradle.kts")
      .writeText(
        """
        pluginManagement {
            repositories {
                gradlePluginPortal()
                mavenCentral()
            }
        }
        dependencyResolutionManagement { repositories { mavenCentral() } }
        rootProject.name = "sibling-classloader-test"
        include("a", "b", "c")
        """
          .trimIndent()
      )
    File(projectDir, "build.gradle.kts").writeText("")

    for (module in modules) {
      writeModule(module, threshold)
    }
  }

  private fun writeModule(module: String, threshold: Int) {
    val moduleDir = File(projectDir, module)
    val extraPlugin = if (module == "b") "kotlin(\"plugin.serialization\") version \"2.0.21\"" else ""
    val srcDir = File(moduleDir, "src/main/kotlin/x")
    val testDir = File(moduleDir, "src/test/kotlin/x")

    srcDir.mkdirs()
    testDir.mkdirs()
    File(srcDir, "Calc$module.kt")
      .writeText(
        """
        package x
        class Calc$module {
            fun covered(): Int = 1
            fun uncovered(): Int = 2
        }
        """
          .trimIndent()
      )
    File(testDir, "Calc${module}Test.kt")
      .writeText(
        """
        package x
        import kotlin.test.Test
        import kotlin.test.assertEquals
        class Calc${module}Test {
            @Test fun covered() = assertEquals(1, Calc$module().covered())
        }
        """
          .trimIndent()
      )
    File(moduleDir, "build.gradle.kts")
      .writeText(
        """
        buildscript { dependencies { classpath(files(${pluginClasspath()})) } }
        plugins {
            kotlin("jvm") version "2.0.21"
            $extraPlugin
            id("org.jetbrains.kotlinx.kover") version "$TEST_KOVER_VERSION"
        }
        apply(plugin = "com.commonsware.kovergate")
        configure<com.commonsware.kovergate.CoverageGateExtension> {
            minLineCoverage.set($threshold)
            minBranchCoverage.set($threshold)
            minInstructionCoverage.set($threshold)
            minMethodCoverage.set($threshold)
            minClassCoverage.set($threshold)
        }
        dependencies { testImplementation(kotlin("test")) }
        tasks.test { useJUnitPlatform() }
        """
          .trimIndent()
      )
  }

  private fun runner(vararg args: String): GradleRunner =
    GradleRunner.create().withProjectDir(projectDir).withArguments(*args, "--stacktrace", "--continue")

  private fun gapReport(module: String): File = File(projectDir, "$module/build/reports/kover/gap-report.json")

  private fun assertEachWarnedOnce(result: BuildResult) {
    for (module in modules) {
      assertEquals(
        1,
        Regex("KoverGate freshness: the Kover XML for :$module ").findAll(result.output).count(),
        "Expected exactly one reuse warning for :$module. Output:\n${result.output}",
      )
    }
  }

  @Test
  fun `sibling classloaders pass their gates without the configuration cache`() {
    writeFixture(threshold = 0)

    runner(*reportTasks).build()

    for (module in modules) {
      assertTrue(gapReport(module).exists(), "Missing gap report for :$module")
    }
  }

  @Test
  fun `sibling classloaders pass their gates with the configuration cache`() {
    writeFixture(threshold = 0)

    val first = runner(*reportTasks, "--configuration-cache").build()

    assertTrue(first.output.contains("Configuration cache entry stored"), "Output:\n${first.output}")

    runner("clean", "--configuration-cache").build()

    val second = runner(*reportTasks, "--configuration-cache").build()

    assertTrue(second.output.contains("Reusing configuration cache"), "Output:\n${second.output}")

    for (module in modules) {
      assertTrue(gapReport(module).exists(), "Missing gap report for :$module")
    }
  }

  @Test
  fun `each reuse warning is printed once without the configuration cache`() {
    writeFixture(threshold = 99)

    runner(*reportTasks).buildAndFail()

    val second = runner(*reportTasks).buildAndFail()

    assertEachWarnedOnce(second)
  }

  @Test
  fun `each reuse warning is printed once on a configuration cache hit`() {
    writeFixture(threshold = 99)

    runner(*reportTasks, "--configuration-cache").buildAndFail()

    val second = runner(*reportTasks, "--configuration-cache").buildAndFail()

    assertTrue(second.output.contains("Reusing configuration cache"), "Output:\n${second.output}")
    assertEachWarnedOnce(second)
  }
}
