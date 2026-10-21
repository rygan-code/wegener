# R3-E: connected-ocean mask — WITHDRAWN

Date: 2026-10-04. Status: **WITHDRAWN (rejected on visual grounds by the user);
kept as a record of the measurement and of the rejected direction.**
Companion: `HYDROLOGY_REBASE_DESIGN.md` (why the hydrology cannot absorb the
closed bodies), `R4_WATERSHED_PLAN.md` (R5-A/R5-B landed).

> **Rejection record.** Rendering the connected-ocean mask at 200,000 blocks
> (`preview/p244-connected-ocean/`) produced an archipelago of ~50 km blocks
> with straight, axis-aligned cell boundaries — "好丑，现在变成群岛，而且矩形边界".
> D7 already rejected a cellular land mask once; the same objection applies here.
> The user's ruling: **do not change the land/sea distribution.** The adopted
> direction is the declared-subhead marine policy below (`DECLARED_SUBHEAD_MARINE`),
> i.e. fill everything below the prescribed head and drop the dry sub-head basin.

## Adopted instead: DECLARED_SUBHEAD_MARINE

`OceanConnectivity.Policy.DECLARED_SUBHEAD_MARINE` declares that every cell below
the prescribed head belongs to that head's water body. Consequences:

* the marine verdict costs **one terrain sample** — no component flood, no
  negative proof, no 970k-sample wall;
* any basin whose sink is below the head is a marine root, so the drainage
  closure stops at the sea instead of absorbing a 482,980-cell closed body;
* no dry sub-head basin, and no lake-balance solve for those bodies.

It is a declared model change: it is registered, it is labelled
`declared-subhead-marine-v1` (never `CERTIFIED`), and it enters every region and
snapshot identity. Measured on the west-coast query: `RESOLVED` in 13.8 s with
`basins=0 connections=0` and `lakeWork=Optional.empty()`, versus `UNRESOLVED`
after 34.7 s before and 417.8 s for the region-cap route.

The terrain-mask work below stays recorded as a rejected alternative.

## Why the terrain must change (measured)

1. **Hypsometry cannot fix it.** Sweeping the head (equivalent to lifting the
   terrain by `63 - head`) over the registered 131072-block window on seed
   12345 does not remove the enclosed sea:

| head | land share (approx.) | second ocean body (512-block lattice) |
|---:|---:|---:|
| 63 | 0.4266 | 16,504 cells (10.9% of ocean) |
| 50 | 0.4421 | 16,196 |
| 40 | 0.4832 | 14,809 |
| 30 | 0.4961 | 14,379 |

   A 33-block lift shrinks the enclosed body by only 13%.
   Evidence: `preview/p242-terrain-gate/`.

2. **No local carve fits.** The bottleneck ("spill") height from the west body
   to the nearest certified reference is **97.74**, i.e. 34.74 blocks above the
   head, and the cheapest path crosses **151 of 287 coarse nodes above sea
   level, spanning 81,920 blocks (82 km)**. Connecting it means an 82 km, 35
   block deep seaway, not a notch. Evidence: `MarineSpillProbe`, log in
   `preview/p242-terrain-gate/`.

3. Therefore the enclosed seas are robust features of the current land/ocean
   construction: the production mask is the seed-calibrated **continentality
   level set** (`FractalCellMask.calibrated`), and a level set near the
   percolation threshold necessarily produces large finite ocean clusters.

## The mechanism already exists, and it is topologically correct

`FractalCellMask.connectedOcean(seed, cellSize, edgeDistance, edgeKeep)` builds
a mask whose land is confined to Voronoi-cell interiors while the ocean is the
thickened Voronoi **edge network**. The edge union of a Voronoi diagram is
connected, so every ocean query has a path to the same marine component. It has
never been wired into production (dead code until this analysis).

Measured with `ConnectedOceanMaskProbe` over the registered window
(512-block sampling, 257x257, three seeds; `preview/p243-connected-ocean-mask.log`):

| configuration | land share | ocean bodies | largest ocean | closed bodies |
|---|---:|---:|---:|---:|
| production `calibrated` | 0.448 / 0.449 / 0.450 | 2 / 3 / 4 | 0.993 / 0.976 / 0.880 | 0 / 0 / 1 |
| `connectedOcean(width=8000, keep=0.8)` | 0.428 / 0.448 / 0.417 | **1 / 1 / 1** | **1.000** | **0 / 0 / 0** |
| `connectedOcean(width=8500, keep=0.8)` | ~0.40 (interpolated) | 1 | 1.000 | 0 |

So the topological requirement (one ocean, no enclosed body, land share in the
registered band) is **already achievable with existing code**.

## Why we cannot simply switch it on

Rendered at the skeleton scale the mask is a **mosaic of ~49 km Voronoi cells
separated by ~16 km seaways** (`preview/p244-connected-ocean/`, seed 7, extent
200,000, elevation + hydro + contour). Every island boundary is a straight
section of a jittered grid, and the pattern repeats at the skeleton scale. That
is exactly the "completely cellular" outcome D7 already rejected once, so the
mask as-is satisfies the topology gate and fails the visual gate.

## Required construction (proposed)

Keep the guarantee, change the geometry. The guarantee only needs **one**
property:

> the land merge graph (which cell interiors are allowed to touch) must be
> **acyclic**.

A union of cells whose contact graph is a tree is simply connected, so it cannot
surround an ocean pocket; the corridors are then every contact NOT in that
forest, and they inherit connectivity from the full cell graph.

Consequences to calibrate:

* Corridors become "all non-forest contacts", i.e. roughly 2/3 of the cell
  boundaries instead of all of them — land still merges into large continents,
  but never into rings.
* Corridor geometry must be **warped and width-varied** (reuse the existing
  coastline domain warp and a low-frequency width modulation) so the network
  reads as straits and fjords rather than a lattice.
* Two scale knobs: skeleton cell size (49 km is too coarse; 4096-8192 blocks is
  the candidate band) and corridor half width (currently 8000 blocks at the
  49 km skeleton).

Open implementation question: the forest must be computable from a pure
`(seed, cell)` function to stay infinite-world safe. Candidate: a periodic
forest (torus of `P x P` cells, `P = 16..32`) whose edges are then warped, or a
deterministic bounded-window union-find. Both are implementable; the periodic
variant has a visible repeat period and must be measured against the existing
131072-block continental period.

## Acceptance gate (must be a check, report first)

On the frozen 7-seed x 9-point lattice (256-block spacing, 131072-block window):

| metric | target |
|---|---|
| `largestOceanBodyShare` | = 1.0 (single ocean) |
| `closedBodyCount` (any size) | = 0 |
| `closedDeepAreaShare` (floor < 40) | = 0 |
| land share | 0.38 - 0.42 |
| land component count / largest land share | recorded, compared with the R3 baseline |
| spill height from the registered west body to the nearest reference | < 63 |

Migration follows D5: a new terrain identity, fixtures re-derived with the
existing search tools (never edited to match), and a preview set rendered for
visual review before the gate is made blocking.

## Tooling added for this work

* `MarineSpillProbe` — bottleneck height, saddle location and land-bridge length
  between any submerged node and the certified references.
* `ConnectedOceanMaskProbe` — land share and ocean topology of both masks.
* `WetCensusProbe --head` — sub-head component census at an arbitrary head.
* `tools/run_terrain_gate_sweep.sh`, `tools/preview_connected_ocean.sh`.
* Diagnostic switch
  `-Dwegener.diagnostic.continent.maskOceanEdgeDistance=<blocks>` (+
  `maskOceanEdgeKeep`): selects the connected-ocean mask without changing the
  production profile or the default terrain identity.
