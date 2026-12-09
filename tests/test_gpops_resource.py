from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


def java_tool(name):
    home = Path(os.environ.get('JAVA_HOME', '/Applications/Processing.app/Contents/app/resources/jdk'))
    return str(home / 'bin' / name) if (home / 'bin' / name).exists() else shutil.which(name)


class GpopsResourceTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.build = tempfile.TemporaryDirectory(prefix='gpops-resource-tests-')
        cls.addClassCleanup(cls.build.cleanup)
        cls.classpath = os.pathsep.join([cls.build.name, str(ROOT / 'lib/*')])
        sources = sorted((ROOT / 'src/main/java').rglob('*.java'))
        command = [java_tool('javac'), '-encoding', 'UTF-8', '--release', '8', '-Xlint:-options',
                   '-cp', str(ROOT / 'lib/*'), '-d', cls.build.name]
        result = subprocess.run(command + [str(p) for p in sources] + [str(ROOT / 'tests/GpopsResourceRegression.java')],
                                cwd=ROOT, text=True, capture_output=True, timeout=120)
        if result.returncode:
            raise RuntimeError(result.stdout + result.stderr)

    def run_fixture(self, name):
        result = subprocess.run([java_tool('java'), '-cp', self.classpath,
                                 'ScheduleAgorithm.GpopsResourceRegression', name],
                                cwd=ROOT, text=True, capture_output=True, timeout=30)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_explicit_factor_keys_preserve_half_and_one_point_five(self): self.run_fixture('variants')
    def test_boundary_reference_and_cost_finish_index_ties(self): self.run_fixture('boundary')
    def test_boundary_only_audit_counts_reference_and_original_pool(self): self.run_fixture('boundary-audit')
    def test_admission_free_and_cost_only_relaxation_boundaries(self): self.run_fixture('admission')
    def test_same_state_opportunity_and_actual_identity_reuse(self): self.run_fixture('mechanism-on')
    def test_diagnostics_disabled_preserves_actual_selection(self): self.run_fixture('mechanism-off')
    def test_later_reuse_requires_original_readiness_pressure_and_fit(self): self.run_fixture('readiness')
    def test_optional_diagnostics_leave_choices_and_actual_audits_identical(self): self.run_fixture('equivalence')
    def test_uncapped_cost_uses_fixed_reference_and_zero_reference_monetary_unit(self): self.run_fixture('cost-normalization')


if __name__ == '__main__':
    unittest.main()
