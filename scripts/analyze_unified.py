#!/usr/bin/env python3
"""Analyze only complete, frozen new-protocol records using independent seed blocks."""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import re
import importlib.util
import sys
from collections import Counter, defaultdict
from pathlib import Path
from statistics import mean, stdev

MAIN_SEEDS = (311, 313, 317, 331, 337, 353, 359, 367, 373, 379)
INNER_SEEDS = MAIN_SEEDS[:5]
MAIN_SCALES = (30, 50, 100, 200, 500, 1000)
DEFAULTS = {"alpha": .2, "beta": .2, "gamma": 4., "lambda": .2}
AXES = {"alpha": (.1, .15, .2, .25, .3, .35, .4, .45, .5),
        "beta": (.1, .15, .2, .25, .3, .35, .4, .45, .5),
        "gamma": (2, 3, 4, 5, 6, 7, 8), "lambda": (.05, .1, .2, .4, .8)}
PRIMARY = ("totalRentalCost", "positiveTimeViolationRatio", "countViolationRatio")
MAIN_METHODS = ("nosf", "rmws", "gpops", "smwdsa")
METHODS = MAIN_METHODS + ("rmws-published",)
COMPONENTS = ("without-committed-cost", "without-positive-risk", "without-successor-critical-path",
              "without-resource-opportunity-cost", "without-paid-residual-reuse")
FLOWS = ("flow-boundary-only", "flow-boundary-admission", "flow-without-admission")
WEIGHTS = tuple(f"{group}-{index}-{factor}" for group in ("task", "resource")
                for index in range(6) for factor in ("x05", "x15")) + ("joint-x05", "joint-x15", "joint-mixed")


def canonical_json(value):
    return json.dumps(value, sort_keys=True, separators=(",", ":"), allow_nan=False)


def digest(value):
    return hashlib.sha256(canonical_json(value).encode()).hexdigest()


def comparison_specs():
    """The complete 534-test definition, independent of observed outcomes."""
    out = []

    def add(family, group, label, method, variant, reference, reference_variant,
            scales, seeds, axis=None, value=None, values=None):
        for metric in PRIMARY:
            out.append({"testId": f"{family}/{group}/{label}/{method}:{variant}-minus-{reference}:{reference_variant}/{metric}",
                        "family": family, "group": group, "axis": axis, "value": value,
                        "values": list(values) if values is not None else None,
                        "scales": list(scales), "seeds": list(seeds), "expectedN": len(seeds),
                        "method": method, "variant": variant, "reference": reference,
                        "referenceVariant": reference_variant, "metric": metric,
                        "effectUnit": "price_units" if metric == "totalRentalCost" else "percentage_points"})

    for reference in ("nosf", "rmws", "smwdsa"):
        add("main_overall", "main", "all-scales", "gpops", "full", reference, "default", MAIN_SCALES, MAIN_SEEDS)
        for scale in MAIN_SCALES:
            add("main_by_scale", "main", f"scale-{scale}", "gpops", "full", reference, "default", [scale], MAIN_SEEDS)
    add("rmws_comparison", "main", "all-scales", "rmws-published", "default", "rmws", "default", MAIN_SCALES, MAIN_SEEDS)
    for axis, values in AXES.items():
        scales = (200, 500) if axis == "lambda" else (200, 1000)
        for value in values:
            label = f"{axis}-{value:g}"
            for reference in ("nosf", "rmws", "smwdsa"):
                add(f"environment_{axis}", "environment", label, "gpops", "full", reference, "default",
                    scales, INNER_SEEDS, axis, value)
            add("rmws_comparison", "environment", label, "rmws-published", "default", "rmws", "default",
                scales, INNER_SEEDS, axis, value)
    for group, variants in (("components", COMPONENTS), ("flows", FLOWS), ("weights", WEIGHTS)):
        for variant in variants:
            add(group, group, "all-scales", "gpops", variant, "gpops", "full", (200, 1000), INNER_SEEDS)
    add("cost_gate", "cost_gate", "all-scales-and-arrivals", "gpops", "cost-gate-relaxed", "gpops", "full",
        (50, 200), INNER_SEEDS, "lambda", values=(.2, 1.))
    return sorted(out, key=lambda row: row["testId"])


def write_definitions(path):
    specifications = comparison_specs()
    payload = {"schema": "unified-statistical-definitions-v1", "primaryOutcomes": list(PRIMARY),
               "families": dict(sorted(Counter(x["family"] for x in specifications).items())),
               "testCount": len(specifications), "comparisonSpecs": specifications}
    payload["definitionsSha256"] = digest(payload)
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, indent=2, sort_keys=True, allow_nan=False) + "\n")
    return payload


def finite(value, name):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        raise ValueError(f"nonfinite or nonnumeric {name}")
    return float(value)


def summarize(values):
    from scipy.stats import t
    values = [finite(x, "sample") for x in values]
    if len(values) < 2:
        raise ValueError("at least two independent seed blocks required")
    n = len(values)
    center, spread = mean(values), stdev(values)
    width = float(t.ppf(.975, n - 1)) * spread / math.sqrt(n)
    return {"n": n, "mean": center, "sd": spread, "ci95": width,
            "ciLow": center - width, "ciHigh": center + width}


def paired_test(treatment, reference, metric):
    from scipy.stats import t
    if len(treatment) != len(reference):
        raise ValueError("paired samples have unequal seed counts")
    scale = 100. if metric in PRIMARY[1:] else 1.
    differences = [(finite(a, "treatment") - finite(b, "reference")) * scale
                   for a, b in zip(treatment, reference)]
    summary = summarize(differences)
    center, spread, n = summary["mean"], summary["sd"], summary["n"]
    if spread == 0:
        status = "constant_zero" if center == 0 else "constant_nonzero"
        statistic = 0. if center == 0 else math.copysign(math.inf, center)
        p, effect = (1., 0.) if center == 0 else (0., math.copysign(math.inf, center))
    else:
        status = "regular"
        statistic = center / (spread / math.sqrt(n))
        p, effect = float(2 * t.sf(abs(statistic), n - 1)), center / spread
    return {"n": n, "df": n - 1, "meanDifference": center, "sdDifference": spread,
            "ci95": summary["ci95"], "ciLow": summary["ciLow"], "ciHigh": summary["ciHigh"],
            "t": statistic, "p": p, "dz": effect, "status": status,
            "effectUnit": "percentage_points" if scale == 100 else "price_units"}


def holm(rows):
    grouped = defaultdict(list)
    for row in rows:
        p = finite(row["p"], "p")
        if not 0 <= p <= 1:
            raise ValueError("p outside [0,1]")
        grouped[row["family"]].append(row)
    out = []
    for family in sorted(grouped):
        ordered = sorted(grouped[family], key=lambda x: (x["p"], x["testId"]))
        adjusted = 0.
        for rank, row in enumerate(ordered):
            adjusted = max(adjusted, min(1., row["p"] * (len(ordered) - rank)))
            out.append({**row, "pHolm": adjusted, "familySize": len(ordered),
                        "rejectHolm05": adjusted <= .05})
    return sorted(out, key=lambda row: row["testId"])


def cell(row):
    return (row["scale"], row.get("axis"), row.get("value"))


def seed_blocks(rows, metric, expected_cells=None):
    grouped = defaultdict(dict)
    for row in rows:
        key = cell(row)
        if key in grouped[row["seed"]]:
            raise ValueError(f"duplicate within-seed cell {key}")
        grouped[row["seed"]][key] = row
    out = []
    for seed, cells in sorted(grouped.items()):
        if expected_cells is not None and set(cells) != set(expected_cells):
            raise ValueError(f"incomplete seed {seed} cells: {set(cells)} != {set(expected_cells)}")
        ordered = sorted(cells.values(), key=lambda row: canonical_json(cell(row)))
        out.append({"seed": seed, "value": mean(finite(r["metrics"][metric], metric) for r in ordered),
                    "runIds": [r["runId"] for r in ordered], "cells": [cell(r) for r in ordered]})
    return out


def _hash(value, name):
    if not isinstance(value, str) or re.fullmatch(r"[0-9a-f]{64}", value) is None:
        raise ValueError(f"invalid {name}")


def validate_records(plan, records):
    """Independently check every declared raw run and observation, without legacy fallbacks."""
    if plan.get("schema") != "unified-experiment-plan-v1" or plan.get("status") != "frozen":
        raise ValueError("analysis requires a frozen new-protocol plan")
    for key in ("sourceSha256", "experimentProtocolSha256"):
        _hash(plan.get(key), key)
    runs, semantics = {}, set()
    for run in plan["runs"]:
        rid = run["runId"]
        semantic = canonical_json({k: run[k] for k in ("params", "scale", "seed", "method", "variant", "mode")})
        if rid in runs or semantic in semantics:
            raise ValueError("duplicate run identity")
        runs[rid] = run
        semantics.add(semantic)
    indexed, input_hashes, fingerprints = {}, {}, {}
    metric_names = PRIMARY + ("resourceUtilization", "timeViolationSignedRatio", "successRatePercent")
    diagnostic_names = ("decisionCount", "meanMs", "p95Ms", "p99Ms", "maxMs", "decisionNanos",
                        "preprocessingNanos", "scheduleNanos", "maxReadyCount", "maxVmOptions", "maxFilteredOptions")
    for record in records:
        rid = record.get("runId")
        if rid not in runs or rid in indexed:
            raise ValueError(f"unknown or duplicate raw run {rid}")
        run = runs[rid]
        if record.get("schema") != "unified-run-v3" or record.get("status") != "complete":
            raise ValueError(f"incomplete or legacy run {rid}")
        for key in ("sourceSha256", "experimentProtocolSha256"):
            if record.get(key) != plan[key]:
                raise ValueError(f"stale {key} for {rid}")
        for key in ("inputSha256", "protocolFingerprint"):
            _hash(record.get(key), key)
        for key, raw_key in (("method", "methodKey"), ("variant", "variantKey"), ("scale", "scale"),
                             ("seed", "seed"), ("jobId", "jobId")):
            if key in run and record.get(raw_key) != run[key]:
                raise ValueError(f"run identity mismatch {key}: {rid}")
        for key, expected in run["params"].items():
            actual = finite(record.get("parameters", {}).get(key), f"parameter {key}")
            if actual != expected:
                raise ValueError(f"environment mismatch {key}: {rid}")
        params = canonical_json(run["params"])
        case = (params, run["scale"], run["seed"])
        if input_hashes.setdefault(case, record["inputSha256"]) != record["inputSha256"]:
            raise ValueError(f"paired input hash mismatch: {rid}")
        if fingerprints.setdefault(params, record["protocolFingerprint"]) != record["protocolFingerprint"]:
            raise ValueError(f"configuration fingerprint mismatch: {rid}")
        metrics, diagnostics = record.get("metrics", {}), record.get("diagnostics", {})
        for key in metric_names:
            finite(metrics.get(key), key)
        for key in diagnostic_names:
            if finite(diagnostics.get(key), key) < 0:
                raise ValueError(f"negative diagnostic {key}")
        if finite(record.get("runtimeNanos"), "runtimeNanos") < 0:
            raise ValueError("negative runtime")
        tasks = metrics.get("totalTaskCount", 0)
        if (not isinstance(tasks, int) or tasks <= 0 or metrics.get("finishedTaskCount") != tasks
                or metrics.get("workflowCount") != run["scale"] or diagnostics["decisionCount"] != tasks):
            raise ValueError(f"incomplete task/workflow coverage: {rid}")
        if (metrics["totalRentalCost"] < 0 or metrics["positiveTimeViolationRatio"] < 0
                or not 0 <= metrics["resourceUtilization"] <= 1 or not 0 <= metrics["countViolationRatio"] <= 1
                or not math.isclose(metrics["successRatePercent"], 100 * (1-metrics["countViolationRatio"]), abs_tol=1e-8)):
            raise ValueError(f"inconsistent metric bounds: {rid}")
        if diagnostics["scheduleNanos"] != diagnostics["decisionNanos"] + diagnostics["preprocessingNanos"]:
            raise ValueError(f"inconsistent scheduling time: {rid}")
        if (diagnostics["decisionNanos"] <= 0 or diagnostics["preprocessingNanos"] <= 0
                or not math.isclose(diagnostics["meanMs"], diagnostics["decisionNanos"] / tasks / 1e6, rel_tol=1e-10, abs_tol=1e-12)
                or not diagnostics["p95Ms"] <= diagnostics["p99Ms"] <= diagnostics["maxMs"]
                or diagnostics["meanMs"] > diagnostics["maxMs"]):
            raise ValueError(f"inconsistent or missing decision diagnostics: {rid}")
        if run["mode"] == "mechanism" and record.get("opportunityMechanism", {}).get("enabled") is not True:
            raise ValueError("missing mechanism observations")
        indexed[rid] = record
    if set(indexed) != set(runs):
        raise ValueError(f"incomplete raw records: {len(indexed)} of {len(runs)}")
    observed, used = set(), set()
    for observation in plan["observations"]:
        key = tuple(observation.get(k) for k in ("group", "axis", "value", "scale", "seed", "method", "variant"))
        if key in observed:
            raise ValueError("duplicate observation")
        observed.add(key)
        rid = observation["runId"]
        if rid not in runs:
            raise ValueError("observation references an unknown run")
        run = runs[rid]
        for field in ("scale", "seed", "method", "variant"):
            if observation[field] != run[field]:
                raise ValueError("observation identity mismatch")
        axis = observation.get("axis")
        if axis is not None and run["params"].get(axis) != observation.get("value"):
            raise ValueError("observation environment mismatch")
        used.add(rid)
    if used != set(runs):
        raise ValueError("unreferenced raw runs in plan")
    return indexed


def expected_design():
    """Independent frozen observation grid; shared run IDs are deliberately excluded."""
    out = set()

    def add(group, scales, seeds, variants=("full",), methods=("gpops",), axis=None, values=(None,), mode="standard"):
        for value in values:
            params = {**DEFAULTS, **({axis: float(value)} if axis else {})}
            for scale in scales:
                for seed in seeds:
                    for method in methods:
                        for variant in variants if method == "gpops" else ("default",):
                            out.add((group, axis, value, scale, seed, method, variant, mode, canonical_json(params)))

    add("main", MAIN_SCALES, MAIN_SEEDS, methods=METHODS)
    for axis, values in AXES.items():
        add("environment", (200, 500) if axis == "lambda" else (200, 1000), INNER_SEEDS,
            methods=METHODS, axis=axis, values=values)
    for group, variants in (("components", COMPONENTS), ("flows", FLOWS), ("weights", WEIGHTS)):
        add(group, (200, 1000), INNER_SEEDS, variants=("full",) + variants)
    add("cost_gate", (50, 200), INNER_SEEDS, variants=("full", "cost-gate-relaxed"), axis="lambda", values=(.2, 1.))
    add("overhead", (50, 200, 500), MAIN_SEEDS[:3], axis="lambda", values=(.2, 1.), mode="overhead")
    add("mechanism", (50,), MAIN_SEEDS[:3], mode="mechanism")
    return out


def observation_rows(plan, records):
    runs = {r["runId"]: r for r in plan["runs"]}
    out = []
    for observation in plan["observations"]:
        rid = observation["runId"]
        run, record = runs[rid], records[rid]
        metrics = dict(record["metrics"])
        diagnostics = record["diagnostics"]
        schedule_ms = diagnostics["scheduleNanos"] / 1e6
        metrics.update(runtimeMs=record["runtimeNanos"] / 1e6, schedulingTimeTotalMs=schedule_ms,
                       schedulingTimePerTaskMs=schedule_ms / metrics["totalTaskCount"],
                       preprocessingMs=diagnostics["preprocessingNanos"] / 1e6)
        for output, source in (("decisionMeanMs", "meanMs"), ("decisionP95Ms", "p95Ms"),
                               ("decisionP99Ms", "p99Ms"), ("decisionMaxMs", "maxMs"),
                               ("maxReadyCount", "maxReadyCount"), ("maxVmOptions", "maxVmOptions"),
                               ("maxFilteredOptions", "maxFilteredOptions"), ("decisionCount", "decisionCount")):
            metrics[output] = diagnostics[source]
        out.append({**observation, "axis": observation.get("axis"), "value": observation.get("value"),
                    "params": run["params"], "mode": run["mode"], "metrics": metrics,
                    "inputSha256": record["inputSha256"]})
    return out


DESCRIPTIVE_METRICS = PRIMARY + ("resourceUtilization", "timeViolationSignedRatio", "successRatePercent",
    "runtimeMs", "schedulingTimeTotalMs", "schedulingTimePerTaskMs", "preprocessingMs", "decisionMeanMs",
    "decisionP95Ms", "decisionP99Ms", "decisionMaxMs", "maxReadyCount", "maxVmOptions", "maxFilteredOptions", "decisionCount")


def paired_rows(rows, specifications):
    results, mappings = [], []
    for spec in specifications:
        selected = [r for r in rows if r["group"] == spec["group"] and r["scale"] in spec["scales"]
                    and r["seed"] in spec["seeds"] and r["axis"] == spec["axis"]
                    and (r["value"] in spec["values"] if spec["values"] is not None else r["value"] == spec["value"])]
        values = spec["values"] if spec["values"] is not None else [spec["value"]]
        cells = {(scale, spec["axis"], value) for scale in spec["scales"] for value in values}
        treatment = seed_blocks([r for r in selected if r["method"] == spec["method"] and r["variant"] == spec["variant"]], spec["metric"], cells)
        reference = seed_blocks([r for r in selected if r["method"] == spec["reference"] and r["variant"] == spec["referenceVariant"]], spec["metric"], cells)
        for blocks in (treatment, reference):
            if [r["seed"] for r in blocks] != sorted(spec["seeds"]):
                raise ValueError(f"incomplete paired seed coverage: {spec['testId']}")
        result = paired_test([r["value"] for r in treatment], [r["value"] for r in reference], spec["metric"])
        results.append({**spec, **result})
        multiplier = 100 if spec["metric"] in PRIMARY[1:] else 1
        for left, right in zip(treatment, reference):
            mappings.append({"testId": spec["testId"], "seed": left["seed"],
                             "treatmentMeanRawUnit": left["value"], "referenceMeanRawUnit": right["value"],
                             "difference": (left["value"] - right["value"]) * multiplier,
                             "effectUnit": result["effectUnit"], "treatmentRunIds": left["runIds"],
                             "referenceRunIds": right["runIds"], "cells": left["cells"]})
    return holm(results), mappings


def descriptive_rows(rows):
    grouped = defaultdict(list)
    for row in rows:
        key = (row["group"], row["axis"], row["value"], row["scale"], row["method"], row["variant"])
        grouped[key].append(row)
        if row["group"] in ("main", "environment", "components", "flows", "weights", "cost_gate"):
            pooled = (row["group"], row["axis"], None if row["group"] == "cost_gate" else row["value"],
                      "pooled", row["method"], row["variant"])
            grouped[pooled].append(row)
    descriptions, mappings, wide = [], [], []
    for key, selected in sorted(grouped.items(), key=lambda item: canonical_json(item[0])):
        group, axis, value, scale, method, variant = key
        identifier = {"group": group, "axis": axis, "parameterValue": value, "scale": scale,
                      "methodKey": method, "variantKey": variant}
        paper = dict(identifier)
        for metric in DESCRIPTIVE_METRICS:
            blocks = seed_blocks(selected, metric)
            stats = summarize([b["value"] for b in blocks])
            for field in ("mean", "sd", "ci95", "ciLow", "ciHigh"):
                paper[f"{field}_{metric}"] = stats[field]
            paper.update(rowCount=stats["n"], n=stats["n"], rawRowCount=len(selected),
                         blockUnit="independent_seed", runIds=sorted({r["runId"] for r in selected}))
            multiplier = 100. if metric in PRIMARY[1:] else 1.
            unit = "percent" if multiplier == 100 else ("price_units" if metric == "totalRentalCost" else "native")
            descriptions.append({**identifier, "metric": metric, "n": stats["n"], "rawRowCount": len(selected),
                                 "unit": unit, "blockUnit": "independent_seed",
                                 **{field: stats[field] * multiplier for field in ("mean", "sd", "ci95", "ciLow", "ciHigh")}})
            for block in blocks:
                mappings.append({**identifier, "metric": metric, "seed": block["seed"],
                                 "valueRawUnit": block["value"], "runIds": block["runIds"], "cells": block["cells"]})
        wide.append(paper)
    return descriptions, mappings, wide


def _serial(value):
    if isinstance(value, float) and math.isinf(value):
        return "Infinity" if value > 0 else "-Infinity"
    if isinstance(value, float) and math.isnan(value):
        raise ValueError("NaN cannot be exported")
    if isinstance(value, (list, tuple, dict)):
        return canonical_json(value)
    return value


def write_csv(path, rows):
    rows = list(rows)
    fields = sorted({key for row in rows for key in row})
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields)
        writer.writeheader()
        for row in rows:
            writer.writerow({key: _serial(value) for key, value in row.items()})


def analyze(plan, records, output):
    indexed = validate_records(plan, records)
    specifications = comparison_specs()
    frozen = plan.get("comparisonSpecs")
    if isinstance(frozen, dict):
        frozen = frozen.get("comparisonSpecs")
    if frozen != specifications:
        raise ValueError("frozen statistical comparison definitions differ")
    rows = observation_rows(plan, indexed)
    actual = {(r["group"], r["axis"], r["value"], r["scale"], r["seed"], r["method"], r["variant"],
               r["mode"], canonical_json(r["params"])) for r in rows}
    if actual != expected_design() or len(rows) != len(actual) or len(indexed) != 2001:
        raise ValueError("incomplete or altered prespecified observation design")
    paired, paired_mapping = paired_rows(rows, specifications)
    descriptions, block_mapping, paper = descriptive_rows(rows)
    output = Path(output)
    statistics, tables = output / "statistics", output / "paper_tables"
    write_csv(statistics / "paired_tests.csv", paired)
    write_csv(statistics / "paired_seed_blocks.csv", paired_mapping)
    write_csv(statistics / "descriptive_summary.csv", descriptions)
    write_csv(statistics / "descriptive_seed_blocks.csv", block_mapping)
    write_csv(statistics / "raw_observation_map.csv", [{k: r[k] for k in ("group", "axis", "value", "scale", "seed", "method", "variant", "runId", "inputSha256")} for r in rows])
    files = {"table_main_by_scale.csv": [r for r in paper if r["group"] == "main" and r["scale"] != "pooled"],
             "table_main_overall.csv": [r for r in paper if r["group"] == "main" and r["scale"] == "pooled"],
             "table_environment_by_scale.csv": [r for r in paper if r["group"] == "environment" and r["scale"] != "pooled"],
             "table_overhead.csv": [r for r in paper if r["group"] == "overhead"],
             "table_mechanism.csv": [r for r in paper if r["group"] == "mechanism"],
             "table_statistical_tests.csv": paired,
             "table_rmws_comparison.csv": [r for r in paired if r["family"] == "rmws_comparison"]}
    for axis in AXES:
        filename = "table_arrival_sensitivity.csv" if axis == "lambda" else f"table_sensitivity_{axis}.csv"
        files[filename] = [r for r in paper if r["group"] == "environment" and r["axis"] == axis and r["scale"] == "pooled"]
    for group in ("components", "flows", "weights", "cost_gate"):
        selected = [dict(r) for r in paper if r["group"] == group and r["scale"] == "pooled"]
        effects = {(r["variant"], r["metric"]): r for r in paired if r["family"] == group}
        for row in selected:
            row["algorithmKey"] = row["methodKey"]
            row["methodKey"] = row["variantKey"]
            for metric, label in (("totalRentalCost", "deltaCostVsFullGpops"),
                                  ("countViolationRatio", "deltaCountViolationVsFullGpops"),
                                  ("positiveTimeViolationRatio", "deltaPositiveTimeViolationVsFullGpops")):
                effect = effects.get((row["variantKey"], metric))
                row[f"mean_{label}"] = effect["meanDifference"] if effect else 0.
                row[f"ci95_{label}"] = effect["ci95"] if effect else 0.
            row["mean_deltaSuccessRateVsFullGpops"] = -row["mean_deltaCountViolationVsFullGpops"]
        files["table_ablation.csv" if group == "components" else f"table_{group}.csv"] = selected
    for filename, data in files.items():
        write_csv(tables / filename, data)
    for group in ("overhead", "mechanism"):
        write_csv(statistics / f"{group}_runs.csv", [{"runId": r["runId"], "seed": r["seed"], "scale": r["scale"],
                  "lambda": r["params"]["lambda"], **indexed[r["runId"]]["diagnostics"],
                  "runtimeNanos": indexed[r["runId"]]["runtimeNanos"],
                  "opportunityMechanism": indexed[r["runId"]].get("opportunityMechanism")} for r in rows if r["group"] == group])
    report = {"schema": "unified-statistics-v1", "status": "complete", "observations": len(rows),
              "uniqueRuns": len(indexed), "pairedTests": len(paired),
              "families": dict(sorted(Counter(r["family"] for r in paired).items())),
              "sourceSha256": plan["sourceSha256"], "experimentProtocolSha256": plan["experimentProtocolSha256"],
              "comparisonSpecsSha256": digest(specifications), "analysisSourceSha256": hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
              "unit": "independent seed blocks", "ci": "two-sided marginal Student-t 95%, sample SD, df=N-1",
              "ratioEffectUnit": "percentage_points", "constantEffectEncoding": "Infinity/-Infinity with explicit status",
              "latencyQuantileScope": "run-level quantiles summarized across seeds, never pooled decision quantiles"}
    (statistics / "analysis_manifest.json").write_text(json.dumps(report, indent=2, sort_keys=True, allow_nan=False) + "\n")
    return report


def file_sha256(path):
    h = hashlib.sha256()
    with Path(path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def verify_raw_seals(output, records):
    output = Path(output).resolve()
    additions = {"runId", "jobId", "mode", "rawRecord", "rawRecordSha256"}
    for record in records:
        path = (output / record["rawRecord"]).resolve()
        if not path.is_relative_to(output) or file_sha256(path) != record["rawRecordSha256"]:
            raise ValueError("raw sidecar path/hash mismatch")
        raw = json.loads(path.read_text())
        if any(record.get(key) != value for key, value in raw.items()) or set(record) - set(raw) - additions:
            raise ValueError("validated stream differs from original raw sidecar")


def analyze_directory(output):
    output = Path(output).resolve()
    # The registry checks the immutable source, templates, protocol, compiled
    # classes, definition file and frozen plan seal. It does not read outcomes.
    location = Path(__file__).with_name("run_unified.py")
    spec = importlib.util.spec_from_file_location("unified_frozen_input_reader", location)
    registry = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(registry)
    plan, frozen = registry.read_frozen(output)
    validation = json.loads((output / "validation.json").read_text())
    if (validation.get("status") != "complete" or validation.get("validatedRuns") != len(plan["runs"])
            or validation.get("expectedRuns") != len(plan["runs"])):
        raise ValueError("complete independent registry validation is required")
    for key in ("sourceSha256", "experimentProtocolSha256"):
        if validation.get(key) != plan[key]:
            raise ValueError(f"stale validation {key}")
    raw_path = output / "validated_records.jsonl"
    with raw_path.open() as handle:
        records = [json.loads(line) for line in handle if line.strip()]
    verify_raw_seals(output, records)
    report = analyze(plan, records, output)
    import scipy
    report.update(planSha256=file_sha256(output / "plan.json"), validatedRecordsSha256=file_sha256(raw_path),
                  comparisonDefinitionsSha256=frozen["comparisonDefinitionsSha256"],
                  pythonVersion=sys.version, scipyVersion=scipy.__version__)
    (output / "statistics/analysis_manifest.json").write_text(json.dumps(report, indent=2, sort_keys=True, allow_nan=False) + "\n")
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write-definitions", type=Path)
    parser.add_argument("--output", type=Path, help="frozen new-protocol experiment directory")
    args = parser.parse_args()
    if args.write_definitions:
        payload = write_definitions(args.write_definitions)
        print(f"Frozen definitions: {payload['testCount']} tests, {payload['definitionsSha256']}")
    elif args.output:
        print(canonical_json(analyze_directory(args.output)))
    else:
        parser.error("provide --write-definitions or --output")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError) as error:
        raise SystemExit(f"UNIFIED STATISTICS ERROR: {error}")
