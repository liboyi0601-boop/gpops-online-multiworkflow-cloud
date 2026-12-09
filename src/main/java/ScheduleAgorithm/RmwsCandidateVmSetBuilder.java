package ScheduleAgorithm;

import java.util.*;
import share.StaticfinalTags;
import vmInfo.SaaSVm;
import vmInfo.VmResource.VmParameter;
import workflow.*;

/** Candidate-specific RMWS predictions, Eq.23/24, using only completed-parent observations. */
public final class RmwsCandidateVmSetBuilder extends CandidateVmSetBuilder {
    private final double beta;
    public RmwsCandidateVmSetBuilder(double beta){this.beta=beta;}
    public VmCandidateSet build(TaskCandidateView selected,List<SaaSVm> vms,SchedulingState state) {
        List<VmCandidateView> out=new ArrayList<VmCandidateView>();WTask task=selected.getTask();
        for(SaaSVm vm:vms) {
            if(!vm.getWaitingWTask().getTaskId().equals("initial"))continue;
            int available=Math.max(StaticfinalTags.currentTime,Math.max(vm.getReadyTime(),vm.getVmStartWorkTime()));
            if(!vm.getExecutingWTask().getTaskId().equals("initial"))available=Math.max(available,vm.getExecutingWTask().getFinishTimeWithConfidency());
            int data=dataArrival(task,vm,true),start=Math.max(available,data);
            int duration=Math.max(1,(int)(task.getExecutionTimeWithConfidency()*vm.getVmFactor()));
            int finish=Math.addExact(start,duration);
            boolean feasible=finish<=task.getSubDeadLine();
            if(feasible)out.add(VmCandidateView.forExistingVm(out.size(),vm,dataArrival(task,vm,false),start,finish,duration*vm.getVmPrice(),-(start-available),true));
        }
        int start=Math.max(Math.addExact(StaticfinalTags.currentTime,StaticfinalTags.createVmTime),dataArrival(task,null,true));
        for(int type=0;type<7;type++) {
            VmParameter vm=VmParameter.valueOf(type);
            int duration=Math.max(1,(int)(task.getExecutionTimeWithConfidency()*vm.getFactor()));
            int finish=Math.addExact(start,duration);
            out.add(VmCandidateView.forNewVmType(out.size(),type,start,finish,duration*vm.getPrice(),0,finish<=task.getSubDeadLine()));
        }
        return new VmCandidateSet(out);
    }
    private int dataArrival(WTask task,SaaSVm target,boolean predicted) {
        int time=Math.max(task.getWorkFlowArrival(),StaticfinalTags.currentTime);
        for(ConstraintWTask parent:task.getParentTaskList()) {
            WTask done=parent.getWTask();
            if(!done.getFinishFlag())throw new IllegalStateException("RMWS may only schedule ready tasks");
            boolean same=target!=null && done.getAllocateVm()==target;
            int transfer=same?0:predicted
                    ?Math.toIntExact((long)((1+beta)*parent.getDataSize()/StaticfinalTags.bandwidth))
                    :TransferModel.seconds(parent.getDataSize());
            time=Math.max(time,Math.addExact(done.getRealFinishTime(),transfer));
        }
        return time;
    }
}
