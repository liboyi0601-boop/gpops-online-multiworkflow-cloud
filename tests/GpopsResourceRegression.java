package ScheduleAgorithm;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;
import share.StaticfinalTags;
import vmInfo.SaaSVm;
import workflow.ConstraintWTask;
import workflow.WTask;

/** Hand-derived resource fixtures; no workflow generator or production expectation helper. */
public final class GpopsResourceRegression {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    private static void equal(long expected, Object actual, String message) {
        check(actual instanceof Number && ((Number) actual).longValue() == expected,
                message + ": expected " + expected + ", got " + actual);
    }
    private static void near(double expected, double actual, String message) {
        check(Math.abs(expected - actual) < 1e-9, message + ": " + actual);
    }
    private static WTask task(String id, int workflow, int duration, int sub, int deadline) {
        WTask task = new WTask(id, workflow, duration);
        task.setExecutionTimeWithConfidency(duration);
        task.setEarliestStartTime(100);
        task.setEarliestFinishTime(100 + duration);
        task.setSubDeadLine(sub);
        task.setWorkflowArrival(0);
        task.setWorkFlowDeadline(deadline);
        return task;
    }
    private static SaaSVm vm(int id, int workStart, int plannedFinish, double price) {
        SaaSVm vm = new SaaSVm(id, "fixture", workStart - StaticfinalTags.createVmTime, price, 1.0);
        vm.setFinishTime(plannedFinish);
        vm.setReadyTime(plannedFinish);
        return vm;
    }
    private static VmCandidateView existing(int index, SaaSVm vm, int finish, double proxyCost) {
        return VmCandidateView.forExistingVm(index, vm, 100, 100, finish, proxyCost, 0, true);
    }
    private static TaskCandidateView selectTask(GlobalPotentialSchedulingPolicy policy, WTask... tasks) {
        TaskCandidateView[] views = new TaskCandidateView[tasks.length];
        for (int i = 0; i < tasks.length; i++) views[i] = new TaskCandidateView(i, tasks[i]);
        return policy.selectTask(new TaskCandidateSet(Arrays.asList(views)), null).getSelectedCandidate();
    }
    private static int choose(String variant, WTask task, VmCandidateView... candidates) {
        GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant(variant);
        return policy.selectResource(selectTask(policy, task), new VmCandidateSet(Arrays.asList(candidates)), null)
                .getSelectedCandidate().getCandidateIndex();
    }
    private static double priority(GlobalPotentialSchedulingPolicy policy, WTask task) throws Exception {
        Method method = GlobalPotentialSchedulingPolicy.class.getDeclaredMethod("taskScore", TaskCandidateView.class);
        method.setAccessible(true);
        Object value = method.invoke(policy, new TaskCandidateView(0, task));
        Field priority = value.getClass().getDeclaredField("priority");
        priority.setAccessible(true);
        return priority.getDouble(value);
    }
    private static double potential(GlobalPotentialSchedulingPolicy policy, TaskCandidateView task,
            VmCandidateView candidate, VmCandidateView reference) throws Exception {
        Method method = GlobalPotentialSchedulingPolicy.class.getDeclaredMethod("potential",
            TaskCandidateView.class, VmCandidateView.class, VmCandidateView.class);
        method.setAccessible(true);
        Object value = method.invoke(policy, task, candidate, reference);
        Field score = value.getClass().getDeclaredField("globalPotential");
        score.setAccessible(true);
        return score.getDouble(value);
    }
    private static double[] factors(GlobalPotentialSchedulingPolicy policy, boolean task) throws Exception {
        Field field = GlobalPotentialSchedulingPolicy.class.getDeclaredField(task ? "taskFactors" : "weights");
        field.setAccessible(true);
        if (task) return ((double[]) field.get(policy)).clone();
        Object weights = field.get(policy);
        String[] names = {"committedCostWeight", "signedDeadlineRiskWeight", "positiveDeadlineRiskWeight",
                "successorCriticalPathWeight", "resourceOpportunityCostWeight", "paidResidualReuseRewardWeight"};
        double[] result = new double[6];
        for (int i = 0; i < names.length; i++) {
            Field weight = weights.getClass().getDeclaredField(names[i]);
            weight.setAccessible(true);
            result[i] = weight.getDouble(weights);
        }
        return result;
    }
    private static void variants() throws Exception {
        // A task with one tail exposes all six priority terms without clipping.
        WTask a = task("weighted", 1, 200, 200, 400);
        WTask tail = task("tail", 1, 200, 400, 400);
        a.getSuccessorTaskList().add(new ConstraintWTask(tail, 400L * StaticfinalTags.bandwidth));
        // sub=2.2, workflow=3.5, path=1.35, count=.04375, data=.2, slack=0.
        double[] contributions = {2.2, 3.5, 1.35, .04375, .2, 0};
        double base = 7.29375;
        for (int i = 0; i < 6; i++) for (String suffix : new String[]{"x05", "x15"}) {
            double factor = suffix.equals("x05") ? .5 : 1.5;
            String key = "task-" + i + "-" + suffix;
            GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant(key);
            check(key.equals(policy.variantKey()), "Factory changed explicit key");
            near(base + (factor - 1) * contributions[i], priority(policy, a), "Task factor " + key);
            double[] resource = factors(GlobalPotentialSchedulingPolicy.forVariant("resource-" + i + "-" + suffix), false);
            for (int j = 0; j < 6; j++) near(i == j ? factor : 1, resource[j], "Resource factor");
        }
        for (String key : new String[]{"joint-x05", "joint-x15", "joint-mixed"}) {
            GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant(key);
            double[] t = factors(policy, true), r = factors(policy, false);
            for (int i = 0; i < 6; i++) {
                double wantTask = key.equals("joint-x05") ? .5 : key.equals("joint-x15") ? 1.5 : i % 2 == 0 ? .5 : 1.5;
                double wantResource = key.equals("joint-mixed") ? 2 - wantTask : wantTask;
                near(wantTask, t[i], "Joint task factor"); near(wantResource, r[i], "Joint resource factor");
            }
        }
        for (String old : new String[]{"task-0-half", "task-0-double", "resource-5-half", "resource-5-double", "joint-half", "joint-double"}) {
            boolean rejected = false;
            try { GlobalPotentialSchedulingPolicy.forVariant(old); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "Ambiguous key must be rejected: " + old);
        }
        WTask slack = task("slack", 5, 100, 1000, 1000);
        near(-.035555555555555556, priority(GlobalPotentialSchedulingPolicy.forVariant("task-5-x05"), slack), "Half slack score");
        near(-.10666666666666667, priority(GlobalPotentialSchedulingPolicy.forVariant("task-5-x15"), slack), "One-point-five slack score");
        // Hand score: cost=.8/.044; signed=5*(.85+24+.35/6);
        // positive=5*(.85+24+.35/6+1)+.8*7; successor=.6*9; reuse=-.5*.15.
        WTask resourceTask = task("resource-score", 7, 100, 150, 100);
        resourceTask.getSuccessorTaskList().add(new ConstraintWTask(task("tail", 7, 100, 300, 100), 0));
        VmCandidateView candidate = existing(1, vm(1, -3500, 100, .8), 500, 2);
        VmCandidateView reference = existing(0, vm(0, 0, 100, 1), 1000, 0);
        double[] resourceContributions = {18.181818181818183, 124.54166666666667, 135.14166666666668, 5.4, 0, -.075};
        for (int i = 0; i < 6; i++) for (String suffix : new String[]{"x05", "x15"}) {
            double factor = suffix.equals("x05") ? .5 : 1.5;
            GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant("resource-" + i + "-" + suffix);
            near(283.1901515151515 + (factor - 1) * resourceContributions[i],
                potential(policy, selectTask(policy, resourceTask), candidate, reference), "Resource score factor " + i);
        }
        for (String suffix : new String[]{"x05", "x15"}) {
            double factor = suffix.equals("x05") ? .5 : 1.5;
            GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant("resource-4-" + suffix);
            WTask selected = task("opportunity-score", 8, 100, 1000, 1000);
            WTask higher = task("demand", 9, 300, 50, 1000);
            TaskCandidateView selectedView = selectTask(policy, selected, higher);
            VmCandidateView residual = existing(0, vm(0, 0, 100, 1), 200, 0);
            // Pressure difference=770+.08*800/900; weighted term=.35*that.
            near(268.20433333333335 + (factor - 1) * 269.5248888888889,
                potential(policy, selectedView, residual, residual), "Opportunity score factor");
        }
    }
    private static void boundary() {
        WTask task = task("boundary", 1, 100, 10000, 10000);
        VmCandidateView reference = existing(10, vm(10, 0, 100, 1), 5000, 0);
        VmCandidateView fast = existing(7, vm(7, 0, 100, .5), 4000, 2);
        VmCandidateView cheap = existing(6, vm(6, 0, 100, .2), 4500, 2);
        // Reference costs 1, fast .5, cheap .2. Both pass against reference;
        // cheap is slower than the provisional best, so a moving reference is wrong.
        check(choose("flow-boundary-only", task, reference, fast, cheap) == 10, "Boundary-only lost fixed NOSF reference");
        check(choose("flow-boundary-admission", task, reference, fast, cheap) == 6, "Cost must precede finish; admission reference must stay fixed");
        VmCandidateView sameCostSlow = existing(8, vm(8, 0, 100, .5), 4500, 2);
        check(choose("flow-boundary-admission", task, reference, sameCostSlow, fast) == 7, "Finish must break committed-cost tie");
        VmCandidateView sameCostFastLowIndex = existing(1, vm(1, 0, 100, .5), 4000, 2);
        check(choose("flow-boundary-admission", task, reference, fast, sameCostFastLowIndex) == 1, "Index must break cost and finish tie");
        check(choose("flow-boundary-admission", task, reference, sameCostFastLowIndex, fast) == 1, "Tie must not depend on pool iteration order");
        VmCandidateView smallerGap = VmCandidateView.forExistingVm(1, vm(1, 0, 100, 1), 100, 100, 200, 1, .4, true);
        VmCandidateView largerGap = VmCandidateView.forExistingVm(5, vm(5, 0, 100, 1), 100, 100, 200, 1, .9, true);
        check(choose("flow-boundary-only", task, smallerGap, largerGap) == 5,
            "NOSF reference must retain original idle-gap tie rule");
        check(choose("flow-boundary-admission", task, smallerGap, largerGap) == 1,
            "Resource-flow index tie must not replace the original reference rule");
    }
    private static void boundaryAudit() throws Exception {
        WTask task = task("boundary-audit", 1, 100, 10000, 10000);
        GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant("flow-boundary-only");
        VmCandidateView reference = existing(0, vm(0, 0, 100, 1), 5000, 0);
        VmCandidateView alternative = existing(1, vm(1, 0, 100, .2), 4500, 2);
        policy.selectResource(selectTask(policy, task), new VmCandidateSet(Arrays.asList(reference, alternative)), null);
        Map<?,?> audit = (Map<?,?>) policy.getClass().getMethod("auditSummary").invoke(policy);
        equal(1, audit.get("resourceReferenceCount"), "Boundary-only reference was omitted from resource decision accounting");
        equal(1, audit.get("resourceCandidateCountSum"), "Boundary-only must count the one considered reference");
        equal(2, audit.get("resourceFullCandidateCountSum"), "Boundary-only must retain original pool denominator");
    }
    private static void admission() {
        WTask task = task("admission", 1, 100, 1000, 1000);
        VmCandidateView reference = existing(0, vm(0, 0, 5000, 1), 5000, 0);
        VmCandidateView fasterCostly = existing(1, vm(1, 0, 100, .1), 4000, 2);
        check(choose("full", task, reference, fasterCostly) == 0, "Full must enforce fixed-reference committed cost");
        check(choose("cost-gate-relaxed", task, reference, fasterCostly) == 1, "Relaxation must permit a cost-increasing risk improvement");
        VmCandidateView costlyReference = existing(0, vm(0, 0, 100, 1), 5000, 0);
        VmCandidateView slowerCheap = existing(1, vm(1, 0, 100, .01), 5001, 2);
        check(choose("cost-gate-relaxed", task, costlyReference, slowerCheap) == 0, "Cost relaxation must retain finish/risk guards");
        check(choose("flow-without-admission", task, costlyReference, slowerCheap) == 1, "Admission-free flow must bypass finish/risk guards");
        WTask bootTask = task("boot", 2, 100, 150, 1000);
        VmCandidateView bootReference = existing(0, vm(0, -3500, 100, 1), 500, 0);
        VmCandidateView impossibleBoot = VmCandidateView.forNewVmType(1, 6, 100, 200, .044, 0, false);
        check(choose("cost-gate-relaxed", bootTask, bootReference, impossibleBoot) == 0, "Cost relaxation must retain physical boot shield");
        check(choose("flow-without-admission", bootTask, bootReference, impossibleBoot) == 1, "Admission-free flow must bypass boot shield");
        WTask first = task("first", 3, 160, 100, 1000);
        first.setEarliestStartTime(0);
        WTask second = task("second", 4, 20, 90, 100);
        second.setEarliestStartTime(0);
        WTask tail = task("tail", 4, 135, 300, 300);
        second.getSuccessorTaskList().add(new ConstraintWTask(tail, 0));
        StaticfinalTags.currentTime = 0;
        for (String variant : new String[]{"full", "flow-boundary-only", "flow-boundary-admission", "flow-without-admission", "cost-gate-relaxed"}) {
            check(selectTask(GlobalPotentialSchedulingPolicy.forVariant(variant), first, second).getTask() == second,
                    "Resource variant changed task selection: " + variant);
        }
    }
    @SuppressWarnings("unchecked")
    private static Map<String,Object> summary(GlobalPotentialSchedulingPolicy policy) throws Exception {
        try { return (Map<String,Object>) policy.getClass().getMethod("mechanismSummary").invoke(policy); }
        catch (NoSuchMethodException missing) { throw new AssertionError("Optional opportunity mechanism summary is missing", missing); }
    }
    private static void mechanism(boolean enabled) throws Exception {
        System.setProperty("gpops.mechanism", Boolean.toString(enabled));
        GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant("full");
        WTask selected = task("chosen", 1, 100, 1000, 1000);
        WTask higher = task("higher", 2, 300, 50, 1000);
        SaaSVm reserved = vm(7, 0, 100, 1), used = vm(8, -3300, 100, 1);
        VmCandidateView a = existing(0, reserved, 200, 1), b = existing(1, used, 200, 2);
        TaskCandidateView selectedView = selectTask(policy, selected, higher);
        check(selectedView.getTask() == selected, "Fixture must retain selected task under task-risk shield");
        ResourceSelection result = policy.selectResource(selectedView, new VmCandidateSet(Arrays.asList(a, b)), null);
        check(result.getSelectedCandidate().getTargetVm() == used, "Opportunity must preserve long paid residual for higher pressure demand");
        Map<String,Object> initial = summary(policy);
        check(Boolean.valueOf(enabled).equals(initial.get("enabled")), "Property was not captured for this policy instance");
        if (!enabled) {
            equal(0, initial.get("resourceDecisionDenominator"), "Disabled diagnostics collected decisions");
            return;
        }
        equal(1, initial.get("resourceDecisionDenominator"), "Wrong decision denominator");
        equal(2, initial.get("candidatePoolDenominator"), "Candidates must be counted once per original pool");
        equal(1, initial.get("nonzeroOpportunityCandidateCount"), "Only long residual fits higher demand");
        equal(1, initial.get("nonzeroOpportunityDecisionCount"), "Nonzero decision count");
        equal(1, initial.get("sameStateComparisonDenominator"), "Missing same-state comparison");
        equal(1, initial.get("sameStateChosenResourceChangeCount"), "Removing only opportunity must choose reserved VM");
        equal(1, initial.get("preservedExistingVmDecisionDenominator"), "Wrong preserved VM denominator");
        equal(1, initial.get("readyHigherPressureTaskVmPairDenominator"), "Missing original ready identity snapshot");
        near(.5, ((Number) initial.get("nonzeroOpportunityCandidateFrequency")).doubleValue(), "Candidate frequency denominator");
        equal(0, initial.get("laterReuseTaskVmPairCount"), "An allocation choice is not actual later reuse");
        // Recycled IDs must never match either object identity.
        WTask cloneTask = task("higher", 2, 300, 50, 1000);
        cloneTask.setAllocatedFlag(true); cloneTask.setAllocateVm(reserved);
        higher.setAllocatedFlag(true); higher.setAllocateVm(vm(7, 0, 100, 1));
        equal(0, summary(policy).get("laterReuseTaskVmPairCount"), "Recycled VM ID falsely counted as reuse");
        higher.setAllocateVm(reserved);
        equal(1, summary(policy).get("laterReuseTaskVmPairCount"), "Actual later ready-task allocation was missed");
        equal(1, summary(policy).get("laterReuseTaskVmPairCount"), "Summary calls must not double-count reuse");
        equal(1, summary(policy).get("laterReusePreservedDecisionCount"), "Preservation event reuse was missed");
        Map<?,?> audit = (Map<?,?>) policy.getClass().getMethod("auditSummary").invoke(policy);
        equal(1, audit.get("resourceSwitchAcceptedCount"), "Counterfactual polluted actual switch audit");
        equal(0, audit.get("rejectCostWithoutRiskGainCount"), "Diagnostic replay polluted rejection audit");
    }
    private static void readiness() throws Exception {
        System.setProperty("gpops.mechanism", "true");
        for (String excluded : new String[]{"allocated", "finished", "future", "parent", "arriving", "no-fit", "lower-pressure"}) {
            GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant("full");
            WTask selected = task("chosen", 1, 100, 1000, 1000);
            WTask ready = task("ready", 2, 300, 50, 1000);
            WTask other = task("other", 3, 300, 50, 1000);
            if (excluded.equals("allocated")) other.setAllocatedFlag(true);
            if (excluded.equals("finished")) other.setFinishFlag(true);
            if (excluded.equals("future")) other.setEarliestStartTime(101);
            if (excluded.equals("arriving")) other.setWorkflowArrival(101);
            if (excluded.equals("parent")) other.getParentTaskList().add(new ConstraintWTask(task("parent", 3, 1, 500, 1000), 0));
            if (excluded.equals("no-fit")) other.setExecutionTimeWithConfidency(3501);
            if (excluded.equals("lower-pressure")) {
                other.setSubDeadLine(2000); other.setWorkFlowDeadline(2000); other.setExecutionTimeWithConfidency(100);
            }
            SaaSVm reserved = vm(7, 0, 100, 1), used = vm(8, -3300, 100, 1);
            TaskCandidateView selectedView = selectTask(policy, selected, ready, other);
            ResourceSelection result = policy.selectResource(selectedView,
                new VmCandidateSet(Arrays.asList(existing(0, reserved, 200, 1), existing(1, used, 200, 2))), null);
            check(result.getSelectedCandidate().getTargetVm() == used, "Readiness fixture lost original resource change");
            equal(1, summary(policy).get("readyHigherPressureTaskVmPairDenominator"),
                "Non-ready or non-fitting task entered the original demand snapshot: " + excluded);
            other.setAllocatedFlag(true); other.setAllocateVm(reserved);
            equal(0, summary(policy).get("laterReuseTaskVmPairCount"), "Excluded demand falsely counted later reuse: " + excluded);
            ready.setAllocatedFlag(true); ready.setAllocateVm(reserved);
            equal(1, summary(policy).get("laterReuseTaskVmPairCount"), "Original ready task reuse lost: " + excluded);
            // A new policy must never inherit another run's saved object identities.
            equal(0, summary(GlobalPotentialSchedulingPolicy.forVariant("full")).get("laterReuseTaskVmPairCount"), "Mechanism state leaked across policies");
        }
    }
    private static void equivalence() throws Exception {
        Random random = new Random(91823);
        for (String variant : new String[]{"full", "flow-boundary-only", "flow-boundary-admission",
                "flow-without-admission", "cost-gate-relaxed", "resource-4-x15", "joint-mixed", "strict"}) {
            System.setProperty("gpops.mechanism", "false");
            GlobalPotentialSchedulingPolicy off = variant.equals("strict") ? new GlobalPotentialSchedulingPolicy()
                : GlobalPotentialSchedulingPolicy.forVariant(variant);
            System.setProperty("gpops.mechanism", "true");
            GlobalPotentialSchedulingPolicy on = variant.equals("strict") ? new GlobalPotentialSchedulingPolicy()
                : GlobalPotentialSchedulingPolicy.forVariant(variant);
            for (int decision = 0; decision < 40; decision++) {
                WTask a = task("a" + decision, decision * 2, 50 + random.nextInt(400), 200 + random.nextInt(800), 500 + random.nextInt(800));
                WTask b = task("b" + decision, decision * 2 + 1, 50 + random.nextInt(400), 200 + random.nextInt(800), 500 + random.nextInt(800));
                TaskCandidateView offTask = selectTask(off, a, b), onTask = selectTask(on, a, b);
                check(offTask.getTask() == onTask.getTask(), "Diagnostic flag changed task choice: " + variant);
                VmCandidateView[] options = new VmCandidateView[5];
                for (int i = 0; i < options.length; i++) {
                    int planned = 100 + random.nextInt(3900);
                    options[i] = existing(i, vm(i, i % 2 == 0 ? 0 : -3300, planned, .1 * (i + 1)),
                        planned + 100 + random.nextInt(800), random.nextInt(3));
                }
                VmCandidateSet pool = new VmCandidateSet(Arrays.asList(options));
                check(off.selectResource(offTask, pool, null).getSelectedCandidate()
                        == on.selectResource(onTask, pool, null).getSelectedCandidate(),
                    "Diagnostic flag changed resource choice: " + variant);
                check(off.auditSummary().equals(on.auditSummary()), "Diagnostic replay changed actual audit: " + variant);
            }
            equal(40, summary(on).get("resourceDecisionDenominator"), "Missing enabled resource decisions");
            equal(0, summary(off).get("resourceDecisionDenominator"), "Disabled diagnostics collected samples");
        }
    }
    private static void costNormalization() throws Exception {
        WTask task = task("uncapped-cost", 1, 100, 20000, 20000);
        VmCandidateView reference = existing(0, vm(0, 0, 100, .5), 4000, 0);
        // Same finish/risk/reuse terms contribute -.8016666666666666 to each score.
        // Fixed positive reference cost .5 yields cost terms 2, 4, and 8.
        double[] costs = {1, 2, 4}, scores = {1.1983333333333333, 3.1983333333333333, 7.198333333333333};
        for (int i = 0; i < costs.length; i++) {
            GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant("cost-gate-relaxed");
            near(scores[i], potential(policy, selectTask(policy, task), existing(1, vm(1, 0, 100, costs[i]), 4000, 2), reference),
                "Costs above one must not saturate or change their own normalization denominator");
        }
        // Zero committed reference cost uses exactly one cheapest VM billing-period price .044.
        VmCandidateView zeroReference = existing(0, vm(0, 0, 5000, 1), 4000, 0);
        for (int i = 1; i <= 2; i++) {
            GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant("cost-gate-relaxed");
            near(i - .8016666666666666,
                potential(policy, selectTask(policy, task), existing(1, vm(1, 0, 100, .044 * i), 4000, 2), zeroReference),
                "Zero-reference physical monetary unit");
        }
        GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant("cost-gate-relaxed");
        near(1.1983333333333333, potential(policy, selectTask(policy, task),
            existing(1, vm(1, 0, 100, .044), 4000, 2), existing(0, vm(0, 0, 100, .022), 4000, 0)),
            "Positive reference below fallback must retain its exact reference scale");
    }
    public static void main(String[] args) throws Exception {
        StaticfinalTags.currentTime = 100;
        StaticfinalTags.VmSlot = 3600;
        if (args[0].equals("variants")) variants();
        else if (args[0].equals("boundary")) boundary();
        else if (args[0].equals("boundary-audit")) boundaryAudit();
        else if (args[0].equals("admission")) admission();
        else if (args[0].equals("mechanism-on")) mechanism(true);
        else if (args[0].equals("mechanism-off")) mechanism(false);
        else if (args[0].equals("readiness")) readiness();
        else if (args[0].equals("equivalence")) equivalence();
        else if (args[0].equals("cost-normalization")) costNormalization();
        else throw new IllegalArgumentException(args[0]);
        System.out.println("PASS " + args[0]);
    }
}
