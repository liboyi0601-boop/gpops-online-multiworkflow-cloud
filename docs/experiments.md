# Experiment design

The [experiment protocol](../EXPERIMENT_PROTOCOL.json) is the executable
definition of the workload grids and seeds.

## Main mixed-scale comparison

The main comparison uses six workflow counts (30, 50, 100, 200, 500, and
1,000) and ten seeds (311, 313, 317, 331, 337, 353, 359, 367, 373, and 379).
Each method runs on the same 60 scale–seed cases. The four primary methods
produce 240 observations. Another 60 observations support the separate
comparison with the published-rule RMWS reimplementation.

The default arrival rate is 0.2, the deadline factor is 4, and both uncertainty
factors are 0.2. A workflow template is drawn from the bundled scientific DAGs
during seeded workload generation. Each job executes its methods in a fixed
order, using the same generated workload.

## Additional studies

| Group | Vary or measure |
| --- | --- |
| `environment` | Execution-time uncertainty, transfer-size uncertainty, deadline factor, and arrival rate |
| `components` | Individual terms in the GPOPS resource score |
| `flows` | Resource reference, admission, and opportunity-aware ranking |
| `weights` | Task weights and resource-score multipliers |
| `cost_gate` | Diagnostic settings for resource cost admission |
| `overhead` | Timing at selected workload scales and arrival rates |
| `mechanism` | Initial logged observations of opportunity contention |

The result analysis pairs runs by workload and seed. For overall comparisons
across scales, it averages within each seed before measuring variation across
independent seeds. See the [results index](../results/README.md) for the
separate expanded replay and timing summaries.
