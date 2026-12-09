from pathlib import Path
import os
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


class DriverDiagnosticsTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.build = tempfile.TemporaryDirectory(prefix='gpops-driver-diagnostics-')
        cls.classes = Path(cls.build.name)
        sources = sorted((ROOT / 'src/main/java').rglob('*.java'))
        sources.append(ROOT / 'tests/DriverDiagnosticsRegression.java')
        result = subprocess.run(['javac', '-encoding', 'UTF-8', '--release', '8',
            '-cp', str(ROOT / 'lib/*'), '-d', str(cls.classes)] + [str(p) for p in sources],
            cwd=ROOT, text=True, capture_output=True)
        if result.returncode:
            raise RuntimeError(result.stdout + result.stderr)

    @classmethod
    def tearDownClass(cls):
        cls.build.cleanup()

    def run_driver(self, method):
        result = subprocess.run(['java', '-cp', os.pathsep.join([str(self.classes), str(ROOT / 'lib/*')]),
            'ScheduleAgorithm.DriverDiagnosticsRegression', method], cwd=ROOT,
            text=True, capture_output=True, timeout=60)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_nosf_fast_path(self): self.run_driver('nosf')
    def test_weighted_rmws_shared_driver(self): self.run_driver('rmws')
    def test_gpops_shared_driver(self): self.run_driver('gpops')
    def test_published_rmws_shared_driver(self): self.run_driver('rmws-published')
    def test_smwdsa_arrivals_and_completions(self): self.run_driver('smwdsa')


if __name__ == '__main__':
    unittest.main()
