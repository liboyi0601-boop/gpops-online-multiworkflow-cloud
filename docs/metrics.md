# Metrics

Primary table metrics:

- total rental cost
- resource utilization
- PositiveTimeViolation
- CountViolation
- SuccessRate
- runtime / scheduling time

Auxiliary paper-aligned signed metrics:

- TimeViolation
- DeadlineDeviation

Pareto labels:

```text
dominancePass =
  costDelta <= 0 &&
  positiveTimeViolationDelta <= 0 &&
  countViolationDelta <= 0 &&
  successRateDelta >= 0

costDeadlineParetoPass =
  costDelta <= 0 &&
  countViolationDelta <= 0 &&
  successRateDelta >= 0 &&
  positiveTimeViolationDelta <= 0.005

deadlineSafetyPass =
  countViolationDelta <= 0 &&
  successRateDelta >= 0 &&
  positiveTimeViolationDelta <= 0

signedOnlyRegression =
  timeViolationDelta > 0 &&
  positiveTimeViolationDelta <= 0 &&
  countViolationDelta <= 0 &&
  successRateDelta >= 0

trueFailure =
  countViolationDelta > 0 || successRateDelta < 0
```
