package ScheduleAgorithm;

import java.util.*;
import share.StaticfinalTags;
import vmInfo.SaaSVm;
import workflow.*;

/** Hand-calculated terminal schedules; no policy predictions determine physical accounting. */
public final class UnifiedMetricsAuditRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    private static void near(double actual, double expected, String message) {
        check(Math.abs(actual-expected) < 1e-10*Math.max(1, Math.abs(expected)), message+": "+actual);
    }
    private static long integer(Map<String,Object> m, String key) { return ((Number)m.get(key)).longValue(); }
    private static double real(Map<String,Object> m, String key) { return ((Number)m.get(key)).doubleValue(); }
    private static SaaSVm vm(int id, int leaseTime, int activeDuration) {
        SaaSVm vm = new SaaSVm(id, "test", leaseTime, 0.98, 1.0);
        vm.setEndWorkTime(Math.addExact(vm.getVmStartWorkTime(), activeDuration));
        long periods = ((long)activeDuration+StaticfinalTags.VmSlot-1)/StaticfinalTags.VmSlot;
        vm.setTotalCost(periods*0.98);
        vm.setVmStatus(false);
        return vm;
    }
    private static WTask task(String id, int flow, SaaSVm vm, int start, int duration) {
        WTask task = new WTask(id, flow, duration);
        task.setRealBaseExecutionTime(duration);
        task.setRealStartTime(start);
        task.setRealExecutionTime(duration);
        task.setRealFinishTime(start+duration);
        task.setStartTimeWithConfidency(start);
        task.setFinishTimeWithConfidency(start+duration);
        task.setAllocateVm(vm); task.setAllocatedFlag(true); task.setFinishFlag(true);
        vm.getWTaskList().add(task);
        return task;
    }
    private static Workflow flow(int id, int arrival, int deadline, WTask... tasks) {
        Workflow flow = new Workflow(id, "terminal-audit", arrival, 1, deadline);
        flow.setTaskList(Arrays.asList(tasks));
        return flow;
    }
    private static void rejects(List<Workflow> flows, String messageFragment) {
        try { UnifiedRunMetrics.evaluate(flows); }
        catch (IllegalStateException expected) {
            check(expected.getMessage().toLowerCase(Locale.ROOT).contains(messageFragment),
                "Unexpected rejection: "+expected.getMessage());
            return;
        }
        throw new AssertionError("Evaluator accepted invalid schedule: "+messageFragment);
    }
    private static List<Workflow> singleton(WTask task) {
        return Arrays.asList(flow(task.getTaskWorkFlowId(), 0, 10000, task));
    }
    private static void edge(WTask parent, WTask child, long bytes) {
        parent.getSuccessorTaskList().add(new ConstraintWTask(child, bytes));
        child.getParentTaskList().add(new ConstraintWTask(parent, bytes));
    }
    public static void main(String[] args) {
        StaticfinalTags.createVmTime = 97;
        StaticfinalTags.VmSlot = 3600;
        StaticfinalTags.bandwidth = 13107200;
        String name = args[0];
        if (name.equals("long_totals")) {
            SaaSVm first = vm(0, 0, 1500000000), second = vm(1, 0, 1500000000);
            WTask a = task("long-a", 0, first, 97, 1400000000);
            WTask b = task("long-b", 1, second, 97, 1400000000);
            Map<String,Object> m = UnifiedRunMetrics.evaluate(Arrays.asList(
                flow(0,0,2000000000,a),flow(1,0,2000000000,b)));
            check(integer(m,"totalBusySeconds")==2800000000L,"Busy sum wrapped at 2^31");
            check(integer(m,"totalActiveSeconds")==3000000000L,"Active sum wrapped at 2^31");
            check(integer(m,"billedPeriods")==833334L,"Billing-period sum is wrong");
            near(real(m,"resourceUtilization"),14.0/15,"Wrong long utilization");
            near(real(m,"totalRentalCost"),833334*0.98,"Wrong long-horizon cost");
            near(real(m,"firstPeriodCost"),1.96,"Wrong first periods");
            near(real(m,"extensionCost"),833332*0.98,"Wrong extension bill");
            check(real(m,"resourceUtilization")<=1,"Busy exceeds active lifetime");
        } else if (name.equals("billing_start")) {
            SaaSVm target = vm(0,0,3600);
            WTask a = task("at-startup-boundary",0,target,97,100);
            Map<String,Object> m=UnifiedRunMetrics.evaluate(singleton(a));
            check(target.getVmStartWorkTime()==97,"Fixture startup contract changed");
            check(integer(m,"totalActiveSeconds")==3600,"Startup must not be charged twice");
            check(integer(m,"billedPeriods")==1,"Lease-time billing incorrectly added a second period");
            near(real(m,"totalRentalCost"),0.98,"Exactly one working-time billing period");
            near(real(m,"resourceUtilization"),100.0/3600,"Wrong active denominator");
        } else if (name.equals("pooled_windows")) {
            SaaSVm first=vm(0,0,3600),second=vm(1,0,3600);
            WTask a=task("late",0,first,97,53), b=task("early",1,second,97,103);
            Map<String,Object> m=UnifiedRunMetrics.evaluate(Arrays.asList(flow(0,0,100,a),flow(1,0,1000,b)));
            near(real(m,"positiveTimeViolationRatio"),50.0/1100,"Primary tardiness must pool positive seconds and deadline windows");
            near(real(m,"countViolationRatio"),0.5,"One miss among two workflows");
            near(real(m,"timeViolationSignedRatio"),-0.15,"Legacy signed ratio uses a separate mean");
        } else if (name.equals("incomplete")) {
            WTask a=task("unfinished",0,vm(0,0,3600),97,100);a.setFinishFlag(false);
            rejects(singleton(a),"incomplete");
            a.setFinishFlag(true);a.setAllocateVm(null);rejects(singleton(a),"incomplete");
            a=task("unallocated",0,vm(0,0,3600),97,100);a.setAllocatedFlag(false);
            rejects(singleton(a),"incomplete");
        } else if (name.equals("timing")) {
            SaaSVm target=vm(0,0,3600);
            WTask a=task("before-startup",0,target,96,100);rejects(singleton(a),"startup");
            target=vm(0,0,3600);a=task("first",0,target,97,100);
            WTask b=task("overlap",0,target,196,10);rejects(Arrays.asList(flow(0,0,10000,a,b)),"overlap");
            target=vm(0,0,3600);a=task("after-release",0,target,3690,10);
            rejects(singleton(a),"released");
        } else if (name.equals("billing_invalid")) {
            SaaSVm target=vm(0,0,3600);WTask a=task("bill",0,target,97,100);
            target.setTotalCost(0.97);rejects(singleton(a),"bill");
            target.setTotalCost(Double.NaN);rejects(singleton(a),"bill");
        } else if (name.equals("precedence")) {
            SaaSVm one=vm(0,0,3600),two=vm(1,0,3600);
            WTask a=task("parent",0,one,97,100),b=task("transfer-child",0,two,246,10);
            edge(a,b,50L*StaticfinalTags.bandwidth);
            rejects(Arrays.asList(flow(0,0,10000,a,b)),"precedence");
            // Each endpoint fits an int, but parentFinish + transfer does not.
            one=vm(0,1999999803,3600);two=vm(1,1999999803,3600);
            a=task("overflow-parent",0,one,1999999900,100);
            b=task("overflow-transfer-child",0,two,2000000010,10);
            edge(a,b,1000000000L*StaticfinalTags.bandwidth);
            rejects(Arrays.asList(flow(0,0,2100000000,a,b)),"precedence");
        } else if (name.equals("finish_overflow")) {
            SaaSVm target=vm(0,1999999903,100000000);
            WTask a=task("wrapped-finish",0,target,2000000000,1000000000);
            rejects(Arrays.asList(flow(0,0,2100000000,a)),"timing");
        } else if (name.equals("roster")) {
            SaaSVm target=vm(0,0,3600);WTask a=task("missing-roster",0,target,97,100);
            target.getWTaskList().clear();rejects(singleton(a),"history");
            target.getWTaskList().add(a);
            rejects(Arrays.asList(flow(0,0,10000,a),flow(1,0,10000,a)),"duplicate");
            WTask phantom=task("unlisted-task",1,target,197,100);
            rejects(singleton(a),"history");
        } else if (name.equals("parent_integrity")) {
            SaaSVm target=vm(0,0,3600);WTask a=task("external-parent",0,target,97,100);
            WTask b=task("child",0,target,197,100);edge(a,b,0);
            rejects(singleton(b),"predecessor");
            a.setFinishFlag(false);rejects(Arrays.asList(flow(0,0,10000,b,a)),"predecessor");
        } else throw new IllegalArgumentException(name);
        System.out.println("PASS unified metrics audit "+name);
    }
}
