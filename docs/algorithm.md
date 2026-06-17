# GPOPS Algorithm

## Problem Definition

We consider online multi-workflow DAG scheduling in an IaaS cloud.  Workflows
arrive dynamically, each workflow has a deadline, and tasks must be mapped to
heterogeneous virtual machines under billing-slot costs.  The scheduler cannot
use future workflow arrivals or post-run outcomes.

## Input and Output

Input at each online decision point:

- currently ready DAG tasks
- active VM states
- workflow deadlines and subdeadline pressure
- billing slot state
- task execution and transfer estimates

Output:

- one online task-resource scheduling decision.

## GPOPS Stages

1. **Workflow/task potential initialization**: compute task-side urgency and
   downstream risk from deadline pressure, positive tail risk, and critical
   successor structure.
2. **Task priority by risk potential**: prefer tasks whose delay increases
   workflow-level positive violation risk.
3. **Bounded VM candidate pool**: consider a compact set of existing and new VM
   categories rather than enumerating every task-VM pair globally.
4. **Resource scoring by global potential**: score candidates with committed
   incremental cost, paid residual reuse, finish risk, and resource opportunity
   cost.
5. **Feedback/update**: after an action is applied, VM and workflow state update
   and the next online decision recomputes the potential.

## Complexity

Let `R` be the number of ready tasks and `M` be the number of candidate VMs after
bounded filtering.  GPOPS is implemented as a two-stage approximation:

```text
O(R) task-potential scan + O(M) resource-potential scan for the selected task
```

It is not a full `O(R*M)` ready-task by VM joint enumeration policy in this
version.

## Claim Boundary

GPOPS is an online scheduler.  It does not run PACM, HEPGA, PPO, Transformer, or
future-aware rollout policies at runtime.
