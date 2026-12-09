package main;

import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import ScheduleAgorithm.*;
import workflow.*;
import share.StaticfinalTags;

public final class ProtocolRegression {
    private static final Class<?> RUNNER = Algorithm44PaperScaleMixedMainRunner.class;
    private static Object call(String name, Class<?>[] types, Object... args) throws Exception {
        Method m=RUNNER.getDeclaredMethod(name,types); m.setAccessible(true);
        return m.invoke(null,args);
    }
    private static void field(String name,Object value) throws Exception {
        Field f=RUNNER.getDeclaredField(name);f.setAccessible(true);f.set(null,value);
    }
    private static void check(boolean ok,String message) {if(!ok)throw new AssertionError(message);}
    public static void main(String[] args) throws Exception {
        if(args[0].equals("aliases")) {
            for(String name:new String[]{"nosf","rmws","gpops","smwdsa"}) {
                String actual;
                try {actual=(String)call("canonicalMethod",new Class<?>[]{String.class},name);}
                catch(InvocationTargetException e){throw new AssertionError("Missing four-method identity: "+name,e);}
                check(actual.equals(name),"Canonical output must be "+name+", got "+actual);
            }
        } else if(args[0].equals("transfer_overflow")) {
            field("transferVarianceBeta",1.0);
            long value=((Number)call("variedTransferSize",new Class<?>[]{long.class,Random.class},1500000000L,
                new Random(1){public double nextGaussian(){return 1.0;}})).longValue();
            check(value==3000000000L,"A doubled positive transfer must not wrap to "+value);
        } else if(args[0].equals("workload_identity")) {
            Path out=Files.createTempDirectory("gpops-protocol-regression-");
            call("parseArgs",new Class<?>[]{String[].class},(Object)new String[]{"--output-dir="+out,"--xml-list=Montage_25.xml","--scales=2","--seeds=311"});
            field("transferVarianceBeta",0.0);call("applyExperimentParameters",new Class<?>[]{});
            Path first=(Path)call("ensureWorkload",new Class<?>[]{int.class,long.class},2,311L);
            String hash0=WorkloadFingerprint.fromFile(first);
            field("transferVarianceBeta",0.2);call("applyExperimentParameters",new Class<?>[]{});
            Path second=(Path)call("ensureWorkload",new Class<?>[]{int.class,long.class},2,311L);
            check(!hash0.equals(WorkloadFingerprint.fromFile(second)),"Changing beta reused stale workload bytes");
            List<Workflow> flows=WorkflowDatasetIO.readWorkflows(second);
            for(Workflow w:flows)for(WTask child:w.getTaskList())for(ConstraintWTask edge:child.getParentTaskList()) {
                boolean matched=false;
                for(ConstraintWTask reverse:edge.getWTask().getSuccessorTaskList())
                    if(reverse.getWTask()==child && reverse.getDataSize()==edge.getDataSize())matched=true;
                check(matched,"Parent/successor edge perturbations disagree");
            }
            try(java.util.stream.Stream<Path> paths=Files.walk(out)) {
                for(Path path:(Iterable<Path>)paths.sorted(Comparator.reverseOrder())::iterator)Files.delete(path);
            }
        } else if(args[0].equals("rmws_order")) {
            Class<?> c;
            try{c=Class.forName("ScheduleAgorithm.RmwsSchedulingPolicy");}
            catch(ClassNotFoundException e){throw new AssertionError("Published RMWS policy is missing; weighted adapter remains",e);}
            HierarchicalSchedulingPolicy policy=(HierarchicalSchedulingPolicy)c.getConstructor(long.class,double.class).newInstance(311L,0.2);
            WTask late=new WTask("late",0,10),early=new WTask("early",0,10);
            late.setLeastFinishTime(200);late.setEarliestFinishTime(1);
            early.setLeastFinishTime(100);early.setEarliestFinishTime(500);
            TaskCandidateSet set=new TaskCandidateSet(Arrays.asList(new TaskCandidateView(0,late),new TaskCandidateView(1,early)));
            check(policy.selectTask(set,null).getSelectedCandidate().getTask()==early,"RMWS must select earliest LFT, not a weighted/EFT priority");
        } else if(args[0].equals("gpops_pressure")) {
            StaticfinalTags.currentTime=0;
            WTask task=new WTask("root",0,10);task.setExecutionTimeWithConfidency(10);
            task.setEarliestStartTime(0);task.setSubDeadLine(1000);task.setWorkflowArrival(0);task.setWorkFlowDeadline(1000);
            for(int i=0;i<20;i++) {
                WTask child=new WTask("child"+i,0,10);child.setExecutionTimeWithConfidency(10);
                task.getSuccessorTaskList().add(new ConstraintWTask(child,2000L*StaticfinalTags.bandwidth));
            }
            GlobalPotentialSchedulingPolicy policy=new GlobalPotentialSchedulingPolicy(GlobalPotentialSchedulingPolicy.Mode.PARETO_V1);
            Method score=GlobalPotentialSchedulingPolicy.class.getDeclaredMethod("taskScore",TaskCandidateView.class);score.setAccessible(true);
            Object result=score.invoke(policy,new TaskCandidateView(0,task));
            Field priority=result.getClass().getDeclaredField("priority");priority.setAccessible(true);
            double actual=priority.getDouble(result);
            check(Math.abs(actual-13.4608)<1e-8,"Feature magnitudes must remain uncapped: "+actual);
        } else if(args[0].equals("flows")) {
            Method factory;
            try{factory=GlobalPotentialSchedulingPolicy.class.getMethod("forVariant",String.class);}
            catch(NoSuchMethodException e){throw new AssertionError("Uniform resource-flow variants are missing",e);}
            StaticfinalTags.currentTime=0;
            WTask a=new WTask("a",0,160);a.setExecutionTimeWithConfidency(160);a.setSubDeadLine(100);a.setWorkFlowDeadline(1000);a.setWorkflowArrival(0);a.setEarliestStartTime(0);
            WTask b=new WTask("b",1,20);b.setExecutionTimeWithConfidency(20);b.setSubDeadLine(90);b.setWorkFlowDeadline(100);b.setWorkflowArrival(0);b.setEarliestStartTime(0);
            WTask tail=new WTask("tail",1,135);tail.setExecutionTimeWithConfidency(135);
            b.getSuccessorTaskList().add(new ConstraintWTask(tail,0));
            TaskCandidateSet set=new TaskCandidateSet(Arrays.asList(new TaskCandidateView(0,a),new TaskCandidateView(1,b)));
            for(String variant:new String[]{"full","flow-boundary-only","flow-boundary-admission","flow-without-admission"}) {
                GlobalPotentialSchedulingPolicy policy=(GlobalPotentialSchedulingPolicy)factory.invoke(null,variant);
                check(policy.selectTask(set,null).getSelectedCandidate().getTask()==b,"Flow variant changed task selection: "+variant);
            }
        } else if(args[0].equals("opportunity")) {
            Class<?> c;
            try{c=Class.forName("ScheduleAgorithm.OpportunityDemandIndex");}
            catch(ClassNotFoundException e){throw new AssertionError("Uncapped opportunity-demand index is missing",e);}
            Object index=c.getConstructor(double[].class,double[].class).newInstance(new double[]{30,10,20},new double[]{3,1.5,2});
            Method pressure=c.getMethod("pressureAt",double.class);
            check(Math.abs(((Number)pressure.invoke(index,30.0)).doubleValue()-6.5)<1e-12,"Opportunity sum was clipped");
            check(Math.abs(((Number)pressure.invoke(index,20.0)).doubleValue()-3.5)<1e-12,"Residual fit query is wrong");
            check(((Number)pressure.invoke(index,9.0)).doubleValue()==0,"Non-fitting demand must be absent");
        } else if(args[0].equals("profiling")) {
            Class<?> c;
            try{c=Class.forName("ScheduleAgorithm.RunDiagnostics");}
            catch(ClassNotFoundException e){throw new AssertionError("Common nanosecond profiling is missing",e);}
            c.getMethod("reset").invoke(null);
            c.getMethod("addPreprocessing",long.class).invoke(null,10000000L);
            Method record=c.getMethod("recordDecision",long.class,int.class,int.class,int.class);
            for(long ns:new long[]{1000000L,2000000L,3000000L,100000000L})record.invoke(null,ns,4,107,3);
            Map<?,?> summary=(Map<?,?>)c.getMethod("summary").invoke(null);
            check(((Number)summary.get("decisionCount")).intValue()==4,"Wrong decision sample count");
            check(Math.abs(((Number)summary.get("p95Ms")).doubleValue()-85.45)<1e-8,"Incorrect run quantile convention");
            check(Math.abs(((Number)summary.get("p99Ms")).doubleValue()-97.09)<1e-8,"Incorrect P99");
            check(((Number)summary.get("scheduleNanos")).longValue()==116000000L,"Preprocessing and decision scopes do not add up");
            check(((Number)summary.get("maxVmOptions")).intValue()==107,"VM option count replaced by filtered pool");
        } else if(args[0].equals("metrics")) {
            Class<?> c;
            try{c=Class.forName("ScheduleAgorithm.UnifiedRunMetrics");}
            catch(ClassNotFoundException e){throw new AssertionError("Common final billing/metric evaluator is missing",e);}
            vmInfo.SaaSVm vm=new vmInfo.VmResource().scaleUpVm(0,0,0);
            vm.setEndWorkTime(vm.getVmStartWorkTime()+3600);vm.setTotalCost(vm.getVmPrice());
            WTask a=new WTask("a",0,100),b=new WTask("b",1,50);
            a.setRealStartTime(97);a.setRealExecutionTime(100);a.setRealFinishTime(197);
            b.setRealStartTime(197);b.setRealExecutionTime(50);b.setRealFinishTime(247);
            a.setStartTimeWithConfidency(97);a.setFinishTimeWithConfidency(197);
            b.setStartTimeWithConfidency(197);b.setFinishTimeWithConfidency(247);
            for(WTask task:Arrays.asList(a,b)){task.setAllocateVm(vm);task.setAllocatedFlag(true);task.setFinishFlag(true);vm.getWTaskList().add(task);}
            Workflow first=new Workflow(0,"test",0,100,200),second=new Workflow(1,"test",0,50,100);
            first.setTaskList(Arrays.asList(a));second.setTaskList(Arrays.asList(b));
            Map<?,?> result=(Map<?,?>)c.getMethod("evaluate",List.class).invoke(null,Arrays.asList(first,second));
            check(Math.abs(((Number)result.get("totalRentalCost")).doubleValue()-.98)<1e-10,"Billing is inconsistent");
            check(Math.abs(((Number)result.get("resourceUtilization")).doubleValue()-150.0/3600)<1e-10,"Wrong utilization interval");
            check(Math.abs(((Number)result.get("positiveTimeViolationRatio")).doubleValue()-.49)<1e-10,"Positive violation must pool deadline windows within a case");
            check(((Number)result.get("countViolationRatio")).doubleValue()==.5,"Wrong workflow miss denominator");
        } else throw new IllegalArgumentException(args[0]);
        System.out.println("PASS "+args[0]);
    }
}
