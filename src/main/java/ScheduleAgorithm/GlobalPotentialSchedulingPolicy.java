package ScheduleAgorithm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.IdentityHashMap;

import share.StaticfinalTags;
import vmInfo.SaaSVm;
import vmInfo.VmResource.VmParameter;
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
    private final Map<WTask,TaskScore> taskScoreCache=new IdentityHashMap<WTask,TaskScore>();
    private OpportunityDemandIndex demandIndex;
    private WTask demandTask;
    private String flowVariant="full";
    private boolean relaxCost;
    private final double[] taskFactors={1,1,1,1,1,1};
    private final double zeroReferenceMonetaryUnit = cheapestBillingPeriodPrice();
    private final MechanismDiagnostics mechanism = Boolean.getBoolean("gpops.mechanism")
        ? new MechanismDiagnostics() : null;

    public static GlobalPotentialSchedulingPolicy forVariant(String key) {
        double[] t={1,1,1,1,1,1},r={1,1,1,1,1,1};
        String flow="full";boolean relax=false;
        if(key.equals("full")){}
        else if(key.equals("without-committed-cost"))r[0]=0;
        else if(key.equals("without-positive-risk"))r[2]=0;
        else if(key.equals("without-successor-critical-path"))r[3]=0;
        else if(key.equals("without-resource-opportunity-cost"))r[4]=0;
        else if(key.equals("without-paid-residual-reuse"))r[5]=0;
        else if(key.equals("flow-boundary-only") || key.equals("flow-boundary-admission") || key.equals("flow-without-admission"))flow=key;
        else if(key.equals("cost-gate-relaxed"))relax=true;
        else if(key.startsWith("task-") || key.startsWith("resource-")) {
            String[] pieces=key.split("-");
            if(pieces.length!=3 || !(pieces[2].equals("x05") || pieces[2].equals("x15")))throw new IllegalArgumentException(key);
            int index=Integer.parseInt(pieces[1]);if(index<0 || index>=6)throw new IllegalArgumentException(key);
            (pieces[0].equals("task")?t:r)[index]=pieces[2].equals("x05")?0.5:1.5;
        } else if(key.equals("joint-x05") || key.equals("joint-x15")) {
            java.util.Arrays.fill(t,key.equals("joint-x05")?.5:1.5);java.util.Arrays.fill(r,key.equals("joint-x05")?.5:1.5);
        } else if(key.equals("joint-mixed")) {
            t=new double[]{.5,1.5,.5,1.5,.5,1.5};r=new double[]{1.5,.5,1.5,.5,1.5,.5};
        } else throw new IllegalArgumentException("Unknown GPOPS variant: "+key);
        GlobalPotentialSchedulingPolicy result=new GlobalPotentialSchedulingPolicy(Mode.PARETO_V1,
            new ComponentWeights(key,r[0],r[1],r[2],r[3],r[4],r[5]));
        System.arraycopy(t,0,result.taskFactors,0,6);result.flowVariant=flow;result.relaxCost=relax;return result;
    }
    public String variantKey(){return weights.variantKey;}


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
        taskScoreCache.clear();demandIndex=null;demandTask=null;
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
			//优先级更高就替换；近似相同时，子截止时间更早者优先。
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
		//计算参考方案的各项指标和全局势。
		if(flowVariant.equals("flow-boundary-only")) {
            audit.resourceReferenceCount++;
            audit.resourceFullCandidateCountSum += vmSet.size();
            audit.maxFullResourceCandidateCount = Math.max(audit.maxFullResourceCandidateCount, vmSet.size());
            audit.resourceCandidateCountSum++;
            audit.maxResourceCandidateCount = Math.max(audit.maxResourceCandidateCount, 1);
            audit.prunedCandidateCount += Math.max(0, vmSet.size() - 1);
            increment(audit.resourceCandidateSourceCounts, "nosf-reference");
            if(mechanism != null) recordMechanism(selectedTask,
                java.util.Collections.singletonList(new CandidateEntry(reference.getSelectedCandidate(), "nosf-reference")),
                java.util.Collections.<ScoredCandidate>emptyList(), reference.getSelectedCandidate(),
                admissionPotential(selectedTask, reference.getSelectedCandidate()), reference.getSelectedCandidate());
            return reference;
        }
        CandidatePotential referencePotential = flowVariant.equals("flow-boundary-admission")
            ? admissionPotential(selectedTask,reference.getSelectedCandidate())
            : potential(selectedTask, reference.getSelectedCandidate(), reference.getSelectedCandidate());
		CandidatePotential bestPotential = referencePotential;//把参考方案的指标，作为目前找到的最好方案的指标。
		VmCandidateView bestCandidate = reference.getSelectedCandidate();//把参考资源设为当前最好资源。
		String bestSource = "nosf-reference";
		double bestSavingRatio = 0.0;//初始化当前最好方案相对参考方案的费用节省指标。
        List<ScoredCandidate> admitted = mechanism == null ? null : new ArrayList<ScoredCandidate>();

		List<CandidateEntry> pool;//本次要遍历的候选池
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
		audit.prunedCandidateCount += Math.max(0, vmSet.size() - pool.size());//记录本次在构建候选池阶段减少了多少候选。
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
			//跳过没有通过快速筛选的候选
			if(!flowVariant.equals("flow-without-admission") && !passesCheapResourcePregate(selectedTask, candidate, reference.getSelectedCandidate(), referencePotential))
			{
				continue;
			}
			//计算当前候选的完整指标
			CandidatePotential candidatePotential = flowVariant.equals("flow-boundary-admission")
                ? admissionPotential(selectedTask,candidate) : potential(selectedTask, candidate, reference.getSelectedCandidate());
			//再次进行筛选
			if(!flowVariant.equals("flow-without-admission") && !(mode == Mode.PARETO_V1
					? passesParetoResourceShield(candidatePotential, referencePotential)
					: passesResourceShield(candidatePotential, referencePotential)))
			{
				continue;
			}
			//计算当前候选相对参考方案的节省指标
			double candidateSavingRatio = committedSavingRatio(candidatePotential, referencePotential);
            if(admitted != null) admitted.add(new ScoredCandidate(candidate, candidatePotential));
			boolean better = resourceBetter(candidatePotential, candidate, bestPotential, bestCandidate,
                candidateSavingRatio, bestSavingRatio, false);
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
        if(mechanism != null) recordMechanism(selectedTask, pool, admitted,
            reference.getSelectedCandidate(), referencePotential, bestCandidate);

		if(bestCandidate.getCandidateIndex() == reference.getSelectedCandidate().getCandidateIndex())
		{
			audit.resourceReferenceCount++;
			return reference;
		}

		audit.resourceSwitchAcceptedCount++;
		increment(audit.selectedResourceSourceCounts, bestSource);//把最终被接受的替换来源计数加 1
		accumulateAccepted(bestCandidate, reference.getSelectedCandidate(), bestPotential, referencePotential);//统计这次替换的细节
		return new ResourceSelection(bestCandidate.getCandidateIndex(), bestCandidate);
	}

    private boolean resourceBetter(CandidatePotential candidate, VmCandidateView candidateVm,
            CandidatePotential best, VmCandidateView bestVm, double saving, double bestSaving,
            boolean removeOpportunityTerm) {
        if(flowVariant.equals("flow-boundary-admission"))
            return resourceLexicographicallyBetter(candidate, candidateVm, best, bestVm);
        double candidateScore = candidate.globalPotential
            - (removeOpportunityTerm ? weights.resourceOpportunityCostWeight * .35 * candidate.opportunityCost : 0);
        double bestScore = best.globalPotential
            - (removeOpportunityTerm ? weights.resourceOpportunityCostWeight * .35 * best.opportunityCost : 0);
        return mode == Mode.PARETO_V1
            ? candidateScore + RESOURCE_POTENTIAL_MARGIN < bestScore
            : saving > bestSaving + EPSILON || (Math.abs(saving - bestSaving) <= EPSILON
                && candidateScore + RESOURCE_POTENTIAL_MARGIN < bestScore);
    }

    /** Optional observations of the original decision state, never a second scheduling run. */
    private void recordMechanism(TaskCandidateView task, List<CandidateEntry> pool,
            List<ScoredCandidate> admitted, VmCandidateView reference, CandidatePotential referencePotential,
            VmCandidateView actual) {
        mechanism.resourceDecisionDenominator++;
        boolean nonzero = false;
        for(CandidateEntry entry : pool) {
            CandidatePotential value = flowVariant.equals("flow-boundary-only")
                    || flowVariant.equals("flow-boundary-admission")
                ? admissionPotential(task, entry.candidate) : potential(task, entry.candidate, reference);
            mechanism.candidatePoolDenominator++;
            if(value.opportunityCost > 0) {
                mechanism.nonzeroOpportunityCandidateCount++;
                nonzero = true;
            }
        }
        if(nonzero) mechanism.nonzeroOpportunityDecisionCount++;
        mechanism.sameStateComparisonDenominator++;
        CandidatePotential best = referencePotential;
        VmCandidateView without = reference;
        double bestSaving = 0;
        for(ScoredCandidate entry : admitted) {
            double saving = committedSavingRatio(entry.potential, referencePotential);
            if(resourceBetter(entry.potential, entry.candidate, best, without, saving, bestSaving, true)) {
                best = entry.potential;
                without = entry.candidate;
                bestSaving = saving;
            }
        }
        if(sameResource(actual, without)) return;
        mechanism.sameStateChosenResourceChangeCount++;
        if(without.getCandidateKind() != VmCandidateKind.EXISTING_VM || best.opportunityCost <= 0) return;
        mechanism.preservedExistingVmDecisionDenominator++;
        PreservationObservation observation = new PreservationObservation(without.getTargetVm());
        double selectedPriority = taskScore(task).priority;
        for(TaskCandidateView other : lastTaskCandidates) {
            WTask demand = other.getTask();
            if(demand == task.getTask() || !readyAtDecision(other)
                    || taskScore(other).priority <= selectedPriority
                    || demand.getExecutionTimeWithConfidency() > best.committed.getPaidResidualBefore()
                    || observation.tasks.containsKey(demand)) continue;
            observation.tasks.put(demand, Boolean.TRUE);
            mechanism.readyHigherPressureTaskVmPairDenominator++;
        }
        mechanism.preservations.add(observation);
    }

    private static boolean sameResource(VmCandidateView left, VmCandidateView right) {
        return left.getCandidateKind() == right.getCandidateKind()
            && (left.getCandidateKind() == VmCandidateKind.EXISTING_VM
                ? left.getTargetVm() == right.getTargetVm() : left.getNewVmType() == right.getNewVmType());
    }

    private static boolean readyAtDecision(TaskCandidateView candidate) {
        WTask task = candidate.getTask();
        if(task.getAllocatedFlag() || task.getFinishFlag()
                || task.getWorkFlowArrival() > StaticfinalTags.currentTime
                || candidate.getEarliestStartTime() > StaticfinalTags.currentTime) return false;
        for(ConstraintWTask parent : task.getParentTaskList())
            if(!parent.getWTask().getFinishFlag()) return false;
        return true;
    }

    /** All denominators are per run/policy instance; null frequency means no observations. */
    public Map<String,Object> mechanismSummary() {
        Map<String,Object> result = new LinkedHashMap<String,Object>();
        result.put("enabled", mechanism != null);
        result.put("scope", "same-state opportunity-term removal and subsequent allocation observations");
        result.put("candidateFrequencyScope", "candidate pool including reference and admission-rejected candidates; boundary-only considers reference only");
        result.put("counterfactualScope", "fixed task, NOSF reference, pool, admission, other score terms, margin and ties; remove only weighted opportunity term");
        result.put("reuseScope", "per original preservation decision and ready higher-pressure fitting task identity; actual allocated VM object identity");
        result.put("wholePerformanceCausalAttribution", false);
        long decisions = mechanism == null ? 0 : mechanism.resourceDecisionDenominator;
        long candidates = mechanism == null ? 0 : mechanism.candidatePoolDenominator;
        long nonzeroCandidates = mechanism == null ? 0 : mechanism.nonzeroOpportunityCandidateCount;
        long nonzeroDecisions = mechanism == null ? 0 : mechanism.nonzeroOpportunityDecisionCount;
        long comparisons = mechanism == null ? 0 : mechanism.sameStateComparisonDenominator;
        long changes = mechanism == null ? 0 : mechanism.sameStateChosenResourceChangeCount;
        long preserved = mechanism == null ? 0 : mechanism.preservedExistingVmDecisionDenominator;
        long readyPairs = mechanism == null ? 0 : mechanism.readyHigherPressureTaskVmPairDenominator;
        long reusedPairs = 0, reusedDecisions = 0;
        if(mechanism != null) for(PreservationObservation observation : mechanism.preservations) {
            boolean reused = false;
            for(WTask task : observation.tasks.keySet())
                if(task.getAllocatedFlag() && task.getAllocateVm() == observation.vm) {
                    reusedPairs++;
                    reused = true;
                }
            if(reused) reusedDecisions++;
        }
        result.put("resourceDecisionDenominator", decisions);
        result.put("candidatePoolDenominator", candidates);
        result.put("nonzeroOpportunityCandidateCount", nonzeroCandidates);
        result.put("nonzeroOpportunityDecisionCount", nonzeroDecisions);
        result.put("nonzeroOpportunityCandidateFrequency", frequency(nonzeroCandidates, candidates));
        result.put("nonzeroOpportunityDecisionFrequency", frequency(nonzeroDecisions, decisions));
        result.put("sameStateComparisonDenominator", comparisons);
        result.put("sameStateChosenResourceChangeCount", changes);
        result.put("sameStateChosenResourceChangeFrequency", frequency(changes, comparisons));
        result.put("preservedExistingVmDecisionDenominator", preserved);
        result.put("readyHigherPressureTaskVmPairDenominator", readyPairs);
        result.put("laterReuseTaskVmPairCount", reusedPairs);
        result.put("laterReusePreservedDecisionCount", reusedDecisions);
        result.put("laterReuseTaskVmPairFrequency", frequency(reusedPairs, readyPairs));
        result.put("laterReusePreservedDecisionFrequency", frequency(reusedDecisions, preserved));
        return result;
    }

    private static Double frequency(long count, long denominator) {
        return denominator == 0 ? null : Double.valueOf(count / (double) denominator);
    }

    public Map<String,Object> auditSummary() {
        Map<String,Object> result = new LinkedHashMap<String,Object>();
        result.put("taskDecisionCount", audit.decisionCount);
        result.put("taskReferenceCount", audit.taskReferenceCount);
        result.put("taskSwitchAcceptedCount", audit.taskSwitchAcceptedCount);
        result.put("resourceReferenceCount", audit.resourceReferenceCount);
        result.put("resourceSwitchAcceptedCount", audit.resourceSwitchAcceptedCount);
        result.put("resourceCandidateCountSum", audit.resourceCandidateCountSum);
        result.put("resourceFullCandidateCountSum", audit.resourceFullCandidateCountSum);
        result.put("rejectBootInfeasibleCount", audit.rejectBootInfeasibleCount);
        result.put("rejectCountRiskCount", audit.rejectCountRiskCount);
        result.put("rejectTailRiskCount", audit.rejectTailRiskCount);
        result.put("rejectWorkflowTailRiskCount", audit.rejectWorkflowTailRiskCount);
        result.put("rejectCostWithoutRiskGainCount", audit.rejectCostWithoutRiskGainCount);
        result.put("rejectWeakCommittedSavingCount", audit.rejectWeakCommittedSavingCount);
        result.put("acceptedExistingVmCount", audit.acceptedExistingVmCount);
        result.put("acceptedExistingZeroIncrementCount", audit.acceptedExistingZeroIncrementCount);
        result.put("acceptedPaidResidualFitCount", audit.acceptedPaidResidualFitCount);
        result.put("acceptedNewVmCount", audit.acceptedNewVmCount);
        result.put("trueCostIncreaseAcceptedCount", audit.trueCostIncreaseAcceptedCount);
        result.put("acceptedCostDeltaSum", audit.acceptedCostDeltaSum);
        result.put("acceptedPotentialGainSum", audit.acceptedPotentialGainSum);
        result.put("taskPrioritySum", audit.taskPrioritySum);
        result.put("referencePotentialSum", audit.referencePotentialSum);
        result.put("selectedPotentialSum", audit.selectedPotentialSum);
        return result;
    }

    private static final class ScoredCandidate {
        final VmCandidateView candidate;
        final CandidatePotential potential;
        ScoredCandidate(VmCandidateView candidate, CandidatePotential potential) {
            this.candidate = candidate;
            this.potential = potential;
        }
    }

    private static final class PreservationObservation {
        final SaaSVm vm;
        final Map<WTask,Boolean> tasks = new IdentityHashMap<WTask,Boolean>();
        PreservationObservation(SaaSVm vm) { this.vm = vm; }
    }

    private static final class MechanismDiagnostics {
        long resourceDecisionDenominator, candidatePoolDenominator;
        long nonzeroOpportunityCandidateCount, nonzeroOpportunityDecisionCount;
        long sameStateComparisonDenominator, sameStateChosenResourceChangeCount;
        long preservedExistingVmDecisionDenominator, readyHigherPressureTaskVmPairDenominator;
        final List<PreservationObservation> preservations = new ArrayList<PreservationObservation>();
    }
    //把全部候选放进池中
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
	
    //从不同角度挑选代表性方案，组成较小的候选池，再交给后续流程比较。
	private List<CandidateEntry> buildCandidatePool(TaskCandidateView task, VmCandidateSet vmSet,
			VmCandidateView reference)
	{
		List<CandidateEntry> pool = new ArrayList<CandidateEntry>();
		addUnique(pool, reference, "nosf-reference");
		addUnique(pool, bestExisting(vmSet, task, "zero-increment"), "zero-increment-existing");//挑选零增量费用的已有 VM
		addUnique(pool, bestExisting(vmSet, task, "paid-residual"), "paid-residual-fit-existing");//挑选能放进已付费剩余时间的已有 VM
		addUnique(pool, bestExisting(vmSet, task, "earliest-finish"), "earliest-finish-existing");//挑选最早完成的已有 VM
		addUnique(pool, bestExisting(vmSet, task, "lowest-committed-cost"), "lowest-committed-cost-existing");//挑选增量费用最低的已有 VM
		addUnique(pool, bestExisting(vmSet, task, "best-idle-gap"), "best-idle-gap-existing");//挑选空闲间隙分数最好的已有 VM
		addUnique(pool, bestNewVm(vmSet, true), "cheapest-feasible-new-vm");//挑选便宜且满足子截止时间的新 VM
		CandidatePotential referencePotential = potential(task, reference, reference);//计算参考方案风险
		if(referencePotential.positiveTailRisk > 0.0 || referencePotential.workflowPositiveRisk > 0.0
				|| referencePotential.countRisk > 0.0)
		{
			addUnique(pool, bestNewVm(vmSet, false), "fastest-risk-new-vm");
		}//参考方案有风险时，再加入最快新 VM
		while(pool.size() > MAX_STRICT_POOL_SIZE)
		{
			pool.remove(pool.size() - 1);
		}
		return pool;
	}
	
    //找到指定标准下最好的已有 VM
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
			CandidatePotential candidatePotential = potential(task, candidate, candidate);//计算当前已有 VM 的指标
			if("zero-increment".equals(criterion) && candidatePotential.committed.getIncrementalCost() > 0.0)
			{
				continue;
			}//排除有新增费用的资源
			if("paid-residual".equals(criterion) && !candidatePotential.committed.getFitsPaidResidual())
			{
				continue;
			}//若要求利用付费剩余时间，排除放不下的资源
			if(best == null || compareExistingCandidate(candidate, candidatePotential, best, bestPotential,criterion) < 0)
			{
				best = candidate;
				bestPotential = candidatePotential;
			}
		}
		return best;
	}
     
	//按规则比较两个已有 VM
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
		}//分数越大越好
		else if("opportunity-safe".equals(criterion))
		{
			result = Double.compare(leftPotential.opportunityCost, rightPotential.opportunityCost);
			if(result != 0) return result;//机会成本越小越好。
			result = Double.compare(leftPotential.positiveTailRisk + leftPotential.workflowPositiveRisk,
					rightPotential.positiveTailRisk + rightPotential.workflowPositiveRisk);
			if(result != 0) return result;//任务正超期风险 + 工作流正超期风险，总和越小越好。
			result = Double.compare(leftPotential.countRisk, rightPotential.countRisk);//比较 0/1 风险标记
			if(result != 0) return result;
		}
		else if("paid-residual".equals(criterion) || "zero-increment".equals(criterion))
		{
			result = Double.compare(rightPotential.committed.getPaidResidualAfter(),
					leftPotential.committed.getPaidResidualAfter());
			if(result != 0) return result;//分配后付费剩余时间越多，越优先。
			result = Integer.compare(left.getEstimatedFinishTimeIfAssigned(), right.getEstimatedFinishTimeIfAssigned());
			if(result != 0) return result;
		}
		result = Double.compare(leftPotential.committed.getIncrementalCost(),
				rightPotential.committed.getIncrementalCost());
		if(result != 0) return result;
		return Integer.compare(left.getCandidateIndex(), right.getCandidateIndex());
	}
	
    //在新租类型中选便宜的或快的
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
		}//风险标记不能比参考任务大
		if(candidate.positiveRisk >= reference.positiveRisk - 0.03)
		{
			audit.rejectTaskPositiveRiskCount++;
			return false;
		}//正风险必须比参考任务低超过 0.03
		if(candidateTask.getSubDeadline() > referenceTask.getSubDeadline())
		{
			audit.rejectTaskWeakPriorityCount++;
			return false;
		}//候选子截止时间不能更晚
		if(candidate.priority < reference.priority + TASK_SWITCH_MARGIN)
		{
			audit.rejectTaskWeakPriorityCount++;
			return false;
		}//优先级至少提高 0.10
		return true;
	}
	
    //先对机器进行一次筛选
	private boolean passesCheapResourcePregate(TaskCandidateView task, VmCandidateView candidate,
			VmCandidateView reference, CandidatePotential referencePotential)
	{
		CommittedIncrementalCostEstimator.Estimate candidateEstimate =CommittedIncrementalCostEstimator.estimate(task, candidate);
		if(!relaxCost && candidateEstimate.getIncrementalCost()
				> referencePotential.committed.getIncrementalCost() + EPSILON)
		{
			audit.rejectCostWithoutRiskGainCount++;
			return false;
		}//拒绝候选增量费用 > 参考增量费用 + EPSILON
		if(candidate.getEstimatedFinishTimeIfAssigned() > reference.getEstimatedFinishTimeIfAssigned())
		{
			audit.rejectTailRiskCount++;
			return false;
		}//拒绝候选完成时间 > 参考完成时间
		if(candidate.getCandidateKind() == VmCandidateKind.LEASE_NEW_VM_TYPE
				&& referencePotential.countRisk <= 0.0
				&& referencePotential.positiveTailRisk <= 0.0
				&& referencePotential.workflowPositiveRisk <= 0.0)
		{
			audit.rejectCostWithoutRiskGainCount++;
			return false;
		}//拒绝候选是新租VM，并且参考的countRisk、positiveTailRisk、workflowPositiveRisk都不大于0
		return true;
	}

	private boolean passesResourceShield(CandidatePotential candidate, CandidatePotential reference)
	{
		if(candidate.bootInfeasible && !reference.bootInfeasible)
		{
			audit.rejectBootInfeasibleCount++;
			return false;
		}//参考启动检查可行，但候选不可行
		if(candidate.countRisk > reference.countRisk + EPSILON)
		{
			audit.rejectCountRiskCount++;
			return false;
		}//候选countRisk更大
		if(candidate.positiveTailRisk > reference.positiveTailRisk + EPSILON)
		{
			audit.rejectTailRiskCount++;
			return false;
		}//候选任务正风险更大
		if(candidate.workflowPositiveRisk > reference.workflowPositiveRisk + EPSILON)
		{
			audit.rejectWorkflowTailRiskCount++;
			return false;
		}//候选工作流正风险更大
		if(candidate.criticalPathRisk > reference.criticalPathRisk + EPSILON)
		{
			audit.rejectWorkflowTailRiskCount++;
			return false;
		}//候选关键路径风险更大
		if(candidate.finishTime > reference.finishTime)
		{
			audit.rejectTailRiskCount++;
			return false;
		}//候选完成时间更晚
		if(candidate.slackAfter < reference.slackAfter)
		{
			audit.rejectSlackConsumptionCount++;
			return false;
		}//候选slackAfter更小
		if(!relaxCost && candidate.committed.getIncrementalCost() > reference.committed.getIncrementalCost() + EPSILON)
		{
			audit.rejectCostWithoutRiskGainCount++;
			return false;
		}//候选增量费用更高
		if(committedSavingRatio(candidate, reference) < MIN_COMMITTED_SAVING_RATIO)
		{
			audit.rejectWeakCommittedSavingCount++;
			return false;
		}//费用节省指标不能小于0.15
		return true;
	}

	private boolean passesParetoResourceShield(CandidatePotential candidate, CandidatePotential reference)
	{
		if(candidate.bootInfeasible && !reference.bootInfeasible)
		{
			audit.rejectBootInfeasibleCount++;
			return false;
		}//参考启动检查可行，但候选不可行
		if(candidate.countRisk > reference.countRisk + EPSILON)
		{
			audit.rejectCountRiskCount++;
			return false;
		}//候选countRisk更大
		if(candidate.positiveTailRisk > reference.positiveTailRisk + EPSILON)
		{
			audit.rejectTailRiskCount++;
			return false;
		}//候选任务正风险更大
		if(candidate.workflowPositiveRisk > reference.workflowPositiveRisk + EPSILON)
		{
			audit.rejectWorkflowTailRiskCount++;
			return false;
		}//候选工作流正风险更大
		if(candidate.criticalPathRisk > reference.criticalPathRisk + EPSILON)
		{
			audit.rejectWorkflowTailRiskCount++;
			return false;
		}//候选关键路径风险更大
		if(candidate.finishTime > reference.finishTime)
		{
			audit.rejectTailRiskCount++;
			return false;
		}//候选完成时间更晚
		if(!relaxCost && candidate.committed.getIncrementalCost() > reference.committed.getIncrementalCost() + EPSILON)
		{
			audit.rejectCostWithoutRiskGainCount++;
			return false;
		}//候选增量费用更高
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
        TaskScore cached=taskScoreCache.get(wTask);if(cached!=null)return cached;
		double workflowWindow = Math.max(1.0, wTask.getWorkFlowDeadline() - wTask.getWorkFlowArrival());//工作流窗口
		double subWindow = Math.max(1.0, task.getSubDeadline() - StaticfinalTags.currentTime);//任务窗口
		double taskFinish = Math.max(StaticfinalTags.currentTime, task.getEarliestStartTime())
				+ Math.max(1, wTask.getExecutionTimeWithConfidency());
		double signedSubRisk = (taskFinish - task.getSubDeadline()) / subWindow;//任务超期判断
		double positiveSubRisk = Math.max(0.0, signedSubRisk);//任务正风险
		double successorCriticalPath = successorCriticalPath(wTask);//后续关键任务执行时间
		double workflowRisk = Math.max(0.0, taskFinish + successorCriticalPath - wTask.getWorkFlowDeadline())
				/ workflowWindow;//工作流超期风险
		double countRisk = (positiveSubRisk > 0.0 || workflowRisk > 0.0) ? 1.0 : 0.0;
		double criticality = successorCriticalPath / workflowWindow;//关键性
		double successorAmplification = wTask.getSuccessorTaskList().size() / 8.0;//关键任务数量
		double dataPressure = dataTransferPressure(wTask, workflowWindow);//数据传输压力
		double slackReward = Math.max(0.0, task.getSubDeadline() - taskFinish) / subWindow;//剩余时间
		double priority = (taskFactors[0] * 2.2 * positiveSubRisk)
				+ (taskFactors[1] * 2.8 * workflowRisk)
				+ (taskFactors[2] * 0.9 * criticality)
				+ (taskFactors[3] * 0.35 * successorAmplification)
				+ (taskFactors[4] * 0.20 * dataPressure)
				- (taskFactors[5] * 0.08 * slackReward);
		TaskScore result=new TaskScore(priority, positiveSubRisk + workflowRisk, countRisk);taskScoreCache.put(wTask,result);return result;
	}
    //全局势计算
	private CandidatePotential potential(TaskCandidateView task, VmCandidateView candidate, VmCandidateView reference)
	{
		WTask wTask = task.getTask();
		double workflowWindow = Math.max(1.0, wTask.getWorkFlowDeadline() - wTask.getWorkFlowArrival());//工作流窗口
		double subWindow = Math.max(1.0, task.getSubDeadline() - StaticfinalTags.currentTime);//任务窗口
		double successorCriticalPath = successorCriticalPath(wTask);//后续关键任务运行时长
		double signedWorkflowRisk = (candidate.getEstimatedFinishTimeIfAssigned() + successorCriticalPath
				- wTask.getWorkFlowDeadline()) / workflowWindow;//候选工作流超期风险
		double workflowPositiveRisk = Math.max(0.0, signedWorkflowRisk);//候选工作流正风险
		double positiveTailRisk = Math.max(0.0, candidate.getEstimatedFinishTimeIfAssigned() - task.getSubDeadline())
				/ subWindow;//任务正风险
		//在任务正风险或工作流正风险存在时为 1
		double countRisk = (positiveTailRisk > 0.0 || workflowPositiveRisk > 0.0) ? 1.0 : 0.0;
		double criticalPathRisk = Math.max(0.0, candidate.getEstimatedFinishTimeIfAssigned()
				+ successorCriticalPath - task.getSubDeadline()) / subWindow;//关键路径风险
		CommittedIncrementalCostEstimator.Estimate committed =
				CommittedIncrementalCostEstimator.estimate(task, candidate);//候选增量费用
		CommittedIncrementalCostEstimator.Estimate referenceCommitted =
				CommittedIncrementalCostEstimator.estimate(task, reference);//参考增量费用
		double referenceWorkflowPositiveRisk = Math.max(0.0,
				(reference.getEstimatedFinishTimeIfAssigned() + successorCriticalPath
					- wTask.getWorkFlowDeadline()) / workflowWindow);//参考工作流正风险
		double referenceCriticalPathRisk = Math.max(0.0, reference.getEstimatedFinishTimeIfAssigned()
				+ successorCriticalPath - task.getSubDeadline()) / subWindow;//参考关键路径风险
		double costNorm = committed.getIncrementalCost()
				/ referenceCostScale(referenceCommitted.getIncrementalCost());//同一参考费用尺度，不按候选费用截断。
		double referenceRisk = Math.max(0.0, (reference.getEstimatedFinishTimeIfAssigned() + successorCriticalPath
				- wTask.getWorkFlowDeadline()) / workflowWindow);//参考工作流超期风险
		double deadlineShadow = 0.85 + 2.4 * Math.max(workflowPositiveRisk, referenceRisk)
				+ 0.35 * (lastTaskCandidates.size() / 6.0);//动态时间权重，风险越大、候选任务越多，时间风险权重越高。
		double opportunityCost = resourceOpportunityCost(task, candidate, committed);//机会成本
		double reuseReward = weights.conditionalPaidResidualReuse
				? conditionalReuseReward(candidate, committed, referenceCommitted, opportunityCost,
					workflowPositiveRisk, criticalPathRisk, referenceWorkflowPositiveRisk,
					referenceCriticalPathRisk)
				: reuseReward(candidate, committed);//复用奖励
		//新 VM 的启动不可行标记：当前时间 + 创建VM时间 + 任务基础执行时间 > 子截止时间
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
		double slackAfter = task.getSubDeadline() - candidate.getEstimatedFinishTimeIfAssigned();//剩余时间
		return new CandidatePotential(candidate.getEstimatedFinishTimeIfAssigned(), positiveTailRisk,
				workflowPositiveRisk, countRisk, criticalPathRisk, opportunityCost, reuseReward, deadlineShadow,
				globalPotential, slackAfter, bootInfeasible, committed);
	}

    /** A zero-cost reference uses one cheapest VM billing-period price as its monetary unit. */
    private double referenceCostScale(double referenceIncrementalCost) {
        return referenceIncrementalCost > 0 ? referenceIncrementalCost : zeroReferenceMonetaryUnit;
    }

    private static double cheapestBillingPeriodPrice() {
        double cheapestPeriodPrice = Double.POSITIVE_INFINITY;
        for(VmParameter type : VmParameter.values()) {
            double price = type.getPrice();
            if(Double.isFinite(price) && price > 0 && price < cheapestPeriodPrice) cheapestPeriodPrice = price;
        }
        if(!Double.isFinite(cheapestPeriodPrice))
            throw new IllegalStateException("A positive finite VM billing-period price is required");
        return cheapestPeriodPrice;
    }
    //占用资源的机会成本：判断这段资源时间是否值得留给更高优先级任务。
    private double resourceOpportunityCost(TaskCandidateView selectedTask,VmCandidateView candidate,CommittedIncrementalCostEstimator.Estimate committed) {
        if(weights.resourceOpportunityCostWeight==0 || candidate.getCandidateKind()!=VmCandidateKind.EXISTING_VM || !committed.getFitsPaidResidual())return 0;
        if(demandIndex==null || demandTask!=selectedTask.getTask()) {
            double selected=taskScore(selectedTask).priority;
            List<Double> times=new ArrayList<Double>(),pressures=new ArrayList<Double>();
            for(TaskCandidateView other:lastTaskCandidates) {
                if(other.getTask()==selectedTask.getTask())continue;
                double delta=taskScore(other).priority-selected;
                if(delta>0){times.add((double)other.getTask().getExecutionTimeWithConfidency());pressures.add(delta);}
            }
            double[] d=new double[times.size()],p=new double[times.size()];
            for(int i=0;i<d.length;i++){d[i]=times.get(i);p[i]=pressures.get(i);}
            demandIndex=new OpportunityDemandIndex(d,p);demandTask=selectedTask.getTask();
        }
        return demandIndex.pressureAt(committed.getPaidResidualBefore());
    }
    //复用奖励
	private double reuseReward(VmCandidateView candidate, CommittedIncrementalCostEstimator.Estimate committed)
	{
		double residualReward = committed.getFitsPaidResidual()//当前任务分配到这台资源后，能否在原先已承诺付费的时间边界之前完成。
				? committed.getPaidResidualAfter() / StaticfinalTags.VmSlot//分配后的付费剩余时间/计费时段长度
				: 0.0;//付费剩余时间奖励
		double existingVmReward = candidate.getCandidateKind() == VmCandidateKind.EXISTING_VM ? 0.15 : 0.0;//已有虚拟机奖励
		return residualReward + existingVmReward;
	}
    //满足条件才发放奖励
	private double conditionalReuseReward(VmCandidateView candidate,
			CommittedIncrementalCostEstimator.Estimate committed,
			CommittedIncrementalCostEstimator.Estimate referenceCommitted,
			double opportunityCost, double workflowPositiveRisk, double criticalPathRisk,
			double referenceWorkflowPositiveRisk, double referenceCriticalPathRisk)
	{
		double baseReward = reuseReward(candidate, committed);//先计算普通复用奖励
		if(baseReward <= 0.0)
		{
			return 0.0;
		}
		boolean riskNoWorse = workflowPositiveRisk <= referenceWorkflowPositiveRisk + EPSILON
				&& criticalPathRisk <= referenceCriticalPathRisk + EPSILON;//风险不能比参考方案更差
		boolean opportunityLow = opportunityCost <= 0.25 + EPSILON;//机会成本必须较低
		boolean committedCostReduced = committed.getIncrementalCost()
				< referenceCommitted.getIncrementalCost() - EPSILON;//增量费用必须实际降低
		if(riskNoWorse && opportunityLow && committedCostReduced)
		{
			return baseReward;
		}
		return 0.0;
	}
    //后继关键路径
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
    //数据传输压力
	private double dataTransferPressure(WTask task, double workflowWindow)
	{
		double total = 0.0;
		for(ConstraintWTask successor: task.getSuccessorTaskList())
		{
			total += successor.getDataSize() / Math.max(1.0, StaticfinalTags.bandwidth);
		}
		return total / workflowWindow;
	}

	private void accumulateAccepted(VmCandidateView candidate, VmCandidateView reference,
			CandidatePotential candidatePotential, CandidatePotential referencePotential)
	{
		if(candidate.getCandidateKind() == VmCandidateKind.EXISTING_VM)
		{
			audit.acceptedExistingVmCount++;//接受的已有VM替换次数
			if(candidatePotential.committed.getIncrementalCost() == 0.0)
			{
				audit.acceptedExistingZeroIncrementCount++;//其中零增量费用次数
			}
			if(candidatePotential.committed.getFitsPaidResidual())
			{
				audit.acceptedPaidResidualFitCount++;//其中能利用付费剩余时间的次数
			}
		}
		else
		{
			audit.acceptedNewVmCount++;//接受的新VM替换次数
		}
		audit.acceptedCostDeltaSum += candidatePotential.committed.getIncrementalCost()
				- referencePotential.committed.getIncrementalCost();//候选费用−参考费用
		//参考全局势−候选全局势
		audit.acceptedPotentialGainSum += referencePotential.globalPotential - candidatePotential.globalPotential;
		if(candidatePotential.committed.getIncrementalCost()
				> referencePotential.committed.getIncrementalCost() + EPSILON)
		{
			audit.trueCostIncreaseAcceptedCount++;//候选增量费用高于参考的次数
		}
	}

	private static void increment(Map<String, Integer> counts, String key)
	{
		Integer count = counts.get(key);
		counts.put(key, Integer.valueOf(count == null ? 1 : count.intValue() + 1));
	}//给某个标签的次数加 1

    private static boolean resourceLexicographicallyBetter(CandidatePotential a,VmCandidateView av,CandidatePotential b,VmCandidateView bv) {
        int result=Double.compare(a.committed.getIncrementalCost(),b.committed.getIncrementalCost());
        if(result!=0)return result<0;
        result=Integer.compare(a.finishTime,b.finishTime);if(result!=0)return result<0;
        return av.getCandidateIndex()<bv.getCandidateIndex();
    }
    private CandidatePotential admissionPotential(TaskCandidateView task,VmCandidateView candidate) {
        WTask w=task.getTask();double window=Math.max(1.0,w.getWorkFlowDeadline()-w.getWorkFlowArrival());
        double sub=Math.max(1.0,task.getSubDeadline()-StaticfinalTags.currentTime),scp=successorCriticalPath(w);
        double sd=Math.max(0.0,candidate.getEstimatedFinishTimeIfAssigned()-task.getSubDeadline())/sub;
        double wf=Math.max(0.0,candidate.getEstimatedFinishTimeIfAssigned()+scp-w.getWorkFlowDeadline())/window;
        double cp=Math.max(0.0,candidate.getEstimatedFinishTimeIfAssigned()+scp-task.getSubDeadline())/sub;
        boolean boot=candidate.getCandidateKind()==VmCandidateKind.LEASE_NEW_VM_TYPE
            && StaticfinalTags.currentTime+StaticfinalTags.createVmTime+w.getExecutionTimeWithConfidency()>task.getSubDeadline();
        return new CandidatePotential(candidate.getEstimatedFinishTimeIfAssigned(),sd,wf,(sd>0 || wf>0)?1:0,cp,0,0,0,0,
            task.getSubDeadline()-candidate.getEstimatedFinishTimeIfAssigned(),boot,CommittedIncrementalCostEstimator.estimate(task,candidate));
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
		private long resourceCandidateCountSum;
		private int maxResourceCandidateCount;
		private long resourceFullCandidateCountSum;
		private int maxFullResourceCandidateCount;
		private long prunedCandidateCount;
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
		public long getPrunedCandidateCount() { return prunedCandidateCount; }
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
