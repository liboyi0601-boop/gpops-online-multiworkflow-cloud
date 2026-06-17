# Experiments

## Main Mixed-Scale Experiment

```bash
scripts/run_main_mixed_scale.sh
```

Default settings:

- mixed online multi-workflow workloads
- workflow counts: `30, 50, 100, 200, 500, 1000`
- seeds: `311, 313, 317, 331, 337, 353, 359, 367, 373, 379`
- methods: NOSF, ROSA-style, IC-PCPD2-style, RMWS-style, GPOPS
- arrival lambda: `0.2`
- deadline factor: `4.0`
- execution variance: `0.2`

Outputs are written to `results/main_mixed_scale/`.

## Ablation

`scripts/run_ablation.sh` documents the planned ablation variants.  Variant
wiring is intentionally left explicit rather than hidden in the main runner.

## Sensitivity

`scripts/run_sensitivity.sh` documents the planned gamma/alpha/beta/lambda
sweeps.
