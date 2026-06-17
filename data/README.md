# Data

`data/templates/xml/` contains small scientific workflow XML templates used to
generate deterministic mixed online multi-workflow workloads.

The templates are Pegasus/DAX-style scientific workflow templates for the
CyberShake, Montage, Inspiral, Sipht, and Epigenomics families.  Before a public
artifact release, verify the exact upstream source, redistribution terms, and
preferred citation for each copied template bundle.  This repository currently
treats them as experiment templates, not as a newly authored dataset.

The runner generates transient `.dat` workloads under the chosen output
directory.  These generated workloads are not committed.

The default template set includes CyberShake, Montage, Inspiral, Sipht, and
Epigenomics sizes where available.

## Preprocessing

The runner parses XML templates into workflow DAGs, resolves parent/child data
edges from input/output file references, then generates online mixed workloads
with deterministic seed-controlled arrivals.  Execution-time variance and
transfer-size variance are applied only to generated transient workloads.

## Citation and License Boundary

The code in this repository is MIT licensed.  The workflow templates may have
their own upstream citation and redistribution expectations.  Do not describe a
public release as a complete dataset artifact until those template-source notes
are finalized.
