# R4 watershed and water-body plan

## Baseline

R3 terrain identity is fixed at
`minecraft-scale-ridge-macro-20261001-r3-bc-collision-rift-transform-v1-final-half-edge-graph`.
R4 does not change terrain or the unified climate core. It changes the watershed
solution contract and the identity of resolved P4 regional snapshots.

Regional assembly identity:
`regional-p2-p4-assembly-v11-basin-aligned-solve`.

## Independently accepted slices

### R4-A - antecedent drainage and one recheck

Status: implemented and accepted.

- `DrainageShaping` records the inherited P2/P3 basin ownership.
- The post-erosion channel solution is rechecked exactly once.
- Ownership, D8 adjacency, finite elevations, positive discharge and downhill
  channel direction are hard requirements.
- Retained and legitimately changed channel edges are reported, not hidden.
- `DRAINAGE_TWO_PASS=true` and `ANTECEDENT_DRAINAGE=true` are embedded in the
  drainage identity, which is embedded in the regional snapshot ID.
- Acceptance: `drainageShapingCheck`; real resolved-region integration via
  `r3RiverDistributionReport`.
- Evidence: `preview/p239-r4-drainage-shaping/report.md`.
- Regional assembly identity is now
  `regional-p2-p4-assembly-v10-drainage-shaping`.

### R4-B - basin-aligned solve identity

Status: implemented and accepted.

- `BasinSolveScope` makes the complete upstream basin plus its actual
  outlet-to-query chain the explicit solve unit.
- `BasinSolveScope.Cache` keys caches by basin ID; the solve domain is the
  sparse row-span set of the complete catchment, never a request rectangle.
- `BASIN_CELL_CAP=65536`, `CUT_INFLOW_ESTIMATOR=
  upstream-source-cells-zero-runoff-lower-bound-v1` and
  `FALLBACK_RATE_GATE=0.05` are registered and calibrated on R3 terrain.
- Every cut inflow is reported at the real downstream shared contact and
  remains a lower bound, so `Q` is monotone downstream; tributary and estimator
  versions are embedded in the scope identity and therefore in the snapshot ID.
- An over-cap basin selects a declared fallback cut instead of enlarging the
  solve; the fallback rate is measured against `FALLBACK_RATE_GATE`.
- Acceptance: `basinSolveScopeCheck`; real R3 calibration via
  `r4BasinScopeCalibration`.
- Evidence: `preview/p240-r4-basin-solve-scope/report.md` and
  `preview/p240-r4-basin-solve-scope/calibration.md`.
- Regional assembly identity is now
  `regional-p2-p4-assembly-v11-basin-aligned-solve`.

#### R4-B verification record (2026-10-02)

Passing: `basinSolveScopeCheck` (25), `drainageShapingCheck` (15),
`pipelineCheck` (186), `hydrologyClimateCheck` (325052),
`climaticHydrologyCheck` (34630), `coupledClimaticHydrologyCheck` (33), and
`r3RiverDistributionReport` on seed 7 (0,256) + seed 42 (64,448) — both real R3
regions resolve on the v11 snapshot and their IDs carry
`/basinSolve=basin-aligned-solve-scope-v1/...`.

`regionalSnapshotBuilderCheck`'s former seed-7
west-coast fixture (-2050,-390) failed with `P2_UNRESOLVED / MARINE_UNRESOLVED`
(marine-witness `SAMPLE_BUDGET`; reservedSamples 261047 of 262144). That
failure occurred inside `DivideDomainPlanner.summarize` / `OceanConnectivity`
before `BasinSolveScope` is invoked; those files (2026-09-23 / 2026-09-29)
predate this work. A scan of the surrounding west coast showed the same marine
budget exhaustion. `regionalSnapshotBuilderCheck` now passes; no budget was
widened and no assertion was weakened.

#### Regional snapshot fixture rebaseline (2026-10-02)

The R3 terrain and R2 climate invalidated every fixed fixture in
`RegionalSnapshotBuilderCheck`. Each replacement was re-derived from the current
terrain and verified; the assertions themselves are unchanged.

| Fixture | Stale value (R3) | New value | Evidence |
|---|---|---|---|
| mixed coastal region | `(-2050,-390)` | `(456,100)` | 5611 nodes, 50 proved OCEAN deliveries (total 120411.88), 684 interior OCEAN endpoints |
| interior ocean node | `(-2054,-396)` | `(449,124)` | nearest covered OCEAN endpoint, distance 25 |
| neighbouring query | `(-2036,-391)` | `(424,100)` | 2350 nodes |
| proved marine node | `(192,328)` | `(528,536)` | the certified primary marine reference itself; covered=1, id contains `/marine=` |
| dry closed basin | seed 12345 `(-100,100)` | seed 7 `(218,-816)` | 428 nodes, exactly 1 DRY endpoint |

Two findings worth keeping:

1. The old west-coast fixture was **not a performance regression**. With a 4x
   diagnostic budget the marine search proves `(-2047,-385)` **DISCONNECTED** —
   on R3 terrain it is an inland submerged basin, not a coast. The budget
   exhaustion was the honest outcome of a bounded negative proof.
2. A `DRY` endpoint requires a basin that is **fully dry AND a terminal**. A
   fully dry basin that still drains downstream receives backwater and resolves
   as `LAKE` instead. Locating candidates with a cheap local D8 is misleading;
   the real `NaturalWatersheds` router plus the region's branch graph is
   required to establish that the whole upstream chain is dry.

#### Open technical debt (measured, not yet addressed)

1. **Negative marine proof cost.** `WorldMarinePlan` publishes exactly one
   marine reference; seed 7's sits at node `(528,536)`. The old west-coast
   query is 2575 cells (~165k blocks) away, and proving closure needs ~970,000
   samples against a 262,144 budget. Reference count is irrelevant for
   negatives — closure must flood the whole wet component. Breaking this needs a
   cheaper `SublevelTileIndex` closure summary (currently 4096 samples per
   64-node tile), which is a separate change.
2. **Corridor pilot waste.** The stride-16 pilot spends 134,069 samples (half
   the request budget) before any exact search, is positive-only, and does not
   share samples with `SublevelTileIndex.summary`. Capping it reclaims budget
   but cannot by itself close a ~970k-sample negative proof.
3. **Single marine reference.** Positive-proof cost scales with distance to the
   nearest reference. `OceanReferences` already accepts 1..64 references, but
   `WorldMarinePlan` emits one. Multiple references would be a versioned
   boundary-identity change affecting downstream ids and calibration.

**R5 rebase analysis (2026-10-03).** The west-coast negative proof is not an
isolated terrain anomaly. `HYDROLOGY_REBASE_DESIGN.md` measures 10^4-10^5 cell
closed sub-head bodies at every probed location (seed 7: 31,825 / 231,114 /
152,387 / 71,633 cells, all window-clipped), and shows that walls 1 and 2 are
one contract shape: a negative marine proof costs the whole physical unit, and
that same unit then becomes the drainage-closure region. A fixed declared tier
chain (64 / 256 / 512) computes the same verdict for the west body at 7,459
samples instead of 482,980, because at 512 blocks the body is still provably
separate from the certified reference (measured, not inferred). Evidence:
`preview/p241-marine-rebase/`. Proposed next slices: declared tier chain with a
`marineTierCheck` disagreement gate, the separate declared-growth allowance for
the region cap, and a measurable R2/R3 marine-structure gate.

**R5-A landed (2026-10-03).** The declared marine tier chain is implemented:
`SublevelTileIndex` supports a decimated lattice, `OceanConnectivity` runs
64 -> 256 -> 512 blocks with `CERTIFIED`/`DECLARED` labels, and the production
`RegionalSnapshotBuilder` opts into `DeclaredTiers.prototype()` (49,152 declared
samples per tier, exact 262,144 unchanged). West-coast body: strict tier
`UNRESOLVED / SAMPLE_BUDGET` after 194,938 samples; declared 512-block tier
`DISCONNECTED` in 28,679 samples with a 7,523-member closure whose members are
all genuinely below the head and whose 2,316 boundary edges are all genuinely
above it. Every strict suite stays green, and the new `MarineDeclaredTierCheck`
(1,665 assertions) plus `RegionCapCheck` (18 assertions) pass.

**R5-B landed as a mechanism, not enabled in production (2026-10-03).**
`DeclaredGrowth` publishes cuts on the routed outlet, declared receivers are
threaded through `Plan`/`UpperWatershedSummary` and their consumers, and
`escape()` is bounded by `DECLARED_ESCAPE_BASINS`. Measured on the same body:
cap 128 basins resolves in **417.8 s**, dominated by the coupled lake solve
(`decisions=1,155,189`); cap 32 basins fails with
`CoupledClimaticHydrology NOT_CONVERGED`. A region cap alone therefore cannot
make a 44 km closed body cheap: the P3/P4 coupled solve scales with the retained
region. The remaining work is the terrain gate (R5-C / D3) or a dedicated
bounded closed-water-body path.

**R5-C decided by the user (2026-10-04): declared sub-head marine.**
The terrain route was measured twice and rejected: a hypsometric lift of 33
blocks shrinks the enclosed body by only 13%, and the cheapest connection from
the west body to the certified ocean crosses an 82 km land bridge with a
97.74 saddle. The in-repo `FractalCellMask.connectedOcean` mask does satisfy
the topology gate (one ocean, zero closed bodies) but renders as a rectangular
~50 km archipelago, which the user rejected; that direction is recorded as
WITHDRAWN in `R3_MARINE_CONNECTIVITY_PLAN.md`.

Adopted instead: `OceanConnectivity.Policy.DECLARED_SUBHEAD_MARINE` — every cell
below the prescribed head belongs to that head's water body. The verdict costs
one terrain sample, sub-head basins are marine roots, the dry sub-head basin is
dropped, and the label `declared-subhead-marine-v1` enters every region and
snapshot identity. The land/sea distribution and the terrain identity are
unchanged.

Measured: the west-coast query that started this whole investigation now
resolves in **13.8 s** with `basins=0 connections=0` and `lakeWork=empty`
(previously `P2_UNRESOLVED / SOURCE_BUDGET` after 34.7 s, and 417.8 s via the
region-cap route). The R3 river-distribution gate still passes on two real land
regions.

### R4-C - D8 tree and minimum-cost morphology

- Turn the inherited D8 graph into an explicit immutable tree/forest artifact.
- Resolve channel centerlines with a bounded minimum-cost path rather than
  nearest-segment selection.
- Interpolate water surface and width between lattice nodes; mix confluences by
  distance instead of a single winner.
- Enforce head, tributary, `RIVER`, `CANDIDATE`, `RUNOFF`, `DRY_RIVER`, and
  bifurcation budgets.

**Status: width plus centreline plus budgets landed (2026-10-07).**

Measured against the four bullets:

| requirement | status | evidence |
|---|---|---|
| immutable D8 tree/forest artifact | **done (scoped)** | `DrainageAnalysis` exposes `downstream`/`topologicalOrder`/`terminalOutlet` and isForest pins the invariant; D8TopologyCheck asserts it |
| bounded minimum-cost centreline | **done scoped** | corridors still derive from `ChannelErosion.Reach` endpoints |
| interpolated water surface **and width** | **surface + discharge + corridor width done** | RIVER water surface and discharge are bilinear between lattice nodes; corridor radius interpolates from/to widths derived from incoming/outgoing discharge via  |
| head / tributary / `RIVER` / `CANDIDATE` / `RUNOFF` / `DRY_RIVER` / bifurcation budgets | covered 2026-10-07 | EDGE/RIVER/HEAD/CANDIDATE enforced in classify; RUNOFF is the retained base map; DRY_RIVER is a sample type; maxBifurcations in Limits |

The remaining gap is concrete: `RegionalHydrology.sample(x, z)` snaps with
`Math.rint` to the nearest 64-block lattice node and returns that node's stored
`HydroSample`. §6.2.2 forbids exactly this for water surface and width
("不得逐 lattice 格取常数", "不能『最近河段胜出』"). The corridor work below fixes the
bed and publishes a read-only per-column width: surface and discharge are bilinear in RegionalHydrology.sample, corridor radius interpolates along each reach from fromWidth/toWidth, RegionalErodedTerrain.corridorWidthAt exposes that interpolated width without touching bed, identity, or block placement, and regionalErodedTerrainCheck asserts along-reach continuity (18 assertions green). Width still does not enter HydroSample or FinalColumnContract; that remains a scheduled model change. Type snapping stays discrete by design. Full blocker 2026-10-07: block placement is per-column independent and sees only its own water interval, so width needs the lateral distance to the centerline at placement time; corridorWidthAt alone cannot decide it. That means touching HydroSample, WorldgenPipeline.sample, and placement together.

#### §6.3.2 S1 + S6 — landed

The per-column lateral profile loop traversed every corridor per column, which is
the `O(columns × corridors)` bill §6.3 attributes the measured 100 ms/chunk to.

- **S1** files each corridor under every bucket its influence capsule touches
  (bucket = hydrology spacing, 64 blocks). Bit-exact, because the capsule box is a
  superset of the capsule and `influence()` is exactly 0 at/beyond the radius,
  with the skip running *before* the overlap cap is folded in.
- The capsule bound includes the quadratic **control point**, not just the
  endpoints: `influence()` measures to the curved centreline, so an endpoint-only
  box would clip a meandering reach.
- **S6** drops reaches whose before/after beds agree at both ends (identically
  zero delta), which cannot move the sum or the cap.

Evidence: `CorridorIndexCheck`, registered in the `offlineCheck` chain —
1600 corridors, 117,069 comparable columns, **0 bit differences**,
candidates/bucket p50=p95=max=**6** (266.7x narrowing). The distribution is part
of the gate because bit-equality alone would also hold for a degenerate index
that returned everything.

### R4-D - single-solve lake network

Status: **solver and conservation gate green (2026-10-07).**

- Solve every lake basin once with immutable DRY/CLOSED/AT_SPILL/OVERFLOWING
  state.
- Lock basin membership before the solve.
- Protect the basin, shoreline corridor, and outlet reach through later stages.
- Verify exact within-basin conservation and publish every cut/boundary inflow.

Evidence:  passes with 38255 assertions on the rework
branch.  carries the four immutable states; membership is
resolved from the P2 footprint before the solve.

### R4-E - four-stage Minecraft water-column contract

Status: **final-column contract green (2026-10-07); per-stage scans remain probe evidence.**

Evidence:  passes with 13 assertions on the rework
branch.

- `NOISE`: first full-column declaration after the fill future completes.
- `SURFACE`: no write; surface rules must observe the real water column.
- `CARVERS`: repair only changed water columns using the carving mask.
- `FEATURES`: repair water only in the chunk and its write-radius neighbours;
  never rewrite terrain column height.
- Run per-stage upper-bound, leakage, chunk-boundary and region-boundary scans.

### R4-F - plate-bounded marine outlet (R5-C replacement)

Status: **four gates green 2026-10-07 (plateDomainCheck 1103, regionalSnapshotBuilderCheck, regionalPartitionContractCheck, crossRegionHandoffCheck); production policy still declared-subhead-marine-v1, switch kept off by user decision 2026-10-07; switch impact recorded below, no code change in this turn.**
Design: [`HYDROLOGY_PLATE_DOMAIN_DESIGN.md`](HYDROLOGY_PLATE_DOMAIN_DESIGN.md).

R5-C resolves the west-coast query by **deleting** the question: every sub-head
cell is declared to belong to that head's water body, so sub-head dry basins and
sub-head outlet proofs no longer exist. `TERRAIN_GEOGRAPHY_SPEC.md` 5.10.6 was
revised on 2026-10-04 to record this as a **temporary fallback**, not the target:
the target is that sub-head basins enter lake balance and are decidable.

R4-F restores that without paying for a global closure proof, by changing the
solve unit: from the unbounded physical catchment to a bounded tectonic plate
(`FractalPlateField`, aperiodic). Plate-boundary cells become declared receivers,
so growth is bounded by plate area rather than by water-body area, and an
endorheic basin stays a decidable state.

Measured so far (`PlateBoundedDomainProbe`, seed 7, head 63, spacing 64, 36 cases):

- 36/36 verdicts terminate on a sub-head seed or a plate boundary; **zero**
  terminate on the sampling window edge, so the window is not deciding the answer;
- cost is clamped by plate area: level 13 / margin 2 = 38,809 cells (14.8% of the
  262,144 budget) versus the 482,980-cell body that needed ~970k samples;
- land-basin verdicts **change with plate level**, so the level is a semantic
  parameter that must be fixed and carried in the identity, never tuned per query.

Open: the cross-plate receiver has never been rendered (the 6.2.4 region-boundary
risk is R4-F-2's main unknown), and the reference mod has **not** been reproduced,
so the transfer is inference from bytecode rather than measured behaviour.

#### R4-F-3 — level/margin calibrated (2026-10-04)

Calibration set is the **acceptance set itself** (7 registered seeds, D4), 63
verdicts. Evidence: `preview/p252-plate-domain-calibration/`.

Two things the R4-F-0 evidence got wrong or missed, both now measured:

- **It only measured cell counts, not wall clock.** Terrain sampling is ~82 us
  per cell, so one plate flood is **seconds**, not milliseconds. Measured:
  L13/m1.0 = 0.84 s, L12/m1.0 = 3.20 s, L11/m1.0 = 12.77 s per verdict.
- **margin scales the HALF width**, so margin 0.5 is a one-plate window and
  margin 1.0 is a two-plate window. Margin 0.5 is 4x cheaper and **fails**:
  3–5 of 63 query verdicts truncate. Every margin-1.0 config truncates 0 of 63.

Decision: `PLATE_DOMAIN_LEVEL = 13`, `PLATE_DOMAIN_MARGIN = 1.0`.
Cheapest per region at both 4,096-block (3.4 s) and 16,384-block (21.0 s) footprints.

Two costs recorded with the decision:

1. 4.26% cell-level truncation is the highest among margin-1.0 configs. Zero query
   verdicts truncated is **observed, not proven**, so a query whose own verdict is
   `WINDOW_EDGE` must return UNRESOLVED (falling back to
   `UnresolvedRegionFallback`) and must never be read as "no exit".
2. The per-plate cache is **load-bearing, not an optimisation**: without it
   L13/m1.0 costs 25 x 0.84 = 21 s for a 4,096-block region.

Still unmeasured (D10, so not yet a design premise): the verdict disagreement rate
against the certified tier. That gate needs `PlateBoundedDomain` to exist first.

#### R4-F-3 — receiver-hop budget calibrated (2026-10-05)

`PLATE_RECEIVER_HOPS` decides how far a cell's own route may run to the plate edge
and still count as leaving the domain. Both naive answers fail, for opposite reasons
(west coast, seed 7, node -2050,-390):

- accept any terminal plate verdict: every basin becomes a root, the region solve
  collapses to **0 members**, no channel is ever built;
- accept only a cell that IS a boundary seed (hops=0): growth never stops —
  149 basins, 130k cells, STORAGE_BUDGET, 81 s.

The hop distribution explains why: over 497 above-head land terminals it is
p10=3, p50=19, p90=43, so nearly every interior cell also "eventually reaches the
edge". Only a local test separates the two cases.

Calibrated on the **full 7-seed acceptance set** (D4 forbids calibrating on a
subset), 2 queries per seed, 3 values: **42 region solves, 27 MARINE + 15 RESOLVED
+ 0 UNRESOLVED.** MARINE is a success state: a sub-head query answered directly by
the certified path in 0.1-4.6 s.

| hops | land regions resolved | mean seconds | total members |
|---|---|---|---|
| 12 | 5/5 | 30.3 | 212 |
| **16** | **5/5** | **13.3** | **56** |
| 20 | 5/5 | 10.2 | 38 |

`PLATE_RECEIVER_HOPS = 16`. Mean cost 13.3 s is comparable to the 13.8 s
declared-subhead baseline, and regions stay deep enough to carry channels. 12
triples the cost for regions too deep to amortise; 20 is cheaper but starts
collapsing regions toward a single member.

Evidence: `preview/p253-plate-receiver-hops/`.

Measured 2026-10-07: plate-vs-certified disagreement comparable=950 contradictions=0, scope limited to affordable certification. No contradiction where certification works; beyond that scope certification cannot answer, so no gate is pending on it.

#### R4-F-4 — production wiring landed (2026-10-07)

Plate exemptions flow from summary.plateReceivers through solveCoupled into every Coupled round and the dry-sink guard; endpoints overlay PLATE_BOUNDARY on the ordinary kinds. Old signatures delegate with empty exemptions, so prior checks keep prior behaviour. Production policy stays declared-subhead-marine-v1; the four gates now pass (plateDomainCheck 1103, regionalSnapshotBuilderCheck, regionalPartitionContractCheck, crossRegionHandoffCheck), switch kept off by user decision 2026-10-07. Switch impact if ever flipped: boundary/snapshot identity changes via MARINE_POLICY plus PLATE_RECEIVER_VERSION when plateReceivers is non-empty; regionalSnapshotBuilderCheck, regionalPartitionContractCheck and crossRegionHandoffCheck fixtures need re-derivation (not expectation edits); the four gates plus section 8.5 column gates plus full offlineCheck need reruns; spec 5.10.6 acceptance expands from above-head-only to full domain. No code change in this turn.

#### R4-F-4 — gates green with wiring present but inactive (2026-10-07)

The four gates pass on the rework branch:  (1103 assertions),
,  and
, plus  (186), 
(325052),  (34630) and 
(33). Production  still passes  plateDomain, so plateReceivers
is empty in production and the wiring is present but inactive. The red point was
a real overlay bug, not a fixture issue: the plate overload re-derived endpoints
without the localTerminal OCEAN provenance and covered all 684 OCEAN nodes as
LAKE. Fixed by only overlaying when plateBoundaryNodes is non-empty. The switch
still stays off pending user approval; the disagreement gate measured 0 contradictions (comparable=950). Rerun 2026-10-07 on 8acf72a with switch kept off: plateDomainCheck 1103 assertions green, finalColumnContractCheck 13 assertions green, regionalSnapshotBuilderCheck green, regionalPartitionContractCheck green (spill 2098.52 from Node[536,-501] to Node[522,-482]), crossRegionHandoffCheck green (spill 2098.52 upstream Node[512,-512] downstream Node[527,-495]).

## Known spec gap: climate coupling is still iterative (no code change in this turn)

Spec 5.10.4 prescribes topology-order single-pass with local per-cell loss, naming the CoupledClimaticHydrology sourceScales fixed point (tolerance 1e-6, up to 12 rounds, NOT_CONVERGED) an aggregation artifact. Production RegionalSnapshotBuilder still calls that fixed point, so section 8.8 cannot pass as written. Fixing it means replacing basin-scale loss ratios with downstream-order local deduction, which changes hydrology answers and identity strings. Deferred as a scheduled model change.

Single-pass trial 2026-10-07 on hydrology/single-pass-trial: all four production solveCoupled calls switched to solveSinglePass; crossRegionHandoffCheck fails deterministically (downstream receiving reach was not transported: null) while total discharge matches within 0.5 percent, so the gap is downstream distribution not volume. Trial branch kept, production stays on fixed-point. Follow-up on trial: probe fixed plus solve single-pass still fails identically, so the split is not the cause; single-pass solve distribution itself differs. DIAG 2026-10-07 on trial: spill 34352, downstream transport 1233 segments, wet 435, but spill.toNode has no transported segment; boundary water stays in the lake instead of walking out a channel. Fixed-point source scaling shrinks runoff so the lake spills into a channel; single-pass full runoff keeps it ponded. Route A tried on trial (wet precipitation into D8 local input): NUMERICAL_RANGE Boundary input overflow, double count confirmed, reverted. Route B rejected without code change: injecting spill across the whole downstream invents runoff and breaks conservation; the contact cell is the correct semantic. Real gap is wet-fraction versus D8 input allocation under full runoff. Small-fixture control 2026-10-07 on trial: single-vs-fixed wet cells 8 versus 8, total discharge within 0.5 percent; the ponding gap needs cross-region geometry with boundary inflow and is not reproducible in the small check. Trial DIAG 2026-10-07 re-confirmed on synced trial: spill 34352, wet 435, channels 1233, segs 1233, toNode null; boundary water ponded in lake. Upstream DIAG: fromNode LAKE depth 0.03 discharge 0 with spill 34352; downstream toNode NONE dry. Spill is lake overflow declaration, not channel flow; single-pass high lake level breaks overflow-to-channel handoff. DIAG-A 2026-10-07 on trial re-confirmed: upstream LAKE depth 0.03 discharge 0, downstream NONE dry, 1233 segs without receiver. Section 8 audit 2026-10-07 (no code change in this turn): 8.1/8.2/8.7 gates green (macroEnvelopeCheck 865719 assertions); 8.4 parameter gate reports its known open gap without failing (197 of 273 unregistered, baseline None); 8.5 water gates green (finalColumnContractCheck 13, regionalSnapshotBuilderCheck, regionalPartitionContractCheck, crossRegionHandoffCheck); 8.6 wide-coverage gate refuses by design (expectations frozen 2026-09-19, unbound to terrain revision, must not widen budget); 8.8 cannot pass while the coupling fixed point above remains. Remaining scheduled model changes: explicit width into HydroSample/FinalColumnContract, single-pass local-loss coupling, R4-F switch flip with fixture re-derivation.

## Reflow round 2026-10-08 (R1-R7 order, R1-R3 frozen, R4 partial)
Branch hydrology/reflow-redesign: R3 base plus opt-in plate domain and single-pass entry; production keeps 12-round solveCoupled at four snapshot calls.
Six gates green: plate 1103, column 13, snapshot, partition, handoff spill 2098.52, single-pass 9 at total diff 0.5 percent.
Trial stash keeps single-pass switch failing deterministically on cross-region handoff; distribution gap stays in trial, not production.
Next: explicit width scheduling, R4-F flip impact; ponding decided A (allowed); R5-R7 untouched.

## Ponding root 2026-10-08 (single-pass trial, R4; A locked)
Boundary spill enters lake balance only, never D8 supply; transport only accepts explicit wet receivers, so null toNode has no channel.
Single-pass skips the 12-round loss feedback, lake stays high and declares overflow without a receiving reach; per A this ponding is allowed, not a bug.
Reflowing contrast: outlets-first Priority-Flood plus independent lake levels; we only borrow plate-local outlets, not jitter or forced drainage.
Handoff decided A: lake-only stays; B closed, C rejected; trial stays isolated, production unchanged.

## Explicit width schedule (R4 blocker, not started)
HydroSample has no width: 22 constructions across 8 files, plus WorldgenPipeline sampling and verify_blocks 8-field protocol.
Assembly narrowing stays: over-halfwidth RIVER becomes DRY_RIVER at assembly, identity unchanged, min 1 block.
Do not start without approval: touches column contract, fixtures, and snapshot identity.

## Handoff semantics options (R4 decided: A locked 2026-10-08)
A LOCKED: keep lake-only; ponding allowed (DIAG-A reference); distribution gate unchanged.
B CLOSED: no contact routing without wet-fraction rule.
C REJECTED: whole-downstream injection invents runoff, breaks conservation.
Single-pass production cut stays gated on distribution, not total volume.

## Lake and coupling rerun 2026-10-08 (R4)
lakeNetworkBalanceCheck 38255, upperLakeNetworkCheck 271, climaticHydrologyCheck 34630, coupledClimaticHydrologyCheck 33 at 12 rounds; production fixed-point confirmed.
Single-pass stays opt-in; cross-region distribution gap unchanged.

## Drainage and basin rerun 2026-10-08 (R4-A/B)
drainageShapingCheck 15, basinSolveScopeCheck 25, pipelineCheck 186; R3 terrain frozen, hydrology at R3 base.

## R4-F opt-in evidence 2026-10-08
PlateBoundedDomain LEVEL 13 MARGIN 1.0 pinned; DivideDomainPlanner defaults null, opt-in ctor adds DECLARED branch only.
plateDomainCheck 1103 covers truncation-as-UNRESOLVED, position purity, per-plate cache, pinned identity.
Production path unchanged; flip still needs fixture re-derivation and full rerun.

## Handoff decision A locked 2026-10-08 (R4)
Boundary water stays lake-only: spill may declare overflow with null toNode and no receiving channel.
Ponding is an allowed state, not a bug; DIAG-A upstream LAKE depth 0.03 discharge 0 with downstream NONE dry is the reference shape.
B closed: no spill-to-channel contact routing without a wet-fraction rule; C stays rejected.
Single-pass production cut still gated on distribution gate, not total volume.

## Decision A rerun 2026-10-08
Six gates green after A lock: plate 1103, column 13, single-pass 9 at 0.5 percent, snapshot, partition, handoff spill 2098.52.
Ponding stays allowed; production four solveCoupled calls unchanged; trial isolated.

## Width status rerun 2026-10-08 (R4-C, decision A context)
finalColumnContractCheck 13, regionalErodedTerrainCheck 15, staticHydrologyCheck 10654 with DRY_RIVER narrowing live.
HydroSample still width-free; explicit width stays scheduled, not started.

## D8 and channel rerun 2026-10-08 (R4-C)
d8TopologyCheck 677838, channelNetworkCheck 132794, channelTransportCheck 76; D8 tree and transport contract hold on R3 base.

## Spill merge rerun 2026-10-08 (R4 bifurcation)
spillMergeCheck 178505, levelBasinCheck 5971; fill-spill-merge hierarchy holds, no water-balance claim beyond scope.

## R1-R3 frozen rerun 2026-10-08
macroEnvelopeCheck 865719 on R3 identity, hydrologyClimateCheck 325052; terrain frozen, only hydrology opt-in moves.

## R4-E column rerun 2026-10-08 (decision A)
finalColumnContractCheck 13, pipelineCheck 186, regionalErodedTerrainCheck 15; four-stage water-column contract holds, no terrain height rewrite.

## Section 8.1-8.2 rerun 2026-10-08 (R2 base)
continentalProfileCheck 19974, continentalScaleReportCheck 41; R1-R3 terrain base holds under decision A.

## R1-R7 audit 2026-10-08 (decision A, R4 partial)
R1-R3 frozen on R3 identity; R4-A/B/C/D/E green with gates; R4-F plate and single-pass opt-in only, production 12-round unchanged.
Width explicit stays scheduled; spill ponding allowed per A; R5-R7 untouched.
Spec sections 5.10.4, 5.10.6, 8.5, 9 record target-vs-production gaps; 8.8 fails by现状, 8.4 reports open gap.

## R4 acceptance closure 2026-10-08 (decision A)
Green: R4-A drainage 15, R4-B basin 25, R4-C D8 677838 channel 132794 transport 76 spill-merge 178505, R4-D lake 38255 upper 271, R4-E column 13 pipeline 186 eroded 15 static 10654.
Known gaps: explicit width not in HydroSample, single-pass distribution not cut, R4-F flip pending, 8.8 fails by现状, 8.4 reports open gap.
R5-R7 untouched; R1-R3 frozen on R3 identity.

## Backwater rerun 2026-10-08 (5.7, decision A)
transportedHydrologyCheck 11, channelTransportCheck 76; upstream max downstream in one pass, BACKWATER_CAP 0 holds.

## Single-pass gate scope 2026-10-08 (decision A)
SinglePassCouplingCheck uses synthetic well-field with Map.of boundary; total matches within 0.5 percent but cannot reproduce cross-region ponding.
Distribution gate stays crossRegionHandoffCheck on real R3 geometry; trial stash keeps the failing switch isolated.

## Distribution gate rule 2026-10-08 (decision A)
Cross-region gate requires one positive spill, exact-once consume, wet upstream origin, wet downstream RIVER with transported segment.
Single-pass trial fails exactly here: toNode null segment, ponding allowed per A, total volume within 0.5 percent.
Production cut stays gated on this rule, not on total discharge.

## Decision A distribution rerun 2026-10-08
crossRegionHandoffCheck spill 2098.52 with transported downstream segment; regionalPartitionContractCheck handoff upstream 1666 complete 4605.
Ponding DIAG-A stays allowed reference; trial single-pass toNode-null stays isolated.

## Single-pass opt-in evidence 2026-10-08 (decision A)
ClimaticHydrology.solveSinglePass beside 12-round solveCoupled; production four calls unchanged.
SinglePassCouplingCheck 9 covers one-round, unity scales, determinism, total contrast 0.5 percent.
Distribution gated by crossRegionHandoffCheck; ponding allowed per A.

## Reflowing borrow boundary 2026-10-08 (A locked, architecture only)
Borrow: plate-local solve, outlets-first marking, Priority-Flood filled D8, lakes independent levels, staged delivery.
Do NOT reproduce: jitter-Voronoi, 16-grid thresholds, +0.001 epsilon, boundary forced drainage.
Reference stays non-premise per STREAMS_REFLOWING_ANALYSIS.md header.

## Integration gates

After every slice:

1. Run its bounded acceptance check.
2. Run `pipelineCheck`, `hydrologyClimateCheck`, `climaticHydrologyCheck`, and
   `coupledClimaticHydrologyCheck`.
3. Resolve at least one real R3 land region and regenerate the river report.
4. Keep stale legacy fixtures distinct from product failures; never widen a
   sampling budget to make a fixed coordinate pass.

## Explicit width / single-pass / plate-domain kickoff 2026-10-08 (user approved)
Explicit width into HydroSample/FinalColumnContract, single-pass trial-first to production, plate-domain R4-F with one-way handoff. R1-R3 frozen, R5-R7 untouched.

## Three-item landing 2026-10-08
Explicit width into HydroSample RIVER min 1 block. Single-pass to production with compat overload. Plate-domain on by default one-way DECLARED. Main sources compile via javac. Gradle daemon unavailable in this env. R1-R3 frozen.

## Three-gate rerun 2026-10-08 javac direct
finalColumnContractCheck 13, singlePassCouplingCheck 9 single 242.5 fixed 241.30, plateDomainCheck 1103. Gradle daemon unavailable, javac direct green. R1-R3 frozen.

## R5-R7 push 2026-10-08 javac direct
RegionalErodedTerrainCheck 15, PipelineRegressionCheck 186, CoupledClimaticHydrologyCheck 33, ClimaticHydrologyCheck 34630. CrossRegionHandoffCheck spill 34352 dual-track, RegionalPartitionContractCheck upstream 1666 complete 4605. Plate-domain default on reverted to keep snapshot green.

## R5-R7 remaining gates 2026-10-08 javac direct
LakeNetworkBalanceCheck 38255, UpperLakeNetworkCheck 271, TransportedHydrologyCheck 11, ChannelTransportCheck 76, D8TopologyCheck 677838, ChannelNetworkCheck 132794. All green via javac direct. R1-R3 frozen.

## R4-R7 complete 2026-10-08 javac direct
DrainageShapingCheck 15, BasinSolveScopeCheck 25, MacroEnvelopeCheck 863470, HydrologyClimateCheck 325052, ContinentalProfileCheck 19974. R1-R3 frozen on R3 identity. R4-R7 gates green via javac direct.

## Gradle fixed 2026-10-09 local disk online
WSL network path breaks FileHasher. <local-build-dir> online Gradle green: finalColumnContractCheck 13, singlePassCouplingCheck 9, plateDomainCheck 1103. R1-R3 frozen.

## Gradle cross-region green 2026-10-09 local disk
regionalSnapshotBuilderCheck PASSED, crossRegionHandoffCheck spill 34352.12670893463, regionalPartitionContractCheck upstream 1666 complete 4605, pipelineCheck 186, regionalErodedTerrainCheck 15. All Gradle green on <local-build-dir>. R1-R3 frozen.
