package ScheduleAgorithm;

import share.StaticfinalTags;
import vmInfo.SaaSVm;
import vmInfo.VmResource.VmParameter;

public final class CommittedIncrementalCostEstimator
{
	private CommittedIncrementalCostEstimator()
	{
	}

	public static Estimate estimate(TaskCandidateView task, VmCandidateView candidate)
	{
		if(candidate.getCandidateKind() == VmCandidateKind.EXISTING_VM)
		{
			return estimateExisting(candidate);
		}
		return estimateNewVm(task, candidate);
	}

	private static Estimate estimateExisting(VmCandidateView candidate)
	{
		SaaSVm vm = candidate.getTargetVm();
		if(vm == null)
		{
			return new Estimate(0, 0, 0, 0, 0, false, false, 0, candidate.getEstimatedCostIfAssigned());
		}

		int currentPlannedFinish = currentPlannedFinish(vm);
		int oldCommittedEnd = committedBoundary(vm.getVmStartWorkTime(),
				Math.max(Math.max(StaticfinalTags.currentTime, currentPlannedFinish), vm.getVmStartWorkTime()));
		int newCommittedEnd = committedBoundary(vm.getVmStartWorkTime(),
				Math.max(currentPlannedFinish, candidate.getEstimatedFinishTimeIfAssigned()));
		double oldCost = billedCost(vm.getVmStartWorkTime(), oldCommittedEnd, vm.getVmPrice());
		double newCost = billedCost(vm.getVmStartWorkTime(), newCommittedEnd, vm.getVmPrice());
		double incrementalCost = Math.max(0.0, newCost - oldCost);
		double paidResidualBefore = Math.max(0.0, oldCommittedEnd - Math.max(StaticfinalTags.currentTime,
				currentPlannedFinish));
		double paidResidualAfter = Math.max(0.0, oldCommittedEnd - candidate.getEstimatedFinishTimeIfAssigned());
		boolean fitsPaidResidual = candidate.getEstimatedFinishTimeIfAssigned() <= oldCommittedEnd;
		boolean extendsBillingEnd = newCommittedEnd > oldCommittedEnd;
		return new Estimate(oldCommittedEnd, newCommittedEnd, paidResidualBefore, paidResidualAfter,
				0, fitsPaidResidual, extendsBillingEnd, 0, incrementalCost);
	}

	private static Estimate estimateNewVm(TaskCandidateView task, VmCandidateView candidate)
	{
		VmParameter parameter = VmParameter.valueOf(candidate.getNewVmType());
		if(parameter == null)
		{
			return new Estimate(0, 0, 0, 0, 0, false, true, 0, candidate.getEstimatedCostIfAssigned());
		}
		int leaseOrigin = Math.addExact(StaticfinalTags.currentTime, StaticfinalTags.createVmTime);
		long duration = Math.max(1L, (long)candidate.getEstimatedFinishTimeIfAssigned()
				- candidate.getEstimatedReadyStartTime());
		long workStart = Math.max((long)leaseOrigin, candidate.getEstimatedReadyStartTime());
		// Billing begins when the VM is boot-ready, including idle data wait.
		long leaseDuration = Math.subtractExact(Math.addExact(workStart, duration), leaseOrigin);
		int billedDuration = ceilToSlot(leaseDuration);
		int committedEnd = Math.toIntExact(Math.addExact((long)leaseOrigin, billedDuration));
		double incrementalCost = (billedDuration * parameter.getPrice()) / Math.max(1, StaticfinalTags.VmSlot);
		return new Estimate(leaseOrigin,
				committedEnd, 0.0, 0.0, billedDuration,
				false, true, billedDuration, incrementalCost);
	}

	private static int currentPlannedFinish(SaaSVm vm)
	{
		int finish = vm.getFinishTime();
		if(finish < 0)
		{
			finish = vm.getReadyTime();
		}
		return Math.max(finish, vm.getVmStartWorkTime());
	}

	private static int committedBoundary(int start, int time)
	{
		int slot = Math.max(1, StaticfinalTags.VmSlot);
		if(time <= start)
		{
			return start + slot;
		}
		int elapsed = time - start;
		int slots = (elapsed + slot - 1) / slot;
		return start + Math.max(1, slots) * slot;
	}

	private static int ceilToSlot(long duration)
	{
		long slot = Math.max(1, StaticfinalTags.VmSlot);
		long slots = Math.max(1L, Math.addExact(duration, slot - 1) / slot);
		return Math.toIntExact(Math.multiplyExact(slots, slot));
	}

	private static double billedCost(int start, int end, double price)
	{
		return Math.max(0.0, ((end - start) * price) / StaticfinalTags.VmSlot);
	}

	public static final class Estimate
	{
		private final int oldCommittedEnd;
		private final int newCommittedEnd;
		private final double paidResidualBefore;
		private final double paidResidualAfter;
		private final int newVmBilledDuration;
		private final boolean fitsPaidResidual;
		private final boolean extendsBillingEnd;
		private final int billedDuration;
		private final double incrementalCost;

		private Estimate(int oldCommittedEnd, int newCommittedEnd, double paidResidualBefore,
				double paidResidualAfter, int newVmBilledDuration, boolean fitsPaidResidual,
				boolean extendsBillingEnd, int billedDuration, double incrementalCost)
		{
			this.oldCommittedEnd = oldCommittedEnd;
			this.newCommittedEnd = newCommittedEnd;
			this.paidResidualBefore = paidResidualBefore;
			this.paidResidualAfter = paidResidualAfter;
			this.newVmBilledDuration = newVmBilledDuration;
			this.fitsPaidResidual = fitsPaidResidual;
			this.extendsBillingEnd = extendsBillingEnd;
			this.billedDuration = billedDuration;
			this.incrementalCost = incrementalCost;
		}

		public int getOldCommittedEnd() { return oldCommittedEnd; }
		public int getNewCommittedEnd() { return newCommittedEnd; }
		public double getPaidResidualBefore() { return paidResidualBefore; }
		public double getPaidResidualAfter() { return paidResidualAfter; }
		public int getNewVmBilledDuration() { return newVmBilledDuration; }
		public boolean getFitsPaidResidual() { return fitsPaidResidual; }
		public boolean getExtendsBillingEnd() { return extendsBillingEnd; }
		public int getBilledDuration() { return billedDuration; }
		public double getIncrementalCost() { return incrementalCost; }
	}
}
