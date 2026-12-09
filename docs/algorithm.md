# GPOPS in the public simulator

Scientific workflows arrive online as directed acyclic graphs. Each workflow
has a deadline, and its tasks share a pool of heterogeneous virtual machines
(VMs). The scheduler uses the current ready queue, VM state, deadlines, and
estimates for execution and data transfer.

## One scheduling decision

1. **Select a ready task.** Start from the NOSF reference task and compare
   eligible alternatives using task-side deadline and downstream risk.
2. **Construct a VM reference for that task.** The simulator builds VM
   candidates from eligible existing VMs and the available new-VM types. The
   NOSF rule selects the starting VM assignment.
3. **Evaluate alternative VMs.** The main GPOPS mode scans the candidates for
   the selected task, applies the admission checks, and compares the resource
   scores. The score accounts for committed billing cost, deadline and
   successor-path risks, contention for paid capacity, and residual-slot reuse.
4. **Dispatch and update.** Applying the chosen assignment updates the simulator
   state for the next decision.

The [candidate builder](../src/main/java/ScheduleAgorithm/CandidateVmSetBuilder.java)
contains the existing-VM eligibility checks. The
[scheduling policy](../src/main/java/ScheduleAgorithm/GlobalPotentialSchedulingPolicy.java)
implements task selection, VM admission, and resource scoring. See the
[formula notes](formulas.md) for the individual terms.

## Cost of a decision

Task selection scans the ready queue. VM selection scans the candidates for the
one selected task. Computing the opportunity term for an existing VM with paid
capacity can itself inspect other ready tasks, so scoring cost depends on both
the number of candidates and the size of the ready queue. The strict diagnostic
mode uses a bounded VM candidate pool.

The public runner labels the main GPOPS mode
`global-potential-42a-pareto-v1`. Use the [baseline guide](baselines.md) for the
other method keys.
