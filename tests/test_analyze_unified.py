from pathlib import Path
import importlib.util
import math
import copy
import json
import tempfile
import subprocess
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("analyze_unified", ROOT / "scripts/analyze_unified.py")
analysis = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(analysis)


class FrozenDefinitionsTests(unittest.TestCase):
    def test_exact_prespecified_families_have_534_unique_tests(self):
        specifications = analysis.comparison_specs()
        self.assertEqual(534, len(specifications))
        self.assertEqual(534, len({s["testId"] for s in specifications}))
        counts = {}
        for spec in specifications:
            counts[spec["family"]] = counts.get(spec["family"], 0) + 1
            self.assertEqual(10 if spec["family"] in {"main_overall", "main_by_scale"}
                             or spec["testId"].startswith("rmws_comparison/main/") else 5, spec["expectedN"])
        self.assertEqual({"main_overall": 9, "main_by_scale": 54, "environment_alpha": 81,
                          "environment_beta": 81, "environment_gamma": 63, "environment_lambda": 45,
                          "rmws_comparison": 93, "components": 15, "flows": 9, "weights": 81,
                          "cost_gate": 3}, counts)

    def test_definition_cli_does_not_require_experiment_records(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / "definitions.json"
            result = subprocess.run([sys.executable, str(ROOT / "scripts/analyze_unified.py"),
                                     "--write-definitions", str(path)], capture_output=True, text=True)
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)
            data = json.loads(path.read_text())
            self.assertEqual(534, data["testCount"])
            self.assertEqual(analysis.comparison_specs(), data["comparisonSpecs"])


class StatisticalMathTests(unittest.TestCase):
    def test_known_student_interval_uses_sample_sd_and_n_minus_one(self):
        result = analysis.summarize([1, 2, 3, 4, 5])
        self.assertEqual(5, result["n"])
        self.assertEqual(3, result["mean"])
        self.assertAlmostEqual(math.sqrt(2.5), result["sd"], places=12)
        self.assertAlmostEqual(1.96324316147756, result["ci95"], places=10)
        self.assertAlmostEqual(1.03675683852244, result["ciLow"], places=10)

    def test_paired_test_and_ratio_effect_units(self):
        result = analysis.paired_test([.02, .04, .06, .08, .10], [.01, .02, .03, .04, .05],
                                      "positiveTimeViolationRatio")
        self.assertAlmostEqual(3, result["meanDifference"], places=12)
        self.assertAlmostEqual(math.sqrt(2.5), result["sdDifference"], places=12)
        self.assertAlmostEqual(1.897366596101028, result["dz"], places=12)
        self.assertAlmostEqual(.01323559956368, result["p"], places=11)
        self.assertEqual("percentage_points", result["effectUnit"])

    def test_constant_pairs_are_classified_without_finite_effect_fabrication(self):
        zero = analysis.paired_test([1, 2, 3], [1, 2, 3], "totalRentalCost")
        self.assertEqual((1, 0, "constant_zero"), (zero["p"], zero["dz"], zero["status"]))
        constant = analysis.paired_test([2, 3, 4], [1, 2, 3], "totalRentalCost")
        self.assertEqual((0, "constant_nonzero"), (constant["p"], constant["status"]))
        self.assertTrue(math.isinf(constant["dz"]))
        self.assertEqual((1, 1), (constant["ciLow"], constant["ciHigh"]))

    def test_holm_is_monotone_and_never_crosses_families(self):
        rows = [{"testId": "a1", "family": "a", "p": .01},
                {"testId": "a2", "family": "a", "p": .04},
                {"testId": "a3", "family": "a", "p": .03},
                {"testId": "b1", "family": "b", "p": .03}]
        result = {r["testId"]: r["pHolm"] for r in analysis.holm(rows)}
        self.assertEqual({"a1": .03, "a2": .06, "a3": .06, "b1": .03}, result)

    def test_scale_rows_are_averaged_inside_seed_before_summary(self):
        rows = [{"seed": seed, "scale": scale, "axis": None, "value": None,
                 "runId": f"r-{seed}-{scale}", "metrics": {"totalRentalCost": value}}
                for seed, scale, value in [(311, 30, 10), (311, 50, 30), (313, 30, 100), (313, 50, 300)]]
        blocks = analysis.seed_blocks(rows, "totalRentalCost", {(30, None, None), (50, None, None)})
        self.assertEqual([20, 200], [r["value"] for r in blocks])
        self.assertEqual(2, analysis.summarize([r["value"] for r in blocks])["n"])
        self.assertEqual(["r-311-30", "r-311-50"], blocks[0]["runIds"])
        with self.assertRaisesRegex(ValueError, "cell|duplicate"):
            analysis.seed_blocks(rows + rows[:1], "totalRentalCost")
        with self.assertRaisesRegex(ValueError, "cell|incomplete"):
            analysis.seed_blocks(rows[:-1], "totalRentalCost", {(30, None, None), (50, None, None)})


def one_record_fixture():
    params = {"alpha": .2, "beta": .2, "gamma": 4., "lambda": .2}
    run = {"runId": "run-a", "jobId": "job-a", "method": "gpops", "variant": "full",
           "scale": 30, "seed": 311, "params": params, "mode": "standard"}
    observation = {"group": "main", "runId": "run-a", "method": "gpops", "variant": "full", "scale": 30, "seed": 311}
    plan = {"schema": "unified-experiment-plan-v1", "status": "frozen", "sourceSha256": "1" * 64,
            "experimentProtocolSha256": "2" * 64, "runs": [run], "observations": [observation]}
    record = {"schema": "unified-run-v3", "status": "complete", "runId": "run-a", "jobId": "job-a",
              "sourceSha256": "1" * 64, "experimentProtocolSha256": "2" * 64,
              "protocolFingerprint": "3" * 64, "inputSha256": "4" * 64,
              "methodKey": "gpops", "variantKey": "full", "scale": 30, "seed": 311,
              "parameters": params, "runtimeNanos": 2000000,
              "metrics": {"totalRentalCost": 10., "positiveTimeViolationRatio": .02, "countViolationRatio": .1,
                          "resourceUtilization": .5, "timeViolationSignedRatio": -.3, "successRatePercent": 90.,
                          "workflowCount": 30, "totalTaskCount": 60, "finishedTaskCount": 60},
              "diagnostics": {"decisionCount": 60, "meanMs": .01, "p95Ms": .02, "p99Ms": .03, "maxMs": .04,
                              "decisionNanos": 600000, "preprocessingNanos": 100000, "scheduleNanos": 700000,
                              "maxReadyCount": 30, "maxVmOptions": 7, "maxFilteredOptions": 7}}
    return plan, record


class NewProtocolValidationTests(unittest.TestCase):
    def test_complete_new_record_accepts_shared_observation_references_once(self):
        plan, record = one_record_fixture()
        plan["observations"].append({**plan["observations"][0], "group": "components"})
        self.assertEqual({"run-a"}, set(analysis.validate_records(plan, [record])))

    def test_rejects_stale_source_protocol_environment_and_incomplete_records(self):
        plan, record = one_record_fixture()
        mutations = [("sourceSha256", "8" * 64), ("experimentProtocolSha256", "9" * 64),
                     ("status", "partial"), ("schema", "legacy"), ("methodKey", "nosf")]
        for key, value in mutations:
            bad = {**record, key: value}
            with self.subTest(key=key), self.assertRaises(ValueError):
                analysis.validate_records(plan, [bad])
        bad = copy.deepcopy(record); bad["parameters"]["beta"] = .3
        with self.assertRaises(ValueError): analysis.validate_records(plan, [bad])
        bad = copy.deepcopy(record); bad["metrics"]["finishedTaskCount"] = 59
        with self.assertRaises(ValueError): analysis.validate_records(plan, [bad])
        with self.assertRaises(ValueError): analysis.validate_records({**plan, "status": "draft"}, [record])

    def test_rejects_missing_duplicate_unknown_and_nonfinite_raw_records(self):
        plan, record = one_record_fixture()
        for records in ([], [record, record], [{**record, "runId": "unknown"}]):
            with self.subTest(records=len(records)), self.assertRaises(ValueError):
                analysis.validate_records(plan, records)
        bad = copy.deepcopy(record); bad["metrics"]["totalRentalCost"] = float("nan")
        with self.assertRaises(ValueError): analysis.validate_records(plan, [bad])

    def test_paired_inputs_must_match_and_duplicate_observations_are_rejected(self):
        plan, record = one_record_fixture()
        plan["runs"].append({**plan["runs"][0], "runId": "run-b", "method": "nosf", "variant": "default"})
        plan["observations"].append({**plan["observations"][0], "runId": "run-b", "method": "nosf", "variant": "default"})
        second = {**record, "runId": "run-b", "methodKey": "nosf", "variantKey": "default", "inputSha256": "8" * 64}
        with self.assertRaisesRegex(ValueError, "input"):
            analysis.validate_records(plan, [record, second])
        second["inputSha256"] = record["inputSha256"]
        self.assertEqual(2, len(analysis.validate_records(plan, [record, second])))
        plan["observations"].append(plan["observations"][0])
        with self.assertRaisesRegex(ValueError, "duplicate"):
            analysis.validate_records(plan, [record, second])

    def test_missing_mechanism_or_inconsistent_diagnostics_are_incomplete(self):
        plan, record = one_record_fixture()
        bad = copy.deepcopy(record); bad["diagnostics"]["meanMs"] = .1
        with self.assertRaises(ValueError): analysis.validate_records(plan, [bad])
        plan["runs"][0]["mode"] = "mechanism"
        with self.assertRaises(ValueError): analysis.validate_records(plan, [record])


def full_synthetic_fixture():
    registry_spec = importlib.util.spec_from_file_location("unified_registry_fixture", ROOT / "scripts/run_unified.py")
    registry = importlib.util.module_from_spec(registry_spec)
    registry_spec.loader.exec_module(registry)
    plan = registry.make_plan(json.loads((ROOT / "EXPERIMENT_PROTOCOL.json").read_text()))
    plan.update(status="frozen", sourceSha256="1" * 64, experimentProtocolSha256="2" * 64,
                comparisonSpecs=analysis.comparison_specs())
    records = []
    for run in plan["runs"]:
        record = copy.deepcopy(one_record_fixture()[1])
        record.update(runId=run["runId"], jobId=run["jobId"], methodKey=run["method"],
                      variantKey=run["variant"], scale=run["scale"], seed=run["seed"], parameters=run["params"],
                      inputSha256=analysis.digest([run["params"], run["scale"], run["seed"]]),
                      protocolFingerprint=analysis.digest(run["params"]))
        record["metrics"].update(workflowCount=run["scale"], totalTaskCount=run["scale"] * 2,
                                 finishedTaskCount=run["scale"] * 2,
                                 totalRentalCost=run["scale"] + run["seed"] % 7 + (1 if run["method"] == "gpops" else 0))
        record["diagnostics"].update(decisionCount=run["scale"] * 2, decisionNanos=run["scale"] * 20000,
                                     scheduleNanos=run["scale"] * 20000 + 100000)
        if run["mode"] == "mechanism": record["opportunityMechanism"] = {"enabled": True}
        records.append(record)
    return plan, records


class FullExportTests(unittest.TestCase):
    def test_exact_grid_exports_seed_mapping_and_plot_tables_without_legacy(self):
        plan, records = full_synthetic_fixture()
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            report = analysis.analyze(plan, records, output)
            self.assertEqual((2241, 2001, 534), (report["observations"], report["uniqueRuns"], report["pairedTests"]))
            import csv
            paired = list(csv.DictReader((output / "statistics/paired_tests.csv").read_text().splitlines()))
            self.assertEqual(534, len(paired))
            overall = [r for r in paired if r["family"] == "main_overall"]
            self.assertTrue(all(r["n"] == "10" for r in overall))
            cost = next(r for r in overall if r["metric"] == "totalRentalCost")
            self.assertEqual(("1.0", "constant_nonzero", "Infinity"),
                             (cost["meanDifference"], cost["status"], cost["dz"]))
            mapping = list(csv.DictReader((output / "statistics/paired_seed_blocks.csv").read_text().splitlines()))
            first = next(r for r in mapping if r["testId"] == cost["testId"])
            self.assertEqual(6, len(json.loads(first["treatmentRunIds"])))
            main = list(csv.DictReader((output / "paper_tables/table_main_by_scale.csv").read_text().splitlines()))
            self.assertEqual(30, len(main))
            self.assertTrue(all(r["rowCount"] == "10" for r in main))
            sensitivity = list(csv.DictReader((output / "paper_tables/table_sensitivity_alpha.csv").read_text().splitlines()))
            self.assertEqual(45, len(sensitivity))
            self.assertTrue(all(r["rowCount"] == "5" for r in sensitivity))
            self.assertTrue(all(r["scale"] == "pooled" for r in sensitivity))

    def test_incomplete_design_or_changed_frozen_tests_produces_no_tables(self):
        plan, records = full_synthetic_fixture()
        for change in ("design", "definition"):
            bad = copy.deepcopy(plan)
            if change == "design": bad["observations"] = bad["observations"][:-1]
            else: bad["comparisonSpecs"][0]["expectedN"] = 999
            with tempfile.TemporaryDirectory() as temporary:
                with self.subTest(change=change), self.assertRaises(ValueError):
                    analysis.analyze(bad, records, Path(temporary))
                self.assertEqual([], list(Path(temporary).iterdir()))

    def test_raw_stream_cannot_diverge_from_original_sidecar_seal(self):
        plan, record = one_record_fixture()
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            raw = {k: v for k, v in record.items() if k not in {"runId", "jobId"}}
            path = output / "raw.json"
            path.write_text(json.dumps(raw))
            record.update(rawRecord="raw.json", rawRecordSha256=analysis.file_sha256(path))
            analysis.verify_raw_seals(output, [record])
            altered = copy.deepcopy(record); altered["metrics"]["totalRentalCost"] = 999
            with self.assertRaises(ValueError): analysis.verify_raw_seals(output, [altered])
            path.write_text(json.dumps({**raw, "scale": 31}))
            with self.assertRaises(ValueError): analysis.verify_raw_seals(output, [record])


if __name__ == "__main__":
    unittest.main()
