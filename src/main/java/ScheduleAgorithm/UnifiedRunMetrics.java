package ScheduleAgorithm;

import java.util.*;
import share.PerformanceValue;
import share.StaticfinalTags;
import vmInfo.SaaSVm;
import workflow.*;

/** All algorithms are evaluated from their completed schedules by the same accounting code. */
public final class UnifiedRunMetrics {
    private UnifiedRunMetrics(){}
    public static Map<String,Object> evaluate(List<Workflow> workflows) {
        Set<WTask> expectedTasks=Collections.newSetFromMap(new IdentityHashMap<WTask,Boolean>());
        for(Workflow flow:workflows)for(WTask task:flow.getTaskList()) {
            if(task==null)throw new IllegalStateException("Incomplete/invalid task schedule");
            if(!expectedTasks.add(task))throw new IllegalStateException("Duplicate workflow task identity");
        }
        Set<SaaSVm> seen=Collections.newSetFromMap(new IdentityHashMap<SaaSVm,Boolean>());
        List<SaaSVm> orderedVms=new ArrayList<SaaSVm>();
        Map<SaaSVm,Set<WTask>> assignments=new IdentityHashMap<SaaSVm,Set<WTask>>();
        long busy=0,active=0,positive=0,windows=0,billedPeriods=0;
        int tasks=0,misses=0;double signed=0,taskDeviation=0,workflowDeviation=0,cost=0,firstCost=0,extensionCost=0,prices=0;
        for(Workflow flow:workflows) {
            long window=(long)flow.getDeadline()-flow.getArrivalTime();
            if(window<=0)throw new IllegalStateException("Nonpositive workflow deadline window");
            int finish=flow.getArrivalTime(),planned=flow.getArrivalTime();
            for(WTask task:flow.getTaskList()) {
                tasks++;
                if(!task.getAllocatedFlag() || !task.getFinishFlag() || task.getAllocateVm()==null || task.getRealExecutionTime()<=0)
                    throw new IllegalStateException("Incomplete/invalid task schedule");
                if(task.getRealFinishTime()!=(long)task.getRealStartTime()+task.getRealExecutionTime() || task.getRealStartTime()<flow.getArrivalTime())
                    throw new IllegalStateException("Invalid task timing");
                for(ConstraintWTask edge:task.getParentTaskList()) {
                    WTask parent=edge.getWTask();
                    if(parent==null || !expectedTasks.contains(parent) || !parent.getAllocatedFlag()
                            || !parent.getFinishFlag() || parent.getAllocateVm()==null)
                        throw new IllegalStateException("Missing/unfinished predecessor");
                    int transfer=parent.getAllocateVm()==task.getAllocateVm()?0:TransferModel.seconds(edge.getDataSize());
                    if(task.getRealStartTime()<(long)parent.getRealFinishTime()+transfer)throw new IllegalStateException("Precedence/transfer violation");
                }
                if(seen.add(task.getAllocateVm()))orderedVms.add(task.getAllocateVm());
                busy+=task.getRealExecutionTime();
                Set<WTask> assigned=assignments.get(task.getAllocateVm());
                if(assigned==null) {
                    assigned=Collections.newSetFromMap(new IdentityHashMap<WTask,Boolean>());
                    assignments.put(task.getAllocateVm(),assigned);
                }
                assigned.add(task);
                finish=Math.max(finish,task.getRealFinishTime());planned=Math.max(planned,task.getFinishTimeWithConfidency());
                taskDeviation+=Math.abs((long)task.getRealStartTime()-task.getStartTimeWithConfidency())/(double)task.getRealExecutionTime();
            }
            if(finish>flow.getDeadline())misses++;
            positive+=Math.max(0L,(long)finish-flow.getDeadline());windows+=window;
            signed+=((long)finish-flow.getDeadline())/(double)window;
            workflowDeviation+=Math.abs((long)planned-finish)/(double)Math.max(1L,(long)finish-flow.getArrivalTime());
        }
        if(StaticfinalTags.VmSlot<=0)throw new IllegalStateException("Nonpositive VM billing period");
        // Sum money in first-task input order; IdentityHashMap iteration depends on JVM allocation history.
        for(SaaSVm vm:orderedVms) {
            long duration=(long)vm.getEndWorkTime()-vm.getVmStartWorkTime();
            if(duration<=0)throw new IllegalStateException("VM has not been correctly released");
            active+=duration;long periods=(duration+StaticfinalTags.VmSlot-1)/StaticfinalTags.VmSlot;
            double bill=periods*vm.getVmPrice();
            if(!Double.isFinite(vm.getVmPrice()) || vm.getVmPrice()<=0 || !Double.isFinite(vm.getTotalCost())
                    || !Double.isFinite(bill) || Math.abs(bill-vm.getTotalCost())>1e-7*Math.max(1.0,bill))
                throw new IllegalStateException("VM bill mismatch");
            cost+=bill;firstCost+=vm.getVmPrice();extensionCost+=(periods-1)*vm.getVmPrice();billedPeriods+=periods;prices+=vm.getVmPrice();
            Set<WTask> history=Collections.newSetFromMap(new IdentityHashMap<WTask,Boolean>());
            for(WTask task:vm.getWTaskList()) {
                if(!expectedTasks.contains(task) || task.getAllocateVm()!=vm || !history.add(task))
                    throw new IllegalStateException("Invalid VM task history");
            }
            if(history.size()!=assignments.get(vm).size() || !history.containsAll(assignments.get(vm)))
                throw new IllegalStateException("Incomplete VM task history");
            List<WTask> sequence=new ArrayList<WTask>(vm.getWTaskList());
            Collections.sort(sequence,new Comparator<WTask>(){public int compare(WTask a,WTask b){return Integer.compare(a.getRealStartTime(),b.getRealStartTime());}});
            int end=vm.getVmStartWorkTime();
            long vmBusy=0;
            for(WTask task:sequence) {
                if(task.getRealStartTime()<end)throw new IllegalStateException("Overlapping VM tasks/startup violation");
                end=task.getRealFinishTime();vmBusy+=task.getRealExecutionTime();
            }
            if(end>vm.getEndWorkTime())throw new IllegalStateException("VM released before its last task completed");
            if(vmBusy>duration)throw new IllegalStateException("VM busy time exceeds active lifetime");
        }
        if(busy>active)throw new IllegalStateException("Total busy time exceeds active lifetime");
        Map<String,Object> out=new LinkedHashMap<String,Object>();
        out.put("workflowCount",workflows.size());out.put("totalTaskCount",tasks);out.put("finishedTaskCount",tasks);out.put("usedVmCount",seen.size());
        out.put("totalRentalCost",cost);out.put("resourceUtilization",active==0?0:busy/(double)active);
        out.put("positiveTimeViolationRatio",windows==0?0:positive/(double)windows);out.put("countViolationRatio",workflows.isEmpty()?0:misses/(double)workflows.size());
        out.put("successRatePercent",workflows.isEmpty()?100:100.0*(workflows.size()-misses)/workflows.size());
        out.put("timeViolationSignedRatio",workflows.isEmpty()?0:signed/workflows.size());out.put("deadlineDeviationSignedRatio",workflows.isEmpty()?0:workflowDeviation/workflows.size());
        out.put("taskDeviation",tasks==0?0:taskDeviation/tasks);out.put("totalBusySeconds",busy);out.put("totalActiveSeconds",active);
        out.put("billedPeriods",billedPeriods);out.put("firstPeriodCost",firstCost);out.put("extensionCost",extensionCost);out.put("meanVmPrice",seen.isEmpty()?0:prices/seen.size());
        return out;
    }
    public static Map<String,Object> publish(List<Workflow> workflows) {
        Map<String,Object> m=evaluate(workflows);
        PerformanceValue.TotalCost=((Number)m.get("totalRentalCost")).doubleValue();
        PerformanceValue.ResourceUtilization=((Number)m.get("resourceUtilization")).doubleValue();
        PerformanceValue.ViolationCount=((Number)m.get("countViolationRatio")).doubleValue();
        PerformanceValue.ViolationTime=((Number)m.get("timeViolationSignedRatio")).doubleValue();
        PerformanceValue.workflowDeviation=((Number)m.get("deadlineDeviationSignedRatio")).doubleValue();
        PerformanceValue.taskDeviation=((Number)m.get("taskDeviation")).doubleValue();
        PerformanceValue.totalVmCount=((Number)m.get("usedVmCount")).intValue();
        PerformanceValue.ScheduleTime=Math.round(RunDiagnostics.scheduleNanos()/1e6);
        return m;
    }
}
