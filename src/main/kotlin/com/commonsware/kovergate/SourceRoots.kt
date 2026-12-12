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
import org.gradle.api.Action
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.FileCollection
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.provider.Provider

/** The Android Gradle plugin ids whose variants contribute source roots. */
private val ANDROID_PLUGIN_IDS = listOf("com.android.application", "com.android.library")

/** The roots used when no Kotlin, Java, or Android source set contributes any. */
private val LEGACY_SOURCE_ROOTS = listOf("src/main/kotlin", "src/main/java")

/**
 * Returns the module's effective scoped-report source roots, computed when the provider is queried (after
 * configuration):
 * 1. [override] (`koverGate { sourceRoots }`) when it is non-empty, and nothing else;
 * 2. otherwise the derived roots — the Kotlin source sets' directories, then the Java `main` source set's directories,
 *    then [androidRoots] — de-duplicated, in that order;
 * 3. otherwise, when nothing was derived, `src/main/kotlin` and `src/main/java`.
 *
 * The Kotlin source sets are ordered most specific first (a source set before the ones it depends on, so `jvmMain`
 * before `commonMain`), which makes an `actual` file win over a same-named `expect` file. When the gated Kover report
 * is a single Kotlin Multiplatform JVM target's, only the source sets of that target's `main` compilation contribute;
 * otherwise every production source set does. See [kotlinSourceDirs].
 *
 * Only plain directory lists are read, never the source directory sets themselves, so resolving the roots does not
 * depend on any code-generation task.
 *
 * @param project the module the plugin is applied to
 * @param override the user's explicit roots, which replace derivation when non-empty
 * @param androidRoots the Android variants' source directories, filled by [registerAndroidSourceRoots]
 * @param producerTaskName the name of the task producing the gated Kover XML, when known; unset when the XML comes from
 *   `xmlReportFile` alone
 * @return the effective roots, in search order
 */
internal fun effectiveSourceRoots(
  project: Project,
  override: FileCollection,
  androidRoots: FileCollection,
  producerTaskName: Provider<String>,
): Provider<List<File>> = project.provider {
  val overrideRoots = override.files

  if (overrideRoots.isNotEmpty()) {
    overrideRoots.toList()
  } else {
    val derived = LinkedHashSet<File>()

    derived += kotlinSourceDirs(project, producerTaskName.orNull)
    derived += javaMainSourceDirs(project)
    derived += androidRoots.files

    derived.toList().ifEmpty { LEGACY_SOURCE_ROOTS.map { project.file(it) } }
  }
}

/**
 * Arranges for every Android variant's static Java and Kotlin source directories — `src/main`, build-type, and flavor
 * directories alike — to be added to [androidRoots] once the Android Gradle plugin creates its variants.
 *
 * Variants are reachable only through the Variant API's `onVariants` callback, which must be registered before AGP runs
 * its callbacks, so call this when the plugin is applied. The Variant API is read reflectively because AGP's classes
 * may live in another class loader. Only each directory set's `static` directories are read, never `all`, which would
 * include generated directories and their producing tasks.
 *
 * @param project the module the plugin is applied to
 * @param androidRoots the collection the variants' source directories are added to
 */
internal fun registerAndroidSourceRoots(project: Project, androidRoots: ConfigurableFileCollection) {
  for (pluginId in ANDROID_PLUGIN_IDS) {
    project.pluginManager.withPlugin(pluginId) { registerOnVariants(project, androidRoots) }
  }
}

/**
 * Registers the `onVariants` callback on the `androidComponents` extension for [registerAndroidSourceRoots].
 *
 * @param project the module the plugin is applied to
 * @param androidRoots the collection the variants' source directories are added to
 */
private fun registerOnVariants(project: Project, androidRoots: ConfigurableFileCollection) {
  val components = project.extensions.findByName("androidComponents") ?: return

  readReflectively(project, "the Android Variant API for scoped-report source roots", Unit) {
    val allVariants = invokeGetter(invokeGetter(components, "selector"), "all")
    val onVariants =
      components.javaClass.methods.firstOrNull {
        it.name == "onVariants" && it.parameterCount == 2 && it.parameterTypes[1] == Action::class.java
      } ?: throw NoSuchMethodException("onVariants(VariantSelector, Action)")
    val callback = Action<Any> { addVariantSourceDirs(project, this, androidRoots) }

    onVariants.invoke(components, allVariants, callback)
  }
}

/**
 * Adds one Android variant's static Java and Kotlin source directories to [androidRoots].
 *
 * @param project the module the plugin is applied to
 * @param variant the AGP `Variant`
 * @param androidRoots the collection the directories are added to
 */
private fun addVariantSourceDirs(project: Project, variant: Any, androidRoots: ConfigurableFileCollection) {
  readReflectively(project, "Android variant sources for scoped-report source roots", Unit) {
    val sources = invokeGetter(variant, "getSources")

    for (getterName in listOf("getJava", "getKotlin")) {
      val directories = invokeNullableGetter(sources, getterName) ?: continue
      val static = invokeGetter(directories, "getStatic") as Provider<*>

      androidRoots.from(static.map { dirs -> (dirs as Collection<*>).map { (it as Directory).asFile } })
    }
  }
}

/**
 * Returns the source directories of the Kotlin source sets that contribute to the gated report, most specific first
 * (see [orderMostSpecificFirst]).
 *
 * When [producerTaskName] is the report of the module's single Kotlin Multiplatform JVM target (see
 * [gatedJvmTargetName]), the contributing source sets are those of that target's `main` compilation, whatever their
 * names. Otherwise — the total report, an Android variant report, no known producer, or a target model that cannot be
 * read — they are every source set that passes [isProductionSourceSetName].
 *
 * @param project the module to inspect
 * @param producerTaskName the name of the task producing the gated Kover XML, or `null` when it is not known
 * @return the directories, or an empty list when there is no `kotlin` extension or its shape is unrecognized
 */
private fun kotlinSourceDirs(project: Project, producerTaskName: String?): List<File> {
  val sourceSets = readKotlinSourceSets(project)
  val targetSourceSetNames =
    producerTaskName
      ?.let { gatedJvmTargetName(it, readKotlinTargets(project)) }
      ?.let { readMainCompilationSourceSetNames(project, it) }
      ?.takeIf { it.isNotEmpty() }
  val contributing =
    if (targetSourceSetNames != null) {
      sourceSets.filter { it.name in targetSourceSetNames }
    } else {
      sourceSets.filter { isProductionSourceSetName(it.name) }
    }

  return orderMostSpecificFirst(contributing).flatMap { it.srcDirs }
}

/**
 * Returns the source directories of the Java `main` source set, or an empty list when the module has none.
 *
 * @param project the module to inspect
 * @return the `main` source set's Java directories
 */
private fun javaMainSourceDirs(project: Project): Set<File> =
  project.extensions
    .findByType(JavaPluginExtension::class.java)
    ?.sourceSets
    ?.findByName("main")
    ?.java
    ?.srcDirs
    .orEmpty()

/**
 * Returns whether a Kotlin source set holds production code, and so contributes scoped-report source roots: `main`
 * (Kotlin/JVM, `kotlin-android`) or any name ending in `Main` (Kotlin Multiplatform's `commonMain`, `jvmMain`,
 * intermediate sets, and `androidMain`). Test source sets such as `test`, `commonTest`, and `testFixtures` do not.
 *
 * @param name the source set's name
 * @return `true` when the source set holds production code
 */
internal fun isProductionSourceSetName(name: String): Boolean = name == "main" || name.endsWith("Main")
