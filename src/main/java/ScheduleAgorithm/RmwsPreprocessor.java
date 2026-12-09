package ScheduleAgorithm;

import java.util.*;
import workflow.*;

/** RMWS Algorithms 1/3 and Eqs. 1/2/9-12; theta=1.5 from its experimental setup. */
public final class RmwsPreprocessor extends NosfPreprocessor {
    private final long runSeed;
    // A workflow keeps one coherent PUR realization; feedback does not resample
    // the denominator or apply NOSF's moving-subspan rule.
    private final Map<WTask,WorkflowRanks> workflowRanks=new IdentityHashMap<WTask,WorkflowRanks>();
    public RmwsPreprocessor(long seed){runSeed=seed;}
    public void preprocessWorkflow(Workflow flow) {
        List<WTask> order=topological(flow.getTaskList());
        Random random=new Random(runSeed*1000003L+7919L*(flow.getWorkflowId()+1L));
        Map<WTask,Double> ranks=new IdentityHashMap<WTask,Double>();
        for(int i=order.size()-1;i>=0;i--) {
            WTask task=order.get(i);double tail=0;
            updateLatestTimes(task,flow.getDeadline());
            for(ConstraintWTask edge:task.getSuccessorTaskList()) {
                int transfer=TransferModel.seconds(edge.getDataSize());
                double ccr=transfer==0?Double.POSITIVE_INFINITY:task.getBaseExecutionTime()/(double)transfer;
                // Eq.10: eta=0 when theta^(-ccr)>p, otherwise 1.
                boolean include=random.nextDouble()>=Math.pow(1.5,-ccr);
                tail=Math.max(tail,ranks.get(edge.getWTask())+(include?transfer:0));
            }
            ranks.put(task,task.getBaseExecutionTime()+tail);
        }
        double entryRank=0;
        for(WTask task:order)if(task.getParentTaskList().isEmpty())entryRank=Math.max(entryRank,ranks.get(task));
        if(entryRank<=0)throw new IllegalArgumentException("RMWS requires a positive DAG duration");
        WorkflowRanks context=new WorkflowRanks(flow,ranks,entryRank);
        for(WTask task:order) {
            workflowRanks.put(task,context);
            task.setWorkflowArrival(flow.getArrivalTime());
            task.setWorkFlowDeadline(flow.getDeadline());
            int earliest=flow.getArrivalTime();
            for(ConstraintWTask parent:task.getParentTaskList())
                earliest=Math.max(earliest,parent.getWTask().getEarliestFinishTime()+TransferModel.seconds(parent.getDataSize()));
            task.setEarliestStartTime(earliest);
            task.setEarliestFinishTime(earliest+task.getExecutionTimeWithConfidency());
            updateSubdeadline(task,context);
        }
    }
    public void updateSuccessorReadyTasks(List<WTask> finished) {
        Set<WTask> touched=Collections.newSetFromMap(new IdentityHashMap<WTask,Boolean>());
        for(WTask done:finished)for(ConstraintWTask e:done.getSuccessorTaskList()) {
            WTask task=e.getWTask();
            if(task.getAllocatedFlag() || !touched.add(task))continue;
            boolean ready=true;int arrival=task.getWorkFlowArrival();
            for(ConstraintWTask parent:task.getParentTaskList()) {
                if(!parent.getWTask().getFinishFlag()){ready=false;break;}
                arrival=Math.max(arrival,parent.getWTask().getRealFinishTime()+TransferModel.seconds(parent.getDataSize()));
            }
            if(ready) {
                WorkflowRanks context=workflowRanks.get(task);
                if(context==null)throw new IllegalStateException("RMWS feedback requires workflow initialization");
                // Algorithm 3, line 7: re-evaluate Eqs.1/2/12 for each newly
                // ready successor, using the workflow's original PUR sample.
                updateLatestTimes(task,context.flow.getDeadline());
                task.setEarliestStartTime(arrival);
                task.setEarliestFinishTime(arrival+task.getExecutionTimeWithConfidency());
                updateSubdeadline(task,context);
            }
        }
    }
    private static void updateLatestTimes(WTask task,int deadline) {
        int latest=deadline;
        for(ConstraintWTask edge:task.getSuccessorTaskList())
            latest=Math.min(latest,edge.getWTask().getLeastStartTime()-TransferModel.seconds(edge.getDataSize()));
        task.setLeastFinishTime(latest);
        task.setLeastStartTime(latest-task.getBaseExecutionTime());
    }
    private static void updateSubdeadline(WTask task,WorkflowRanks context) {
        // Eq.12 is evaluated in workflow-local time and translated back to the
        // simulator's absolute clock. Integer-second deadlines round to nearest.
        Workflow flow=context.flow;
        long window=(long)flow.getDeadline()-flow.getArrivalTime();
        double progress=(context.entryRank-context.ranks.get(task)+task.getBaseExecutionTime())/context.entryRank;
        int sub=Math.toIntExact((long)flow.getArrivalTime()+Math.round(progress*window));
        task.setSubDeadLine(sub);
        task.setSubSpan(sub-task.getEarliestStartTime());
    }
    private static final class WorkflowRanks {
        final Workflow flow;
        final Map<WTask,Double> ranks;
        final double entryRank;
        WorkflowRanks(Workflow flow,Map<WTask,Double> ranks,double entryRank) {
            this.flow=flow;this.ranks=ranks;this.entryRank=entryRank;
        }
    }
    private static List<WTask> topological(List<WTask> tasks) {
        Map<WTask,Integer> degree=new IdentityHashMap<WTask,Integer>();
        ArrayDeque<WTask> queue=new ArrayDeque<WTask>();List<WTask> out=new ArrayList<WTask>();
        for(WTask task:tasks){int n=task.getParentTaskList().size();degree.put(task,n);if(n==0)queue.add(task);}
        while(!queue.isEmpty()) {
            WTask task=queue.remove();out.add(task);
            for(ConstraintWTask edge:task.getSuccessorTaskList()) {
                WTask next=edge.getWTask();int n=degree.get(next)-1;degree.put(next,n);if(n==0)queue.add(next);
            }
        }
        if(out.size()!=tasks.size())throw new IllegalArgumentException("Cyclic or incomplete DAG");
        return out;
    }
}
