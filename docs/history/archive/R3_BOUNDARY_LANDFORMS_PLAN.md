# R3 boundary-landform plan

## Objective

Turn the R2 macro baseline into an explicit causal terrain system. Plate
boundaries must produce recognizable trenches, subduction arcs, collision
plateaus, rifts with shoulders and transform scarps/pull-apart basins. The plate
graph may change land, coast and continental-margin shape; no R2 land/sea ratio
or height band is treated as immutable.

## Constraints

- Keep the final half-edge graph as the production plate source.
- Keep climate in the unified `unified-r2-climate-v3-z-latitude` core.
- Never hide a failure by deleting or relaxing an existing acceptance threshold.
- After terrain changes, rerun topology, macro distribution, climate, hydrology
  and envelope checks and record a new terrain identity.
- Run Gradle tasks serially.

## Batches

### R3-A - subduction trench and arc

Status: implemented and accepted.

- Shared production formula: `TectonicBoundary.subductionRelief`.
- Ordered landforms: incoming-slab trench, fore-arc low, volcanic-arc axis and
  continental back-arc basin.
- Both polarities are mirror-equivalent.
- `FinalGraphTectonics` uses proximity-weighted local selectivity (`BLEND_POWER`)
  so dense neighbouring edges do not erase the boundary profile.
- Terrain identity:
  `minecraft-scale-ridge-macro-20261001-r3-subduction-trench-arc-v1-final-half-edge-graph`.
- Evidence: `preview/p236-r3-subduction/report.md`.
- Acceptance task: `r3SubductionCheck`.
- Current calibration: `UPLIFT_SCALE=1.10`, `SUBDUCTION_SCALE=1.60`,
  `BLEND_POWER=8`.
- Refreshed R2 report values are listed in
  `preview/p235-r2-acceptance/report.md`; the old R2 terrain numbers are
  superseded for this revision.

### Known R3-A residual

The regional P4 build is sensitive to broad multi-boundary uplift. Raising
`BLEND_POWER` from 4 to 8 keeps the nearest boundary dominant, which reduced
the same build from over 600 seconds to about 168 seconds in the local audit;
`continentalScaleReportCheck` now completes under its original per-run timeout.

The next full-suite failure is the fixed v14 cross-region handoff fixture: its
old `(-288,512)/(-372,420)/(-368,414)` coordinates no longer form a resolvable
partition pair under the R3 terrain identity. Recalibration must use the
bounded pair-path sweep and update the fixture only after a positive handoff is
consumed by the complementary downstream partition. This is recorded as a
fixture-recalibration blocker, not handled by changing the acceptance rule.

Some legacy regional fixtures also exceed the existing `SOURCE_BUDGET` under
the new terrain. The R3-D river report therefore uses two freshly resolved land
regions and records the unresolved seed-12345 candidates instead of inflating
the planner budget.

### R3-B - collision plateau and true mountain belts

Status: implemented and accepted.

- Shared collision profile: `TectonicBoundary.collisionRelief`.
- Plateau and fold-belt families use one continuous world-coordinate style field.
- Independent plateau/flank/summit acceptance: `r3BoundaryLandformCheck`.
- Evidence: `preview/p237-r3-boundary-landforms/report.md`.

### R3-C - rifts, shoulders and transform margins

Status: implemented and accepted.

- Shared rift profile: central graben, continental shoulders and oceanic ridge.
- Shared transform profile: fault scarp plus along-strike pull-apart basin.
- Independent rift/transform acceptance: `r3BoundaryLandformCheck`.

### R3-D - belt reassembly and final macro identity

Status: R3 landform and river-distribution closure complete for the resolved
production regions. The former planner-budget debt is CLOSED (2026-10-04).

- R3-B/C terrain identity:
  `minecraft-scale-ridge-macro-20261001-r3-bc-collision-rift-transform-v1-final-half-edge-graph`.
- River report: `preview/p238-r3-river-distribution/report.md` and
  `river-distribution.png`.
- The resolved river-region set now covers THREE seeds: seed 7 / (0,256)
  53,048 covered nodes, seed 42 / (64,448) 10,957, and seed 12345 /
  (-2048,-2048) 2,569 with 456 `RIVER` cells and max discharge 208,799.
- The old record "additional seed 12345 land candidates hit `SOURCE_BUDGET`"
  is superseded rather than hidden: under the production
  `declared-subhead-marine-v1` policy the former near-origin candidates resolve
  as terminal marine snapshots (a marine node is not a land region), and the
  seed-12345 land region was re-derived by the bounded coverage matrix
  (`preview/p248-coverage-matrix/seed12345.log`) instead of relaxing any budget.
- Remaining regional limits are no longer marine: the current 3-seed x 9-point
  sample leaves 2/27 queries unresolved (`SOURCE_BUDGET`,
  `CLIMATE_UNRESOLVED`), recorded in `HYDROLOGY_REBASE_DESIGN.md` 10.3.
- The report uses a resolved production P4 snapshot, not the legacy river
  preview layer.

## Integration protocol

1. Add a bounded synthetic acceptance check for the new landform.
2. Wire the same production formula into diagnostics and runtime sampling.
3. Run envelope checks before interpreting visual output.
4. Run topology and macro distribution.
5. Run climate, hydrology and coupled checks.
6. Record failures as release blockers; adjust the implementation or calibration,
   never the acceptance threshold.

## Retired terrain scale oracle

`terrainScaleCheck` (`TerrainScaleCheck`) was removed from the blocking `check`
chain on 2026-10-03. The task remains runnable as an opt-in diagnostic; its
failures are **not** acceptance failures and must not be read as production
defects.

Its independent oracle stopped tracking the terrain source. Measured at its
reported point `(-2991.75,-2663.25)` (seed 7):

| quantity | oracle | production |
|---|---:|---:|
| nearest boundary distance | 22477 | 91.8 |
| raw boundary uplift | 0.00 | 27.29 |

The oracle measures in global coordinates and ignores the periodic world window
that `FinalGraphTectonics` wraps into local coordinates, so its distance and
uplift are both wrong. It additionally omits `continentalRelief` and the
crust-continental factor on boundary uplift, halves the detail-noise term, and
still carries pre-R3 land-gate ramps and no collision summit term. Parts of this
drift predate R3; R3's collision summit term only made it visible.

The production profile bounds remain sound: the "upper bound encloses the actual
profile" contract is carried by `macroEnvelopeCheck` (865,719 assertions), which
passes on the current terrain. The bound is looser than the stale oracle expected
(140.71 vs 94.76 analytic), not wrong.

Superseded coverage, all green on the current R3 terrain:

| retired contract group | covering check |
|---|---|
| scale contract, analytic collision/core width, permutation invariance | `geologyCheck` (98,376) |
| continuity, halos and adjacent-request seams | `coreCheck` (34,466) |
| positive bounds soundness | `macroEnvelopeCheck` (865,719) |
| subduction trench and arc | `r3SubductionCheck` (33) |
| collision plateau/summit, rift shoulders, transform scarp and pull-apart | `r3BoundaryLandformCheck` (14) |

The oracle was not extended instead: reproducing the periodic window, the
surface-process terms and the R3 landforms would have turned it into a copy of
the production code, which removes the only reason it existed.
