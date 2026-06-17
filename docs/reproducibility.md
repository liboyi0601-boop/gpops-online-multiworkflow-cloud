# Reproducibility

Run all commands from the repository root.

## Build

```bash
scripts/build.sh
```

## Smoke

```bash
scripts/run_smoke.sh
```

## Main Mixed-Scale Experiment

```bash
scripts/run_main_mixed_scale.sh
```

This is the main clean script for NOSF, RMWS-style, and GPOPS.  It is a
paper-scale regeneration entrypoint, not a quick unit test; runtime depends on
CPU load and Java VM warmup.

## Bounded Ablation

```bash
scripts/run_ablation.sh
```

The ablation script runs a smaller fixed grid over GPOPS component variants:
strict mode, no committed-cost term, no positive-risk term, no successor
critical-path term, no resource-opportunity term, and no paid-residual reuse
term.

## Bounded Sensitivity

```bash
scripts/run_sensitivity.sh
```

The sensitivity script runs bounded sweeps for deadline factor, execution-time
variance, transfer-size variance, and arrival intensity.  Transfer variance is
applied to generated dependency-edge data sizes before the transient workload is
written.

## Summarize

```bash
python3 scripts/summarize_results.py results/main_mixed_scale
```

## Clean

```bash
scripts/clean_outputs.sh
```

Generated workloads and large outputs are ignored by git.

## Expected Runtime Class

- Smoke: intended as a quick local check.
- Ablation/sensitivity: bounded grids; use them to verify artifact wiring before
  launching larger experiments.
- Main mixed-scale: can take substantially longer because it spans six scales
  and ten seeds.  Run it on an otherwise quiet machine if runtime comparisons
  matter.

## Artifact Status

This repository is currently a clean reproducibility pre-release.  It is suitable
for rebuilding the included clean experiment pipeline, but public artifact claims
should remain conservative until dataset-source notes, release visibility, and
extended result review are finalized.
