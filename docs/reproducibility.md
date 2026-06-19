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

The paper-scale artifact entrypoint with the publication output directory is:

```bash
scripts/run_paper_main_rmws_scale_mixed.sh
```

## NOSF-Style Medium/Large Validation

```bash
scripts/run_nosf_style_validation.sh
```

This writes `results/paper_nosf_style_medium1000/` and
`results/paper_nosf_style_large200/`.  The exact template files are recorded in
`template_manifest.csv`.

## Bounded Ablation

```bash
scripts/run_ablation.sh
```

The ablation script runs a smaller fixed grid over GPOPS component variants:
strict mode, no committed-cost term, no positive-risk term, no successor
critical-path term, no resource-opportunity term, and no paid-residual reuse
term.

For the paper-scale ablation grid:

```bash
scripts/run_ablation_paper.sh
```

The paper-scale component ablation excludes `global-potential-strict` from
`component_ablation_summary.csv`.  Strict mode is a conservative diagnostic
variant, not the proposed method.  Its large-scale runtime overhead is audited
separately:

```bash
scripts/run_strict_diagnostic.sh
```

The strict diagnostic uses a 30-minute row-level timeout and writes
`runtime_blockers.csv` rows with
`blockerReason=strict-runtime-prohibitive` instead of stopping the full
supplementary pipeline.

## Bounded Sensitivity

```bash
scripts/run_sensitivity.sh
```

The sensitivity script runs bounded sweeps for deadline factor, execution-time
variance, transfer-size variance, and arrival intensity.  Transfer variance is
applied to generated dependency-edge data sizes before the transient workload is
written.

For the paper-scale sensitivity grid and supplementary arrival sweep:

```bash
scripts/run_sensitivity_full.sh
scripts/run_arrival_sensitivity.sh
```

To run a single sensitivity axis:

```bash
scripts/run_sensitivity_full.sh gamma
scripts/run_sensitivity_full.sh alpha
scripts/run_sensitivity_full.sh beta
```

For optional single-family stress tests:

```bash
scripts/run_family_stress.sh
```

This is appendix / reviewer-response evidence.  It is not required for the
default mixed-workload paper-table package.

## Summarize

```bash
python3 scripts/summarize_results.py results/main_mixed_scale
```

After paper-scale runs complete:

```bash
python3 scripts/summarize_paper_results.py
```

Explicit-input form:

```bash
python3 scripts/summarize_paper_results.py \
  --main results/paper_main_rmws_scale_mixed \
  --sensitivity-alpha results/paper_sensitivity_full/alpha \
  --sensitivity-beta results/paper_sensitivity_full/beta \
  --sensitivity-gamma results/paper_sensitivity_full/gamma \
  --ablation results/paper_ablation \
  --arrival results/paper_arrival_sensitivity \
  --output results/paper_tables
```

Add `--family results/paper_family_stress` only when optional family-stress
outputs should be included.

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

This repository is currently a paper-scale experiment artifact candidate.  It is
suitable for rebuilding the included clean experiment pipeline and launching the
paper-scale grids, but public artifact claims should remain conservative until
dataset-source notes, release visibility, and extended result review are
finalized.
