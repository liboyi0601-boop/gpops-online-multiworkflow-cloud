from pathlib import Path
import os
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


class UnifiedMetricsAuditTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.build = tempfile.TemporaryDirectory(prefix='gpops-unified-metrics-')
        cls.classes = Path(cls.build.name)
        sources = sorted((ROOT / 'src/main/java').rglob('*.java'))
        sources.append(ROOT / 'tests/UnifiedMetricsAuditRegression.java')
        result = subprocess.run(['javac', '-encoding', 'UTF-8', '--release', '8',
            '-cp', str(ROOT / 'lib/*'), '-d', str(cls.classes)] + [str(p) for p in sources],
            cwd=ROOT, text=True, capture_output=True)
        if result.returncode:
            raise RuntimeError(result.stdout + result.stderr)

    @classmethod
    def tearDownClass(cls):
        cls.build.cleanup()

    def run_contract(self, name):
        result = subprocess.run(['java', '-cp', os.pathsep.join([str(self.classes), str(ROOT / 'lib/*')]),
            'ScheduleAgorithm.UnifiedMetricsAuditRegression', name], cwd=ROOT,
            text=True, capture_output=True, timeout=30)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_long_busy_and_active_accumulation(self): self.run_contract('long_totals')
    def test_billing_starts_at_vm_work_start_with_startup_already_included(self): self.run_contract('billing_start')
    def test_positive_violation_pools_windows_within_case(self): self.run_contract('pooled_windows')
    def test_missing_and_unfinished_task_rejected(self): self.run_contract('incomplete')
    def test_startup_overlap_and_early_release_rejected(self): self.run_contract('timing')
    def test_wrong_and_nonfinite_vm_bill_rejected(self): self.run_contract('billing_invalid')
    def test_predecessor_transfer_and_integer_overflow_rejected(self): self.run_contract('precedence')
    def test_integer_wrapped_task_finish_rejected(self): self.run_contract('finish_overflow')
    def test_vm_roster_and_workflow_tasks_reconciled(self): self.run_contract('roster')
    def test_missing_and_unfinished_predecessor_rejected(self): self.run_contract('parent_integrity')


if __name__ == '__main__': unittest.main()
