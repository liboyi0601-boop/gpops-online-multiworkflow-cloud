#!/usr/bin/env python3
import argparse
import csv
import json
import math
import sys
from collections import defaultdict
from pathlib import Path


GPOPS = "global-potential-42a-pareto-v1"
NOSF = "nosf-original"
STRICT = "global-potential-strict"
MAIN_METHODS = {NOSF, "rmws-style-source-compatible", GPOPS}
COMPONENT_ABLATION_METHODS = {
    "global-potential-without-committed-cost",
    "global-potential-without-positive-risk",
    "global-potential-without-successor-critical-path",
    "global-potential-without-resource-opportunity-cost",
    "global-potential-without-paid-residual-reuse",
}

NUMERIC_FIELDS = [
    "totalRentalCost",
    "resourceUtilization",
    "positiveTimeViolationRatio",
    "countViolationRatio",
    "successRatePercent",
    "runtimeMs",
    "runtimeRatioVsNosf",
    "schedulingTimePerTaskMs",
    "costDeltaVsNosf",
    "positiveTimeViolationDeltaVsNosf",
    "countViolationDeltaVsNosf",
    "successRateDeltaVsNosf",
    "correctedProxyReward",
    "correctedProxyRewardDeltaVsNosf",
    "costDeltaPercentVsNosf",
    "deltaCostVsFullGpops",
    "deltaPositiveTimeViolationVsFullGpops",
    "deltaCountViolationVsFullGpops",
    "deltaSuccessRateVsFullGpops",
    "deltaRuntimeVsFullGpops",
]

LOWER_BETTER = {
    "totalRentalCost",
    "positiveTimeViolationRatio",
    "countViolationRatio",
    "runtimeMs",
    "runtimeRatioVsNosf",
    "schedulingTimePerTaskMs",
}

COMPARISONS = [
    ("GPOPS-vs-NOSF", GPOPS, NOSF),
    ("GPOPS-vs-RMWS-style", GPOPS, "rmws-style-source-compatible"),
    ("RMWS-style-vs-NOSF", "rmws-style-source-compatible", NOSF),
]

ANCHOR_PARAMETER_DIRS = {
    ("alpha", "alpha-0.20"),
    ("beta", "beta-0.20"),
    ("gamma", "gamma-4"),
    ("gamma", "gamma-4.0"),
    ("paper_arrival_sensitivity", "lambda-0.20"),
}

TEST_METRICS = [
    "totalRentalCost",
    "positiveTimeViolationRatio",
    "countViolationRatio",
    "successRatePercent",
    "runtimeMs",
]


def read_json(path):
    if not path.exists():
        return {}
    with path.open() as fh:
        return json.load(fh)


def result_dirs(paths):
    if not paths:
        paths = [
            Path("results/paper_main_rmws_scale_mixed"),
            Path("results/paper_nosf_style_medium1000"),
            Path("results/paper_nosf_style_large200"),
            Path("results/paper_sensitivity_full"),
            Path("results/paper_ablation"),
            Path("results/paper_strict_diagnostic"),
            Path("results/paper_family_stress"),
            Path("results/paper_arrival_sensitivity"),
        ]
    found = []
    for path in paths:
        path = Path(path)
        if ".partial-interrupted-" in path.name:
            continue
        if (path / "algorithm44_long.csv").exists():
            if not is_anchor_parameter_dir(path):
                found.append(path)
        elif path.exists():
            for csv_path in sorted(path.rglob("algorithm44_long.csv")):
                if any(".partial-interrupted-" in part for part in csv_path.parts):
                    continue
                if is_anchor_parameter_dir(csv_path.parent):
                    continue
                found.append(csv_path.parent)
    return sorted(set(found))


def is_anchor_parameter_dir(directory):
    parts = Path(directory).parts
    if len(parts) < 2:
        return False
    parent = parts[-2]
    name = parts[-1]
    return (parent, name) in ANCHOR_PARAMETER_DIRS


def load_rows(paths):
    rows = []
    summaries = {}
    manifests = {}
    for directory in result_dirs(paths):
        summary = read_json(directory / "algorithm44_summary.json")
        summaries[str(directory)] = summary
        manifests[str(directory)] = read_manifest(directory)
        with (directory / "algorithm44_long.csv").open(newline="") as fh:
            for row in csv.DictReader(fh):
                row = dict(row)
                row["resultDir"] = str(directory)
                row["experiment"] = experiment_name(directory)
                row["parameterName"], row["parameterValue"] = parameter_from_path(directory, summary)
                row["templateFiles"] = ";".join(manifests[str(directory)])
                row.setdefault("family", "mixed")
                rows.append(row)
    enrich_rows(rows)
    return rows, summaries


def enrich_rows(rows):
    by_key = defaultdict(dict)
    for row in rows:
        key = (row["resultDir"], row.get("family", "mixed"), row["scale"], row["seed"])
        by_key[key][row["methodKey"]] = row
    for key, methods in by_key.items():
        nosf = methods.get(NOSF)
        if not nosf:
            continue
        nosf_cost = as_float(nosf, "totalRentalCost")
        for row in methods.values():
            cost_delta = as_float(row, "costDeltaVsNosf")
            if math.isfinite(cost_delta) and math.isfinite(nosf_cost) and abs(nosf_cost) > 1e-12:
                row["costDeltaPercentVsNosf"] = f"{100.0 * cost_delta / nosf_cost:.10f}"
            else:
                row["costDeltaPercentVsNosf"] = ""


def read_manifest(directory):
    manifest = directory / "algorithm44_template_manifest.csv"
    if not manifest.exists():
        return []
    with manifest.open(newline="") as fh:
        return [row["templateFile"] for row in csv.DictReader(fh)]


def experiment_name(directory):
    parts = directory.parts
    for name in (
        "paper_main_rmws_scale_mixed",
        "paper_nosf_style_medium1000",
        "paper_nosf_style_large200",
        "paper_sensitivity_full",
        "paper_ablation",
        "paper_strict_diagnostic",
        "paper_family_stress",
        "paper_arrival_sensitivity",
    ):
        if name in parts:
            return name
    return directory.name


def parameter_from_path(directory, summary):
    parts = directory.parts
    if "alpha" in parts:
        return "executionVarianceAlpha", str(summary.get("executionVarianceAlpha", parameter_value_from_dir(directory, "alpha-")))
    if "beta" in parts:
        return "transferVarianceBeta", str(summary.get("transferVarianceBeta", parameter_value_from_dir(directory, "beta-")))
    if "gamma" in parts:
        return "deadlineFactorGamma", str(summary.get("deadlineFactorGamma", parameter_value_from_dir(directory, "gamma-")))
    if "paper_arrival_sensitivity" in parts:
        return "arrivalLambda", str(summary.get("arrivalLambda", parameter_value_from_dir(directory, "lambda-")))
    return "", ""


def parameter_value_from_dir(directory, prefix):
    name = directory.name
    if name.startswith(prefix):
        return name[len(prefix):]
    return name


def same_parameter_value(left, right):
    try:
        return abs(float(left) - float(right)) <= 1e-9
    except (TypeError, ValueError):
        return str(left) == str(right)


def sensitivity_rows_with_main_anchor(rows, parameter_name, anchor_value):
    table_rows = [
        row for row in rows
        if row["parameterName"] == parameter_name
        and not same_parameter_value(row.get("parameterValue", ""), anchor_value)
    ]
    anchor_scales = {row.get("scale", "") for row in table_rows if row.get("scale", "")}
    anchor_methods = {row.get("methodKey", "") for row in table_rows if row.get("methodKey", "")}
    anchor_seeds = {row.get("seed", "") for row in table_rows if row.get("seed", "")}
    for row in rows:
        if row["experiment"] != "paper_main_rmws_scale_mixed" or row["methodKey"] not in MAIN_METHODS:
            continue
        if anchor_scales and row.get("scale", "") not in anchor_scales:
            continue
        if anchor_methods and row.get("methodKey", "") not in anchor_methods:
            continue
        if anchor_seeds and row.get("seed", "") not in anchor_seeds:
            continue
        cloned = dict(row)
        cloned["parameterName"] = parameter_name
        cloned["parameterValue"] = anchor_value
        cloned["anchorSource"] = "paper_main_rmws_scale_mixed"
        table_rows.append(cloned)
    return table_rows


def as_float(row, field):
    try:
        return float(row.get(field, ""))
    except ValueError:
        return math.nan


def summarize(rows, group_fields):
    groups = defaultdict(list)
    for row in rows:
        key = tuple(row.get(field, "") for field in group_fields)
        groups[key].append(row)
    out = []
    for key, group in sorted(groups.items()):
        record = {field: key[index] for index, field in enumerate(group_fields)}
        record["rowCount"] = len(group)
        record["numRuns"] = len(group)
        for field in NUMERIC_FIELDS:
            values = [as_float(row, field) for row in group]
            values = [value for value in values if math.isfinite(value)]
            if not values:
                continue
            values_sorted = sorted(values)
            mean = sum(values) / len(values)
            variance = sum((value - mean) ** 2 for value in values) / len(values)
            std = math.sqrt(max(0.0, variance))
            ci95 = 1.96 * std / math.sqrt(len(values)) if values else 0.0
            record[f"mean_{field}"] = f"{mean:.10f}"
            record[f"std_{field}"] = f"{std:.10f}"
            record[f"median_{field}"] = f"{median(values_sorted):.10f}"
            record[f"min_{field}"] = f"{values_sorted[0]:.10f}"
            record[f"max_{field}"] = f"{values_sorted[-1]:.10f}"
            record[f"ci95_{field}"] = f"{ci95:.10f}"
            record[f"ci95Low_{field}"] = f"{mean - ci95:.10f}"
            record[f"ci95High_{field}"] = f"{mean + ci95:.10f}"
        record["dominancePassRate"] = rate(group, "dominancePass")
        record["costDeadlineParetoPassRate"] = rate(group, "costDeadlineParetoPass")
        record["deadlineSafetyPassRate"] = rate(group, "deadlineSafetyPass")
        record["trueFailureRate"] = rate(group, "trueFailure")
        record["seeds"] = ";".join(sorted({row.get("seed", "") for row in group}, key=str))
        record["scales"] = ";".join(sorted({row.get("scale", "") for row in group}, key=lambda v: int(v or 0)))
        record["methods"] = ";".join(sorted({row.get("methodKey", "") for row in group}))
        record["templateFiles"] = next((row.get("templateFiles", "") for row in group if row.get("templateFiles")), "")
        out.append(record)
    return out


def median(values):
    if not values:
        return math.nan
    mid = len(values) // 2
    if len(values) % 2 == 1:
        return values[mid]
    return 0.5 * (values[mid - 1] + values[mid])


def rate(rows, field):
    if not rows:
        return "0.0000000000"
    count = sum(1 for row in rows if row.get(field, "").lower() == "true")
    return f"{count / len(rows):.10f}"


def write_csv(path, rows):
    path.parent.mkdir(parents=True, exist_ok=True)
    if not rows:
        path.write_text("", encoding="utf-8")
        return
    fields = []
    for row in rows:
        for key in row.keys():
            if key not in fields:
                fields.append(key)
    with path.open("w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=fields)
        writer.writeheader()
        writer.writerows(rows)


def ablation_rows(rows):
    ablation = [row for row in rows if row.get("experiment") == "paper_ablation"]
    by_key = {}
    for row in ablation:
        by_key[(row["resultDir"], row["family"], row["scale"], row["seed"], row["methodKey"])] = row
    out = []
    for row in ablation:
        if row["methodKey"] not in COMPONENT_ABLATION_METHODS:
            continue
        full = by_key.get((row["resultDir"], row["family"], row["scale"], row["seed"], GPOPS))
        if not full:
            continue
        out.append({
            "methodKey": row["methodKey"],
            "family": row["family"],
            "scale": row["scale"],
            "seed": row["seed"],
            "deltaCostVsFullGpops": diff(row, full, "totalRentalCost"),
            "deltaPositiveTimeViolationVsFullGpops": diff(row, full, "positiveTimeViolationRatio"),
            "deltaCountViolationVsFullGpops": diff(row, full, "countViolationRatio"),
            "deltaSuccessRateVsFullGpops": diff(row, full, "successRatePercent"),
            "deltaRuntimeVsFullGpops": diff(row, full, "runtimeMs"),
        })
    return summarize(out, ["scale", "methodKey"])


def strict_diagnostic_rows(rows):
    diagnostic = [
        row for row in rows
        if row.get("experiment") in ("paper_strict_diagnostic", "paper_ablation")
        and row.get("methodKey") in (GPOPS, STRICT)
    ]
    return summarize(diagnostic, ["experiment", "scale", "methodKey"])


def write_component_ablation_summary(rows):
    ablation = [row for row in rows if row.get("experiment") == "paper_ablation"]
    if not ablation:
        return
    table = ablation_rows(rows)
    roots = sorted({Path(row["resultDir"]).parents[0] if Path(row["resultDir"]).name.startswith(("alpha-", "beta-", "gamma-")) else Path(row["resultDir"]) for row in ablation})
    for root in roots:
        if root.name == "paper_ablation":
            write_csv(root / "component_ablation_summary.csv", table)


def write_strict_diagnostic_summary(rows):
    table = strict_diagnostic_rows(rows)
    if not table:
        return
    roots = sorted({
        Path(row["resultDir"])
        for row in rows
        if row.get("methodKey") in (GPOPS, STRICT)
        and row.get("experiment") in ("paper_strict_diagnostic", "paper_ablation")
    })
    for root in roots:
        if root.name in ("paper_strict_diagnostic", "paper_ablation"):
            write_csv(root / "strict_diagnostic_summary.csv", table)


def diff(row, base, field):
    return f"{as_float(row, field) - as_float(base, field):.10f}"


def paired_statistical_tests(rows):
    by_key = defaultdict(dict)
    for row in rows:
        key = (row["resultDir"], row["family"], row["scale"], row["seed"])
        by_key[key][row["methodKey"]] = row
    out = []
    for comparison_name, method_a, method_b in COMPARISONS:
        for metric in TEST_METRICS:
            wins = ties = losses = 0
            deltas = []
            for methods in by_key.values():
                if method_a not in methods or method_b not in methods:
                    continue
                left = as_float(methods[method_a], metric)
                right = as_float(methods[method_b], metric)
                if not math.isfinite(left) or not math.isfinite(right):
                    continue
                delta = left - right
                deltas.append(delta)
                if abs(delta) <= 1e-12:
                    ties += 1
                elif metric in LOWER_BETTER:
                    wins += int(left < right)
                    losses += int(left > right)
                else:
                    wins += int(left > right)
                    losses += int(left < right)
            if not deltas:
                continue
            sorted_deltas = sorted(deltas)
            mean_delta = sum(deltas) / len(deltas)
            median_delta = median(sorted_deltas)
            t_p = paired_t_pvalue(deltas)
            w_p = wilcoxon_signed_rank_pvalue(deltas)
            out.append({
                "experimentName": "all-loaded-paper-results",
                "comparison": comparison_name,
                "metric": metric,
                "methodA": method_a,
                "methodB": method_b,
                "numPairs": len(deltas),
                "meanDelta": f"{mean_delta:.10f}",
                "medianDelta": f"{median_delta:.10f}",
                "wins": wins,
                "ties": ties,
                "losses": losses,
                "pairedTTestPValue": f"{t_p:.10f}",
                "wilcoxonPValue": f"{w_p:.10f}",
                "significantAt005": str(t_p < 0.05 or w_p < 0.05).lower(),
                "twoSidedSignTestP": f"{two_sided_sign_p(wins, losses):.10f}",
            })
    return out


def paired_t_pvalue(deltas):
    n = len(deltas)
    if n < 2:
        return 1.0
    mean_delta = sum(deltas) / n
    variance = sum((value - mean_delta) ** 2 for value in deltas) / (n - 1)
    if variance <= 1e-24:
        return 0.0 if abs(mean_delta) > 1e-12 else 1.0
    statistic = mean_delta / math.sqrt(variance / n)
    return two_sided_normal_p(abs(statistic))


def wilcoxon_signed_rank_pvalue(deltas):
    nonzero = [value for value in deltas if abs(value) > 1e-12]
    n = len(nonzero)
    if n == 0:
        return 1.0
    ranked = rank_abs(nonzero)
    w_plus = sum(rank for value, rank in ranked if value > 0)
    total = n * (n + 1) / 2.0
    w = min(w_plus, total - w_plus)
    mean = total / 2.0
    variance = n * (n + 1) * (2 * n + 1) / 24.0
    if variance <= 1e-24:
        return 1.0
    z = abs(w - mean) / math.sqrt(variance)
    return two_sided_normal_p(z)


def rank_abs(values):
    indexed = sorted((abs(value), index, value) for index, value in enumerate(values))
    ranks = [0.0] * len(values)
    pos = 0
    while pos < len(indexed):
        end = pos + 1
        while end < len(indexed) and abs(indexed[end][0] - indexed[pos][0]) <= 1e-12:
            end += 1
        rank = (pos + 1 + end) / 2.0
        for offset in range(pos, end):
            ranks[indexed[offset][1]] = rank
        pos = end
    return [(values[index], ranks[index]) for index in range(len(values))]


def two_sided_normal_p(z):
    return math.erfc(z / math.sqrt(2.0))


def two_sided_sign_p(wins, losses):
    n = wins + losses
    if n == 0:
        return 1.0
    k = min(wins, losses)
    prob = sum(math.comb(n, i) for i in range(k + 1)) / (2 ** n)
    return min(1.0, 2.0 * prob)


def parse_args(argv):
    parser = argparse.ArgumentParser(description="Aggregate GPOPS paper experiment results.")
    parser.add_argument("paths", nargs="*", help="Optional result directories to scan.")
    parser.add_argument("--main", action="append", default=[], help="Main RMWS-scale result directory.")
    parser.add_argument("--sensitivity-alpha", action="append", default=[], help="Alpha sensitivity root.")
    parser.add_argument("--sensitivity-beta", action="append", default=[], help="Beta sensitivity root.")
    parser.add_argument("--sensitivity-gamma", action="append", default=[], help="Gamma sensitivity root.")
    parser.add_argument("--ablation", action="append", default=[], help="Ablation result directory.")
    parser.add_argument("--strict-diagnostic", action="append", default=[], help="Strict diagnostic result directory.")
    parser.add_argument("--family", action="append", default=[], help="Family stress result root.")
    parser.add_argument("--arrival", action="append", default=[], help="Arrival sensitivity result root.")
    parser.add_argument("--nosf-style", action="append", default=[], help="NOSF-style result root.")
    parser.add_argument("--output", default="results/paper_tables", help="Output directory for paper tables.")
    args = parser.parse_args(argv)
    paths = []
    paths.extend(args.paths)
    paths.extend(args.main)
    paths.extend(args.sensitivity_alpha)
    paths.extend(args.sensitivity_beta)
    paths.extend(args.sensitivity_gamma)
    paths.extend(args.ablation)
    paths.extend(args.strict_diagnostic)
    paths.extend(args.family)
    paths.extend(args.arrival)
    paths.extend(args.nosf_style)
    return args, [Path(path) for path in paths]


def main():
    args, paths = parse_args(sys.argv[1:])
    rows, summaries = load_rows(paths)
    out_dir = Path(args.output)
    out_dir.mkdir(parents=True, exist_ok=True)

    main_rows = [
        row for row in rows
        if row["experiment"] == "paper_main_rmws_scale_mixed" and row["methodKey"] in MAIN_METHODS
    ]
    nosf_style_rows = [row for row in rows if row["experiment"].startswith("paper_nosf_style")]
    family_rows = [row for row in rows if row["experiment"] == "paper_family_stress"]
    arrival_rows = [row for row in rows if row["experiment"] == "paper_arrival_sensitivity"]
    runtime_rows = rows

    write_csv(out_dir / "table_main_overall.csv", summarize(main_rows, ["methodKey"]))
    write_csv(out_dir / "table_main_by_scale.csv", summarize(main_rows, ["scale", "methodKey"]))
    nosf_style_table = out_dir / "table_nosf_style.csv"
    if nosf_style_rows:
        write_csv(nosf_style_table, summarize(nosf_style_rows, ["experiment", "family", "methodKey"]))
    elif nosf_style_table.exists():
        nosf_style_table.unlink()
    write_csv(out_dir / "table_sensitivity_alpha.csv",
              summarize(sensitivity_rows_with_main_anchor(rows, "executionVarianceAlpha", "0.20"),
                        ["parameterValue", "scale", "methodKey"]))
    write_csv(out_dir / "table_sensitivity_beta.csv",
              summarize(sensitivity_rows_with_main_anchor(rows, "transferVarianceBeta", "0.20"),
                        ["parameterValue", "scale", "methodKey"]))
    write_csv(out_dir / "table_sensitivity_gamma.csv",
              summarize(sensitivity_rows_with_main_anchor(rows, "deadlineFactorGamma", "4.0"),
                        ["parameterValue", "scale", "methodKey"]))
    write_csv(out_dir / "table_ablation.csv", ablation_rows(rows))
    write_csv(out_dir / "table_strict_diagnostic.csv", strict_diagnostic_rows(rows))
    family_table = out_dir / "table_family_stress.csv"
    if family_rows:
        write_csv(family_table, summarize(family_rows, ["family", "scale", "methodKey"]))
    elif family_table.exists():
        family_table.unlink()
    write_csv(out_dir / "table_arrival_sensitivity.csv",
              summarize(sensitivity_rows_with_main_anchor(rows, "arrivalLambda", "0.20"),
                        ["parameterValue", "scale", "methodKey"]))
    write_csv(out_dir / "table_runtime.csv", summarize(runtime_rows, ["experiment", "methodKey"]))
    statistical_rows = paired_statistical_tests(rows)
    write_csv(out_dir / "table_statistical_tests.csv", statistical_rows)
    write_csv(out_dir / "table_sign_test.csv", statistical_rows)
    write_component_ablation_summary(rows)
    write_strict_diagnostic_summary(rows)

    summary = {
        "status": "paper-table-summary-generated",
        "resultDirectories": sorted(summaries.keys()),
        "rowCount": len(rows),
        "performanceClaim": False,
        "officialRosaReproduction": False,
        "officialIcPcpd2Reproduction": False,
        "strictExcludedFromComponentAblation": True,
        "familyStressIncluded": bool(family_rows),
        "familyStressStatus": "optional-appendix-or-reviewer-response-only" if not family_rows else "included",
        "sensitivityAnchorsFromMainMixed": {
            "executionVarianceAlpha": "0.20",
            "transferVarianceBeta": "0.20",
            "deadlineFactorGamma": "4.0",
            "arrivalLambda": "0.20",
        },
        "statisticalTests": "paired t normal approximation, Wilcoxon signed-rank normal approximation, and sign test using Python standard library",
    }
    (out_dir / "paper_experiment_summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    with (out_dir / "paper_experiment_summary.md").open("w", encoding="utf-8") as fh:
        fh.write("# Paper Experiment Summary\n\n")
        fh.write(f"- Result directories scanned: {len(summaries)}\n")
        fh.write(f"- Long rows scanned: {len(rows)}\n")
        fh.write("- performanceClaim=false\n")
        fh.write("- ROSA/IC-PCPD2 are diagnostic adapters only, not official reproductions.\n")
        fh.write("- global-potential-strict is diagnostic-only and excluded from component ablation means.\n")
        if family_rows:
            fh.write("- Family stress is included in this table package.\n")
        else:
            fh.write("- Family stress is not included; it is optional appendix / reviewer-response evidence for this paper scope.\n")
        fh.write("- Sensitivity anchors alpha=0.20, beta=0.20, gamma=4.0, and arrivalLambda=0.20 are read from paper_main_rmws_scale_mixed.\n")
    print(f"Wrote paper tables to {out_dir} from {len(rows)} rows")


if __name__ == "__main__":
    main()
