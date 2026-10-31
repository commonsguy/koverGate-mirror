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
 * Classifies [file]'s gap by which of [FileCoverage.uncoveredLines] and [FileCoverage.partiallyCoveredLines] are
 * non-empty. Purely structural — no thresholds, no instruction counts.
 */
internal fun classifyGapKind(file: FileCoverage): GapKind =
  classifyGapKind(
    hasCold = file.uncoveredLines.isNotEmpty(),
    hasResidual = file.partiallyCoveredLines.isNotEmpty(),
  )

/**
 * Classifies a gap by whether it holds cold lines ([hasCold]) and residual lines ([hasResidual]), for callers that have
 * only a subset of a file's lines. Purely structural — no thresholds, no instruction counts.
 */
internal fun classifyGapKind(hasCold: Boolean, hasResidual: Boolean): GapKind =
  when {
    hasCold && hasResidual -> GapKind.MIXED
    hasCold -> GapKind.COLD
    hasResidual -> GapKind.RESIDUAL
    else -> GapKind.BRANCH_ARMS_ONLY
  }

/**
 * Names whichever of [FileCoverage.missedInstructionsCold] or [FileCoverage.missedInstructionsResidual] is larger for
 * [file], or `null` when the two are equal (including when both are zero, i.e. a [GapKind.BRANCH_ARMS_ONLY] gap). Never
 * returns [GapKind.MIXED] or [GapKind.BRANCH_ARMS_ONLY].
 */
internal fun classifyDominantGapKind(file: FileCoverage): GapKind? =
  classifyDominantGapKind(file.missedInstructionsCold, file.missedInstructionsResidual)

/**
 * Names whichever of [cold] or [residual] missed instructions is larger, or `null` when the two are equal. Never
 * returns [GapKind.MIXED] or [GapKind.BRANCH_ARMS_ONLY].
 */
internal fun classifyDominantGapKind(cold: Int, residual: Int): GapKind? =
  when {
    cold > residual -> GapKind.COLD
    residual > cold -> GapKind.RESIDUAL
    else -> null
  }
