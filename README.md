# koverGate

A Gradle plugin that gates builds on [Kover](https://github.com/Kotlin/kotlinx-kover) coverage thresholds and generates structured gap reports. The objective is to make it easier for coding agents to process coverage results and identify where more tests are required.

When the `koverGateReport` task runs, it reads Kover's XML coverage report, checks each enabled metric against its configured minimum, and fails the build if any metric falls short. It always writes a JSON report to `build/reports/kover/gap-report.json` — even on success — so that both humans and automated agents can consistently parse the results.

## Requirements

- Gradle 8+
- Kotlin DSL (`build.gradle.kts`)
- [Kover Gradle plugin](https://github.com/Kotlin/kotlinx-kover) applied to the same module (optional when using `xmlReportFile` — see [Android: Merging Unit + Instrumented Coverage](#android-merging-unit--instrumented-coverage)). Kover 0.9.9 through 0.9.11 is supported: both ends of that range are tested, and the versions in between are expected to work

## Adding the Plugin

The plugin is published to the Gradle Plugin Portal and Maven Central. Apply it alongside Kover in your module's `build.gradle.kts`:

```kotlin
plugins {
    id("org.jetbrains.kotlinx.kover") version "0.9.11"
    id("com.commonsware.kovergate") version "0.9.1"
}
```

Either repository resolves the plugin, including its plugin marker. No additional repository declarations are needed if you already have `gradlePluginPortal()` in your `settings.gradle.kts` plugin management block. If your build only allows Maven Central, `mavenCentral()` there is enough:

```kotlin
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
```

## Configuring the Plugin

All `koverGate {}` properties are optional. If you are happy with the defaults (100% coverage on every metric), you can skip the `koverGate {}` block entirely. The defaults are:

```kotlin
koverGate {
    minLineCoverage.set(100)
    minBranchCoverage.set(100)
    minInstructionCoverage.set(100)
    minMethodCoverage.set(100)
    minClassCoverage.set(100)
    disabledMetrics.set(emptySet())
    prettyPrintJson.set(false)
    lineCountsReport.set(false)
}
```

To lower a threshold, disable a metric, or change the report format, set only the properties you want to override:

```kotlin
koverGate {
    // Lower thresholds for modules where 100% is not the right target.
    minLineCoverage.set(90)
    minBranchCoverage.set(80)
    minInstructionCoverage.set(90)
    minMethodCoverage.set(95)
    minClassCoverage.set(100)

    // Exclude specific metrics from enforcement entirely.
    // Excluded metrics are omitted from the JSON report as well.
    disabledMetrics.set(setOf(CoverageMetric.BRANCH))

    // Pretty-print the JSON gap report (useful for debugging).
    prettyPrintJson.set(true)

    // Also write per-line counts for every gap line to gap-line-counts.json — see "Per-Line Counts" below.
    lineCountsReport.set(true)

    // Kover XML report task to wire to. Required for Android projects — see below.
    // Defaults to auto-detecting the JVM target's report (koverXmlReportJvm, koverXmlReportDesktop, ...) or koverXmlReport, whatever order the plugins are applied in.
    xmlReportTask.set("koverXmlReportDebug")

    // Directories koverGateScopedReport searches for source files. Empty by default, meaning the
    // roots come from your source sets. Setting it replaces those roots — see "Source Roots" below.
    sourceRoots.from("src/commonMain/kotlin", "src/jvmMain/kotlin")
}
```

If you do not need to change any of the configuration defaults, you can skip the `koverGate {}` call.

### Available Metrics

| Constant | Enforced by default |
|---|---|
| `CoverageMetric.LINE` | Yes |
| `CoverageMetric.BRANCH` | Yes |
| `CoverageMetric.INSTRUCTION` | Yes |
| `CoverageMetric.METHOD` | Yes |
| `CoverageMetric.CLASS` | Yes |

### Which Kover Report Is Gated

With `xmlReportTask` left blank, koverGate gates the report of the module's JVM target when Kover has one, and Kover's total `koverXmlReport` otherwise. For a JVM module or a Kotlin Multiplatform module with `jvm()`, that is `koverXmlReportJvm`. Kover names a Kotlin Multiplatform target's report after the target, so a module with `jvm("desktop")` gets `koverXmlReportDesktop`, and koverGate finds it whatever the target is called. A Kotlin Multiplatform module with more than one JVM target has no per-target JVM report in Kover, so koverGate gates the total report there. koverGate makes that choice when the task graph is built, so it does not depend on the order of the `plugins {}` entries: koverGate can come before or after Kover and the Kotlin plugin.

For a JVM module or a Kotlin Multiplatform module with only a JVM target, the two reports are the same. For a Kotlin Multiplatform module that also has an Android target, they differ: the JVM report (`koverXmlReportJvm` or `koverXmlReportDesktop`) covers only the JVM target, while `koverXmlReport` also includes the Android code and merges the tests of every target. To gate the total report, name it:

```kotlin
koverGate {
    xmlReportTask.set("koverXmlReport")
}
```

Kover measures only JVM and Android code, so neither report covers a Kotlin Multiplatform module's other targets. Code that only iOS, JS, Wasm, or native targets compile, in source sets such as `iosMain`, `jsMain`, `wasmJsMain`, or `nativeMain`, never appears in the report. It does not count toward the thresholds, and `koverGateScopedReport` skips changes to it without comment. The per-target JVM report also leaves out `androidMain`. `commonMain` code appears to the extent that the measured targets' tests reach it. Tests in `iosTest` or `jsTest` count for nothing, so shared code that only those tests exercise shows as uncovered.

### Android Projects

For Android projects, Kover generates build-variant-specific XML report tasks (`koverXmlReportDebug`, `koverXmlReportRelease`, etc.) rather than the `koverXmlReportJvm` task used by JVM modules. Set `xmlReportTask` to tell koverGate which variant to gate on:

```kotlin
koverGate {
    xmlReportTask.set("koverXmlReportDebug")
}
```

If you forget to set this and no auto-detectable task exists, the build will fail with a message listing the available `koverXmlReport*` tasks to help you choose the right name.

koverGate resolves `xmlReportTask` when the task graph is built, not while the project is being configured. Kover registers its variant tasks late in configuration, so naming one of them works without any ordering tricks. The flip side is that a misspelled name no longer fails configuration: `koverGateReport` and the other gate tasks fail with a `not found` message that lists the available `koverXmlReport*` tasks, while `koverGateDoctor` reports the problem and still succeeds.

`xmlReportTask` with a Kover Android variant task is tested on AGP 8.13.2 and on AGP 9.5.0. AGP 9.5.0 requires Gradle 9.6.0 or newer. The AGP 9 test uses AGP's built-in Kotlin, with no `org.jetbrains.kotlin.android` plugin, so if you are on AGP 9, leave that line out of the examples below. The merged-coverage scenarios have not been tested on AGP 9.

### Android: Merging Unit + Instrumented Coverage

Kover alone cannot see coverage from `androidTest/` instrumented tests — it only instruments JVM-based test tasks. AGP can produce JaCoCo coverage data for connected tests, and merging both at the execution-data level gives a complete picture: a line covered by *either* test type counts as covered.

koverGate supports this via the `xmlReportFile` property. When set, koverGate reads coverage from that file instead of auto-detecting a Kover task, and the Kover plugin becomes fully optional.

#### Scenario 1: Kover only (unit tests)

Kover instruments only JVM-based test tasks. Instrumented tests (`androidTest/`) are not included in coverage. This is the same setup shown above in [Android Projects](#android-projects):

```kotlin
plugins {
    id("com.android.library") version "8.11.2"
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlinx.kover") version "0.9.11"
    id("com.commonsware.kovergate") version "0.9.1"
}

koverGate {
    xmlReportTask.set("koverXmlReportDebug")
}
```

#### Scenario 2: Kover + AGP merged (recommended for Android libraries)

Apply Kover with `useJacoco()` so it emits JaCoCo-compatible exec data, then merge it with AGP's instrumented-test exec using a `JacocoReport` task:

```kotlin
plugins {
    id("com.android.library") version "8.11.2"
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlinx.kover") version "0.9.11"
    id("com.commonsware.kovergate") version "0.9.1"
    jacoco
}

android {
    buildTypes {
        debug {
            // Kover owns unit-test exec via useJacoco(); AGP owns instrumented-test exec.
            enableAndroidTestCoverage = true
        }
    }
}

// koverGate automatically disables Gradle jacoco plugin Test instrumentation
// when useJacoco() is detected — no manual tasks.withType<Test> block needed.
kover { useJacoco() }

val mergedCoverage = tasks.register<JacocoReport>("mergedCoverage") {
    dependsOn("testDebugUnitTest", "createDebugCoverageReport")
    executionData.setFrom(
        fileTree(layout.buildDirectory) {
            include("kover/bin-reports/testDebugUnitTest.exec")          // Kover unit-test exec
            include("outputs/code_coverage/debugAndroidTest/connected/**/*.ec") // AGP instrumented
        }
    )
    sourceDirectories.setFrom(files("src/main/java", "src/main/kotlin"))
    classDirectories.setFrom(
        fileTree(layout.buildDirectory) {
            include("**/kotlin-classes/debug/**", "**/javac/debug/**/classes/**")
            exclude("**/R.class", "**/R\$*.class", "**/BuildConfig.*")
        }
    )
    reports { xml.required.set(true) }
}

koverGate {
    // Use map {} on the TaskProvider — flatMap { it.reports.xml.outputLocation } triggers a
    // Gradle 9.5 validation error on DefaultSingleFileReport; map {} carries the same dependency.
    xmlReportFile.set(
        mergedCoverage.map { layout.buildDirectory.file("reports/jacoco/mergedCoverage/mergedCoverage.xml").get() }
    )
}
```

#### Scenario 3: AGP-only (no Kover)

When Kover is not applied at all, the Gradle `jacoco` plugin handles unit-test exec and AGP handles instrumented-test exec:

```kotlin
plugins {
    id("com.android.library") version "8.11.2"
    id("org.jetbrains.kotlin.android")
    id("com.commonsware.kovergate") version "0.9.1"
    jacoco
}

android {
    buildTypes {
        debug { enableAndroidTestCoverage = true }
    }
}

val mergedCoverage = tasks.register<JacocoReport>("mergedCoverage") {
    dependsOn("testDebugUnitTest", "createDebugCoverageReport")
    executionData.setFrom(
        fileTree(layout.buildDirectory) {
            include("jacoco/testDebugUnitTest.exec")                            // Gradle jacoco plugin
            include("outputs/code_coverage/debugAndroidTest/connected/**/*.ec") // AGP instrumented
        }
    )
    sourceDirectories.setFrom(files("src/main/java", "src/main/kotlin"))
    classDirectories.setFrom(
        fileTree(layout.buildDirectory) {
            include("**/kotlin-classes/debug/**", "**/javac/debug/**/classes/**")
            exclude("**/R.class", "**/R\$*.class", "**/BuildConfig.*")
        }
    )
    reports { xml.required.set(true) }
}

koverGate {
    xmlReportFile.set(
        mergedCoverage.map { layout.buildDirectory.file("reports/jacoco/mergedCoverage/mergedCoverage.xml").get() }
    )
}
```

Runnable reference samples for both scenarios are in [`../koverGate-samples/android-merged`](../koverGate-samples/android-merged) and [`../koverGate-samples/android-agp-only`](../koverGate-samples/android-agp-only).

### Multi-Module Projects

For multi-module builds, apply the plugin to the root project as well as each submodule. The root project does not require the Kover plugin.

**Root `build.gradle.kts`:**
```kotlin
plugins {
    id("com.commonsware.kovergate") version "0.9.1"
}
```

For an aggregate-only root, the `koverGate {}` block only exposes `prettyPrintJson` — threshold properties such as `minLineCoverage` are not
available at the root and produce a compile-time error if attempted. Coverage thresholds are enforced per leaf module (but see [Roots That Are Also the Library](#roots-that-are-also-the-library)).
If you do not need pretty-printed aggregate JSON, you can omit `koverGate {}` at the root entirely.

**Each submodule `build.gradle.kts`:**
```kotlin
plugins {
    id("org.jetbrains.kotlinx.kover") version "0.9.11"
    id("com.commonsware.kovergate") version "0.9.1"
}
```

When the root project has subprojects, koverGate registers an aggregate `koverGateReport` task at root that depends on all submodule `koverGateReport` tasks. Running:

```bash
./gradlew koverGateReport
```

runs every submodule task, then writes an aggregate `build/reports/kover/gap-report.json` at the root. The aggregate report contains a `modules` array — one `GapReport` entry per submodule — and a top-level `passed` field that is `true` only when every module passed.

**Note:** The aggregate report is only generated when all submodule tasks succeed. To run all checks even when some fail and still collect per-module JSON reports from passing modules, use `--continue`:

```bash
./gradlew koverGateReport --continue
```

Individual per-module reports remain at `<module>/build/reports/kover/gap-report.json` regardless of whether the root plugin is applied.

Each submodule can use any of the three Android scenarios — Kover-only (Scenario 1), Kover + AGP merged (Scenario 2), or AGP-only (Scenario 3). The root project behavior and aggregate report structure are the same regardless of how individual submodules produce their coverage XML.

## Running the Task

```bash
./gradlew :your-module:koverGateReport
```

The task depends on Kover's XML report task automatically; there is no need to run Kover separately first.

### Console Output

On failure, the task prints a summary to the build log and then fails:

```
Coverage gate FAILED for :your-module
  Line: 88.5% (177/200) [FAIL]  [min: 90%]  needs 3 more lines
  Branch: 91.2% (52/57) [PASS]  headroom: 2 branches
  Instruction: 89.1% (890/999) [FAIL]  [min: 90%]  needs 10 more instructions
  Method: 96.0% (48/50) [PASS]  headroom: 1 method
  Class: 100.0% (12/12) [PASS]  headroom: 12 classes

Files with gaps (most missed instructions first):
  Foo.kt  [61 cold, 8 residual]
    Lines 42, 57 uncovered
    Branches 42 (1/2) missed (1 of 2)
  Bar.kt  [19 cold]
    Line 113 uncovered
```

Every metric line carries a headroom suffix, pass or fail alike: `needs N more <unit>` for a metric short of its
threshold, `headroom: N <unit>` for the covered units separating it from the threshold, or `[not instrumented]` for a
metric with zero instrumented units (nothing to compute a distance to). A small positive headroom (`headroom: 1
method` above) is worth noticing even on a passing build — it is one unrelated commit away from failing.

### JSON Gap Report

The report is written to `<module>/build/reports/kover/gap-report.json` on every run:

```json
{
  "module": ":your-module",
  "passed": false,
  "metrics": {
    "LINE":        { "covered": 177, "total": 200, "percent": 88.5, "threshold": 90, "passed": false, "headroom": -3 },
    "INSTRUCTION": { "covered": 890, "total": 999, "percent": 89.1, "threshold": 90, "passed": false, "headroom": -10 },
    "BRANCH":      { "covered":  52, "total":  57, "percent": 91.2, "threshold": 80, "passed": true,  "headroom": 2 },
    "METHOD":      { "covered":  48, "total":  50, "percent": 96.0, "threshold": 95, "passed": true,  "headroom": 1 },
    "CLASS":       { "covered":  12, "total":  12, "percent": 100.0,"threshold": 100,"passed": true,  "headroom": 12 }
  },
  "files": [
    {
      "name": "Foo.kt",
      "package": "com/example",
      "uncoveredLines": [42, 57],
      "missedBranchLines": [{ "line": 42, "missed": 1, "total": 2 }],
      "partiallyCoveredLines": [88],
      "missedInstructionsCold": 61,
      "missedInstructionsResidual": 8,
      "gapKind": "mixed",
      "dominantGapKind": "cold"
    },
    {
      "name": "Bar.kt",
      "package": "com/example",
      "uncoveredLines": [113],
      "missedBranchLines": [],
      "partiallyCoveredLines": [],
      "missedInstructionsCold": 19,
      "missedInstructionsResidual": 0,
      "gapKind": "cold",
      "dominantGapKind": "cold"
    }
  ]
}
```

`uncoveredLines` lists only lines with **zero** covered instructions — genuinely never executed. A line that is partially covered (some instructions covered, some missed) appears in `partiallyCoveredLines` instead; its residual is frequently synthetic duplicate bytecode (inlined lambdas, coroutine state machines) that no ordinary test can close. On each `missedBranchLines` entry, `fullyInstructionCovered: true` flags a line whose instructions are all covered and only a branch arm is missed. That often means a synthetic or unreachable arm, but an `if` with no `else` shows it too and is a real gap, so try the input first. The key is absent when false.

`files` arrives ordered by missed-instruction leverage, most first: `missedInstructionsCold` (summed over `uncoveredLines`) descending, then `missedInstructionsResidual` (summed over `partiallyCoveredLines`) descending, then file name ascending. Closing a 43-instruction gap is worth more than closing a 1-instruction one, and this ordering surfaces that without requiring you to sum the line lists yourself. A file whose only gap is missed branch arms on otherwise fully-covered lines has both counts at `0` and renders as `[branch arms only]` in the console instead of a misleading `[0 cold]`. Treat the counts as a proxy for leverage, not a measure of it: they are bytecode instruction counts, not developer effort, and a single Kotlin line carrying an inlined lambda or a coroutine state machine can outweigh ten plain statements.

Each file entry also carries `gapKind`, the structural shape of its gap derived from which of `uncoveredLines` and `partiallyCoveredLines` are non-empty:

| `uncoveredLines` | `partiallyCoveredLines` | `gapKind`        |
| ---------------- | ----------------------- | ---------------- |
| non-empty        | empty                   | `cold`           |
| empty            | non-empty               | `residual`       |
| non-empty        | non-empty               | `mixed`          |
| empty            | empty                   | `branchArmsOnly` |

`dominantGapKind` names whichever of `missedInstructionsCold` or `missedInstructionsResidual` is larger (`cold` or `residual`), and is absent when the two are equal — including when both are zero. A `gapKind` of `residual` means the gap's instructions did execute, but incompletely — it does **not** mean the gap is safe to ignore: residual missed instructions still count toward the coverage metrics exactly like cold ones, so a `residual`-only or `residual`-dominant file can still fail the gate.

Each metric also carries `headroom`: the covered units separating it from `threshold` — positive when passing with room to spare, negative when short by that many, `null` when `total` is zero (nothing instrumented, so no meaningful distance to compute). It is computed against the *rounded* percentage the gate actually compares (the gate rounds to one decimal place before checking against `threshold`), so it will not always match a hand-computed `threshold × total`; a metric can sit at the rounding boundary and need one fewer (or one more) covered unit than that naive multiplication suggests.

> **Note:** Every leaf-module `gap-report.json` also carries a `source` provenance block (after `files`) recording which XML the numbers came from and whether it is stale. It is omitted from the example above for brevity — see [Report Provenance & Freshness](#report-provenance--freshness). The aggregate report carries the same block inside each entry of its `modules` array.

### Per-Line Counts

`gap-report.json` lists gap line numbers but not how many instructions or branches each line holds. To get those for the whole module, turn on `lineCountsReport` in the `koverGate {}` block, or pass `-PkoverGateLineCountsReport=true` for a one-off run (at the root of a multi-module build, this reaches every subproject). A value set in the build script wins over `-P`. `koverGateGenerateReport` then also writes `<module>/build/reports/kover/gap-line-counts.json`:

```json
{
  "module": ":your-module",
  "files": [
    {
      "name": "Foo.kt",
      "package": "com/example",
      "lines": [
        { "line": 42, "mi": 4, "ci": 0, "mb": 0, "cb": 0 },
        { "line": 57, "mi": 0, "ci": 7, "mb": 1, "cb": 1 }
      ]
    }
  ]
}
```

`mi`, `ci`, `mb` and `cb` are the line's missed instructions, covered instructions, missed branches and covered branches, as JaCoCo reports them. Zeros are written explicitly. Only gap lines (`mi > 0` or `mb > 0`) are listed, so a fully covered line never appears, and `files` is in the same order as `gap-report.json`. When the flag is off, any existing `gap-line-counts.json` is deleted, so a stale file cannot be mistaken for current data. Each module writes its own file; there is no aggregate.

This is a separate file because adding the counts to `gap-report.json` would make it roughly two to two and a half times larger on decently covered code. Scoped reports always carry the counts for their in-scope lines; see **Scoped JSON Output**.

### Roots That Are Also the Library

Some projects keep the library at the root and add subprojects for a sample app, a CLI or benchmarks, such as
`include(":app")`. For these, the root needs its own coverage gate, not just the aggregate. koverGate calls such a root
a *hybrid*: it gets the full set of leaf tasks (`koverGateGenerateReport`, `koverGateReport`, `koverGateScopedReport`,
`koverGateBump`, `koverGateDelta` and `koverGateDoctor`) for its own classes, so `koverGate {}` accepts thresholds,
`xmlReportTask` and the rest. The aggregates are registered under different names:

| Aggregate | Task | Output |
|---|---|---|
| full | `koverGateAggregateReport` | `build/reports/kover/aggregate-gap-report.json` |
| scoped | `koverGateAggregateScopedReport` | `build/reports/kover/aggregate-scoped-gap-report.json` |

The aggregate includes the root as module `":"`. `./gradlew koverGateReport`, with no project path, still gates the
root and every subproject that applies koverGate. The subprojects do not need to apply koverGate: one that doesn't just
adds nothing to the aggregate, at any nesting depth.

A root is treated as a hybrid automatically when it applies both the Kover plugin and a code plugin (`java`,
`kotlin("jvm")`, `java-library`, `org.jetbrains.kotlin.multiplatform`, `com.android.library` or
`com.android.application`) **before** `com.commonsware.kovergate`. List them in that order in `plugins {}`. A root with
Kover but no code plugin (the way Kover merges coverage from subprojects) stays an aggregate-only root. If the plugins
are applied in the wrong order, the build fails with a message saying so, instead of leaving the root's code ungated.

To override the detection, set the `koverGateRootMode` Gradle property to `auto` (the default), `aggregate` or `hybrid`,
in `gradle.properties` or as `-PkoverGateRootMode=hybrid`.

### Aggregate JSON Structure

When the root project plugin is applied, the aggregate report at `build/reports/kover/gap-report.json` (or
`aggregate-gap-report.json` for a hybrid root) wraps each submodule's `GapReport` in a `modules` array:

```json
{
  "passed": true,
  "modules": [
    {
      "module": ":core",
      "passed": true,
      "metrics": { "LINE": { "covered": 200, "total": 200, "percent": 100.0, "threshold": 100, "passed": true, "headroom": 0 } },
      "files": []
    },
    {
      "module": ":app",
      "passed": true,
      "metrics": { "LINE": { "covered": 150, "total": 150, "percent": 100.0, "threshold": 100, "passed": true, "headroom": 0 } },
      "files": []
    }
  ]
}
```

`headroom` is omitted only when a metric's `total` is zero; every other real metric carries it, as shown above, along with the `source` block noted just above this example.

## Scoped Gap Report (Changed Lines)

The `koverGateScopedReport` task filters the gap report to only the lines **changed on the current branch**, so agents and developers can triage coverage gaps without wading through pre-existing ones.

### What It Does

`koverGateScopedReport` depends on `koverGateGenerateReport` (the non-gating JSON writer) and reads its `gap-report.json`. It then diffs the working tree against the merge-base of the configured base ref and `HEAD` — capturing committed and uncommitted changes to tracked files, plus every gap line in untracked (never `git add`-ed), non-gitignored files in full — and keeps only the `uncoveredLines`, `missedBranchLines`, and `partiallyCoveredLines` entries that are in scope. The result is written to `build/reports/kover/scoped-gap-report.json`. Because it depends on the generate step rather than the gate, it always completes — even when overall coverage is below threshold.

> **Note:** Untracked, non-gitignored files are included in full — every gap line counts as in scope, since there is no prior committed version to diff against. Add a file to `.gitignore` if you need it excluded.

> **Note:** Only files in the Kover report can be in scope. In a Kotlin Multiplatform module, changes in source sets that Kover does not measure, such as `iosMain`, `jsMain`, `wasmJsMain`, or `nativeMain` (and `androidMain` when the gated report is the JVM target's), never appear in the scoped report, and no warning is logged. A `"passed": true` says nothing about those lines. See [Which Kover Report Is Gated](#which-kover-report-is-gated).

> **Note:** The base is whatever your local ref points to. A stale local `main` gives an old merge-base, and that can bring other people's already-merged changes into scope. Check `scope.mergeBase` in the report, and after fetching, pass `--base=origin/main` (or `-PkoverGateBase=origin/main`).

### Running It

**Single module** (base ref defaults to `main`):
```bash
./gradlew :your-module:koverGateScopedReport
```

**Override the base ref** for a module:
```bash
./gradlew :your-module:koverGateScopedReport --base=develop
```

**Ignore whitespace-only changes** for a module (off by default):
```bash
./gradlew :your-module:koverGateScopedReport --ignore-space-change
```

This diffs with `git diff --ignore-space-change`, so lines whose only change is the *amount* of whitespace — typically re-indentation from wrapping a block, or trailing-space edits — drop out of scope. Edits that add whitespace where there was none (such as `1+2` to `1 + 2`) still count. A file whose only changes are re-indentation falls out of scope entirely. Untracked files stay in scope in full.

**Multi-module** (use the `-PkoverGateBase` property — `--base` does not propagate across task dependencies; the same goes for `--ignore-space-change`, so use `-PkoverGateIgnoreSpaceChange=true`):
```bash
./gradlew koverGateScopedReport -PkoverGateBase=main -PkoverGateIgnoreSpaceChange=true
```

This runs every submodule's `koverGateScopedReport` task and writes an aggregate scoped report at `build/reports/kover/scoped-gap-report.json`.

> **Note:** `koverGateScopedReport` does **not** fail the build on gaps. It is a reporting task only; the build gate remains `koverGateReport`.

### Source Roots

The Kover XML names each file only by package and file name, but `git diff` names it by path. To match the two, `koverGateScopedReport` looks for each file at `<root>/<package path>/<file name>` under a list of source roots, and the first match wins. By default the roots come from the module's source sets:

- the Kotlin source sets that hold production code: `main`, and every set whose name ends in `Main` (Kotlin Multiplatform's `commonMain`, `jvmMain`, `androidMain`, and intermediate sets). When the gated report is the per-target report of a Kotlin Multiplatform JVM target (`koverXmlReportJvm`, or `koverXmlReportDesktop` for `jvm("desktop")`, whether auto-detected or named by `xmlReportTask`), only the source sets of that target's main compilation are used, so iOS, JS, and Android roots are not searched for the JVM report;
- the Java `main` source set;
- each Android variant's Java and Kotlin source directories, including build-type and flavor directories such as `src/debug/kotlin`.

Extra directories added with `srcDir(...)` are included. Test source sets are not. If none of these applies, the roots are `src/main/kotlin` and `src/main/java`.

The Kotlin roots are always searched most specific first: a source set comes before the source sets it depends on, so `jvmMain` is searched before `commonMain`, and the `actual` file wins over a same-named `expect` file. Source sets that do not depend on each other are searched alphabetically. `koverGateDoctor` lists the roots in the order they are searched.

For a layout the source sets do not describe, list the roots yourself. A non-empty `sourceRoots` **replaces** the derived roots:

```kotlin
koverGate {
    sourceRoots.from("src/commonMain/kotlin", "src/jvmMain/kotlin")
}
```

When a file in the coverage report is not found under any root, the scoped report has to leave it out. `koverGateScopedReport` then logs a warning naming up to five such files and the roots it searched:

```
KoverGate [:your-module]: 1 source file in the coverage report could not be found under the source roots, so the scoped report cannot include them:
  com/example/Shared.kt
Source roots searched: src/main/kotlin, src/main/java
If these files live in other directories, list those directories with koverGate { sourceRoots.from(...) }.
```

A file whose directories do not mirror its package (Kotlin's "omitted common package prefix" layout) cannot be matched under any root and always gets this warning. `koverGateDoctor` lists the roots the module uses.

### Scoped JSON Output

**Leaf module** (`<module>/build/reports/kover/scoped-gap-report.json`) — same shape as `gap-report.json` but `metrics` is always empty:

```json
{
  "module": ":your-module",
  "passed": false,
  "metrics": {},
  "files": [
    {
      "name": "Calculator.kt",
      "package": "com/example",
      "uncoveredLines": [12],
      "missedBranchLines": [{ "line": 15, "missed": 1, "total": 2 }],
      "partiallyCoveredLines": [18],
      "missedInstructionsCold": 4,
      "missedInstructionsResidual": 2,
      "gapKind": "mixed",
      "dominantGapKind": "cold",
      "lines": [
        { "line": 12, "mi": 4, "ci": 0, "mb": 0, "cb": 0 },
        { "line": 15, "mi": 0, "ci": 7, "mb": 1, "cb": 1 },
        { "line": 18, "mi": 2, "ci": 5, "mb": 0, "cb": 0 }
      ]
    }
  ],
  "scope": {
    "type": "branch",
    "ignoreSpaceChange": false,
    "baseRef": "main",
    "resolvedBaseRef": "refs/heads/main",
    "mergeBase": "c01e37a89407b39839ddf3de5956a39d5c6e4406"
  }
}
```

The `scope` block records what the report was filtered with. It appears only on scoped reports, never in `gap-report.json`.

- `type` — the scope filter.
- `ignoreSpaceChange` — whether whitespace-amount changes were left out.
- `baseRef` — the base exactly as configured (`--base`, `-PkoverGateBase`, or the `main` default).
- `resolvedBaseRef` — the full ref name git resolved it to, such as `refs/heads/main`, `refs/remotes/origin/main` or `refs/tags/v1`. It is `null` when the base has no single ref name: a commit SHA, `HEAD~1`, or a name that is both a branch and a tag.
- `mergeBase` — the full SHA of the merge-base of the base and `HEAD`, which is the commit the diff was taken from.

`uncoveredLines`, `missedBranchLines`, and `partiallyCoveredLines` are all filtered down to the changed-line subset the same way — a partially covered line on its own is enough to keep a file in scope and flip `passed` to `false`. `missedInstructionsCold`, `missedInstructionsResidual`, `gapKind` and `dominantGapKind` are recomputed from the in-scope lines alone, so they describe only the lines you changed and will not match the same file's values in `gap-report.json`. That difference is expected, not a sign of a stale report. They are absent only when the Kover XML has no entry for the file.

`lines` holds the instruction and branch counts for each in-scope gap line: `mi`, `ci`, `mb` and `cb` are the line's missed instructions, covered instructions, missed branches and covered branches. Zeros are written explicitly, and a fully covered line never appears. `files` is ordered by in-scope leverage, the same way as in `gap-report.json`. To get the same counts for the whole module, see **Per-Line Counts**.

- `"passed": true` when `files` is empty (no in-scope gaps).
- `"passed": false` when at least one changed line is uncovered or has a missed branch.

**Root aggregate** (`build/reports/kover/scoped-gap-report.json`) — same shape as the full aggregate:

```json
{
  "passed": false,
  "modules": [
    {
      "module": ":core",
      "passed": true,
      "metrics": {},
      "files": [],
      "scope": {
        "type": "branch",
        "ignoreSpaceChange": false,
        "baseRef": "main",
        "resolvedBaseRef": "refs/heads/main",
        "mergeBase": "c01e37a89407b39839ddf3de5956a39d5c6e4406"
      }
    },
    {
      "module": ":app",
      "passed": false,
      "metrics": {},
      "files": [
        {
          "name": "Calculator.kt",
          "package": "com/example",
          "uncoveredLines": [12],
          "missedBranchLines": []
        }
      ],
      "scope": {
        "type": "branch",
        "ignoreSpaceChange": false,
        "baseRef": "main",
        "resolvedBaseRef": "refs/heads/main",
        "mergeBase": "c01e37a89407b39839ddf3de5956a39d5c6e4406"
      }
    }
  ]
}
```

### Line-Level Delta Between Scoped Runs

Each `koverGateScopedReport` run also writes `<module>/build/reports/kover/scoped-gap-delta.json`, which says line by line how the in-scope lines moved since the previous scoped run of that module, and logs a one-line summary. There is no extra task or option, and `scoped-gap-report.json` is unchanged. A root run writes one delta per module and no aggregate.

```json
{
  "module": ":your-module",
  "baseline": "present",
  "files": [
    {
      "name": "Calculator.kt",
      "package": "com/example",
      "sourceChanged": false,
      "newlyCovered": [12],
      "stillReported": [18],
      "changed": [
        {
          "line": 15,
          "before": { "instructions": "uncovered", "missedBranches": 2, "totalBranches": 2 },
          "after": { "instructions": "partiallyCovered", "missedBranches": 1, "totalBranches": 2 }
        }
      ],
      "regressed": [],
      "newlyReported": [],
      "noLongerReported": []
    }
  ]
}
```

Each line list is sorted ascending, and every key is always written:

- `newlyCovered` — the line had a gap and now has none.
- `stillReported` — the line has a gap in the same state as before.
- `changed` — the line has a gap in both runs, in a different state. `instructions` is `uncovered`, `partiallyCovered`, or `covered` for a line whose only gap is a missed branch. `missedBranches` and `totalBranches` are 0 when the line has no missed branch.
- `regressed` — the line was covered in the previous run and now has a gap.
- `newlyReported` — the line has a gap and was in scope, but was not in the previous run's Kover data. A test did not break it, because it was not covered before either. The report does not say why Kover did not have it.
- `noLongerReported` — the line had a gap and is no longer in Kover's data.

A file appears only if it has something to report. `files` is sorted by package, then name.

`baseline` is one of three values:

- `"present"` — a previous run was compared.
- `"absent"` — there was no previous run, or its record was unreadable, and `files` is empty. Do not read this as "no change." The record lives under `build/`, so `clean` resets it.
- `"scopeChanged"` — the previous run used a different merge-base or a different `--ignore-space-change`, so its line numbers mean something else, and `files` is empty.

A file with `"sourceChanged": true` has different content than in the previous run (compared by SHA-256), or one run could not hash it. Line numbers are not comparable across a source edit, so all of its lists are empty. Run again with no further edit to that file and it is compared normally. Test-only changes do not affect this, because only files in the diff are checked.

The baseline is the previous run, not a pinned one, so re-running with no changes replaces a useful delta with one showing no movement. Read the delta after each run.

The delta is built from a state file, `scoped-line-state.json`, in the same directory. Its format is internal and may change.

## Report Provenance & Freshness

Every gap report records **where its numbers came from**, so a surprising verdict can be diagnosed at a glance instead of by trial and error.

### The `source` block

`gap-report.json` includes a `source` object:

```json
{
  "module": ":your-module",
  "passed": true,
  "metrics": {},
  "files": [],
  "source": {
    "xmlPath": "/abs/path/to/build/reports/kover/report.xml",
    "xmlModified": "2026-06-18T14:03:11Z",
    "stale": false,
    "newestBuildScriptModified": "2026-06-17T09:12:44Z",
    "rewrittenBeforeRead": false
  }
}
```

- `xmlPath` — the Kover (or JaCoCo) XML the report was computed from.
- `xmlModified` / `newestBuildScriptModified` — ISO-8601 UTC timestamps.
- `stale` — `true` when the newest build script is newer than the XML, i.e. the on-disk coverage may predate your current build configuration.
- `rewrittenBeforeRead` — `true` when some other task rewrote the XML after its declared producer finished but before the gate read it, meaning **this build's verdict may be wrong**. See [Report-contention guard](#report-contention-guard) below.

### Freshness warning

When `stale` is `true`, `koverGateGenerateReport` logs a warning (it never fails the build):

```
KoverGate: coverage report may be STALE (build-script timestamp heuristic).
  Kover XML: /abs/path/.../report.xml
  XML modified:          2026-06-18T14:03:11Z
  Build script modified: 2026-06-19T08:00:00Z
  A build script is newer than the Kover XML, so coverage may predate your current config.
  This is a timestamp heuristic, not a guarantee; re-run with --rerun-tasks to regenerate coverage.
```

This catches the case where a cached or up-to-date Kover XML predates a change to your coverage configuration (for example, adding an `excludes` filter) and would otherwise produce a confident but wrong verdict. The signal is a coarse heuristic — any build-script edit can trigger it — so it is a *warning*, never a gate failure.

> **Why always re-run?** `koverGateGenerateReport` (the cheap XML→JSON step) is intentionally **not cached** and always runs, so the freshness check is re-evaluated on every build. The gate itself (`koverGateReport`) still stays up-to-date when the JSON is unchanged, so this adds no meaningful cost.

### Producer-reuse warning

The `stale` flag above is a build-script **timestamp heuristic**: it only compares the Kover XML's modification time to your build scripts'. It cannot tell whether Gradle actually regenerated the XML this build.

koverGate adds a second, complementary signal for exactly that. When a module's `koverGateReport` gate runs (executes or fails) while Gradle serves that module's `koverXmlReport*` task **up-to-date or from cache**, koverGate logs a warning at the end of the build:

```
KoverGate freshness: the Kover XML for :app was reused (UP_TO_DATE) this build while its coverage gate ran; if the verdict looks wrong, re-run with --rerun-tasks to regenerate coverage.
```

This is the situation in which a verdict can look wrong because Gradle did not rebuild the Kover XML from fresh inputs. Like the staleness heuristic, it never fails the build — re-run with `--rerun-tasks` to force regeneration.

### Report-contention guard

The two signals above catch a report that is *old*. koverGate also detects a report that is *actively being rewritten by another task in the same build* — a real hazard if two tasks (e.g. a custom aggregation step and the gate itself) write to or read from the same XML path. This guard covers two distinct cases:

- **Before-read rewrite** — some other task overwrote the Kover XML after its declared producer finished but before `koverGateGenerateReport` read it. The gate parsed a foreign report, so **this build's verdict may be wrong**:

  ```
  KoverGate: coverage report for :app was REWRITTEN before it was read; the verdict may be wrong.
    Kover XML: /abs/path/.../report.xml
    Declared producer: :app:koverXmlReportJvm
    Producer wrote:  modified=2026-06-18T14:03:11Z size=48213
    Gate read:       modified=2026-06-18T14:03:12Z size=51900
    Some other task wrote this path after :app:koverXmlReportJvm finished; give the gate a report path nothing else writes.
  ```

  This finding is recorded in `gap-report.json` as `source.rewrittenBeforeRead`. By default it only warns; set `failOnContendedReport.set(true)` to hard-fail the build instead:

  ```kotlin
  koverGate {
      failOnContendedReport.set(true)
  }
  ```

- **After-read rewrite** — the XML changed again after the gate read it but before the build ended. The gate parsed the producer's own output, so this build's verdict is correct, but the path is contended and a future build may not be so lucky. This is console-only (it cannot reach `gap-report.json`, since it is discovered after the JSON is written) and never fails the build:

  ```
  KoverGate: coverage report for :app was rewritten after :app's gate read it; this build's verdict is unaffected, but the report path is contended.
    Kover XML: /abs/path/.../report.xml
    Gate read:  modified=2026-06-18T14:03:11Z size=48213
    Now:        modified=2026-06-18T14:03:15Z size=52010
  ```

The guard needs a known **producer task** to stamp the XML's identity the instant it finishes — this is automatic when koverGate auto-detects the Kover XML task, and available in the [`xmlReportFile`](#android-merging-unit--instrumented-coverage) override branch by also setting `xmlReportTask` to name whatever task writes that file:

```kotlin
koverGate {
    xmlReportFile.set(layout.projectDirectory.file("external/jacoco.xml"))
    xmlReportTask.set("mergeJacocoReports")
}
```

Without `xmlReportTask` set in the override branch, no producer is known, no stamp is written, and the guard falls back to after-read-only detection — see the `koverGateDoctor` output below for how to tell which mode a module is in.

### `koverGateDoctor`

For a one-command snapshot of everything that decides a verdict, run:

```bash
./gradlew :<module>:koverGateDoctor
```

It prints the configured thresholds (and which metrics are disabled), the Kover XML the gate will read, whether that XML exists and is stale, the source roots `koverGateScopedReport` searches (see [Source Roots](#source-roots); a root that does not exist is marked `(missing)`), and the packages excluded via `attributeCoverageFrom` — without running tests or failing the build:

```
KoverGate doctor for :your-module

Thresholds:
  LINE: 100% (enabled)
  BRANCH: 100% (enabled)
  INSTRUCTION: 100% (enabled)
  METHOD: 100% (enabled)
  CLASS: 100% (enabled)

Kover XML: /abs/path/.../report.xml
  exists: true
  Freshness (build-script timestamp heuristic):
    modified: 2026-06-18T14:03:11Z
    newest build script: 2026-06-17T09:12:44Z
    stale: false
  Report-contention guard: FULL

Scoped-report source roots:
  src/main/kotlin
  src/main/java (missing)

Excluded packages (attributeCoverageFrom):
  (none)
```

When no producer task is known (the `xmlReportFile` override branch with `xmlReportTask` left blank), that last line instead reads:

```
  Report-contention guard: PARTIAL (no producer task known; set xmlReportTask to restore full detection)
```

When `xmlReportTask` names a task that does not exist, the doctor still succeeds and replaces the XML details with the problem:

```
Kover XML: unresolved
  KoverGate: xmlReportTask 'koverXmlReportDebg' not found in project ':app'. Ensure the task name is correct and the Kover plugin is applied. Available koverXmlReport* tasks: koverXmlReport, koverXmlReportDebug, koverXmlReportRelease.
  Report-contention guard: FULL
```

### `koverGateBump`

To ratchet a module's coverage thresholds up as it improves, run:

```bash
./gradlew :<module>:koverGateBump
```

It reads the module's current gap report and prints the `koverGate {}` threshold lines worth changing — one
`min<Metric>Coverage.set(N)` line per metric, computed from measured coverage and annotated with its prior value — for
you to merge into your existing block:

```
# koverGate: suggested threshold updates for :your-module
# Merge these lines into your existing koverGate { } block:

  minLineCoverage.set(92)     // was 85
  minBranchCoverage.set(88)   // was 80
```

It emits only these threshold lines, never a whole `koverGate {}` block — so it can never clobber the rest of your
configuration (such as `xmlReportFile` or `attributeCoverageFrom`). It does not edit your build scripts; you paste the
lines yourself.

Each suggested threshold is `floor(coverage) - margin`, clamped to `0..100`, so the suggested gate always keeps headroom
and cannot fail against the very report that produced it. By default the task only suggests **raising** a threshold
(ratcheting up); a metric whose coverage dropped is left alone. Two options adjust this:

- `--allow-lower` also emits suggestions that **lower** a threshold. Without it, the task reports how many reductions it
  withheld, so lowering a gate stays a deliberate act.
- `--margin=<n>` subtracts `n` extra percentage points from every suggestion, trading some ratchet strictness for
  resilience against coverage jitter across compiler or dependency bumps. For example, `--margin=2` on 92% coverage
  suggests `90`.

Metrics disabled via `disabledMetrics` are skipped (the gap report omits them). The task never fails the build.

### `koverGateDelta`

To see how coverage moved **since the previous build** — not since `main`, not since any git ref, just build-to-build — run:

```bash
./gradlew :<module>:koverGateDelta
```

Every run of `koverGateGenerateReport` rotates its just-written `gap-report.json` aside to `gap-report-baseline.json` before writing the new one, so "the previous build" always means exactly that: whatever this module's coverage looked like the last time it was built, regardless of what git ref that corresponds to. `koverGateDelta` reads that baseline and the current `gap-report.json`, and writes `build/reports/kover/gap-delta.json`:

```json
{
  "module": ":your-module",
  "baseline": "present",
  "metrics": {
    "LINE": { "percentDelta": -2.2, "coveredDelta": -6, "totalDelta": 0, "headroomDelta": -6, "headroom": 1 }
  },
  "files": [
    {
      "name": "Foo.kt",
      "package": "com/example",
      "missedInstructionsColdDelta": 8,
      "missedInstructionsResidualDelta": 0,
      "uncoveredLineCountDelta": 1,
      "partiallyCoveredLineCountDelta": -1,
      "missedBranchLineCountDelta": 1,
      "status": "worsened"
    }
  ]
}
```

`baseline` is `"absent"` — never all-zeros — when there is nothing to compare against (the first build, or any build immediately after `clean`, since the baseline lives in `build/` alongside every other koverGate output). Treat `"absent"` as "no answer available," not as "no change." `metrics` and `files` are both empty in that case.

`files` lists only files whose counts moved; a file with no change at all is omitted, and a file that newly appeared or fully closed is compared against all-zero counts on the missing side. `status` is `"worsened"` or `"improved"`, judged solely by the change in total missed instructions (`missedInstructionsColdDelta + missedInstructionsResidualDelta`) — a file whose instruction sum is unchanged but whose line counts shifted (e.g. from an unrelated structural edit) is classified `"improved"`. Deltas are file-level counts only, never line numbers: a structural edit shifts every later line number in a file, so comparing line-number sets would report the whole file as simultaneously newly-covered and newly-uncovered. For line-level movement within a branch's changed lines, see `scoped-gap-delta.json` under **Scoped Gap Report (Changed Lines)**: it compares only when the scope and the file's content are unchanged, and flags a file whose source changed instead of comparing it.

Each metric also carries `headroomDelta` (the change in headroom, `current - baseline`) and `headroom` (the current build's headroom) — both `null` when either side's headroom is `null` (zero total on that side; `headroom` alone is `null` only when the *current* side is zero-total). `headroomDelta` is recomputed from each side's `covered`/`total`/`threshold`, not read from a stored field, so it works even against a baseline written by an older KoverGate. Two things to know before reading it: if `threshold` changed between the two builds, `headroomDelta` conflates that change with the coverage change — headroom is defined relative to whichever threshold was in force, so this is honest but easy to misread against `coveredDelta`; and a metric that gained instrumented units can lose headroom even while `coveredDelta` is positive, since the required covered count rises with `total`. The console summary shows the same movement inline, e.g. `INSTRUCTION: -0.1%  (headroom 9 → 1)`, or `(headroom 9, unchanged)` when `headroomDelta` is zero.

`koverGateDelta` never fails the build — it is a diagnostic alongside `koverGateBump` and `koverGateDoctor`, not a gate. It also never checks out or reads git; if you need "did I cause this regression relative to `main`," read `koverGateScopedReport`'s output, which covers only the lines your branch changed, against your own judgment of the diff, since answering that question precisely would require rebuilding `main`'s coverage from scratch.

## Cross-Module Coverage Attribution

Sometimes one module's tests exercise another module's code — the common
"acceptance / conformance / integration module tests the library" shape. By
default Kover counts those tests only against the module that *runs* them, so
the library module's gate sees its own code as uncovered.

`attributeCoverageFrom` makes the library module's gate count the other
module's coverage:

```kotlin
// library module's build.gradle.kts
koverGate {
    attributeCoverageFrom(
        ":library-conformance",
        excludePackages = listOf("com.example.conformance"),
    )
}
```

This wires Kover's cross-module aggregation so `:library-conformance`'s
coverage is merged into this module's report, and excludes the listed
packages — the conformance module's *own* classes — so they are not judged
against this module's thresholds (they have their own gate).

Notes:

- Requires the Kover plugin applied to the module declaring it.
- No dependency cycle is created even when `:library-conformance` depends on
  this module: Kover aggregation consumes coverage artifacts, not a
  compile/runtime dependency.
- Call it more than once to attribute coverage from several modules.
- `excludePackages` defaults to empty; omit it only if you want the
  contributing module's classes counted against this module's gate too.

## Excluding Classes from Coverage

Some classes should never count against a module's gate — generated code, test fixtures shipped
in `main`, or other artifacts your own tests are not meant to exercise. `excludes {}` filters them
out **before** coverage is computed, so both the pass/fail verdict and the gap report reflect only
the classes you actually want gated:

```kotlin
koverGate {
    excludes {
        classes("*.Fixture*", "com.example.generated.BuildConfig")
        packages("com.example.generated")
    }
}
```

- `classes(vararg String)` / `classes(Iterable<String>)` take one or more class-name patterns.
- `packages(vararg String)` / `packages(Iterable<String>)` exclude every class in the named
  package (and its sub-packages) — `packages("com.example.generated")` is shorthand for
  `classes("com.example.generated.*")`.

Patterns are matched against a class's fully-qualified dotted name (e.g. `com.example.Widget`),
using the same wildcard rules as Kover itself:

| Symbol | Meaning |
|---|---|
| `*` | any characters, **including dots** — crosses package boundaries |
| `?` | exactly one arbitrary character |
| `#` | any characters **except** dots — stays within one package segment |

The pattern must match the entire fully-qualified name (not just a substring).

**Copying from `kover {}`:** if you already have a `kover { reports { excludes { ... } } }` block,
you can copy its `classes(...)` and `packages(...)` lines into `koverGate { excludes { ... } }`
almost verbatim — same method names, same wildcard semantics. The one exception is
`annotatedBy(...)`: koverGate's XML-based report has no per-class annotation data, so
`annotatedBy(...)` is not supported inside `koverGate { excludes { } }`. Leave any `annotatedBy(...)`
lines in the `kover {}` block; if you accidentally paste one into `koverGate { excludes { } }`, the
build fails at script-compilation time with an "unresolved reference" error rather than silently
ignoring it.

Unlike `kover {}`'s own excludes, `koverGate`'s `excludes {}` is applied by koverGate itself while
reading the Kover XML — it does not depend on Kover's excludes surviving into the report, so it
works even under the Gradle configuration cache and even when the report comes from an external
`xmlReportFile` (see [Android: Merging Unit + Instrumented Coverage](#android-merging-unit--instrumented-coverage)).

## Teaching Your Agent to Use koverGate

koverGate ships with a ready-made skill that tells AI coding agents how to run the coverage gate, read the JSON report, and write targeted tests to close the gaps.

The skill is at [`skills/kover-gate-report/SKILL.md`](skills/kover-gate-report/SKILL.md) in this repository.

The skill also covers a temporary, scoped-only pass on a build that does not otherwise use koverGate. For a project that should stay unchanged, install the skill in your agent's user-level skills directory (for Claude Code, `~/.claude/skills/`) instead of in the project.

### Adding the Skill to Claude Code

Claude Code discovers skills placed in `.claude/skills/<skill-name>/SKILL.md` within your project. Copy the skill directory there (create `.claude/skills/` if it does not exist):

```bash
# From your project root
mkdir -p .claude/skills/kover-gate-report
cp path/to/kovergate/skills/kover-gate-report/SKILL.md .claude/skills/kover-gate-report/SKILL.md
```

Once the file is in place, the skill is available in Claude Code as:

```
/kover-gate-report
```

You can invoke it directly, or instruct Claude to run it after writing or modifying tests in a module.

### Adding the Skill to Other Agents

Any agent that supports file-based skill definitions can use the same file. Copy `skills/kover-gate-report/SKILL.md` to wherever your agent looks for skill definitions and follow that agent's conventions for invocation.

If your agent does not have a skill system, paste the contents of the file into your agent's system prompt or project instructions.

## License

[Apache License 2.0](LICENSE)

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for guidelines before submitting changes.

## Changelog

See [CHANGELOG.md](CHANGELOG.md) for a history of notable changes.
