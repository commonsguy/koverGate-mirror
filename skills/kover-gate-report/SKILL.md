---
name: kover-gate-report
description: Run KoverGate coverage gate and fix coverage gaps after writing or modifying tests, or check only the lines a branch changed, including temporarily on a build that does not use koverGate
---

# koverGate Report Skill

After writing or modifying tests in a module, check coverage gaps and close them. For a one-off pass on a build that
does not otherwise use koverGate, see **Temporary, Scoped-Only Use**.

## Single-Module Usage

### Steps

1. **Run the coverage gate task** for the module you changed:
   ```bash
   ./gradlew :<module-name>:koverGateReport
   ```
   Replace `<module-name>` with the Gradle module path (e.g., `:app`, `:core:data`).

2. **Read the JSON gap report:**
   ```
   <module-name>/build/reports/kover/gap-report.json
   ```

3. **Interpret results:**
   - If `"passed": true` — coverage requirements are met. Done. Still check each metric's `headroom`: a small
     positive value (e.g. `headroom: 1`) means the module is one unrelated commit away from failing, and is worth
     flagging even though the gate currently passes.
   - If `"passed": false` — examine the `files` array, which arrives ordered by missed-instruction leverage (most missed instructions first), so work it top-down. Each entry lists:
     - `uncoveredLines`: line numbers with **zero** covered instructions (`ci == 0`) — genuinely never executed; write tests for these
     - `partiallyCoveredLines`: line numbers with both covered and missed instructions (`ci > 0 && mi > 0`) — mostly exercised; the residual is frequently synthetic duplicate bytecode (inlined lambdas, coroutine state machines) that no ordinary test can close. Verify against the source before writing tests
     - `missedBranchLines`: per-line `{ line, missed, total, fullyInstructionCovered }` objects for lines with partial branch coverage (`mb > 0`). A `missed`/`total` of `1/2` often marks an unreachable arm (refactor or accept); `2/2` is a genuinely untested branch (write a test). `fullyInstructionCovered: true` means every instruction on the line is covered and only a branch arm is missed — a hint the arm may be synthetic or unreachable, but an `if` with no `else` shows it too and is a real gap, so try the input first. An absent `fullyInstructionCovered` means false
     - `missedInstructionsCold`: missed instructions summed over `uncoveredLines`; `missedInstructionsResidual`: missed instructions summed over `partiallyCoveredLines`. These drive the ordering above — a higher `missedInstructionsCold` means more leverage in closing that file's cold gaps. Treat them as a proxy, not a measure: they count bytecode instructions, not effort, so one line with an inlined lambda can outweigh ten plain statements
     - `lines` is not in this report: per-line counts for the whole module are written to `gap-line-counts.json` only when `lineCountsReport` is enabled (see **Scoped Report JSON Shape**). The scoped report always has them for its in-scope lines
     - `gapKind`: `cold`, `residual`, `mixed`, or `branchArmsOnly` — the structural shape of the file's gap, derived from which of `uncoveredLines` and `partiallyCoveredLines` are non-empty. Branch on this first. `dominantGapKind` (`cold` or `residual`) names whichever instruction bucket is larger, and is absent when the two are equal (including both-zero) — treat its absence as "no bucket dominates," not as an error. A `gapKind` of `residual` is not a signal to skip the file: residual instructions still count toward the coverage metrics, so verify against the source and write a test if the gap is real

4. **Write targeted tests** to cover the identified lines and branches. Focus on:
   - The specific line numbers listed in `uncoveredLines`
   - The conditional paths at lines listed in `missedBranchLines`

5. **Re-run the task** to confirm gaps are closed:
   ```bash
   ./gradlew :<module-name>:koverGateReport
   ```
   Repeat until `"passed": true`.

## Multi-Module Usage

When `com.commonsware.kovergate` is applied to an aggregate-only root project (one with no code of its own), running
`koverGateReport` at root generates an aggregate report that merges all submodule reports. If the root is also the
library, see **Hybrid roots** below.

1. **Run the root coverage gate:**
   ```bash
   ./gradlew koverGateReport
   ```
   This runs every submodule's `koverGateReport` task, then writes the aggregate report.

2. **Read the aggregate JSON report:**
   ```
   build/reports/kover/gap-report.json
   ```
   The root report has a `modules` array — one `GapReport` per submodule — and a top-level `passed`
   field that is `true` only when every module passed.

3. **If the build failed** (a submodule failed its gate), the aggregate report is not generated.
   Check each submodule's individual report at `<module>/build/reports/kover/gap-report.json`.
   To collect results even when some modules fail, use:
   ```bash
   ./gradlew koverGateReport --continue
   ```
   Then read per-module reports from whichever modules completed successfully.

4. **Fix gaps module by module** using the same process as single-module usage above.

### Hybrid roots (the root is also the library)

When the root applies Kover and a code plugin (`java`, `kotlin("jvm")`, KMP or an Android plugin) before
`com.commonsware.kovergate`, it is a hybrid: its `koverGateReport` is a leaf gate for the root's own classes, and
`build/reports/kover/gap-report.json` is a single-module `GapReport`. Run the aggregate with:

```bash
./gradlew koverGateAggregateReport
```

and read `build/reports/kover/aggregate-gap-report.json`. The `modules` array includes the root as `":"`. Subprojects
need not apply koverGate. On any root, `./gradlew koverGateReport` (no leading `:`) still runs every subproject's gate,
because Gradle runs a task name in every project that has it; on a hybrid root, that includes the root's own leaf gate. If the build fails saying the plugins were applied after koverGate, reorder `plugins {}`, or
set `-PkoverGateRootMode=hybrid` (or `aggregate` to keep the aggregate only).

## Merged Unit + Instrumented Coverage (Android)

When a module's `koverGate {}` block sets `xmlReportFile` pointing to a `JacocoReport` merge task,
the gap report reflects coverage from **both** unit tests (`test/`) and Android instrumented tests
(`androidTest/`) combined. The exec data is merged at the JaCoCo execution-data level before the
XML is produced, so the parser sees a single unified view.

**AGP versions:** `xmlReportTask` with a Kover Android variant task is tested on AGP 8.13.2 and on AGP 9.5.0. AGP 9.5.0
requires Gradle 9.6.0 or newer. The AGP 9 test uses AGP's built-in Kotlin, with no `org.jetbrains.kotlin.android`
plugin, so on AGP 9 leave that line out of the examples below. The merged-coverage scenarios have not been tested on
AGP 9.

### Scenario 2: Kover + AGP merged (recommended for Android libraries)

Apply Kover with `useJacoco()` so it emits JaCoCo-compatible exec data, then merge with AGP's
instrumented-test exec using a `JacocoReport` task:

```kotlin
plugins {
    id("com.android.library") version "8.11.2"
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlinx.kover") version "0.9.11"
    id("com.commonsware.kovergate") version "0.9.2"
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

// KoverGate automatically disables Gradle jacoco plugin Test instrumentation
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

### Scenario 3: AGP-only (no Kover)

When Kover is not applied at all, the Gradle `jacoco` plugin handles unit-test exec and AGP handles
instrumented-test exec:

```kotlin
plugins {
    id("com.android.library") version "8.11.2"
    id("org.jetbrains.kotlin.android")
    id("com.commonsware.kovergate") version "0.9.2"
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

**Interpreting gaps in a merged report:**

- A line in `uncoveredLines` means **neither** test type covers it — not just one.
- A line in `partiallyCoveredLines` means the union of both suites covers some but not all of the line's instructions — often a synthetic duplicate mapping rather than a real gap.
- A line in `missedBranchLines` means a branch at that line is missed by the union of both suites.
- The fix may be a unit test *or* an instrumented test depending on what the code path needs:
  - Pure Kotlin/JVM logic → add a unit test in `src/test/`.
  - Code that calls Android framework APIs (`Context`, `Activity`, `View`, etc.) or requires a
    real device/emulator → add an instrumented test in `src/androidTest/`.

**Running the gate when `xmlReportFile` is set:**

`koverGateReport` infers a dependency on the `JacocoReport` merge task through the `TaskProvider`
used to wire `xmlReportFile`. Running `koverGateReport` alone is sufficient — it triggers
`mergedCoverage`, which in turn triggers `testDebugUnitTest` and `createDebugCoverageReport`
(the latter runs connected tests on the device). A connected device or emulator must be attached.

```bash
./gradlew :<module>:koverGateReport
```

**Kover optional:** when `xmlReportFile` is set, the Kover plugin need not be applied. The AGP-only
scenario (no Kover, exec from the Gradle `jacoco` plugin + AGP instrumented) is fully supported.

## Scoped Report (Changed Lines Only)

When you only need to cover the lines **you changed on the current branch**, use the scoped report instead of (or after) the full gap report. This is the fastest way for an agent to triage only the code it wrote.

### Single-Module Scoped Workflow

1. **Run the scoped report task:**
   ```bash
   ./gradlew :<module-name>:koverGateScopedReport
   ```
   This automatically runs `koverGateGenerateReport` first (which parses the Kover XML and writes the gap report JSON without gating the build), then filters its output to only the lines changed on the current branch relative to `main`. Committed and uncommitted changes to tracked files are included, and so is every gap line in untracked (never `git add`-ed), non-gitignored files. Because it does not depend on `koverGateReport`, it always runs — even when coverage is below threshold.

2. **Read the scoped JSON report:**
   ```
   <module-name>/build/reports/kover/scoped-gap-report.json
   ```
   Same shape as `gap-report.json` but `metrics` is empty and `files` contains only entries where at least one changed line is uncovered or has a missed branch. Each entry also carries `lines` with per-line counts, and its instruction counts and `gapKind` cover only the in-scope lines (see **Scoped Report JSON Shape**).

3. **Interpret results:**
   - `"passed": true` — no in-scope gaps. The lines you changed are fully covered.
   - `"passed": false` — examine `files` as usual; only in-scope lines appear.

4. **Write targeted tests** for the listed lines, re-run, and repeat until `passed: true`.

> **Note:** `koverGateScopedReport` is a reporting task that does not fail the build on gaps. Because it depends on `koverGateGenerateReport` (not on `koverGateReport`), it always completes — even when overall coverage is below threshold. The build gate remains `koverGateReport`.

**Kotlin Multiplatform: only JVM and Android code is measured.** Kover never reports code that only iOS, JS, Wasm, or native targets compile (`iosMain`, `jsMain`, `wasmJsMain`, `nativeMain`, and similar). It also leaves out `androidMain` when the gated report is the JVM target's (`koverXmlReportJvm`, `koverXmlReportDesktop`). Changes there never appear in the scoped report, and no warning is logged, so `"passed": true` says nothing about them. Do not write tests to close gaps the report cannot show, and do not count `iosTest` or `jsTest` tests as coverage. If the branch changed such source sets, tell the user that their changes were not coverage-checked. `commonMain` code is measured only through the JVM (or Android) tests that reach it.

**An empty scoped report is not proof that your lines are covered.** To match a coverage-report file to a changed path, the task looks for `<root>/<package path>/<file name>` under the module's source roots. By default those come from its source sets: production Kotlin source sets (`main`, `*Main`), the Java `main` source set, and Android variant directories. For a Kotlin Multiplatform module whose gated report is a single JVM target's (such as `koverXmlReportJvm` or `koverXmlReportDesktop`), the Kotlin roots are only that target's main-compilation source sets. The Kotlin roots are searched most specific first (`jvmMain` before `commonMain`), so an `actual` file wins over a same-named `expect` file, and the doctor lists them in that order. A file it cannot find is left out of the scoped report. When that happens it logs a warning starting `KoverGate [<module>]: N source file(s) in the coverage report could not be found under the source roots`. If you see that warning, or `"files": []` when you know you changed uncovered code:

1. Run `./gradlew :<module-name>:koverGateDoctor` and read its `Scoped-report source roots:` block. Roots marked `(missing)` do not exist.
2. If your sources live elsewhere, set the roots explicitly. A non-empty `sourceRoots` **replaces** the derived roots, so list every production root:
   ```kotlin
   koverGate {
       sourceRoots.from("src/commonMain/kotlin", "src/jvmMain/kotlin")
   }
   ```
3. A file whose directories do not mirror its package (Kotlin's "omitted common package prefix" layout) cannot be matched under any root. Fall back to the full `gap-report.json` for that file.

**Override the base ref** if your branch diverges from something other than `main`:
```bash
./gradlew :<module-name>:koverGateScopedReport --base=develop
```

**Ignore whitespace-only changes** (off by default): pass `--ignore-space-change` when your branch re-indents existing code, such as wrapping a block, so pre-existing gaps on re-indented lines do not show up as yours:
```bash
./gradlew :<module-name>:koverGateScopedReport --ignore-space-change
```
This drops lines whose only change is the amount of whitespace. Edits that add whitespace where there was none (`1+2` to `1 + 2`) still count.

### Multi-Module Scoped Workflow

```bash
./gradlew koverGateScopedReport -PkoverGateBase=main
```

Running at the root runs every submodule's `koverGateScopedReport` task (each diffs against the given base), then writes an aggregate scoped report:
```
build/reports/kover/scoped-gap-report.json
```
For a hybrid root, run `koverGateAggregateScopedReport` instead and read `aggregate-scoped-gap-report.json`; the root's
own `scoped-gap-report.json` is then a single-module report.

The aggregate is an `AggregateGapReport` with a `modules` array — one `GapReport` per submodule — and a top-level `passed` that is `true` only when every module has no in-scope gaps.

Use `-PkoverGateBase=<ref>` (not `--base`) for multi-module runs — `--base` is a per-task option and does not propagate to dependency tasks. The same applies to `--ignore-space-change`: use `-PkoverGateIgnoreSpaceChange=true` at the root.

### Scoped Report JSON Shape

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

The `scope` block records what the report was filtered with; it appears only on scoped reports:

- `type` and `ignoreSpaceChange` — the scope filter, and whether whitespace-amount changes were left out.
- `baseRef` — the base exactly as configured.
- `resolvedBaseRef` — the full ref name git resolved it to (such as `refs/heads/main`), or `null` for a commit SHA, `HEAD~1`, or a name that is both a branch and a tag.
- `mergeBase` — the full SHA of the commit the diff was taken from.

If the in-scope results look too broad (lines you did not touch) or too narrow, check `baseRef`, `resolvedBaseRef` and `mergeBase` first. A stale local `main` gives an old merge-base, and `resolvedBaseRef` may show that the name meant a different ref than you expected. After fetching, re-run with `--base=origin/main` (single module) or `-PkoverGateBase=origin/main` (multi-module).

Only `uncoveredLines`, `missedBranchLines`, and `partiallyCoveredLines` entries that fall on a changed line appear — a partially covered line on its own is enough to keep a file in the scoped report. Lines that were already uncovered (or partially covered) before your branch are excluded. `missedInstructionsCold`, `missedInstructionsResidual`, `gapKind` and `dominantGapKind` are recomputed from the in-scope lines alone, so they describe only the lines you changed and will **not** match the same file's values in `gap-report.json`. That difference is expected; it is not a sign of a stale report, so do not re-run to "fix" it. Triage from the scoped report without cross-referencing `gap-report.json`. They are absent only when the Kover XML has no entry for the file.

`lines` holds `mi`, `ci`, `mb` and `cb` (missed and covered instructions, missed and covered branches) for each in-scope gap line, with zeros written explicitly. `files` arrives ordered by in-scope leverage, so work it top-down. A `gapKind` of `residual` is still not a reason to skip a file.

If you need the same per-line counts for the whole module (for example, to judge a gap outside your changes), ask the user to enable `lineCountsReport` in `koverGate {}` or run with `-PkoverGateLineCountsReport=true`, then read `<module-name>/build/reports/kover/gap-line-counts.json` (gap lines only; deleted whenever the flag is off).

> **Note:** Untracked files (brand-new files not yet staged) are scoped in automatically — every gap line in an untracked, non-gitignored file counts as in scope, no staging required.

### Line-Level Delta Between Scoped Runs

Each scoped run also writes `<module-name>/build/reports/kover/scoped-gap-delta.json`, comparing the in-scope lines with the previous scoped run, and logs a one-line summary. The next run overwrites it, so read it after each run. The baseline is always the previous run, so an unchanged re-run replaces a useful delta with one showing no movement.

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
      "changed": [{ "line": 15, "before": { "instructions": "uncovered", "missedBranches": 2, "totalBranches": 2 }, "after": { "instructions": "partiallyCovered", "missedBranches": 1, "totalBranches": 2 } }],
      "regressed": [],
      "newlyReported": [],
      "noLongerReported": []
    }
  ]
}
```

Read `baseline` first. `"absent"` means there was nothing to compare (first run, a run after `clean`, or an unreadable record), not "no change". `"scopeChanged"` means the merge-base or `--ignore-space-change` differs from the previous run, so lines were not compared. Neither lists any files.

For `"present"`, look at the lists in this order:

- `regressed` first: the line was covered in the previous run and has a gap now. Find out what you changed.
- `newlyReported`: the line has a gap but was not in the previous run's Kover data, so a test did not break it. Triage it like any other gap, and do not assert a cause.
- `newlyCovered`, `stillReported` and `changed` show your progress. `changed` has `before` and `after` per line.
- `noLongerReported`: the line had a gap and is no longer in Kover's data.

`"sourceChanged": true` means the file's content differs from the previous run (or one side could not be hashed), so its lines are not comparable and its lists are empty. Run again without editing that file and it compares normally. Editing only tests does not trigger this.

## Temporary, Scoped-Only Use

Use this workflow for a one-off pass on a build that does not otherwise use koverGate: add it to one module, find the
gaps in the lines the branch changed, close the practical ones with tests, then remove the setup so only test changes
remain. The fields in the report are explained under **Single-Module Usage** and **Scoped Report JSON Shape**, and the delta under **Line-Level Delta Between Scoped Runs**.

### 1. Set up

Before editing anything, run `git status` and note what the base ref should be. Any uncommitted changes already there
are the user's, and they must survive the cleanup in step 7.

Add the two plugins to the target module's `build.gradle.kts`:

```kotlin
plugins {
    id("org.jetbrains.kotlinx.kover") version "0.9.11"
    id("com.commonsware.kovergate") version "0.9.2"
}
```

Do not set thresholds. They have no effect on the scoped report.

On Android, also choose one variant (this needs koverGate 0.8.0 or later). Without it, the total `koverXmlReport` runs
every variant's unit tests, which can double the run time:

```kotlin
koverGate {
    xmlReportTask.set("koverXmlReportDebug")
}
```

On a Kotlin Multiplatform module with an Android target, the default report is the JVM target's own report, which covers
only the JVM target: `koverXmlReportJvm` for `jvm()`, or `koverXmlReportDesktop` for `jvm("desktop")` (Kover names it
after the target). To include the Android code and the tests of every target, add
`xmlReportTask.set("koverXmlReport")` (the total report). A module with more than one JVM target gets the total report.
Plugin order in `plugins {}` does not affect this default. Changes in non-JVM source sets (`iosMain`, `jsMain`, and the
like) are never checked. See the Kotlin Multiplatform note under **Single-Module Scoped Workflow**, and list those files
in your step 6 report as not coverage-checked.

koverGate is on both the Gradle Plugin Portal and Maven Central. If it will not resolve in a restricted build, adding
`mavenCentral()` to `pluginManagement { repositories { } }` in `settings.gradle.kts` may be enough. That is one more
edit to reverse in step 7.

### 2. Run only the scoped report

```bash
git fetch origin
./gradlew :<module-name>:koverGateScopedReport --base=origin/main
```

Then read `<module-name>/build/reports/kover/scoped-gap-report.json`.

An empty `files` array does not prove the changed lines are covered. Check the console for the `could not be found under
the source roots` warning, and see the empty-report note under **Single-Module Scoped Workflow**. Releases up to 0.9.1
search only `src/main/kotlin` and `src/main/java`, and they print no warning. On those releases, a Kotlin Multiplatform
module always gets an empty scoped report. They also lack `koverGate { sourceRoots }`, so add the roots to the task
instead, which is one more edit to reverse in step 7:

```kotlin
tasks.named<com.commonsware.kovergate.KoverGateScopedReportTask>("koverGateScopedReport") {
    sourceRoots.from("src/commonMain/kotlin", "src/jvmMain/kotlin")
}
```

Never run `koverGateReport` or `koverGateBump`, because this pass does not adopt a threshold. The scoped report does not
fail the build on gaps.

Each run executes the module's tests, which can take minutes on a large module, so write several tests between runs.

### 3. Check the base

The diff is taken from the merge-base of the base ref and `HEAD`, not from the tip of the base ref, and it includes
uncommitted changes and untracked files.

On the first run, confirm that `scope.mergeBase` is the commit you expect. If the results look wrong, see the guidance
on `baseRef`, `resolvedBaseRef` and `mergeBase` under **Scoped Report JSON Shape**. If the branch re-indents existing
code, add `--ignore-space-change` so those lines stay out of scope.

### 4. Compare runs with the delta

Read `scoped-gap-delta.json` after each run, since the next run overwrites it. See **Line-Level Delta Between Scoped Runs** for how to read it. The first run reports `"baseline": "absent"`, and each later run compares with the one before it.

- Lines move between lists as tests reach them. For example, an `if` that was in `uncoveredLines` can move to
  `partiallyCoveredLines` and `missedBranchLines` once a test takes one of its arms, which the delta lists under
  `changed`.
- A rising count is not by itself a regression. Only `regressed` lines were covered before. Lines can also appear for
  the first time once a test reaches nearby code, such as a Compose item-content lambda. These are `newlyReported`,
  which tests did not break: triage them like any other gap.
- If a file shows `sourceChanged`, run again before relying on its lines.

### 5. Judge residuals against the source

Read the source line before deciding a gap is synthetic:

- **A `@Composable` function's signature line, partially covered with some branches missed** (such as `3/6`), is
  probably the Compose compiler's `$changed`/`$default` skipping logic. Treat it as synthetic if a test calls the
  composable and the lines in its body are covered. `fullyInstructionCovered` will not flag these, because the line also
  has missed instructions.
- **The same signature line in `uncoveredLines`** means the composable was never called. That is a real gap.
- **An `if` with no `else`** can report `1/2` with `fullyInstructionCovered: true`, because the false arm has no
  instructions of its own. A test that takes the false arm closes it.
- **A `?:` or `?.` reporting `1/2`** is a real untested null case if the value can be null, so try the null input before
  calling it an artifact.

### 6. Stop on dispositions, not on `passed`

The scoped report has no way to accept a gap, and synthetic residuals can keep `passed` at `false` however good the
tests are. So for this workflow, ignore "repeat until `passed: true`". Stop when every remaining line has a recorded
disposition, such as `covered`, `synthetic` or `not practical`, and report those dispositions to the user.

### 7. Remove the setup

1. Reverse each edit: the plugins, any `koverGate {}` block, and any settings or version catalog change. If a file also
   holds other uncommitted work, remove only your lines. Do not run a blanket `git checkout` on it.
2. For each build file you edited that had no other uncommitted work, confirm that `git diff HEAD -- <file>` shows
   nothing. For one that did, confirm the diff shows only that work.
3. Search those files for `kover` and confirm that nothing matches.
4. Run `git status`. Apart from the changes noted in step 1, it should show only test changes, since the reports live
   under `build/`.

Do not leave any of the temporary edits in a commit.

## Notes

- Adjust thresholds in your module's `build.gradle.kts` via the `koverGate {}` block if 100% is not the right target for a specific metric.
- Disable metrics that don't apply with `disabledMetrics.set(setOf(CoverageMetric.BRANCH))`.
- The JSON report is always written (even on pass) at `build/reports/kover/gap-report.json` for each leaf module and
  for a hybrid root.
- The aggregate report at root (`gap-report.json` on an aggregate-only root, `aggregate-gap-report.json` on a hybrid
  root) is only written when all submodule tasks succeed.
- If generated code, test fixtures shipped in `main`, or other classes you don't intend to gate show up
  as uncovered in the report, don't write tests for them — exclude them instead with `koverGate { excludes { classes(...); packages(...) } }`. This filters those classes out before coverage is computed, so
  they never appear in the gap report or affect the pass/fail verdict. See **Excluding Classes from
  Coverage** in the README for wildcard syntax and the `annotatedBy` limitation.

## Attributed coverage (cross-module)

When a module declares `koverGate { attributeCoverageFrom(":other", ...) }`, its gap report already reflects
`:other`'s tests merged in, and `:other`'s own classes are excluded from this module's report. So a remaining
gap means *neither* this module's own tests *nor* the attributed module's tests cover that line. Close it by
adding a test in whichever module is the natural home for exercising that code path — often the conformance /
acceptance module, not the library module itself.

## Diagnosing a Wrong or Stale Result

If a gate result looks wrong — for example, it reports lines uncovered that your tests clearly exercise, or a
package you excluded still appears — suspect a **stale** Kover XML before writing new tests.

1. **Check the `source` block** in `gap-report.json`. If `"stale": true`, the XML the report was computed from
   predates your build configuration. If `"rewrittenBeforeRead": true`, another task overwrote the XML after its
   producer finished but before the gate read it, so the gate parsed a foreign report — do not trust the verdict.
   Find and fix the task writing to the same path (set `failOnContendedReport.set(true)` in `koverGate {}` to make
   this fail the build). See **Report-contention guard** in the README.

2. **Run the doctor** for a full snapshot of what the gate will read:
   ```bash
   ./gradlew :<module>:koverGateDoctor
   ```
   It prints the thresholds, the Kover XML path, whether that XML exists and is `stale`, the scoped report's source
   roots (missing ones marked `(missing)`), and the excluded packages — without running tests or failing the build.

3. **If the report is stale, regenerate coverage** before drawing conclusions:
   ```bash
   ./gradlew :<module>:koverGateReport --rerun-tasks
   ```
   Then re-read the gap report. Only write new tests once the report is fresh — otherwise you may be chasing a
   phantom gap that fresh coverage already closes.

4. **If a `koverXmlReport*` task fails after the tests ran** with `KoverFreshnessService$Inject_ cannot be cast to
   ... KoverFreshnessService`, you are on koverGate 0.8.1 or earlier with sibling subprojects that load the plugin in
   different classloaders (typically versioned `plugins {}` entries in each subproject, with different plugin sets).
   Upgrade, or declare Kover and koverGate with `apply false` in the root's `plugins {}` and drop the versions in the
   subprojects. `koverGateDoctor` passes in this state, because it never touches the service.

## Upgrade Guides

Historical migration notes, oldest first. Each guide is self-contained — jump to the one matching the version
you are coming from.

### Adding Root Project Support (0.1.3 → 0.2.0)

Prior to 0.2.0, KoverGate only supported leaf modules and produced no aggregate report at root.

To enable the aggregate report for an existing multi-module project:

1. **Bump the plugin version** in all modules from `0.1.3` to `0.2.0`.

2. **Apply the plugin to the root project.** Add to your root `build.gradle.kts`:
   ```kotlin
   plugins {
       id("com.commonsware.kovergate") version "0.2.0"
   }
   ```
   The root project does **not** need `org.jetbrains.kotlinx.kover` applied.

3. **Run `./gradlew koverGateReport`** from the project root to verify the aggregate report is
   generated at `build/reports/kover/gap-report.json`.

### Scoped Report and JaCoCo Support (0.2.0 → 0.3.0-alpha01)

0.3.0-alpha01 adds two new features. No breaking changes; existing configuration continues to work without modification.

#### New: `koverGateScopedReport` task

Available automatically on every module that already applies `com.commonsware.kovergate`. No configuration required to start using it:

```bash
./gradlew :<module>:koverGateScopedReport
```

See the **Scoped Report** section above for full usage.

#### New: `xmlReportFile` DSL property

Allows gating on an externally produced JaCoCo XML report (e.g. from a `JacocoReport` merge task) instead of a Kover-generated report. When set, the Kover plugin is optional. See **Merged Unit + Instrumented Coverage (Android)** above for setup.

To upgrade: bump the plugin version to `0.3.0-alpha01` in every module and the root project (if applicable). No other changes are required unless you want to opt in to the new features.

### Split Generate/Gate Tasks (0.3.0-alpha01 → 0.3.0)

0.3.0 adds two behaviour changes that improve developer experience. No breaking changes; existing configuration continues to work without modification.

#### New: `koverGateGenerateReport` task

Leaf modules now expose a `koverGateGenerateReport` task that parses the Kover XML and writes the gap report JSON **without failing the build**. The existing `koverGateReport` task is now a thin gate that reads the JSON produced by `koverGateGenerateReport` and fails the build only when `passed == false`.

The `koverGateGenerateReport` task name is the one to reference in your own task wiring if you need the JSON without triggering the gate (for example, when passing it to an external reporting tool).

#### Changed: `koverGateScopedReport` dependency

`koverGateScopedReport` now depends on `koverGateGenerateReport` (the pure JSON writer) instead of `koverGateReport` (the gate). This means running `koverGateScopedReport` **always succeeds** — even when overall coverage is below threshold — without needing `--continue`.

#### New: Auto-disable of Gradle jacoco instrumentation

When `kover { useJacoco() }` is detected, KoverGate now automatically disables the Gradle `jacoco` plugin's instrumentation on `Test` tasks. The manual workaround block previously shown in the Scenario 2 setup is no longer required:

```kotlin
// No longer needed in 0.3.0+:
// tasks.withType<Test>().configureEach {
//     extensions.getByType(JacocoTaskExtension::class.java).isEnabled = false
// }
```

To upgrade: bump the plugin version to `0.3.0` in every module and the root project (if applicable). No other changes are required.

### Per-Line Branch Ratios, Doctor & Freshness (0.3.0 → 0.4.0)

0.4.0 adds two diagnostics and makes one **breaking** change to the gap report JSON.

#### Breaking (JSON): `missedBranchLines` is now an array of objects

`missedBranchLines` — in both `gap-report.json` and `scoped-gap-report.json` — changed from an array of bare line numbers to an array of `{ line, missed, total }` objects.

Before (0.3.0 and earlier):

```json
"missedBranchLines": [42]
```

After (0.4.0):

```json
"missedBranchLines": [{ "line": 42, "missed": 1, "total": 2 }]
```

The extra detail lets you triage at a glance: a `missed`/`total` of `1/2` usually marks one unreachable branch arm (refactor or accept), while `2/2` is a genuinely untested branch (write a test). **Any agent or script that parsed the old integer array must be updated** to read the `line` field of each object.

#### New: `koverGateDoctor` task

Leaf modules expose a `koverGateDoctor` task that prints, in one place, the configured thresholds (and which metrics are disabled), the Kover XML the gate will read, whether that XML exists and is stale, and the packages excluded via `attributeCoverageFrom` — without running tests or failing the build:

```bash
./gradlew :<module>:koverGateDoctor
```

Use it as a first step when a verdict looks wrong. See **Diagnosing a Wrong or Stale Result** above.

#### New: report provenance and staleness warning

`gap-report.json` now carries a `source` block recording the XML path the numbers came from, its last-modified time, the newest build-script modification time, and a `stale` flag. When the XML predates the module's build scripts, `koverGateGenerateReport` logs a freshness warning (it never fails the build) so a stale report cannot quietly produce a confident-but-wrong verdict.

To upgrade: bump the plugin version to `0.4.0` in every module and the root project (if applicable). The only required change is on the consumer side, if anything you maintain parses `missedBranchLines` from the JSON.

### Root Extension and Producer-Reuse Freshness Warning (0.4.0 → 0.5.0)

#### Breaking: minimal `koverGate {}` at aggregate roots

Aggregate root projects now receive a minimal `RootCoverageGateExtension`. If you previously had threshold properties
(`minLineCoverage`, etc.) in `koverGate {}` at the root, they were silently ignored; now they produce a compile error.
Remove them from the root `koverGate {}` block — thresholds are enforced per leaf module only.

#### New: freshness refinements

Two refinements to staleness reporting:

- The build-script staleness check is now explicitly labeled a **build-script timestamp heuristic** in both the `koverGateGenerateReport` warning and `koverGateDoctor` output. It compares the Kover XML's mtime to your build scripts' mtimes — a coarse proxy, not a guarantee.
- A new **producer-reuse warning** fires when a module's `koverGateReport` gate runs (executes or fails) while Gradle served that module's `koverXmlReport*` task up-to-date or from cache. It is logged at build completion: `KoverGate freshness: the Kover XML for <module> was reused (UP_TO_DATE/FROM_CACHE) this build while its coverage gate ran; ... re-run with --rerun-tasks ...`. This catches the case where a verdict looks wrong because Gradle did not regenerate the Kover XML. Like the other freshness signals, it never fails the build.

To upgrade: bump the plugin version to `0.5.0` in every module and the root project (if applicable). No action is
needed for the freshness signals; both are diagnostic-only. If you had threshold properties in a root `koverGate {}`
block, remove them.

### No Migration Needed (0.5.0 → 0.8.0)

0.6.0, 0.7.0 and 0.8.0 only add features (documented in the sections above) and fixes; existing configuration keeps
working. Bump the plugin version in every module and the root project (if applicable). One thing a parser may notice:
since 0.7.0, the `files` array in `gap-report.json` is sorted by missed instructions (most first) instead of parse
order.

### Hybrid Roots and `koverGateRootMode` (0.8.0 → 0.8.1)

A root project with subprojects that is also the library now gets a leaf gate for its own classes.

- **Detection:** a root that applies Kover and one of `java`, `org.jetbrains.kotlin.multiplatform`,
  `com.android.library` or `com.android.application` before `com.commonsware.kovergate` is a hybrid. Under the old
  behavior it was aggregate-only.
- **Changed:** for such a root, `koverGateReport` now gates the root's own classes, `build/reports/kover/gap-report.json`
  is a `GapReport` rather than an `AggregateGapReport`, and `koverGate {}` uses the full extension (thresholds apply).
  The aggregate moves to `koverGateAggregateReport` (`aggregate-gap-report.json`) and
  `koverGateAggregateScopedReport` (`aggregate-scoped-gap-report.json`).
- **Escape hatch:** `-PkoverGateRootMode=aggregate` (or in `gradle.properties`) restores the old behavior. `hybrid`
  forces the new one when detection is wrong, and `auto` is the default.
- **Plugin order:** if Kover and a code plugin come after koverGate under `auto`, the build fails with a message to
  reorder them or set the property.
- **Parsers:** anything that reads the root's `gap-report.json` as an aggregate must read `aggregate-gap-report.json`.

To upgrade: bump the plugin version to `0.8.1` in every module and the root project (if applicable). Aggregate-only
roots and leaf modules need no other changes; for a hybrid root, point any aggregate tooling at the new task and file
names, or set `koverGateRootMode=aggregate`.

## Ratcheting Thresholds Up (`koverGateBump`)

After you close gaps and a module's coverage rises above its configured thresholds, lock the gains in by raising the
thresholds. The `koverGateBump` task does the arithmetic for you:

```bash
./gradlew :<module-name>:koverGateBump
```

It reads the module's current `gap-report.json` and prints the `min<Metric>Coverage.set(N)` lines to merge into the
module's existing `koverGate {}` block — one per metric whose threshold should change, each annotated with its prior
value. Interpreting and using the output:

- Each suggestion is `floor(coverage) - margin`, clamped to `0..100`. By default the task only suggests **raising**
  thresholds; a metric whose coverage fell is left untouched.
- Paste only the printed `min<Metric>Coverage.set(N)` lines into the existing block. The task never emits a whole
  `koverGate {}` block and never edits build scripts, so it cannot disturb other settings (e.g. `xmlReportFile`,
  `attributeCoverageFrom`).
- Pass `--allow-lower` to also emit suggestions that lower a threshold (use deliberately — this relaxes the gate).
- Pass `--margin=<n>` to leave `n` percentage points of headroom below measured coverage, reducing flakiness from
  coverage jitter.
- Metrics disabled via `disabledMetrics` are omitted from the report and therefore never suggested.

This task never fails the build; it only prints suggestions.

## Coverage Movement Since the Previous Build (`koverGateDelta`)

To answer "did my last edit make coverage better or worse," without checking out `main` or diffing git refs, run:

```bash
./gradlew :<module-name>:koverGateDelta
```

`koverGateGenerateReport` rotates its own just-written `gap-report.json` aside to `gap-report-baseline.json` before writing the new one, on every build — so "the baseline" always means the previous build's report, not a git ref. `koverGateDelta` reads that baseline plus the current `gap-report.json` and writes `build/reports/kover/gap-delta.json`.

Reading `baseline` first matters more than reading anything else in the file:

- `"baseline": "absent"` means **no answer is available** — the first build, or any build immediately after `clean` (the baseline lives under `build/`, so it does not survive one). Do not read `"absent"` as "no change"; `metrics` and `files` are both empty in this case because there is nothing to compare against.
- `"baseline": "present"` means a real comparison happened. `metrics` carries one entry per metric present in both reports (`percentDelta`, `coveredDelta`, `totalDelta`, `headroomDelta`, `headroom`); `files` carries one entry per file whose counts moved, each with `status: "worsened"` or `"improved"` judged solely by the change in total missed instructions.

A malformed leftover baseline file is treated the same as a missing one (`"absent"`) rather than failing the build.

Read `headroom` even on a passing metric: a small positive value is a standing risk worth reporting, since it means the module is one unrelated commit away from failing its gate. `headroomDelta` shows which direction that risk is moving; if it dropped sharply while `coveredDelta` looks fine, check whether `threshold` changed between the two builds — `headroomDelta` conflates a threshold change with a coverage change.

`koverGateDelta` compares build-to-build, not against `main` or any other git ref — that would require rebuilding `main`'s coverage from scratch, which this task deliberately does not do. It never fails the build, same as `koverGateBump` and `koverGateDoctor`.
