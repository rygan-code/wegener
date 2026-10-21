# Wegener: project review, target architecture and cleanup plan (2026-10-18)
> 2026-10-21 决策0026：魏格纳从零重构，本文件是 早期原型 的状态/计划记录，移入 history/ 归档；魏格纳现行状态见 [../STATUS.md](../STATUS.md)。

Scope: the whole `<workspace>/wegener` folder. I only read and measured. Nothing was moved, renamed or deleted. The old WSL copy and `<local-build-dir>` were not reachable from this session and are not covered.

## 1. What the review found

| Area | Measured fact | Why it hurts development |
| --- | --- | --- |
| Size | 20.9 GB, 60k files. `preview/` holds about 20.5 GB in 95 dated folders. Of that, **about 19 GB is `logs/`** inside those folders. | The real project is tiny next to its evidence, and every scan, copy or backup is slow. |
| Research code | `preview/` has **2,226 Python files, about 369,000 lines**. **1,108 of them are byte-identical copies** (for example `mesh.py` exists 46 times and `algebraic.py` 42 times). | Each stage copies the previous one and changes a few files, so there is no single current version of any algorithm. |
| Coupling | **72 of the 95 stage folders are linked by hard-coded paths**. The current candidate reads `sra1-source-frame0-integration-20261016/` and `slope-column-generation-validation-20261017/reviews/...`. Other stages read files out of earlier stages' `logs/` as inputs. | Nothing can be moved, renamed or compressed safely, and the current model can't run outside this exact folder layout. |
| Production code | Java is 110 main classes (29k lines) plus 37.5k lines of check code. The mod entry point reaches 95 classes. **15 classes (about 2,600 lines) are reachable only from tests**, for example `DepressionHierarchy`, `CoastalDomainPlanner`, `DrainageAnalysis` and `TiledTerrainSampler`. | Dead or legacy paths still have to compile, be gated and be understood. |
| Two models | The mod runs `GeneratedHydrologyService`. A `legacy-coupled` path and a static compatibility path still ship behind system properties. The newest water model (SC1, JH1, continuous bed) exists only in Python. | The research model and the shipped model diverge further with every stage, and nothing ports research into Java. |
| Gates | `build.gradle` has 19 registered tasks, and `offlineCheck` chains about 50 named checks, mostly for the older R4 stack. | A green build says little about the model that is actually being developed. |
| Git | HEAD `4f8e29e` on `hydrology/reflow-redesign`: 35 deleted and 32 modified tracked files, 23 of 300 `src` files untracked, and `preview/` is entirely untracked (with `logs/` ignored). `origin` points at the old WSL folder. | **There is no off-machine backup of current code or results.** |
| Docs | 15 Markdown files at the root, with overlapping and conflicting status: README's top note is from 10-11, `HANDOFF.md` is 100 KB and stops at SC1, `TERRAIN_HYDROLOGY_PROGRESS.md` is 320 KB. Three files (`DOCUMENTATION_REVIEW`, `FINAL_REVIEW`, `REFACTORING_SUMMARY`) only describe the 10-09 doc reorganisation. | A newcomer can't tell which status is current, which is why `HANDOFF_CURRENT.md` had to warn against reading the others. |
| Tools | `tools/` has 93 files. **41 are referenced by nothing** (no build, script or doc), mostly one-off launchers like `launch_v10_seed0.sh` and probes like `MarineProbe.jsh`. | Noise. |
| Root clutter | 17 PNG previews (about 16 MB, tracked in Git) and 6 scripts at the root. The scripts are used by Gradle and older stages, so they have to stay where they are for now. | Noise. |

The main finding: **the process, not the terrain model, is what makes development impractical.** Every small step becomes a new sealed 0.1–6 GB folder that copies all earlier code and depends on earlier folders by path. The working model never becomes a reusable library, and it never reaches the mod.

## 2. Target architecture

```
wegener/
├─ README.md                one page: what it is, how to build, current status, links
├─ docs/
│  ├─ STATUS.md             the single current status (replaces HANDOFF_CURRENT + README banners)
│  ├─ ARCHITECTURE.md  SPEC.md  PARAMETERS.md  ROADMAP.md  ENGINEERING.md
│  ├─ decisions/            one short ADR per approved decision (Streams-first, R1–R3 freeze, Cb bound, …)
│  ├─ design/               the current design/ folder
│  └─ history/              archive/, old handoffs, progress log, reorganisation reports
├─ mod/  (Gradle project, today's src/)
│  ├─ core/                 pure Java: geology, climate, hydrology, pipeline (no Minecraft imports)
│  └─ minecraft/            NeoForge adapter: chunk generator, density functions, datapack
├─ research/                ONE versioned Python package, tracked in Git
│  ├─ wegener_lab/       network/ spatial/ runtime/ material/ assembly/ independent/
│  ├─ fixtures/             small frozen inputs (JSON) the current candidate needs
│  ├─ experiments/<id>/     config + README + RESULT.md only, no code copies
│  └─ tests/
├─ golden/                  small expected outputs shared by Python and Java (the porting contract)
├─ tools/                   scripts still in use; tools/attic/ for the rest
├─ artifacts/               git-ignored run outputs (logs, big JSON), safe to regenerate
└─ lab-archive/             today's preview/, frozen read-only, compressed per stage over time
```

Principles:

1. **One copy of each algorithm.** An experiment is a config plus a result note, and it runs code from `research/wegener_lab`. A stage that needs a variant uses a branch or a flag, not a copied folder.
2. **Inputs are fixtures, outputs are artifacts.** Code never reads another experiment's `logs/`. Anything a later step depends on is promoted into `research/fixtures/` or `golden/`, and that folder is small and committed.
3. **Python is where models are designed; Java is what ships.** A model is accepted only when it has a golden fixture set, and it reaches the game only when Java reproduces those fixtures. This replaces the current gap, where the newest model never leaves Python.
4. **Three test tiers.** A fast tier (under 2 minutes: unit tests plus golden comparisons) runs on every change. A medium tier (regional regressions and preview images) runs before merging. A slow tier (in-game acceptance, multi-seed, cold cost) runs nightly or on demand. Each tier is one Gradle task.
5. **Decisions are recorded once.** An approved model change becomes an ADR in `docs/decisions/`, so later work cites it instead of asking again.
6. **Git and a real remote hold everything except `artifacts/` and `lab-archive/`.** Those two get a separate backup (an external drive or a zip per stage).

"In line with the real world", on the model side: real terrain tools (World Machine, Gaea, landlab-style pipelines) generate water per tile with overlap. They run priority-flood depression filling, flow accumulation, stream-power erosion and river width from discharge, and they test against tolerances and golden images, not formal proof seals. The current Streams candidate is far stricter than that, and it is the reason a 2.92-block endpoint needs a spec change. I suggest keeping a simpler **practical baseline** next to it as the default for shipping. That is a model decision, so it is listed as a question in section 5 and is not part of the restructure.

## 3. Migration phases

Each phase is reversible and is approved on its own. Frozen R1–R3 code is not moved until you say so.

| Phase | Work | Reversible by | Needs your OK |
| --- | --- | --- | --- |
| 0. Safety | Commit the current tree, including the 23 untracked `src` files and all docs, to a new branch `restructure/base`. Add a real private remote (GitHub) and push. Back up `preview/` (about 20.5 GB) to another drive. | Normal Git | Yes, the remote target and the backup drive |
| 1. Docs | Create `docs/`, move the root docs and `design/` and `archive/` into it as in section 2, and rewrite README as a one-page entry. `HANDOFF_CURRENT` becomes `docs/STATUS.md`. | `git mv` back | Included in the plan approval |
| 2. Tools and root | Move the 41 unreferenced tools to `tools/attic/`, and the root PNGs to `docs/history/images/`. Root scripts stay because Gradle and older stages call them. | `git mv` back | Included in the plan approval |
| 3. Research package | Copy, never move, the current candidate's modules (`network`, `spatial`, `runtime`, `material`, `assembly`, `independent`) and the exact files they read from `sra1-source-frame0`, `slope-column`, `jh1`, `p4-publication-fee` and the others into `research/`. Then show that `research/` reproduces the current package's results byte for byte. | Delete the new folder | Included in the plan approval |
| 4. Freeze evidence | Only after phase 3 matches, rename `preview/` to `lab-archive/`, mark it read-only, and point `.gitignore` at it. Older stages' hard-coded `preview/...` paths then stop working, so they are kept only as a record. | Rename back | **Yes, separately** |
| 5. Java split | Move to Gradle subprojects `mod/core` and `mod/minecraft`. Retire the `legacy-coupled` and static compatibility paths and the 15 test-only classes once their gates have a replacement. This moves frozen R1–R3 files. | `git` revert | **Yes, separately** (it moves frozen code) |
| 6. Gates | Replace the 50-check `offlineCheck` chain with `fastCheck`, `regressionCheck` and `acceptanceCheck`, keeping the R1–R3 freeze assertions inside `fastCheck`. | `git` revert | Included in phase 5 |

## 4. Cleanup list

### A. Delete: rebuildable caches (asks for delete permission first)
| Path | Size | Note |
| --- | --- | --- |
| `build/` | 85 MB, 1,452 files | Gradle output, rebuilt by any build |
| `.gradle/` | 1.7 MB | Project Gradle cache |
| `__pycache__/` (root) and 29 `__pycache__/` folders in `preview/` | about 1.7 MB | Python bytecode |

### B. Move to `docs/history/` (phase 1, reversible)
`HANDOFF.md`, `MIGRATION.md`, `DOCUMENTATION_REVIEW.md`, `FINAL_REVIEW.md`, `REFACTORING_SUMMARY.md`, `TERRAIN_HYDROLOGY_PROGRESS.md`, `.claude/plan.md` (a 10-09 plan), and the whole `archive/` folder. `IMPLEMENTATION.md` is merged into `docs/STATUS.md` and `ARCHITECTURE.md`, and the original goes to history.

### C. Move to `tools/attic/` (phase 2, reversible). Nothing references these:
`CandidateProbe.jsh CheckPoint.jsh MarineProbe.jsh Probe.jsh QuickMacroScan.jsh probe_peak_value.jsh probe_seed8_anchor.jsh audit_terrain_scale.cjs check_budget_rejection.sh diag_structure_detail.sh fix_plate_check_brace.py inspect_noise_settings.py inventory.sh isotropic_warp.py screen_continental_profiles.py terrain_preview_template.html launch_calibrated_sweep.sh launch_cross_region_sweep.sh launch_final_edge_chunks.sh launch_initial_fixture_probe.sh launch_ocean_corridor_probe.sh launch_offline_check.sh launch_regional_preview.sh launch_seed0_and_p85.sh launch_structure_probe.sh launch_v10_remaining.sh launch_v10_seed0.sh launch_v11_seed0.sh launch_v13_acceptance.sh launch_v14_acceptance.sh run_audit_when_idle.sh run_checks.sh run_coverage_matrix.sh run_coverage_sample.sh run_marine_rebase_evidence.sh run_marine_tier_probe.sh run_p205_probe.sh run_west_coast_probe.sh sweep_continent_mask.sh sweep_plain_height.sh sweep_plain_ratio.sh`
`tests/` stays complete because `pythonRegression` discovers every `test_*.py`.

### D. Move to `docs/history/images/` (phase 2): the 16 root `preview_seed12345_*.png` files and `terrain3d_seed12345_iso.png`.

### E. Experiment folders that nothing else links to (15 folders, about 167 MB)
`sra1-root-relation-zero`, `feasible-water-surface-candidate`, `sra1-shared-proof-keys`, `sra1-capability-validation`, `sra1-certified-scalar-implementation`, `sra1-symbolic-cost-diagnosis`, `sra1-joint-domain-decomposition`, `sra1-directional-water-validation`, `sra1-finite-network-water`, `budget-proof-policy-audit`, `sra1-directional-water-proposal`, `ld2-river-head-contract-review`, `streams-sequence-alignment-proposal`, `streams-aligned-complete-candidate`, `p222-r2-topology`. No code path depends on them, but they are failure evidence, so they go into `lab-archive/` with the rest, not the bin.

### F. Where the real space is (needs a separate decision, after phase 3)
About 19 GB sits in stage `logs/` folders. The biggest are `p4-real-region-acceptance` (6.5 GB), `budget50-real-p4-trial` (2.1 GB), `complete-candidate-dependency-validation` (1.6 GB), `p4-publication-fee` (1.5 GB), `prefix-work-cost-audit` (1.3 GB) and `m1-queue-groups-validation` (1.1 GB). Some later stages read files out of these logs, so they **must not be deleted now**. After phase 3 has copied every file the current candidate needs, each old stage can be zipped in place. JSON logs usually shrink 5–20× and the zip can be restored at any time. Deleting them is a later choice for you.

### G. Not touched
`src/` (frozen R1–R3 included), `gradle/`, the wrapper, `build.gradle`, `settings.gradle`, `tests/`, the used `tools/`, the root scripts `run_verify.py`, `verify_blocks.py`, `validate_datapack.py`, `validate.sh`, `preview.sh` and `env.sh` (all called by Gradle, tools or stages), and the current package `preview/p4-continuous-source-integration-20261017/`.

## 5. Open questions for you
1. Approve phases 0–3 as written? Recommended: yes, since all of it is reversible and nothing frozen moves.
2. Where should the off-machine backup go: a private GitHub repo for code and docs, plus which drive for the 20 GB of evidence?
3. Should a practical baseline water model (tile-based priority-flood, flow accumulation and stream-power erosion, tested against tolerances) become the shipping default, with the current proof-style Streams candidate kept as a research track? This would be a model decision and is not part of the restructure.

## 6. Progress (2026-10-18)

Phases 0–3 are done on local branch `restructure/base` (not pushed; no remote chosen yet).

- **Phase 0:** commit `Snapshot working tree before restructure` holds all previously uncommitted source and docs. Line endings were normalised to LF in Git (the working files keep CRLF). `preview/` is now git-ignored.
- **Phase 1:** docs are under `docs/` and history is under `docs/history/`. There is a one-page `README.md`, three decision records in `docs/decisions/`, and relative links inside the moved docs were rewritten. Links from old `preview/` reports to root docs are not rewritten, because those reports are frozen evidence.
- **Phase 2:** 41 tools are in `tools/attic/` and 17 root images in `docs/history/images/`. `build/`, `.gradle/` and every `__pycache__` were deleted.
- **Phase 3:** `research/wegener_lab/` holds the current candidate, its 13 dependency files under `vendor/`, and its fixtures (36 MB, no logs). Importing it loads no code from `preview/`. All 36 artificial regression cases were re-run from `research/` (Linux Python 3.10) and compared against the sealed `regression-attempt-02-final`. Every case meets its expectation, and the generated geometry, volumes and water blocks are identical. The only differences are timings, internal event counters, the recorded backend file path, and the listing order of failure columns in four negative cases (the same set). The original endpoint counterexample reproduces exactly. The full manufactured-domain candidate run was not repeated: it needs Windows Python, because its inputs record `E:\` absolute paths, and it is a known NO_GO.
- Still reading data from `preview/`: the frame0 source logs, the SC1 numeric table and the JH1 seal baseline (see `research/README.md`).
