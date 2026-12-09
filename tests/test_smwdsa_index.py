from pathlib import Path
import hashlib
import os
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


class SmwdsaIndexTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.output = tempfile.TemporaryDirectory(prefix="smwdsa-index-equivalence-")
        cls.addClassCleanup(cls.output.cleanup)
        snapshot = ROOT / "tests/reference/String_parallel_scheduling.before-index.java.txt"
        data = snapshot.read_bytes()
        if hashlib.sha256(data).hexdigest() != "3b09628096754ab9bdb216fc4718debf0b99e321a13fcd6d309e4ef1b37a8baf":
            raise RuntimeError("The frozen pre-optimization oracle changed")
        oracle = Path(cls.output.name) / "SmwdsaBeforeIndexOptimization.java"
        oracle.write_text(data.decode("utf-8").replace("String_parallel_scheduling", "SmwdsaBeforeIndexOptimization"))
        sources = sorted((ROOT / "src/main/java").rglob("*.java"))
        sources += [oracle, ROOT / "tests/SmwdsaIndexRegression.java"]
        result = subprocess.run(["javac", "-encoding", "UTF-8", "--release", "8", "-cp", str(ROOT / "lib/*"),
                                 "-d", cls.output.name] + list(map(str, sources)),
                                cwd=ROOT, text=True, capture_output=True, timeout=120)
        if result.returncode:
            raise RuntimeError(result.stdout + result.stderr)

    def contract(self, name):
        result = subprocess.run(["java", "-cp", os.pathsep.join([self.output.name, str(ROOT / "lib/*")]),
                                 "ScheduleAgorithm.SmwdsaIndexRegression", name],
                                cwd=ROOT, text=True, capture_output=True, timeout=90)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_controlled_ties_locality_joins_waiting_and_new_vm_batch_match_oracle(self): self.contract("controlled")
    def test_twenty_seeded_complete_six_shape_workloads_match_oracle(self): self.contract("seeded")
    def test_operation_counts_remove_repeated_linear_vm_searches(self): self.contract("operations")


if __name__ == "__main__":
    unittest.main()
