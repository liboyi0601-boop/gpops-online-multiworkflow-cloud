# Methods in the public simulator

| Method | Result key | Implementation |
| --- | --- | --- |
| NOSF | `nosf-original` | NOSF as implemented in this project |
| RMWS-style | `rmws-style-source-compatible` | Source-compatible risk-based reimplementation inspired by RMWS |
| GPOPS | `global-potential-42a-pareto-v1` | Main GPOPS mode in this artifact |
| ROSA-style | `rosa-original` | Source-compatible diagnostic adapter |
| IC-PCPD2-style | `ic-pcpd2-original` | Source-compatible diagnostic adapter |

The default mixed-workload comparison runs NOSF, RMWS-style, and GPOPS under
the same simulator, arrival model, and metric pipeline. RMWS-style,
ROSA-style, and IC-PCPD2-style are implementations maintained in this project.
For a separate diagnostic run, select the optional adapters with
`--methods=NOSF,ROSA,IC-PCPD2,RMWS-style,GPOPS`.
