# GPOPS · Online Workflow Scheduling in IaaS Clouds

[![Build and smoke test](https://github.com/liboyi0601-boop/gpops-online-multiworkflow-cloud/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/liboyi0601-boop/gpops-online-multiworkflow-cloud/actions/workflows/ci.yml)

GPOPS is an online scheduler for deadline-constrained scientific workflows. It
selects a ready task, then evaluates VM assignments for that task. The resource
score combines incremental rental cost, deadline and successor-path risks, and
the opportunity cost of consuming already-paid VM time that other ready tasks
could use.

This repository includes the Java simulator, workflow templates, experiment
scripts, and a set of archived results. The public experiment suite compares
GPOPS, NOSF, and an RMWS-style reimplementation.

[Quick start](#quick-start) · [Reproduce experiments](docs/reproducibility.md) · [Browse results](results/README.md) · [Cite the software](#citation)

## Quick start

Use Bash, JDK 17 (the version used in CI), and Python 3. The smoke test runs locally
with the bundled templates and Java dependency.

~~~bash
git clone https://github.com/liboyi0601-boop/gpops-online-multiworkflow-cloud.git
cd gpops-online-multiworkflow-cloud
bash scripts/run_smoke.sh
python3 scripts/summarize_results.py outputs/smoke
~~~

The smoke test builds the simulator and runs **30 mixed workflows, seed 311,
and three methods**. Success ends with **`Smoke passed: 3 rows`**.
The [per-run CSV and JSON outputs](docs/artifact_evaluation.md#smoke-test)
are written to `outputs/smoke/`.

## Experiments and results

| Goal | Start here |
| --- | --- |
| Run the six-scale comparison, component ablation, or sensitivity sweeps | [Reproduction guide](docs/reproducibility.md) and [experiment settings](docs/experiments.md) |
| Inspect the archived comparison at each workflow scale | [Main results by scale](results/paper_tables/table_main_by_scale.csv) |
| Check results provenance and file integrity | [Result files and verification](results/README.md) |
| Trace the scheduler and interpret its metrics | [Algorithm](docs/algorithm.md), [baselines](docs/baselines.md), and [metrics](docs/metrics.md) |

The main comparison uses six workflow counts from 30 to 1,000 and ten seeds.
Start with the smoke test before launching the full grid. See the
[manifest](results/manifests/paper_tables_manifest.json) for the exact provenance
of the bundled tables.

## Repository layout

| Path | Contents |
| --- | --- |
| [`src/main/java/`](src/main/java/) | Scheduler, simulator, workload generator, and experiment runner |
| [`scripts/`](scripts/) | Build, smoke test, experiment, and aggregation entry points |
| [`data/`](data/README.md) | Workflow templates and data provenance notes |
| [`results/`](results/README.md) | Archived CSV summaries and verification manifests |
| [`docs/`](docs/) | Method, simulator metrics, and experiment documentation |

## Citation

Cite the software using [`CITATION.cff`](CITATION.cff) and record the commit hash
used for your run. The initial tagged release is [v0.1.0](https://github.com/liboyi0601-boop/gpops-online-multiworkflow-cloud/tree/v0.1.0).

The project code is under the [MIT License](LICENSE). The
[workflow-template notes](data/README.md) describe the data's separate attribution
and redistribution considerations.
