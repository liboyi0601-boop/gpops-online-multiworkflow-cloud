# Metrics

| Metric | Meaning |
| --- | --- |
| Total rental cost | Sum of rental charges over the simulation |
| Positive time violation | Total positive workflow lateness divided by the total workflow deadline budget |
| Deadline-miss ratio | Share of workflows finishing after their deadlines |
| Success rate | Percentage of workflows meeting their deadlines |
| Scheduling overhead | Cumulative scheduler time per task |

Positive time violation uses the workflow's budget from arrival to deadline.
The positive part makes an early finish contribute zero. The simulator also
records signed time violation and per-decision latency summaries.

The [metric implementation](../src/main/java/ScheduleAgorithm/UnifiedRunMetrics.java)
defines the reported fields and units. The
[analysis script](../scripts/analyze_unified.py) computes seed-block summaries
and paired comparisons.
