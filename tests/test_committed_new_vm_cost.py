from pathlib import Path
import os
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = r"""
package audit;
import ScheduleAgorithm.*;
import share.StaticfinalTags;
import vmInfo.*;
import workflow.WTask;

public final class CommittedNewVmCostRegression {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static void eq(int expected,int actual,String message){check(expected==actual,message+" expected="+expected+" actual="+actual);}
    static CommittedIncrementalCostEstimator.Estimate estimate(int now,int start,int finish){
        StaticfinalTags.currentTime=now;
        return CommittedIncrementalCostEstimator.estimate(new TaskCandidateView(0,new WTask("task",0,100)),
            VmCandidateView.forNewVmType(0,0,start,finish,0,0,true));
    }
    static void bill(int now,int start,int finish,int origin,int end,int duration,double cost){
        CommittedIncrementalCostEstimator.Estimate value=estimate(now,start,finish);
        check(Math.abs(cost-value.getIncrementalCost())<1e-12,
            "Wrong bill including post-boot wait: expected="+cost+" actual="+value.getIncrementalCost());
        eq(origin,value.getOldCommittedEnd(),"New lease billing origin");
        eq(end,value.getNewCommittedEnd(),"New paid boundary");
        eq(duration,value.getNewVmBilledDuration(),"Lease duration must include idle after boot");
        eq(duration,value.getBilledDuration(),"Billed duration metadata");
    }
    static void overflow(int now,int start,int finish){
        boolean rejected=false;
        try{estimate(now,start,finish);}catch(ArithmeticException expected){rejected=true;}
        check(rejected,"Unsupported time arithmetic must reject overflow instead of wrapping");
    }
    public static void main(String[] args){
        StaticfinalTags.createVmTime=97;StaticfinalTags.VmSlot=3600;
        if(args[0].equals("long_wait"))bill(0,10000,10100,97,10897,10800,2.94);
        else if(args[0].equals("immediate"))bill(2500,2597,2697,2597,6197,3600,.98);
        else if(args[0].equals("before_boot"))bill(1000,1000,1100,1097,4697,3600,.98);
        else if(args[0].equals("boundaries")){
            bill(0,97,3697,97,3697,3600,.98);
            bill(0,97,3698,97,7297,7200,1.96);
            bill(0,3600,3697,97,3697,3600,.98);
            bill(0,3600,3698,97,7297,7200,1.96);
        }else if(args[0].equals("overflow")){
            overflow(Integer.MAX_VALUE-20,Integer.MAX_VALUE-20,Integer.MAX_VALUE);
            overflow(0,Integer.MIN_VALUE,Integer.MAX_VALUE);
            overflow(0,97,Integer.MAX_VALUE);
            overflow(Integer.MAX_VALUE-2000,Integer.MAX_VALUE-1903,Integer.MAX_VALUE-1803);
        }else if(args[0].equals("existing")){
            StaticfinalTags.currentTime=200;SaaSVm vm=VmResource.scaleUpVm(0,0,0);vm.setFinishTime(500);
            CommittedIncrementalCostEstimator.Estimate value=CommittedIncrementalCostEstimator.estimate(
                new TaskCandidateView(0,new WTask("task",0,100)),VmCandidateView.forExistingVm(0,vm,500,500,4000,0,0,true));
            eq(3697,value.getOldCommittedEnd(),"Existing paid boundary unchanged");
            eq(7297,value.getNewCommittedEnd(),"Existing extension unchanged");
            check(Math.abs(.98-value.getIncrementalCost())<1e-12,"Existing extension price unchanged");
        }else throw new IllegalArgumentException(args[0]);
        System.out.println("PASS "+args[0]);
    }
}
"""


class CommittedNewVmCostTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.output = tempfile.TemporaryDirectory(prefix="committed-new-vm-bill-")
        cls.addClassCleanup(cls.output.cleanup)
        harness = Path(cls.output.name) / "CommittedNewVmCostRegression.java"
        harness.write_text(JAVA)
        sources = sorted((ROOT / "src/main/java").rglob("*.java")) + [harness]
        result = subprocess.run(["javac", "-encoding", "UTF-8", "--release", "8", "-cp", str(ROOT / "lib/*"),
                                 "-d", cls.output.name] + list(map(str, sources)),
                                cwd=ROOT, text=True, capture_output=True, timeout=120)
        if result.returncode:
            raise RuntimeError(result.stdout + result.stderr)

    def contract(self, name):
        result = subprocess.run(["java", "-cp", os.pathsep.join([self.output.name, str(ROOT / "lib/*")]),
                                 "audit.CommittedNewVmCostRegression", name],
                                cwd=ROOT, text=True, capture_output=True, timeout=30)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_post_boot_data_wait_is_billed_from_lease_origin(self): self.contract("long_wait")
    def test_immediate_task_uses_one_billing_period(self): self.contract("immediate")
    def test_before_boot_forecast_preserves_duration_after_boot(self): self.contract("before_boot")
    def test_exact_boundary_and_next_second_include_wait(self): self.contract("boundaries")
    def test_time_and_billing_arithmetic_never_wraps(self): self.contract("overflow")
    def test_existing_vm_extension_contract_is_preserved(self): self.contract("existing")


if __name__ == "__main__":
    unittest.main()
