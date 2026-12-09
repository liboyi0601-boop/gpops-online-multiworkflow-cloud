package ScheduleAgorithm;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import share.StaticfinalTags;
import vmInfo.SaaSVm;
import workflow.*;

/** End-to-end diagnostics: actual arrival and completion events, with trace counts checked per dispatch. */
public final class DriverDiagnosticsRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    private static WTask task(String id, int flow, int duration) {
        WTask task = new WTask(id, flow, duration);
        task.setRealBaseExecutionTime(duration);
        return task;
    }
    private static void edge(WTask parent, WTask child) {
        parent.getSuccessorTaskList().add(new ConstraintWTask(child, 0));
        child.getParentTaskList().add(new ConstraintWTask(parent, 0));
    }
    private static List<Workflow> workload() {
        WTask a = task("a", 0, 100), b = task("b", 0, 150);
        WTask join = task("join", 0, 50), tail = task("tail", 0, 60);
        edge(a, join); edge(b, join); edge(join, tail);
        Workflow first = new Workflow(0, "diamond", 0, 260, 2600);
        first.setTaskList(Arrays.asList(a, b, join, tail));
        WTask c = task("c", 1, 80), d = task("d", 1, 100);
        edge(c, d);
        Workflow second = new Workflow(1, "later-chain", 25, 180, 1825);
        second.setTaskList(Arrays.asList(c, d));
        return Arrays.asList(first, second);
    }
    private static List<long[]> readTrace(Path path) throws IOException {
        List<long[]> rows = new ArrayList<long[]>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(path)), StandardCharsets.UTF_8))) {
            check("latencyNs,readyCount,vmOptions,filteredOptions".equals(in.readLine()), "Trace header changed");
            String line;
            while ((line = in.readLine()) != null) {
                String[] fields = line.split(",");
                long[] row = new long[fields.length];
                for (int i = 0; i < fields.length; i++) row[i] = Long.parseLong(fields[i]);
                rows.add(row);
            }
        }
        return rows;
    }
    public static void main(String[] args) throws Exception {
        String method = args[0];
        StaticfinalTags.currentTime = -1;
        StaticfinalTags.standardDeviation = 0.2;
        StaticfinalTags.VarDeviation = 1.0;
        List<Workflow> flows = workload();
        Path directory = Files.createTempDirectory("gpops-driver-profile-");
        System.setProperty("gpops.profileDir", directory.toString());
        RunDiagnostics.reset(method);
        if (method.equals("smwdsa")) {
            String_parallel_scheduling driver = new String_parallel_scheduling();
            driver.getWorkflowList().addAll(flows);
            driver.ScheduleWorkflow_By_String_parallel(new BufferedWriter(new StringWriter()));
        } else {
            HierarchicalSchedulingPolicy policy = null;
            if (method.equals("gpops")) policy = GlobalPotentialSchedulingPolicy.forVariant("full");
            else if (method.equals("rmws")) policy = new RmwsStyleSchedulingPolicy();
            else if (method.equals("rmws-published")) policy = new RmwsSchedulingPolicy(311L, 0.2);
            PolicyEnabledNosfAlgorithms driver = new PolicyEnabledNosfAlgorithms(
                new NoOpSchedulingTraceRecorder(), null, policy);
            driver.getWorkflowList().addAll(flows);
            driver.ScheduleWorkflow_By_NOSF();
        }
        Map<String,Object> summary = RunDiagnostics.summary();
        Map<String,Object> metrics = UnifiedRunMetrics.evaluate(flows);
        check(((Number)metrics.get("finishedTaskCount")).intValue() == 6,
            "Common terminal evaluator must accept every actual driver dispatch");
        check(((Number)metrics.get("resourceUtilization")).doubleValue() <= 1.0,
            "Common terminal evaluator found more busy time than VM lifetime");
        RunDiagnostics.close();
        List<long[]> rows = readTrace(directory.resolve(method + "-decisions.csv.gz"));
        check(((Number)summary.get("decisionCount")).intValue() == 6,
            method + " must record each of the six actual dispatches: " + summary);
        check(rows.size() == 6, "Trace sample count must equal dispatch count");
        check(((Number)summary.get("preprocessingNanos")).longValue() > 0, "Actual preprocessing was not timed");
        check(((Number)summary.get("decisionNanos")).longValue() > 0, "Actual decisions were not timed");
        check(((Number)summary.get("scheduleNanos")).longValue() ==
            ((Number)summary.get("preprocessingNanos")).longValue() +
            ((Number)summary.get("decisionNanos")).longValue(), "Cumulative scopes must add without overlap");
        // First batch has two independent roots. Only one remains after the first dispatch.
        check(rows.get(0)[1] == 2 && rows.get(1)[1] == 1, "Ready count is a per-decision state, not batch size");
        check(rows.get(0)[2] == 7 && rows.get(1)[2] == 8,
            "All-option count must be active VMs BEFORE dispatch plus seven types");
        check(rows.get(0)[3] == 7, "Initial dispatch must evaluate seven new VM types");
        check(rows.get(1)[3] == (method.equals("smwdsa") ? 1 : 8),
            "Filtered count must describe the actual method-specific candidate pool");
        long sum = 0;
        for (long[] row : rows) {
            check(row[0] > 0, "Each decision needs a positive nanosecond observation");
            check(row[1] >= 1 && row[2] >= 7 && row[3] >= 1 && row[3] <= row[2], "Invalid candidate counts");
            sum += row[0];
        }
        check(sum == ((Number)summary.get("decisionNanos")).longValue(), "Trace time disagrees with summary");
        for (Workflow flow : flows) for (WTask task : flow.getTaskList()) {
            check(task.getAllocatedFlag() && task.getFinishFlag(), "Instrumentation disturbed task completion");
            SaaSVm vm = task.getAllocateVm();
            // SaaSVm.startWorkTime already includes the 97-second startup delay.
            check(vm != null && task.getRealStartTime() >= vm.getVmStartWorkTime(),
                "Dispatch violates physical startup");
            for (ConstraintWTask parent : task.getParentTaskList())
                check(task.getRealStartTime() >= parent.getWTask().getRealFinishTime(), "Precedence violated");
        }
        System.out.println("PASS driver diagnostics " + method + " " + summary);
        Files.delete(directory.resolve(method + "-decisions.csv.gz"));
        Files.delete(directory);
    }
}
