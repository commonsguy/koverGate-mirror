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

import org.gradle.api.NamedDomainObjectCollection
import org.gradle.api.Project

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
