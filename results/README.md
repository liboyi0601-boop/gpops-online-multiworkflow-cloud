# Results Directory

This repository commits only lightweight paper artifacts:

- `paper_tables/`: summarized tables used by the manuscript.
- `manifests/`: result manifests and checksums for committed lightweight artifacts.

Large generated outputs are intentionally excluded from the main branch:

- raw `algorithm44_long.csv` files,
- transient workload `.dat` files,
- runtime logs,
- build outputs,
- intermediate experiment directories.

The excluded files can be regenerated with the scripts under `scripts/`.  Full
raw result bundles should be distributed through a GitHub Release, Zenodo, OSF,
or another archival artifact store rather than the main Git history.
