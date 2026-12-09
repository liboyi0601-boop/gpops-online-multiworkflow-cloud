# Experiments

## Main Mixed-Scale Experiment

```bash
scripts/run_paper_main_rmws_scale_mixed.sh
```

Default settings:

- mixed online multi-workflow workloads
- workflow counts: `30, 50, 100, 200, 500, 1000`
- seeds: `311, 313, 317, 331, 337, 353, 359, 367, 373, 379`
- methods: NOSF, RMWS-style, GPOPS
- arrival lambda: `0.2`
- deadline factor: `4.0`
- execution variance: `0.2`
- transfer variance: `0.2`

The paper-scale entrypoint writes to `results/paper_main_rmws_scale_mixed/`.

## NOSF-Style Medium/Large Validation

```bash
scripts/run_nosf_style_validation.sh
```

This recreates the NOSF-style workload split as closely as the included XML
templates allow:

- `small-medium`: all non-1000/997 task templates, 1000 workflows, 30 seeds
- `large`: available 997/1000 task templates, 200 workflows, 30 seeds

The exact template files are recorded in `template_manifest.csv` so the paper
does not overclaim exact template matching.

## Paper Ablation

```bash
scripts/run_ablation_paper.sh
```

Methods: NOSF, full GPOPS, and one-component-removed GPOPS variants.  Default
scales are `200,1000`; set `PAPER_ABLATION_SCALES=100,200,500,1000` to run the
larger ablation grid.

`global-potential-strict` is a conservative diagnostic variant, not the
proposed method.  It is excluded from `component_ablation_summary.csv` and can
be audited separately:

```bash
scripts/run_strict_diagnostic.sh
```

The diagnostic runs NOSF and full GPOPS on each matched case before the strict
variant, which preserves the runner's cost and timing references.
The strict diagnostic defaults to scales `100,200` and applies a 30-minute
row-level timeout.  Timeout rows are recorded in `runtime_blockers.csv` with
`blockerReason=strict-runtime-prohibitive`.

## Full Sensitivity

```bash
scripts/run_sensitivity_full.sh
```

This runs RMWS-style paper sensitivity sweeps for:

- execution variance alpha: `0.10` to `0.50`
- transfer variance beta: `0.10` to `0.50`
- deadline factor gamma: `1` to `8`

Default seeds are five seeds; set `PAPER_SEEDS` to a comma-separated ten-seed
list if runtime is acceptable.

Each axis can also be run independently:

```bash
scripts/run_sensitivity_full.sh gamma
scripts/run_sensitivity_full.sh alpha
scripts/run_sensitivity_full.sh beta
```

## Optional Single-Family Stress

```bash
scripts/run_family_stress.sh
```

Runs CyberShake, Montage, Inspiral, Sipht, and Epigenomics separately at scales
`100,500` with five seeds.

This experiment is optional appendix / reviewer-response evidence.  The primary
paper setting is mixed online multi-workflow scheduling, so single-family stress
is not included in the default paper-table pipeline.

## Arrival Sensitivity

```bash
scripts/run_arrival_sensitivity.sh
```

Runs lambda values `0.05,0.10,0.20,0.40,0.80` at scales `200,500`.

## Paper Table Aggregation

```bash
python3 scripts/summarize_paper_results.py
```

Writes tables to `outputs/paper_tables/`, including main, NOSF-style,
sensitivity, ablation, arrival sensitivity, runtime, and paired sign-test
summaries.  Family stress is included only if a family-stress input directory is
provided.
The script also accepts explicit inputs:

```bash
python3 scripts/summarize_paper_results.py \
  --main results/paper_main_rmws_scale_mixed \
  --sensitivity-alpha results/paper_sensitivity_full/alpha \
  --sensitivity-beta results/paper_sensitivity_full/beta \
  --sensitivity-gamma results/paper_sensitivity_full/gamma \
  --ablation results/paper_ablation \
  --arrival results/paper_arrival_sensitivity \
  --output outputs/paper_tables
```

To include optional family-stress tables, add
`--family results/paper_family_stress`.

## Bounded Ablation

`scripts/run_ablation.sh` runs a bounded component ablation for GPOPS.  It keeps
NOSF as the reference and compares strict mode plus one-component-removed
variants.

## Bounded Sensitivity

`scripts/run_sensitivity.sh` runs bounded gamma/alpha/beta/lambda sweeps.
Transfer-size beta is applied to generated transient workload edges before the
`.dat` workload is written.

## Optional Diagnostic Adapters

ROSA-style and IC-PCPD2-style adapters can be enabled manually with
`--methods=NOSF,ROSA,IC-PCPD2,RMWS-style,GPOPS`.  They are source-compatible
diagnostic adapters, not official reproductions, and are excluded from the
default main script.
