# Formulas and Metrics

## Committed Incremental Billing Cost

For a candidate VM assignment:

```text
incrementalCost = committedCostAfterAssignment - committedCostBeforeAssignment
```

The estimator records:

- `committedBillingBoundary`
- `paidResidual`
- `fitsPaidResidual`
- `extendsBillingEnd`
- `incrementalCost`

## Successor Critical Path

For task `i`, the successor critical-path proxy is the longest estimated
remaining downstream path after `i`:

```text
scp(i) = max_{j in succ(i)} (transfer(i,j) + runtime(j) + scp(j))
```

## Positive Deadline Risk

Positive deadline risk does not let early completion cancel late completion:

```text
positiveRisk(w) =
  max(0, estimatedFinish(w) - deadline(w))
  / max(1, deadline(w) - arrival(w))
```

## Resource Opportunity Cost

Opportunity cost penalizes using a VM in a way that destroys useful paid
residual or blocks a better future fit:

```text
opportunityCost = residualLoss + futureFitPenalty + billingExtensionPenalty
```

## Paid Residual Reuse Reward

```text
reuseReward = 1 if candidate fits within paid residual time, otherwise 0
```

The actual implementation uses a bounded continuous score rather than a binary
only reward.

## Global Potential

The implemented resource score is a lower-is-better potential.  Cost, deadline
risk, critical-path risk, and opportunity cost increase the potential; paid
residual reuse lowers it:

```text
G(t,v) =
  + committedIncrementalCostNorm
  + deadlineShadow * signedWorkflowDeadlineRisk
  + positiveWorkflowDeadlineRisk
  + positiveTailDeadlineRisk
  + successorCriticalPathRisk
  + resourceOpportunityCost
  - paidResidualReuseReward
```

The selected action minimizes `G(t,v)` among the bounded candidate pool after
the safety shield.  Ablation variants in `run_ablation.sh` set one component
weight to zero while preserving the same runner and metric pipeline.

## Metrics

```text
PositiveTimeViolation = mean_w max(0, finish(w)-deadline(w)) / max(1, deadline(w)-arrival(w))
TimeViolation        = signed paper-aligned violation ratio
CountViolation       = missedDeadlineWorkflowCount / workflowCount
SuccessRate          = 1 - CountViolation
ResourceUtilization  = VM active execution time / VM rented time
```

`PositiveTimeViolation` is the primary hard-deadline severity metric.
