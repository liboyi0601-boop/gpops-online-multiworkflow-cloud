package ScheduleAgorithm;

/**
 * Source-compatible IC-PCPD2-style adapter used for reproducible open-source
 * runs when the legacy compiled IC-PCPD2 class is unavailable.
 *
 * <p>This adapter intentionally preserves online NOSF resource semantics rather
 * than shipping legacy bytecode.  Treat it as a reproducibility placeholder, not
 * an official IC-PCPD2 reproduction.</p>
 */
public class IC_PCPD2_Algorithms extends PolicyEnabledNosfAlgorithms
{
	public IC_PCPD2_Algorithms() throws Exception
	{
		super();
	}

	public void ScheduleWorkflow_By_IC_PCPD2()
	{
		ScheduleWorkflow_By_NOSF();
	}
}
