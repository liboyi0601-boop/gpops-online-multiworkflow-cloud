package ScheduleAgorithm;

import share.StaticfinalTags;
import workflow.WTask;

/** RMWS Algorithm 2: LFT order and minimum feasible incremental billed cost. */
public final class RmwsSchedulingPolicy implements HierarchicalSchedulingPolicy, LightweightSchedulingPolicy {
    private final long seed;
    private final double beta;
    public RmwsSchedulingPolicy(long seed,double beta) {this.seed=seed;this.beta=beta;}
    public NosfPreprocessor preprocessor(){return new RmwsPreprocessor(seed);}
    public CandidateVmSetBuilder candidateBuilder(){return new RmwsCandidateVmSetBuilder(beta);}
    public boolean requiresSchedulingState(){return false;}
    public TaskSelection selectTask(TaskCandidateSet tasks,SchedulingState state) {
        TaskCandidateView best=null;
        for(TaskCandidateView item:tasks.getCandidates()) {
            WTask task=item.getTask();
            if(task.getAllocatedFlag() || task.getFinishFlag())continue;
            if(best==null || task.getLeastFinishTime()<best.getTask().getLeastFinishTime())best=item;
        }
        if(best==null)throw new IllegalStateException("No RMWS ready task");
        return new TaskSelection(best.getCandidateIndex(),best);
    }
    public ResourceSelection selectResource(TaskCandidateView task,VmCandidateSet resources,SchedulingState state) {
        VmCandidateView best=null;double cost=Double.POSITIVE_INFINITY;
        for(VmCandidateView vm:resources.getCandidates()) {
            if(vm.getCandidateKind()!=VmCandidateKind.EXISTING_VM || !vm.getFeasibleUnderSubDeadline())continue;
            double incremental=CommittedIncrementalCostEstimator.estimate(task,vm).getIncrementalCost();
            // Published Algorithm 2 uses <=: an exact tie retains the last scanned VM.
            if(incremental<=cost){best=vm;cost=incremental;}
        }
        if(best!=null)return new ResourceSelection(best.getCandidateIndex(),best);
        VmCandidateView fastest=null;
        // The paper's performance levels ascend; this simulator numbers fastest as Type 1.
        for(int type=6;type>=0;type--)for(VmCandidateView vm:resources.getCandidates()) {
            if(vm.getCandidateKind()!=VmCandidateKind.LEASE_NEW_VM_TYPE || vm.getNewVmType()!=type)continue;
            if(type==0)fastest=vm;
            if(!vm.getFeasibleUnderSubDeadline())continue;
            double incremental=CommittedIncrementalCostEstimator.estimate(task,vm).getIncrementalCost();
            if(incremental<=cost){best=vm;cost=incremental;}
        }
        if(best==null)best=fastest;
        if(best==null)throw new IllegalStateException("Missing fastest RMWS fallback");
        return new ResourceSelection(best.getCandidateIndex(),best);
    }
}
