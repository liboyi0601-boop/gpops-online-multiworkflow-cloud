# Results and provenance

The [manifest](manifests/paper_tables_manifest.json) records the evaluated
Java source hash, experiment-protocol hash, validated run count, and SHA-256
checksums. The simulator source in this repository matches the source used
for the archived main experiment.

| Study | Archived outputs |
| --- | --- |
| Main mixed-scale comparison | [By scale](paper_tables/table_main_by_scale.csv), [overall](paper_tables/table_main_overall.csv), and [figure](figures/paper-main-scale.png) |
| Component and flow ablation | [Components](paper_tables/table_ablation.csv) and [flows](paper_tables/table_flows.csv) |
| Environmental sensitivity | [Execution time](paper_tables/table_sensitivity_alpha.csv), [transfer size](paper_tables/table_sensitivity_beta.csv), [deadline factor](paper_tables/table_sensitivity_gamma.csv), and [arrival rate](paper_tables/table_arrival_sensitivity.csv) |
| Parameter sensitivity and statistics | [Weight perturbations](paper_tables/table_weights.csv) and [paired tests](paper_tables/table_statistical_tests.csv) |
| Auxiliary RMWS comparison | [Results for both RMWS implementations](paper_tables/table_rmws_comparison.csv) |

The main figures include SMWDSA, NOSF, RMWS, and GPOPS. The archived tables
also identify the separate `rmws-published` runs. Each method has 60 matched
main cases, aggregated in ten independent seed blocks.

## Supplementary timing and mechanism summaries

- [Controlled timings](supplement/timing-controlled.csv), [timings by scale](supplement/timing-by-scale.csv),
  and [timings by arrival rate](supplement/timing-by-arrival-rate.csv)
- [Opportunity observations by seed](supplement/opportunity-by-seed.csv)
  and [selected single-choice replays](supplement/opportunity-replays.csv)

The supplementary CSVs cover the expanded timing and mechanism experiments.
The core [experiment runner](../scripts/run_unified.py) reproduces the studies
specified in the public protocol. The expanded experiments here are supplied as
summary data.

## Verify the archive

From the repository root, run the checksum verification command.

~~~bash
shasum -a 256 -c results/manifests/artifact_checksums.sha256
~~~

The checksums apply to the tracked files with LF line endings. Run outputs and
transient workloads are generated under your chosen local output directory.
