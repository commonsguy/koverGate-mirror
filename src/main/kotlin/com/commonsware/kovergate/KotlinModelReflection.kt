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
import org.gradle.api.NamedDomainObjectCollection
import org.gradle.api.Project
import org.gradle.api.file.SourceDirectorySet

/**
 * Reads the module's Kotlin targets from the `kotlin` extension, reflectively because the Kotlin Gradle plugin's
 * classes may live in another class loader. The Kotlin/JVM extension has no `getTargets`, so a module without Kotlin
 * Multiplatform yields an empty list without logging.
 *
 * @param project the module to inspect
 * @return the module's targets, or an empty list when there is no `kotlin` extension, it has no targets, or its shape
 *   is unrecognized
 */
internal fun readKotlinTargets(project: Project): List<KotlinTargetInfo> {
  val kotlinExtension = project.extensions.findByName("kotlin")

  return if (kotlinExtension == null || kotlinExtension.javaClass.methods.none { it.name == "getTargets" }) {
    emptyList()
  } else {
    readReflectively(project, "Kotlin targets for report auto-detection", emptyList()) {
      val targets = invokeGetter(kotlinExtension, "getTargets") as NamedDomainObjectCollection<*>

      targets.map { target ->
        KotlinTargetInfo(
          name = invokeGetter(target, "getTargetName") as String,
          platformType = (invokeGetter(target, "getPlatformType") as Enum<*>).name,
          isAndroidLibrary = hasSuperclassNamed(target.javaClass, ANDROID_LIBRARY_TARGET_CLASS),
        )
      }
    }
  }
}

/**
 * One Kotlin source set, as far as scoped-report source-root derivation cares.
 *
 * @property name the source set's name, such as `commonMain` or `desktopMain`
 * @property dependsOn the names of the source sets this one directly depends on (its parents in the hierarchy)
 * @property srcDirs the source set's static Kotlin source directories
 */
internal data class KotlinSourceSetInfo(val name: String, val dependsOn: Set<String>, val srcDirs: Set<File>)

/**
 * Reads every Kotlin source set from the `kotlin` extension, reflectively because the Kotlin Gradle plugin's classes
 * may live in another class loader. Each source set's `dependsOn` parents are recorded by name (empty on Kotlin/JVM and
 * `kotlin-android` source sets), and only its `kotlin` directory set's static `srcDirs` are read, never generated
 * directories or the producing tasks behind them.
 *
 * @param project the module to inspect
 * @return the module's Kotlin source sets, or an empty list when there is no `kotlin` extension or its shape is
 *   unrecognized
 */
internal fun readKotlinSourceSets(project: Project): List<KotlinSourceSetInfo> {
  val kotlinExtension = project.extensions.findByName("kotlin")

  return if (kotlinExtension == null) {
    emptyList()
  } else {
    readReflectively(project, "Kotlin source sets for scoped-report source roots", emptyList()) {
      val sourceSets = invokeGetter(kotlinExtension, "getSourceSets") as NamedDomainObjectCollection<*>

      sourceSets.map { sourceSet ->
        val parents = invokeGetter(sourceSet, "getDependsOn") as Collection<*>

        KotlinSourceSetInfo(
          name = invokeGetter(sourceSet, "getName") as String,
          dependsOn = parents.filterNotNull().map { invokeGetter(it, "getName") as String }.toSet(),
          srcDirs = (invokeGetter(sourceSet, "getKotlin") as SourceDirectorySet).srcDirs,
        )
      }
    }
  }
}

/**
 * Reads the names of the source sets that make up one Kotlin Multiplatform target's `main` compilation: the
 * compilation's `allKotlinSourceSets`, which holds its default source set (`desktopMain`) and every source set that one
 * depends on, directly or transitively (`commonMain`, and any intermediate set). Read reflectively because the Kotlin
 * Gradle plugin's classes may live in another class loader.
 *
 * @param project the module to inspect
 * @param targetName the name of the Kotlin target, such as `jvm` or `desktop`
 * @return the source set names, or `null` when there is no such target, it has no `main` compilation, or the model's
 *   shape is unrecognized
 */
internal fun readMainCompilationSourceSetNames(project: Project, targetName: String): Set<String>? {
  val kotlinExtension = project.extensions.findByName("kotlin")

  return if (kotlinExtension == null) {
    null
  } else {
    readReflectively(project, "the '$targetName' target's main compilation for scoped-report source roots", null) {
      val targets = invokeGetter(kotlinExtension, "getTargets") as NamedDomainObjectCollection<*>
      val compilations = targets.findByName(targetName)?.let { invokeGetter(it, "getCompilations") }
      val main = (compilations as? NamedDomainObjectCollection<*>)?.findByName("main")

      main?.let { compilation ->
        (invokeGetter(compilation, "getAllKotlinSourceSets") as Collection<*>)
          .filterNotNull()
          .map { invokeGetter(it, "getName") as String }
          .toSet()
      }
    }
  }
}

/**
 * Returns whether [type] or any of its superclasses has the simple name [simpleName]. Comparing simple names, as Kover
 * does, still matches Gradle's generated `_Decorated` subclasses.
 *
 * @param type the class to start from
 * @param simpleName the simple class name to look for
 * @return `true` when a class in the chain has that simple name
 */
private fun hasSuperclassNamed(type: Class<*>, simpleName: String): Boolean =
  generateSequence(type) { it.superclass }.any { it.simpleName == simpleName }

/**
 * Calls the public no-argument method [getterName] on [target], which may return `null`.
 *
 * @param target the object to call the method on
 * @param getterName the method's name, such as `getJava`
 * @return the method's result, or `null`
 */
internal fun invokeNullableGetter(target: Any, getterName: String): Any? =
  target.javaClass.getMethod(getterName).invoke(target)

/**
 * Calls the public no-argument method [getterName] on [target], which must not return `null`.
 *
 * @param target the object to call the method on
 * @param getterName the method's name, such as `getSourceSets`
 * @return the method's result
 * @throws NoSuchMethodException when the method returns `null`, so callers treat it as an unrecognized shape
 */
internal fun invokeGetter(target: Any, getterName: String): Any =
  invokeNullableGetter(target, getterName) ?: throw NoSuchMethodException("$getterName returned null")

/**
 * Runs [read], which reaches another plugin's model reflectively, returning [fallback] instead when that model does not
 * have the expected shape. The failure is logged at info level, so a fallback is visible to someone looking for it.
 *
 * @param project the module being inspected, whose logger records the failure
 * @param what a description of what is being read and why, for the log message
 * @param fallback the result when [read] fails
 * @param read the reflective read
 * @return [read]'s result, or [fallback] when it failed
 */
internal fun <T> readReflectively(project: Project, what: String, fallback: T, read: () -> T): T =
  try {
    read()
  } catch (e: ReflectiveOperationException) {
    project.logger.info("KoverGate: could not read $what: $e")
    fallback
  } catch (e: ClassCastException) {
    project.logger.info("KoverGate: could not read $what: $e")
    fallback
  }
