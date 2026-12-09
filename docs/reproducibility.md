# Reproduce the public experiments

Run the commands below from the repository root using Bash, a JDK, and Python 3.
GitHub Actions uses JDK 17. Start with the [smoke test](artifact_evaluation.md#smoke-test)
to check your installation. The full comparison covers six scales and ten seeds
and can take substantially longer.

## Main comparison

~~~bash
bash scripts/run_paper_main_rmws_scale_mixed.sh
~~~

The runner uses workflow counts of 30, 50, 100, 200, 500, and 1,000. Each
scale–seed workload is evaluated under NOSF, RMWS-style, and GPOPS. See
[experiment settings](experiments.md#main-mixed-scale-experiment) for
the parameters and seed list.

Default results are written to `results/paper_main_rmws_scale_mixed/`. The runner
accepts an output directory as its first argument and resumes existing runs in
that directory. Use a fresh directory for a fresh run.

| Run file | Contents |
| --- | --- |
| `algorithm44_long.csv` | One row per method, workflow count, and seed |
| `algorithm44_method_summary.csv` | Summaries grouped by method |
| `algorithm44_scale_summary.csv` | Summaries grouped by method and workflow count |
| `algorithm44_seed_summary.csv` | Summaries grouped by method and seed |
| `algorithm44_runtime_summary.csv` | Timing and runtime ratios |
| `algorithm44_summary.json` | Run settings and completion counts |

## Additional experiments

| Study | Command | Default run directory |
| --- | --- | --- |
| Component ablation | `bash scripts/run_ablation_paper.sh` | `results/paper_ablation/` |
| Execution-time sensitivity | `bash scripts/run_sensitivity_full.sh alpha` | `results/paper_sensitivity_full/alpha/` |
| Transfer-size sensitivity | `bash scripts/run_sensitivity_full.sh beta` | `results/paper_sensitivity_full/beta/` |
| Deadline-factor sensitivity | `bash scripts/run_sensitivity_full.sh gamma` | `results/paper_sensitivity_full/gamma/` |
| Arrival-rate sensitivity | `bash scripts/run_arrival_sensitivity.sh` | `results/paper_arrival_sensitivity/` |
| NOSF-style validation | `bash scripts/run_nosf_style_validation.sh` | `results/paper_nosf_style_medium1000/` and `results/paper_nosf_style_large200/` |
| Strict-mode timing diagnostic | `bash scripts/run_strict_diagnostic.sh` | `results/paper_strict_diagnostic/` |
| Optional single-family stress test | `bash scripts/run_family_stress.sh` | `results/paper_family_stress/` |

The ablation and strict-mode scripts write their generated tables under
`tables/` in their respective run directories. The bounded
`scripts/run_ablation.sh` and `scripts/run_sensitivity.sh` commands exercise
smaller grids. See [the experiment settings](experiments.md) for which variants
and workloads each script uses.

## Rebuild the summary tables

After producing the run CSVs, aggregate the available experiment directories.

~~~bash
python3 scripts/summarize_paper_results.py --output outputs/paper_tables
~~~

Without input arguments, the script scans the default run directories. Use
`--help` for options to select specific inputs. The aggregate tables written
under `outputs/paper_tables/` are separate from the
[archived tables](../results/README.md). Timing comparisons require comparable
hardware and runtime conditions.

## Remove local build products

`bash scripts/clean_outputs.sh` removes the build and smoke outputs and the
local main mixed-scale run directory. Keep any results you want to retain before running
it.
