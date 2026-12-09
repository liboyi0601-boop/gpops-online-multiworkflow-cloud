# Reproduce the experiments

Use Bash, JDK 17, and Python 3.12. The [smoke test](artifact_evaluation.md#smoke-test)
requires only Python's standard library and finishes after a single workload.
Full experiments use a fresh JVM per job, an 8 GiB JVM heap limit, and up to
four simultaneous standard jobs. The profiling jobs run sequentially.

## Check the plan and run one case

From the repository root, install the statistical and plotting dependencies
in a virtual environment.

~~~bash
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
python scripts/run_unified.py plan --output outputs/plan
python scripts/run_unified.py freeze --output outputs/unified
python scripts/run_unified.py run --output outputs/unified --groups main --max-jobs 1
~~~

The plan records the selected jobs and reusable workload identities. Freezing
builds the simulator, runs the test suite, and hashes the inputs, source, and
execution setup. The final command runs one main workload under the four
primary methods and the auxiliary RMWS comparison.

## Run the complete grid and build tables

Use the same frozen directory to resume and finish the planned jobs. Use a
fresh directory and freeze again when changing the protocol or Java runtime.

~~~bash
python scripts/run_unified.py run --output outputs/unified
python scripts/run_unified.py validate --output outputs/unified
python scripts/analyze_unified.py --output outputs/unified
python plotting/make_gpops_paper_figures.py \
  --table-dir outputs/unified/paper_tables \
  --figure-dir outputs/unified/figures
~~~

Validation checks completion and workload pairing before the analysis reads
the results. The full grid comprises 721 jobs and 2,001 unique simulator runs.
The resulting tables and figures are written inside the chosen run directory.

To run only the primary four-method comparison without the formal registry,
use `bash scripts/run_main_mixed_scale.sh`. See the
[experiment design](experiments.md) for scales, seeds, and study groups.

The [results index](../results/README.md) lists the bundled tables and their
provenance. The expanded supplementary timing benchmark and single-choice VM
replays have their own archived summary files.
