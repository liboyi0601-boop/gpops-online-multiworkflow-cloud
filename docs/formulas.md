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
remaining downstream path:

```text
scp(i) = runtime(i) + max_{j in succ(i)} (transfer(i,j) + scp(j))
```

## Positive Deadline Risk

Positive deadline risk does not let early completion cancel late completion:

```text
positiveRisk(w) = max(0, estimatedFinish(w) - deadline(w)) / deadline(w)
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

The implemented resource score combines lower-is-better risk/cost terms and
higher-is-better reuse terms:

```text
G(t,v) =
  - committedIncrementalCost
  - positiveDeadlineRisk
  - successorCriticalPathRisk
  - resourceOpportunityCost
  + paidResidualReuseReward
```

Weights are encoded in `GlobalPotentialSchedulingPolicy`.

## Metrics

```text
PositiveTimeViolation = mean_w max(0, finish(w)-deadline(w)) / deadline(w)
TimeViolation        = signed paper-aligned violation ratio
CountViolation       = missedDeadlineWorkflowCount / workflowCount
SuccessRate          = 1 - CountViolation
ResourceUtilization  = VM active execution time / VM rented time
```

`PositiveTimeViolation` is the primary hard-deadline severity metric.
