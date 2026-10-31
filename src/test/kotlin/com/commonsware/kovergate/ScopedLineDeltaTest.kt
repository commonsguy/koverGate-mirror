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

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScopedLineDeltaTest {

  private val prettyJson = Json { prettyPrint = true }
  private val path = "src/main/kotlin/com/example/Foo.kt"
  private val uncovered = ScopedLineCoverage(ScopedInstructionCoverage.UNCOVERED, 0, 0)
  private val partial = ScopedLineCoverage(ScopedInstructionCoverage.PARTIALLY_COVERED, 0, 0)

  private fun fileState(
    instrumentedLines: List<Int>,
    gaps: List<LineGapState> = emptyList(),
    path: String = this.path,
    name: String = "Foo.kt",
    packageName: String = "com/example",
  ) =
    ScopedFileState(
      path = path,
      name = name,
      packageName = packageName,
      instrumentedLines = instrumentedLines,
      gaps = gaps,
    )

  private fun state(
    vararg files: ScopedFileState,
    mergeBase: String = "abc123",
    ignoreSpaceChange: Boolean = false,
    sourceHashes: Map<String, String> = files.associate { it.path to "hash-of-${it.path}" },
  ) =
    ScopedLineState(
      mergeBase = mergeBase,
      ignoreSpaceChange = ignoreSpaceChange,
      sourceHashes = sourceHashes,
      files = files.toList(),
    )

  private fun singleFileDelta(baseline: ScopedFileState, current: ScopedFileState): ScopedFileDelta =
    computeScopedLineDelta(":lib", state(baseline), state(current)).files.single()

  @Test
  fun `a gap that became covered is newlyCovered`() {
    val delta =
      singleFileDelta(
        baseline = fileState(listOf(10), listOf(LineGapState(10, uncovered))),
        current = fileState(listOf(10)),
      )

    assertEquals(listOf(10), delta.newlyCovered)
    assertTrue(delta.stillReported.isEmpty())
  }

  @Test
  fun `a gap in the same state on both sides is stillReported`() {
    val gap = LineGapState(10, uncovered)

    val delta = singleFileDelta(fileState(listOf(10), listOf(gap)), fileState(listOf(10), listOf(gap)))

    assertEquals(listOf(10), delta.stillReported)
    assertTrue(delta.changed.isEmpty())
  }

  @Test
  fun `a gap whose instruction coverage moved is changed`() {
    val delta =
      singleFileDelta(
        baseline = fileState(listOf(10), listOf(LineGapState(10, uncovered))),
        current = fileState(listOf(10), listOf(LineGapState(10, partial))),
      )

    assertEquals(listOf(ScopedLineChange(10, uncovered, partial)), delta.changed)
    assertTrue(delta.stillReported.isEmpty())
  }

  @Test
  fun `a gap whose branch counts moved is changed`() {
    val before = ScopedLineCoverage(ScopedInstructionCoverage.COVERED, 2, 4)
    val after = ScopedLineCoverage(ScopedInstructionCoverage.COVERED, 1, 4)

    val delta =
      singleFileDelta(
        baseline = fileState(listOf(10), listOf(LineGapState(10, before))),
        current = fileState(listOf(10), listOf(LineGapState(10, after))),
      )

    assertEquals(listOf(ScopedLineChange(10, before, after)), delta.changed)
    assertTrue(delta.stillReported.isEmpty())
  }

  @Test
  fun `a covered line that became a gap is regressed`() {
    val delta =
      singleFileDelta(
        baseline = fileState(listOf(10)),
        current = fileState(listOf(10), listOf(LineGapState(10, uncovered))),
      )

    assertEquals(listOf(10), delta.regressed)
    assertTrue(delta.newlyReported.isEmpty())
  }

  @Test
  fun `a gap on a line that was not instrumented is newlyReported`() {
    val delta =
      singleFileDelta(
        baseline = fileState(listOf(9)),
        current = fileState(listOf(9, 10), listOf(LineGapState(10, uncovered))),
      )

    assertEquals(listOf(10), delta.newlyReported)
    assertTrue(delta.regressed.isEmpty())
  }

  @Test
  fun `a gap on a line that is no longer instrumented is noLongerReported`() {
    val delta =
      singleFileDelta(
        baseline = fileState(listOf(9, 10), listOf(LineGapState(10, uncovered))),
        current = fileState(listOf(9)),
      )

    assertEquals(listOf(10), delta.noLongerReported)
    assertTrue(delta.newlyCovered.isEmpty())
  }

  @Test
  fun `lines that are not a gap on either side are omitted`() {
    val report =
      computeScopedLineDelta(
        ":lib",
        state(fileState(listOf(9, 10))),
        state(fileState(listOf(10, 11))),
      )

    assertEquals(ScopedBaselineStatus.PRESENT, report.baseline)
    assertTrue(report.files.isEmpty())
  }

  @Test
  fun `line lists are sorted ascending`() {
    val delta =
      singleFileDelta(
        baseline = fileState(listOf(1, 2, 3), listOf(LineGapState(3, uncovered), LineGapState(1, uncovered))),
        current = fileState(listOf(1, 2, 3)),
      )

    assertEquals(listOf(1, 3), delta.newlyCovered)
  }

  @Test
  fun `no baseline state is reported as absent, with no files`() {
    val current = state(fileState(listOf(10), listOf(LineGapState(10, uncovered))))

    val report = computeScopedLineDelta(":lib", baseline = null, current = current)

    assertEquals(":lib", report.module)
    assertEquals(ScopedBaselineStatus.ABSENT, report.baseline)
    assertTrue(report.files.isEmpty())
  }

  @Test
  fun `a different merge-base is reported as scopeChanged, with no files`() {
    val baseline = state(fileState(listOf(10)), mergeBase = "old")
    val current = state(fileState(listOf(10), listOf(LineGapState(10, uncovered))), mergeBase = "new")

    val report = computeScopedLineDelta(":lib", baseline, current)

    assertEquals(ScopedBaselineStatus.SCOPE_CHANGED, report.baseline)
    assertTrue(report.files.isEmpty())
  }

  @Test
  fun `a different ignoreSpaceChange is reported as scopeChanged, with no files`() {
    val baseline = state(fileState(listOf(10)), ignoreSpaceChange = false)
    val current = state(fileState(listOf(10), listOf(LineGapState(10, uncovered))), ignoreSpaceChange = true)

    val report = computeScopedLineDelta(":lib", baseline, current)

    assertEquals(ScopedBaselineStatus.SCOPE_CHANGED, report.baseline)
    assertTrue(report.files.isEmpty())
  }

  @Test
  fun `a differing source hash flags the file and empties its lists`() {
    val baseline = state(fileState(listOf(10)), sourceHashes = mapOf(path to "before"))
    val current =
      state(fileState(listOf(10), listOf(LineGapState(10, uncovered))), sourceHashes = mapOf(path to "after"))

    val report = computeScopedLineDelta(":lib", baseline, current)

    assertEquals(ScopedBaselineStatus.PRESENT, report.baseline)
    assertEquals(sourceChangedDelta(), report.files.single())
  }

  @Test
  fun `a source hash missing from the baseline flags the file`() {
    val baseline = state(fileState(listOf(10)), sourceHashes = emptyMap())
    val current = state(fileState(listOf(10), listOf(LineGapState(10, uncovered))), sourceHashes = mapOf(path to "h"))

    val report = computeScopedLineDelta(":lib", baseline, current)

    assertEquals(sourceChangedDelta(), report.files.single())
  }

  @Test
  fun `a source hash missing from the current run flags the file`() {
    val baseline = state(fileState(listOf(10)), sourceHashes = mapOf(path to "h"))
    val current = state(fileState(listOf(10), listOf(LineGapState(10, uncovered))), sourceHashes = emptyMap())

    val report = computeScopedLineDelta(":lib", baseline, current)

    assertEquals(sourceChangedDelta(), report.files.single())
  }

  @Test
  fun `matching source hashes leave the file comparable`() {
    val delta =
      singleFileDelta(
        baseline = fileState(listOf(10)),
        current = fileState(listOf(10), listOf(LineGapState(10, uncovered))),
      )

    assertFalse(delta.sourceChanged)
  }

  @Test
  fun `a file on only one side with matching hashes is compared as having no instrumented lines on the other`() {
    val hashes = mapOf(path to "h")
    val gap = LineGapState(10, uncovered)

    val appeared =
      computeScopedLineDelta(
        ":lib",
        state(sourceHashes = hashes),
        state(fileState(listOf(10), listOf(gap)), sourceHashes = hashes),
      )
    val disappeared =
      computeScopedLineDelta(
        ":lib",
        state(fileState(listOf(10), listOf(gap)), sourceHashes = hashes),
        state(sourceHashes = hashes),
      )

    assertEquals(listOf(10), appeared.files.single().newlyReported)
    assertEquals(listOf(10), disappeared.files.single().noLongerReported)
  }

  @Test
  fun `a changed source file on only one side still appears`() {
    val baseline = state(sourceHashes = mapOf(path to "before"))
    val current = state(fileState(listOf(10)), sourceHashes = mapOf(path to "after"))

    val report = computeScopedLineDelta(":lib", baseline, current)

    assertEquals(sourceChangedDelta(), report.files.single())
  }

  @Test
  fun `a changed source file on neither side is omitted`() {
    val baseline = state(sourceHashes = mapOf(path to "before"))
    val current = state(sourceHashes = mapOf(path to "after"))

    val report = computeScopedLineDelta(":lib", baseline, current)

    assertTrue(report.files.isEmpty())
  }

  @Test
  fun `a comparable file with empty lists is omitted`() {
    val report = computeScopedLineDelta(":lib", state(fileState(listOf(10))), state(fileState(listOf(10))))

    assertTrue(report.files.isEmpty())
  }

  @Test
  fun `files are sorted by package then name`() {
    val gaps = listOf(LineGapState(10, uncovered))
    val files =
      arrayOf(
        fileState(listOf(10), gaps, path = "z/B.kt", name = "B.kt", packageName = "z"),
        fileState(listOf(10), gaps, path = "a/C.kt", name = "C.kt", packageName = "a"),
        fileState(listOf(10), gaps, path = "a/A.kt", name = "A.kt", packageName = "a"),
      )

    val report = computeScopedLineDelta(":lib", state(*files), state(*files))

    assertEquals(listOf("a" to "A.kt", "a" to "C.kt", "z" to "B.kt"), report.files.map { it.packageName to it.name })
  }

  @Test
  fun `JSON uses the wire names and writes false flags and empty lists`() {
    val report =
      ScopedGapDeltaReport(
        module = ":lib",
        baseline = ScopedBaselineStatus.PRESENT,
        files =
          listOf(
            ScopedFileDelta(
              name = "Layout.kt",
              packageName = "com/example/ui",
              sourceChanged = false,
              newlyCovered = listOf(69),
              stillReported = emptyList(),
              changed =
                listOf(
                  ScopedLineChange(
                    line = 125,
                    before = ScopedLineCoverage(ScopedInstructionCoverage.UNCOVERED, 2, 2),
                    after = ScopedLineCoverage(ScopedInstructionCoverage.PARTIALLY_COVERED, 1, 2),
                  ),
                  ScopedLineChange(
                    line = 126,
                    before = ScopedLineCoverage(ScopedInstructionCoverage.COVERED, 1, 2),
                    after = ScopedLineCoverage(ScopedInstructionCoverage.PARTIALLY_COVERED, 0, 0),
                  ),
                ),
              regressed = emptyList(),
              newlyReported = emptyList(),
              noLongerReported = emptyList(),
            )
          ),
      )

    val encoded = prettyJson.encodeToString(report)

    assertEquals(Json.parseToJsonElement(EXPECTED_DELTA_JSON), Json.parseToJsonElement(encoded))
  }

  @Test
  fun `JSON writes the absent and scopeChanged baseline values and empty files`() {
    val absent = ScopedGapDeltaReport(":lib", ScopedBaselineStatus.ABSENT, emptyList())
    val scopeChanged = ScopedGapDeltaReport(":lib", ScopedBaselineStatus.SCOPE_CHANGED, emptyList())

    val encodedAbsent = Json.encodeToString(absent)
    val encodedScopeChanged = Json.encodeToString(scopeChanged)

    assertEquals("""{"module":":lib","baseline":"absent","files":[]}""", encodedAbsent)
    assertEquals("""{"module":":lib","baseline":"scopeChanged","files":[]}""", encodedScopeChanged)
  }

  @Test
  fun `summary counts lists across files and leaves out zero optional counts`() {
    val report =
      ScopedGapDeltaReport(
        module = ":lib",
        baseline = ScopedBaselineStatus.PRESENT,
        files =
          listOf(
            sourceChangedDelta().copy(sourceChanged = false, newlyCovered = listOf(1), stillReported = listOf(2)),
            sourceChangedDelta()
              .copy(
                sourceChanged = false,
                newlyCovered = listOf(3),
                changed = listOf(ScopedLineChange(4, uncovered, partial)),
                newlyReported = listOf(5, 6),
              ),
          ),
      )

    val summary = renderScopedDeltaSummary(report)

    assertEquals(
      "Scoped delta for :lib since the previous run: " +
        "2 newly covered, 1 changed, 1 still reported, 0 regressed, 2 newly reported",
      summary,
    )
  }

  @Test
  fun `summary adds changed source and no longer reported counts when non-zero`() {
    val report =
      ScopedGapDeltaReport(
        module = ":lib",
        baseline = ScopedBaselineStatus.PRESENT,
        files =
          listOf(
            sourceChangedDelta(),
            sourceChangedDelta().copy(sourceChanged = false, noLongerReported = listOf(7)),
          ),
      )

    val summary = renderScopedDeltaSummary(report)

    assertEquals(
      "Scoped delta for :lib since the previous run: " +
        "0 newly covered, 0 changed, 0 still reported, 0 regressed, 0 newly reported, " +
        "1 file with changed source, 1 no longer reported",
      summary,
    )
  }

  @Test
  fun `summary pluralizes files with changed source`() {
    val report =
      ScopedGapDeltaReport(
        module = ":lib",
        baseline = ScopedBaselineStatus.PRESENT,
        files = listOf(sourceChangedDelta(), sourceChangedDelta()),
      )

    val summary = renderScopedDeltaSummary(report)

    assertTrue(summary.endsWith(", 2 files with changed source"), summary)
  }

  @Test
  fun `summary explains an absent baseline`() {
    val report = ScopedGapDeltaReport(":lib", ScopedBaselineStatus.ABSENT, emptyList())

    val summary = renderScopedDeltaSummary(report)

    assertEquals("Scoped delta for :lib: no previous run to compare (first run, or a run after clean)", summary)
  }

  @Test
  fun `summary explains a changed scope`() {
    val report = ScopedGapDeltaReport(":lib", ScopedBaselineStatus.SCOPE_CHANGED, emptyList())

    val summary = renderScopedDeltaSummary(report)

    assertEquals(
      "Scoped delta for :lib: scope changed since the previous run " +
        "(merge-base or --ignore-space-change), so lines were not compared",
      summary,
    )
  }

  private fun sourceChangedDelta() =
    ScopedFileDelta(
      name = "Foo.kt",
      packageName = "com/example",
      sourceChanged = true,
      newlyCovered = emptyList(),
      stillReported = emptyList(),
      changed = emptyList(),
      regressed = emptyList(),
      newlyReported = emptyList(),
      noLongerReported = emptyList(),
    )
}

/** The wire form of the report built in the JSON wire-names test. */
private val EXPECTED_DELTA_JSON =
  """
  {
    "module": ":lib",
    "baseline": "present",
    "files": [
      {
        "name": "Layout.kt",
        "package": "com/example/ui",
        "sourceChanged": false,
        "newlyCovered": [69],
        "stillReported": [],
        "changed": [
          {
            "line": 125,
            "before": { "instructions": "uncovered", "missedBranches": 2, "totalBranches": 2 },
            "after": { "instructions": "partiallyCovered", "missedBranches": 1, "totalBranches": 2 }
          },
          {
            "line": 126,
            "before": { "instructions": "covered", "missedBranches": 1, "totalBranches": 2 },
            "after": { "instructions": "partiallyCovered", "missedBranches": 0, "totalBranches": 0 }
          }
        ],
        "regressed": [],
        "newlyReported": [],
        "noLongerReported": []
      }
    ]
  }
  """
    .trimIndent()
