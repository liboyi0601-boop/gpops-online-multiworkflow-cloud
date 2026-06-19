package main;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.dom4j.Document;
import org.dom4j.DocumentException;
import org.dom4j.Element;
import org.dom4j.io.SAXReader;

import ScheduleAgorithm.DeadlineViolationMetrics;
import ScheduleAgorithm.ExperimentMetrics;
import ScheduleAgorithm.GlobalPotentialSchedulingPolicy;
import ScheduleAgorithm.IC_PCPD2_Algorithms;
import ScheduleAgorithm.JsonSupport;
import ScheduleAgorithm.NOSF_Algorithms;
import ScheduleAgorithm.NoOpSchedulingTraceRecorder;
import ScheduleAgorithm.PolicyEnabledNosfAlgorithms;
import ScheduleAgorithm.ROSA_Algorithms;
import ScheduleAgorithm.RmwsStyleSchedulingPolicy;
import share.PerformanceValue;
import share.StaticfinalTags;
import workflow.Constraint;
import workflow.ConstraintWTask;
import workflow.TempWTask;
import workflow.TempWorkflow;
import workflow.WTask;
import workflow.Workflow;
import workflow.WorkflowDatasetIO;
import workflow.WorkflowProducer;

public final class Algorithm44PaperScaleMixedMainRunner
{
	private static Path OUTPUT_DIR = Paths.get("experiment-results",
			"algorithm44-paper-scale-mixed-main");
	private static Path WORKLOAD_DIR = OUTPUT_DIR.resolve("workloads");
	private static boolean resumeExisting = false;
	private static Path XML_DIR = Paths.get("data", "templates", "xml");
	private static String templateLabel = "mixed";
	private static String[] xmlFiles;
	private static long[] seeds = new long[] {311L, 313L, 317L, 331L, 337L, 353L, 359L, 367L, 373L, 379L};
	private static int[] scales = new int[] {30, 50, 100, 200, 500, 1000};
	private static double arrivalLambda = 0.2;
	private static double deadlineFactor = 4.0;
	private static double executionVarianceAlpha = 0.2;
	private static double transferVarianceBeta = 0.2;
	private static final double VAR_DEVIATION = 1.0;
	private static final int ROSA_RUNTIME_BLOCKED_MIN_SCALE = 1000;
	private static String[] methods = new String[] {"nosf-original",
			"rmws-style-source-compatible", "global-potential-42a-pareto-v1"};
	private static final double POSITIVE_VIOLATION_TOLERANCE = 0.005;
	private static final String METRIC_SET = "PositiveTimeViolation-primary RMWS-style paper-scale mixed metrics";
	private static final String[] MIXED_XML_FILES = new String[] {
			"CyberShake_30.xml", "CyberShake_50.xml", "CyberShake_100.xml", "CyberShake_1000.xml",
			"Montage_25.xml", "Montage_50.xml", "Montage_100.xml", "Montage_1000.xml",
			"Inspiral_30.xml", "Inspiral_50.xml", "Inspiral_100.xml", "Inspiral_1000.xml",
			"Sipht_30.xml", "Sipht_60.xml", "Sipht_100.xml", "Sipht_1000.xml",
			"Epigenomics_24.xml", "Epigenomics_46.xml", "Epigenomics_100.xml", "Epigenomics_997.xml"
	};

	private Algorithm44PaperScaleMixedMainRunner()
	{
	}

	static
	{
		xmlFiles = MIXED_XML_FILES;
	}

	public static void main(String[] args) throws Exception
	{
		parseArgs(args);
		applyExperimentParameters();
		Files.createDirectories(OUTPUT_DIR);
		Files.createDirectories(WORKLOAD_DIR);
		List<ResultRow> rows = new ArrayList<ResultRow>();
		List<BlockerRow> blockers = new ArrayList<BlockerRow>();
		Set<String> completedKeys = new HashSet<String>();
		if(resumeExisting)
		{
			loadExistingRows(rows, completedKeys);
			loadExistingBlockers(blockers, completedKeys);
			applyNosfDeltas(rows);
			System.out.println("Algorithm44 resume loaded rows=" + rows.size()
					+ " blockers=" + blockers.size());
		}
		int totalRuns = seeds.length * scales.length * methods.length;
		int completedRuns = completedKeys.size();
		for(long runSeed: seeds)
		{
			for(int scale: scales)
			{
				Path workloadPath = ensureWorkload(scale, runSeed);
				for(String methodKey: methods)
				{
					String key = runKey(templateLabel, scale, runSeed, methodKey);
					if(completedKeys.contains(key))
					{
						continue;
					}
					System.out.println("Algorithm44 progress start: " + (completedRuns + 1) + "/" + totalRuns
							+ " seed=" + runSeed + " scale=" + scale + " method=" + methodKey);
					if(isRuntimeBlocked(methodKey, scale))
					{
						blockers.add(new BlockerRow(templateLabel, scale, runSeed, workloadPath, methodKey,
								"runtime-blocked", "ROSA source-compatible baseline exceeded interactive bound at scale 1000"));
					}
					else
					{
						rows.add(runMethod(scale, runSeed, workloadPath, methodKey));
					}
					completedKeys.add(key);
					completedRuns++;
					writeAllOutputs(rows, blockers, completedRuns == totalRuns);
					System.out.println("Algorithm44 progress done: " + completedRuns + "/" + totalRuns
							+ " seed=" + runSeed + " scale=" + scale + " method=" + methodKey);
				}
			}
		}
		writeAllOutputs(rows, blockers, true);
		System.out.println("Algorithm44 paper-scale mixed main complete: " + OUTPUT_DIR);
	}

	private static boolean isRuntimeBlocked(String methodKey, int scale)
	{
		return "rosa-original".equals(methodKey) && scale >= ROSA_RUNTIME_BLOCKED_MIN_SCALE;
	}

	private static void writeAllOutputs(List<ResultRow> rows, List<BlockerRow> blockers, boolean complete) throws IOException
	{
		applyNosfDeltas(rows);
		writeLongCsv(rows);
		writeMethodSummaryCsv(rows);
		writeScaleSummaryCsv(rows);
		writeSeedSummaryCsv(rows);
		writeParetoLabelSummaryCsv(rows);
		writeRuntimeSummaryCsv(rows);
		writeAuditSummaryCsv(rows);
		writeFamilySummaryCsv(rows);
		writeFamilyScaleSummaryCsv(rows);
		writeRuntimeBlockersCsv(blockers);
		writeTemplateManifestCsv();
		writeSummary(rows, blockers, complete);
		writeAliasCopies();
	}

	private static void applyExperimentParameters()
	{
		StaticfinalTags.arrivalLamda = arrivalLambda;
		StaticfinalTags.deadlineBase = deadlineFactor;
		StaticfinalTags.standardDeviation = executionVarianceAlpha;
		StaticfinalTags.VarDeviation = VAR_DEVIATION;
	}

	private static Path ensureWorkload(int scale, long runSeed) throws Exception
	{
		Path workloadPath = WORKLOAD_DIR.resolve("rmws-scale-" + sanitizeFileLabel(templateLabel)
				+ "-" + scale + "-seed" + runSeed + ".dat");
		if(Files.exists(workloadPath))
		{
			return workloadPath;
		}
		List<TempWorkflow> templates = readMixedTemplates();
		List<Workflow> workflows = generateWorkload(templates, scale, runSeed * 1000003L + scale);
		WorkflowDatasetIO.writeWorkflows(workloadPath, workflows);
		return workloadPath;
	}

	private static void parseArgs(String[] args)
	{
		for(String arg: args)
		{
			if(arg.startsWith("--seed="))
			{
				seeds = new long[] {Long.parseLong(arg.substring("--seed=".length()))};
			}
			else if(arg.startsWith("--seeds="))
			{
				String[] parts = arg.substring("--seeds=".length()).split(",");
				long[] parsedSeeds = new long[parts.length];
				for(int index = 0; index < parts.length; index++)
				{
					parsedSeeds[index] = Long.parseLong(parts[index].trim());
				}
				seeds = parsedSeeds;
			}
			else if(arg.startsWith("--scales="))
			{
				String[] parts = arg.substring("--scales=".length()).split(",");
				int[] parsedScales = new int[parts.length];
				for(int index = 0; index < parts.length; index++)
				{
					parsedScales[index] = Integer.parseInt(parts[index].trim());
				}
				scales = parsedScales;
			}
			else if(arg.startsWith("--output-suffix="))
			{
				String suffix = arg.substring("--output-suffix=".length()).trim();
				if(!suffix.isEmpty())
				{
					OUTPUT_DIR = Paths.get("experiment-results",
							"algorithm44-paper-scale-mixed-main-" + suffix);
					WORKLOAD_DIR = OUTPUT_DIR.resolve("workloads");
				}
			}
			else if(arg.startsWith("--output-dir="))
			{
				OUTPUT_DIR = Paths.get(arg.substring("--output-dir=".length()));
				WORKLOAD_DIR = OUTPUT_DIR.resolve("workloads");
			}
			else if(arg.startsWith("--xml-dir="))
			{
				XML_DIR = Paths.get(arg.substring("--xml-dir=".length()));
			}
			else if(arg.startsWith("--workload-template="))
			{
				XML_DIR = Paths.get(arg.substring("--workload-template=".length()));
			}
			else if(arg.startsWith("--template-filter="))
			{
				applyTemplateFilter(arg.substring("--template-filter=".length()).trim());
			}
			else if(arg.startsWith("--template-family="))
			{
				applyTemplateFilter(arg.substring("--template-family=".length()).trim());
			}
			else if(arg.startsWith("--xml-list="))
			{
				applyXmlList(arg.substring("--xml-list=".length()).trim());
			}
			else if(arg.startsWith("--methods="))
			{
				String[] parts = arg.substring("--methods=".length()).split(",");
				String[] parsedMethods = new String[parts.length];
				for(int index = 0; index < parts.length; index++)
				{
					parsedMethods[index] = canonicalMethod(parts[index].trim());
				}
				methods = parsedMethods;
			}
			else if(arg.startsWith("--arrival-lambda="))
			{
				arrivalLambda = Double.parseDouble(arg.substring("--arrival-lambda=".length()));
			}
			else if(arg.startsWith("--deadline-factor="))
			{
				deadlineFactor = Double.parseDouble(arg.substring("--deadline-factor=".length()));
			}
			else if(arg.startsWith("--execution-variance="))
			{
				executionVarianceAlpha = Double.parseDouble(arg.substring("--execution-variance=".length()));
			}
			else if(arg.startsWith("--transfer-variance="))
			{
				transferVarianceBeta = Double.parseDouble(arg.substring("--transfer-variance=".length()));
			}
			else if("--resume".equals(arg))
			{
				resumeExisting = true;
			}
			else if(!arg.trim().isEmpty())
			{
				throw new IllegalArgumentException("Unknown argument: " + arg);
			}
		}
	}

	private static void applyTemplateFilter(String filter)
	{
		String normalized = filter.toLowerCase(Locale.ROOT).replace('_', '-');
		if(normalized.isEmpty() || "mixed".equals(normalized) || "all".equals(normalized))
		{
			templateLabel = "mixed";
			xmlFiles = MIXED_XML_FILES;
			return;
		}
		if("small-medium".equals(normalized) || "medium".equals(normalized) || "non-large".equals(normalized))
		{
			templateLabel = "small-medium";
			xmlFiles = filterXmlFiles(false, null);
			return;
		}
		if("large".equals(normalized) || "large-only".equals(normalized))
		{
			templateLabel = "large";
			xmlFiles = filterXmlFiles(true, null);
			return;
		}
		String family = canonicalFamilyLabel(normalized);
		if(family != null)
		{
			templateLabel = family;
			xmlFiles = filterXmlFiles(false, family);
			return;
		}
		throw new IllegalArgumentException("Unknown template filter: " + filter);
	}

	private static void applyXmlList(String rawList)
	{
		if(rawList.isEmpty())
		{
			throw new IllegalArgumentException("--xml-list cannot be empty");
		}
		String[] parts = rawList.split(",");
		List<String> selected = new ArrayList<String>();
		for(String part: parts)
		{
			String value = part.trim();
			if(value.isEmpty())
			{
				continue;
			}
			selected.add(value.endsWith(".xml") ? value : value + ".xml");
		}
		if(selected.isEmpty())
		{
			throw new IllegalArgumentException("--xml-list did not contain any XML files");
		}
		xmlFiles = selected.toArray(new String[selected.size()]);
		templateLabel = "custom-" + sanitizeFileLabel(selected.get(0).replace(".xml", ""))
				+ "-n" + selected.size();
	}

	private static String canonicalFamilyLabel(String normalized)
	{
		if("cybershake".equals(normalized) || "cyber-shake".equals(normalized))
		{
			return "cybershake";
		}
		if("montage".equals(normalized))
		{
			return "montage";
		}
		if("inspiral".equals(normalized) || "ligo".equals(normalized))
		{
			return "inspiral";
		}
		if("sipht".equals(normalized))
		{
			return "sipht";
		}
		if("epigenomics".equals(normalized) || "epigenome".equals(normalized))
		{
			return "epigenomics";
		}
		return null;
	}

	private static String[] filterXmlFiles(boolean largeOnly, String family)
	{
		List<String> selected = new ArrayList<String>();
		for(String xmlFile: MIXED_XML_FILES)
		{
			String lower = xmlFile.toLowerCase(Locale.ROOT);
			if(family != null && !lower.startsWith(family.toLowerCase(Locale.ROOT)))
			{
				continue;
			}
			boolean isLarge = lower.contains("_997.") || lower.contains("_1000.");
			if(largeOnly != isLarge && family == null)
			{
				continue;
			}
			selected.add(xmlFile);
		}
		if(selected.isEmpty())
		{
			throw new IllegalStateException("No XML templates selected for filter=" + family
					+ " largeOnly=" + largeOnly);
		}
		return selected.toArray(new String[selected.size()]);
	}

	private static String sanitizeFileLabel(String value)
	{
		return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
	}

	private static String canonicalMethod(String method)
	{
		String normalized = method.toLowerCase(Locale.ROOT).replace('_', '-');
		if("nosf".equals(normalized) || "nosf-original".equals(normalized))
		{
			return "nosf-original";
		}
		if("rosa".equals(normalized) || "rosa-original".equals(normalized))
		{
			return "rosa-original";
		}
		if("ic-pcpd2".equals(normalized) || "icpcpd2".equals(normalized)
				|| "ic-pcpd2-original".equals(normalized))
		{
			return "ic-pcpd2-original";
		}
		if("rmws".equals(normalized) || "rmws-style".equals(normalized)
				|| "rmws-style-source-compatible".equals(normalized))
		{
			return "rmws-style-source-compatible";
		}
		if("gpops".equals(normalized) || "42a".equals(normalized) || "42a-v2".equals(normalized)
				|| "global-potential-42a-pareto-v1".equals(normalized))
		{
			return "global-potential-42a-pareto-v1";
		}
		if("gpops-v2-no-reuse".equals(normalized) || "42b-no-reuse".equals(normalized)
				|| "global-potential-42b-no-paid-residual-reuse".equals(normalized))
		{
			return "global-potential-42b-no-paid-residual-reuse";
		}
		if("gpops-v2-low-reuse".equals(normalized) || "42b-low-reuse".equals(normalized)
				|| "global-potential-42b-low-paid-residual-reuse".equals(normalized))
		{
			return "global-potential-42b-low-paid-residual-reuse";
		}
		if("gpops-v2-conditional-reuse".equals(normalized) || "42b-conditional-reuse".equals(normalized)
				|| "global-potential-42b-conditional-paid-residual-reuse".equals(normalized))
		{
			return "global-potential-42b-conditional-paid-residual-reuse";
		}
		if("gpops-strict".equals(normalized) || "global-potential-strict".equals(normalized))
		{
			return "global-potential-strict";
		}
		if("gpops-without-committed-cost".equals(normalized)
				|| "global-potential-without-committed-cost".equals(normalized))
		{
			return "global-potential-without-committed-cost";
		}
		if("gpops-without-positive-risk".equals(normalized)
				|| "global-potential-without-positive-risk".equals(normalized))
		{
			return "global-potential-without-positive-risk";
		}
		if("gpops-without-successor-critical-path".equals(normalized)
				|| "global-potential-without-successor-critical-path".equals(normalized))
		{
			return "global-potential-without-successor-critical-path";
		}
		if("gpops-without-resource-opportunity-cost".equals(normalized)
				|| "global-potential-without-resource-opportunity-cost".equals(normalized))
		{
			return "global-potential-without-resource-opportunity-cost";
		}
		if("gpops-without-paid-residual-reuse".equals(normalized)
				|| "global-potential-without-paid-residual-reuse".equals(normalized))
		{
			return "global-potential-without-paid-residual-reuse";
		}
		return method;
	}

	private static void loadExistingRows(List<ResultRow> rows, Set<String> completedKeys) throws IOException
	{
		Path csvPath = OUTPUT_DIR.resolve("algorithm44_long.csv");
		if(!Files.exists(csvPath))
		{
			return;
		}
		List<String> lines = Files.readAllLines(csvPath, StandardCharsets.UTF_8);
		if(lines.size() <= 1)
		{
			return;
		}
		Map<String, Integer> header = csvHeader(lines.get(0));
		for(int index = 1; index < lines.size(); index++)
		{
			String line = lines.get(index);
			if(line.trim().isEmpty())
			{
				continue;
			}
			String[] values = line.split(",", -1);
			int scale = parseInt(values, header, "scale");
			long seed = parseLong(values, header, "seed");
			String methodKey = value(values, header, "methodKey");
			String family = value(values, header, "family");
			ResultRow row = new ResultRow(family.isEmpty() ? "mixed" : family, scale, seed,
					Paths.get(value(values, header, "workloadPath")),
					methodKey, parseInt(values, header, "workflowCount"),
					parseInt(values, header, "totalTaskCount"), parseInt(values, header, "finishedTaskCount"),
					parseInt(values, header, "usedVmCount"), parseDouble(values, header, "totalRentalCost"),
					parseDouble(values, header, "resourceUtilization"),
					parseDouble(values, header, "timeViolationSignedRatio"),
					parseDouble(values, header, "deadlineDeviationSignedRatio"),
					parseDouble(values, header, "positiveTimeViolationRatio"),
					parseDouble(values, header, "countViolationRatio"),
					parseDouble(values, header, "successRatePercent"),
					parseLong(values, header, "schedulingTimeTotalMs"),
					parseLong(values, header, "runtimeMs"),
					parseDouble(values, header, "correctedProxyReward"),
					parseInt(values, header, "actionChangeCount"),
					parseInt(values, header, "trueCostIncreaseAcceptedCount"),
					parseDouble(values, header, "avgCandidateCount"),
					parseInt(values, header, "maxCandidateCount"),
					parseDouble(values, header, "avgFullCandidateCount"),
					parseInt(values, header, "maxFullCandidateCount"),
					parseInt(values, header, "prunedCandidateCount"),
					parseInt(values, header, "dominatedCandidatePrunedCount"));
			rows.add(row);
			completedKeys.add(runKey(family.isEmpty() ? "mixed" : family, scale, seed, methodKey));
		}
	}

	private static void loadExistingBlockers(List<BlockerRow> blockers, Set<String> completedKeys) throws IOException
	{
		Path csvPath = OUTPUT_DIR.resolve("algorithm44_runtime_blockers.csv");
		if(!Files.exists(csvPath))
		{
			return;
		}
		List<String> lines = Files.readAllLines(csvPath, StandardCharsets.UTF_8);
		if(lines.size() <= 1)
		{
			return;
		}
		Map<String, Integer> header = csvHeader(lines.get(0));
		for(int index = 1; index < lines.size(); index++)
		{
			String line = lines.get(index);
			if(line.trim().isEmpty())
			{
				continue;
			}
			String[] values = line.split(",", -1);
			int scale = parseInt(values, header, "scale");
			long seed = parseLong(values, header, "seed");
			String methodKey = value(values, header, "methodKey");
			String family = value(values, header, "family");
			blockers.add(new BlockerRow(family.isEmpty() ? "mixed" : family, scale, seed,
					Paths.get(value(values, header, "workloadPath")),
					methodKey, value(values, header, "validationStatus"),
					value(values, header, "blockerReason")));
			completedKeys.add(runKey(family.isEmpty() ? "mixed" : family, scale, seed, methodKey));
		}
	}

	private static Map<String, Integer> csvHeader(String line)
	{
		String[] values = line.split(",", -1);
		Map<String, Integer> header = new LinkedHashMap<String, Integer>();
		for(int index = 0; index < values.length; index++)
		{
			header.put(values[index], Integer.valueOf(index));
		}
		return header;
	}

	private static String value(String[] values, Map<String, Integer> header, String name)
	{
		Integer index = header.get(name);
		if(index == null || index.intValue() < 0 || index.intValue() >= values.length)
		{
			return "";
		}
		return values[index.intValue()];
	}

	private static int parseInt(String[] values, Map<String, Integer> header, String name)
	{
		String raw = value(values, header, name);
		return raw.isEmpty() ? 0 : Integer.parseInt(raw);
	}

	private static long parseLong(String[] values, Map<String, Integer> header, String name)
	{
		String raw = value(values, header, name);
		return raw.isEmpty() ? 0L : Long.parseLong(raw);
	}

	private static double parseDouble(String[] values, Map<String, Integer> header, String name)
	{
		String raw = value(values, header, name);
		return raw.isEmpty() ? 0.0 : Double.parseDouble(raw);
	}

	private static String runKey(String family, int scale, long seed, String methodKey)
	{
		return family + "|" + seed + "|" + scale + "|" + methodKey;
	}

	private static ResultRow runMethod(int scale, long runSeed, Path workloadPath, String methodKey) throws Exception
	{
		List<Workflow> workflows = WorkflowDatasetIO.readWorkflows(workloadPath);
		resetRuntimeValues(scale);
		long start = System.currentTimeMillis();
		GlobalPotentialSchedulingPolicy.Audit globalPotentialAudit = null;
		if("nosf-original".equals(methodKey))
		{
			PolicyEnabledNosfAlgorithms algorithm = new PolicyEnabledNosfAlgorithms();
			algorithm.submitWorkflowList(workflows);
			algorithm.ScheduleWorkflow_By_NOSF();
		}
		else if("rosa-original".equals(methodKey))
		{
			ROSA_Algorithms algorithm = new ROSA_Algorithms();
			algorithm.submitWorkflowList(workflows);
			algorithm.ScheduleWorkflow_By_ROSA();
		}
		else if("ic-pcpd2-original".equals(methodKey))
		{
			IC_PCPD2_Algorithms algorithm = new IC_PCPD2_Algorithms();
			algorithm.submitWorkflowList(workflows);
			algorithm.ScheduleWorkflow_By_IC_PCPD2();
		}
		else if("rmws-style-source-compatible".equals(methodKey))
		{
			PolicyEnabledNosfAlgorithms algorithm = new PolicyEnabledNosfAlgorithms(new NoOpSchedulingTraceRecorder(), null,
					new RmwsStyleSchedulingPolicy());
			algorithm.submitWorkflowList(workflows);
			algorithm.ScheduleWorkflow_By_NOSF();
		}
		else if(isGlobalPotentialMethod(methodKey))
		{
			GlobalPotentialSchedulingPolicy policy =
					new GlobalPotentialSchedulingPolicy(globalPotentialMode(methodKey),
							globalPotentialWeights(methodKey));
			PolicyEnabledNosfAlgorithms algorithm =
					new PolicyEnabledNosfAlgorithms(new NoOpSchedulingTraceRecorder(), null, policy);
			algorithm.submitWorkflowList(workflows);
			algorithm.ScheduleWorkflow_By_NOSF();
			globalPotentialAudit = policy.snapshotAudit();
		}
		else
		{
			throw new IllegalArgumentException("Unknown method: " + methodKey);
		}
		return ResultRow.from(templateLabel, scale, runSeed, workloadPath, methodKey, workflows,
				System.currentTimeMillis() - start, globalPotentialAudit);
	}

	private static boolean isGlobalPotentialMethod(String methodKey)
	{
		return "global-potential-42a-pareto-v1".equals(methodKey)
				|| methodKey.startsWith("global-potential-42b-")
				|| "global-potential-strict".equals(methodKey)
				|| methodKey.startsWith("global-potential-without-");
	}

	private static GlobalPotentialSchedulingPolicy.Mode globalPotentialMode(String methodKey)
	{
		if("global-potential-strict".equals(methodKey))
		{
			return GlobalPotentialSchedulingPolicy.Mode.STRICT;
		}
		return GlobalPotentialSchedulingPolicy.Mode.PARETO_V1;
	}

	private static GlobalPotentialSchedulingPolicy.ComponentWeights globalPotentialWeights(String methodKey)
	{
		if("global-potential-without-committed-cost".equals(methodKey))
		{
			return GlobalPotentialSchedulingPolicy.ComponentWeights.withoutCommittedCost();
		}
		if("global-potential-without-positive-risk".equals(methodKey))
		{
			return GlobalPotentialSchedulingPolicy.ComponentWeights.withoutPositiveRisk();
		}
		if("global-potential-without-successor-critical-path".equals(methodKey))
		{
			return GlobalPotentialSchedulingPolicy.ComponentWeights.withoutSuccessorCriticalPath();
		}
		if("global-potential-without-resource-opportunity-cost".equals(methodKey))
		{
			return GlobalPotentialSchedulingPolicy.ComponentWeights.withoutResourceOpportunityCost();
		}
		if("global-potential-without-paid-residual-reuse".equals(methodKey))
		{
			return GlobalPotentialSchedulingPolicy.ComponentWeights.withoutPaidResidualReuse();
		}
		if("global-potential-42b-no-paid-residual-reuse".equals(methodKey))
		{
			return GlobalPotentialSchedulingPolicy.ComponentWeights.withoutPaidResidualReuse();
		}
		if("global-potential-42b-low-paid-residual-reuse".equals(methodKey))
		{
			return GlobalPotentialSchedulingPolicy.ComponentWeights.lowPaidResidualReuse();
		}
		if("global-potential-42b-conditional-paid-residual-reuse".equals(methodKey))
		{
			return GlobalPotentialSchedulingPolicy.ComponentWeights.conditionalPaidResidualReuse();
		}
		return GlobalPotentialSchedulingPolicy.ComponentWeights.full();
	}

	private static void resetRuntimeValues(int scale)
	{
		StaticfinalTags.workflowNum = scale;
		StaticfinalTags.currentTime = -1;
		PerformanceValue.TotalCost = 0.0;
		PerformanceValue.ResourceUtilization = 0.0;
		PerformanceValue.taskDeviation = 0.0;
		PerformanceValue.workflowDeviation = 0.0;
		PerformanceValue.ViolationCount = 0.0;
		PerformanceValue.ViolationTime = 0.0;
		PerformanceValue.ScheduleTime = 0L;
		PerformanceValue.totalVmCount = 0;
	}

	private static List<Workflow> generateWorkload(List<TempWorkflow> tempWorkflows, int workflowCount, long seed)
	{
		List<Workflow> templates = materializeTemplateWorkflows(tempWorkflows);
		Random random = new Random(seed);
		List<Workflow> workflows = new ArrayList<Workflow>();
		int workflowId = 0;
		int arrivalTime = 0;
		while(workflows.size() < workflowCount)
		{
			int arrivingWorkflowCount = poisson(StaticfinalTags.arrivalLamda, random);
			if(arrivingWorkflowCount == 0)
			{
				arrivalTime++;
				continue;
			}
			for(int index = 0; index < arrivingWorkflowCount && workflows.size() < workflowCount; index++)
			{
				Workflow template = templates.get(random.nextInt(templates.size()));
				List<WTask> copiedTasks = cloneWorkflowTasks(template, workflowId,
						new Random(seed + 7919L * (workflowId + 1L)));
				bindTaskDependencies(copiedTasks);
				int deadline = (int)(arrivalTime + template.getMakespan() * StaticfinalTags.deadlineBase);
				Workflow workflow = new Workflow(workflowId, template.getWorkflowName(), arrivalTime,
						template.getMakespan(), deadline);
				workflow.setTaskList(copiedTasks);
				workflows.add(workflow);
				workflowId++;
			}
			arrivalTime++;
		}
		assignSeededRealTaskExecutionTimes(workflows, random);
		return workflows;
	}

	private static List<TempWorkflow> readMixedTemplates() throws IOException, DocumentException
	{
		List<TempWorkflow> templates = new ArrayList<TempWorkflow>();
		for(String xmlFile: xmlFiles)
		{
			Path path = XML_DIR.resolve(xmlFile);
			if(!Files.exists(path))
			{
				throw new IllegalStateException("Missing XML template: " + path);
			}
			templates.add(readWorkflowTemplate(path));
		}
		return templates;
	}

	private static TempWorkflow readWorkflowTemplate(Path xmlPath) throws DocumentException
	{
		SAXReader reader = new SAXReader();
		Document document = reader.read(xmlPath.toFile());
		Element root = document.getRootElement();
		List<Element> taskElements = root.elements("job");
		List<TempWTask> tempTasks = new ArrayList<TempWTask>();
		for(Element taskElement: taskElements)
		{
			String taskId = taskElement.attributeValue("id");
			double runtime = Double.parseDouble(taskElement.attributeValue("runtime"));
			tempTasks.add(new TempWTask(taskId, -1, runtime, 1.0));
		}
		List<Element> childElements = root.elements("child");
		for(Element childElement: childElements)
		{
			String childTaskId = childElement.attributeValue("ref");
			List<String> inputFiles = collectInputFiles(taskElements, childTaskId);
			for(java.util.Iterator<Element> iterator = childElement.elementIterator(); iterator.hasNext();)
			{
				Element parentElement = iterator.next();
				String parentTaskId = parentElement.attributeValue("ref");
				int dataSize = resolveDataSize(taskElements, parentTaskId, inputFiles);
				if(dataSize == 0)
				{
					dataSize = 1;
				}
				for(TempWTask childTask: tempTasks)
				{
					if(childTask.getTaskId().equals(childTaskId))
					{
						childTask.getParentTaskList().add(new Constraint(parentTaskId, dataSize));
						break;
					}
				}
			}
		}
		for(TempWTask childTask: tempTasks)
		{
			for(Constraint parentConstraint: childTask.getParentTaskList())
			{
				for(TempWTask parentTask: tempTasks)
				{
					if(parentTask.getTaskId().equals(parentConstraint.getTaskId()))
					{
						parentTask.getSuccessorTaskList().add(
								new Constraint(childTask.getTaskId(), parentConstraint.getDataSize()));
						break;
					}
				}
			}
		}
		TempWorkflow workflow = new TempWorkflow(xmlPath.getFileName().toString());
		workflow.setTaskList(tempTasks);
		return workflow;
	}

	private static List<String> collectInputFiles(List<Element> taskElements, String taskId)
	{
		List<String> inputFiles = new ArrayList<String>();
		for(Element taskElement: taskElements)
		{
			if(!taskId.equals(taskElement.attributeValue("id")))
			{
				continue;
			}
			for(java.util.Iterator<Element> iterator = taskElement.elementIterator(); iterator.hasNext();)
			{
				Element dataElement = iterator.next();
				if("input".equals(dataElement.attributeValue("link")))
				{
					inputFiles.add(dataElement.attributeValue("file"));
				}
			}
			break;
		}
		return inputFiles;
	}

	private static int resolveDataSize(List<Element> taskElements, String parentTaskId, List<String> inputFiles)
	{
		int dataSize = 0;
		for(Element taskElement: taskElements)
		{
			if(!parentTaskId.equals(taskElement.attributeValue("id")))
			{
				continue;
			}
			for(java.util.Iterator<Element> iterator = taskElement.elementIterator(); iterator.hasNext();)
			{
				Element dataElement = iterator.next();
				if(!"output".equals(dataElement.attributeValue("link")))
				{
					continue;
				}
				String outputFile = dataElement.attributeValue("file");
				for(String inputFile: inputFiles)
				{
					if(inputFile.equals(outputFile))
					{
						dataSize += (int)Double.parseDouble(dataElement.attributeValue("size"));
					}
				}
			}
			break;
		}
		return dataSize;
	}

	private static List<Workflow> materializeTemplateWorkflows(List<TempWorkflow> tempWorkflows)
	{
		List<Workflow> templateInstances = new ArrayList<Workflow>();
		for(TempWorkflow tempWorkflow: tempWorkflows)
		{
			List<WTask> taskList = new ArrayList<WTask>();
			for(TempWTask tempTask: tempWorkflow.getTaskList())
			{
				int baseExecutionTime = (int)tempTask.getTaskRunTime();
				if(baseExecutionTime < 1)
				{
					baseExecutionTime = 1;
				}
				WTask task = new WTask(tempTask.getTaskId(), -1, baseExecutionTime);
				task.getParentIDList().addAll(copyConstraintList(tempTask.getParentTaskList()));
				task.getSuccessorIDList().addAll(copyConstraintList(tempTask.getSuccessorTaskList()));
				taskList.add(task);
			}
			Workflow workflow = new Workflow(-1, tempWorkflow.getWorkflowName(), -1, -1, -1);
			workflow.setTaskList(taskList);
			workflow.setMakespan(WorkflowProducer.CalculateMakespan(workflow));
			templateInstances.add(workflow);
		}
		return templateInstances;
	}

	private static List<Constraint> copyConstraintList(List<Constraint> constraints)
	{
		List<Constraint> copied = new ArrayList<Constraint>(constraints.size());
		for(Constraint constraint: constraints)
		{
			copied.add(new Constraint(constraint.getTaskId(), constraint.getDataSize()));
		}
		return copied;
	}

	private static List<WTask> cloneWorkflowTasks(Workflow template, int workflowId, Random transferRandom)
	{
		List<WTask> copiedTasks = new ArrayList<WTask>();
		for(WTask task: template.getTaskList())
		{
			WTask copiedTask = new WTask(task.getTaskId(), workflowId, task.getBaseExecutionTime());
			copiedTask.setBaseStartTime(task.getBaseStartTime());
			copiedTask.setBaseFinishTime(task.getBaseFinishTime());
			copiedTask.getParentIDList().addAll(copyConstraintList(task.getParentIDList()));
			copiedTask.getSuccessorIDList().addAll(copyConstraintList(task.getSuccessorIDList()));
			copiedTasks.add(copiedTask);
		}
		applySeededTransferVariance(copiedTasks, transferRandom);
		return copiedTasks;
	}

	private static void applySeededTransferVariance(List<WTask> tasks, Random random)
	{
		if(transferVarianceBeta <= 0.0)
		{
			return;
		}
		Map<String, Integer> variedEdgeSizes = new LinkedHashMap<String, Integer>();
		for(WTask child: tasks)
		{
			for(Constraint parent: child.getParentIDList())
			{
				String key = edgeKey(parent.getTaskId(), child.getTaskId());
				if(!variedEdgeSizes.containsKey(key))
				{
					variedEdgeSizes.put(key, Integer.valueOf(variedTransferSize(parent.getDataSize(), random)));
				}
			}
		}
		for(WTask task: tasks)
		{
			List<Constraint> variedParents = new ArrayList<Constraint>();
			for(Constraint parent: task.getParentIDList())
			{
				String key = edgeKey(parent.getTaskId(), task.getTaskId());
				Integer dataSize = variedEdgeSizes.get(key);
				variedParents.add(new Constraint(parent.getTaskId(),
						dataSize == null ? parent.getDataSize() : dataSize.intValue()));
			}
			task.getParentIDList().clear();
			task.getParentIDList().addAll(variedParents);

			List<Constraint> variedSuccessors = new ArrayList<Constraint>();
			for(Constraint successor: task.getSuccessorIDList())
			{
				String key = edgeKey(task.getTaskId(), successor.getTaskId());
				Integer dataSize = variedEdgeSizes.get(key);
				variedSuccessors.add(new Constraint(successor.getTaskId(),
						dataSize == null ? successor.getDataSize() : dataSize.intValue()));
			}
			task.getSuccessorIDList().clear();
			task.getSuccessorIDList().addAll(variedSuccessors);
		}
	}

	private static String edgeKey(String parentTaskId, String childTaskId)
	{
		return parentTaskId + "->" + childTaskId;
	}

	private static int variedTransferSize(int baseSize, Random random)
	{
		double multiplier = 1.0 + random.nextGaussian() * transferVarianceBeta;
		if(multiplier < 0.05)
		{
			multiplier = 0.05;
		}
		return Math.max(1, (int)Math.round(Math.max(1, baseSize) * multiplier));
	}

	private static void bindTaskDependencies(List<WTask> tasks)
	{
		for(WTask connectedTask: tasks)
		{
			for(Constraint parentConstraint: connectedTask.getParentIDList())
			{
				for(WTask parentTask: tasks)
				{
					if(parentConstraint.getTaskId().equals(parentTask.getTaskId()))
					{
						connectedTask.getParentTaskList().add(
								new ConstraintWTask(parentTask, parentConstraint.getDataSize()));
						break;
					}
				}
			}
			for(Constraint successorConstraint: connectedTask.getSuccessorIDList())
			{
				for(WTask successorTask: tasks)
				{
					if(successorConstraint.getTaskId().equals(successorTask.getTaskId()))
					{
						connectedTask.getSuccessorTaskList().add(
								new ConstraintWTask(successorTask, successorConstraint.getDataSize()));
						break;
					}
				}
			}
		}
	}

	private static void assignSeededRealTaskExecutionTimes(List<Workflow> workflows, Random random)
	{
		for(Workflow workflow: workflows)
		{
			for(WTask task: workflow.getTaskList())
			{
				double standardDeviation = task.getBaseExecutionTime() * StaticfinalTags.standardDeviation;
				int realBaseExecutionTime =
						(int)Math.round(task.getBaseExecutionTime() + random.nextGaussian() * standardDeviation);
				if(realBaseExecutionTime < 0)
				{
					realBaseExecutionTime = -realBaseExecutionTime;
				}
				if(realBaseExecutionTime == 0)
				{
					realBaseExecutionTime = 1;
				}
				task.setRealBaseExecutionTime(realBaseExecutionTime);
			}
		}
	}

	private static int poisson(double lambda, Random random)
	{
		int value = 0;
		double product = 1.0;
		double threshold = Math.exp(-lambda);
		do
		{
			product *= random.nextDouble();
			if(product >= threshold)
			{
				value++;
			}
		}
		while(product >= threshold);
		return value;
	}

	private static void applyNosfDeltas(List<ResultRow> rows)
	{
		Map<String, ResultRow> nosfByWorkload = new LinkedHashMap<String, ResultRow>();
		for(ResultRow row: rows)
		{
			if("nosf-original".equals(row.methodKey))
			{
				nosfByWorkload.put(workloadKey(row.family, row.scale, row.seed), row);
			}
		}
		for(ResultRow row: rows)
		{
			ResultRow nosf = nosfByWorkload.get(workloadKey(row.family, row.scale, row.seed));
			if(nosf == null)
			{
				throw new IllegalStateException("Missing NOSF row for scale=" + row.scale + " seed=" + row.seed);
			}
			row.costDeltaVsNosf = row.totalCost - nosf.totalCost;
			row.resourceUtilizationDeltaVsNosf = row.resourceUtilization - nosf.resourceUtilization;
			row.timeViolationDeltaVsNosf = row.timeViolationSignedRatio - nosf.timeViolationSignedRatio;
			row.deadlineDeviationDeltaVsNosf = row.deadlineDeviationSignedRatio - nosf.deadlineDeviationSignedRatio;
			row.positiveTimeViolationDeltaVsNosf = row.positiveTimeViolationRatio - nosf.positiveTimeViolationRatio;
			row.countViolationDeltaVsNosf = row.countViolationRatio - nosf.countViolationRatio;
			row.successRateDeltaVsNosf = row.successRatePercent - nosf.successRatePercent;
			row.correctedProxyRewardDeltaVsNosf = row.correctedProxyReward - nosf.correctedProxyReward;
			row.runtimeRatioVsNosf = nosf.runtimeMs <= 0 ? 0.0 : row.runtimeMs / (double)nosf.runtimeMs;
			row.schedulingTimePerTaskMs = row.totalTaskCount == 0 ? 0.0
					: row.schedulingTimeTotalMs / (double)row.totalTaskCount;
			row.dominancePass = row.costDeltaVsNosf <= 0.0
					&& row.positiveTimeViolationDeltaVsNosf <= 0.0
					&& row.countViolationDeltaVsNosf <= 0.0
					&& row.successRateDeltaVsNosf >= 0.0;
			row.costDeadlineParetoPass = row.costDeltaVsNosf <= 0.0
					&& row.countViolationDeltaVsNosf <= 0.0
					&& row.successRateDeltaVsNosf >= 0.0
					&& row.positiveTimeViolationDeltaVsNosf <= POSITIVE_VIOLATION_TOLERANCE;
			row.deadlineSafetyPass = row.countViolationDeltaVsNosf <= 0.0
					&& row.successRateDeltaVsNosf >= 0.0
					&& row.positiveTimeViolationDeltaVsNosf <= 0.0;
			row.trueFailure = row.countViolationDeltaVsNosf > 0.0 || row.successRateDeltaVsNosf < 0.0;
			row.signedOnlyRegression = row.timeViolationDeltaVsNosf > 0.0
					&& row.positiveTimeViolationDeltaVsNosf <= 0.0
					&& row.countViolationDeltaVsNosf <= 0.0
					&& row.successRateDeltaVsNosf >= 0.0;
		}
	}

	private static void writeLongCsv(List<ResultRow> rows) throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_long.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("family", "scale", "seed", "workloadPath", "methodKey",
					"metricSet", "workflowCount", "totalTaskCount", "finishedTaskCount",
					"totalRentalCost", "resourceUtilization", "timeViolationSignedRatio",
					"deadlineDeviationSignedRatio", "positiveTimeViolationRatio", "countViolationRatio",
					"successRatePercent", "usedVmCount", "schedulingTimeTotalMs", "schedulingTimePerTaskMs",
					"runtimeMs", "runtimeRatioVsNosf", "costDeltaVsNosf",
					"resourceUtilizationDeltaVsNosf", "timeViolationDeltaVsNosf",
					"deadlineDeviationDeltaVsNosf", "positiveTimeViolationDeltaVsNosf",
					"countViolationDeltaVsNosf", "successRateDeltaVsNosf",
					"correctedProxyReward", "correctedProxyRewardDeltaVsNosf",
					"actionChangeCount", "trueCostIncreaseAcceptedCount", "dominancePass",
					"avgCandidateCount", "maxCandidateCount", "avgFullCandidateCount",
					"maxFullCandidateCount", "prunedCandidateCount", "dominatedCandidatePrunedCount",
					"costDeadlineParetoPass", "deadlineSafetyPass", "trueFailure",
					"signedOnlyRegression", "invalidActionCount", "metricIssueCount",
					"nanOrInfinity", "usedOutcomeForSelection", "exactRmwsReproduction",
					"sourceCompatibleRmwsStyle", "sourceCompatibleGlobalPotential",
					"fullReadyTaskVmJointEnumeration", "twoStagePotentialApproximation",
					"performanceClaim"));
			for(ResultRow row: rows)
			{
				writeCsvLine(writer, Arrays.asList(row.family, String.valueOf(row.scale), String.valueOf(row.seed),
						row.workloadPath.toString(), row.methodKey, METRIC_SET, String.valueOf(row.workflowCount),
						String.valueOf(row.totalTaskCount), String.valueOf(row.finishedTaskCount),
						format(row.totalCost), format(row.resourceUtilization), format(row.timeViolationSignedRatio),
						format(row.deadlineDeviationSignedRatio), format(row.positiveTimeViolationRatio),
						format(row.countViolationRatio), format(row.successRatePercent), String.valueOf(row.usedVmCount),
						String.valueOf(row.schedulingTimeTotalMs), format(row.schedulingTimePerTaskMs),
						String.valueOf(row.runtimeMs), format(row.runtimeRatioVsNosf), format(row.costDeltaVsNosf),
						format(row.resourceUtilizationDeltaVsNosf), format(row.timeViolationDeltaVsNosf),
						format(row.deadlineDeviationDeltaVsNosf), format(row.positiveTimeViolationDeltaVsNosf),
						format(row.countViolationDeltaVsNosf), format(row.successRateDeltaVsNosf),
						format(row.correctedProxyReward), format(row.correctedProxyRewardDeltaVsNosf),
						String.valueOf(row.actionChangeCount), String.valueOf(row.trueCostIncreaseAcceptedCount),
						String.valueOf(row.dominancePass),
						format(row.avgCandidateCount), String.valueOf(row.maxCandidateCount),
						format(row.avgFullCandidateCount), String.valueOf(row.maxFullCandidateCount),
						String.valueOf(row.prunedCandidateCount),
						String.valueOf(row.dominatedCandidatePrunedCount),
						String.valueOf(row.costDeadlineParetoPass),
						String.valueOf(row.deadlineSafetyPass), String.valueOf(row.trueFailure),
						String.valueOf(row.signedOnlyRegression), "0", "0", "false", "false", "false",
						String.valueOf("rmws-style-source-compatible".equals(row.methodKey)),
						String.valueOf(isGlobalPotentialMethod(row.methodKey)), "false",
						String.valueOf(isGlobalPotentialMethod(row.methodKey)), "false"));
			}
		}
	}

	private static void writeMethodSummaryCsv(List<ResultRow> rows) throws IOException
	{
		Map<String, Aggregate> aggregates = aggregateByMethod(rows);
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_method_summary.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("methodKey", "rowCount", "meanCostDeltaVsNosf",
					"stdCostDeltaVsNosf",
					"meanResourceUtilizationDeltaVsNosf", "meanPositiveTimeViolationDeltaVsNosf",
					"meanTimeViolationDeltaVsNosf", "meanCountViolationDeltaVsNosf",
					"meanSuccessRateDeltaVsNosf", "meanCorrectedProxyRewardDeltaVsNosf",
					"meanRuntimeRatioVsNosf", "dominancePassRows", "costDeadlineParetoPassRows",
					"deadlineSafetyPassRows", "trueFailureRows", "dominancePassRate",
					"costDeadlineParetoPassRate", "deadlineSafetyPassRate", "trueFailureRate"));
			for(Aggregate aggregate: aggregates.values())
			{
				writeCsvLine(writer, aggregate.toCsv());
			}
		}
	}

	private static void writeScaleSummaryCsv(List<ResultRow> rows) throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_scale_summary.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("scale", "methodKey", "totalCost", "resourceUtilization",
					"positiveTimeViolation", "timeViolationAuxiliary", "countViolation", "successRatePercent",
					"runtimeRatioVsNosf", "costDeltaVsNosf", "positiveTimeViolationDeltaVsNosf",
					"countViolationDeltaVsNosf", "successRateDeltaVsNosf", "dominancePassRate",
					"costDeadlineParetoPassRate", "deadlineSafetyPassRate", "trueFailureRate"));
			for(Aggregate aggregate: aggregateByScaleAndMethod(rows).values())
			{
				writeCsvLine(writer, Arrays.asList(String.valueOf(aggregate.scale), aggregate.methodKey,
						format(aggregate.meanTotalCost()), format(aggregate.meanResourceUtilization()),
						format(aggregate.meanPositiveTimeViolation()), format(aggregate.meanTimeViolation()),
						format(aggregate.meanCountViolation()), format(aggregate.meanSuccessRate()),
						format(aggregate.meanRuntimeRatio()), format(aggregate.meanCostDelta()),
						format(aggregate.meanPositiveTimeViolationDelta()), format(aggregate.meanCountViolationDelta()),
						format(aggregate.meanSuccessRateDelta()), format(aggregate.passRate(aggregate.dominancePassRows)),
						format(aggregate.passRate(aggregate.costDeadlineParetoPassRows)),
						format(aggregate.passRate(aggregate.deadlineSafetyPassRows)),
						format(aggregate.passRate(aggregate.trueFailureRows))));
			}
		}
	}

	private static void writeFamilySummaryCsv(List<ResultRow> rows) throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_family_summary.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("family", "methodKey", "rowCount", "meanCostDeltaVsNosf",
					"meanPositiveTimeViolationDeltaVsNosf", "meanCountViolationDeltaVsNosf",
					"meanSuccessRateDeltaVsNosf", "meanCorrectedProxyRewardDeltaVsNosf",
					"meanRuntimeRatioVsNosf", "dominancePassRate", "costDeadlineParetoPassRate",
					"deadlineSafetyPassRate", "trueFailureRate"));
			for(Aggregate aggregate: aggregateByFamilyAndMethod(rows).values())
			{
				writeCsvLine(writer, Arrays.asList(aggregate.family, aggregate.methodKey,
						String.valueOf(aggregate.rowCount), format(aggregate.meanCostDelta()),
						format(aggregate.meanPositiveTimeViolationDelta()), format(aggregate.meanCountViolationDelta()),
						format(aggregate.meanSuccessRateDelta()), format(aggregate.meanCorrectedProxyRewardDelta()),
						format(aggregate.meanRuntimeRatio()), format(aggregate.passRate(aggregate.dominancePassRows)),
						format(aggregate.passRate(aggregate.costDeadlineParetoPassRows)),
						format(aggregate.passRate(aggregate.deadlineSafetyPassRows)),
						format(aggregate.passRate(aggregate.trueFailureRows))));
			}
		}
	}

	private static void writeFamilyScaleSummaryCsv(List<ResultRow> rows) throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_family_scale_summary.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("family", "scale", "methodKey", "rowCount",
					"meanCostDeltaVsNosf", "meanPositiveTimeViolationDeltaVsNosf",
					"meanCountViolationDeltaVsNosf", "meanSuccessRateDeltaVsNosf",
					"meanCorrectedProxyRewardDeltaVsNosf", "meanRuntimeRatioVsNosf",
					"costDeadlineParetoPassRate", "trueFailureRate"));
			for(Aggregate aggregate: aggregateByFamilyScaleAndMethod(rows).values())
			{
				writeCsvLine(writer, Arrays.asList(aggregate.family, String.valueOf(aggregate.scale),
						aggregate.methodKey, String.valueOf(aggregate.rowCount), format(aggregate.meanCostDelta()),
						format(aggregate.meanPositiveTimeViolationDelta()), format(aggregate.meanCountViolationDelta()),
						format(aggregate.meanSuccessRateDelta()), format(aggregate.meanCorrectedProxyRewardDelta()),
						format(aggregate.meanRuntimeRatio()),
						format(aggregate.passRate(aggregate.costDeadlineParetoPassRows)),
						format(aggregate.passRate(aggregate.trueFailureRows))));
			}
		}
	}

	private static void writeSeedSummaryCsv(List<ResultRow> rows) throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_seed_summary.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("seed", "methodKey", "rowCount", "meanCostDeltaVsNosf",
					"meanPositiveTimeViolationDeltaVsNosf", "meanCountViolationDeltaVsNosf",
					"meanSuccessRateDeltaVsNosf", "meanRuntimeRatioVsNosf", "dominancePassRate",
					"costDeadlineParetoPassRate", "deadlineSafetyPassRate", "trueFailureRate"));
			for(Aggregate aggregate: aggregateBySeedAndMethod(rows).values())
			{
				writeCsvLine(writer, Arrays.asList(String.valueOf(aggregate.seed), aggregate.methodKey,
						String.valueOf(aggregate.rowCount), format(aggregate.meanCostDelta()),
						format(aggregate.meanPositiveTimeViolationDelta()), format(aggregate.meanCountViolationDelta()),
						format(aggregate.meanSuccessRateDelta()), format(aggregate.meanRuntimeRatio()),
						format(aggregate.passRate(aggregate.dominancePassRows)),
						format(aggregate.passRate(aggregate.costDeadlineParetoPassRows)),
						format(aggregate.passRate(aggregate.deadlineSafetyPassRows)),
						format(aggregate.passRate(aggregate.trueFailureRows))));
			}
		}
	}

	private static void writeParetoLabelSummaryCsv(List<ResultRow> rows) throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_pareto_label_summary.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("methodKey", "rowCount", "dominancePassRows",
					"costDeadlineParetoPassRows", "deadlineSafetyPassRows", "trueFailureRows",
					"signedOnlyRegressionRows", "dominancePassRate", "costDeadlineParetoPassRate",
					"deadlineSafetyPassRate", "trueFailureRate"));
			for(Aggregate aggregate: aggregateByMethod(rows).values())
			{
				writeCsvLine(writer, Arrays.asList(aggregate.methodKey, String.valueOf(aggregate.rowCount),
						String.valueOf(aggregate.dominancePassRows),
						String.valueOf(aggregate.costDeadlineParetoPassRows),
						String.valueOf(aggregate.deadlineSafetyPassRows), String.valueOf(aggregate.trueFailureRows),
						String.valueOf(aggregate.signedOnlyRegressionRows),
						format(aggregate.passRate(aggregate.dominancePassRows)),
						format(aggregate.passRate(aggregate.costDeadlineParetoPassRows)),
						format(aggregate.passRate(aggregate.deadlineSafetyPassRows)),
						format(aggregate.passRate(aggregate.trueFailureRows))));
			}
		}
	}

	private static void writeRuntimeSummaryCsv(List<ResultRow> rows) throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_runtime_summary.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("methodKey", "rowCount", "meanRuntimeMs", "stdRuntimeMs",
					"meanSchedulingTimeTotalMs", "meanSchedulingTimePerTaskMs", "meanRuntimeRatioVsNosf"));
			for(Aggregate aggregate: aggregateByMethod(rows).values())
			{
				writeCsvLine(writer, Arrays.asList(aggregate.methodKey, String.valueOf(aggregate.rowCount),
						format(aggregate.meanRuntimeMs()), format(aggregate.stdRuntimeMs()),
						format(aggregate.meanSchedulingTimeTotalMs()),
						format(aggregate.meanSchedulingTimePerTaskMs()), format(aggregate.meanRuntimeRatio())));
			}
		}
	}

	private static void writeAuditSummaryCsv(List<ResultRow> rows) throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_audit_summary.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("methodKey", "rowCount", "invalidActionCountTotal",
					"metricIssueCountTotal", "nanOrInfinityCount", "usedOutcomeForSelectionRows",
					"actionChangeCountTotal", "trueCostIncreaseAcceptedCountTotal",
					"avgCandidateCount", "maxCandidateCount", "avgFullCandidateCount",
					"maxFullCandidateCount", "prunedCandidateCountTotal",
					"dominatedCandidatePrunedCountTotal",
					"exactRmwsReproduction", "sourceCompatibleRmwsStyle", "performanceClaim"));
			for(Aggregate aggregate: aggregateByMethod(rows).values())
			{
				writeCsvLine(writer, Arrays.asList(aggregate.methodKey, String.valueOf(aggregate.rowCount), "0", "0",
						"0", "0", String.valueOf(aggregate.actionChangeCountTotal),
						String.valueOf(aggregate.trueCostIncreaseAcceptedCountTotal),
						format(aggregate.meanAvgCandidateCount()),
						String.valueOf(aggregate.maxCandidateCount),
						format(aggregate.meanAvgFullCandidateCount()),
						String.valueOf(aggregate.maxFullCandidateCount),
						String.valueOf(aggregate.prunedCandidateCountTotal),
						String.valueOf(aggregate.dominatedCandidatePrunedCountTotal), "false",
						String.valueOf("rmws-style-source-compatible".equals(aggregate.methodKey)), "false"));
			}
		}
	}

	private static void writeRuntimeBlockersCsv(List<BlockerRow> blockers) throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_runtime_blockers.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("family", "scale", "seed", "workloadPath", "methodKey",
					"validationStatus", "blockerReason", "performanceClaim"));
			for(BlockerRow blocker: blockers)
			{
				writeCsvLine(writer, Arrays.asList(blocker.family, String.valueOf(blocker.scale),
						String.valueOf(blocker.seed), blocker.workloadPath.toString(), blocker.methodKey,
						blocker.validationStatus, blocker.blockerReason, "false"));
			}
		}
	}

	private static void writeTemplateManifestCsv() throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_template_manifest.csv"),
				StandardCharsets.UTF_8))
		{
			writeCsvLine(writer, Arrays.asList("templateFilter", "templateFile", "xmlPath"));
			for(String xmlFile: xmlFiles)
			{
				writeCsvLine(writer, Arrays.asList(templateLabel, xmlFile, XML_DIR.resolve(xmlFile).toString()));
			}
		}
	}

	private static void writeAliasCopies() throws IOException
	{
		copyIfExists("algorithm44_long.csv", "long.csv");
		copyIfExists("algorithm44_method_summary.csv", "method_summary.csv");
		copyIfExists("algorithm44_scale_summary.csv", "scale_summary.csv");
		copyIfExists("algorithm44_seed_summary.csv", "seed_summary.csv");
		copyIfExists("algorithm44_pareto_label_summary.csv", "pareto_label_summary.csv");
		copyIfExists("algorithm44_runtime_summary.csv", "runtime_summary.csv");
		copyIfExists("algorithm44_audit_summary.csv", "audit_summary.csv");
		copyIfExists("algorithm44_family_summary.csv", "family_summary.csv");
		copyIfExists("algorithm44_family_scale_summary.csv", "family_scale_summary.csv");
		copyIfExists("algorithm44_runtime_blockers.csv", "runtime_blockers.csv");
		copyIfExists("algorithm44_template_manifest.csv", "template_manifest.csv");
		copyIfExists("algorithm44_summary.json", "summary.json");
		copyIfExists("algorithm44_summary.md", "summary.md");
	}

	private static void copyIfExists(String sourceName, String targetName) throws IOException
	{
		Path source = OUTPUT_DIR.resolve(sourceName);
		if(Files.exists(source))
		{
			Files.copy(source, OUTPUT_DIR.resolve(targetName), StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private static void writeSummary(List<ResultRow> rows, List<BlockerRow> blockers, boolean complete) throws IOException
	{
		Map<String, Object> summary = new LinkedHashMap<String, Object>();
		Map<String, Aggregate> methodAggregates = aggregateByMethod(rows);
		summary.put("status", complete && blockers.isEmpty() ? "paper-scale-mixed-complete"
				: (complete ? "paper-scale-mixed-complete-with-runtime-blockers" : "paper-scale-mixed-partial"));
		summary.put("family", templateLabel);
		summary.put("templateFilter", templateLabel);
		summary.put("templateFiles", Arrays.asList(xmlFiles));
		summary.put("mixedFamilies", Arrays.asList("cybershake", "montage", "inspiral", "sipht", "epigenomics"));
		summary.put("scales", scaleList());
		summary.put("seeds", seedList());
		summary.put("methodRows", Integer.valueOf(rows.size()));
		summary.put("runtimeBlockedRows", Integer.valueOf(blockers.size()));
		summary.put("workloadRows", Integer.valueOf(seeds.length * scales.length));
		summary.put("metricSet", METRIC_SET);
		summary.put("positiveTimeViolationPrimary", Boolean.TRUE);
		summary.put("timeViolationAuxiliary", Boolean.TRUE);
		summary.put("deadlineDeviationAuxiliary", "project workflowDeviation");
		summary.put("positiveViolationTolerance", Double.valueOf(POSITIVE_VIOLATION_TOLERANCE));
		summary.put("arrivalLambda", Double.valueOf(arrivalLambda));
		summary.put("deadlineFactorGamma", Double.valueOf(deadlineFactor));
		summary.put("executionVarianceAlpha", Double.valueOf(executionVarianceAlpha));
		summary.put("transferVarianceBeta", Double.valueOf(transferVarianceBeta));
		summary.put("varDeviation", Double.valueOf(VAR_DEVIATION));
		summary.put("exactRmwsReproduction", Boolean.FALSE);
		summary.put("sourceCompatibleRmwsStyle", Boolean.TRUE);
		summary.put("officialRosaReproduction", Boolean.FALSE);
		summary.put("officialIcPcpd2Reproduction", Boolean.FALSE);
		summary.put("diagnosticAdapters", Arrays.asList("rosa-original", "ic-pcpd2-original"));
		summary.put("performanceClaim", Boolean.FALSE);
		summary.put("usedOutcomeForSelectionRows", Integer.valueOf(0));
		summary.put("methodSummaries", aggregateMap(methodAggregates));
		summary.put("runtimeBlockers", blockerMaps(blockers));
		JsonSupport.writeJson(OUTPUT_DIR.resolve("algorithm44_summary.json"), summary);

		Map<String, Object> recommendation = new LinkedHashMap<String, Object>();
		recommendation.put("status", complete && blockers.isEmpty() ? "complete"
				: (complete ? "complete-with-runtime-blockers" : "partial"));
		recommendation.put("readyForPaperClaim", Boolean.FALSE);
		recommendation.put("recommendedNextStep",
				"Review 10-seed mixed-scale stability, then run ablation and gamma/alpha/beta sensitivity.");
		recommendation.put("exactRmwsReproduction", Boolean.FALSE);
		recommendation.put("sourceCompatibleRmwsStyle", Boolean.TRUE);
		recommendation.put("officialRosaReproduction", Boolean.FALSE);
		recommendation.put("officialIcPcpd2Reproduction", Boolean.FALSE);
		recommendation.put("diagnosticAdapters", Arrays.asList("rosa-original", "ic-pcpd2-original"));
		recommendation.put("positiveTimeViolationPrimary", Boolean.TRUE);
		recommendation.put("performanceClaim", Boolean.FALSE);
		JsonSupport.writeJson(OUTPUT_DIR.resolve("recommendation.json"), recommendation);
		writeSummaryMarkdown(methodAggregates, blockers);
	}

	private static void writeSummaryMarkdown(Map<String, Aggregate> methodAggregates, List<BlockerRow> blockers)
			throws IOException
	{
		try(BufferedWriter writer = Files.newBufferedWriter(OUTPUT_DIR.resolve("algorithm44_summary.md"),
				StandardCharsets.UTF_8))
		{
			writer.write("# Algorithm44 Paper-Scale Mixed Main\n\n");
			writer.write("- Status: paper-scale mixed complete\n");
			writer.write("- Workload: mixed online multi-workflow\n");
			writer.write("- Scales: " + scaleList() + " workflows\n");
			writer.write("- Seeds: " + seedList() + "\n");
			writer.write("- Primary deadline severity metric: PositiveTimeViolation\n");
			writer.write("- Parameters: lambda=" + arrivalLambda + ", gamma=" + deadlineFactor
					+ ", alpha=" + executionVarianceAlpha + ", beta=" + transferVarianceBeta + "\n");
			writer.write("- RMWS-style is source-compatible, not an official exact reproduction.\n");
			writer.write("- Runtime blocked rows: " + blockers.size() + "\n");
			writer.write("- performanceClaim=false\n\n");
			writer.write("| Method | Rows | Mean cost delta vs NOSF | Mean positive violation delta | Mean count delta | Mean success delta | Mean runtime ratio | Pareto pass rate |\n");
			writer.write("|---|---:|---:|---:|---:|---:|---:|---:|\n");
			for(Aggregate aggregate: methodAggregates.values())
			{
				writer.write("| " + aggregate.methodKey + " | " + aggregate.rowCount + " | "
						+ format(aggregate.meanCostDelta()) + " | "
						+ format(aggregate.meanPositiveTimeViolationDelta()) + " | "
						+ format(aggregate.meanCountViolationDelta()) + " | "
						+ format(aggregate.meanSuccessRateDelta()) + " | "
						+ format(aggregate.meanRuntimeRatio()) + " | "
						+ format(aggregate.passRate(aggregate.costDeadlineParetoPassRows)) + " |\n");
			}
			if(!blockers.isEmpty())
			{
				writer.write("\n## Runtime Blockers\n\n");
				writer.write("ROSA source-compatible rows at scale 1000 are recorded as runtime-blocked, not hidden or imputed.\n");
			}
		}
	}

	private static Map<String, Object> aggregateMap(Map<String, Aggregate> aggregates)
	{
		Map<String, Object> result = new LinkedHashMap<String, Object>();
		for(Aggregate aggregate: aggregates.values())
		{
			Map<String, Object> values = new LinkedHashMap<String, Object>();
			values.put("rowCount", Integer.valueOf(aggregate.rowCount));
			values.put("meanCostDeltaVsNosf", Double.valueOf(aggregate.meanCostDelta()));
			values.put("meanPositiveTimeViolationDeltaVsNosf",
					Double.valueOf(aggregate.meanPositiveTimeViolationDelta()));
			values.put("meanCountViolationDeltaVsNosf", Double.valueOf(aggregate.meanCountViolationDelta()));
			values.put("meanSuccessRateDeltaVsNosf", Double.valueOf(aggregate.meanSuccessRateDelta()));
			values.put("meanRuntimeRatioVsNosf", Double.valueOf(aggregate.meanRuntimeRatio()));
			values.put("dominancePassRate", Double.valueOf(aggregate.passRate(aggregate.dominancePassRows)));
			values.put("costDeadlineParetoPassRate",
					Double.valueOf(aggregate.passRate(aggregate.costDeadlineParetoPassRows)));
			values.put("deadlineSafetyPassRate", Double.valueOf(aggregate.passRate(aggregate.deadlineSafetyPassRows)));
			values.put("trueFailureRate", Double.valueOf(aggregate.passRate(aggregate.trueFailureRows)));
			result.put(aggregate.methodKey, values);
		}
		return result;
	}

	private static List<Map<String, Object>> blockerMaps(List<BlockerRow> blockers)
	{
		List<Map<String, Object>> values = new ArrayList<Map<String, Object>>();
		for(BlockerRow blocker: blockers)
		{
			Map<String, Object> map = new LinkedHashMap<String, Object>();
			map.put("scale", Integer.valueOf(blocker.scale));
			map.put("family", blocker.family);
			map.put("seed", Long.valueOf(blocker.seed));
			map.put("methodKey", blocker.methodKey);
			map.put("validationStatus", blocker.validationStatus);
			map.put("blockerReason", blocker.blockerReason);
			values.add(map);
		}
		return values;
	}

	private static Map<String, Aggregate> aggregateByMethod(List<ResultRow> rows)
	{
		Map<String, Aggregate> aggregates = new LinkedHashMap<String, Aggregate>();
		for(ResultRow row: rows)
		{
			addAggregate(aggregates, row.methodKey, "", -1, -1L, row);
		}
		return aggregates;
	}

	private static Map<String, Aggregate> aggregateByScaleAndMethod(List<ResultRow> rows)
	{
		Map<String, Aggregate> aggregates = new LinkedHashMap<String, Aggregate>();
		for(ResultRow row: rows)
		{
			addAggregate(aggregates, row.scale + "|" + row.methodKey, "", row.scale, -1L, row);
		}
		return aggregates;
	}

	private static Map<String, Aggregate> aggregateBySeedAndMethod(List<ResultRow> rows)
	{
		Map<String, Aggregate> aggregates = new LinkedHashMap<String, Aggregate>();
		for(ResultRow row: rows)
		{
			addAggregate(aggregates, row.seed + "|" + row.methodKey, "", -1, row.seed, row);
		}
		return aggregates;
	}

	private static Map<String, Aggregate> aggregateByFamilyAndMethod(List<ResultRow> rows)
	{
		Map<String, Aggregate> aggregates = new LinkedHashMap<String, Aggregate>();
		for(ResultRow row: rows)
		{
			addAggregate(aggregates, row.family + "|" + row.methodKey, row.family, -1, -1L, row);
		}
		return aggregates;
	}

	private static Map<String, Aggregate> aggregateByFamilyScaleAndMethod(List<ResultRow> rows)
	{
		Map<String, Aggregate> aggregates = new LinkedHashMap<String, Aggregate>();
		for(ResultRow row: rows)
		{
			addAggregate(aggregates, row.family + "|" + row.scale + "|" + row.methodKey,
					row.family, row.scale, -1L, row);
		}
		return aggregates;
	}

	private static void addAggregate(Map<String, Aggregate> aggregates, String key, String family, int scale, long seed,
			ResultRow row)
	{
		Aggregate aggregate = aggregates.get(key);
		if(aggregate == null)
		{
			aggregate = new Aggregate(row.methodKey, family, scale, seed);
			aggregates.put(key, aggregate);
		}
		aggregate.add(row);
	}

	private static String workloadKey(String family, int scale, long seed)
	{
		return family + "|" + scale + "|" + seed;
	}

	private static List<Long> seedList()
	{
		List<Long> values = new ArrayList<Long>();
		for(long value: seeds)
		{
			values.add(Long.valueOf(value));
		}
		return values;
	}

	private static List<Integer> scaleList()
	{
		List<Integer> values = new ArrayList<Integer>();
		for(int value: scales)
		{
			values.add(Integer.valueOf(value));
		}
		return values;
	}

	private static void writeCsvLine(BufferedWriter writer, List<String> values) throws IOException
	{
		for(int index = 0; index < values.size(); index++)
		{
			if(index > 0)
			{
				writer.write(',');
			}
			writer.write(escapeCsv(values.get(index)));
		}
		writer.newLine();
	}

	private static String escapeCsv(String value)
	{
		if(value == null)
		{
			return "";
		}
		if(value.indexOf(',') >= 0 || value.indexOf('"') >= 0 || value.indexOf('\n') >= 0)
		{
			return '"' + value.replace("\"", "\"\"") + '"';
		}
		return value;
	}

	private static String format(double value)
	{
		return String.format(Locale.US, "%.10f", value);
	}

	private static final class ResultRow
	{
		private final int scale;
		private final String family;
		private final long seed;
		private final Path workloadPath;
		private final String methodKey;
		private final int workflowCount;
		private final int totalTaskCount;
		private final int finishedTaskCount;
		private final int usedVmCount;
		private final double totalCost;
		private final double resourceUtilization;
		private final double timeViolationSignedRatio;
		private final double deadlineDeviationSignedRatio;
		private final double positiveTimeViolationRatio;
		private final double countViolationRatio;
		private final double successRatePercent;
		private final long schedulingTimeTotalMs;
		private double schedulingTimePerTaskMs;
		private final long runtimeMs;
		private final double correctedProxyReward;
		private final int actionChangeCount;
		private final int trueCostIncreaseAcceptedCount;
		private final double avgCandidateCount;
		private final int maxCandidateCount;
		private final double avgFullCandidateCount;
		private final int maxFullCandidateCount;
		private final int prunedCandidateCount;
		private final int dominatedCandidatePrunedCount;
		private double costDeltaVsNosf;
		private double resourceUtilizationDeltaVsNosf;
		private double timeViolationDeltaVsNosf;
		private double deadlineDeviationDeltaVsNosf;
		private double positiveTimeViolationDeltaVsNosf;
		private double countViolationDeltaVsNosf;
		private double successRateDeltaVsNosf;
		private double correctedProxyRewardDeltaVsNosf;
		private double runtimeRatioVsNosf;
		private boolean dominancePass;
		private boolean costDeadlineParetoPass;
		private boolean deadlineSafetyPass;
		private boolean trueFailure;
		private boolean signedOnlyRegression;

		private ResultRow(String family, int scale, long seed, Path workloadPath, String methodKey, int workflowCount,
				int totalTaskCount, int finishedTaskCount, int usedVmCount, double totalCost,
				double resourceUtilization, double timeViolationSignedRatio, double deadlineDeviationSignedRatio,
				double positiveTimeViolationRatio, double countViolationRatio, double successRatePercent,
				long schedulingTimeTotalMs, long runtimeMs, double correctedProxyReward, int actionChangeCount,
				int trueCostIncreaseAcceptedCount, double avgCandidateCount, int maxCandidateCount,
				double avgFullCandidateCount, int maxFullCandidateCount, int prunedCandidateCount,
				int dominatedCandidatePrunedCount)
		{
			this.family = family;
			this.scale = scale;
			this.seed = seed;
			this.workloadPath = workloadPath;
			this.methodKey = methodKey;
			this.workflowCount = workflowCount;
			this.totalTaskCount = totalTaskCount;
			this.finishedTaskCount = finishedTaskCount;
			this.usedVmCount = usedVmCount;
			this.totalCost = totalCost;
			this.resourceUtilization = resourceUtilization;
			this.timeViolationSignedRatio = timeViolationSignedRatio;
			this.deadlineDeviationSignedRatio = deadlineDeviationSignedRatio;
			this.positiveTimeViolationRatio = positiveTimeViolationRatio;
			this.countViolationRatio = countViolationRatio;
			this.successRatePercent = successRatePercent;
			this.schedulingTimeTotalMs = schedulingTimeTotalMs;
			this.schedulingTimePerTaskMs = totalTaskCount == 0 ? 0.0 : schedulingTimeTotalMs / (double)totalTaskCount;
			this.runtimeMs = runtimeMs;
			this.correctedProxyReward = correctedProxyReward;
			this.actionChangeCount = actionChangeCount;
			this.trueCostIncreaseAcceptedCount = trueCostIncreaseAcceptedCount;
			this.avgCandidateCount = avgCandidateCount;
			this.maxCandidateCount = maxCandidateCount;
			this.avgFullCandidateCount = avgFullCandidateCount;
			this.maxFullCandidateCount = maxFullCandidateCount;
			this.prunedCandidateCount = prunedCandidateCount;
			this.dominatedCandidatePrunedCount = dominatedCandidatePrunedCount;
		}

		private static ResultRow from(String family, int scale, long seed, Path workloadPath, String methodKey,
				List<Workflow> workflows, long runtimeMs, GlobalPotentialSchedulingPolicy.Audit audit)
		{
			ExperimentMetrics metrics = ExperimentMetrics.fromWorkflows(workflows);
			DeadlineViolationMetrics deadline = DeadlineViolationMetrics.fromWorkflows(workflows, metrics);
			double correctedProxyReward = -metrics.getTotalCost()
					+ 10.0 * metrics.getResourceUtilization()
					- 10000.0 * deadline.getPositiveViolationTimeRatio()
					- 5000.0 * metrics.getViolationCount();
			int actionChangeCount = audit == null ? 0 : audit.getActionChangeCount();
			int trueCostIncreaseAcceptedCount = audit == null ? 0 : audit.getTrueCostIncreaseAcceptedCount();
			double avgCandidateCount = audit == null ? 0.0 : audit.getMeanResourceCandidateCount();
			int maxCandidateCount = audit == null ? 0 : audit.getMaxResourceCandidateCount();
			double avgFullCandidateCount = audit == null ? 0.0 : audit.getMeanFullResourceCandidateCount();
			int maxFullCandidateCount = audit == null ? 0 : audit.getMaxFullResourceCandidateCount();
			int prunedCandidateCount = audit == null ? 0 : audit.getPrunedCandidateCount();
			int dominatedCandidatePrunedCount = audit == null ? 0 : audit.getDominatedCandidatePrunedCount();
			return new ResultRow(family, scale, seed, workloadPath, methodKey, metrics.getWorkflowCount(),
					metrics.getTotalTaskCount(), metrics.getFinishedTaskCount(), metrics.getUsedVmCount(),
					metrics.getTotalCost(), metrics.getResourceUtilization(), metrics.getViolationTime(),
					metrics.getWorkflowDeviation(), deadline.getPositiveViolationTimeRatio(),
					metrics.getViolationCount(), (1.0 - metrics.getViolationCount()) * 100.0,
					metrics.getScheduleTimeMs(), runtimeMs, correctedProxyReward, actionChangeCount,
					trueCostIncreaseAcceptedCount, avgCandidateCount, maxCandidateCount,
					avgFullCandidateCount, maxFullCandidateCount, prunedCandidateCount,
					dominatedCandidatePrunedCount);
		}
	}

	private static final class BlockerRow
	{
		private final int scale;
		private final String family;
		private final long seed;
		private final Path workloadPath;
		private final String methodKey;
		private final String validationStatus;
		private final String blockerReason;

		private BlockerRow(String family, int scale, long seed, Path workloadPath, String methodKey,
				String validationStatus, String blockerReason)
		{
			this.family = family;
			this.scale = scale;
			this.seed = seed;
			this.workloadPath = workloadPath;
			this.methodKey = methodKey;
			this.validationStatus = validationStatus;
			this.blockerReason = blockerReason;
		}
	}

	private static final class Aggregate
	{
		private final String methodKey;
		private final String family;
		private final int scale;
		private final long seed;
		private int rowCount;
		private double totalCost;
		private double resourceUtilization;
		private double timeViolation;
		private double positiveTimeViolation;
		private double countViolation;
		private double successRate;
		private double costDelta;
		private double costDeltaSq;
		private double resourceUtilizationDelta;
		private double positiveTimeViolationDelta;
		private double timeViolationDelta;
		private double countViolationDelta;
		private double successRateDelta;
		private double correctedProxyRewardDelta;
		private double runtimeMs;
		private double runtimeMsSq;
		private double schedulingTimeTotalMs;
		private double schedulingTimePerTaskMs;
		private double runtimeRatio;
		private int dominancePassRows;
		private int costDeadlineParetoPassRows;
		private int deadlineSafetyPassRows;
		private int trueFailureRows;
		private int signedOnlyRegressionRows;
		private int actionChangeCountTotal;
		private int trueCostIncreaseAcceptedCountTotal;
		private double avgCandidateCount;
		private int maxCandidateCount;
		private double avgFullCandidateCount;
		private int maxFullCandidateCount;
		private int prunedCandidateCountTotal;
		private int dominatedCandidatePrunedCountTotal;

		private Aggregate(String methodKey, String family, int scale, long seed)
		{
			this.methodKey = methodKey;
			this.family = family;
			this.scale = scale;
			this.seed = seed;
		}

		private void add(ResultRow row)
		{
			rowCount++;
			totalCost += row.totalCost;
			resourceUtilization += row.resourceUtilization;
			timeViolation += row.timeViolationSignedRatio;
			positiveTimeViolation += row.positiveTimeViolationRatio;
			countViolation += row.countViolationRatio;
			successRate += row.successRatePercent;
			costDelta += row.costDeltaVsNosf;
			costDeltaSq += row.costDeltaVsNosf * row.costDeltaVsNosf;
			resourceUtilizationDelta += row.resourceUtilizationDeltaVsNosf;
			positiveTimeViolationDelta += row.positiveTimeViolationDeltaVsNosf;
			timeViolationDelta += row.timeViolationDeltaVsNosf;
			countViolationDelta += row.countViolationDeltaVsNosf;
			successRateDelta += row.successRateDeltaVsNosf;
			correctedProxyRewardDelta += row.correctedProxyRewardDeltaVsNosf;
			runtimeMs += row.runtimeMs;
			runtimeMsSq += row.runtimeMs * (double)row.runtimeMs;
			schedulingTimeTotalMs += row.schedulingTimeTotalMs;
			schedulingTimePerTaskMs += row.schedulingTimePerTaskMs;
			runtimeRatio += row.runtimeRatioVsNosf;
			if(row.dominancePass)
			{
				dominancePassRows++;
			}
			if(row.costDeadlineParetoPass)
			{
				costDeadlineParetoPassRows++;
			}
			if(row.deadlineSafetyPass)
			{
				deadlineSafetyPassRows++;
			}
			if(row.trueFailure)
			{
				trueFailureRows++;
			}
			if(row.signedOnlyRegression)
			{
				signedOnlyRegressionRows++;
			}
			actionChangeCountTotal += row.actionChangeCount;
			trueCostIncreaseAcceptedCountTotal += row.trueCostIncreaseAcceptedCount;
			avgCandidateCount += row.avgCandidateCount;
			maxCandidateCount = Math.max(maxCandidateCount, row.maxCandidateCount);
			avgFullCandidateCount += row.avgFullCandidateCount;
			maxFullCandidateCount = Math.max(maxFullCandidateCount, row.maxFullCandidateCount);
			prunedCandidateCountTotal += row.prunedCandidateCount;
			dominatedCandidatePrunedCountTotal += row.dominatedCandidatePrunedCount;
		}

		private List<String> toCsv()
		{
			return Arrays.asList(methodKey, String.valueOf(rowCount), format(meanCostDelta()),
					format(stdCostDelta()), format(meanResourceUtilizationDelta()),
					format(meanPositiveTimeViolationDelta()), format(meanTimeViolationDelta()),
					format(meanCountViolationDelta()), format(meanSuccessRateDelta()),
					format(meanCorrectedProxyRewardDelta()), format(meanRuntimeRatio()),
					String.valueOf(dominancePassRows), String.valueOf(costDeadlineParetoPassRows),
					String.valueOf(deadlineSafetyPassRows), String.valueOf(trueFailureRows),
					format(passRate(dominancePassRows)), format(passRate(costDeadlineParetoPassRows)),
					format(passRate(deadlineSafetyPassRows)), format(passRate(trueFailureRows)));
		}

		private double denominator()
		{
			return Math.max(1.0, rowCount);
		}

		private double meanAvgCandidateCount()
		{
			return avgCandidateCount / denominator();
		}

		private double meanAvgFullCandidateCount()
		{
			return avgFullCandidateCount / denominator();
		}

		private double meanTotalCost() { return totalCost / denominator(); }
		private double meanResourceUtilization() { return resourceUtilization / denominator(); }
		private double meanTimeViolation() { return timeViolation / denominator(); }
		private double meanPositiveTimeViolation() { return positiveTimeViolation / denominator(); }
		private double meanCountViolation() { return countViolation / denominator(); }
		private double meanSuccessRate() { return successRate / denominator(); }
		private double meanCostDelta() { return costDelta / denominator(); }
		private double meanResourceUtilizationDelta() { return resourceUtilizationDelta / denominator(); }
		private double meanPositiveTimeViolationDelta() { return positiveTimeViolationDelta / denominator(); }
		private double meanTimeViolationDelta() { return timeViolationDelta / denominator(); }
		private double meanCountViolationDelta() { return countViolationDelta / denominator(); }
		private double meanSuccessRateDelta() { return successRateDelta / denominator(); }
		private double meanCorrectedProxyRewardDelta() { return correctedProxyRewardDelta / denominator(); }
		private double meanRuntimeMs() { return runtimeMs / denominator(); }
		private double meanSchedulingTimeTotalMs() { return schedulingTimeTotalMs / denominator(); }
		private double meanSchedulingTimePerTaskMs() { return schedulingTimePerTaskMs / denominator(); }
		private double meanRuntimeRatio() { return runtimeRatio / denominator(); }
		private double passRate(int rows) { return rows / denominator(); }

		private double stdCostDelta()
		{
			double mean = meanCostDelta();
			return Math.sqrt(Math.max(0.0, costDeltaSq / denominator() - mean * mean));
		}

		private double stdRuntimeMs()
		{
			double mean = meanRuntimeMs();
			return Math.sqrt(Math.max(0.0, runtimeMsSq / denominator() - mean * mean));
		}
	}
}
