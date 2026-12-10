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

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@Suppress("FunctionNaming")
class UnresolvedSourcesWarningTest {

  private val roots = listOf("src/main/kotlin", "src/main/java")

  @Test
  fun `no warning when every file resolved`() {
    val warning = unresolvedSourcesWarning(":app", emptyList(), roots)

    assertNull(warning)
  }

  @Test
  fun `one unresolved file is named with the roots and the override hint`() {
    val warning = unresolvedSourcesWarning(":app", listOf("com/example/Shared.kt"), roots)

    assertNotNull(warning)
    val text = warning.orEmpty()

    assertTrue(text.contains("1 source file"), text)
    assertTrue(text.contains("com/example/Shared.kt"), text)
    assertTrue(text.contains("cannot include"), text)
    assertTrue(text.contains("src/main/kotlin, src/main/java"), text)
    assertTrue(text.contains("koverGate { sourceRoots.from(...) }"), text)
    assertFalse(text.contains("more"), text)
  }

  @Test
  fun `more than five unresolved files are truncated after five sorted names`() {
    val unresolved = listOf("g/G.kt", "c/C.kt", "a/A.kt", "f/F.kt", "b/B.kt", "e/E.kt", "d/D.kt")

    val warning = unresolvedSourcesWarning(":app", unresolved, roots).orEmpty()

    assertTrue(warning.contains("7 source files"), warning)

    val listed = listOf("a/A.kt", "b/B.kt", "c/C.kt", "d/D.kt", "e/E.kt").map { warning.indexOf(it) }

    assertTrue(listed.all { it >= 0 }, warning)
    assertTrue(listed == listed.sorted(), "names should be listed in sorted order: $warning")
    assertFalse(warning.contains("f/F.kt"), warning)
    assertFalse(warning.contains("g/G.kt"), warning)
    assertTrue(warning.contains("and 2 more"), warning)
  }
}
