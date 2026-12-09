"""A valid tiny Java result must keep its actual execution context at ingestion."""
from pathlib import Path
import csv
import importlib.util
import json
import os
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


def java_tool(name):
    home = Path(os.environ.get('JAVA_HOME', '/Applications/Processing.app/Contents/app/resources/jdk'))
    return str(home / 'bin' / name) if (home / 'bin' / name).exists() else shutil.which(name)


class JobContextValidationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.build = tempfile.TemporaryDirectory(prefix='gpops-job-context-tests-')
        cls.addClassCleanup(cls.build.cleanup)
        cls.project = Path(cls.build.name)
        shutil.copytree(ROOT / 'src', cls.project / 'src')
        for name in ['lib', 'data']:
            (cls.project / name).symlink_to(ROOT / name, target_is_directory=True)
        cls.classes = cls.project / 'classes'
        cls.classpath = os.pathsep.join([str(cls.classes), str(cls.project / 'lib/*')])
        sources = sorted((cls.project / 'src/main/java').rglob('*.java'))
        result = subprocess.run([java_tool('javac'), '-encoding', 'UTF-8', '--release', '8',
            '-Xlint:-options', '-cp', str(cls.project / 'lib/*'), '-d', str(cls.classes), *map(str, sources)],
            cwd=cls.project, text=True, capture_output=True, timeout=120)
        if result.returncode:
            raise RuntimeError(result.stdout + result.stderr)
        spec = importlib.util.spec_from_file_location('job_context_registry', ROOT / 'scripts/run_unified.py')
        cls.registry = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.registry)

    def real_case(self, output, actual_mode='standard', expected_mode='standard', actual_job='expected-job', vm_arguments=None, expected_execution=None):
        expected_job = 'expected-job'
        directory = output / 'jobs' / expected_job
        command = [java_tool('java'), *(vm_arguments or ['-Xmx1g']), '-Dgpops.experimentProtocolSha256=' + '2' * 64,
                   '-Dgpops.runMode=' + actual_mode, '-Dgpops.jobId=' + actual_job]
        if actual_mode != 'standard':
            command.append('-Dgpops.profileDir=' + str(directory / 'profiles'))
        if actual_mode == 'mechanism':
            command.append('-Dgpops.mechanism=true')
        command += ['-cp', self.classpath, 'main.Algorithm44PaperScaleMixedMainRunner',
                    '--scales=1', '--seeds=311', '--xml-list=Montage_25.xml', '--methods=gpops',
                    '--output-dir=' + str(directory)]
        result = subprocess.run(command, cwd=self.project, text=True, capture_output=True, timeout=40)
        self.assertEqual(0, result.returncode, 'The fixture must be a complete real Java case:\n' + result.stdout + result.stderr)
        with (directory / 'algorithm44_long.csv').open() as handle:
            row, = csv.DictReader(handle)
        record = json.loads((directory / row['recordPath']).read_text())
        self.assertEqual(actual_mode, record['runMode'])
        self.assertEqual(actual_job, record['jobId'])
        self.assertEqual(actual_mode == 'mechanism', record['opportunityMechanism']['enabled'])
        self.assertEqual(25, record['metrics']['finishedTaskCount'])
        params = {key: record['parameters'][key] for key in ['alpha', 'beta', 'gamma', 'lambda']}
        run = {'runId': 'expected-run', 'jobId': expected_job, 'method': 'gpops', 'variant': 'full',
               'scale': 1, 'seed': 311, 'params': params, 'mode': expected_mode}
        plan = {'sourceSha256': record['sourceSha256'], 'experimentProtocolSha256': record['experimentProtocolSha256'],
                'runs': [run]}
        if expected_execution is not None:
            plan['executionConfig'] = expected_execution
        job = {'jobId': expected_job, 'runIds': [run['runId']], 'methods': ['gpops'], 'variant': 'full',
               'scale': 1, 'seed': 311, 'params': params, 'mode': expected_mode}
        return job, plan

    def frozen_case(self, output, *overrides):
        config = dict(self.registry.EXECUTION_CONFIG)
        arguments = ['-Xmx' + config['heap'], *config['jvmFlags'], '-Dgpops.concurrencyCap=4', *overrides]
        return self.real_case(output, vm_arguments=arguments, expected_execution=config)

    def test_frozen_runtime_is_accepted_and_effective_settings_are_recorded(self):
        with tempfile.TemporaryDirectory(prefix='gpops-job-frozen-runtime-') as temporary:
            output = Path(temporary)
            job, plan = self.frozen_case(output)
            record, = self.registry.load_job(output, job, plan)
            runtime = record['runtimeEnvironment']
            self.assertEqual(8 * 1024**3, runtime['maxHeapBytes'])
            self.assertEqual({'MaxHeapSize': 8 * 1024**3, 'ActiveProcessorCount': 2,
                              'ParallelGCThreads': 2, 'ConcGCThreads': 1}, runtime.get('effectiveJvmOptions'))

    def test_observed_heap_and_each_effective_option_must_match_the_requested_flags(self):
        import copy
        with tempfile.TemporaryDirectory(prefix='gpops-job-effective-observations-') as temporary:
            output = Path(temporary)
            job, plan = self.frozen_case(output)
            record, = self.registry.load_job(output, job, plan)
            runtime = record['runtimeEnvironment']
            changes = [('maxHeapBytes', 1024**3), ('MaxHeapSize', 1024**3),
                       ('ActiveProcessorCount', 1), ('ParallelGCThreads', 1), ('ConcGCThreads', 2)]
            for name, value in changes:
                with self.subTest(observation=name):
                    changed = copy.deepcopy(runtime)
                    if name == 'maxHeapBytes': changed[name] = value
                    else: changed['effectiveJvmOptions'][name] = value
                    with self.assertRaises(ValueError):
                        self.registry.validate_runtime_environment(changed, plan['executionConfig'], 'standard')

    def test_later_heap_override_cannot_enter_frozen_eight_gib_results(self):
        with tempfile.TemporaryDirectory(prefix='gpops-job-overridden-heap-') as temporary:
            output = Path(temporary)
            job, plan = self.frozen_case(output, '-Xmx1g')
            with self.assertRaises(ValueError, msg='Presence of earlier -Xmx8g cannot certify the effective 1 GiB heap'):
                self.registry.load_job(output, job, plan)

    def test_heap_alias_override_is_rejected(self):
        with tempfile.TemporaryDirectory(prefix='gpops-job-heap-alias-') as temporary:
            output = Path(temporary)
            job, plan = self.frozen_case(output, '-XX:MaxHeapSize=1g')
            with self.assertRaises(ValueError):
                self.registry.load_job(output, job, plan)

    def test_later_gc_thread_overrides_are_rejected(self):
        for flag in ['-XX:ParallelGCThreads=1', '-XX:ConcGCThreads=2']:
            with self.subTest(flag=flag), tempfile.TemporaryDirectory(prefix='gpops-job-gc-override-') as temporary:
                output = Path(temporary)
                job, plan = self.frozen_case(output, flag)
                with self.assertRaises(ValueError, msg='Frozen GC argument presence cannot certify an overridden thread value'):
                    self.registry.load_job(output, job, plan)

    def test_duplicate_matching_heap_processor_and_gc_flags_are_rejected(self):
        for flag in ['-Xmx8g', '-XX:ActiveProcessorCount=2', '-XX:ParallelGCThreads=2', '-XX:ConcGCThreads=1']:
            with self.subTest(flag=flag), tempfile.TemporaryDirectory(prefix='gpops-job-duplicate-flag-') as temporary:
                output = Path(temporary)
                job, plan = self.frozen_case(output, flag)
                with self.assertRaises(ValueError, msg='Execution must have one unambiguous frozen flag per setting'):
                    self.registry.load_job(output, job, plan)

    def test_correctly_bound_standard_record_is_accepted(self):
        with tempfile.TemporaryDirectory(prefix='gpops-job-bound-standard-') as temporary:
            output = Path(temporary)
            job, plan = self.real_case(output)
            records = self.registry.load_job(output, job, plan)
            self.assertEqual(1, len(records))
            self.assertEqual('standard', records[0]['runMode'])
            self.assertEqual('expected-job', records[0]['jobId'])

    def test_overhead_raw_mode_cannot_be_relabelled_as_standard(self):
        with tempfile.TemporaryDirectory(prefix='gpops-job-wrong-mode-') as temporary:
            output = Path(temporary)
            job, plan = self.real_case(output, actual_mode='overhead', expected_mode='standard')
            with self.assertRaises(ValueError, msg='A truthful overhead trace must not enter standard timing results'):
                self.registry.load_job(output, job, plan)

    def test_wrong_raw_job_id_cannot_be_overwritten_by_expected_job(self):
        with tempfile.TemporaryDirectory(prefix='gpops-job-wrong-id-') as temporary:
            output = Path(temporary)
            job, plan = self.real_case(output, actual_job='different-job')
            with self.assertRaises(ValueError, msg='Job ingestion must preserve and verify the raw job identity'):
                self.registry.load_job(output, job, plan)

    def test_mechanism_enabled_record_cannot_enter_overhead_job(self):
        with tempfile.TemporaryDirectory(prefix='gpops-job-contaminated-overhead-') as temporary:
            output = Path(temporary)
            job, plan = self.real_case(output, actual_mode='mechanism', expected_mode='overhead')
            with self.assertRaises(ValueError, msg='Mechanism observation overhead cannot enter overhead-only timings'):
                self.registry.load_job(output, job, plan)


if __name__ == '__main__':
    unittest.main()
