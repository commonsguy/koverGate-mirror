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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@Suppress("FunctionNaming")
class SourceRootsTest {

  @Test
  fun `production source set names are recognized`() {
    val names = listOf("main", "commonMain", "jvmMain", "androidMain")

    for (name in names) {
      assertTrue(isProductionSourceSetName(name), "$name should be a production source set")
    }
  }

  @Test
  fun `test source set names are rejected`() {
    val names = listOf("test", "commonTest", "jvmTest", "testFixtures", "integrationTest")

    for (name in names) {
      assertFalse(isProductionSourceSetName(name), "$name should not be a production source set")
    }
  }
}
