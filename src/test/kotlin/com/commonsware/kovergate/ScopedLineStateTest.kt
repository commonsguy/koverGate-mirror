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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ScopedLineStateTest {

  private val fooPath = "src/main/kotlin/com/example/Foo.kt"

  @TempDir lateinit var gitRoot: File

  private fun sourceRoot() = File(gitRoot, "src/main/kotlin")

  private fun writeFile(path: String, content: String = "class Foo") {
    val file = File(gitRoot, path)

    file.parentFile.mkdirs()
    file.writeText(content)
  }

  private fun buildState(
    files: List<FileCoverage>,
    changedLinesByPath: Map<String, Set<Int>> = emptyMap(),
    untrackedPaths: Set<String> = emptySet(),
    ignoreSpaceChange: Boolean = false,
  ) =
    buildScopedLineState(
      files = files,
      gitDiff =
        GitDiffResult(
          gitRoot = gitRoot,
          changedLinesByPath = changedLinesByPath,
          untrackedPaths = untrackedPaths,
          mergeBase = "abc123",
          resolvedBaseRef = "refs/heads/main",
        ),
      ignoreSpaceChange = ignoreSpaceChange,
      sourceRoots = listOf(sourceRoot()),
    )

  private fun fooCoverage(
    instrumentedLines: List<Int>,
    uncoveredLines: List<Int> = emptyList(),
    partiallyCoveredLines: List<Int> = emptyList(),
    branchLines: List<BranchLine> = emptyList(),
  ) =
    FileCoverage(
      name = "Foo.kt",
      packageName = "com/example",
      uncoveredLines = uncoveredLines,
      branchLines = branchLines,
      partiallyCoveredLines = partiallyCoveredLines,
      instrumentedLines = instrumentedLines,
    )

  private fun uncovered(line: Int) = LineGapState(line, ScopedLineCoverage(ScopedInstructionCoverage.UNCOVERED, 0, 0))

  @Test
  fun `only changed lines of a tracked file are in scope`() {
    writeFile(fooPath)

    val state =
      buildState(
        files = listOf(fooCoverage(instrumentedLines = listOf(1, 2, 3), uncoveredLines = listOf(2, 3))),
        changedLinesByPath = mapOf(fooPath to setOf(1, 2)),
      )

    val file = state.files.single()

    assertEquals(fooPath, file.path)
    assertEquals("Foo.kt", file.name)
    assertEquals("com/example", file.packageName)
    assertEquals(listOf(1, 2), file.instrumentedLines)
    assertEquals(listOf(uncovered(2)), file.gaps)
  }

  @Test
  fun `every line of an untracked file is in scope`() {
    writeFile(fooPath)

    val state =
      buildState(
        files = listOf(fooCoverage(instrumentedLines = listOf(1, 2, 3), uncoveredLines = listOf(2, 3))),
        untrackedPaths = setOf(fooPath),
      )

    val file = state.files.single()

    assertEquals(listOf(1, 2, 3), file.instrumentedLines)
    assertEquals(listOf(uncovered(2), uncovered(3)), file.gaps)
  }

  @Test
  fun `a file with no in-scope instrumented line is left out`() {
    writeFile(fooPath)

    val state =
      buildState(
        files = listOf(fooCoverage(instrumentedLines = listOf(1), uncoveredLines = listOf(1))),
        changedLinesByPath = mapOf(fooPath to setOf(2)),
      )

    assertTrue(state.files.isEmpty())
  }

  @Test
  fun `a line in several gap lists is merged into one gap`() {
    writeFile(fooPath)

    val state =
      buildState(
        files =
          listOf(
            fooCoverage(
              instrumentedLines = listOf(1, 2, 3),
              uncoveredLines = listOf(1),
              partiallyCoveredLines = listOf(2),
              branchLines =
                listOf(
                  BranchLine(1, 2, 2),
                  BranchLine(2, 1, 2),
                  BranchLine(3, 1, 4, fullyInstructionCovered = true),
                ),
            )
          ),
        untrackedPaths = setOf(fooPath),
      )

    assertEquals(
      listOf(
        LineGapState(1, ScopedLineCoverage(ScopedInstructionCoverage.UNCOVERED, 2, 2)),
        LineGapState(2, ScopedLineCoverage(ScopedInstructionCoverage.PARTIALLY_COVERED, 1, 2)),
        LineGapState(3, ScopedLineCoverage(ScopedInstructionCoverage.COVERED, 1, 4)),
      ),
      state.files.single().gaps,
    )
  }

  @Test
  fun `files with no Kover data still get a hash of their bytes`() {
    writeFile(fooPath, "abc")
    writeFile("src/main/kotlin/com/example/Bar.kt", "abc")

    val state =
      buildState(
        files = emptyList(),
        changedLinesByPath = mapOf(fooPath to setOf(1)),
        untrackedPaths = setOf("src/main/kotlin/com/example/Bar.kt"),
      )

    val sha256OfAbc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    assertEquals(
      mapOf(fooPath to sha256OfAbc, "src/main/kotlin/com/example/Bar.kt" to sha256OfAbc),
      state.sourceHashes,
    )
    assertTrue(state.files.isEmpty())
  }

  @Test
  fun `a path that does not exist, or is outside the source roots, is skipped`() {
    writeFile("other/src/main/kotlin/Other.kt")

    val state =
      buildState(
        files = emptyList(),
        changedLinesByPath = mapOf(fooPath to setOf(1), "other/src/main/kotlin/Other.kt" to setOf(1)),
      )

    assertTrue(state.sourceHashes.isEmpty())
  }

  @Test
  fun `the scope settings are recorded`() {
    val state = buildState(files = emptyList(), ignoreSpaceChange = true)

    assertEquals("abc123", state.mergeBase)
    assertTrue(state.ignoreSpaceChange)
  }
}
