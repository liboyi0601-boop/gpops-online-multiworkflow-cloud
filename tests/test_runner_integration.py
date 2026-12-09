"""Real runner contracts: stale reuse must fail before a result can be accepted."""
from pathlib import Path
import csv
import json
import os
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


class RunnerIntegrationTests(unittest.TestCase):
    def invoke(self, output, *args, success=True, java_properties=()):
        command = ['java', '-Xmx1g', *java_properties, '-cp', os.pathsep.join(['build/classes', 'lib/*']),
                   'main.Algorithm44PaperScaleMixedMainRunner', '--scales=2', '--seeds=311',
                   '--xml-list=Montage_25.xml', '--methods=gpops', '--output-dir=' + str(output), *args]
        result = subprocess.run(command, cwd=ROOT, capture_output=True, text=True, timeout=60)
        if success:
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        else:
            self.assertNotEqual(0, result.returncode, 'Unsafe reuse unexpectedly succeeded:\n' + result.stdout)
        return result

    def test_named_variant_reaches_real_runner_and_record(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / 'run'
            self.invoke(output, '--gpops-variant=task-0-x15')
            with (output / 'algorithm44_long.csv').open() as handle:
                rows = list(csv.DictReader(handle))
            self.assertEqual('task-0-x15', rows[0]['variantKey'])
            record = json.loads((output / rows[0]['recordPath']).read_text())
            self.assertEqual('task-0-x15', record['variantKey'])
            self.assertEqual(50, record['metrics']['finishedTaskCount'])

    def test_changed_environment_cannot_resume(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / 'run'
            self.invoke(output)
            original = (output / 'algorithm44_long.csv').read_bytes()
            self.invoke(output, '--transfer-variance=0.3', '--resume', success=False)
            self.assertEqual(original, (output / 'algorithm44_long.csv').read_bytes())

    def test_second_run_needs_explicit_resume_and_valid_resume_preserves_rows(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / 'run'
            self.invoke(output)
            original = (output / 'algorithm44_long.csv').read_bytes()
            self.invoke(output, success=False)
            self.invoke(output, '--resume')
            self.assertEqual(original, (output / 'algorithm44_long.csv').read_bytes())

    def test_corrupt_workload_cannot_be_accepted_on_resume(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / 'run'
            self.invoke(output)
            workload = next((output / 'workloads').glob('*.dat'))
            workload.write_bytes(workload.read_bytes() + b'corrupt')
            self.invoke(output, '--resume', success=False)

    def test_corrupt_summary_row_cannot_resume(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / 'run'
            self.invoke(output)
            path = output / 'algorithm44_long.csv'
            with path.open() as handle:
                reader = csv.DictReader(handle)
                columns = reader.fieldnames
                rows = list(reader)
            rows[0]['totalRentalCost'] = '999999.0'
            with path.open('w') as handle:
                writer = csv.DictWriter(handle, columns)
                writer.writeheader()
                writer.writerows(rows)
            self.invoke(output, '--resume', success=False)

    def test_protocol_and_variant_changes_cannot_resume(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / 'run'
            self.invoke(output, '--gpops-variant=full')
            self.invoke(output, '--gpops-variant=without-positive-risk', '--resume', success=False)

    def test_false_source_claim_and_changed_analysis_protocol_are_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / 'run'
            self.invoke(output, java_properties=('-Dgpops.experimentProtocolSha256=protocol-A',))
            self.invoke(output, '--resume', success=False,
                        java_properties=('-Dgpops.experimentProtocolSha256=protocol-B',))
            self.invoke(Path(temp) / 'false-source', success=False,
                        java_properties=('-Dgpops.sourceHash=wrong-source',))

    def test_atomic_record_recovers_interrupted_csv_without_rerunning(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / 'run'
            self.invoke(output)
            csv_file=output / 'algorithm44_long.csv'
            original=csv_file.read_bytes()
            csv_file.unlink()  # Simulate interruption between record commit and CSV replacement.
            resumed=self.invoke(output, '--resume')
            self.assertNotIn('Run 1/',resumed.stdout)
            self.assertEqual(original,csv_file.read_bytes())

    def test_changed_heap_or_job_identity_cannot_mix_timing_records(self):
        with tempfile.TemporaryDirectory() as temp:
            output=Path(temp)/'run'
            self.invoke(output,java_properties=('-Dgpops.jobId=job-A',))
            self.invoke(output,'--resume',success=False,java_properties=('-Dgpops.jobId=job-B',))
            self.invoke(output,'--resume',success=False,java_properties=('-Dgpops.jobId=job-A','-Xmx512m'))

    def test_run_mode_binds_trace_and_mechanism_to_raw_record(self):
        with tempfile.TemporaryDirectory() as temp:
            self.invoke(Path(temp)/'invalid',success=False,java_properties=('-Dgpops.mechanism=true',))
            output=Path(temp)/'profile'
            self.invoke(output,java_properties=('-Dgpops.runMode=overhead','-Dgpops.jobId=profile-job',
                        '-Dgpops.profileDir='+str(Path(temp)/'traces')))
            with (output/'algorithm44_long.csv').open() as handle:row=next(csv.DictReader(handle))
            record=json.loads((output/row['recordPath']).read_text())
            self.assertEqual('overhead',record['runMode'])
            self.assertEqual('profile-job',record['jobId'])
            self.assertFalse(record['opportunityMechanism']['enabled'])
            self.assertGreater(record['runtimeEnvironment']['maxHeapBytes'],0)

    def test_all_methods_share_input_and_runtime_state_resets_between_orders(self):
        orders=['nosf,rmws,gpops,smwdsa,rmws-published','rmws-published,smwdsa,gpops,rmws,nosf']
        with tempfile.TemporaryDirectory() as temp:
            results=[]
            for index,order in enumerate(orders):
                output=Path(temp)/str(index)
                self.invoke(output,'--methods='+order)
                with (output/'algorithm44_long.csv').open() as handle:rows=list(csv.DictReader(handle))
                self.assertEqual(1,len({r['inputSha256'] for r in rows}))
                values={}
                for row in rows:
                    raw=json.loads((output/row['recordPath']).read_text())
                    self.assertEqual(50,raw['diagnostics']['decisionCount'])
                    self.assertGreater(raw['diagnostics']['decisionNanos'],0)
                    self.assertGreater(raw['diagnostics']['preprocessingNanos'],0)
                    self.assertAlmostEqual(raw['metrics']['totalRentalCost'],raw['metrics']['firstPeriodCost']+raw['metrics']['extensionCost'])
                    values[row['methodKey']]=raw['metrics']
                results.append(values)
            self.assertEqual(results[0],results[1])


if __name__ == '__main__':
    unittest.main()
