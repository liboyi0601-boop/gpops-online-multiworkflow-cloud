# Contributing

Please keep experiment changes reproducible and default-off.

- Do not commit generated workloads or large experiment outputs.
- Keep random generation seed-controlled.
- Do not use post-run outcomes for online scheduling decisions.
- Document whether a baseline is official, source-compatible, or diagnostic only.
- Run `scripts/build.sh` and `scripts/run_smoke.sh` before opening a pull request.
