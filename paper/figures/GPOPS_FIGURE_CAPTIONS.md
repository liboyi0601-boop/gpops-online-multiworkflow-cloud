# GPOPS Publication Figure Captions

All figures are generated from `results/paper_tables/` without rerunning Java experiments. The plotted CSVs under `paper/figures/data/` are derived from the same paper-table layer rather than directly from raw experiment directories.

## Data Boundary Notes

- The authoritative plotting layer is `results/paper_tables/` plus the derived CSVs in `paper/figures/data/`.
- Default-anchor settings are reused from the main mixed-scale run: `alpha=0.20`, `beta=0.20`, `gamma=4.0`, and `arrivalLambda=0.20` should be cited through the paper-table outputs, not through duplicate raw sensitivity folders.
- Do not cite raw duplicate anchor directories such as `results/paper_sensitivity_full/alpha/alpha-0.20/` or `results/paper_sensitivity_full/gamma/gamma-4/` in the manuscript.
- `global-potential-strict` is diagnostic-only and is excluded from the main component-ablation figure.
- ROSA / IC-PCPD2 are diagnostic adapters, not official reproduced main baselines; they are intentionally excluded from the main paper figures.
- NOSF-style validation tables are not part of the current main figure package unless an explicit NOSF-style input is generated.
- Reward-style columns such as `correctedProxyReward` are retained in source tables for audit continuity, but the main manuscript figures use cost, positive violation, count violation, success rate, runtime, and Pareto/safety style metrics.
- Family-stress results, especially CyberShake, should be treated as optional limitation or reviewer-response evidence rather than a main-result claim.

PACM/HEPGA-style methods are not used in these main figures; the main paper methods are NOSF, RMWS-style source-compatible baseline, and GPOPS.

## Fig. Main Scale Results

Mean performance over the mixed online multi-workflow workload as the workflow count increases. The panels report total rental cost, positive deadline-overrun ratio, deadline-miss count ratio, and deadline success rate. Lower is better for cost and violation metrics; higher is better for success rate.

## Fig. Execution-Variance Sensitivity

Sensitivity to task execution-time variance α. Values are pooled over the paper sensitivity scales and seeds. The figure tests whether GPOPS keeps its cost-deadline advantage as execution uncertainty increases.

## Fig. Transfer-Variance Sensitivity

Sensitivity to data-transfer variance β. Values are pooled over the paper sensitivity scales and seeds. This is suitable for the appendix if space is limited.

## Fig. Deadline-Factor Sensitivity

Sensitivity to deadline factor γ. The plotted values use the completed feasible sensitivity rows; blocked or infeasible settings are not fabricated. This figure should be described as a cost-deadline trade-off analysis rather than a universal dominance claim over RMWS-style.

## Fig. Arrival-Pressure Sensitivity

Sensitivity to online workflow arrival rate λ. The figure evaluates whether GPOPS remains stable when workflow arrival pressure changes.

## Fig. Component Ablation

Impact of removing individual GPOPS potential components. Bars show deltas relative to full GPOPS; zero means equal to full GPOPS. The strict diagnostic variant is excluded from this full component-ablation figure because it is a conservative diagnostic method rather than the proposed method. The paid-residual-reuse ablation has mixed behavior and should be discussed as a nuanced component/limitation rather than as uniformly positive evidence.

## Fig. Runtime Overhead

Runtime overhead of the main methods. GPOPS has higher relative runtime than NOSF, but the per-task scheduling overhead remains in the millisecond-level range.

## Fig. Cost-Deadline Pareto View

Cost-deadline trade-off over the main mixed-scale results. Points are scale-level means; lower-left is better. The cost axis is log-scaled for readability across workflow counts.
