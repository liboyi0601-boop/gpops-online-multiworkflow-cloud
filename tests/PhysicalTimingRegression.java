package main;
import java.util.*;
import ScheduleAgorithm.*;
import share.StaticfinalTags;
import vmInfo.*;
import workflow.*;

public class PhysicalTimingRegression {
    public static void main(String[] args) {
        for(boolean existing:new boolean[]{false,true}) {
            StaticfinalTags.currentTime=200;
            WorkflowSchedulingEnv env=new WorkflowSchedulingEnv(new NoOpSchedulingTraceRecorder());
            SaaSVm parentVm=VmResource.scaleUpVm(10,0,0);
            WTask parent=new WTask("parent",0,10);
            parent.setFinishFlag(true);parent.setAllocateVm(parentVm);parent.setRealFinishTime(200);
            WTask child=new WTask("child",0,10);
            child.setWorkflowArrival(0);child.setRealBaseExecutionTime(10);child.setExecutionTimeWithConfidency(12);
            child.getParentTaskList().add(new ConstraintWTask(parent,100L*StaticfinalTags.bandwidth));
            VmCandidateView option;
            if(existing) {
                SaaSVm target=env.scaleUpVm(0,0);
                option=VmCandidateView.forExistingVm(0,target,10000,10000,10012,0,0,true);
            } else option=VmCandidateView.forNewVmType(0,0,10000,10012,0,0,true);
            env.applyAction(new ResourceSelection(0,option).toSchedulingAction(child));
            if(child.getRealStartTime()!=300 || child.getRealFinishTime()!=310)
                throw new AssertionError("Policy forecast changed physical transfer: existing="+existing+" start="+child.getRealStartTime());
            if(child.getStartTimeWithConfidency()!=10000 || child.getFinishTimeWithConfidency()!=10012)
                throw new AssertionError("Physical execution erased distinct forecast");
        }
        StaticfinalTags.currentTime=100;
        WorkflowSchedulingEnv env=new WorkflowSchedulingEnv(new NoOpSchedulingTraceRecorder());
        SaaSVm booting=env.scaleUpVm(100,0);
        WTask root=new WTask("boot-root",0,10);
        root.setRealBaseExecutionTime(10);root.setExecutionTimeWithConfidency(12);
        VmCandidateView option=VmCandidateView.forExistingVm(0,booting,100,197,209,0,0,true);
        env.applyAction(new ResourceSelection(0,option).toSchedulingAction(root));
        if(root.getRealStartTime()!=197)throw new AssertionError("Existing VM used before boot: "+root.getRealStartTime());
        System.out.println("PASS independent physical and forecast clocks");
    }
}
