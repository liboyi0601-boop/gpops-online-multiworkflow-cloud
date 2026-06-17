# Artifact Evaluation Checklist

## Requirements

- Java 8-compatible compiler or newer JDK
- Python 3 for result summarization
- POSIX shell

## Commands

```bash
scripts/build.sh
scripts/run_smoke.sh
scripts/run_main_mixed_scale.sh
python3 scripts/summarize_results.py results/main_mixed_scale
```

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

## Cleaning

```bash
scripts/clean_outputs.sh
```
