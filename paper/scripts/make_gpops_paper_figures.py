#!/usr/bin/env python3
"""Generate publication-style GPOPS paper figures from paper table CSVs.

The script is intentionally read-only with respect to experiment outputs: it
only consumes results/paper_tables/*.csv and writes figure artifacts under
paper/figures/.
"""

from __future__ import annotations

import csv
import math
from collections import defaultdict
from pathlib import Path
from typing import Iterable

try:
    import matplotlib as mpl
    import matplotlib.pyplot as plt
except ImportError as exc:  # pragma: no cover - exercised only on missing deps.
    raise SystemExit(
        "matplotlib is required to generate paper figures.\n"
        "Install it with: python3 -m pip install -r paper/requirements.txt"
    ) from exc


ROOT = Path(__file__).resolve().parents[2]
TABLE_DIR = ROOT / "results" / "paper_tables"
FIG_DIR = ROOT / "paper" / "figures"
DATA_DIR = FIG_DIR / "data"

METHOD_ORDER = [
    "nosf-original",
    "rmws-style-source-compatible",
    "global-potential-42a-pareto-v1",
]
METHOD_LABELS = {
    "nosf-original": "NOSF",
    "rmws-style-source-compatible": "RMWS-style",
    "global-potential-42a-pareto-v1": "GPOPS",
}
METHOD_COLORS = {
    "nosf-original": "#2F6B9A",
    "rmws-style-source-compatible": "#E69F00",
    "global-potential-42a-pareto-v1": "#C73E3A",
}
METHOD_MARKERS = {
    "nosf-original": "o",
    "rmws-style-source-compatible": "s",
    "global-potential-42a-pareto-v1": "D",
}

METRIC_LABELS = {
    "mean_totalRentalCost": "Total rental cost",
    "mean_positiveTimeViolationRatio": "Positive time violation ratio",
    "mean_countViolationRatio": "Count violation ratio",
    "mean_successRatePercent": "Success rate (%)",
    "mean_runtimeRatioVsNosf": "Runtime ratio vs NOSF",
    "mean_schedulingTimePerTaskMs": "Scheduling time per task (ms)",
}

ABLATION_LABELS = {
    "global-potential-without-committed-cost": "No committed\ncost",
    "global-potential-without-positive-risk": "No positive\nrisk",
    "global-potential-without-successor-critical-path": "No successor\npath",
    "global-potential-without-resource-opportunity-cost": "No resource\nopportunity",
    "global-potential-without-paid-residual-reuse": "No paid\nreuse",
}


def configure_style() -> None:
    mpl.rcParams.update(
        {
            "font.family": "serif",
            "font.serif": ["Times New Roman", "Times", "DejaVu Serif"],
            "font.size": 9,
            "axes.labelsize": 9,
            "axes.titlesize": 9,
            "legend.fontsize": 8,
            "xtick.labelsize": 8,
            "ytick.labelsize": 8,
            "axes.linewidth": 0.8,
            "lines.linewidth": 1.7,
            "lines.markersize": 4.8,
            "grid.linewidth": 0.45,
            "grid.alpha": 0.36,
            "pdf.fonttype": 42,
            "ps.fonttype": 42,
            "svg.fonttype": "none",
            "savefig.dpi": 600,
            "figure.dpi": 120,
        }
    )


def read_csv(name: str) -> list[dict[str, str]]:
    path = TABLE_DIR / name
    if not path.exists():
        raise FileNotFoundError(f"Missing required table: {path}")
    with path.open(newline="") as fh:
        return list(csv.DictReader(fh))


def number(row: dict[str, str], key: str, default: float = 0.0) -> float:
    raw = row.get(key, "")
    if raw is None or raw == "":
        return default
    try:
        return float(raw)
    except ValueError:
        return default


def fmt(value: object) -> object:
    if isinstance(value, float):
        if math.isnan(value) or math.isinf(value):
            return ""
        return f"{value:.10g}"
    return value


def write_rows(path: Path, rows: Iterable[dict[str, object]], fieldnames: list[str]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=fieldnames)
        writer.writeheader()
        for row in rows:
            writer.writerow({field: fmt(row.get(field, "")) for field in fieldnames})


def save_figure(fig: mpl.figure.Figure, stem: str) -> None:
    FIG_DIR.mkdir(parents=True, exist_ok=True)
    for ext in ("pdf", "svg", "png"):
        path = FIG_DIR / f"{stem}.{ext}"
        fig.savefig(path, bbox_inches="tight")
        if ext == "svg":
            lines = path.read_text(encoding="utf-8").splitlines()
            path.write_text("\n".join(line.rstrip() for line in lines) + "\n", encoding="utf-8")
    plt.close(fig)


def weighted_pool(
    rows: Iterable[dict[str, str]],
    group_fields: list[str],
    metric_fields: list[str],
) -> list[dict[str, object]]:
    groups: dict[tuple[str, ...], list[dict[str, str]]] = defaultdict(list)
    for row in rows:
        groups[tuple(row[field] for field in group_fields)].append(row)
    pooled: list[dict[str, object]] = []
    for key, group in sorted(groups.items()):
        out: dict[str, object] = {field: key[i] for i, field in enumerate(group_fields)}
        total_weight = sum(max(number(row, "rowCount", 1.0), 1.0) for row in group)
        out["rowCount"] = sum(number(row, "rowCount", 0.0) for row in group)
        for field in metric_fields:
            out[field] = sum(number(row, field) * max(number(row, "rowCount", 1.0), 1.0) for row in group) / total_weight
        pooled.append(out)
    return pooled


def method_rows(rows: Iterable[dict[str, object]]) -> dict[str, list[dict[str, object]]]:
    grouped: dict[str, list[dict[str, object]]] = {method: [] for method in METHOD_ORDER}
    for row in rows:
        method = str(row.get("methodKey", ""))
        if method in grouped:
            grouped[method].append(row)
    return grouped


def draw_line_panel(
    ax: mpl.axes.Axes,
    rows: list[dict[str, object]],
    x_field: str,
    y_field: str,
    title: str,
    y_label: str,
    x_label: str,
    categorical: bool = False,
) -> None:
    grouped = method_rows(rows)
    all_x = sorted({number(row, x_field) for row in rows})
    x_pos = {value: i for i, value in enumerate(all_x)}
    for method in METHOD_ORDER:
        series = sorted(grouped[method], key=lambda row: number(row, x_field))
        if not series:
            continue
        xs = [x_pos[number(row, x_field)] if categorical else number(row, x_field) for row in series]
        ys = [number(row, y_field) for row in series]
        ax.plot(
            xs,
            ys,
            label=METHOD_LABELS[method],
            color=METHOD_COLORS[method],
            marker=METHOD_MARKERS[method],
            markerfacecolor="white",
            markeredgewidth=1.2,
        )
    if categorical:
        ax.set_xticks(list(x_pos.values()), [str(int(x)) if float(x).is_integer() else f"{x:g}" for x in all_x])
    ax.set_title(title, loc="left", fontweight="bold")
    ax.set_xlabel(x_label)
    ax.set_ylabel(y_label)
    ax.grid(True, axis="both")
    ax.spines["top"].set_visible(False)
    ax.spines["right"].set_visible(False)


def main_scale_figure() -> None:
    rows = [row for row in read_csv("table_main_by_scale.csv") if row["methodKey"] in METHOD_ORDER]
    rows = sorted(rows, key=lambda row: (number(row, "scale"), METHOD_ORDER.index(row["methodKey"])))
    fields = [
        "scale",
        "methodKey",
        "rowCount",
        "mean_totalRentalCost",
        "mean_positiveTimeViolationRatio",
        "mean_countViolationRatio",
        "mean_successRatePercent",
        "mean_runtimeMs",
        "mean_schedulingTimePerTaskMs",
    ]
    write_rows(DATA_DIR / "gpops_main_scale_publication.csv", rows, fields)

    fig, axes = plt.subplots(2, 2, figsize=(7.2, 4.8), constrained_layout=True)
    panels = [
        ("mean_totalRentalCost", "(a) Cost", "Total rental cost"),
        ("mean_positiveTimeViolationRatio", "(b) Positive deadline overrun", "Positive time violation ratio"),
        ("mean_countViolationRatio", "(c) Deadline-miss count", "Count violation ratio"),
        ("mean_successRatePercent", "(d) Deadline success", "Success rate (%)"),
    ]
    for ax, (metric, title, label) in zip(axes.ravel(), panels):
        draw_line_panel(ax, rows, "scale", metric, title, label, "Workflow count", categorical=True)
    axes[0, 0].legend(loc="best", frameon=True, fancybox=False, edgecolor="#444444")
    save_figure(fig, "gpops_main_scale_publication")


def sensitivity_figure(table_name: str, stem: str, x_label: str, title_prefix: str) -> None:
    raw = [row for row in read_csv(table_name) if row["methodKey"] in METHOD_ORDER]
    metrics = [
        "mean_totalRentalCost",
        "mean_positiveTimeViolationRatio",
        "mean_countViolationRatio",
        "mean_successRatePercent",
    ]
    pooled = weighted_pool(raw, ["parameterValue", "methodKey"], metrics)
    for row in pooled:
        row["parameterValue"] = float(row["parameterValue"])
    pooled = sorted(pooled, key=lambda row: (number(row, "parameterValue"), METHOD_ORDER.index(str(row["methodKey"]))))
    fields = ["parameterValue", "methodKey", "rowCount", *metrics]
    write_rows(DATA_DIR / f"{stem}.csv", pooled, fields)

    fig, axes = plt.subplots(2, 2, figsize=(7.2, 4.8), constrained_layout=True)
    panels = [
        ("mean_totalRentalCost", "(a) Cost", "Total rental cost"),
        ("mean_positiveTimeViolationRatio", "(b) Positive overrun", "Positive time violation ratio"),
        ("mean_countViolationRatio", "(c) Count violation", "Count violation ratio"),
        ("mean_successRatePercent", "(d) Success rate", "Success rate (%)"),
    ]
    for ax, (metric, title, label) in zip(axes.ravel(), panels):
        draw_line_panel(ax, pooled, "parameterValue", metric, title, label, x_label)
    axes[0, 0].legend(loc="best", frameon=True, fancybox=False, edgecolor="#444444")
    fig.suptitle(title_prefix, y=1.02, fontsize=10, fontweight="bold")
    save_figure(fig, stem)


def arrival_figure() -> None:
    sensitivity_figure(
        "table_arrival_sensitivity.csv",
        "gpops_arrival_sensitivity_publication",
        "Arrival rate λ",
        "Arrival-pressure sensitivity",
    )


def ablation_figure() -> None:
    raw = [
        row
        for row in read_csv("table_ablation.csv")
        if row["methodKey"] in ABLATION_LABELS
    ]
    metrics = [
        "mean_deltaCostVsFullGpops",
        "mean_deltaCountViolationVsFullGpops",
        "mean_deltaSuccessRateVsFullGpops",
    ]
    pooled = weighted_pool(raw, ["methodKey"], metrics)
    order = list(ABLATION_LABELS)
    pooled.sort(key=lambda row: order.index(str(row["methodKey"])))
    fields = ["methodKey", "rowCount", *metrics]
    write_rows(DATA_DIR / "gpops_ablation_delta_publication.csv", pooled, fields)

    fig, axes = plt.subplots(1, 3, figsize=(7.4, 3.0), constrained_layout=True, sharey=True)
    panels = [
        ("mean_deltaCostVsFullGpops", "(a) Δ cost", "Cost delta vs full GPOPS"),
        ("mean_deltaCountViolationVsFullGpops", "(b) Δ count violation", "Count-violation delta"),
        ("mean_deltaSuccessRateVsFullGpops", "(c) Δ success", "Success-rate delta (pp)"),
    ]
    labels = [ABLATION_LABELS[str(row["methodKey"])].replace("\n", " ") for row in pooled]
    ys = list(range(len(labels)))
    for ax, (metric, title, ylabel) in zip(axes, panels):
        values = [number(row, metric) for row in pooled]
        colors = ["#7A7A7A" if value >= 0 else "#9DB7CF" for value in values]
        ax.barh(ys, values, color=colors, edgecolor="#333333", linewidth=0.6)
        ax.axvline(0, color="#222222", linewidth=0.8)
        ax.set_title(title, loc="left", fontweight="bold")
        ax.set_xlabel(ylabel)
        ax.set_yticks(ys, labels)
        ax.invert_yaxis()
        ax.grid(True, axis="x")
        ax.spines["top"].set_visible(False)
        ax.spines["right"].set_visible(False)
    for ax in axes[1:]:
        ax.tick_params(axis="y", labelleft=False)
    save_figure(fig, "gpops_ablation_delta_publication")


def runtime_figure() -> None:
    rows = [row for row in read_csv("table_main_overall.csv") if row["methodKey"] in METHOD_ORDER]
    rows.sort(key=lambda row: METHOD_ORDER.index(row["methodKey"]))
    fields = [
        "methodKey",
        "rowCount",
        "mean_runtimeMs",
        "mean_runtimeRatioVsNosf",
        "mean_schedulingTimePerTaskMs",
    ]
    write_rows(DATA_DIR / "gpops_runtime_overhead_publication.csv", rows, fields)

    fig, axes = plt.subplots(1, 2, figsize=(7.0, 2.55), constrained_layout=True)
    labels = [METHOD_LABELS[row["methodKey"]] for row in rows]
    xs = list(range(len(labels)))
    colors = [METHOD_COLORS[row["methodKey"]] for row in rows]
    panels = [
        ("mean_schedulingTimePerTaskMs", "(a) Per-task scheduling overhead", "Scheduling time per task (ms)"),
        ("mean_runtimeRatioVsNosf", "(b) Relative runtime", "Runtime ratio vs NOSF"),
    ]
    for ax, (metric, title, ylabel) in zip(axes, panels):
        values = [number(row, metric) for row in rows]
        ax.bar(xs, values, color=colors, edgecolor="#333333", linewidth=0.6)
        ax.set_title(title, loc="left", fontweight="bold")
        ax.set_ylabel(ylabel)
        ax.set_xticks(xs, labels, rotation=0)
        ax.grid(True, axis="y")
        ax.spines["top"].set_visible(False)
        ax.spines["right"].set_visible(False)
        for x, value in zip(xs, values):
            ax.text(x, value, f"{value:.2f}", ha="center", va="bottom", fontsize=7)
    save_figure(fig, "gpops_runtime_overhead_publication")


def pareto_figure() -> None:
    rows = [row for row in read_csv("table_main_by_scale.csv") if row["methodKey"] in METHOD_ORDER]
    rows = sorted(rows, key=lambda row: (METHOD_ORDER.index(row["methodKey"]), number(row, "scale")))
    fields = [
        "scale",
        "methodKey",
        "mean_totalRentalCost",
        "mean_positiveTimeViolationRatio",
        "mean_countViolationRatio",
        "mean_successRatePercent",
    ]
    write_rows(DATA_DIR / "gpops_cost_deadline_pareto_publication.csv", rows, fields)

    fig, axes = plt.subplots(1, 2, figsize=(7.2, 3.0), constrained_layout=True)
    panels = [
        ("mean_positiveTimeViolationRatio", "(a) Cost vs positive overrun", "Positive time violation ratio"),
        ("mean_countViolationRatio", "(b) Cost vs deadline-miss count", "Count violation ratio"),
    ]
    for ax, (metric, title, ylabel) in zip(axes, panels):
        for method in METHOD_ORDER:
            series = [row for row in rows if row["methodKey"] == method]
            xs = [number(row, "mean_totalRentalCost") for row in series]
            ys = [number(row, metric) for row in series]
            sizes = [28 + math.sqrt(max(number(row, "scale"), 1.0)) * 2.4 for row in series]
            ax.scatter(
                xs,
                ys,
                s=sizes,
                label=METHOD_LABELS[method],
                color=METHOD_COLORS[method],
                marker=METHOD_MARKERS[method],
                edgecolor="#333333",
                linewidth=0.5,
                alpha=0.88,
            )
            if method == "global-potential-42a-pareto-v1":
                for row, x, y in zip(series, xs, ys):
                    ax.annotate(str(int(number(row, "scale"))), (x, y), xytext=(3, 2), textcoords="offset points", fontsize=6)
        ax.set_xscale("log")
        ax.set_title(title, loc="left", fontweight="bold")
        ax.set_xlabel("Total rental cost (log scale)")
        ax.set_ylabel(ylabel)
        ax.grid(True, axis="both")
        ax.spines["top"].set_visible(False)
        ax.spines["right"].set_visible(False)
    axes[0].legend(loc="best", frameon=True, fancybox=False, edgecolor="#444444")
    save_figure(fig, "gpops_cost_deadline_pareto_publication")


def captions() -> None:
    text = """# GPOPS Publication Figure Captions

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
"""
    (FIG_DIR / "GPOPS_FIGURE_CAPTIONS.md").write_text(text, encoding="utf-8")


def main() -> None:
    configure_style()
    FIG_DIR.mkdir(parents=True, exist_ok=True)
    DATA_DIR.mkdir(parents=True, exist_ok=True)

    main_scale_figure()
    sensitivity_figure(
        "table_sensitivity_alpha.csv",
        "gpops_alpha_sensitivity_publication",
        "Execution variance α",
        "Execution-time variance sensitivity",
    )
    sensitivity_figure(
        "table_sensitivity_beta.csv",
        "gpops_beta_sensitivity_publication",
        "Transfer variance β",
        "Data-transfer variance sensitivity",
    )
    sensitivity_figure(
        "table_sensitivity_gamma.csv",
        "gpops_gamma_sensitivity_publication",
        "Deadline factor γ",
        "Deadline-factor sensitivity",
    )
    arrival_figure()
    ablation_figure()
    runtime_figure()
    pareto_figure()
    captions()

    print(f"Wrote figures to {FIG_DIR}")
    print(f"Wrote plotted data to {DATA_DIR}")


if __name__ == "__main__":
    main()
