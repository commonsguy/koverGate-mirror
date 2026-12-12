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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@Suppress("FunctionNaming")
class KotlinSourceSetOrderTest {

  private fun set(name: String, vararg dependsOn: String) =
    KotlinSourceSetInfo(name = name, dependsOn = dependsOn.toSet(), srcDirs = emptySet())

  private fun order(vararg sourceSets: KotlinSourceSetInfo): List<String> =
    orderMostSpecificFirst(sourceSets.toList()).map { it.name }

  @Test
  fun `a platform source set comes before commonMain even though commonMain sorts first`() {
    val ordered = order(set("commonMain"), set("jvmMain", "commonMain"))

    assertEquals(listOf("jvmMain", "commonMain"), ordered)
  }

  @Test
  fun `a four-deep chain is ordered from most to least specific whatever the input order`() {
    val ordered =
      order(
        set("nativeMain", "commonMain"),
        set("commonMain"),
        set("iosMain", "appleMain"),
        set("appleMain", "nativeMain"),
      )

    assertEquals(listOf("iosMain", "appleMain", "nativeMain", "commonMain"), ordered)
  }

  @Test
  fun `siblings come out alphabetically and both before their shared parent`() {
    val ordered = order(set("commonMain"), set("desktopMain", "commonMain"), set("androidMain", "commonMain"))

    assertEquals(listOf("androidMain", "desktopMain", "commonMain"), ordered)
  }

  @Test
  fun `a dependsOn name that is not in the list is ignored`() {
    val ordered = order(set("jvmMain", "commonMain"), set("androidMain", "commonMain"))

    assertEquals(listOf("androidMain", "jvmMain"), ordered)
  }

  @Test
  fun `a lone main source set is returned unchanged`() {
    val ordered = order(set("main"))

    assertEquals(listOf("main"), ordered)
  }

  @Test
  fun `a dependsOn cycle still returns both source sets alphabetically`() {
    val ordered = order(set("bMain", "aMain"), set("aMain", "bMain"))

    assertEquals(listOf("aMain", "bMain"), ordered)
  }
}
