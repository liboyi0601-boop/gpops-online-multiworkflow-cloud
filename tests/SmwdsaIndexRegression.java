package ScheduleAgorithm;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import share.StaticfinalTags;
import vmInfo.*;
import workflow.*;

/** Differential oracle plus operation-count benchmark; no wall-clock speed threshold. */
public final class SmwdsaIndexRegression {
    private static void check(boolean ok,String message) {if(!ok)throw new AssertionError(message);}
    private static final class CountingVms extends ArrayList<SaaSVm> {
        long indexOfCalls,probeVisits;
        @Override public int indexOf(Object target) {
            indexOfCalls++;
            int found=super.indexOf(target);
            probeVisits+=found<0?size():found+1;
            return found;
        }
    }
    private static final class State {
        final List<WTask> ready=new ArrayList<WTask>(),all=new ArrayList<WTask>();
        final CountingVms vms=new CountingVms();
    }
    private static Object driver(boolean optimized) throws Exception {
        return optimized?new String_parallel_scheduling():new SmwdsaBeforeIndexOptimization();
    }
    private static void schedule(Object driver,List<WTask> ready,List<SaaSVm> vms) throws Exception {
        driver.getClass().getMethod("scheduleReadyTaskToVM",List.class,List.class).invoke(driver,ready,vms);
    }
    private static void reset() {
        StaticfinalTags.currentTime=300;StaticfinalTags.standardDeviation=.2;
        StaticfinalTags.VarDeviation=1;StaticfinalTags.createVmTime=97;
        StaticfinalTags.VmSlot=3600;StaticfinalTags.bandwidth=13107200;
        RunDiagnostics.reset();
    }
    private static WTask task(String id,int flow,int base) {
        WTask task=new WTask(id,flow,base);
        task.setRealBaseExecutionTime(base);task.setExecutionTimeWithConfidency((int)(base*1.2));
        task.setWorkflowArrival(0);task.setWorkFlowDeadline(10000);
        task.setEarliestStartTime(300);task.setEarliestFinishTime(300+task.getExecutionTimeWithConfidency());
        task.setSubDeadLine(10000);task.setLeastFinishTime(10000);task.settasktype(1);
        return task;
    }
    private static void edge(WTask parent,WTask child,int seconds) {
        long bytes=(long)seconds*StaticfinalTags.bandwidth;
        parent.getSuccessorTaskList().add(new ConstraintWTask(child,bytes));
        child.getParentTaskList().add(new ConstraintWTask(parent,bytes));
    }
    private static WTask completed(String id,SaaSVm vm,int finish) {
        WTask task=task(id,0,10);task.setFinishFlag(true);task.setAllocatedFlag(true);task.setAllocateVm(vm);
        task.setRealStartTime(finish-10);task.setRealExecutionTime(10);task.setRealFinishTime(finish);
        task.setStartTimeWithConfidency(finish-10);task.setFinishTimeWithConfidency(finish);
        vm.getWTaskList().add(task);return task;
    }
    private static State controlled(String kind,int vmCount) {
        State state=new State();
        if(kind.equals("new_batch")) {
            for(int i=0;i<3;i++){WTask task=task("root"+i,0,10);state.ready.add(task);state.all.add(task);}
            return state;
        }
        for(int i=0;i<vmCount;i++)state.vms.add(VmResource.scaleUpVm(kind.equals("duplicate_id")?7:i,0,0));
        WTask child=task("child",0,10);state.ready.add(child);state.all.add(child);
        if(kind.equals("locality") || kind.equals("duplicate_id")) {
            WTask parent=completed("parent",state.vms.get(1),290);edge(parent,child,100);state.all.add(parent);
        } else if(kind.equals("join")) {
            WTask first=completed("first",state.vms.get(0),290),second=completed("second",state.vms.get(1),295);
            edge(first,child,20);edge(second,child,30);state.all.add(first);state.all.add(second);
        } else if(kind.equals("waiting")) {
            state.vms.get(0).setWaitingWTask(task("already-waiting",0,10));
        } else if(kind.equals("running")) {
            WTask running=task("running",0,100);running.setRealStartTime(260);running.setRealFinishTime(360);
            running.setFinishTimeWithConfidency(350);state.vms.get(0).setExecutingWTask(running);
            state.vms.get(0).setReadyTime(350);
            WTask parent=completed("remote-parent",VmResource.scaleUpVm(9,0,0),300);
            edge(parent,child,30);state.all.add(parent);state.all.add(running);
        } else if(kind.equals("fallback")) {
            child.setSubDeadLine(300);
        } else if(kind.equals("probes")) {
            SaaSVm outside=VmResource.scaleUpVm(999,0,0);
            for(int i=0;i<8;i++) {
                WTask parent=completed("parent"+i,outside,280+i);
                edge(parent,child,i+1);state.all.add(parent);
            }
        }
        return state;
    }
    private static int identityIndex(List<SaaSVm> vms,SaaSVm vm) {
        for(int i=0;i<vms.size();i++)if(vms.get(i)==vm)return i;
        return -1;
    }
    private static String stateText(List<WTask> tasks,List<SaaSVm> vms) {
        StringBuilder out=new StringBuilder();
        for(WTask task:tasks) {
            out.append(task.getTaskWorkFlowId()).append('/').append(task.getTaskId()).append(':')
                .append(task.getBaseExecutionTime()).append('/').append(task.getRealBaseExecutionTime()).append('/')
                .append(task.getExecutionTimeWithConfidency()).append('/').append(task.getEarliestStartTime()).append('/')
                .append(task.getEarliestFinishTime()).append('/').append(task.getSubDeadLine()).append('/')
                .append(task.getLeastStartTime()).append('/').append(task.getLeastFinishTime()).append('/')
                .append(task.getAllocatedFlag()).append('/').append(task.getFinishFlag()).append('/')
                .append(task.getRealStartTime()).append('/').append(task.getRealFinishTime()).append('/')
                .append(task.getStartTimeWithConfidency()).append('/').append(task.getFinishTimeWithConfidency()).append('/')
                .append(identityIndex(vms,task.getAllocateVm())).append(';');
            for(ConstraintWTask edge:task.getParentTaskList())out.append("parent=").append(edge.getWTask().getTaskId()).append(':').append(edge.getDataSize()).append(';');
        }
        double deterministicCost=0;
        for(SaaSVm vm:vms) {
            deterministicCost+=vm.getTotalCost();
            out.append("VM:").append(vm.getVmID()).append('/').append(vm.getVmType()).append('/').append(vm.getVmPrice())
                .append('/').append(vm.getVmFactor()).append('/').append(vm.getVmStartWorkTime()).append('/')
                .append(vm.getEndWorkTime()).append('/').append(vm.getTotalCost()).append('/').append(vm.getReadyTime())
                .append('/').append(vm.getFinishTime()).append('/').append(vm.getRealFinishTime()).append('/')
                .append(vm.getExecutingWTask().getTaskId()).append('/').append(vm.getWaitingWTask().getTaskId());
            for(WTask task:vm.getWTaskList())out.append("->").append(task.getTaskWorkFlowId()).append('/').append(task.getTaskId());
            out.append(';');
        }
        return out.append("deterministicCost=").append(deterministicCost).toString();
    }
    private static String counts() {
        Map<String,Object> summary=RunDiagnostics.summary();
        check(((Number)summary.get("decisionNanos")).longValue()>0,"Dispatch timer must remain positive");
        check(((Number)summary.get("scheduleNanos")).longValue()==((Number)summary.get("decisionNanos")).longValue()+((Number)summary.get("preprocessingNanos")).longValue(),"Timer scopes must add");
        StringBuilder out=new StringBuilder();
        for(String key:new String[]{"decisionCount","maxReadyCount","maxVmOptions","maxFilteredOptions"})out.append(key).append('=').append(summary.get(key)).append(';');
        return out.toString();
    }
    private static void controlledTests() throws Exception {
        for(String kind:new String[]{"root_tie","locality","duplicate_id","join","waiting","running","fallback","new_batch"}) {
            reset();State old=controlled(kind,3);String oldInput=stateText(old.all,old.vms);
            schedule(driver(false),old.ready,old.vms);String oldResult=stateText(old.all,old.vms)+counts();
            reset();State current=controlled(kind,3);
            check(oldInput.equals(stateText(current.all,current.vms)),"Input identity mismatch "+kind);
            schedule(driver(true),current.ready,current.vms);
            check(oldResult.equals(stateText(current.all,current.vms)+counts()),"Choice/state changed "+kind);
            int expected=(kind.equals("locality") || kind.equals("duplicate_id") || kind.equals("join") || kind.equals("waiting"))?1:0;
            if(!kind.equals("fallback") && !kind.equals("new_batch"))
                check(identityIndex(current.vms,current.ready.get(0).getAllocateVm())==expected,"Fixture did not exercise intended tie rule "+kind);
            if(kind.equals("running"))check(current.ready.get(0).getRealStartTime()==360 && current.ready.get(0).getStartTimeWithConfidency()==350,"Running/waiting fixture lost separate times");
            if(kind.equals("fallback"))check(current.ready.get(0).getAllocateVm().getVmFactor()==1.0,"Fixture must exercise fastest fallback");
            if(kind.equals("new_batch"))check(current.vms.size()==2 && current.ready.get(0).getAllocateVm()==current.ready.get(1).getAllocateVm(),"Batch must reuse new VM then encounter its one-waiter limit");
        }
        System.out.println("PASS eight controlled differential states");
    }
    private static List<Workflow> workloads(long seed) {
        Random random=new Random(seed);List<Workflow> flows=new ArrayList<Workflow>();
        int[] sizes={6,7,8,8,9,6},arrivals={0,30,30,200,250,1500};
        for(int f=0;f<sizes.length;f++) {
            List<WTask> tasks=new ArrayList<WTask>();
            for(int i=0;i<sizes[f];i++) {
                int base=f==5?800+random.nextInt(300):10+random.nextInt(90);
                WTask task=task("t"+i,f,base);task.setRealBaseExecutionTime(Math.max(1,(int)(base*(.85+.2*random.nextDouble()))));
                task.setEarliestStartTime(-1);task.setEarliestFinishTime(-1);task.setLeastStartTime(-1);
                task.setLeastFinishTime(-1);task.setSubDeadLine(-1);task.settasktype(0);tasks.add(task);
            }
            if(f==0 || f==5) {
                for(int i=1;i<sizes[f];i++)edge(tasks.get(i-1),tasks.get(i),random.nextInt(4));
            } else if(f==1) {
                for(int i=1;i<sizes[f]-1;i++){edge(tasks.get(0),tasks.get(i),random.nextInt(4));edge(tasks.get(i),tasks.get(sizes[f]-1),random.nextInt(4));}
            } else if(f==2) {
                for(int i=1;i<sizes[f];i++)for(int j=0;j<i;j++)if(j==i-1 || random.nextDouble()<.3)edge(tasks.get(j),tasks.get(i),random.nextInt(4));
            } else if(f==4) {
                for(int i=1;i<sizes[f];i++)edge(tasks.get((i-1)/2),tasks.get(i),random.nextInt(4));
            }
            int makespan=0;
            for(WTask task:tasks) {
                int start=0;for(ConstraintWTask e:task.getParentTaskList())start=Math.max(start,e.getWTask().getBaseFinishTime());
                task.setBaseStartTime(start);task.setBaseFinishTime(start+task.getBaseExecutionTime());makespan=Math.max(makespan,task.getBaseFinishTime());
            }
            Workflow flow=new Workflow(f,"shape"+f,arrivals[f],makespan,arrivals[f]+makespan*8+1000);
            flow.setTaskList(tasks);flows.add(flow);
        }
        return flows;
    }
    private static String inputIdentity(List<Workflow> flows) throws Exception {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(ObjectOutputStream out=new ObjectOutputStream(bytes)){out.writeObject(flows);}
        return WorkloadFingerprint.sha256(bytes.toByteArray());
    }
    private static String fullRun(boolean optimized,long seed) throws Exception {
        reset();StaticfinalTags.currentTime=-1;StaticfinalTags.standardDeviation=(seed%4)*.1;
        List<Workflow> flows=workloads(seed);String identity=inputIdentity(flows);
        Object driver=driver(optimized);
        @SuppressWarnings("unchecked") List<Workflow> target=(List<Workflow>)driver.getClass().getMethod("getWorkflowList").invoke(driver);
        target.addAll(flows);
        Path profile=Files.createTempDirectory("smwdsa-equivalence-trace-");
        System.setProperty("gpops.profileDir",profile.toString());RunDiagnostics.reset("test");
        driver.getClass().getMethod("ScheduleWorkflow_By_String_parallel",BufferedWriter.class).invoke(driver,new BufferedWriter(new StringWriter()));
        RunDiagnostics.close();System.clearProperty("gpops.profileDir");
        List<WTask> tasks=new ArrayList<WTask>();List<SaaSVm> vms=new ArrayList<SaaSVm>();
        for(Workflow flow:flows)for(WTask task:flow.getTaskList()) {
            check(task.getAllocatedFlag() && task.getFinishFlag(),"Incomplete seeded workload");
            tasks.add(task);if(identityIndex(vms,task.getAllocateVm())<0)vms.add(task.getAllocateVm());
        }
        Map<String,Object> metrics=new TreeMap<String,Object>(UnifiedRunMetrics.evaluate(flows));
        // IdentityHashMap iteration may reorder aggregate floating additions.
        // Exact per-VM bills and a stable-order bill sum are compared above.
        for(String key:new String[]{"totalRentalCost","firstPeriodCost","extensionCost","meanVmPrice"})metrics.remove(key);
        StringBuilder samples=new StringBuilder();
        Path trace=profile.resolve("test-decisions.csv.gz");
        try(BufferedReader in=new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(trace)),StandardCharsets.UTF_8))) {
            String line=in.readLine();int decisions=0;
            while((line=in.readLine())!=null){samples.append(line.substring(line.indexOf(',')+1)).append(';');decisions++;}
            check(decisions==tasks.size(),"Lost per-dispatch diagnostic observations");
        }
        Files.delete(trace);Files.delete(profile);
        return identity+'|'+stateText(tasks,vms)+'|'+metrics+'|'+counts()+'|'+samples;
    }
    private static void seededTests() throws Exception {
        for(long seed=311;seed<331;seed++)check(fullRun(false,seed).equals(fullRun(true,seed)),"Complete seeded outcome changed for "+seed);
        System.out.println("PASS 20 seeds x six DAG shapes x 44 tasks = 880 completed tasks per implementation");
    }
    private static void operationTests() throws Exception {
        for(int size:new int[]{8,64,256}) {
            reset();State before=controlled("probes",size);schedule(driver(false),before.ready,before.vms);
            String expected=stateText(before.all,before.vms)+counts();
            reset();State after=controlled("probes",size);schedule(driver(true),after.ready,after.vms);
            check(expected.equals(stateText(after.all,after.vms)+counts()),"Benchmark state changed");
            check(before.vms.indexOfCalls>0,"Oracle must exercise the original linear searches");
            check(after.vms.indexOfCalls==0,"Repeated vmList.indexOf searches remain: "+after.vms.indexOfCalls);
            System.out.println("STRUCTURAL_BENCHMARK vms="+size+" parents=8 beforeIndexOf="+before.vms.indexOfCalls
                +" beforeProbeVisits="+before.vms.probeVisits+" afterIndexOf="+after.vms.indexOfCalls);
        }
    }
    public static void main(String[] args) throws Exception {
        if(args[0].equals("controlled"))controlledTests();
        else if(args[0].equals("seeded"))seededTests();
        else if(args[0].equals("operations"))operationTests();
        else throw new IllegalArgumentException(args[0]);
    }
}
