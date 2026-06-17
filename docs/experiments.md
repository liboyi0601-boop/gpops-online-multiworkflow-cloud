# Experiments

## Main Mixed-Scale Experiment

```bash
scripts/run_main_mixed_scale.sh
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

Outputs are written to `results/main_mixed_scale/`.

## Ablation

`scripts/run_ablation.sh` runs a bounded component ablation for GPOPS.  It keeps
NOSF as the reference and compares strict mode plus one-component-removed
variants.

## Sensitivity

`scripts/run_sensitivity.sh` runs bounded gamma/alpha/beta/lambda sweeps.
Transfer-size beta is applied to generated transient workload edges before the
`.dat` workload is written.

## Optional Diagnostic Adapters

ROSA-style and IC-PCPD2-style adapters can be enabled manually with
`--methods=NOSF,ROSA,IC-PCPD2,RMWS-style,GPOPS`.  They are source-compatible
diagnostic adapters, not official reproductions, and are excluded from the
default main script.
