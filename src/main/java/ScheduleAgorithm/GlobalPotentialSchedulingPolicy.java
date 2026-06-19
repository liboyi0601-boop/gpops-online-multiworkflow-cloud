package ScheduleAgorithm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import share.StaticfinalTags;
import workflow.ConstraintWTask;
import workflow.WTask;

public final class GlobalPotentialSchedulingPolicy implements HierarchicalSchedulingPolicy, LightweightSchedulingPolicy
{
	private static final double TASK_SWITCH_MARGIN = 0.10;
	private static final double RESOURCE_POTENTIAL_MARGIN = 0.015;
	private static final double MIN_COMMITTED_SAVING_RATIO = 0.15;
	private static final int MAX_STRICT_POOL_SIZE = 8;
	private static final double EPSILON = 1e-9;

	public enum Mode
	{
		STRICT,
		PARETO_V1
	}

	private final Mode mode;
	private final ComponentWeights weights;
	private final NosfBaselinePolicy nosfReference;
	private final Audit audit;
	private final Map<String, Double> successorCriticalPathCache;
	private List<TaskCandidateView> lastTaskCandidates;

	public GlobalPotentialSchedulingPolicy()
	{
		this(Mode.STRICT);
	}

	public GlobalPotentialSchedulingPolicy(Mode mode)
	{
		this(mode, ComponentWeights.full());
	}

	public GlobalPotentialSchedulingPolicy(Mode mode, ComponentWeights weights)
	{
		this.mode = mode == null ? Mode.STRICT : mode;
		this.weights = weights == null ? ComponentWeights.full() : weights;
		this.nosfReference = new NosfBaselinePolicy();
		this.audit = new Audit();
		this.successorCriticalPathCache = new LinkedHashMap<String, Double>();
		this.lastTaskCandidates = new ArrayList<TaskCandidateView>();
	}

	public boolean requiresSchedulingState()
	{
		return false;
	}

	public TaskSelection selectTask(TaskCandidateSet taskSet, SchedulingState state)
	{
		audit.decisionCount++;
		lastTaskCandidates = taskSet.getCandidates();
		TaskSelection reference = nosfReference.selectTask(taskSet, state);
		TaskScore referenceScore = taskScore(reference.getSelectedCandidate());
		TaskSelection best = reference;
		TaskScore bestScore = referenceScore;

		for(int index = 0; index < taskSet.size(); index++)
		{
			TaskCandidateView candidate = taskSet.get(index);
			if(candidate.getTask().getAllocatedFlag() || candidate.getTask().getFinishFlag())
			{
				continue;
			}
			TaskScore candidateScore = taskScore(candidate);
			if(!passesTaskSwitch(candidate, reference.getSelectedCandidate(), candidateScore, referenceScore))
			{
				continue;
			}
			if(candidateScore.priority > bestScore.priority + EPSILON
					|| (Math.abs(candidateScore.priority - bestScore.priority) <= EPSILON
						&& candidate.getSubDeadline() < best.getSelectedCandidate().getSubDeadline()))
			{
				best = new TaskSelection(index, candidate);
				bestScore = candidateScore;
			}
		}

		if(best.getSelectedIndex() == reference.getSelectedIndex())
		{
			audit.taskReferenceCount++;
		}
		else
		{
			audit.taskSwitchAcceptedCount++;
			audit.taskPriorityGainSum += bestScore.priority - referenceScore.priority;
		}
		audit.taskPrioritySum += bestScore.priority;
		return best;
	}

	public ResourceSelection selectResource(TaskCandidateView selectedTask, VmCandidateSet vmSet, SchedulingState state)
	{
		ResourceSelection reference = nosfReference.selectResource(selectedTask, vmSet, state);
		CandidatePotential referencePotential = potential(selectedTask, reference.getSelectedCandidate(), reference.getSelectedCandidate());
		CandidatePotential bestPotential = referencePotential;
		VmCandidateView bestCandidate = reference.getSelectedCandidate();
		String bestSource = "nosf-reference";
		double bestSavingRatio = 0.0;

		List<CandidateEntry> pool;
		if(mode == Mode.PARETO_V1)
		{
			pool = buildFullCandidatePool(vmSet);
		}
		else
		{
			pool = buildCandidatePool(selectedTask, vmSet, reference.getSelectedCandidate());
		}
		audit.resourceFullCandidateCountSum += vmSet.size();
		audit.maxFullResourceCandidateCount = Math.max(audit.maxFullResourceCandidateCount, vmSet.size());
		audit.prunedCandidateCount += Math.max(0, vmSet.size() - pool.size());
		audit.resourceCandidateCountSum += pool.size();
		audit.maxResourceCandidateCount = Math.max(audit.maxResourceCandidateCount, pool.size());

		for(CandidateEntry entry: pool)
		{
			VmCandidateView candidate = entry.candidate;
			String source = entry.source;
			increment(audit.resourceCandidateSourceCounts, source);
			if(candidate.getCandidateIndex() == reference.getSelectedCandidate().getCandidateIndex())
			{
				continue;
			}
			if(!passesCheapResourcePregate(selectedTask, candidate, reference.getSelectedCandidate(), referencePotential))
			{
				continue;
			}
			CandidatePotential candidatePotential = potential(selectedTask, candidate, reference.getSelectedCandidate());
			if(!(mode == Mode.PARETO_V1
					? passesParetoResourceShield(candidatePotential, referencePotential)
					: passesResourceShield(candidatePotential, referencePotential)))
			{
				continue;
			}
			double candidateSavingRatio = committedSavingRatio(candidatePotential, referencePotential);
			boolean better = mode == Mode.PARETO_V1
					? candidatePotential.globalPotential + RESOURCE_POTENTIAL_MARGIN < bestPotential.globalPotential
					: (candidateSavingRatio > bestSavingRatio + EPSILON
						|| (Math.abs(candidateSavingRatio - bestSavingRatio) <= EPSILON
							&& candidatePotential.globalPotential + RESOURCE_POTENTIAL_MARGIN
								< bestPotential.globalPotential));
			if(better)
			{
				bestPotential = candidatePotential;
				bestCandidate = candidate;
				bestSource = source;
				bestSavingRatio = candidateSavingRatio;
			}
		}

		audit.referencePotentialSum += referencePotential.globalPotential;
		audit.selectedPotentialSum += bestPotential.globalPotential;
		audit.selectedLambdaSum += bestPotential.deadlineShadowPrice;

		if(bestCandidate.getCandidateIndex() == reference.getSelectedCandidate().getCandidateIndex())
		{
			audit.resourceReferenceCount++;
			return reference;
		}

		audit.resourceSwitchAcceptedCount++;
		increment(audit.selectedResourceSourceCounts, bestSource);
		accumulateAccepted(bestCandidate, reference.getSelectedCandidate(), bestPotential, referencePotential);
		return new ResourceSelection(bestCandidate.getCandidateIndex(), bestCandidate);
	}

	private List<CandidateEntry> buildFullCandidatePool(VmCandidateSet vmSet)
	{
		List<CandidateEntry> pool = new ArrayList<CandidateEntry>();
		for(VmCandidateView candidate: vmSet.getCandidates())
		{
			pool.add(new CandidateEntry(candidate, candidate.getCandidateKind() == VmCandidateKind.EXISTING_VM
					? "existing-potential" : "new-vm-potential"));
		}
		return pool;
	}

	private List<CandidateEntry> buildCandidatePool(TaskCandidateView task, VmCandidateSet vmSet,
			VmCandidateView reference)
	{
		List<CandidateEntry> pool = new ArrayList<CandidateEntry>();
		addUnique(pool, reference, "nosf-reference");
		addUnique(pool, bestExisting(vmSet, task, "zero-increment"), "zero-increment-existing");
		addUnique(pool, bestExisting(vmSet, task, "paid-residual"), "paid-residual-fit-existing");
		addUnique(pool, bestExisting(vmSet, task, "earliest-finish"), "earliest-finish-existing");
		addUnique(pool, bestExisting(vmSet, task, "lowest-committed-cost"), "lowest-committed-cost-existing");
		addUnique(pool, bestExisting(vmSet, task, "best-idle-gap"), "best-idle-gap-existing");
		addUnique(pool, bestNewVm(vmSet, true), "cheapest-feasible-new-vm");
		CandidatePotential referencePotential = potential(task, reference, reference);
		if(referencePotential.positiveTailRisk > 0.0 || referencePotential.workflowPositiveRisk > 0.0
				|| referencePotential.countRisk > 0.0)
		{
			addUnique(pool, bestNewVm(vmSet, false), "fastest-risk-new-vm");
		}
		while(pool.size() > MAX_STRICT_POOL_SIZE)
		{
			pool.remove(pool.size() - 1);
		}
		return pool;
	}

	private VmCandidateView bestExisting(VmCandidateSet vmSet, TaskCandidateView task, String criterion)
	{
		VmCandidateView best = null;
		CandidatePotential bestPotential = null;
		for(VmCandidateView candidate: vmSet.getCandidates())
		{
			if(candidate.getCandidateKind() != VmCandidateKind.EXISTING_VM)
			{
				continue;
			}
			CandidatePotential candidatePotential = potential(task, candidate, candidate);
			if("zero-increment".equals(criterion) && candidatePotential.committed.getIncrementalCost() > 0.0)
			{
				continue;
			}
			if("paid-residual".equals(criterion) && !candidatePotential.committed.getFitsPaidResidual())
			{
				continue;
			}
			if(best == null || compareExistingCandidate(candidate, candidatePotential, best, bestPotential,
					criterion) < 0)
			{
				best = candidate;
				bestPotential = candidatePotential;
			}
		}
		return best;
	}

	private int compareExistingCandidate(VmCandidateView left, CandidatePotential leftPotential,
			VmCandidateView right, CandidatePotential rightPotential, String criterion)
	{
		int result;
		if("earliest-finish".equals(criterion))
		{
			result = Integer.compare(left.getEstimatedFinishTimeIfAssigned(), right.getEstimatedFinishTimeIfAssigned());
			if(result != 0) return result;
		}
		else if("lowest-committed-cost".equals(criterion))
		{
			result = Double.compare(leftPotential.committed.getIncrementalCost(),
					rightPotential.committed.getIncrementalCost());
			if(result != 0) return result;
		}
		else if("best-idle-gap".equals(criterion))
		{
			result = Double.compare(right.getIdleGapFitScore(), left.getIdleGapFitScore());
			if(result != 0) return result;
		}
		else if("opportunity-safe".equals(criterion))
		{
			result = Double.compare(leftPotential.opportunityCost, rightPotential.opportunityCost);
			if(result != 0) return result;
			result = Double.compare(leftPotential.positiveTailRisk + leftPotential.workflowPositiveRisk,
					rightPotential.positiveTailRisk + rightPotential.workflowPositiveRisk);
			if(result != 0) return result;
			result = Double.compare(leftPotential.countRisk, rightPotential.countRisk);
			if(result != 0) return result;
		}
		else if("paid-residual".equals(criterion) || "zero-increment".equals(criterion))
		{
			result = Double.compare(rightPotential.committed.getPaidResidualAfter(),
					leftPotential.committed.getPaidResidualAfter());
			if(result != 0) return result;
			result = Integer.compare(left.getEstimatedFinishTimeIfAssigned(), right.getEstimatedFinishTimeIfAssigned());
			if(result != 0) return result;
		}
		result = Double.compare(leftPotential.committed.getIncrementalCost(),
				rightPotential.committed.getIncrementalCost());
		if(result != 0) return result;
		return Integer.compare(left.getCandidateIndex(), right.getCandidateIndex());
	}

	private VmCandidateView bestNewVm(VmCandidateSet vmSet, boolean cheapest)
	{
		VmCandidateView best = null;
		for(VmCandidateView candidate: vmSet.getCandidates())
		{
			if(candidate.getCandidateKind() != VmCandidateKind.LEASE_NEW_VM_TYPE)
			{
				continue;
			}
			if(cheapest && !candidate.getFeasibleUnderSubDeadline())
			{
				continue;
			}
			if(best == null)
			{
				best = candidate;
				continue;
			}
			int result;
			if(cheapest)
			{
				result = Double.compare(candidate.getEstimatedCostIfAssigned(), best.getEstimatedCostIfAssigned());
			}
			else
			{
				result = Integer.compare(candidate.getEstimatedFinishTimeIfAssigned(),
						best.getEstimatedFinishTimeIfAssigned());
			}
			if(result < 0)
			{
				best = candidate;
			}
		}
		return best;
	}

	private void addUnique(List<CandidateEntry> pool, VmCandidateView candidate, String source)
	{
		if(candidate == null)
		{
			return;
		}
		for(CandidateEntry entry: pool)
		{
			if(entry.candidate.getCandidateIndex() == candidate.getCandidateIndex())
			{
				return;
			}
		}
		pool.add(new CandidateEntry(candidate, source));
	}

	public Audit snapshotAudit()
	{
		return audit.copy();
	}

	private boolean passesTaskSwitch(TaskCandidateView candidateTask, TaskCandidateView referenceTask,
			TaskScore candidate, TaskScore reference)
	{
		if(candidate.countRisk > reference.countRisk)
		{
			audit.rejectTaskCountRiskCount++;
			return false;
		}
		if(candidate.positiveRisk >= reference.positiveRisk - 0.03)
		{
			audit.rejectTaskPositiveRiskCount++;
			return false;
		}
		if(candidateTask.getSubDeadline() > referenceTask.getSubDeadline())
		{
			audit.rejectTaskWeakPriorityCount++;
			return false;
		}
		if(candidate.priority < reference.priority + TASK_SWITCH_MARGIN)
		{
			audit.rejectTaskWeakPriorityCount++;
			return false;
		}
		return true;
	}

	private boolean passesCheapResourcePregate(TaskCandidateView task, VmCandidateView candidate,
			VmCandidateView reference, CandidatePotential referencePotential)
	{
		CommittedIncrementalCostEstimator.Estimate candidateEstimate =
				CommittedIncrementalCostEstimator.estimate(task, candidate);
		if(candidateEstimate.getIncrementalCost()
				> referencePotential.committed.getIncrementalCost() + EPSILON)
		{
			audit.rejectCostWithoutRiskGainCount++;
			return false;
		}
		if(candidate.getEstimatedFinishTimeIfAssigned() > reference.getEstimatedFinishTimeIfAssigned())
		{
			audit.rejectTailRiskCount++;
			return false;
		}
		if(candidate.getCandidateKind() == VmCandidateKind.LEASE_NEW_VM_TYPE
				&& referencePotential.countRisk <= 0.0
				&& referencePotential.positiveTailRisk <= 0.0
				&& referencePotential.workflowPositiveRisk <= 0.0)
		{
			audit.rejectCostWithoutRiskGainCount++;
			return false;
		}
		return true;
	}

	private boolean passesResourceShield(CandidatePotential candidate, CandidatePotential reference)
	{
		if(candidate.bootInfeasible && !reference.bootInfeasible)
		{
			audit.rejectBootInfeasibleCount++;
			return false;
		}
		if(candidate.countRisk > reference.countRisk + EPSILON)
		{
			audit.rejectCountRiskCount++;
			return false;
		}
		if(candidate.positiveTailRisk > reference.positiveTailRisk + EPSILON)
		{
			audit.rejectTailRiskCount++;
			return false;
		}
		if(candidate.workflowPositiveRisk > reference.workflowPositiveRisk + EPSILON)
		{
			audit.rejectWorkflowTailRiskCount++;
			return false;
		}
		if(candidate.criticalPathRisk > reference.criticalPathRisk + EPSILON)
		{
			audit.rejectWorkflowTailRiskCount++;
			return false;
		}
		if(candidate.finishTime > reference.finishTime)
		{
			audit.rejectTailRiskCount++;
			return false;
		}
		if(candidate.slackAfter < reference.slackAfter)
		{
			audit.rejectSlackConsumptionCount++;
			return false;
		}
		if(candidate.committed.getIncrementalCost() > reference.committed.getIncrementalCost() + EPSILON)
		{
			audit.rejectCostWithoutRiskGainCount++;
			return false;
		}
		if(committedSavingRatio(candidate, reference) < MIN_COMMITTED_SAVING_RATIO)
		{
			audit.rejectWeakCommittedSavingCount++;
			return false;
		}
		return true;
	}

	private boolean passesParetoResourceShield(CandidatePotential candidate, CandidatePotential reference)
	{
		if(candidate.bootInfeasible && !reference.bootInfeasible)
		{
			audit.rejectBootInfeasibleCount++;
			return false;
		}
		if(candidate.countRisk > reference.countRisk + EPSILON)
		{
			audit.rejectCountRiskCount++;
			return false;
		}
		if(candidate.positiveTailRisk > reference.positiveTailRisk + EPSILON)
		{
			audit.rejectTailRiskCount++;
			return false;
		}
		if(candidate.workflowPositiveRisk > reference.workflowPositiveRisk + EPSILON)
		{
			audit.rejectWorkflowTailRiskCount++;
			return false;
		}
		if(candidate.criticalPathRisk > reference.criticalPathRisk + EPSILON)
		{
			audit.rejectWorkflowTailRiskCount++;
			return false;
		}
		if(candidate.finishTime > reference.finishTime)
		{
			audit.rejectTailRiskCount++;
			return false;
		}
		if(candidate.committed.getIncrementalCost() > reference.committed.getIncrementalCost() + EPSILON)
		{
			audit.rejectCostWithoutRiskGainCount++;
			return false;
		}
		return true;
	}

	private double committedSavingRatio(CandidatePotential candidate, CandidatePotential reference)
	{
		return (reference.committed.getIncrementalCost() - candidate.committed.getIncrementalCost())
				/ Math.max(1.0, reference.committed.getIncrementalCost());
	}

	private TaskScore taskScore(TaskCandidateView task)
	{
		WTask wTask = task.getTask();
		double workflowWindow = Math.max(1.0, wTask.getWorkFlowDeadline() - wTask.getWorkFlowArrival());
		double subWindow = Math.max(1.0, task.getSubDeadline() - StaticfinalTags.currentTime);
		double taskFinish = Math.max(StaticfinalTags.currentTime, task.getEarliestStartTime())
				+ Math.max(1, wTask.getExecutionTimeWithConfidency());
		double signedSubRisk = (taskFinish - task.getSubDeadline()) / subWindow;
		double positiveSubRisk = Math.max(0.0, signedSubRisk);
		double successorCriticalPath = successorCriticalPath(wTask);
		double workflowRisk = Math.max(0.0, taskFinish + successorCriticalPath - wTask.getWorkFlowDeadline())
				/ workflowWindow;
		double countRisk = (positiveSubRisk > 0.0 || workflowRisk > 0.0) ? 1.0 : 0.0;
		double criticality = Math.min(2.0, successorCriticalPath / workflowWindow);
		double successorAmplification = Math.min(1.0, wTask.getSuccessorTaskList().size() / 8.0);
		double dataPressure = dataTransferPressure(wTask, workflowWindow);
		double slackReward = Math.max(0.0, task.getSubDeadline() - taskFinish) / subWindow;
		double priority = (2.2 * positiveSubRisk)
				+ (2.8 * workflowRisk)
				+ (0.9 * criticality)
				+ (0.35 * successorAmplification)
				+ (0.20 * dataPressure)
				- (0.08 * slackReward);
		return new TaskScore(priority, positiveSubRisk + workflowRisk, countRisk);
	}

	private CandidatePotential potential(TaskCandidateView task, VmCandidateView candidate, VmCandidateView reference)
	{
		WTask wTask = task.getTask();
		double workflowWindow = Math.max(1.0, wTask.getWorkFlowDeadline() - wTask.getWorkFlowArrival());
		double subWindow = Math.max(1.0, task.getSubDeadline() - StaticfinalTags.currentTime);
		double successorCriticalPath = successorCriticalPath(wTask);
		double signedWorkflowRisk = (candidate.getEstimatedFinishTimeIfAssigned() + successorCriticalPath
				- wTask.getWorkFlowDeadline()) / workflowWindow;
		double workflowPositiveRisk = Math.max(0.0, signedWorkflowRisk);
		double positiveTailRisk = Math.max(0.0, candidate.getEstimatedFinishTimeIfAssigned() - task.getSubDeadline())
				/ subWindow;
		double countRisk = (positiveTailRisk > 0.0 || workflowPositiveRisk > 0.0) ? 1.0 : 0.0;
		double criticalPathRisk = Math.max(0.0, candidate.getEstimatedFinishTimeIfAssigned()
				+ successorCriticalPath - task.getSubDeadline()) / subWindow;
		CommittedIncrementalCostEstimator.Estimate committed =
				CommittedIncrementalCostEstimator.estimate(task, candidate);
		CommittedIncrementalCostEstimator.Estimate referenceCommitted =
				CommittedIncrementalCostEstimator.estimate(task, reference);
		double referenceWorkflowPositiveRisk = Math.max(0.0,
				(reference.getEstimatedFinishTimeIfAssigned() + successorCriticalPath
					- wTask.getWorkFlowDeadline()) / workflowWindow);
		double referenceCriticalPathRisk = Math.max(0.0, reference.getEstimatedFinishTimeIfAssigned()
				+ successorCriticalPath - task.getSubDeadline()) / subWindow;
		double costNorm = committed.getIncrementalCost()
				/ Math.max(1.0, Math.max(referenceCommitted.getIncrementalCost(), committed.getIncrementalCost()));
		double referenceRisk = Math.max(0.0, (reference.getEstimatedFinishTimeIfAssigned() + successorCriticalPath
				- wTask.getWorkFlowDeadline()) / workflowWindow);
		double deadlineShadow = 0.85 + 2.4 * Math.max(workflowPositiveRisk, referenceRisk)
				+ 0.35 * Math.min(2.0, lastTaskCandidates.size() / 6.0);
		double opportunityCost = resourceOpportunityCost(task, candidate, committed);
		double reuseReward = weights.conditionalPaidResidualReuse
				? conditionalReuseReward(candidate, committed, referenceCommitted, opportunityCost,
					workflowPositiveRisk, criticalPathRisk, referenceWorkflowPositiveRisk,
					referenceCriticalPathRisk)
				: reuseReward(candidate, committed);
		boolean bootInfeasible = candidate.getCandidateKind() == VmCandidateKind.LEASE_NEW_VM_TYPE
				&& StaticfinalTags.currentTime + StaticfinalTags.createVmTime
					+ wTask.getExecutionTimeWithConfidency() > task.getSubDeadline();
		double globalPotential = weights.committedCostWeight * costNorm
				+ weights.signedDeadlineRiskWeight * deadlineShadow * signedWorkflowRisk
				+ weights.positiveDeadlineRiskWeight * (deadlineShadow + 1.0) * workflowPositiveRisk
				+ weights.positiveDeadlineRiskWeight * 0.8 * positiveTailRisk
				+ weights.successorCriticalPathWeight * 0.6 * criticalPathRisk
				+ weights.resourceOpportunityCostWeight * 0.35 * opportunityCost
				- weights.paidResidualReuseRewardWeight * weights.paidResidualReuseRewardScale * reuseReward;
		double slackAfter = task.getSubDeadline() - candidate.getEstimatedFinishTimeIfAssigned();
		return new CandidatePotential(candidate.getEstimatedFinishTimeIfAssigned(), positiveTailRisk,
				workflowPositiveRisk, countRisk, criticalPathRisk, opportunityCost, reuseReward, deadlineShadow,
				globalPotential, slackAfter, bootInfeasible, committed);
	}

	private double resourceOpportunityCost(TaskCandidateView selectedTask, VmCandidateView candidate,
			CommittedIncrementalCostEstimator.Estimate committed)
	{
		if(candidate.getCandidateKind() != VmCandidateKind.EXISTING_VM || !committed.getFitsPaidResidual())
		{
			return 0.0;
		}
		double selectedPriority = taskScore(selectedTask).priority;
		double pressure = 0.0;
		for(TaskCandidateView other: lastTaskCandidates)
		{
			if(other.getTask() == selectedTask.getTask())
			{
				continue;
			}
			TaskScore otherScore = taskScore(other);
			if(otherScore.priority <= selectedPriority)
			{
				continue;
			}
			if(other.getTask().getExecutionTimeWithConfidency() <= committed.getPaidResidualBefore())
			{
				pressure += Math.min(1.0, otherScore.priority - selectedPriority);
			}
		}
		return Math.min(2.0, pressure);
	}

	private double reuseReward(VmCandidateView candidate, CommittedIncrementalCostEstimator.Estimate committed)
	{
		double residualReward = committed.getFitsPaidResidual()
				? Math.min(1.0, committed.getPaidResidualAfter() / Math.max(1.0, StaticfinalTags.VmSlot))
				: 0.0;
		double idleGapReward = Math.max(0.0, Math.min(1.0, candidate.getIdleGapFitScore()));
		double existingVmReward = candidate.getCandidateKind() == VmCandidateKind.EXISTING_VM ? 0.15 : 0.0;
		return residualReward + idleGapReward + existingVmReward;
	}

	private double conditionalReuseReward(VmCandidateView candidate,
			CommittedIncrementalCostEstimator.Estimate committed,
			CommittedIncrementalCostEstimator.Estimate referenceCommitted,
			double opportunityCost, double workflowPositiveRisk, double criticalPathRisk,
			double referenceWorkflowPositiveRisk, double referenceCriticalPathRisk)
	{
		double baseReward = reuseReward(candidate, committed);
		if(baseReward <= 0.0)
		{
			return 0.0;
		}
		boolean riskNoWorse = workflowPositiveRisk <= referenceWorkflowPositiveRisk + EPSILON
				&& criticalPathRisk <= referenceCriticalPathRisk + EPSILON;
		boolean opportunityLow = opportunityCost <= 0.25 + EPSILON;
		boolean committedCostReduced = committed.getIncrementalCost()
				< referenceCommitted.getIncrementalCost() - EPSILON;
		if(riskNoWorse && opportunityLow && committedCostReduced)
		{
			return baseReward;
		}
		return 0.0;
	}

	private double successorCriticalPath(WTask task)
	{
		return successorCriticalPath(task, successorCriticalPathCache);
	}

	private double successorCriticalPath(WTask task, Map<String, Double> memo)
	{
		String key = task.getTaskWorkFlowId() + ":" + task.getTaskId();
		Double cached = memo.get(key);
		if(cached != null)
		{
			return cached.doubleValue();
		}
		double best = 0.0;
		for(ConstraintWTask successor: task.getSuccessorTaskList())
		{
			WTask next = successor.getWTask();
			double transfer = successor.getDataSize() / Math.max(1.0, StaticfinalTags.bandwidth);
			double value = transfer + Math.max(1, next.getExecutionTimeWithConfidency())
					+ successorCriticalPath(next, memo);
			if(value > best)
			{
				best = value;
			}
		}
		memo.put(key, Double.valueOf(best));
		return best;
	}

	private double dataTransferPressure(WTask task, double workflowWindow)
	{
		double total = 0.0;
		for(ConstraintWTask successor: task.getSuccessorTaskList())
		{
			total += successor.getDataSize() / Math.max(1.0, StaticfinalTags.bandwidth);
		}
		return Math.min(1.0, total / Math.max(1.0, workflowWindow));
	}

	private void accumulateAccepted(VmCandidateView candidate, VmCandidateView reference,
			CandidatePotential candidatePotential, CandidatePotential referencePotential)
	{
		if(candidate.getCandidateKind() == VmCandidateKind.EXISTING_VM)
		{
			audit.acceptedExistingVmCount++;
			if(candidatePotential.committed.getIncrementalCost() == 0.0)
			{
				audit.acceptedExistingZeroIncrementCount++;
			}
			if(candidatePotential.committed.getFitsPaidResidual())
			{
				audit.acceptedPaidResidualFitCount++;
			}
		}
		else
		{
			audit.acceptedNewVmCount++;
		}
		audit.acceptedCostDeltaSum += candidatePotential.committed.getIncrementalCost()
				- referencePotential.committed.getIncrementalCost();
		audit.acceptedPotentialGainSum += referencePotential.globalPotential - candidatePotential.globalPotential;
		if(candidatePotential.committed.getIncrementalCost()
				> referencePotential.committed.getIncrementalCost() + EPSILON)
		{
			audit.trueCostIncreaseAcceptedCount++;
		}
	}

	private static void increment(Map<String, Integer> counts, String key)
	{
		Integer count = counts.get(key);
		counts.put(key, Integer.valueOf(count == null ? 1 : count.intValue() + 1));
	}

	private static final class TaskScore
	{
		private final double priority;
		private final double positiveRisk;
		private final double countRisk;

		private TaskScore(double priority, double positiveRisk, double countRisk)
		{
			this.priority = priority;
			this.positiveRisk = positiveRisk;
			this.countRisk = countRisk;
		}
	}

	private static final class CandidateEntry
	{
		private final VmCandidateView candidate;
		private final String source;

		private CandidateEntry(VmCandidateView candidate, String source)
		{
			this.candidate = candidate;
			this.source = source;
		}
	}

	public static final class ComponentWeights
	{
		private final String variantKey;
		private final double committedCostWeight;
		private final double signedDeadlineRiskWeight;
		private final double positiveDeadlineRiskWeight;
		private final double successorCriticalPathWeight;
		private final double resourceOpportunityCostWeight;
		private final double paidResidualReuseRewardWeight;
		private final double paidResidualReuseRewardScale;
		private final boolean conditionalPaidResidualReuse;

		private ComponentWeights(String variantKey, double committedCostWeight,
				double signedDeadlineRiskWeight, double positiveDeadlineRiskWeight,
				double successorCriticalPathWeight,
				double resourceOpportunityCostWeight,
				double paidResidualReuseRewardWeight)
		{
			this(variantKey, committedCostWeight, signedDeadlineRiskWeight,
					positiveDeadlineRiskWeight, successorCriticalPathWeight,
					resourceOpportunityCostWeight, paidResidualReuseRewardWeight, 0.50, false);
		}

		private ComponentWeights(String variantKey, double committedCostWeight,
				double signedDeadlineRiskWeight, double positiveDeadlineRiskWeight,
				double successorCriticalPathWeight,
				double resourceOpportunityCostWeight,
				double paidResidualReuseRewardWeight,
				double paidResidualReuseRewardScale, boolean conditionalPaidResidualReuse)
		{
			this.variantKey = variantKey;
			this.committedCostWeight = committedCostWeight;
			this.signedDeadlineRiskWeight = signedDeadlineRiskWeight;
			this.positiveDeadlineRiskWeight = positiveDeadlineRiskWeight;
			this.successorCriticalPathWeight = successorCriticalPathWeight;
			this.resourceOpportunityCostWeight = resourceOpportunityCostWeight;
			this.paidResidualReuseRewardWeight = paidResidualReuseRewardWeight;
			this.paidResidualReuseRewardScale = paidResidualReuseRewardScale;
			this.conditionalPaidResidualReuse = conditionalPaidResidualReuse;
		}

		public static ComponentWeights full()
		{
			return new ComponentWeights("full", 1.0, 1.0, 1.0, 1.0, 1.0, 1.0);
		}

		public static ComponentWeights withoutCommittedCost()
		{
			return new ComponentWeights("without-committed-cost", 0.0, 1.0, 1.0, 1.0, 1.0, 1.0);
		}

		public static ComponentWeights withoutPositiveRisk()
		{
			return new ComponentWeights("without-positive-risk", 1.0, 1.0, 0.0, 1.0, 1.0, 1.0);
		}

		public static ComponentWeights withoutSuccessorCriticalPath()
		{
			return new ComponentWeights("without-successor-critical-path", 1.0, 1.0, 1.0, 0.0, 1.0, 1.0);
		}

		public static ComponentWeights withoutResourceOpportunityCost()
		{
			return new ComponentWeights("without-resource-opportunity-cost", 1.0, 1.0, 1.0, 1.0, 0.0, 1.0);
		}

		public static ComponentWeights withoutPaidResidualReuse()
		{
			return new ComponentWeights("without-paid-residual-reuse", 1.0, 1.0, 1.0, 1.0, 1.0, 0.0);
		}

		public static ComponentWeights lowPaidResidualReuse()
		{
			return new ComponentWeights("low-paid-residual-reuse", 1.0, 1.0, 1.0, 1.0, 1.0,
					1.0, 0.10, false);
		}

		public static ComponentWeights conditionalPaidResidualReuse()
		{
			return new ComponentWeights("conditional-paid-residual-reuse", 1.0, 1.0, 1.0, 1.0, 1.0,
					1.0, 0.50, true);
		}

		public String getVariantKey()
		{
			return variantKey;
		}
	}

	private static final class CandidatePotential
	{
		private final int finishTime;
		private final double positiveTailRisk;
		private final double workflowPositiveRisk;
		private final double countRisk;
		private final double criticalPathRisk;
		private final double opportunityCost;
		private final double reuseReward;
		private final double deadlineShadowPrice;
		private final double globalPotential;
		private final double slackAfter;
		private final boolean bootInfeasible;
		private final CommittedIncrementalCostEstimator.Estimate committed;

		private CandidatePotential(int finishTime, double positiveTailRisk, double workflowPositiveRisk,
				double countRisk, double criticalPathRisk, double opportunityCost, double reuseReward,
				double deadlineShadowPrice, double globalPotential, double slackAfter, boolean bootInfeasible,
				CommittedIncrementalCostEstimator.Estimate committed)
		{
			this.finishTime = finishTime;
			this.positiveTailRisk = positiveTailRisk;
			this.workflowPositiveRisk = workflowPositiveRisk;
			this.countRisk = countRisk;
			this.criticalPathRisk = criticalPathRisk;
			this.opportunityCost = opportunityCost;
			this.reuseReward = reuseReward;
			this.deadlineShadowPrice = deadlineShadowPrice;
			this.globalPotential = globalPotential;
			this.slackAfter = slackAfter;
			this.bootInfeasible = bootInfeasible;
			this.committed = committed;
		}
	}

	public static final class Audit
	{
		private int decisionCount;
		private int taskReferenceCount;
		private int taskSwitchAcceptedCount;
		private int resourceReferenceCount;
		private int resourceSwitchAcceptedCount;
		private int resourceCandidateCountSum;
		private int maxResourceCandidateCount;
		private int resourceFullCandidateCountSum;
		private int maxFullResourceCandidateCount;
		private int prunedCandidateCount;
		private int dominatedCandidatePrunedCount;
		private int rejectTaskCountRiskCount;
		private int rejectTaskPositiveRiskCount;
		private int rejectTaskWeakPriorityCount;
		private int rejectBootInfeasibleCount;
		private int rejectCountRiskCount;
		private int rejectTailRiskCount;
		private int rejectWorkflowTailRiskCount;
		private int rejectCostWithoutRiskGainCount;
		private int rejectSlackConsumptionCount;
		private int rejectWeakCommittedSavingCount;
		private int acceptedExistingVmCount;
		private int acceptedExistingZeroIncrementCount;
		private int acceptedPaidResidualFitCount;
		private int acceptedNewVmCount;
		private int trueCostIncreaseAcceptedCount;
		private double taskPrioritySum;
		private double taskPriorityGainSum;
		private double referencePotentialSum;
		private double selectedPotentialSum;
		private double selectedLambdaSum;
		private double acceptedCostDeltaSum;
		private double acceptedPotentialGainSum;
		private final Map<String, Integer> resourceCandidateSourceCounts = new LinkedHashMap<String, Integer>();
		private final Map<String, Integer> selectedResourceSourceCounts = new LinkedHashMap<String, Integer>();

		private Audit copy()
		{
			Audit copy = new Audit();
			copy.decisionCount = decisionCount;
			copy.taskReferenceCount = taskReferenceCount;
			copy.taskSwitchAcceptedCount = taskSwitchAcceptedCount;
			copy.resourceReferenceCount = resourceReferenceCount;
			copy.resourceSwitchAcceptedCount = resourceSwitchAcceptedCount;
			copy.resourceCandidateCountSum = resourceCandidateCountSum;
			copy.maxResourceCandidateCount = maxResourceCandidateCount;
			copy.resourceFullCandidateCountSum = resourceFullCandidateCountSum;
			copy.maxFullResourceCandidateCount = maxFullResourceCandidateCount;
			copy.prunedCandidateCount = prunedCandidateCount;
			copy.dominatedCandidatePrunedCount = dominatedCandidatePrunedCount;
			copy.rejectTaskCountRiskCount = rejectTaskCountRiskCount;
			copy.rejectTaskPositiveRiskCount = rejectTaskPositiveRiskCount;
			copy.rejectTaskWeakPriorityCount = rejectTaskWeakPriorityCount;
			copy.rejectBootInfeasibleCount = rejectBootInfeasibleCount;
			copy.rejectCountRiskCount = rejectCountRiskCount;
			copy.rejectTailRiskCount = rejectTailRiskCount;
			copy.rejectWorkflowTailRiskCount = rejectWorkflowTailRiskCount;
			copy.rejectCostWithoutRiskGainCount = rejectCostWithoutRiskGainCount;
			copy.rejectSlackConsumptionCount = rejectSlackConsumptionCount;
			copy.rejectWeakCommittedSavingCount = rejectWeakCommittedSavingCount;
			copy.acceptedExistingVmCount = acceptedExistingVmCount;
			copy.acceptedExistingZeroIncrementCount = acceptedExistingZeroIncrementCount;
			copy.acceptedPaidResidualFitCount = acceptedPaidResidualFitCount;
			copy.acceptedNewVmCount = acceptedNewVmCount;
			copy.trueCostIncreaseAcceptedCount = trueCostIncreaseAcceptedCount;
			copy.taskPrioritySum = taskPrioritySum;
			copy.taskPriorityGainSum = taskPriorityGainSum;
			copy.referencePotentialSum = referencePotentialSum;
			copy.selectedPotentialSum = selectedPotentialSum;
			copy.selectedLambdaSum = selectedLambdaSum;
			copy.acceptedCostDeltaSum = acceptedCostDeltaSum;
			copy.acceptedPotentialGainSum = acceptedPotentialGainSum;
			copy.resourceCandidateSourceCounts.putAll(resourceCandidateSourceCounts);
			copy.selectedResourceSourceCounts.putAll(selectedResourceSourceCounts);
			return copy;
		}

		public int getDecisionCount() { return decisionCount; }
		public int getTaskReferenceCount() { return taskReferenceCount; }
		public int getTaskSwitchAcceptedCount() { return taskSwitchAcceptedCount; }
		public int getResourceReferenceCount() { return resourceReferenceCount; }
		public int getResourceSwitchAcceptedCount() { return resourceSwitchAcceptedCount; }
		public int getActionChangeCount() { return taskSwitchAcceptedCount + resourceSwitchAcceptedCount; }
		public double getMeanResourceCandidateCount()
		{
			return decisionCount == 0 ? 0.0 : resourceCandidateCountSum / (double)decisionCount;
		}
		public int getMaxResourceCandidateCount() { return maxResourceCandidateCount; }
		public double getMeanFullResourceCandidateCount()
		{
			return decisionCount == 0 ? 0.0 : resourceFullCandidateCountSum / (double)decisionCount;
		}
		public int getMaxFullResourceCandidateCount() { return maxFullResourceCandidateCount; }
		public int getPrunedCandidateCount() { return prunedCandidateCount; }
		public int getDominatedCandidatePrunedCount() { return dominatedCandidatePrunedCount; }
		public int getRejectTaskCountRiskCount() { return rejectTaskCountRiskCount; }
		public int getRejectTaskPositiveRiskCount() { return rejectTaskPositiveRiskCount; }
		public int getRejectTaskWeakPriorityCount() { return rejectTaskWeakPriorityCount; }
		public int getRejectBootInfeasibleCount() { return rejectBootInfeasibleCount; }
		public int getRejectCountRiskCount() { return rejectCountRiskCount; }
		public int getRejectTailRiskCount() { return rejectTailRiskCount; }
		public int getRejectWorkflowTailRiskCount() { return rejectWorkflowTailRiskCount; }
		public int getRejectCostWithoutRiskGainCount() { return rejectCostWithoutRiskGainCount; }
		public int getRejectSlackConsumptionCount() { return rejectSlackConsumptionCount; }
		public int getRejectWeakCommittedSavingCount() { return rejectWeakCommittedSavingCount; }
		public int getAcceptedExistingVmCount() { return acceptedExistingVmCount; }
		public int getAcceptedExistingZeroIncrementCount() { return acceptedExistingZeroIncrementCount; }
		public int getAcceptedPaidResidualFitCount() { return acceptedPaidResidualFitCount; }
		public int getAcceptedNewVmCount() { return acceptedNewVmCount; }
		public int getTrueCostIncreaseAcceptedCount() { return trueCostIncreaseAcceptedCount; }
		public double getMeanTaskPriority()
		{
			return decisionCount == 0 ? 0.0 : taskPrioritySum / decisionCount;
		}
		public double getMeanTaskPriorityGain()
		{
			return taskSwitchAcceptedCount == 0 ? 0.0 : taskPriorityGainSum / taskSwitchAcceptedCount;
		}
		public double getMeanReferencePotential()
		{
			return decisionCount == 0 ? 0.0 : referencePotentialSum / decisionCount;
		}
		public double getMeanSelectedPotential()
		{
			return decisionCount == 0 ? 0.0 : selectedPotentialSum / decisionCount;
		}
		public double getMeanDeadlineShadowPrice()
		{
			return decisionCount == 0 ? 0.0 : selectedLambdaSum / decisionCount;
		}
		public double getMeanAcceptedCostDelta()
		{
			return resourceSwitchAcceptedCount == 0 ? 0.0 : acceptedCostDeltaSum / resourceSwitchAcceptedCount;
		}
		public double getMeanAcceptedPotentialGain()
		{
			return resourceSwitchAcceptedCount == 0 ? 0.0 : acceptedPotentialGainSum / resourceSwitchAcceptedCount;
		}
		public Map<String, Integer> getResourceCandidateSourceCounts() { return resourceCandidateSourceCounts; }
		public Map<String, Integer> getSelectedResourceSourceCounts() { return selectedResourceSourceCounts; }
	}
}
