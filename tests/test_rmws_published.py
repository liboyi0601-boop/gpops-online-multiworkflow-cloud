from pathlib import Path
import os
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


class RmwsPublishedTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.output = tempfile.TemporaryDirectory(prefix="rmws-published-audit-")
        cls.addClassCleanup(cls.output.cleanup)
        sources = sorted((ROOT / "src/main/java").rglob("*.java"))
        sources.append(ROOT / "tests/RmwsPublishedRegression.java")
        result = subprocess.run(
            ["javac", "-encoding", "UTF-8", "--release", "8", "-cp", str(ROOT / "lib/*"),
             "-d", cls.output.name] + list(map(str, sources)),
            cwd=ROOT, text=True, capture_output=True, timeout=120,
        )
        if result.returncode:
            raise RuntimeError(result.stdout + result.stderr)

    def contract(self, name):
        result = subprocess.run(
            ["java", "-cp", os.pathsep.join([self.output.name, str(ROOT / "lib/*")]),
             "audit.RmwsPublishedRegression", name],
            cwd=ROOT, text=True, capture_output=True, timeout=30,
        )
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_theta_pur_and_local_deadline_translation(self): self.contract("pur")
    def test_preprocessing_binds_workflow_metadata(self): self.contract("workflow_metadata")
    def test_feedback_recomputes_published_derived_values(self): self.contract("feedback")
    def test_join_feedback_waits_for_all_parents(self): self.contract("join_feedback")
    def test_confidence_prediction_keeps_actual_transfer_separate(self): self.contract("candidate_prediction")
    def test_idle_vm_boot_boundary_is_a_prediction_constraint(self): self.contract("booting_vm")
    def test_candidate_availability_is_observable_and_one_waiter_only(self): self.contract("observable_availability")
    def test_incremental_billing_ties_scan_order_and_fastest_fallback(self): self.contract("cost_order")
    def test_stable_ascending_lft_task_order(self): self.contract("task_order")


if __name__ == "__main__":
    unittest.main()
