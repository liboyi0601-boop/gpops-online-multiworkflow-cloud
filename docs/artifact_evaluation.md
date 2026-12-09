# Artifact walkthrough

## Smoke test

With Bash, JDK 17, and Python 3 available, run the smoke test from the repository
root.

~~~bash
bash scripts/run_smoke.sh
python3 scripts/summarize_results.py outputs/smoke
~~~

The test runs 30 workflows with seed 311, checks that all four methods use the
same input, and validates the output metrics. The expected final smoke-test
message is `Smoke passed: 4 rows`.

| Output under `outputs/smoke/` | What to inspect |
| --- | --- |
| `algorithm44_long.csv` | Four method rows, with the same workload hash |
| `algorithm44_summary.json` | Completed status, method list, and workload settings |
| `records/` | Per-method metrics and run identifiers |

## Archived results

Use the stored SHA-256 hashes to check the bundled table and figure bytes.

~~~bash
shasum -a 256 -c results/manifests/artifact_checksums.sha256
~~~

The [results index](../results/README.md) maps the table files to the experiment
groups. Follow the [reproduction guide](reproducibility.md) to run the frozen
protocol and generate fresh summaries.
