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

import java.util.Locale

internal const val KOVER_JVM_XML_TASK = "koverXmlReportJvm"
internal const val KOVER_TOTAL_XML_TASK = "koverXmlReport"

/** The simple name of AGP's Kotlin Multiplatform Android library target class, which Kover treats separately. */
internal const val ANDROID_LIBRARY_TARGET_CLASS = "KotlinMultiplatformAndroidLibraryTargetImpl"

/**
 * One Kotlin Multiplatform target, as far as Kover report auto-detection cares.
 *
 * @property name the target's name, such as `jvm` or `desktop`
 * @property platformType the name of the target's `KotlinPlatformType`, such as `jvm`, `androidJvm`, or `common`
 * @property isAndroidLibrary whether the target is AGP's Kotlin Multiplatform Android library target
 */
internal data class KotlinTargetInfo(val name: String, val platformType: String, val isAndroidLibrary: Boolean)

/**
 * Applies Kover's own rule for finding the Kotlin Multiplatform JVM target that gets a per-target JVM report: the
 * single target whose platform type is `jvm` and that is not AGP's Kotlin Multiplatform Android library target. Like
 * Kover, this finds nothing when the module has no such target or more than one.
 *
 * @param targets the module's Kotlin targets
 * @return the JVM target's name, or `null` when there is not exactly one
 */
internal fun kmpJvmTargetName(targets: List<KotlinTargetInfo>): String? =
  targets.singleOrNull { it.platformType == "jvm" && !it.isAndroidLibrary }?.name

/**
 * Identifies the Kotlin Multiplatform JVM target whose Kover report is the gated one: the target that is a JVM target
 * (platform type `jvm`, and not AGP's Kotlin Multiplatform Android library target) and whose per-target report task,
 * [koverXmlReportTaskName], is [producerTaskName]. The total `koverXmlReport`, an Android variant report, or no
 * producer at all identify no target.
 *
 * @param producerTaskName the name of the task producing the gated Kover XML, or `null` when it is not known
 * @param targets the module's Kotlin targets
 * @return the gated JVM target's name, or `null` when there is not exactly one such target
 */
internal fun gatedJvmTargetName(producerTaskName: String?, targets: List<KotlinTargetInfo>): String? =
  targets
    .singleOrNull {
      it.platformType == "jvm" && !it.isAndroidLibrary && koverXmlReportTaskName(it.name) == producerTaskName
    }
    ?.name

/**
 * Returns the name of the Kover XML report task for a report variant, as Kover names it: `koverXmlReport` followed by
 * the variant with its first character upper-cased.
 *
 * @param variant the variant name, such as `desktop`
 * @return the task name, such as `koverXmlReportDesktop`
 */
internal fun koverXmlReportTaskName(variant: String): String =
  KOVER_TOTAL_XML_TASK + variant.replaceFirstChar { it.uppercase(Locale.ROOT) }

/**
 * Chooses the task that produces the auto-wired Kover XML when `xmlReportTask` is blank. In order of preference: the
 * report of the Kotlin Multiplatform JVM target, whatever that target is named (`koverXmlReportDesktop` for
 * `jvm("desktop")`); `koverXmlReportJvm` (a Kotlin/JVM module, or a Kotlin Multiplatform module with `jvm()`);
 * otherwise the total `koverXmlReport`.
 *
 * @param taskNames the names of the tasks the module has registered
 * @param kmpJvmTargetName the name of the module's Kotlin Multiplatform JVM target, or `null` when it has none
 * @return the chosen task name, or `null` when none of the candidates exists
 */
internal fun selectAutoDetectedKoverTask(taskNames: Collection<String>, kmpJvmTargetName: String?): String? =
  listOfNotNull(kmpJvmTargetName?.let(::koverXmlReportTaskName), KOVER_JVM_XML_TASK, KOVER_TOTAL_XML_TASK).firstOrNull {
    it in taskNames
  }

/**
 * Builds the error message for a module where auto-detection finds neither `koverXmlReportJvm` nor `koverXmlReport`,
 * appending the module's available `koverXmlReport*` tasks as a hint when there are any.
 *
 * @param candidates the sorted names of the module's `koverXmlReport*` tasks, possibly empty
 * @return the complete error message
 */
internal fun buildAutoDetectedKoverTaskNotFoundMessage(candidates: List<String>): String {
  val hint = if (candidates.isNotEmpty()) " Available koverXmlReport* tasks: ${candidates.joinToString(", ")}." else ""

  return "KoverGate: Could not find '$KOVER_JVM_XML_TASK' or '$KOVER_TOTAL_XML_TASK'. " +
    "For Android projects, specify the variant task in the koverGate {} block " +
    "(e.g., xmlReportTask.set(\"koverXmlReportDebug\")). $hint"
}
