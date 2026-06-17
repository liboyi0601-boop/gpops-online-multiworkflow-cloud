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

## Summarize

```bash
python3 scripts/summarize_results.py results/main_mixed_scale
```

## Clean

```bash
scripts/clean_outputs.sh
```

Generated workloads and large outputs are ignored by git.
