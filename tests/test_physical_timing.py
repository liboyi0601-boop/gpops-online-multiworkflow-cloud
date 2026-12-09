from pathlib import Path
import os
import subprocess
import unittest

ROOT=Path(__file__).resolve().parents[1]

class PhysicalTimingTests(unittest.TestCase):
    def test_candidate_forecast_does_not_change_physical_transfers(self):
        cp=os.pathsep.join(['build/test-classes','build/classes','lib/*'])
        build=subprocess.run(['javac','-encoding','UTF-8','-cp',cp,'-d','build/test-classes','tests/PhysicalTimingRegression.java'],cwd=ROOT,capture_output=True,text=True)
        self.assertEqual(0,build.returncode,build.stdout+build.stderr)
        run=subprocess.run(['java','-cp',cp,'main.PhysicalTimingRegression'],cwd=ROOT,capture_output=True,text=True,timeout=30)
        self.assertEqual(0,run.returncode,run.stdout+run.stderr)
