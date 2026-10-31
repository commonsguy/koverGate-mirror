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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class XmlReportParserTest {

  @TempDir lateinit var tempDir: File

  private fun parseXml(xml: String): ParseResult {
    val file = File(tempDir, "report.xml")
    file.writeText(xml)
    return XmlReportParser.parse(file)
  }

  @Test
  fun `parses module-level LINE and BRANCH counters`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Foo.kt">
                    <counter type="LINE" missed="1" covered="9"/>
                </sourcefile>
                <counter type="LINE" missed="1" covered="9"/>
            </package>
            <counter type="LINE" missed="2" covered="18"/>
            <counter type="BRANCH" missed="0" covered="4"/>
        </report>
        """
          .trimIndent()
      )

    val line = result.moduleCounters[CoverageMetric.LINE]!!
    assertEquals(2, line.missed)
    assertEquals(18, line.covered)

    val branch = result.moduleCounters[CoverageMetric.BRANCH]!!
    assertEquals(0, branch.missed)
    assertEquals(4, branch.covered)
  }

  @Test
  fun `parses all five module-level metrics`() {
    val result =
      parseXml(
        """
        <report name="test">
            <counter type="LINE" missed="1" covered="99"/>
            <counter type="BRANCH" missed="2" covered="98"/>
            <counter type="INSTRUCTION" missed="3" covered="97"/>
            <counter type="METHOD" missed="4" covered="96"/>
            <counter type="CLASS" missed="5" covered="95"/>
        </report>
        """
          .trimIndent()
      )

    assertEquals(5, result.moduleCounters.size)
    assertEquals(Counter(missed = 1, covered = 99), result.moduleCounters[CoverageMetric.LINE])
    assertEquals(Counter(missed = 2, covered = 98), result.moduleCounters[CoverageMetric.BRANCH])
    assertEquals(Counter(missed = 3, covered = 97), result.moduleCounters[CoverageMetric.INSTRUCTION])
    assertEquals(Counter(missed = 4, covered = 96), result.moduleCounters[CoverageMetric.METHOD])
    assertEquals(Counter(missed = 5, covered = 95), result.moduleCounters[CoverageMetric.CLASS])
  }

  @Test
  fun `does not include package-level counters in module totals`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <counter type="LINE" missed="999" covered="999"/>
            </package>
            <counter type="LINE" missed="1" covered="9"/>
        </report>
        """
          .trimIndent()
      )

    val line = result.moduleCounters[CoverageMetric.LINE]!!
    assertEquals(1, line.missed)
    assertEquals(9, line.covered)
  }

  @Test
  fun `identifies uncovered lines where ci is zero`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Bar.kt">
                    <line nr="10" mi="0" ci="3" mb="0" cb="0"/>
                    <line nr="15" mi="2" ci="0" mb="0" cb="0"/>
                    <line nr="20" mi="1" ci="0" mb="0" cb="0"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()
    assertEquals("Bar.kt", file.name)
    assertEquals(listOf(15, 20), file.uncoveredLines)
    assertTrue(file.branchLines.isEmpty())
  }

  @Test
  fun `identifies missed branch lines where mb gt 0`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Bar.kt">
                    <line nr="5" mi="0" ci="1" mb="2" cb="2"/>
                    <line nr="10" mi="0" ci="1" mb="0" cb="4"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()
    assertEquals(listOf(BranchLine(5, 2, 4, fullyInstructionCovered = true)), file.branchLines)
    assertTrue(file.uncoveredLines.isEmpty())
  }

  @Test
  fun `file with no missed lines has empty lists`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Clean.kt">
                    <line nr="1" mi="0" ci="1" mb="0" cb="0"/>
                    <line nr="2" mi="0" ci="1" mb="0" cb="2"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()
    assertTrue(file.uncoveredLines.isEmpty())
    assertTrue(file.branchLines.isEmpty())
  }

  @Test
  fun `includes package name on file coverage`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/commonsware/json">
                <sourcefile name="Parser.kt">
                    <line nr="1" mi="1" ci="0" mb="0" cb="0"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()
    assertEquals("com/commonsware/json", file.packageName)
  }

  @Test
  fun `empty report returns empty counters and files`() {
    val result = parseXml("<report name=\"empty\"></report>")

    assertTrue(result.moduleCounters.isEmpty())
    assertTrue(result.files.isEmpty())
  }

  @Test
  fun `unknown counter types are ignored`() {
    val result =
      parseXml(
        """
        <report name="test">
            <counter type="COMPLEXITY" missed="5" covered="10"/>
            <counter type="LINE" missed="1" covered="9"/>
        </report>
        """
          .trimIndent()
      )

    assertEquals(1, result.moduleCounters.size)
    assertNotNull(result.moduleCounters[CoverageMetric.LINE])
  }

  @Test
  fun `uncovered lines are returned in sorted order`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Foo.kt">
                    <line nr="30" mi="1" ci="0" mb="0" cb="0"/>
                    <line nr="10" mi="1" ci="0" mb="0" cb="0"/>
                    <line nr="20" mi="1" ci="0" mb="0" cb="0"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    assertEquals(listOf(10, 20, 30), result.files.single().uncoveredLines)
  }

  @Test
  fun `parses real AGP merged JaCoCo XML with DOCTYPE`() {
    val xml = File("src/test/resources/jacoco/android-merged-sample.xml")

    val result = XmlReportParser.parse(xml)

    // Root-level counters from the captured android-merged fixture (AGP 8.11.2 / Kover 0.9.8).
    // Widget has no branches, so BRANCH is absent.
    assertEquals(Counter(missed = 0, covered = 3), result.moduleCounters[CoverageMetric.LINE])
    assertEquals(Counter(missed = 0, covered = 11), result.moduleCounters[CoverageMetric.INSTRUCTION])
    assertEquals(Counter(missed = 0, covered = 3), result.moduleCounters[CoverageMetric.METHOD])
    assertEquals(Counter(missed = 0, covered = 1), result.moduleCounters[CoverageMetric.CLASS])
    assertTrue(result.moduleCounters[CoverageMetric.BRANCH] == null)

    // Widget.kt: computeLocally covered by unit test, computeRemotely by instrumented test —
    // the merge means both appear covered and neither list has entries.
    val widget = result.files.single { it.name == "Widget.kt" }
    assertTrue(widget.uncoveredLines.isEmpty())
    assertTrue(widget.branchLines.isEmpty())
  }

  @Test
  fun `parses class-level counters into ClassCoverage`() {
    val xml = File("src/test/resources/jacoco/android-merged-sample.xml")

    val result = XmlReportParser.parse(xml)

    val widget = result.classes.single()
    assertEquals("com.example.merged.Widget", widget.fqcn)
    assertEquals("Widget.kt", widget.sourcefilename)
    assertEquals("com/example/merged", widget.packageName)
    assertEquals(Counter(missed = 0, covered = 11), widget.counters[CoverageMetric.INSTRUCTION])
    assertEquals(Counter(missed = 0, covered = 3), widget.counters[CoverageMetric.LINE])
    assertEquals(Counter(missed = 0, covered = 3), widget.counters[CoverageMetric.METHOD])
    assertEquals(Counter(missed = 0, covered = 1), widget.counters[CoverageMetric.CLASS])
    assertTrue(widget.counters[CoverageMetric.BRANCH] == null)
  }

  @Test
  fun `sum of class counters per metric equals root module counters`() {
    val xml = File("src/test/resources/jacoco/android-merged-sample.xml")

    val result = XmlReportParser.parse(xml)

    for (metric in CoverageMetric.entries) {
      val summed =
        result.classes
          .mapNotNull { it.counters[metric] }
          .fold(Counter(missed = 0, covered = 0)) { acc, c ->
            Counter(missed = acc.missed + c.missed, covered = acc.covered + c.covered)
          }

      assertEquals(result.moduleCounters[metric] ?: Counter(missed = 0, covered = 0), summed)
    }
  }

  @Test
  fun `reads file-level branch counts for display`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Foo.kt">
                    <line nr="5" mi="0" ci="1" mb="2" cb="2"/>
                    <counter type="BRANCH" missed="2" covered="2"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()
    assertEquals(2, file.missedBranches)
    assertEquals(4, file.totalBranches)
  }

  @Test
  fun `captures per-line branch ratios`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Bar.kt">
                    <line nr="5" mi="0" ci="1" mb="1" cb="1"/>
                    <line nr="9" mi="0" ci="1" mb="2" cb="0"/>
                    <line nr="12" mi="0" ci="1" mb="0" cb="4"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()

    assertEquals(
      listOf(BranchLine(5, 1, 2, fullyInstructionCovered = true), BranchLine(9, 2, 2, fullyInstructionCovered = true)),
      file.branchLines,
    )
  }

  @Test
  fun `partially covered lines are separated from uncovered lines`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Mixed.kt">
                    <line nr="10" mi="3" ci="0" mb="0" cb="0"/>
                    <line nr="20" mi="2" ci="10" mb="0" cb="0"/>
                    <line nr="30" mi="0" ci="5" mb="0" cb="0"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()

    assertEquals(listOf(10), file.uncoveredLines)
    assertEquals(listOf(20), file.partiallyCoveredLines)
  }

  @Test
  fun `sums missed instructions on never-executed lines into the cold count`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Cold.kt">
                    <line nr="10" mi="3" ci="0" mb="0" cb="0"/>
                    <line nr="20" mi="5" ci="0" mb="0" cb="0"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()

    assertEquals(8, file.missedInstructionsCold)
    assertEquals(0, file.missedInstructionsResidual)
  }

  @Test
  fun `sums missed instructions on partially executed lines into the residual count`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Residual.kt">
                    <line nr="10" mi="2" ci="10" mb="0" cb="0"/>
                    <line nr="20" mi="4" ci="6" mb="0" cb="0"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()

    assertEquals(0, file.missedInstructionsCold)
    assertEquals(6, file.missedInstructionsResidual)
  }

  @Test
  fun `sums cold and residual missed instructions separately on a mixed file`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Mixed2.kt">
                    <line nr="10" mi="3" ci="0" mb="0" cb="0"/>
                    <line nr="20" mi="2" ci="10" mb="0" cb="0"/>
                    <line nr="30" mi="0" ci="5" mb="0" cb="0"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()

    assertEquals(3, file.missedInstructionsCold)
    assertEquals(2, file.missedInstructionsResidual)
  }

  @Test
  fun `a file whose only gap is a missed branch arm on a fully covered line has zero missed instructions`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="BranchOnly.kt">
                    <line nr="5" mi="0" ci="8" mb="1" cb="1"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()

    assertEquals(0, file.missedInstructionsCold)
    assertEquals(0, file.missedInstructionsResidual)
  }

  @Test
  fun `branch line on partially covered code is not flagged instruction-covered`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Branchy.kt">
                    <line nr="5" mi="0" ci="8" mb="1" cb="1"/>
                    <line nr="9" mi="2" ci="6" mb="1" cb="1"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()

    assertEquals(
      listOf(BranchLine(5, 1, 2, fullyInstructionCovered = true), BranchLine(9, 1, 2, fullyInstructionCovered = false)),
      file.branchLines,
    )
  }

  @Test
  fun `instrumented lines are those with any instruction, covered or not, sorted`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Foo.kt">
                    <line nr="9" mi="0" ci="4" mb="0" cb="0"/>
                    <line nr="3" mi="2" ci="0" mb="0" cb="0"/>
                    <line nr="5" mi="1" ci="1" mb="0" cb="0"/>
                    <line nr="7" mi="0" ci="0" mb="0" cb="0"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()

    assertEquals(listOf(3, 5, 9), file.instrumentedLines)
  }

  @Test
  fun `gap line counts hold every line with a missed instruction or branch, sorted, and leave out covered lines`() {
    val result =
      parseXml(
        """
        <report name="test">
            <package name="com/example">
                <sourcefile name="Foo.kt">
                    <line nr="20" mi="0" ci="8" mb="1" cb="1"/>
                    <line nr="3" mi="4" ci="0" mb="0" cb="0"/>
                    <line nr="12" mi="0" ci="5" mb="0" cb="0"/>
                    <line nr="9" mi="2" ci="6" mb="0" cb="0"/>
                </sourcefile>
            </package>
        </report>
        """
          .trimIndent()
      )

    val file = result.files.single()

    assertEquals(
      listOf(
        LineCounts(line = 3, mi = 4, ci = 0, mb = 0, cb = 0),
        LineCounts(line = 9, mi = 2, ci = 6, mb = 0, cb = 0),
        LineCounts(line = 20, mi = 0, ci = 8, mb = 1, cb = 1),
      ),
      file.gapLineCounts,
    )
  }
}
