from pathlib import Path
import json
import subprocess
import sys
import tempfile
import unittest
import importlib.util
import shutil

ROOT=Path(__file__).resolve().parents[1]

class RegistryPlanTests(unittest.TestCase):
    def test_exact_grid_and_shared_default_references(self):
        with tempfile.TemporaryDirectory() as temporary:
            run=subprocess.run([sys.executable,'scripts/run_unified.py','plan','--output',temporary],cwd=ROOT,capture_output=True,text=True,timeout=30)
            self.assertEqual(0,run.returncode,run.stdout+run.stderr)
            plan=json.loads((Path(temporary)/'plan.json').read_text())
            self.assertEqual(2241,len(plan['observations']))
            self.assertEqual(2001,len(plan['runs']))
            by_group={}
            for observation in plan['observations']:
                by_group[observation['group']]=by_group.get(observation['group'],0)+1
            self.assertEqual({'main':300,'environment':1500,'components':60,'flows':40,'weights':280,'cost_gate':40,'overhead':18,'mechanism':3},by_group)
            main={(x['scale'],x['seed'],x['method']):x['runId'] for x in plan['observations'] if x['group']=='main'}
            defaults=[x for x in plan['observations'] if x['group']=='environment' and x['value']=={'alpha':.2,'beta':.2,'gamma':4,'lambda':.2}[x['axis']]]
            self.assertEqual(200,len(defaults))
            for row in defaults:
                self.assertEqual(main[(row['scale'],row['seed'],row['method'])],row['runId'])
            self.assertEqual(534,sum(x['count'] for x in plan['comparisonFamilies']))

    def test_plan_is_draft_and_cannot_validate_as_formal_output(self):
        with tempfile.TemporaryDirectory() as temporary:
            plan=subprocess.run([sys.executable,'scripts/run_unified.py','plan','--output',temporary],cwd=ROOT,capture_output=True,text=True,timeout=30)
            self.assertEqual(0,plan.returncode,plan.stdout+plan.stderr)
            validate=subprocess.run([sys.executable,'scripts/run_unified.py','validate','--output',temporary],cwd=ROOT,capture_output=True,text=True,timeout=30)
            self.assertNotEqual(0,validate.returncode,'An unfrozen plan cannot be complete experiment evidence')

if __name__=='__main__':unittest.main()


class FrozenArtifactTests(unittest.TestCase):
    def fixture(self,temporary):
        spec=importlib.util.spec_from_file_location('registry_isolated',ROOT/'scripts/run_unified.py')
        registry=importlib.util.module_from_spec(spec);spec.loader.exec_module(registry)
        home=Path(temporary);project=home/'project';project.mkdir()
        registry.ROOT=project;registry.HANDOFF=home;registry.PROTOCOL=home/'EXPERIMENT_PROTOCOL.json'
        registry.PROTOCOL.write_text('{}')
        for directory in ['src','lib','data/templates/xml','scripts','tests','plotting']:(project/directory).mkdir(parents=True,exist_ok=True)
        (project/'src/Test.java').write_text('class Test {}\n')
        shutil.copy2(ROOT/'scripts/run_unified.py',project/'scripts/run_unified.py')
        (project/'scripts/analyze_unified.py').write_text('statistical_implementation = 1\n')
        (project/'tests/test_contract.py').write_text('contract = 1\n')
        shutil.copy2(ROOT/'plotting/make_gpops_paper_figures.py',project/'plotting/make_gpops_paper_figures.py')
        output=home/'output';output.mkdir()
        registry.write_json(output/'comparison_definitions.json',{})
        frozen_protocol={'protocol':{'alpha':.2},'sourceSha256':registry.source_hash()}
        registry.write_json(output/'frozen_protocol.json',frozen_protocol)
        protocol_hash=registry.identity(frozen_protocol)
        (output/'source_snapshot.zip').write_bytes(b'isolated source snapshot')
        registry.write_json(output/'plan.json',{'status':'frozen','sourceSha256':registry.source_hash(),'experimentProtocolSha256':protocol_hash})
        registry.write_json(output/'freeze.json',{'planSha256':registry.sha(output/'plan.json'),
            'sourceSha256':registry.source_hash(),'experimentProtocolSha256':protocol_hash,
            'immutableFiles':registry.immutable_files(),'comparisonDefinitionsSha256':registry.sha(output/'comparison_definitions.json'),
            'sourceSnapshotSha256':registry.sha(output/'source_snapshot.zip'),'classFiles':{}})
        registry.read_frozen(output)
        return registry,output,project

    def test_changed_plotting_implementation_invalidates_freeze(self):
        with tempfile.TemporaryDirectory() as temporary:
            registry, output, project = self.fixture(temporary)
            (project/'plotting/make_gpops_paper_figures.py').write_text('changed_plotter = True\n')
            with self.assertRaisesRegex(ValueError, 'changed'):
                registry.read_frozen(output)

    def test_changed_statistical_implementation_invalidates_freeze(self):
        with tempfile.TemporaryDirectory() as temporary:
            registry,output,project=self.fixture(temporary)
            (project/'scripts/analyze_unified.py').write_text('statistical_implementation = 2\n')
            with self.assertRaisesRegex(ValueError,'changed'):
                registry.read_frozen(output)

    def test_modified_frozen_contract_is_rejected(self):
        with tempfile.TemporaryDirectory() as temporary:
            registry,output,project=self.fixture(temporary)
            registry.write_json(output/'frozen_protocol.json',{'protocol':{'alpha':.9}})
            with self.assertRaisesRegex(ValueError,'protocol'):
                registry.read_frozen(output)

    def test_missing_or_modified_source_archive_is_rejected(self):
        with tempfile.TemporaryDirectory() as temporary:
            registry,output,project=self.fixture(temporary)
            (output/'source_snapshot.zip').unlink()
            with self.assertRaisesRegex(ValueError,'snapshot'):registry.read_frozen(output)
            (output/'source_snapshot.zip').write_bytes(b'wrong source snapshot')
            with self.assertRaisesRegex(ValueError,'snapshot'):registry.read_frozen(output)
