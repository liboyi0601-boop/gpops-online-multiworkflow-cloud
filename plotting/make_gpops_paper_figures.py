#!/usr/bin/env python3
"""Generate publication-style GPOPS paper figures from paper table CSVs.

The original fonts, colors and panel layouts are retained. Inputs must be a
complete new-protocol analysis bundle; outputs include plotted data and source
provenance. Experiment inputs and analysis tables are read-only.
"""

from __future__ import annotations

import csv
import math
import hashlib
import json
import re
import tempfile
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


ROOT = Path(__file__).resolve().parents[1]
TABLE_DIR = ROOT / "results" / "unified_20261025" / "paper_tables"
FIG_DIR = ROOT / "results" / "unified_20261025" / "figures"
DATA_DIR = FIG_DIR / "data"

METHOD_ORDER = ["nosf", "rmws", "gpops", "smwdsa"]
COMPARISON_ORDER = ["rmws", "rmws-published"]
METHOD_LABELS = {name: name for name in [*METHOD_ORDER, "rmws-published"]}
METHOD_COLORS = {"nosf": "#12C2D8", "rmws": "#FFE15B", "gpops": "#F05A28",
                 "smwdsa": "#8B5CF6", "rmws-published": "#806000"}
METHOD_MARKERS = {"nosf": "o", "rmws": "s", "gpops": "D", "smwdsa": "^", "rmws-published": "v"}
PRIMARY_METRICS = ["mean_totalRentalCost", "mean_positiveTimeViolationRatio",
                   "mean_countViolationRatio", "mean_successRatePercent"]
RATIO_METRICS = {"mean_positiveTimeViolationRatio", "mean_countViolationRatio"}
ABLATION_LABELS = {
    "without-committed-cost": "No committed\ncost",
    "without-positive-risk": "No positive\nrisk",
    "without-successor-critical-path": "No successor\npath",
    "without-resource-opportunity-cost": "No resource\nopportunity",
    "without-paid-residual-reuse": "No paid\nreuse",
}
FORMATS = ("pdf", "svg", "png")
RASTER_DPI = None
PROVENANCE = {}
TABLE_HASHES = {}
FIGURE_ROWS = {}
GENERATED_FIGURES = []


def configure_style() -> None:
    mpl.rcParams.update(
        {
            "font.family": "serif",
            "font.serif": ["Times New Roman", "Times", "DejaVu Serif"],
            "font.size": 6.7,
            "axes.labelsize": 6.7,
            "axes.titlesize": 7.0,
            "legend.fontsize": 5.9,
            "xtick.labelsize": 5.8,
            "ytick.labelsize": 5.8,
            "axes.linewidth": 0.8,
            "axes.facecolor": "#FFFFFF",
            "figure.facecolor": "#FFFFFF",
            "lines.linewidth": 1.15,
            "lines.markersize": 3.1,
            "grid.color": "#D9DDE7",
            "grid.linewidth": 0.36,
            "grid.alpha": 0.72,
            "pdf.fonttype": 42,
            "ps.fonttype": 42,
            "svg.fonttype": "none",
            "savefig.dpi": 600,
            "figure.dpi": 120,
        }
    )


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with Path(path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_csv(name: str | Path) -> list[dict[str, str]]:
    path = Path(name)
    if not path.is_absolute():
        path = TABLE_DIR / path
    if not path.exists():
        raise ValueError(f"Missing required table: {path}")
    with path.open(newline="") as fh:
        rows = list(csv.DictReader(fh))
    if not rows:
        raise ValueError(f"Empty required table: {path}")
    TABLE_HASHES[str(path)] = file_sha256(path)
    return rows


def number(row: dict, key: str, default=None) -> float:
    raw = row.get(key)
    if raw is None or raw == "":
        raise ValueError(f"Missing required numeric field {key}")
    try:
        value = float(raw)
    except (TypeError, ValueError) as error:
        raise ValueError(f"Invalid numeric field {key}: {raw}") from error
    if not math.isfinite(value):
        raise ValueError(f"Nonfinite numeric field {key}")
    return value


def fmt(value: object) -> object:
    if isinstance(value, float):
        if not math.isfinite(value):
            raise ValueError("A plotted numeric value must be finite")
        return f"{value:.10g}"
    if isinstance(value, (list, dict)):
        return json.dumps(value, sort_keys=True, separators=(",", ":"))
    return "" if value is None else value


def source_run_ids(row: dict) -> list[str]:
    raw = row.get("runIds")
    try:
        result = json.loads(raw) if isinstance(raw, str) else raw
    except (ValueError, TypeError) as error:
        raise ValueError("Malformed source runIds") from error
    if not isinstance(result, list) or not result or any(not isinstance(item, str) for item in result):
        raise ValueError("Missing source runIds")
    if len(result) != len(set(result)):
        raise ValueError("Duplicate source runIds inside one point")
    return result


def write_rows(path: Path, rows: Iterable[dict[str, object]], fieldnames: list[str]) -> None:
    rows = list(rows)
    if not rows:
        raise ValueError(f"No plotted rows for {path.stem}")
    fields = list(dict.fromkeys([*fieldnames, *sorted({key for row in rows for key in row})]))
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=fields)
        writer.writeheader()
        for row in rows:
            writer.writerow({field: fmt(row.get(field)) for field in fields})
    FIGURE_ROWS[path.stem] = rows


def save_figure(fig: mpl.figure.Figure, stem: str, close: bool = True) -> None:
    FIG_DIR.mkdir(parents=True, exist_ok=True)
    if PROVENANCE.get("syntheticFixture") and not getattr(fig, "_synthetic_marked", False):
        fig.text(.5, -.01, "SYNTHETIC FIXTURE — verification only", ha="center", fontsize=5, color="#666666")
        fig._synthetic_marked = True
    artifacts = {}
    for ext in FORMATS:
        path = FIG_DIR / f"{stem}.{ext}"
        kwargs = {"dpi": RASTER_DPI} if ext == "png" and RASTER_DPI is not None else {}
        fig.savefig(path, bbox_inches="tight", **kwargs)
        if ext == "svg":
            lines = path.read_text(encoding="utf-8").splitlines()
            path.write_text("\n".join(line.rstrip() for line in lines) + "\n", encoding="utf-8")
        artifacts[path.name] = file_sha256(path)
    rows = FIGURE_ROWS[stem]
    metadata = {**PROVENANCE, "figureStem": stem, "artifacts": artifacts,
        "plotData": f"data/{stem}.csv", "plotDataSha256": file_sha256(DATA_DIR / f"{stem}.csv"),
        "sourceTablesSha256": dict(TABLE_HASHES),
        "sourceRunIds": sorted({rid for row in rows for rid in source_run_ids(row)}),
        "pointSampleSizes": sorted({int(number(row, "n")) for row in rows}),
        "ratioDisplayMultiplier": 100, "dataCsvRatioUnit": "raw ratio; paired delta fields are already percentage points"}
    (FIG_DIR / f"{stem}.provenance.json").write_text(json.dumps(metadata, indent=2, sort_keys=True) + "\n")
    GENERATED_FIGURES.append(stem)
    if close:
        plt.close(fig)


def style_axis(ax: mpl.axes.Axes, grid_axis: str = "y", zero_bottom: bool = True) -> None:
    ax.grid(True, axis=grid_axis, linestyle="--")
    ax.set_axisbelow(True)
    ax.spines["top"].set_visible(True)
    ax.spines["right"].set_visible(True)
    for spine in ax.spines.values():
        spine.set_color("#333333")
        spine.set_linewidth(0.72)
    if zero_bottom:
        ax.set_ylim(bottom=0)


def place_legend(ax: mpl.axes.Axes, loc: str = "lower left") -> None:
    legend = ax.legend(
        loc=loc,
        frameon=True,
        fancybox=False,
        edgecolor="#444444",
        facecolor="#FFFFFF",
        framealpha=0.92,
        borderpad=0.25,
        handlelength=0.95,
        labelspacing=0.18,
        handletextpad=0.35,
    )
    if legend is not None:
        legend.get_frame().set_linewidth(0.65)


def ci95_for_metric(row: dict[str, object], metric: str) -> float:
    suffix = metric.removeprefix("mean_")
    key = f"ci95_{suffix}"
    if metric == "mean_deltaSuccessRateVsFullGpops" and row.get(key) in (None, ""):
        key = "ci95_deltaCountViolationVsFullGpops"  # Exact sign reversal of the same paired difference.
    ci = number(row, key)
    if ci < 0:
        raise ValueError(f"Negative CI width: {key}")
    return ci * 100 if metric in RATIO_METRICS else ci


def weighted_pool(rows: Iterable[dict], group_fields: list[str], metric_fields: list[str]) -> list[dict]:
    """Retain prepooled seed statistics; scale means cannot reconstruct their CI."""
    groups = {}
    for row in rows:
        key = tuple(row[field] for field in group_fields)
        if key in groups:
            raise ValueError("Duplicate or unpooled scale rows: use the analysis seed-block table")
        for metric in metric_fields:
            number(row, metric)
            ci95_for_metric(row, metric)
        groups[key] = dict(row)
    return [groups[key] for key in sorted(groups)]


def method_rows(rows: Iterable[dict], methods=None) -> dict[str, list[dict]]:
    methods = METHOD_ORDER if methods is None else methods
    grouped = {method: [] for method in methods}
    for row in rows:
        method = str(row.get("methodKey", ""))
        if method in grouped:
            grouped[method].append(row)
    return grouped


def display_value(row: dict[str, object], metric: str) -> float:
    value = number(row, metric)
    return value * 100 if metric in RATIO_METRICS else value


def selected_rows(table_name: str, methods, x_field: str) -> list[dict]:
    raw = read_csv(table_name)
    if any(row["methodKey"] not in METHOD_LABELS for row in raw):
        raise ValueError("Unknown or legacy algorithm identity in " + table_name)
    rows = [row for row in raw if row["methodKey"] in methods]
    values = {row[x_field] for row in rows}
    if not values or {(row[x_field], row["methodKey"]) for row in rows} != {(x, method) for x in values for method in methods}:
        raise ValueError("Missing method/coordinate in " + table_name)
    if len(rows) != len(values) * len(methods):
        raise ValueError("Duplicate plotted method/coordinate")
    return sorted(rows, key=lambda row: (number(row, x_field), methods.index(row["methodKey"])))


def format_x_label(value: float) -> str:
    if float(value).is_integer():
        return str(int(value))
    return f"{value:g}"


def draw_grouped_bar_panel(
    ax: mpl.axes.Axes,
    rows: list[dict[str, object]],
    x_field: str,
    y_field: str,
    title: str,
    y_label: str,
    x_label: str,
    categorical: bool = False,
    methods=None,
) -> None:
    methods = METHOD_ORDER if methods is None else methods
    grouped = method_rows(rows, methods)
    all_x = sorted({number(row, x_field) for row in rows})
    x_pos = {value: i for i, value in enumerate(all_x)}
    group_width = 0.78
    bar_width = group_width / len(methods)
    for method_index, method in enumerate(methods):
        by_x = {number(row, x_field): row for row in grouped[method]}
        xs: list[float] = []
        ys: list[float] = []
        yerrs: list[float] = []
        for value in all_x:
            row = by_x.get(value)
            if row is None:
                continue
            xs.append(x_pos[value] - group_width / 2 + bar_width / 2 + method_index * bar_width)
            ys.append(display_value(row, y_field))
            yerrs.append(ci95_for_metric(row, y_field) or 0.0)
        if not xs:
            continue
        ax.bar(
            xs,
            ys,
            width=bar_width * 0.88,
            label=METHOD_LABELS[method],
            color=METHOD_COLORS[method],
            edgecolor="#1F2430",
            linewidth=0.45,
            yerr=yerrs if any(yerrs) else None,
            error_kw={"elinewidth": 0.45, "ecolor": "#555555", "capsize": 1.2, "capthick": 0.45},
        )
    ax.set_xticks(list(x_pos.values()), [format_x_label(x) for x in all_x])
    ax.set_title(title, loc="left", fontweight="bold")
    ax.set_xlabel(x_label)
    ax.set_ylabel(y_label)
    lower_interval = min(display_value(row, y_field) - ci95_for_metric(row, y_field) for row in rows)
    style_axis(ax, grid_axis="y", zero_bottom=lower_interval >= 0)
    if y_field == "mean_totalRentalCost":
        ax.ticklabel_format(axis="y", style="sci", scilimits=(0, 0), useMathText=True)


def draw_line_panel(
    ax: mpl.axes.Axes,
    rows: list[dict[str, object]],
    x_field: str,
    y_field: str,
    title: str,
    y_label: str,
    x_label: str,
    categorical: bool = False,
    methods=None,
) -> None:
    methods = METHOD_ORDER if methods is None else methods
    grouped = method_rows(rows, methods)
    all_x = sorted({number(row, x_field) for row in rows})
    x_pos = {value: i for i, value in enumerate(all_x)}
    for method in methods:
        series = sorted(grouped[method], key=lambda row: number(row, x_field))
        if not series:
            continue
        xs = [x_pos[number(row, x_field)] if categorical else number(row, x_field) for row in series]
        ys = [display_value(row, y_field) for row in series]
        ax.errorbar(
            xs,
            ys,
            yerr=[ci95_for_metric(row, y_field) for row in series],
            elinewidth=.45, capsize=1.2, capthick=.45,
            label=METHOD_LABELS[method],
            color=METHOD_COLORS[method],
            marker=METHOD_MARKERS[method],
            markerfacecolor="white",
            markeredgewidth=0.85,
        )
    if categorical:
        ax.set_xticks(list(x_pos.values()), [format_x_label(x) for x in all_x])
        if len(all_x) >= 5:
            for label in ax.get_xticklabels():
                label.set_rotation(25)
                label.set_ha("right")
    else:
        ax.set_xticks(all_x, [format_x_label(x) for x in all_x])
    ax.set_title(title, loc="left", fontweight="bold")
    ax.set_xlabel(x_label)
    ax.set_ylabel(y_label)
    lower_interval = min(display_value(row, y_field) - ci95_for_metric(row, y_field) for row in rows)
    style_axis(ax, grid_axis="both", zero_bottom=lower_interval >= 0)
    if y_field == "mean_totalRentalCost":
        ax.ticklabel_format(axis="y", style="sci", scilimits=(0, 0), useMathText=True)


def main_scale_figure(methods=None, stem="gpops_main_scale_publication") -> None:
    methods = METHOD_ORDER if methods is None else methods
    rows = selected_rows("table_main_by_scale.csv", methods, "scale")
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
    write_rows(DATA_DIR / f"{stem}.csv", rows, fields)

    fig, axes = plt.subplots(2, 2, figsize=(3.45, 3.18), constrained_layout=True)
    panels = [
        ("mean_totalRentalCost", "(a) Total cost", "Total cost ($)"),
        ("mean_positiveTimeViolationRatio", "(b) Positive time violation", "Positive time violation (%)"),
        ("mean_countViolationRatio", "(c) Deadline-miss ratio", "Deadline-miss ratio (%)"),
        ("mean_successRatePercent", "(d) Deadline success", "Success rate (%)"),
    ]
    for ax, (metric, title, label) in zip(axes.ravel(), panels):
        draw_grouped_bar_panel(ax, rows, "scale", metric, title, label, "Workflow count", categorical=True, methods=methods)
    place_legend(axes[0, 0], loc="upper left")
    save_figure(fig, stem)


def sensitivity_figure(
    table_name: str,
    stem: str,
    x_label: str,
    title_prefix: str,
    legend_loc: str = "lower right",
    categorical_x: bool = False,
    methods=None,
) -> None:
    methods = METHOD_ORDER if methods is None else methods
    raw = selected_rows(table_name, methods, "parameterValue")
    metrics = [
        "mean_totalRentalCost",
        "mean_positiveTimeViolationRatio",
        "mean_countViolationRatio",
        "mean_successRatePercent",
    ]
    pooled = weighted_pool(raw, ["parameterValue", "methodKey"], metrics)
    for row in pooled:
        row["parameterValue"] = float(row["parameterValue"])
    pooled = sorted(pooled, key=lambda row: (number(row, "parameterValue"), methods.index(str(row["methodKey"]))))
    fields = ["parameterValue", "methodKey", "rowCount", *metrics]
    write_rows(DATA_DIR / f"{stem}.csv", pooled, fields)

    fig, axes = plt.subplots(2, 2, figsize=(3.45, 3.18), constrained_layout=True)
    panels = [
        ("mean_totalRentalCost", "(a) Total cost", "Total cost ($)"),
        ("mean_positiveTimeViolationRatio", "(b) Positive time violation", "Positive time violation (%)"),
        ("mean_countViolationRatio", "(c) Deadline-miss ratio", "Deadline-miss ratio (%)"),
        ("mean_successRatePercent", "(d) Success rate", "Success rate (%)"),
    ]
    for ax, (metric, title, label) in zip(axes.ravel(), panels):
        draw_line_panel(ax, pooled, "parameterValue", metric, title, label, x_label, categorical=categorical_x, methods=methods)
    place_legend(axes[0, 0], loc=legend_loc)
    fig.suptitle(title_prefix, y=1.015, fontsize=7.4, fontweight="bold")
    save_figure(fig, stem)


def arrival_figure() -> None:
    sensitivity_figure(
        "table_arrival_sensitivity.csv",
        "gpops_arrival_sensitivity_publication",
        "Arrival rate λ",
        "Arrival-pressure sensitivity",
        categorical_x=True,
    )


def internal_delta_figure(table_name: str, stem: str, labels: dict, success_panel=False) -> None:
    raw = [row for row in read_csv(table_name) if row["variantKey"] in labels]
    metrics = ["mean_deltaCostVsFullGpops", "mean_deltaCountViolationVsFullGpops",
               "mean_deltaSuccessRateVsFullGpops" if success_panel else "mean_deltaPositiveTimeViolationVsFullGpops"]
    rows = weighted_pool(raw, ["variantKey"], metrics)
    if success_panel:
        for row in rows:
            # Success is exactly the negative of the same paired miss-rate difference.
            row["ci95_deltaSuccessRateVsFullGpops"] = row["ci95_deltaCountViolationVsFullGpops"]
    if {row["variantKey"] for row in rows} != set(labels):
        raise ValueError(f"Missing GPOPS internal variant in {table_name}")
    rows.sort(key=lambda row: list(labels).index(row["variantKey"]))
    write_rows(DATA_DIR / f"{stem}.csv", rows, ["variantKey", "n", "runIds", *metrics])
    height = max(4.15, len(rows) * .30 + 1.5)
    fig, axes = plt.subplots(3, 1, figsize=(3.45, height), constrained_layout=True, sharey=True)
    panels = [(metrics[0], "(a) Δ cost", "Cost delta vs full gpops"),
              (metrics[1], "(b) Δ deadline-miss ratio", "Deadline-miss delta (pp)"),
              (metrics[2], "(c) Δ success" if success_panel else "(c) Δ positive violation",
               "Success-rate delta (pp)" if success_panel else "Positive violation delta (pp)")]
    positions = list(range(len(rows)))
    for ax, (metric, title, xlabel) in zip(axes, panels):
        values = [number(row, metric) for row in rows]
        colors = ["#7A7A7A" if value >= 0 else "#9DB7CF" for value in values]
        ax.barh(positions, values, xerr=[ci95_for_metric(row, metric) for row in rows], color=colors,
                edgecolor="#333333", linewidth=.45,
                error_kw={"elinewidth": .45, "ecolor": "#555555", "capsize": 1.2, "capthick": .45})
        ax.axvline(0, color="#222222", linewidth=.7)
        ax.set_title(title, loc="left", fontweight="bold");ax.set_xlabel(xlabel)
        ax.set_yticks(positions, [labels[row["variantKey"]].replace("\n", " ") for row in rows])
        style_axis(ax, grid_axis="x", zero_bottom=False)
    axes[0].invert_yaxis()
    save_figure(fig, stem)


def ablation_figure() -> None:
    internal_delta_figure("table_ablation.csv", "gpops_ablation_delta_publication", ABLATION_LABELS, success_panel=True)


def runtime_figure() -> None:
    alpha = selected_rows("table_sensitivity_alpha.csv", METHOD_ORDER, "parameterValue")
    gamma = selected_rows("table_sensitivity_gamma.csv", METHOD_ORDER, "parameterValue")
    for row in alpha + gamma:
        row["mean_resourceUtilizationPercent"] = number(row, "mean_resourceUtilization") * 100
        row["ci95_resourceUtilizationPercent"] = number(row, "ci95_resourceUtilization") * 100
    data = [{**row, "panel": panel} for panel, rows in
            [("resource-execution-variance", alpha), ("resource-deadline-factor", gamma),
             ("runtime-execution-variance", alpha), ("runtime-deadline-factor", gamma)] for row in rows]
    stems = ["gpops_resource_runtime_publication", "gpops_runtime_overhead_publication"]
    for stem in stems:
        write_rows(DATA_DIR / f"{stem}.csv", data, ["panel", "parameterValue", "methodKey", "n", "runIds"])
    fig, axes = plt.subplots(2, 2, figsize=(3.35, 2.85), constrained_layout=True)
    panels = [(alpha, "mean_resourceUtilizationPercent", "(a) Utilization, α", "α", "Utilization (%)"),
              (gamma, "mean_resourceUtilizationPercent", "(b) Utilization, γ", "γ", ""),
              (alpha, "mean_schedulingTimePerTaskMs", "(c) Scheduling overhead, α", "α", "ms/task"),
              (gamma, "mean_schedulingTimePerTaskMs", "(d) Scheduling overhead, γ", "γ", "")]
    for ax, (rows, metric, title, xlabel, ylabel) in zip(axes.ravel(), panels):
        draw_grouped_bar_panel(ax, rows, "parameterValue", metric, title, ylabel, xlabel, categorical=True)
        labels = ax.get_xticklabels()
        for index, label in enumerate(labels):
            if len(labels) >= 8 and index % 2: label.set_visible(False)
            if len(labels) >= 7: label.set_rotation(25);label.set_ha("right")
    place_legend(axes[0, 0], loc="lower left")
    for stem in stems: save_figure(fig, stem, close=False)
    plt.close(fig)


def supplementary_internal_figures() -> None:
    internal_delta_figure("table_flows.csv", "gpops_flows_delta_publication", {
        "flow-boundary-only": "Boundary only", "flow-boundary-admission": "Boundary + admission",
        "flow-without-admission": "Without admission"})
    for group in ["task", "resource"]:
        labels = {f"{group}-{index}-{suffix}": f"{group.title()} {index + 1} ×{factor}"
                  for index in range(6) for suffix, factor in [("x05", "0.5"), ("x15", "1.5")]}
        internal_delta_figure("table_weights.csv", f"gpops_{group}_weights_delta_publication", labels)
    internal_delta_figure("table_weights.csv", "gpops_joint_weights_delta_publication", {
        "joint-x05": "Joint ×0.5", "joint-x15": "Joint ×1.5", "joint-mixed": "Joint mixed"})
    internal_delta_figure("table_cost_gate.csv", "gpops_cost_gate_delta_publication", {
        "cost-gate-relaxed": "Cost gate relaxed"})


def overhead_figure(pressure=False) -> None:
    rows = read_csv("table_overhead.csv")
    if any(row["methodKey"] != "gpops" for row in rows): raise ValueError("Overhead profiles must contain gpops alone")
    stem = "gpops_overhead_pressure_publication" if pressure else "gpops_overhead_latency_publication"
    write_rows(DATA_DIR / f"{stem}.csv", rows, ["scale", "parameterValue", "methodKey", "n", "runIds"])
    panels = [("mean_maxReadyCount", "(a) Ready tasks", "Maximum ready count"),
              ("mean_maxVmOptions", "(b) VM options", "Maximum VM options"),
              ("mean_maxFilteredOptions", "(c) Candidate options", "Maximum candidate count"),
              ("mean_schedulingTimeTotalMs", "(d) Cumulative scheduling", "Scheduling time (ms)")] if pressure else [
              ("mean_decisionMeanMs", "(a) Mean decision", "Mean (ms)"),
              ("mean_decisionP95Ms", "(b) P95 decision", "Run P95 (ms)"),
              ("mean_decisionP99Ms", "(c) P99 decision", "Run P99 (ms)"),
              ("mean_decisionMaxMs", "(d) Maximum decision", "Run maximum (ms)")]
    rates = sorted({number(row, "parameterValue") for row in rows})
    fig, axes = plt.subplots(2, 2, figsize=(3.45, 3.18), constrained_layout=True)
    for ax, (metric, title, ylabel) in zip(axes.ravel(), panels):
        for index, rate in enumerate(rates):
            series = sorted([row for row in rows if number(row, "parameterValue") == rate], key=lambda row: number(row, "scale"))
            ax.errorbar([number(row, "scale") for row in series], [number(row, metric) for row in series],
                yerr=[ci95_for_metric(row, metric) for row in series], label=f"λ={rate:g}",
                color="#F05A28" if index == 0 else "#7A7A7A", marker="o" if index == 0 else "s",
                markerfacecolor="white", markeredgewidth=.85, elinewidth=.45, capsize=1.2, capthick=.45)
        ax.set_title(title, loc="left", fontweight="bold");ax.set_xlabel("Workflow count");ax.set_ylabel(ylabel)
        ax.set_xticks(sorted({number(row, "scale") for row in rows}))
        lower_interval = min(number(row, metric) - ci95_for_metric(row, metric) for row in rows)
        style_axis(ax, grid_axis="both", zero_bottom=lower_interval >= 0)
    place_legend(axes[0, 0], loc="upper left");save_figure(fig, stem)


MECHANISM_RATIOS = [
    ("nonzeroOpportunityCandidateCount", "candidatePoolDenominator", "(a) Nonzero candidate term"),
    ("nonzeroOpportunityDecisionCount", "resourceDecisionDenominator", "(b) Nonzero decision term"),
    ("sameStateChosenResourceChangeCount", "sameStateComparisonDenominator", "(c) Same-state resource changes"),
    ("laterReuseTaskVmPairCount", "readyHigherPressureTaskVmPairDenominator", "(d) Later ready-task reuse")]


def mechanism_rows() -> list[dict]:
    source = read_csv(TABLE_DIR.parent / "statistics/mechanism_runs.csv")
    rows = []
    for original in source:
        try: counters = json.loads(original["opportunityMechanism"])
        except (KeyError, ValueError, TypeError) as error: raise ValueError("Missing mechanism counters") from error
        if counters.get("enabled") is not True: raise ValueError("Mechanism collection was disabled")
        row = {**original, **counters, "methodKey": "gpops", "variantKey": "full", "n": 1,
               "runIds": [original["runId"]], "blockUnit": "individual run observations; no cross-seed CI"}
        for numerator, denominator, _ in MECHANISM_RATIOS:
            count, total = number(row, numerator), number(row, denominator)
            if count < 0 or total < count or count != int(count) or total != int(total):
                raise ValueError("Invalid mechanism numerator/denominator")
            row[numerator + "Frequency"] = count / total if total else None
        rows.append(row)
    return sorted(rows, key=lambda row: number(row, "seed"))


def opportunity_mechanism_figure() -> None:
    rows = mechanism_rows();stem = "gpops_opportunity_mechanism_publication"
    write_rows(DATA_DIR / f"{stem}.csv", rows, ["seed", "runId", "n", "runIds"])
    fig, axes = plt.subplots(2, 2, figsize=(3.45, 3.18), constrained_layout=True)
    positions = list(range(len(rows)))
    for ax, (numerator, _, title) in zip(axes.ravel(), MECHANISM_RATIOS):
        for index, row in enumerate(rows):
            value = row[numerator + "Frequency"]
            if value is None: ax.annotate("n/a", (index, 0), ha="center", fontsize=5.8)
            else: ax.bar(index, value * 100, color=METHOD_COLORS["gpops"], edgecolor="#1F2430", linewidth=.45)
        ax.set_xticks(positions, [str(int(number(row, "seed"))) for row in rows]);ax.set_xlabel("Seed")
        ax.set_title(title, loc="left", fontweight="bold");ax.set_ylabel("Observed frequency (%)")
        style_axis(ax);ax.set_ylim(top=105)
    save_figure(fig, stem)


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

    fig, axes = plt.subplots(2, 1, figsize=(3.35, 3.65), constrained_layout=True)
    panels = [
        ("mean_positiveTimeViolationRatio", "(a) Cost vs positive overrun", "Positive time violation (%)"),
        ("mean_countViolationRatio", "(b) Cost vs deadline-miss ratio", "Deadline-miss ratio (%)"),
    ]
    for ax, (metric, title, ylabel) in zip(axes, panels):
        for method in METHOD_ORDER:
            series = [row for row in rows if row["methodKey"] == method]
            xs = [number(row, "mean_totalRentalCost") for row in series]
            ys = [display_value(row, metric) for row in series]
            sizes = [16 + math.sqrt(max(number(row, "scale"), 1.0)) * 1.45 for row in series]
            ax.scatter(
                xs,
                ys,
                s=sizes,
                label=METHOD_LABELS[method],
                color=METHOD_COLORS[method],
                marker=METHOD_MARKERS[method],
                edgecolor="#333333",
                linewidth=0.42,
                alpha=0.88,
            )
            if method == "gpops":
                for row, x, y in zip(series, xs, ys):
                    ax.annotate(str(int(number(row, "scale"))), (x, y), xytext=(2, 1), textcoords="offset points", fontsize=5.1)
        ax.set_xscale("log")
        ax.set_title(title, loc="left", fontweight="bold")
        ax.set_xlabel("Total rental cost (log scale)")
        ax.set_ylabel(ylabel)
        style_axis(ax, grid_axis="both", zero_bottom=True)
    place_legend(axes[0], loc="lower left")
    save_figure(fig, "gpops_cost_deadline_pareto_publication")


def canonical_hash(value) -> str:
    encoded = json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=False, allow_nan=False).encode()
    return hashlib.sha256(encoded).hexdigest()


def validate_provenance(table_dir: Path, figure_dir: Path, allow_synthetic=False) -> dict:
    base = table_dir.parent
    manifest_path = base / "statistics/analysis_manifest.json"
    try:
        report = json.loads(manifest_path.read_text())
        plan = json.loads((base / "plan.json").read_text())
    except (OSError, ValueError) as error:
        raise ValueError("New analysis provenance and frozen plan are required; legacy tables are unsupported") from error
    if report.get("schema") != "unified-statistics-v1" or report.get("status") != "complete" or plan.get("status") != "frozen":
        raise ValueError("Only complete new-protocol analysis from a frozen plan can be plotted")
    for key in ["sourceSha256", "experimentProtocolSha256"]:
        value = report.get(key)
        if not isinstance(value, str) or re.fullmatch(r"[0-9a-f]{64}", value) is None or value != plan.get(key):
            raise ValueError("Stale analysis provenance: " + key)
    synthetic = report.get("syntheticFixture") is True
    if synthetic:
        permitted_roots = [Path(tempfile.gettempdir()).resolve(), (ROOT / "build").resolve()]
        if not allow_synthetic or any(not any(path.is_relative_to(root) for root in permitted_roots)
                                      for path in [table_dir.resolve(), figure_dir.resolve()]):
            raise ValueError("Synthetic fixtures require explicit mode and temporary/build paths")
    else:
        required_hashes = [("planSha256", base / "plan.json"),
                           ("validatedRecordsSha256", base / "validated_records.jsonl"),
                           ("comparisonDefinitionsSha256", base / "comparison_definitions.json")]
        for key, path in required_hashes:
            if not path.exists() or report.get(key) != file_sha256(path):
                raise ValueError("Missing or changed frozen analysis artifact: " + key)
        try: frozen_protocol = json.loads((base / "frozen_protocol.json").read_text())
        except (OSError, ValueError) as error: raise ValueError("Missing frozen experiment contract") from error
        if canonical_hash(frozen_protocol) != report["experimentProtocolSha256"]:
            raise ValueError("Frozen contract differs from analysis provenance")
    if report.get("analysisSourceSha256") != file_sha256(ROOT / "scripts/analyze_unified.py"):
        raise ValueError("Statistical implementation differs from analysis provenance")
    return {"schema": "gpops-publication-figure-v1", "syntheticFixture": synthetic,
            "analysisManifestSha256": file_sha256(manifest_path),
            "sourceSha256": report["sourceSha256"], "experimentProtocolSha256": report["experimentProtocolSha256"],
            "analysisSourceSha256": report["analysisSourceSha256"], "ci": report.get("ci"),
            "statisticalUnit": report.get("unit"), "plotterSha256": file_sha256(Path(__file__)),
            "tableDirectory": str(table_dir), "executionConfig": plan.get("executionConfig")}


def preflight_tables() -> None:
    expected = {"table_main_by_scale.csv": 10, "table_main_overall.csv": 10,
                **{f"table_sensitivity_{axis}.csv": 5 for axis in ["alpha", "beta", "gamma"]},
                "table_arrival_sensitivity.csv": 5, "table_ablation.csv": 5, "table_flows.csv": 5,
                "table_weights.csv": 5, "table_cost_gate.csv": 5, "table_overhead.csv": 3,
                "table_mechanism.csv": 3}
    plan = json.loads((TABLE_DIR.parent / "plan.json").read_text())
    declared = {run["runId"] for run in plan["runs"]}
    required_metrics = [*PRIMARY_METRICS, "mean_resourceUtilization", "mean_schedulingTimePerTaskMs",
                        "mean_runtimeMs", "mean_decisionMeanMs", "mean_decisionP95Ms", "mean_decisionP99Ms",
                        "mean_decisionMaxMs", "mean_maxReadyCount", "mean_maxVmOptions",
                        "mean_maxFilteredOptions", "mean_schedulingTimeTotalMs"]
    for name, sample_size in expected.items():
        for row in read_csv(name):
            if number(row, "n") != sample_size or number(row, "rowCount") != sample_size:
                raise ValueError("Unexpected independent-seed sample size in " + name)
            ids = source_run_ids(row)
            if len(ids) < sample_size or set(ids) - declared or number(row, "rawRowCount") != len(ids):
                raise ValueError("Invalid source run lineage in " + name)
            if row.get("blockUnit") != "independent_seed": raise ValueError("Missing seed-block unit")
            for metric in required_metrics:
                number(row, metric);ci95_for_metric(row, metric)
            for metric in row:
                if metric.startswith("mean_"):
                    number(row, metric);ci95_for_metric(row, metric)
    for name, field in [("table_main_by_scale.csv", "scale"),
                        *[(f"table_sensitivity_{axis}.csv", "parameterValue") for axis in ["alpha", "beta", "gamma"]],
                        ("table_arrival_sensitivity.csv", "parameterValue")]:
        selected_rows(name, METHOD_ORDER, field);selected_rows(name, COMPARISON_ORDER, field)
    overall = read_csv("table_main_overall.csv")
    if len(overall) != 5 or {row["methodKey"] for row in overall} != set(METHOD_LABELS):
        raise ValueError("Missing overall algorithm seed summary")
    internal_sets = {"table_ablation.csv": {"full", *ABLATION_LABELS},
                     "table_flows.csv": {"full", "flow-boundary-only", "flow-boundary-admission", "flow-without-admission"},
                     "table_weights.csv": {"full", "joint-x05", "joint-x15", "joint-mixed",
                         *[f"{group}-{i}-{suffix}" for group in ["task", "resource"] for i in range(6) for suffix in ["x05", "x15"]]},
                     "table_cost_gate.csv": {"full", "cost-gate-relaxed"}}
    for name, variants in internal_sets.items():
        rows = read_csv(name)
        if len(rows) != len(variants) or {row.get("variantKey") for row in rows} != variants:
            raise ValueError("Missing/legacy GPOPS internal variants in " + name)
        if any(row.get("algorithmKey") != "gpops" for row in rows): raise ValueError("Internal tables must contain gpops alone")
    for row in mechanism_rows():
        if set(source_run_ids(row)) - declared: raise ValueError("Unknown mechanism source run")


def captions() -> None:
    status = "SYNTHETIC FIXTURE — verification only. These figures are not experiment results.\n\n" if PROVENANCE.get("syntheticFixture") else ""
    text = status + """# GPOPS publication figure captions

These figures consume the complete new-protocol analysis in the explicit table directory. Each figure has a plotted-data CSV and a provenance sidecar with source run IDs, independent-seed sample sizes, raw mean/CI values, table hashes and source/protocol identities. Ratio means and their CI widths are both multiplied by 100 for percentage display. Source CSVs retain raw ratio units; paired-difference fields are already in percentage points.

## Main scale results

Grouped-bar panels compare nosf, rmws, gpops and smwdsa using the original publication colors and typography. Main scale points have ten independent seed blocks. Error bars are the precomputed two-sided marginal Student-t 95% intervals using sample SD and N−1 degrees of freedom. Main overall summaries also have N=10 and remain available in the analysis tables. Lower cost and violation are favorable; higher success is favorable. rmws is the existing fixed-weight adaptation.

## Environment sensitivity

The alpha, beta, gamma and arrival-lambda panels show the same four methods. The analysis first averages scales within each seed, then computes means and Student-t intervals across five seed blocks. Alpha/beta/gamma use scales 200 and 1000; arrival rate uses scales 200 and 500. Shared default points reference the same validated new-protocol runs. The plotting program does not repool scale summaries or replace missing intervals with zeros.

## RMWS comparison

The separate main-scale and four environment figures compare rmws with rmws-published only. rmws-published is the published-rule reimplementation and is excluded from all main four-method panels. Each comparison uses the same precomputed seed-block summaries and units as its corresponding main panel.

## GPOPS component and internal diagnostics

The ablation figure retains the original three horizontal panels: cost, deadline-miss and success deltas versus full gpops. The success delta is the exact sign reversal of the paired deadline-miss delta, with the same interval width. Flow, task-weight, resource-weight, joint-weight and cost-gate figures show paired deltas versus full gpops using five seed blocks. Positive/count deltas are percentage points. Coefficient suffixes x05 and x15 mean factors 0.5 and 1.5. The mixed vectors are unchanged. External baselines are excluded from these mechanism/weight figures.

## Resource utilization and runtime

The original two-by-two utilization/scheduling panels and their historical runtime filename alias are retained. Utilization is displayed as percent; scheduling time is milliseconds per task. Data-dependent limits keep the new means and intervals visible. The standard execution concurrency and JVM settings are recorded in provenance. Dedicated overhead profiles run after the standard-job barrier and use serialized execution.

## Cost–deadline Pareto view

The two original scatter panels use scale-level means, log rental cost and percentage violation axes. Marker area follows workflow count and gpops scale labels are retained. This view shows means; their uncertainty remains in its plotted-data CSV.

## Dedicated overhead profiles

Latency panels summarize each run's mean, P95, P99 and maximum decision latency across three seeds per scale/rate. They are run-level quantiles, not quantiles reconstructed by pooling every decision across runs. Pressure panels show observed maximum ready-task count, all VM options, filtered candidate options and cumulative scheduling milliseconds. Arrival rate is lambda; observed ready counts are measured rather than substituted by lambda.

## Opportunity observations

Each bar represents one seed/run's frequency with its recorded numerator and explicit denominator: nonzero candidate opportunity, nonzero decision opportunity, same-state chosen-resource changes after removing only the opportunity term, and later reuse by originally ready, higher-pressure, fitting tasks. A zero denominator is shown as n/a. These within-run frequencies have no fabricated cross-seed confidence interval. Existing VM/task object identities define later reuse. These are local mechanism observations and do not establish an isolated effect on whole-run performance.
"""
    (FIG_DIR / "GPOPS_FIGURE_CAPTIONS.md").write_text(text, encoding="utf-8")


def generate_figures(table_dir: Path, figure_dir: Path, *, allow_synthetic=False,
                     formats=("pdf", "svg", "png"), raster_dpi=None) -> list[str]:
    """Render one validated analysis bundle; no fallback to historical results."""
    global TABLE_DIR, FIG_DIR, DATA_DIR, PROVENANCE, TABLE_HASHES, FIGURE_ROWS, GENERATED_FIGURES, FORMATS, RASTER_DPI
    TABLE_DIR = Path(table_dir).expanduser().resolve();FIG_DIR = Path(figure_dir).expanduser().resolve();DATA_DIR = FIG_DIR / "data"
    if not formats or set(formats) - {"pdf", "svg", "png"}: raise ValueError("Supported figure formats are pdf, svg and png")
    if raster_dpi is not None and raster_dpi <= 0: raise ValueError("Raster DPI must be positive")
    FORMATS, RASTER_DPI = tuple(formats), raster_dpi
    TABLE_HASHES, FIGURE_ROWS, GENERATED_FIGURES = {}, {}, []
    PROVENANCE = validate_provenance(TABLE_DIR, FIG_DIR, allow_synthetic)
    preflight_tables()  # Validate all required inputs before creating any output directory.
    configure_style();FIG_DIR.mkdir(parents=True, exist_ok=True);DATA_DIR.mkdir(parents=True, exist_ok=True)
    main_scale_figure()
    configurations = [("alpha", "Execution variance α", "Execution-time variance sensitivity"),
                      ("beta", "Transfer variance β", "Data-transfer variance sensitivity"),
                      ("gamma", "Deadline factor γ", "Deadline-factor sensitivity"),
                      ("arrival", "Arrival rate λ", "Arrival-pressure sensitivity")]
    for axis, label, title in configurations:
        table = "table_arrival_sensitivity.csv" if axis == "arrival" else f"table_sensitivity_{axis}.csv"
        sensitivity_figure(table, f"gpops_{axis}_sensitivity_publication", label, title,
                           legend_loc="upper right" if axis == "gamma" else "lower right", categorical_x=axis == "arrival")
    ablation_figure();runtime_figure();pareto_figure()
    main_scale_figure(COMPARISON_ORDER, "rmws_comparison_main_scale_publication")
    for axis, label, title in configurations:
        table = "table_arrival_sensitivity.csv" if axis == "arrival" else f"table_sensitivity_{axis}.csv"
        sensitivity_figure(table, f"rmws_comparison_{axis}_sensitivity_publication", label,
                           "RMWS comparison: " + title, categorical_x=axis == "arrival", methods=COMPARISON_ORDER)
    supplementary_internal_figures();overhead_figure();overhead_figure(pressure=True);opportunity_mechanism_figure();captions()
    manifest = {**PROVENANCE, "figureStems": GENERATED_FIGURES, "formats": FORMATS, "sourceTablesSha256": TABLE_HASHES}
    (FIG_DIR / "plot_manifest.json").write_text(json.dumps(manifest, indent=2, sort_keys=True) + "\n")
    return list(GENERATED_FIGURES)


def main() -> None:
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--table-dir", "--tables", dest="table_dir", type=Path, default=TABLE_DIR,
                        help="Complete new-protocol paper_tables directory")
    parser.add_argument("--figure-dir", "--output", dest="figure_dir", type=Path, default=FIG_DIR,
                        help="Explicit figure output directory")
    parser.add_argument("--synthetic-fixture", action="store_true", help="Verification only; temporary/build paths required")
    args = parser.parse_args()
    stems = generate_figures(args.table_dir, args.figure_dir, allow_synthetic=args.synthetic_fixture)
    print(f"Wrote {len(stems)} figure sets to {args.figure_dir.resolve()}")


if __name__ == "__main__":
    main()
