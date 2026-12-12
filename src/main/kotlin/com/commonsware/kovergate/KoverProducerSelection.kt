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

internal const val KOVER_JVM_XML_TASK = "koverXmlReportJvm"
internal const val KOVER_TOTAL_XML_TASK = "koverXmlReport"

/**
 * Chooses the task that produces the auto-wired Kover XML when `xmlReportTask` is blank: `koverXmlReportJvm` when the
 * module has it (a JVM or Kotlin Multiplatform module), otherwise the total `koverXmlReport`.
 *
 * @param taskNames the names of the tasks the module has registered
 * @return the chosen task name, or `null` when neither default task exists
 */
internal fun selectAutoDetectedKoverTask(taskNames: Collection<String>): String? =
  listOf(KOVER_JVM_XML_TASK, KOVER_TOTAL_XML_TASK).firstOrNull { it in taskNames }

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
