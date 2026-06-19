# Artifact Evaluation Checklist

Status: paper-scale experiment artifact candidate.  The scripts regenerate the
main clean GPOPS comparison, NOSF-style validation, ablation, sensitivity,
arrival sensitivity, optional family stress, and paper-table outputs.  The
repository should not be advertised as a complete official-baseline artifact
until public release and dataset-source notes are finalized.

## Requirements

- Java 8-compatible compiler or newer JDK
- Python 3 for result summarization
- POSIX shell

## Commands

```bash
scripts/build.sh
scripts/run_smoke.sh
scripts/run_paper_main_rmws_scale_mixed.sh
scripts/run_nosf_style_validation.sh
scripts/run_ablation_paper.sh
scripts/run_sensitivity_full.sh
scripts/run_arrival_sensitivity.sh
python3 scripts/summarize_paper_results.py
scripts/run_ablation.sh
scripts/run_sensitivity.sh
python3 scripts/summarize_results.py results/main_mixed_scale
```

`scripts/run_family_stress.sh` is intentionally optional appendix /
reviewer-response evidence, not part of the default paper-table run.

## Expected Outputs

- `algorithm44_long.csv`
- `algorithm44_method_summary.csv`
- `algorithm44_scale_summary.csv`
- `algorithm44_seed_summary.csv`
- `algorithm44_pareto_label_summary.csv`
- `algorithm44_runtime_summary.csv`
- `algorithm44_summary.json`

## Claim Verification

Use `PositiveTimeViolation`, `CountViolation`, `SuccessRate`, and cost deltas in
`algorithm44_method_summary.csv`.  Runtime overhead is reported separately and
should be interpreted as a limitation.

The default main methods are NOSF, RMWS-style, and GPOPS.  ROSA-style and
IC-PCPD2-style adapters are diagnostic only and should not be treated as
official reproduced baselines.

## Cleaning

```bash
scripts/clean_outputs.sh
```
