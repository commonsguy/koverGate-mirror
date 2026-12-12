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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class KoverProducerSelectionTest {

  private fun target(name: String, platformType: String = "jvm", isAndroidLibrary: Boolean = false) =
    KotlinTargetInfo(name = name, platformType = platformType, isAndroidLibrary = isAndroidLibrary)

  @Test
  fun `selectAutoDetectedKoverTask prefers the JVM report when both exist`() {
    val selected =
      selectAutoDetectedKoverTask(listOf("koverXmlReport", "koverXmlReportJvm", "koverXmlReportAndroid"), null)

    assertEquals("koverXmlReportJvm", selected)
  }

  @Test
  fun `selectAutoDetectedKoverTask falls back to the total report`() {
    val selected = selectAutoDetectedKoverTask(listOf("koverXmlReport", "koverXmlReportDebug"), null)

    assertEquals("koverXmlReport", selected)
  }

  @Test
  fun `selectAutoDetectedKoverTask returns null when neither default exists`() {
    val selected = selectAutoDetectedKoverTask(listOf("koverXmlReportDebug", "koverXmlReportRelease"), null)

    assertNull(selected)
  }

  @Test
  fun `selectAutoDetectedKoverTask prefers the target-derived report over the JVM and total reports`() {
    val selected =
      selectAutoDetectedKoverTask(listOf("koverXmlReport", "koverXmlReportDesktop", "koverXmlReportJvm"), "desktop")

    assertEquals("koverXmlReportDesktop", selected)
  }

  @Test
  fun `selectAutoDetectedKoverTask falls through to the JVM report when the target's task is absent`() {
    val selected = selectAutoDetectedKoverTask(listOf("koverXmlReport", "koverXmlReportJvm"), "desktop")

    assertEquals("koverXmlReportJvm", selected)
  }

  @Test
  fun `selectAutoDetectedKoverTask falls through to the total report when the target's task is absent`() {
    val selected = selectAutoDetectedKoverTask(listOf("koverXmlReport", "koverXmlReportAndroid"), "desktop")

    assertEquals("koverXmlReport", selected)
  }

  @Test
  fun `kmpJvmTargetName returns the name of the single JVM target`() {
    val name = kmpJvmTargetName(listOf(target("metadata", "common"), target("desktop"), target("iosArm64", "native")))

    assertEquals("desktop", name)
  }

  @Test
  fun `kmpJvmTargetName ignores an Android library target whose platform type is jvm`() {
    val name = kmpJvmTargetName(listOf(target("android", isAndroidLibrary = true), target("desktop")))

    assertEquals("desktop", name)
  }

  @Test
  fun `kmpJvmTargetName ignores an androidJvm target`() {
    val name = kmpJvmTargetName(listOf(target("android", "androidJvm"), target("desktop")))

    assertEquals("desktop", name)
  }

  @Test
  fun `kmpJvmTargetName returns null for an Android target alone`() {
    assertNull(kmpJvmTargetName(listOf(target("android", "androidJvm"))))
  }

  @Test
  fun `kmpJvmTargetName returns null for two JVM targets`() {
    assertNull(kmpJvmTargetName(listOf(target("desktop"), target("server"))))
  }

  @Test
  fun `kmpJvmTargetName returns null when there are only common and native targets`() {
    assertNull(kmpJvmTargetName(listOf(target("metadata", "common"), target("iosArm64", "native"))))
  }

  @Test
  fun `koverXmlReportTaskName capitalizes the variant like Kover does`() {
    assertEquals("koverXmlReportDesktop", koverXmlReportTaskName("desktop"))
    assertEquals("koverXmlReportJvm", koverXmlReportTaskName("jvm"))
  }

  @Test
  fun `koverXmlReportTaskName upper-cases a one-character variant`() {
    assertEquals("koverXmlReportD", koverXmlReportTaskName("d"))
  }

  @Test
  fun `koverXmlReportTaskName leaves an already-capitalized variant unchanged`() {
    assertEquals("koverXmlReportDesktop", koverXmlReportTaskName("Desktop"))
  }
}
