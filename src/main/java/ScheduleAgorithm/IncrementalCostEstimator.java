package ScheduleAgorithm;

import share.StaticfinalTags;
import vmInfo.SaaSVm;
import vmInfo.VmResource.VmParameter;

public final class IncrementalCostEstimator
{
	private IncrementalCostEstimator()
	{
	}

	public static double estimate(TaskCandidateView task, VmCandidateView candidate)
	{
		if(candidate.getCandidateKind() == VmCandidateKind.EXISTING_VM)
		{
			return estimateExistingVm(candidate);
		}
		return estimateNewVm(task, candidate);
	}

	private static double estimateExistingVm(VmCandidateView candidate)
	{
		SaaSVm vm = candidate.getTargetVm();
		if(vm == null)
		{
			return candidate.getEstimatedCostIfAssigned();
		}
		int oldEnd = plannedBillingEnd(vm, currentPlannedFinish(vm));
		int newEnd = plannedBillingEnd(vm, Math.max(currentPlannedFinish(vm), candidate.getEstimatedFinishTimeIfAssigned()));
		return Math.max(0.0, ((newEnd - oldEnd) * vm.getVmPrice()) / StaticfinalTags.VmSlot);
	}

	private static double estimateNewVm(TaskCandidateView task, VmCandidateView candidate)
	{
		VmParameter parameter = VmParameter.valueOf(candidate.getNewVmType());
		if(parameter == null)
		{
			return candidate.getEstimatedCostIfAssigned();
		}
		int executionTime = Math.max(1, candidate.getEstimatedFinishTimeIfAssigned()
				- candidate.getEstimatedReadyStartTime());
		int billedDuration = ceilToSlot(executionTime);
		return (billedDuration * parameter.getPrice()) / StaticfinalTags.VmSlot;
	}

	private static int currentPlannedFinish(SaaSVm vm)
	{
		int finish = vm.getFinishTime();
		if(finish < 0)
		{
			finish = vm.getReadyTime();
		}
		if(finish < vm.getVmStartWorkTime())
		{
			finish = vm.getVmStartWorkTime();
		}
		return finish;
	}

	private static int plannedBillingEnd(SaaSVm vm, int plannedFinish)
	{
		int elapsed = Math.max(0, plannedFinish - vm.getVmStartWorkTime());
		if(elapsed == 0)
		{
			return vm.getVmStartWorkTime();
		}
		return vm.getVmStartWorkTime() + ceilToSlot(elapsed);
	}

	private static int ceilToSlot(int duration)
	{
		int slot = Math.max(1, StaticfinalTags.VmSlot);
		int slots = (duration + slot - 1) / slot;
		return Math.max(slot, slots * slot);
	}
}
