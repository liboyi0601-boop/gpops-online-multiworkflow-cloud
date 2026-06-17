package ScheduleAgorithm;

/**
 * Source-compatible ROSA-style adapter used for reproducible open-source runs.
 *
 * <p>The original legacy project only retained ROSA as compiled bytecode.  This
 * adapter keeps the public runner interface runnable without shipping class
 * files.  It uses the RMWS-style online hierarchical policy as a transparent
 * online slack/risk baseline until an official ROSA source implementation is
 * available.</p>
 */
public class ROSA_Algorithms extends PolicyEnabledNosfAlgorithms
{
	public ROSA_Algorithms() throws Exception
	{
		super(new NoOpSchedulingTraceRecorder(), null, new RmwsStyleSchedulingPolicy());
	}

	public void ScheduleWorkflow_By_ROSA()
	{
		ScheduleWorkflow_By_NOSF();
	}
}
