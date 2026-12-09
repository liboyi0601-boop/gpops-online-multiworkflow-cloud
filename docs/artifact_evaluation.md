# Artifact walkthrough

The public artifact contains the scheduler, simulator, workload generator,
experiment scripts, and archived aggregate tables. It supports a three-method
comparison of NOSF, RMWS-style, and GPOPS using the same simulator. The
[baseline guide](baselines.md) describes each implementation's scope.

## Smoke test

Run these commands from the repository root with Bash, JDK 17, and Python 3 installed.

~~~bash
bash scripts/run_smoke.sh
python3 scripts/summarize_results.py outputs/smoke
~~~

The test runs one workload with 30 workflows and seed 311 across all three
methods. It checks the output files, method keys, row count, and finiteness of
cost, violation ratios, and timing. The expected final smoke-test message is
`Smoke passed: 3 rows`.

| Output under `outputs/smoke/` | What to check |
| --- | --- |
| `algorithm44_long.csv` | Three rows with one row per method for the matched workload |
| `algorithm44_method_summary.csv` | Method names and aggregate metrics |
| `algorithm44_summary.json` | Run settings and method row counts |

Timing depends on the machine and runtime environment. The smoke test checks
that the pipeline executes and produces interpretable output.

## Archived results

Check the bundled table hashes from the repository root.

~~~bash
shasum -a 256 -c results/manifests/artifact_checksums.sha256
~~~

The [results index](../results/README.md) explains which studies are represented
in the archive. The [reproduction guide](reproducibility.md) gives the commands
and output locations for a fresh run.
