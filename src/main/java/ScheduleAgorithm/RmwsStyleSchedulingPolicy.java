package ScheduleAgorithm;

import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import share.StaticfinalTags;
import workflow.ConstraintWTask;
import workflow.WTask;

public final class RmwsStyleSchedulingPolicy implements HierarchicalSchedulingPolicy, LightweightSchedulingPolicy
{
	private final Map<WTask, Double> upwardRankCache = new IdentityHashMap<WTask, Double>();

	public boolean requiresSchedulingState()
	{
		return false;
	}

	public TaskSelection selectTask(TaskCandidateSet taskSet, SchedulingState state)
	{
		TaskCandidateView selected = null;
		double bestScore = Double.NEGATIVE_INFINITY;
		for(TaskCandidateView candidate: taskSet.getCandidates())
		{
			WTask task = candidate.getTask();
			if(task.getAllocatedFlag() || task.getFinishFlag())
			{
				continue;
			}
			double score = taskPriority(task);
			if(score > bestScore)
			{
				bestScore = score;
				selected = candidate;
			}
		}
		if(selected == null)
		{
			throw new IllegalStateException("No valid RMWS-style task candidate found");
		}
		return new TaskSelection(selected.getCandidateIndex(), selected);
	}

	public ResourceSelection selectResource(TaskCandidateView selectedTask, VmCandidateSet vmSet, SchedulingState state)
	{
		VmCandidateView selected = null;
		double bestScore = Double.NEGATIVE_INFINITY;
		for(VmCandidateView candidate: vmSet.getCandidates())
		{
			double score = resourceFitness(selectedTask, candidate);
			if(score > bestScore)
			{
				bestScore = score;
				selected = candidate;
			}
		}
		if(selected == null)
		{
			throw new IllegalStateException("No valid RMWS-style resource candidate found");
		}
		return new ResourceSelection(selected.getCandidateIndex(), selected);
	}

	private double taskPriority(WTask task)
	{
		double slackWindow = Math.max(1.0, task.getSubDeadLine() - StaticfinalTags.currentTime);
		double finishRisk = clamp01((task.getEarliestFinishTime() - task.getSubDeadLine()) / slackWindow + 0.5);
		double slackUrgency = clamp01(1.0 - (task.getSubDeadLine() - task.getEarliestFinishTime())
				/ Math.max(1.0, task.getSubDeadLine() - task.getEarliestStartTime()));
		double latestFinishRisk = clamp01((StaticfinalTags.currentTime + task.getExecutionTimeWithConfidency()
				- task.getLeastFinishTime()) / Math.max(1.0, slackWindow) + 0.5);
		double upwardRank = upwardRank(task, new HashSet<WTask>());
		double normalizedRank = clamp01(upwardRank / Math.max(1.0, upwardRank + slackWindow));
		double successorPressure = clamp01(task.getSuccessorTaskList().size() / 8.0);
		double pectUrgency = 1.0 / Math.max(1.0, task.getEarliestFinishTime() + 1.0);
		return 0.25 * slackUrgency
				+ 0.22 * latestFinishRisk
				+ 0.18 * finishRisk
				+ 0.18 * normalizedRank
				+ 0.12 * successorPressure
				+ 0.05 * pectUrgency;
	}

	private double upwardRank(WTask task, Set<WTask> seen)
	{
		if(task == null || seen.contains(task))
		{
			return 0.0;
		}
		Double cached = upwardRankCache.get(task);
		if(cached != null)
		{
			return cached.doubleValue();
		}
		seen.add(task);
		double maxSuccessor = 0.0;
		for(ConstraintWTask successor: task.getSuccessorTaskList())
		{
			double dataPressure = successor.getDataSize() / Math.max(1.0, StaticfinalTags.bandwidth);
			double rank = dataPressure + upwardRank(successor.getWTask(), seen);
			if(rank > maxSuccessor)
			{
				maxSuccessor = rank;
			}
		}
		seen.remove(task);
		double rank = task.getExecutionTimeWithConfidency() + maxSuccessor;
		upwardRankCache.put(task, Double.valueOf(rank));
		return rank;
	}

	private double resourceFitness(TaskCandidateView taskView, VmCandidateView candidate)
	{
		double subDeadline = Math.max(1.0, taskView.getSubDeadline());
		double finishRisk = clamp01((candidate.getEstimatedFinishTimeIfAssigned() - taskView.getSubDeadline())
				/ Math.max(1.0, taskView.getSubDeadline() - StaticfinalTags.currentTime) + 0.5);
		double deadlineSafe = candidate.getFeasibleUnderSubDeadline() ? 1.0 : 0.0;
		double costScore = 1.0 / (1.0 + Math.max(0.0, candidate.getEstimatedCostIfAssigned()));
		double finishScore = 1.0 / (1.0 + Math.max(0.0, candidate.getEstimatedFinishTimeIfAssigned() / subDeadline));
		double reuseScore = candidate.getCandidateKind() == VmCandidateKind.EXISTING_VM ? 1.0 : 0.0;
		double idleFit = clamp01((candidate.getIdleGapFitScore() + 1000.0) / 2000.0);
		return 0.34 * deadlineSafe
				+ 0.24 * (1.0 - finishRisk)
				+ 0.18 * costScore
				+ 0.12 * finishScore
				+ 0.08 * reuseScore
				+ 0.04 * idleFit;
	}

	private double clamp01(double value)
	{
		if(Double.isNaN(value) || Double.isInfinite(value))
		{
			return 0.0;
		}
		if(value < 0.0)
		{
			return 0.0;
		}
		if(value > 1.0)
		{
			return 1.0;
		}
		return value;
	}
}
