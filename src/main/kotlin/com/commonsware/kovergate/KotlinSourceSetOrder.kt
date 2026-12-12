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

/**
 * Orders [sourceSets] most specific first: every source set comes before each source set it depends on, directly or
 * transitively, so a platform source set (`jvmMain`) precedes the shared one (`commonMain`) it builds on. Only
 * `dependsOn` edges between source sets in [sourceSets] count; a dependency on a source set that is not in the list is
 * ignored. Source sets that are free to come out at the same point are ordered alphabetically by name.
 *
 * This is Kahn's algorithm run from the most specific end: a source set is ready once no source set still waiting
 * depends on it, and each round emits the ready ones in name order. The Kotlin Gradle plugin rejects `dependsOn`
 * cycles, but any source sets left unemitted by one are appended alphabetically rather than lost.
 *
 * @param sourceSets the source sets to order
 * @return the same source sets, most specific first
 */
internal fun orderMostSpecificFirst(sourceSets: List<KotlinSourceSetInfo>): List<KotlinSourceSetInfo> {
  val ordered = ArrayList<KotlinSourceSetInfo>(sourceSets.size)
  var remaining = sourceSets.sortedBy { it.name }

  while (remaining.isNotEmpty()) {
    val ready = remaining.filter { candidate ->
      remaining.none { other -> other.name != candidate.name && candidate.name in other.dependsOn }
    }
    val emitted = ready.ifEmpty { remaining }

    ordered += emitted
    remaining = remaining - emitted.toSet()
  }

  return ordered
}
