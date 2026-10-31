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

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@Suppress("FunctionNaming")
class ScopeFilterTest {

  private fun report(vararg files: FileGap) =
    GapReport(module = ":app", passed = false, metrics = emptyMap(), files = files.toList())

  @Test
  fun `keeps only uncovered lines that were changed`() {
    val gap =
      FileGap("Calculator.kt", "com/example", uncoveredLines = listOf(5, 6, 20), missedBranchLines = emptyList())
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = mapOf("src/main/kotlin/com/example/Calculator.kt" to setOf(5, 6, 7)),
        resolvePath = { "src/main/kotlin/com/example/Calculator.kt" },
      )

    val result = filter.apply(report(gap))

    assertEquals(1, result.files.size)
    assertEquals(listOf(5, 6), result.files[0].uncoveredLines)
  }

  @Test
  fun `filters missed branch lines by changed lines`() {
    val gap =
      FileGap(
        "Foo.kt",
        "com/example",
        uncoveredLines = emptyList(),
        missedBranchLines = listOf(BranchGap(10, 1, 2), BranchGap(11, 1, 2)),
      )
    val filter =
      BranchDiffScopeFilter(changedLinesByPath = mapOf("p/Foo.kt" to setOf(11)), resolvePath = { "p/Foo.kt" })

    val result = filter.apply(report(gap))

    assertEquals(listOf(BranchGap(11, 1, 2)), result.files[0].missedBranchLines)
  }

  @Test
  fun `drops files with no changed gap lines`() {
    val gap = FileGap("Bar.kt", "com/example", uncoveredLines = listOf(100), missedBranchLines = emptyList())
    val filter =
      BranchDiffScopeFilter(changedLinesByPath = mapOf("p/Bar.kt" to setOf(1, 2)), resolvePath = { "p/Bar.kt" })

    val result = filter.apply(report(gap))

    assertTrue(result.files.isEmpty())
  }

  @Test
  fun `drops files that cannot be resolved to a path`() {
    val gap = FileGap("Ghost.kt", "com/example", uncoveredLines = listOf(1), missedBranchLines = emptyList())
    val filter = BranchDiffScopeFilter(changedLinesByPath = mapOf("p/Ghost.kt" to setOf(1)), resolvePath = { null })

    val result = filter.apply(report(gap))

    assertTrue(result.files.isEmpty())
  }

  @Test
  fun `retains all gap lines for an untracked file regardless of changed lines`() {
    val gap =
      FileGap(
        "New.kt",
        "com/example",
        uncoveredLines = listOf(5, 6, 20),
        missedBranchLines = listOf(BranchGap(30, 1, 2)),
      )
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = emptyMap(),
        untrackedPaths = setOf("src/main/kotlin/com/example/New.kt"),
        resolvePath = { "src/main/kotlin/com/example/New.kt" },
      )

    val result = filter.apply(report(gap))

    assertEquals(1, result.files.size)
    assertEquals(listOf(5, 6, 20), result.files[0].uncoveredLines)
    assertEquals(listOf(BranchGap(30, 1, 2)), result.files[0].missedBranchLines)
  }

  @Test
  fun `still intersects changed lines for a tracked file`() {
    val gap =
      FileGap("Calculator.kt", "com/example", uncoveredLines = listOf(5, 6, 20), missedBranchLines = emptyList())
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = mapOf("src/main/kotlin/com/example/Calculator.kt" to setOf(5, 6, 7)),
        untrackedPaths = setOf("src/main/kotlin/com/example/Other.kt"),
        resolvePath = { "src/main/kotlin/com/example/Calculator.kt" },
      )

    val result = filter.apply(report(gap))

    assertEquals(1, result.files.size)
    assertEquals(listOf(5, 6), result.files[0].uncoveredLines)
  }

  @Test
  fun `drops an untracked file with no gaps`() {
    val gap = FileGap("Empty.kt", "com/example", uncoveredLines = emptyList(), missedBranchLines = emptyList())
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = emptyMap(),
        untrackedPaths = setOf("p/Empty.kt"),
        resolvePath = { "p/Empty.kt" },
      )

    val result = filter.apply(report(gap))

    assertTrue(result.files.isEmpty())
  }

  @Test
  fun `drops an untracked file whose path cannot be resolved`() {
    val gap = FileGap("Ghost.kt", "com/example", uncoveredLines = listOf(1), missedBranchLines = emptyList())
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = emptyMap(),
        untrackedPaths = setOf("p/Ghost.kt"),
        resolvePath = { null },
      )

    val result = filter.apply(report(gap))

    assertTrue(result.files.isEmpty())
  }

  @Test
  fun `passed is true when no in-scope gaps remain`() {
    val gap = FileGap("Bar.kt", "com/example", uncoveredLines = listOf(100), missedBranchLines = emptyList())
    val filter = BranchDiffScopeFilter(changedLinesByPath = emptyMap(), resolvePath = { "p/Bar.kt" })

    val result = filter.apply(report(gap))

    assertTrue(result.passed)
    assertTrue(result.metrics.isEmpty())
  }

  @Test
  fun `passed is false when in-scope gaps remain and metrics are dropped`() {
    val gap = FileGap("Bar.kt", "com/example", uncoveredLines = listOf(5), missedBranchLines = emptyList())
    val filter = BranchDiffScopeFilter(changedLinesByPath = mapOf("p/Bar.kt" to setOf(5)), resolvePath = { "p/Bar.kt" })

    val result = filter.apply(report(gap))

    assertFalse(result.passed)
    assertTrue(result.metrics.isEmpty())
    assertEquals(":app", result.module)
  }

  @Test
  fun `scoped output omits missed instruction counts when no line counts are available`() {
    val gap =
      FileGap(
        "Calculator.kt",
        "com/example",
        uncoveredLines = listOf(5, 6),
        missedBranchLines = emptyList(),
        missedInstructionsCold = 43,
        missedInstructionsResidual = 7,
      )
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = mapOf("src/main/kotlin/com/example/Calculator.kt" to setOf(5, 6)),
        resolvePath = { "src/main/kotlin/com/example/Calculator.kt" },
      )

    val result = filter.apply(report(gap))
    val encoded = Json.encodeToString(GapReport.serializer(), result)

    assertFalse(encoded.contains("missedInstructionsCold"))
    assertFalse(encoded.contains("missedInstructionsResidual"))
  }

  @Test
  fun `filters partially covered lines by changed lines`() {
    val gap =
      FileGap(
        "Calculator.kt",
        "com/example",
        uncoveredLines = listOf(5),
        missedBranchLines = emptyList(),
        partiallyCoveredLines = listOf(10, 20),
      )
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = mapOf("p/Calculator.kt" to setOf(5, 10)),
        resolvePath = { "p/Calculator.kt" },
      )

    val result = filter.apply(report(gap))

    assertEquals(listOf(10), result.files[0].partiallyCoveredLines)
  }

  @Test
  fun `retains a file whose only in-scope gap is a partially covered line`() {
    val gap =
      FileGap(
        "Calculator.kt",
        "com/example",
        uncoveredLines = emptyList(),
        missedBranchLines = emptyList(),
        partiallyCoveredLines = listOf(10),
      )
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = mapOf("p/Calculator.kt" to setOf(10)),
        resolvePath = { "p/Calculator.kt" },
      )

    val result = filter.apply(report(gap))

    assertEquals(1, result.files.size)
    assertEquals(listOf(10), result.files[0].partiallyCoveredLines)
    assertFalse(result.passed)
  }

  @Test
  fun `drops a file whose only partially covered line is out of scope`() {
    val gap =
      FileGap(
        "Calculator.kt",
        "com/example",
        uncoveredLines = emptyList(),
        missedBranchLines = emptyList(),
        partiallyCoveredLines = listOf(20),
      )
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = mapOf("p/Calculator.kt" to setOf(10)),
        resolvePath = { "p/Calculator.kt" },
      )

    val result = filter.apply(report(gap))

    assertTrue(result.files.isEmpty())
    assertTrue(result.passed)
  }

  @Test
  fun `retains all partially covered lines for an untracked file regardless of changed lines`() {
    val gap =
      FileGap(
        "New.kt",
        "com/example",
        uncoveredLines = listOf(5),
        missedBranchLines = listOf(BranchGap(30, 1, 2)),
        partiallyCoveredLines = listOf(15, 16),
      )
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = emptyMap(),
        untrackedPaths = setOf("src/main/kotlin/com/example/New.kt"),
        resolvePath = { "src/main/kotlin/com/example/New.kt" },
      )

    val result = filter.apply(report(gap))

    assertEquals(1, result.files.size)
    assertEquals(listOf(15, 16), result.files[0].partiallyCoveredLines)
  }

  @Test
  fun `scoped output omits gapKind and dominantGapKind when no line counts are available`() {
    val gap =
      FileGap(
        "Calculator.kt",
        "com/example",
        uncoveredLines = listOf(5, 6),
        missedBranchLines = emptyList(),
        gapKind = GapKind.MIXED,
        dominantGapKind = GapKind.COLD,
      )
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = mapOf("src/main/kotlin/com/example/Calculator.kt" to setOf(5, 6)),
        resolvePath = { "src/main/kotlin/com/example/Calculator.kt" },
      )

    val result = filter.apply(report(gap))
    val encoded = Json.encodeToString(GapReport.serializer(), result)

    assertFalse(encoded.contains("gapKind"))
    assertFalse(encoded.contains("dominantGapKind"))
  }

  private val calculatorPath = "src/main/kotlin/com/example/Calculator.kt"

  private fun counts(line: Int, mi: Int, ci: Int = 0, mb: Int = 0, cb: Int = 0) = LineCounts(line, mi, ci, mb, cb)

  private fun scopedFilter(
    changed: Set<Int>,
    lines: List<LineCounts>?,
    untracked: Boolean = false,
    path: (FileGap) -> String = { calculatorPath },
  ) =
    BranchDiffScopeFilter(
      changedLinesByPath = mapOf(calculatorPath to changed),
      untrackedPaths = if (untracked) setOf(calculatorPath) else emptySet(),
      resolvePath = path,
      lineCountsOf = { lines },
    )

  private val mixedGap =
    FileGap(
      "Calculator.kt",
      "com/example",
      uncoveredLines = listOf(5, 6, 50),
      missedBranchLines = listOf(BranchGap(30, 1, 2)),
      partiallyCoveredLines = listOf(20, 60),
    )

  private val mixedLines =
    listOf(
      counts(5, mi = 4),
      counts(6, mi = 3),
      counts(20, mi = 2, ci = 6),
      counts(30, mi = 0, ci = 8, mb = 1, cb = 1),
      counts(50, mi = 10),
      counts(60, mi = 7, ci = 1),
    )

  @Test
  fun `sums missed instructions over in-scope lines only`() {
    val result = scopedFilter(setOf(5, 6, 20), mixedLines).apply(report(mixedGap))
    val file = result.files.single()

    assertEquals(7, file.missedInstructionsCold)
    assertEquals(2, file.missedInstructionsResidual)
  }

  @Test
  fun `lines are filtered to the scope`() {
    val result = scopedFilter(setOf(5, 30), mixedLines).apply(report(mixedGap))

    assertEquals(listOf(counts(5, mi = 4), counts(30, mi = 0, ci = 8, mb = 1, cb = 1)), result.files.single().lines)
  }

  @Test
  fun `gapKind and dominantGapKind reflect the in-scope subset`() {
    val result = scopedFilter(setOf(5, 6), mixedLines).apply(report(mixedGap))
    val file = result.files.single()

    assertEquals(GapKind.COLD, file.gapKind)
    assertEquals(GapKind.COLD, file.dominantGapKind)
  }

  @Test
  fun `a branch-arms-only subset has zero counts and branchArmsOnly`() {
    val result = scopedFilter(setOf(30), mixedLines).apply(report(mixedGap))
    val file = result.files.single()

    assertEquals(0, file.missedInstructionsCold)
    assertEquals(0, file.missedInstructionsResidual)
    assertEquals(GapKind.BRANCH_ARMS_ONLY, file.gapKind)
    assertEquals(null, file.dominantGapKind)
  }

  @Test
  fun `every line of an untracked file is in scope for the counts`() {
    val result = scopedFilter(emptySet(), mixedLines, untracked = true).apply(report(mixedGap))
    val file = result.files.single()

    assertEquals(17, file.missedInstructionsCold)
    assertEquals(9, file.missedInstructionsResidual)
    assertEquals(mixedLines, file.lines)
    assertEquals(GapKind.MIXED, file.gapKind)
  }

  @Test
  fun `files are ordered by in-scope leverage rather than whole-file order`() {
    val small = FileGap("Small.kt", "com/example", listOf(1, 2), emptyList())
    val big = FileGap("Big.kt", "com/example", listOf(1, 2), emptyList())
    val lookup = { gap: FileGap ->
      if (gap.name == "Small.kt") listOf(counts(1, mi = 20), counts(2, mi = 20))
      else listOf(counts(1, mi = 1), counts(2, mi = 1))
    }
    val filter =
      BranchDiffScopeFilter(
        changedLinesByPath = mapOf("a/Small.kt" to setOf(1, 2), "a/Big.kt" to setOf(1)),
        resolvePath = { "a/${it.name}" },
        lineCountsOf = lookup,
      )

    val result = filter.apply(report(big, small))

    assertEquals(listOf("Small.kt", "Big.kt"), result.files.map { it.name })
  }

  @Test
  fun `zero counts are written explicitly`() {
    val result = scopedFilter(setOf(30), mixedLines).apply(report(mixedGap))
    val encoded = Json.encodeToString(GapReport.serializer(), result)

    assertTrue(encoded.contains("\"missedInstructionsCold\":0"))
    assertTrue(encoded.contains("\"missedInstructionsResidual\":0"))
    assertTrue(encoded.contains("\"mi\":0"))
    assertTrue(encoded.contains("\"ci\":8"))
  }
}
