# GPOPS: Global-Potential Online Pareto Scheduler

GPOPS is a reproducible Java research artifact for deadline-constrained online multi-workflow scheduling in IaaS clouds.  It implements the proposed **Global-Potential Online Pareto Scheduler** together with NOSF, RMWS-style, and source-compatible baseline adapters under the same simulator, workload generator, and metric pipeline.

## Algorithm

**GPOPS / 42A v2** is a two-stage global-potential approximation built on the
current hierarchical online scheduling API.  At every online scheduling step it
uses only visible ready tasks, VM state, workflow deadlines, and billing-slot
information.  It is not a full ready-task by VM joint enumeration policy:
GPOPS first selects a task by task-side risk potential, then the main
`global-potential-42a-pareto-v1` path scans the full current-step VM candidate
set for that selected task.  The small bounded VM category pool is used only by
strict / diagnostic non-Pareto variants.

Main signals:

- committed incremental billing cost
- workflow deadline and positive deadline risk
- successor critical-path risk
- resource opportunity cost
- paid residual reuse reward
- full current-step VM candidate scan for the selected task
- bounded category pool only for strict diagnostic variants

## Reproducibility Status

The repository is designed to run from the repository root without absolute local paths.  Random mixed workloads are generated deterministically from seeds.  Full paper-scale results are intentionally written under `results/` or `outputs/`, which are ignored by git.

Current artifact status: **GPOPS paper-scale experiment artifact candidate**.  The code can rebuild the clean main experiment and now includes paper-scale entrypoints for RMWS-scale mixed validation, NOSF-style medium/large validation, ablation, sensitivity, arrival sensitivity, optional family stress, and paper-table aggregation.  It should still not be described as a complete official-baseline open-source reproduction artifact until release visibility and dataset licensing are finalized.

RMWS-style, ROSA-style, and IC-PCPD2-style are **source-compatible / paper-formula-inspired adapters**, not official code from the original authors.  The default main script reports NOSF, RMWS-style, and GPOPS.  ROSA-style and IC-PCPD2-style remain available only as diagnostic adapters.

## Quick Start

```bash
scripts/build.sh
scripts/run_smoke.sh
scripts/run_main_mixed_scale.sh
python3 scripts/summarize_results.py results/main_mixed_scale
```

The smoke test runs one small mixed workload and verifies that all CSV/JSON outputs are finite and present.

## Algorithms Included

| Method key | Role | Reproduction boundary |
|---|---|---|
| `nosf-original` | Main protected online baseline | Project implementation |
| `rmws-style-source-compatible` | Main RMWS-style online risk baseline | Source-compatible reimplementation, not official RMWS |
| `global-potential-42a-pareto-v1` | Main proposed GPOPS / 42A v2 | Proposed method |
| `rosa-original` | Optional diagnostic adapter | Source-compatible adapter, not official ROSA |
| `ic-pcpd2-original` | Optional diagnostic adapter | Source-compatible adapter, not official IC-PCPD2 |

## Workloads

The main experiment generates mixed online multi-workflow workloads from XML workflow templates in `data/templates/xml/`.  The default workflow counts are:

```text
30, 50, 100, 200, 500, 1000
```

The default seeds are:

```text
311, 313, 317, 331, 337, 353, 359, 367, 373, 379
```

Workflow arrivals follow a deterministic Poisson-style online process controlled by seed and `arrivalLambda=0.2`.

Execution-time variance is controlled by `--execution-variance`.  Transfer-size variance is controlled by `--transfer-variance` and is applied to cloned workflow dependency edges before the transient `.dat` workload is written.

## Metrics

Primary metrics:

- total rental cost
- resource utilization
- `PositiveTimeViolation`
- `CountViolation`
- `SuccessRate`
- scheduling/runtime overhead

Auxiliary signed metrics:

- `TimeViolation`
- `DeadlineDeviation`

`PositiveTimeViolation` is the main hard-deadline severity metric; early completion is not allowed to cancel late completion.

## Reproducing Paper Tables

Run:

```bash
scripts/run_paper_main_rmws_scale_mixed.sh
```

Expected CSV outputs in `results/main_mixed_scale/`:

- `algorithm44_long.csv`
- `algorithm44_method_summary.csv`
- `algorithm44_scale_summary.csv`
- `algorithm44_seed_summary.csv`
- `algorithm44_pareto_label_summary.csv`
- `algorithm44_runtime_summary.csv`

The runner also writes `algorithm44_summary.json`, `recommendation.json`, and `algorithm44_summary.md`.

Paper-scale experiment entrypoints are provided:

```bash
scripts/run_paper_main_rmws_scale_mixed.sh
scripts/run_nosf_style_validation.sh
scripts/run_ablation_paper.sh
scripts/run_strict_diagnostic.sh
scripts/run_sensitivity_full.sh gamma
scripts/run_sensitivity_full.sh alpha
scripts/run_sensitivity_full.sh beta
scripts/run_arrival_sensitivity.sh
python3 scripts/summarize_paper_results.py --main results/paper_main_rmws_scale_mixed --output results/paper_tables
```

The legacy `run_ablation.sh` and `run_sensitivity.sh` remain bounded quick checks.
For paper-scale ablation, `global-potential-strict` is diagnostic-only and is
run through `scripts/run_strict_diagnostic.sh`; it is excluded from the full
component ablation mean.

`scripts/run_family_stress.sh` is available as an optional appendix or
reviewer-response experiment.  It is not part of the default paper-table
pipeline because the target setting is online mixed multi-workflow scheduling
with heterogeneous workflow families arriving dynamically.

## Known Limitations

- GPOPS is a two-stage potential approximation, not full task-resource joint enumeration.
- GPOPS has higher runtime overhead than NOSF.
- RMWS-style, ROSA-style, and IC-PCPD2-style are source-compatible adapters, not official external reproductions.
- The clean artifact does not ship legacy compiled baseline classes.

## Citation

See `CITATION.cff`.

## License

This repository is released under the MIT License.  See `LICENSE`.
