# Scheduling quantities

Candidate resource evaluation uses the VM's predicted start and finish times,
the incremental committed rental cost, and estimates of deadline risk. The
[candidate builder](../src/main/java/ScheduleAgorithm/CandidateVmSetBuilder.java)
admits an existing VM to the candidate pool when its waiting slot is empty and
the selected task is predicted to finish by its subdeadline. New-VM options
are represented for each supported type.

The [cost estimator](../src/main/java/ScheduleAgorithm/CommittedIncrementalCostEstimator.java)
charges for added billing periods. The
[opportunity index](../src/main/java/ScheduleAgorithm/OpportunityDemandIndex.java)
computes the pressure-gap sum for higher-pressure ready tasks with estimated
durations that fit the residual paid interval. The
[GPOPS policy](../src/main/java/ScheduleAgorithm/GlobalPotentialSchedulingPolicy.java)
uses these quantities with the deadline and successor-path risks when comparing
candidates against the fixed resource reference.
