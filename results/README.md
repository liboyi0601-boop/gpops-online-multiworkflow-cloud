# Results and provenance

[`paper_tables/`](paper_tables/) contains the archived tables from the public
three-method experiment suite. The [generation manifest](manifests/paper_tables_manifest.json)
records the source commit, tool versions, input directories, and table hashes.

| Study | Archived outputs |
| --- | --- |
| Main mixed-scale comparison | [By scale](paper_tables/table_main_by_scale.csv) and [overall](paper_tables/table_main_overall.csv) |
| Component ablation | [Ablation summary](paper_tables/table_ablation.csv) |
| Sensitivity | [Execution-time uncertainty](paper_tables/table_sensitivity_alpha.csv), [transfer-size uncertainty](paper_tables/table_sensitivity_beta.csv), [deadline factor](paper_tables/table_sensitivity_gamma.csv), and [arrival rate](paper_tables/table_arrival_sensitivity.csv) |
| Runtime | [Timing summary](paper_tables/table_runtime.csv) |

The NOSF-style table is an empty placeholder in this snapshot. The generation
manifest lists the studies present in the archive. The
[baseline notes](../docs/baselines.md) explain the scope of source-compatible
implementations.

The checksums apply to the tracked files with LF line endings. Verify them
from the repository root.

~~~bash
shasum -a 256 -c results/manifests/artifact_checksums.sha256
~~~

Per-run CSVs, transient workloads, and intermediate outputs are generated locally.
Follow the [reproduction guide](../docs/reproducibility.md) to run the experiments
and rebuild aggregate tables under `outputs/paper_tables/`.
