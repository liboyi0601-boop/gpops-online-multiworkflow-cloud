package audit;

import java.util.*;
import ScheduleAgorithm.*;
import share.StaticfinalTags;
import vmInfo.*;
import workflow.*;

/** Small, hand-calculated contracts for the local published-rule reimplementation. */
public final class RmwsPublishedRegression {
    private static void check(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }
    private static void eq(int expected,int actual,String message) {
        check(expected==actual,message+" expected="+expected+" actual="+actual);
    }
    private static WTask task(String id,int base,int prediction) {
        WTask task=new WTask(id,0,base);
        task.setExecutionTimeWithConfidency(prediction);
        task.setRealBaseExecutionTime(base);
        return task;
    }
    private static void edge(WTask from,WTask to,int seconds) {
        long bytes=(long)seconds*StaticfinalTags.bandwidth;
        from.getSuccessorTaskList().add(new ConstraintWTask(to,bytes));
        to.getParentTaskList().add(new ConstraintWTask(from,bytes));
    }
    private static Workflow flow(int arrival,int deadline,WTask... tasks) {
        Workflow flow=new Workflow(0,"hand-calculated",arrival,20,deadline);
        flow.setTaskList(Arrays.asList(tasks));
        return flow;
    }
    private static VmCandidateView existing(VmCandidateSet set,SaaSVm target) {
        for(VmCandidateView candidate:set.getCandidates())
            if(candidate.getTargetVm()==target)return candidate;
        throw new AssertionError("Expected active VM candidate");
    }
    private static VmCandidateView newType(VmCandidateSet set,int type) {
        for(VmCandidateView candidate:set.getCandidates())
            if(candidate.getCandidateKind()==VmCandidateKind.LEASE_NEW_VM_TYPE
                    && candidate.getNewVmType()==type)return candidate;
        throw new AssertionError("Expected new VM type "+type);
    }
    private static VmCandidateView candidate(int index,SaaSVm vm,int start,int finish) {
        return VmCandidateView.forExistingVm(index,vm,start,start,finish,0,0,true);
    }
    private static ResourceSelection choose(WTask task,VmCandidateView... resources) {
        return new RmwsSchedulingPolicy(1,.2).selectResource(new TaskCandidateView(0,task),
                new VmCandidateSet(Arrays.asList(resources)),null);
    }
    public static void main(String[] args) {
        StaticfinalTags.currentTime=0;
        StaticfinalTags.createVmTime=97;
        StaticfinalTags.VmSlot=3600;
        StaticfinalTags.bandwidth=13107200;
        String test=args[0];
        if("pur".equals(test)) {
            // Java Random's first draws for seeds 7919 and 1007922 are .1456398
            // and .7138748. For ccr=1, theta^-ccr=2/3: eta=0, then eta=1.
            WTask a=task("a",10,12),b=task("b",10,12);edge(a,b,10);
            RmwsPreprocessor excluded=new RmwsPreprocessor(0);
            excluded.preprocessWorkflow(flow(100,400,a,b));
            eq(250,a.getSubDeadLine(),"Eta=0 yields PUR 20 and half of the local 300s window");
            eq(400,b.getSubDeadLine(),"Exit reaches deadline");
            WTask c=task("c",10,999),d=task("d",10,999);edge(c,d,10);
            RmwsPreprocessor included=new RmwsPreprocessor(1);
            included.preprocessWorkflow(flow(100,400,c,d));
            eq(200,c.getSubDeadLine(),"Eta=1 yields PUR 30, independent of confidence execution time");
            eq(380,c.getLeastFinishTime(),"Eq1 uses base transfer and successor base LST");
            eq(370,c.getLeastStartTime(),"Eq2 uses base execution");
            WTask e=task("e",10,12),f=task("f",10,12);edge(e,f,10);
            included.preprocessWorkflow(flow(1100,1400,e,f));
            eq(1200,e.getSubDeadLine(),"Eq12 is translation invariant in absolute simulator time");
        } else if("workflow_metadata".equals(test)) {
            WTask a=task("a",10,12);
            new RmwsPreprocessor(1).preprocessWorkflow(flow(100,400,a));
            eq(100,a.getWorkFlowArrival(),"Preprocessing must bind task to workflow arrival");
            eq(400,a.getWorkFlowDeadline(),"Preprocessing must bind task to workflow deadline");
        } else if("feedback".equals(test)) {
            WTask a=task("a",10,12),b=task("b",10,12),c=task("c",10,12);
            edge(a,b,10);edge(b,c,10);
            RmwsPreprocessor processor=new RmwsPreprocessor(1);
            processor.preprocessWorkflow(flow(100,400,a,b,c));
            // Stale derived values distinguish Alg3's required re-evaluation from a no-op.
            b.setLeastFinishTime(-1);b.setLeastStartTime(-1);b.setSubDeadLine(-1);
            a.setRealFinishTime(450);a.setFinishFlag(true);
            processor.updateSuccessorReadyTasks(Arrays.asList(a,a));
            eq(380,b.getLeastFinishTime(),"Alg3 must recompute ready successor LFT");
            eq(370,b.getLeastStartTime(),"Alg3 must recompute ready successor LST");
            // In reverse order eta(b,c)=1, eta(a,b)=0: PUR(a,b,c)=(40,30,10).
            eq(250,b.getSubDeadLine(),"Feedback must evaluate Eq12 with the fixed PUR realization");
            eq(460,b.getEarliestStartTime(),"Observed completion updates the ready successor");
            eq(472,b.getEarliestFinishTime(),"Observed EST and confidence execution form EFT");
        } else if("join_feedback".equals(test)) {
            WTask a=task("a",10,12),b=task("b",10,12),c=task("c",10,12);
            edge(a,c,10);edge(b,c,20);
            RmwsPreprocessor processor=new RmwsPreprocessor(1);
            processor.preprocessWorkflow(flow(100,500,a,b,c));
            int before=c.getEarliestStartTime();
            a.setRealFinishTime(160);a.setFinishFlag(true);
            processor.updateSuccessorReadyTasks(Arrays.asList(a));
            eq(before,c.getEarliestStartTime(),"A join is not ready until all parents complete");
            b.setRealFinishTime(180);b.setFinishFlag(true);
            processor.updateSuccessorReadyTasks(Arrays.asList(a,b));
            eq(200,c.getEarliestStartTime(),"Ready join uses max actual finish plus transfer");
            eq(500,c.getSubDeadLine(),"A late predecessor must not apply NOSF's subspan-shift rule");
        } else if("candidate_prediction".equals(test)) {
            StaticfinalTags.currentTime=110;
            WTask parent=task("parent",10,12),child=task("child",10,12);edge(parent,child,20);
            parent.setFinishFlag(true);parent.setRealFinishTime(100);child.setSubDeadLine(1000);
            SaaSVm parentVm=VmResource.scaleUpVm(0,0,0),other=VmResource.scaleUpVm(1,0,0);
            parent.setAllocateVm(parentVm);
            VmCandidateSet set=new RmwsCandidateVmSetBuilder(.2).build(new TaskCandidateView(0,child),
                    Arrays.asList(parentVm,other),null);
            VmCandidateView same=existing(set,parentVm),remote=existing(set,other);
            eq(110,same.getEstimatedReadyStartTime(),"Same-VM transfer is zero");
            eq(124,remote.getEstimatedReadyStartTime(),"Eq24 predicts 100+1.2*20");
            eq(136,remote.getEstimatedFinishTimeIfAssigned(),"Eq4 adds predicted duration");
            eq(120,remote.getRealDataArrival(),"Safety factor must not alter shared physical transfer");
            eq(207,newType(set,0).getEstimatedReadyStartTime(),"New VM must include current time plus 97s boot");
            eq(219,newType(set,0).getEstimatedFinishTimeIfAssigned(),"New fastest VM prediction");
            eq(231,newType(set,6).getEstimatedFinishTimeIfAssigned(),"New slowest VM uses factor 2");
        } else if("booting_vm".equals(test)) {
            StaticfinalTags.currentTime=150;
            WTask child=task("child",10,12);child.setSubDeadLine(1000);
            SaaSVm booting=VmResource.scaleUpVm(0,100,0);
            VmCandidateSet set=new RmwsCandidateVmSetBuilder(.2).build(new TaskCandidateView(0,child),
                    Arrays.asList(booting),null);
            eq(197,existing(set,booting).getEstimatedReadyStartTime(),"An active but booting VM is unavailable until ready");
        } else if("observable_availability".equals(test)) {
            StaticfinalTags.currentTime=150;
            WTask child=task("child",10,12);child.setSubDeadLine(1000);
            SaaSVm vm=VmResource.scaleUpVm(0,0,0);
            WTask running=task("running",100,120);running.setFinishTimeWithConfidency(200);
            running.setRealFinishTime(9000);vm.setExecutingWTask(running);vm.setReadyTime(200);
            VmCandidateSet set=new RmwsCandidateVmSetBuilder(.2).build(new TaskCandidateView(0,child),
                    Arrays.asList(vm),null);
            eq(200,existing(set,vm).getEstimatedReadyStartTime(),"Unfinished execution uses forecast, not unseen actual finish");
            vm.setWaitingWTask(task("already-waiting",10,12));
            set=new RmwsCandidateVmSetBuilder(.2).build(new TaskCandidateView(0,child),Arrays.asList(vm),null);
            eq(7,set.size(),"Algorithm2 excludes active VMs with a waiting task");
        } else if("cost_order".equals(test)) {
            StaticfinalTags.currentTime=100;
            WTask child=task("child",10,12);child.setSubDeadLine(10000);
            SaaSVm first=VmResource.scaleUpVm(0,0,0),last=VmResource.scaleUpVm(1,0,0);
            ResourceSelection selected=choose(child,candidate(0,first,100,112),candidate(1,last,100,200));
            check(selected.getSelectedCandidate().getTargetVm()==last,"Equal zero incremental cost retains last active VM, even with later finish");
            VmCandidateView type0=VmCandidateView.forNewVmType(0,0,100,101,0,0,true);
            VmCandidateView type1=VmCandidateView.forNewVmType(1,1,100,3701,0,0,true);
            eq(0,choose(child,type0,type1).getSelectedCandidate().getNewVmType(),"Equal .98 bills choose last in ascending performance order");
            VmCandidateView impossible0=VmCandidateView.forNewVmType(0,0,100,101,0,0,false);
            VmCandidateView impossible6=VmCandidateView.forNewVmType(1,6,100,102,0,0,false);
            eq(0,choose(child,impossible0,impossible6).getSelectedCandidate().getNewVmType(),"No feasible VM falls back to fastest type");
            StaticfinalTags.currentTime=3600;first.setFinishTime(3697);
            check(choose(child,candidate(0,first,3697,7298),
                    VmCandidateView.forNewVmType(1,6,3697,3709,0,0,true)).getSelectedCandidate().getTargetVm()==first,
                    "Algorithm2 exhausts feasible active VMs before considering cheaper new VMs");
        } else if("task_order".equals(test)) {
            WTask a=task("a",10,12),b=task("b",10,12),c=task("c",10,12);
            a.setLeastFinishTime(20);b.setLeastFinishTime(10);c.setLeastFinishTime(10);
            TaskCandidateSet set=new TaskCandidateSet(Arrays.asList(new TaskCandidateView(9,a),
                    new TaskCandidateView(7,b),new TaskCandidateView(2,c)));
            check(new RmwsSchedulingPolicy(1,.2).selectTask(set,null).getSelectedCandidate().getTask()==b,
                    "LFT order is ascending and stable for ties");
        } else throw new IllegalArgumentException(test);
        System.out.println("PASS "+test);
    }
}
