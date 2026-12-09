from pathlib import Path
import os
import re
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[1]


class ProtocolTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        classpath=os.pathsep.join(['build/classes','lib/*'])
        p=subprocess.run(['javac','-encoding','UTF-8','-cp',classpath,'-d','build/test-classes','tests/ProtocolRegression.java'],cwd=ROOT,text=True,encoding='utf-8',errors='replace',capture_output=True)
        if p.returncode:
            raise RuntimeError(p.stdout+p.stderr)

    def run_contract(self,name):
        classpath=os.pathsep.join(['build/test-classes','build/classes','lib/*'])
        p=subprocess.run(['java','-cp',classpath,'main.ProtocolRegression',name],cwd=ROOT,text=True,encoding='utf-8',errors='replace',capture_output=True,timeout=60)
        self.assertEqual(0,p.returncode,p.stdout+p.stderr)

    def test_four_lowercase_algorithm_identities(self): self.run_contract('aliases')
    def test_transfer_perturbation_does_not_wrap_positive_bytes(self): self.run_contract('transfer_overflow')
    def test_changed_beta_never_reuses_old_workload_and_edges_are_symmetric(self): self.run_contract('workload_identity')
    def test_rmws_uses_published_lft_order(self): self.run_contract('rmws_order')
    def test_gpops_keeps_uncapped_feature_magnitudes(self): self.run_contract('gpops_pressure')
    def test_resource_flow_variants_keep_identical_task_selection(self): self.run_contract('flows')
    def test_opportunity_index_preserves_uncapped_demand(self): self.run_contract('opportunity')
    def test_common_nanosecond_scope_quantiles_and_state_counts(self): self.run_contract('profiling')
    def test_common_billing_and_workflow_metric_denominators(self): self.run_contract('metrics')

    def test_sensitivity_dry_run_accepts_five_identities_without_running_cases(self):
        classpath=os.pathsep.join(['build/classes','lib/*'])
        with tempfile.TemporaryDirectory(prefix='gpops-dry-run-') as temporary:
            output=Path(temporary)/'not-created'
            p=subprocess.run(['java','-cp',classpath,'main.SensitivityAnalysisRunner','--dry-run',
                '--methods=nosf,rmws,gpops,smwdsa,rmws-published','--output-dir='+str(output)],
                cwd=ROOT,text=True,encoding='utf-8',errors='replace',capture_output=True,timeout=60)
            self.assertEqual(0,p.returncode,p.stdout+p.stderr)
            self.assertEqual([450,450,350,250],[int(x) for x in re.findall(r'runs=(\d+)',p.stdout)])
            self.assertFalse(output.exists(),'A dry run must not create experiment outputs')


if __name__=='__main__': unittest.main()
