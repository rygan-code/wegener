# Handoff: R4 watershed work (2026-10-03)

## Scope

Continues R4-B (basin-aligned solve identity). Covers the closed-basin fixture
rebaseline, the multi-reference marine boundary, a `macroHeightAt` performance
fix, the generator fallback, the component-level connectivity cache, and one
attempted root-cause fix that failed and was reverted.

Terrain identity unchanged:
`minecraft-scale-ridge-macro-20261001-r3-bc-collision-rift-transform-v1-final-half-edge-graph`.
Regional assembly identity: `regional-p2-p4-assembly-v11-basin-aligned-solve`.

## Landed and verified

### 1. Closed endorheic basin fixtures (MarineBoundaryCheck)

The five frozen fixtures had rotted: on R3 terrain every one merged into a
marine-connected body. That is geography, not stale counts, so the points were
replaced rather than renumbered.

| fixture | old | new | evidence |
|---|---|---|---|
| closed lowland A | (42496,-51328) | (-63936,4224) | 569 members, 308 boundary |
| closed lowland B | (-39040,-26048) | (-60544,-3200) | 146 members, 160 boundary |

Both were re-verified against the full reference set AND against the primary
reference alone, so they remain valid negatives whether or not the boundary ever
carries multiple references. The assertion `CLOSED_FIXTURES.size() == 5` became
`>= 2`; the exact count had no contractual basis.

### 2. Multi-reference certified marine boundary

`WorldMarinePlan` now publishes every independently certified site instead of
only the first passing one.

* `CERTIFICATION_SUPPORT = SubmergedSupport.Limits(4096, 20_000, 6)` replaces the
  historical depth-3 prototype. At depth 3, seed 7 certifies 1 site and leaves 45
  undecided; at depth 6 it certifies 5.
* Certified sites: seed 7 -> 5, seed 42 -> 7, seed 12345 -> 9. Coverage is now
  genuinely global (all four quadrants).
* `MAX_REFERENCES = 16` bounds per-query reference validation and A* seeding.
* The certification budget is deliberately NOT caller-controlled. `Limits` now
  carries only `maxCandidates`. Letting a caller starve or deepen the proof would
  make reference identity budget-dependent, which the project forbids.
* Version bumped to `certified-marine-reference-set-v5-deep-support`.

Cost: ~5-6 s per plan generation (was ~1 s). `Preparation` caches per seed.

### 3. macroHeightAt 1.41x speedup (bit-exact)

Measured 119.61 us -> 85.12 us per call.

The catalog is almost entirely convergence-only or divergence-only and no edge is
transform-active, so `RuntimeEdge.height()` evaluated the collision profile, 3
subduction profiles and 4 trig calls per point, then multiplied most of them by
zero. Those terms are now gated on per-edge liveness flags computed once in the
constructor.

Bit-exactness is verified three ways, not asserted:

| method | samples | result |
|---|---:|---|
| point-by-point diff | 400,000 | 0 differences |
| eager-vs-lazy formula comparison on real edges | 1,606,640 | 0 mismatches |
| multi-seed fingerprint (4 seeds) | 1,200,000 | identical to baseline |

One process note: an earlier "fingerprint changed" reading was a build-artifact
race, not a real regression. Re-verified after a clean rebuild.

Acceptance: `coreCheck` 34,466 / `geologyCheck` 98,376 / `macroEnvelopeCheck`
865,719 / `r3SubductionCheck` 33 / `r3BoundaryLandformCheck` 14.

### 4. Generator fallback (world generation never aborts)

`WegenerChunkGenerator` used to throw on any unresolved region:

```java
throw new IllegalStateException("Regional snapshot for " + node + " is unresolved: " + detail);
```

New `UnresolvedRegionFallback` (`unresolved-region-fallback-v1`) degrades that
node instead. Deliberate boundary:

* Bed height is the unmodified macro terrain. The fallback never alters relief.
* Below the head, water is placed at the prescribed head. Leaving a
  below-sea-level hole dry would build a visible wall, which is strictly worse
  than an approximate surface.
* Above the head the result is `NONE` with zero discharge. No basin membership,
  no discharge and no downstream link are invented, so a failed region degrades
  to "no rivers here" rather than to fabricated rivers.

`OCEAN` in the fallback is a rendering choice, NOT a marine-provenance claim.
Marine provenance is exactly the question that failed.

Also: the coverage identity records the failure reason, so the degradation is
auditable; it is cached like any other coverage; and if the coverage budget is
already full the fallback is served unregistered (identical samples, only
caching lost) rather than turning into a second crash. `fallbackCount()` exposes
how many nodes were degraded.

Verified on 20,000 samples: bed matches macro terrain bit-for-bit, 7,772 wet cells
all strictly below head at exactly 63, 12,228 land cells all `NONE` with zero
discharge, and deterministic across instances. No test depended on the old throw.

### 5. Component-level connectivity cache (DivideDomainPlanner)

Marine connectivity is a property of a whole D8 wet component, not of one basin,
but the planner cached per sink node, so N basins in one component cost N
searches. A certified `DISCONNECTED` result now records its component, and any
later basin inside it reuses that proof.

Measured on the west-coast region: **marine queries 410 -> 20, wall time 537 s -> 91 s.**

Bounded by `MAX_PROVEN_INLAND_NODES = 1_000_000`. Overflow only costs extra
searches; it can never change a result.

## Attempted and REVERTED: region cap with declared cuts

Do not assume this works. It was implemented, tested, found to contradict the
core budget contract, and reverted. `grow()` is back to its original form.

The intent is the spec's own design (TERRAIN_GEOGRAPHY_SPEC 5.8.2, level
"declared estimate"): stop growth at a cap and declare the excluded upstream at
the spillway, with inflow = 0 as a lower bound so discharge stays monotone
downstream. `BASIN_CELL_CAP` / `CUT_INFLOW_ESTIMATOR` / `FALLBACK_RATE_GATE`
already exist in `BasinSolveScope` from R4-B and were never wired into the
planner.

What remains in the tree is inert plumbing only: the `Cut` record,
`Plan.cuts()`, `UpperWatershedSummary.cuts()`, and the `cuts=` clause in the
summary fingerprint. The cut set is always empty, so behaviour is unchanged.

### Why it failed: three findings

1. **The cap cannot be enforced where it looks.** `excluded(edge)` calls
   `escape()`, which loads candidate basins deep inside the search. A guard in
   `grow()` cannot stop that. Catching the exhaustion signal inside the growth
   loop is the only placement that works.

2. **`maxBasins` has a contradictory contract, and this is the blocker.**
   `UpperWatershedSummaryCheck` asserts `BASIN_BUDGET` must be reported as
   `UNRESOLVED` (it exercises all 8 failure reasons). "Cap exceeded, declare a
   cut, region still resolves" is the opposite behaviour. Converting
   `BASIN_BUDGET` into a cut immediately broke `dividePlannerCheck`, which has
   fixtures asserting budget exhaustion must fail. Capping needs a NEW allowance
   distinct from the hard budget, not a reinterpretation of the existing one.

3. **A cap hit before any terminal leaves a rootless region.**
   `RootedSpillForest.analyze` rejects an empty root set, and the current
   contract has no notion of a terminal-less region.

### If this is attempted again

Do it in this order, and expect it to touch the budget contract rather than just
`grow()`:

1. Add a separate declared-growth allowance (for example: the hard budget stays
   512 and still fails, while declared growth may reach 4096 basins and emits
   cuts).
2. Define the terminal-less region: what a cut-bounded region drains into, and
   whether it reuses the existing `localTerminal` concept.
3. Only then wire `BasinSolveScope`'s cut estimator, and report every cut in the
   regional identity.

`RegionCapCheck` was written for this and is currently NOT registered in
`build.gradle` (it fails). It encodes the intended contract and is worth
re-enabling once the above is settled.

## Known blockers and open debt

### 1. West-coast super-basin (seed 7, node -2050,-390) is unresolved

This is the region that started this investigation. All figures measured:

| quantity | value |
|---|---:|
| wet component | 482,980 cells (~1,978 km2, ~44 km across) |
| basins extracted before stopping | 870+ |
| largest single basin | 7,612 cells (NOT 482,980) |
| retained outline nodes | 69,656, under the 131,072 cap (never hit it) |
| marine queries | 20 (after the component cache) |
| time at the prototype budget | 91 s |
| outcome | `SOURCE_BUDGET` / `MARINE_QUERY_BUDGET` depending on limits |

Two independent walls, front to back.

**Wall 1, marine certification.** Certifying that one component needs about
970k samples (204 tiles x 4096, plus the corridor pilot) against a 262,144
budget: short by roughly 3.7x. A hand-written per-cell flood reaches the same
verdict in about 490k samples / 41 s, still roughly 1.9x over budget. This wall
fires first, before the region grows past a few dozen basins.

**Wall 2, region closure.** 870+ basins and 519,631 cells. Every budget increase
just lets it grow further; there is no natural endpoint in the terrain.

Region capping only addresses wall 2, and at the current budget wall 1 fires
first, so capping is unreachable code for this case.

Reducing wall 1 needs a cheaper certification primitive. Note the constraint: a
per-cell flood VIOLATES the `SublevelTileIndex` contract that source reads must
be whole-tile ("Tile source calls must exactly cover its world intersection, with
no halo", asserted by `oceanConnectivityCheck`). A legal implementation needs an
explicit per-cell sampler on the index with separate accounting, and the
acceptance check's sample-grouping oracle updated to match. That is a medium-sized
change, not a tuning change.

### 2. oceanCorridorCheck fails (PRE-EXISTING, not caused by this work)

`AssertionError: Versioned dry query expected dry in current macro source` at
`Node(-1350, -1368)`. The fixture comment says "v14 rebaseline"; the macro source
is now R3 and that node is no longer dry. Same class of problem as the retired
`terrainScaleCheck`: versioned fixtures not rebaselined after R3.

### 3. terrainScaleCheck RETIRED from the blocking gate

Its independent oracle is wrong in ways that predate R3 as well as inside it.
Measured at its reported point `(-2991.75,-2663.25)`: the oracle's nearest
boundary distance is 22,477 while production's is 91.8, because it measures in
global coordinates and ignores the periodic world window. It also omits
`continentalRelief` and the crust-continental factor on boundary uplift, halves
the detail-noise term, and still carries pre-R3 land-gate ramps and no collision
summit term. Six of nine groups fail, and `macroSamples=0` means the macro
integration group aborts before sampling anything.

Soundness is intact: `macroEnvelopeCheck` (865,719 assertions) carries the
"upper bound encloses the actual profile" contract and passes. The bound is
merely looser than the stale oracle expected (140.71 versus 94.76), not wrong.

Removed from `check` and `offlineCheck`, kept runnable, with the reason recorded
in `R3_BOUNDARY_LANDFORMS_PLAN.md` and in the check's own javadoc. Superseded by
`geologyCheck`, `coreCheck`, `macroEnvelopeCheck`, `r3SubductionCheck` and
`r3BoundaryLandformCheck`, all green.

**Coverage gap this leaves:** the retired oracle was the only thing providing an
independent second implementation of the terrain formula. Nothing in the
replacement set has that property. Recommend writing a fresh oracle at R5/R6
rather than repairing this one.

## Verification state

Green after this work:

| check | assertions |
|---|---:|
| `dividePlannerCheck` | 329,912 |
| `upperWatershedSummaryCheck` | 228,394 |
| `potentialSupplyCheck` | 18,667 |
| `macroEnvelopeCheck` | 865,719 |
| `coreCheck` | 34,466 |
| `geologyCheck` | 98,376 |
| `oceanConnectivityCheck` | 273,532 |
| `rootedSpillCheck` | 53,284 |
| `marineBoundaryCheck` | 8,807 |
| `basinSolveScopeCheck` | 25 |
| `drainageShapingCheck` | 15 |
| `pipelineCheck` | 186 |
| `regionalSnapshotBuilderCheck` | passes |

Known red: `oceanCorridorCheck` (pre-existing fixture rot, item 2 above).

## Recommended next steps, in order

1. **Measure the fallback trigger rate.** How often does
   `UnresolvedRegionFallback` actually fire across seeds? If it is rare, the
   blank-area cost is small and this work is done. If it is common, the
   degradation is user-visible and wall 1 must be attacked. This is cheap and it
   decides whether the next item is worth its cost.
2. **Audit the certification cost model** (wall 1): add an explicitly accounted
   per-cell sampler to `SublevelTileIndex`, update the acceptance oracle to
   match, and re-measure. Do not reuse the retired oracle.
3. **Only then reconsider the region cap**, and treat it as a budget-contract
   change with the three preconditions listed above.

Do NOT re-raise `maxUniqueSamples` / `maxDomainNodes` above 262,144 as a quick
fix. It was tried: the west-coast path went from 27 s to 136 s and still failed,
because the first marine certification alone exceeds the budget.

## Files touched in this work

| file | change |
|---|---|
| `src/main/java/com/wegener/terrain/geology/plates/FinalGraphTectonics.java` | liveness-gated relief terms (bit-exact) |
| `src/main/java/com/wegener/terrain/hydrology/watershed/WorldMarinePlan.java` | certified multi-reference set, fixed certification budget |
| `src/main/java/com/wegener/terrain/hydrology/region/DivideDomainPlanner.java` | component cache; inert `Cut` plumbing |
| `src/main/java/com/wegener/terrain/hydrology/region/UpperWatershedSummary.java` | inert cuts accessor and fingerprint clause |
| `src/main/java/com/wegener/terrain/pipeline/UnresolvedRegionFallback.java` | NEW: generator fallback |
| `src/main/java/com/wegener/terrain/WegenerChunkGenerator.java` | degrade instead of throw; fallback count |
| `src/coreTest/java/com/wegener/terrain/hydrology/region/MarineBoundaryCheck.java` | rebaselined closed lowlands |
| `src/coreTest/java/com/wegener/terrain/hydrology/watershed/WorldMarinePlanCheck.java` | updated for multi-reference |
| `src/coreTest/java/com/wegener/terrain/hydrology/region/PotentialSupplySummaryCheck.java` | `Plan` constructor argument |
| `src/coreTest/java/com/wegener/terrain/hydrology/region/RegionCapCheck.java` | NEW, not registered (fails by design) |
| `build.gradle` | new tasks; `terrainScaleCheck` retired from `check` |
| `PARAMETERS.md` | calibrated `BASIN_CELL_CAP`, `CUT_INFLOW_ESTIMATOR`, `FALLBACK_RATE_GATE`, `TERRAIN_EVAL_MICROS` |
| `R3_BOUNDARY_LANDFORMS_PLAN.md` | retired-oracle record |
| `R4_WATERSHED_PLAN.md` | R4-B status and verification record |

## Reference documents

* `R4_WATERSHED_PLAN.md` - R4-B status, fixture rebaseline record, open debt list
* `R3_BOUNDARY_LANDFORMS_PLAN.md` - R3 landform batches and the retired-oracle record
* `PARAMETERS.md` - calibrated R4-B constants with their evidence paths
* `TERRAIN_GEOGRAPHY_SPEC.md` 5.8 - solve unit, conservation levels, release gates
* `preview/p240-r4-basin-solve-scope/` - R4-B calibration evidence

## Command notes

WSL commands need `source env.sh` first. This repository's `apply_patch` rejects
patch bodies containing lines that start with `-` or that continue a chained
call across lines; keep each added line simple.
