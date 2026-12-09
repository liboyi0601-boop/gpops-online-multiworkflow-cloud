"""Separate-JVM cache publication contracts; all build and source state is isolated."""
from pathlib import Path
import csv
import hashlib
import os
import shutil
import subprocess
import tempfile
import time
import unittest

ROOT = Path(__file__).resolve().parents[1]


def java_tool(name):
    home = Path(os.environ.get('JAVA_HOME', '/Applications/Processing.app/Contents/app/resources/jdk'))
    return str(home / 'bin' / name) if (home / 'bin' / name).exists() else shutil.which(name)


def file_hash(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


class SharedInputCacheTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.build = tempfile.TemporaryDirectory(prefix='gpops-shared-input-tests-')
        cls.addClassCleanup(cls.build.cleanup)
        cls.project = Path(cls.build.name)
        # Source copying fixes the fingerprint across child JVMs while other agents edit.
        shutil.copytree(ROOT / 'src', cls.project / 'src')
        for name in ['lib', 'data']:
            (cls.project / name).symlink_to(ROOT / name, target_is_directory=True)
        cls.classes = cls.project / 'classes'
        cls.classpath = os.pathsep.join([str(cls.classes), str(cls.project / 'lib/*')])
        sources = sorted((cls.project / 'src/main/java').rglob('*.java'))
        command = [java_tool('javac'), '-encoding', 'UTF-8', '--release', '8', '-Xlint:-options',
                   '-cp', str(cls.project / 'lib/*'), '-d', str(cls.classes)]
        result = subprocess.run(command + [str(p) for p in sources] + [str(ROOT / 'tests/SharedInputCacheRegression.java')],
                                cwd=cls.project, text=True, capture_output=True, timeout=120)
        if result.returncode:
            raise RuntimeError(result.stdout + result.stderr)

    def runner_command(self, output, cache):
        return [java_tool('java'), '-Xmx1g', '-cp', self.classpath,
                'main.Algorithm44PaperScaleMixedMainRunner', '--scales=2', '--seeds=311',
                '--xml-list=Montage_25.xml', '--methods=gpops', '--output-dir=' + str(output),
                '--workload-dir=' + str(cache)]

    def invoke(self, output, cache, success=True):
        result = subprocess.run(self.runner_command(output, cache), cwd=self.project,
                                text=True, capture_output=True, timeout=40)
        if success:
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        else:
            self.assertNotEqual(0, result.returncode, 'Untrusted shared input was silently accepted:\n' + result.stdout)
        return result

    def helper(self, *args):
        result = subprocess.run([java_tool('java'), '-cp', self.classpath,
                                 'audit.SharedInputCacheRegression', *map(str, args)],
                                cwd=self.project, text=True, capture_output=True, timeout=20)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        return result

    def test_unsealed_mutated_runtime_cannot_be_reblessed(self):
        with tempfile.TemporaryDirectory(prefix='gpops-unsealed-mutated-') as temporary:
            case = Path(temporary); cache = case / 'cache'
            self.invoke(case / 'first', cache)
            input_path, = cache.glob('*.dat')
            before = file_hash(input_path)
            self.helper('mutate-runtime', input_path)
            mutated = file_hash(input_path)
            self.assertNotEqual(before, mutated, 'Fixture did not mutate the serialized real runtime')
            seal = Path(str(input_path) + '.sha256'); seal.unlink()
            self.invoke(case / 'second', cache, success=False)
            self.assertEqual(mutated, file_hash(input_path), 'Failure must preserve the unexpected input')
            self.assertFalse(seal.exists(), 'A mismatched unsealed input must never receive a new trusted checksum')

    def test_identical_unsealed_input_recovers_after_publish_before_seal(self):
        with tempfile.TemporaryDirectory(prefix='gpops-unsealed-identical-') as temporary:
            case = Path(temporary); cache = case / 'cache'
            self.invoke(case / 'first', cache)
            input_path, = cache.glob('*.dat')
            before = file_hash(input_path)
            seal = Path(str(input_path) + '.sha256'); seal.unlink()
            self.invoke(case / 'second', cache)
            self.assertEqual(before, file_hash(input_path))
            self.assertEqual(before, seal.read_text().strip())

    def test_runner_honors_process_lock_before_publishing_input(self):
        with tempfile.TemporaryDirectory(prefix='gpops-input-lock-') as temporary:
            case = Path(temporary); cache = case / 'cache'
            self.invoke(case / 'first', cache)
            input_path, = cache.glob('*.dat')
            before = file_hash(input_path)
            input_path.unlink(); Path(str(input_path) + '.sha256').unlink()
            ready, release = case / 'ready', case / 'release'
            holder = subprocess.Popen([java_tool('java'), '-cp', self.classpath,
                'audit.SharedInputCacheRegression', 'hold-lock', str(input_path) + '.lock', str(ready), str(release)],
                cwd=self.project, text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
            runner = None
            try:
                deadline = time.monotonic() + 10
                while not ready.exists() and holder.poll() is None and time.monotonic() < deadline:
                    time.sleep(.01)
                self.assertTrue(ready.exists(), 'Helper did not acquire OS file lock')
                runner = subprocess.Popen(self.runner_command(case / 'second', cache), cwd=self.project,
                    text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
                deadline = time.monotonic() + 2
                while not input_path.exists() and runner.poll() is None and time.monotonic() < deadline:
                    time.sleep(.01)
                self.assertFalse(input_path.exists(), 'Runner published shared data while another JVM held its input lock')
                self.assertIsNone(runner.poll(), 'Runner completed while another JVM held its input lock')
            finally:
                release.touch()
                stdout, stderr = holder.communicate(timeout=10)
                if runner is not None:
                    runner_stdout, runner_stderr = runner.communicate(timeout=40)
            self.assertEqual(0, holder.returncode, stdout + stderr)
            self.assertEqual(0, runner.returncode, runner_stdout + runner_stderr)
            self.assertEqual(before, file_hash(input_path))

    def test_two_jvms_share_one_complete_input_and_matching_hash(self):
        with tempfile.TemporaryDirectory(prefix='gpops-two-input-readers-') as temporary:
            case = Path(temporary); cache = case / 'cache'
            processes = [subprocess.Popen(self.runner_command(case / name, cache), cwd=self.project,
                text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE) for name in ['first', 'second']]
            try:
                for process in processes:
                    stdout, stderr = process.communicate(timeout=40)
                    self.assertEqual(0, process.returncode, stdout + stderr)
            finally:
                for process in processes:
                    if process.poll() is None:
                        process.kill(); process.communicate()
            hashes = []
            for name in ['first', 'second']:
                with (case / name / 'algorithm44_long.csv').open() as handle:
                    row, = csv.DictReader(handle)
                hashes.append(row['inputSha256'])
                self.assertEqual('50', row['finishedTaskCount'])
            input_path, = cache.glob('*.dat')
            self.assertEqual([file_hash(input_path)] * 2, hashes)
            self.assertEqual(hashes[0], Path(str(input_path) + '.sha256').read_text().strip())

    def test_stray_partial_temporary_file_is_never_input(self):
        with tempfile.TemporaryDirectory(prefix='gpops-input-stray-temp-') as temporary:
            case = Path(temporary); cache = case / 'cache'; cache.mkdir()
            orphan = cache / 'unified-interrupted.dat.tmp'; orphan.write_bytes(b'partial serialization')
            self.invoke(case / 'run', cache)
            self.assertEqual(1, len(list(cache.glob('*.dat'))))
            self.assertEqual(b'partial serialization', orphan.read_bytes())
            self.assertFalse(Path(str(orphan) + '.sha256').exists())


if __name__ == '__main__':
    unittest.main()
