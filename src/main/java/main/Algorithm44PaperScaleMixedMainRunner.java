package main;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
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
import ScheduleAgorithm.JsonSupport;
import ScheduleAgorithm.NoOpSchedulingTraceRecorder;
import ScheduleAgorithm.PolicyEnabledNosfAlgorithms;
import ScheduleAgorithm.RmwsSchedulingPolicy;
import ScheduleAgorithm.RmwsStyleSchedulingPolicy;
import ScheduleAgorithm.RunDiagnostics;
import ScheduleAgorithm.RunProtocol;
import ScheduleAgorithm.UnifiedRunMetrics;
import ScheduleAgorithm.WorkloadFingerprint;
// TODO [新算法接入] 01 导入新增的 String_parallel_scheduling 调度器。
import ScheduleAgorithm.String_parallel_scheduling;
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

/**
 * 批量运行 NOSF、RMWS、GPOPS 和 String-parallel，并输出每轮结果。
 * 解析种子、规模、模板和波动参数，为同一案例生成共同输入，再分别读取输入运行各算法。
 * 每完成一次运行就写入 algorithm44_long.csv，并更新 algorithm44_summary.json 中的参数与完成状态。
 * 本类是独立运行入口；调度细节由策略或调度器处理，敏感性分析由另一入口启动。
 */
public final class Algorithm44PaperScaleMixedMainRunner {
	// 实验参数区：以下是默认值，main 开始时会用命令行参数覆盖相应配置。
	// Java 入口的默认结果目录；运行脚本可通过 --output-dir 指定另一个目录。
	private static Path OUTPUT_DIR = Paths.get("experiment-results",
			"algorithm44-paper-scale-mixed-main");
	// 保存生成的工作流负载，供同组算法分别读取；XML_DIR 存放原始 DAG 模板。
	private static Path WORKLOAD_DIR = OUTPUT_DIR.resolve("workloads");
	// 默认重新计算；显式传入 --resume 时读取已完成的明细。
	private static boolean resumeExisting = false;
	private static String gpopsVariant = "full";
	private static Path workloadCacheDirectory;
	private static Path XML_DIR = Paths.get("data", "templates", "xml");
	private static String templateLabel = "mixed";
	private static String[] xmlFiles;
	// seeds 控制随机负载；scales 是每次运行的工作流数量，每个工作流又包含多个任务。
	private static long[] seeds = new long[] {311L, 313L, 317L, 331L, 337L, 353L, 359L, 367L, 373L, 379L};
	private static int[] scales = new int[] {30, 50, 100, 200, 500, 1000};
	// 论文环境参数：λ 为到达率，γ 为截止期系数，α/β 为执行/传输波动系数。
	private static double arrivalLambda = 0.2;
	private static double deadlineFactor = 4.0;
	private static double executionVarianceAlpha = 0.2;
	private static double transferVarianceBeta = 0.2;
	// z：预处理计算基础置信执行时长时，标准差前面的系数。
	private static final double VAR_DEVIATION = 1.0;
	// 选择本次运行的算法；运行四种时可传入 --methods=NOSF,RMWS,GPOPS,String-parallel。
	// TODO [新算法接入] 02 主实验算法列表：加入 string-parallel；保留当前选择的算法和参数。
	private static String[] methods = new String[] {"nosf",
			"rmws", "gpops","smwdsa","rmws-published"};
	private static final String METRIC_SET = "PositiveTimeViolation-primary project7 metrics";
	private static final String[] MIXED_XML_FILES = new String[] {
			"CyberShake_30.xml", "CyberShake_50.xml", "CyberShake_100.xml", "CyberShake_1000.xml",
			"Montage_25.xml", "Montage_50.xml", "Montage_100.xml", "Montage_1000.xml",
			"Inspiral_30.xml", "Inspiral_50.xml", "Inspiral_100.xml", "Inspiral_1000.xml",
			"Sipht_30.xml", "Sipht_60.xml", "Sipht_100.xml", "Sipht_1000.xml",
			"Epigenomics_24.xml", "Epigenomics_46.xml", "Epigenomics_100.xml", "Epigenomics_997.xml"
	};


    static { xmlFiles = MIXED_XML_FILES; }
    /** 控制台总流程：读参数、生成同批输入、逐算法运行、逐轮写 CSV。 */
    public static void main(String[] args) throws Exception {parseArgs(args);
        //检查参数是否合法
        if (new HashSet<String>(Arrays.asList(methods)).size() != methods.length)
            throw new IllegalArgumentException("Duplicate algorithms");
        Set<Long> seedSet = new HashSet<Long>();
        for (long s : seeds) 
        	if (!seedSet.add(s)) 
        		throw new IllegalArgumentException("Duplicate seeds");
        Set<Integer> scaleSet = new HashSet<Integer>();
        for (int s : scales)
        	if (s <= 0 || !scaleSet.add(s)) 
        		throw new IllegalArgumentException("Invalid/duplicate scale");
        //环境参数要求
        if (!Double.isFinite(arrivalLambda) || arrivalLambda <= 0 || !Double.isFinite(deadlineFactor) || deadlineFactor <= 0
                || !Double.isFinite(executionVarianceAlpha) || executionVarianceAlpha < 0
                || !Double.isFinite(transferVarianceBeta) || transferVarianceBeta < 0)
            throw new IllegalArgumentException("Invalid environment parameters");
        applyExperimentParameters();//将参数应用到项目全局配置
        validateRunMode();
        GlobalPotentialSchedulingPolicy.forVariant(gpopsVariant); // Validate before creating any output.
        if(workloadCacheDirectory != null) WORKLOAD_DIR=workloadCacheDirectory;
        RunProtocol.lock(OUTPUT_DIR, outputIdentity(), resumeExisting);
        Files.createDirectories(WORKLOAD_DIR);//创建输入目录
        List<List<String>> rows = new ArrayList<List<String>>();//用来保存结果表
        Set<String> completedKeys = new HashSet<String>();
        if (resumeExisting) loadExistingRows(rows, completedKeys);
        writeSummary(rows.size(), false);//记录当前完成数量；整轮完成后再更新状态。
        int total = seeds.length * scales.length * methods.length;//实验次数
        //循环取出本轮数量scale
        for (long seed : seeds)
        	for (int scale : scales) {
        		Path input = ensureWorkload(scale, seed);//生成一份输入工作流
        		for (String method : methods) {
                if (completedKeys.contains(runKey(templateLabel, scale, seed, method))) {
                    validateResumedInput(rows,scale,seed,method,input);
                    continue;
                }
                System.out.println("Run " + (rows.size()+1) + "/" + total + " seed=" + seed + " scale=" + scale + " " + method);
                rows.add(runMethod(scale, seed, input, method));
                //每完成一次算法运行，就立即更新 CSV 和 JSON
                writeLongCsv(rows);
                writeSummary(rows.size(), rows.size() == total);
            }
        }
        writeLongCsv(rows);
        writeSummary(rows.size(), true);
        System.out.println("Completed: " + OUTPUT_DIR.resolve("algorithm44_long.csv"));
    }
    
    //把参数交给其他代码
	private static void applyExperimentParameters()
	{
		StaticfinalTags.arrivalLamda = arrivalLambda;
		StaticfinalTags.deadlineBase = deadlineFactor;
		StaticfinalTags.standardDeviation = executionVarianceAlpha;
		StaticfinalTags.VarDeviation = VAR_DEVIATION;
	}
	
	//生成并保存一组工作流输入

	private static Path ensureWorkload(int scale, long runSeed) throws Exception
	{
		Path workloadPath = WORKLOAD_DIR.resolve("unified-" + configurationFingerprint().substring(0,16) + "-" + sanitizeFileLabel(templateLabel)
				+ "-" + scale + "-seed" + runSeed + ".dat");
		Files.createDirectories(WORKLOAD_DIR);
		Path lockPath=workloadPath.resolveSibling(workloadPath.getFileName()+".lock");
		Path seal=workloadPath.resolveSibling(workloadPath.getFileName()+".sha256");
		try(java.nio.channels.FileChannel channel=java.nio.channels.FileChannel.open(lockPath,
				java.nio.file.StandardOpenOption.CREATE,java.nio.file.StandardOpenOption.WRITE);
				java.nio.channels.FileLock lock=channel.lock()) {
			if(Files.exists(workloadPath) && Files.exists(seal)) {
				RunProtocol.sealInput(workloadPath);return workloadPath;
			}
			Path temporary=Files.createTempFile(WORKLOAD_DIR,workloadPath.getFileName()+"-",".tmp");
			try {
				List<TempWorkflow> templates=readMixedTemplates();
				List<Workflow> workflows=generateWorkload(templates,scale,runSeed*1000003L+scale);
				WorkflowDatasetIO.writeWorkflows(temporary,workflows);
				String regenerated=WorkloadFingerprint.fromFile(temporary);
				if(Files.exists(workloadPath)) {
					// Crash after atomic publication but before seal: recover only exact deterministic input.
					if(!regenerated.equals(WorkloadFingerprint.fromFile(workloadPath)))
						throw new IOException("Unsealed workload differs from deterministic source; preserved for inspection: "+workloadPath);
				} else {
					if(Files.exists(seal) && !JsonSupport.readString(seal).trim().equals(regenerated))
						throw new IOException("Regenerated input differs from retained workload seal");
					try {Files.move(temporary,workloadPath,java.nio.file.StandardCopyOption.ATOMIC_MOVE);}
					catch(java.nio.file.AtomicMoveNotSupportedException e) {Files.move(temporary,workloadPath);}
				}
				RunProtocol.sealInput(workloadPath);return workloadPath;
			} finally {Files.deleteIfExists(temporary);}
		}
	}

	private static void parseArgs(String[] args)//args 是运行时传进来的字符串数组
	{
		for(String arg: args)
		{
			//判断字符串是否以 "--seed=" 开头
			if(arg.startsWith("--seed="))
			{
				//length()：计算前缀有多少个字符
				//substring()：从下标length开始，取到字符串末尾
				seeds = new long[] {Long.parseLong(arg.substring("--seed=".length()))};//去掉前缀，取剩下的内容，字符串转成long数字，最后装进数组
			}
			//判断字符串是否以 "--seeds=" 开头
			else if(arg.startsWith("--seeds="))
			{
				String[] parts = arg.substring("--seeds=".length()).split(",");//先取等号后的内容，再拆分
				long[] parsedSeeds = new long[parts.length];//创建同样长度的数字数组
				for(int index = 0; index < parts.length; index++)
				{
					//trim()：去掉字符串开头和结尾的空格等空白字符，保留中间的空格。
					parsedSeeds[index] = Long.parseLong(parts[index].trim());//逐个转换，并去掉前后空格
				}
				seeds = parsedSeeds;
			}
			//--scales=处理方式相同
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
			//输出目录
			else if(arg.startsWith("--output-suffix="))
			{
				String suffix = arg.substring("--output-suffix=".length()).trim();
				if(!suffix.isEmpty())
				{
					OUTPUT_DIR = Paths.get("experiment-results",
							"algorithm44-paper-scale-mixed-main-" + suffix);//结果路径
					WORKLOAD_DIR = OUTPUT_DIR.resolve("workloads");//输入负载的保存目录
				}
			}
			else if(arg.startsWith("--output-dir="))
			{
				OUTPUT_DIR = Paths.get(arg.substring("--output-dir=".length()));
				WORKLOAD_DIR = OUTPUT_DIR.resolve("workloads");
			}
			//指定原始模板目录
			else if(arg.startsWith("--xml-dir="))
			{
				XML_DIR = Paths.get(arg.substring("--xml-dir=".length()));
			}
			else if(arg.startsWith("--workload-template="))
			{
				XML_DIR = Paths.get(arg.substring("--workload-template=".length()));
			}
			//指定模板类别
			else if(arg.startsWith("--template-filter="))
			{
				applyTemplateFilter(arg.substring("--template-filter=".length()).trim());
			}
			else if(arg.startsWith("--template-family="))
			{
				applyTemplateFilter(arg.substring("--template-family=".length()).trim());
			}
			//直接指定使用哪些模板文件
			else if(arg.startsWith("--xml-list="))
			{
				applyXmlList(arg.substring("--xml-list=".length()).trim());
			}
			//指定运行哪些算法
			else if(arg.startsWith("--methods="))
			{
				String[] parts = arg.substring("--methods=".length()).split(",");
				String[] parsedMethods = new String[parts.length];
				for(int index = 0; index < parts.length; index++)
				{
					parsedMethods[index] = canonicalMethod(parts[index].trim());//把名称转换为项目内部的统一标签
				}
				methods = parsedMethods;
			}
			//修改实验环境参数
			else if(arg.startsWith("--arrival-lambda="))
			{
				//Double.parseDouble()：把文本转换成数字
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
			//恢复已完成的主实验记录
			else if(arg.startsWith("--gpops-variant=")) {
				gpopsVariant=arg.substring("--gpops-variant=".length());
			}
			else if(arg.startsWith("--workload-dir=")) {
				workloadCacheDirectory=Paths.get(arg.substring("--workload-dir=".length()));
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

    /** 保留原有三种主算法，并加入 String-parallel；未知名称立即报错。 */
	//把不同写法统一成内部算法标签
    static String canonicalMethod(String method) {
        String key=method.trim().toLowerCase(Locale.ROOT).replace('_','-');
        if(key.equals("nosf") || key.equals("nosf-original"))return "nosf";
        if(key.equals("rmws-published") || key.equals("rmws-original"))return "rmws-published";
        if(key.equals("rmws") || key.equals("rmws-weighted") || key.equals("rmws-style") || key.equals("rmws-style-source-compatible") || key.equals("rmws-weighted-legacy") || key.equals("rmws-old"))return "rmws";
        if(key.equals("gpops") || key.equals("global-potential-42a-pareto-v1"))return "gpops";
        if(key.equals("smwdsa") || key.equals("string-parallel") || key.equals("string-parallel-scheduling"))return "smwdsa";
        throw new IllegalArgumentException("Supported methods: nosf, rmws, gpops, smwdsa; received "+method);
    }
    
    //让某一个算法运行这份输入
	private static List<String> runMethod(int scale, long runSeed, Path workloadPath, String methodKey) throws Exception
	{
		return runMethod(scale, runSeed, workloadPath, methodKey, null);
	}

	private static List<String> runMethod(int scale, long runSeed, Path workloadPath, String methodKey,
			SensitivityResultConsumer consumer) throws Exception
	{
		// 每种算法重新读取同一份负载，分别维护自己的运行状态
		List<Workflow> workflows = WorkflowDatasetIO.readWorkflows(workloadPath);
		if(workflows.size()!=scale)throw new IOException("Workload count differs from requested scale: "+workflows.size()+" != "+scale);
		resetRuntimeValues(scale);
		String variant="gpops".equals(methodKey)?gpopsVariant:"default";
		String decisionTraceIdentity="scale"+scale+"-seed"+runSeed+"-"+methodKey+"-"+variant+"-attempt"+System.nanoTime();
		RunDiagnostics.reset(decisionTraceIdentity);
		GlobalPotentialSchedulingPolicy gpopsPolicy=null;
		// 墙钟计时从这里开始，覆盖控制器创建和仿真运行；负载读取、结果文件写出不在此区间。
		long start = System.nanoTime();
		//算法调度
		if("nosf".equals(methodKey))
		{
			// 默认构造器会选用 NosfBaselinePolicy，运行 NOSF 的任务顺序和资源选择规则。
			PolicyEnabledNosfAlgorithms algorithm = new PolicyEnabledNosfAlgorithms();
			// submit 只提交待运行工作流；下一句才进入在线事件循环。
			algorithm.submitWorkflowList(workflows);
			algorithm.ScheduleWorkflow_By_NOSF();
		}
		
		else if("rmws".equals(methodKey)) {
            PolicyEnabledNosfAlgorithms algorithm=new PolicyEnabledNosfAlgorithms(new NoOpSchedulingTraceRecorder(),null,new RmwsStyleSchedulingPolicy());
            algorithm.submitWorkflowList(workflows);algorithm.ScheduleWorkflow_By_NOSF();
        }
        else if("rmws-published".equals(methodKey))
		{
			PolicyEnabledNosfAlgorithms algorithm = new PolicyEnabledNosfAlgorithms(
					new NoOpSchedulingTraceRecorder(), null, new RmwsSchedulingPolicy(runSeed, transferVarianceBeta));
			algorithm.submitWorkflowList(workflows);
			algorithm.ScheduleWorkflow_By_NOSF();
		}
		
		// TODO [新算法接入] 04 新算法执行分支：创建调度器、提交同一份工作流、执行调度。
		else if("smwdsa".equals(methodKey))
		{
			String_parallel_scheduling algorithm = new String_parallel_scheduling();
			algorithm.submitWorkflowList(workflows);
			algorithm.ScheduleWorkflow_By_String_parallel(null);
		}
		else if("gpops".equals(methodKey))
		{
			// 由实验标签指定 GPOPS 的模式、组件权重和流程版本
			//创建 GPOPS 策略对象 policy： 主实验固定为 PARETO_V1 + 完整组件权重。
			GlobalPotentialSchedulingPolicy policy = GlobalPotentialSchedulingPolicy.forVariant(gpopsVariant);
			gpopsPolicy=policy;
			// 将 GPOPS 策略交给调度驱动，负责每轮选任务和选资源。
			// hierarchicalPolicy.selectTask/selectResource 会进入 GlobalPotentialSchedulingPolicy。
			// GPOPS 内部用 NosfBaselinePolicy 构造参考，再执行自己的准入与评分规则。
			PolicyEnabledNosfAlgorithms algorithm =
					new PolicyEnabledNosfAlgorithms(new NoOpSchedulingTraceRecorder(), null, policy);
			// 先提交工作流，再进入“到达、调度、完成反馈”的事件循环
			algorithm.submitWorkflowList(workflows);
			// 此方法名称保留 NOSF；实际决策策略已由上面的 policy 确定为 GPOPS。
			algorithm.ScheduleWorkflow_By_NOSF();
		}
		else
		{
			throw new IllegalArgumentException("Unknown method: " + methodKey);
		}
		// 将本轮最终成本、违约和运行时间整理成 CSV 行，交回 main 加入结果列表。
		long runtimeNanos = System.nanoTime() - start;
		Map<String,Object> metrics=UnifiedRunMetrics.publish(workflows);
		Map<String,Object> diagnostics=RunDiagnostics.summary();
		RunDiagnostics.close();
		if(RunDiagnostics.decisionCount()!=((Number)metrics.get("totalTaskCount")).intValue())
			throw new IllegalStateException("Missing real decision diagnostics: "+methodKey);
		List<String> values = resultValues(templateLabel, scale, runSeed, workloadPath, methodKey,
				variant, metrics, diagnostics, runtimeNanos, gpopsPolicy, decisionTraceIdentity);
		if(consumer != null)
		{
			// 敏感性表沿用原始精度，不从格式化后的 CSV 字符串反算指标。
			String[] keys={"totalRentalCost","resourceUtilization","positiveTimeViolationRatio",
				"timeViolationSignedRatio","countViolationRatio","successRatePercent"};
			double[] six=new double[6];
			for(int i=0;i<6;i++)six[i]=((Number)metrics.get(keys[i])).doubleValue();
			consumer.accept(methodKey,six);
		}
		return values;
	}

    // TODO [新算法接入] 05 输出兼容：沿用提供的原版 20 列表头，新算法共用同一格式。
    private static final List<String> COLUMNS = Arrays.asList(
        "family", "scale", "seed", "workloadPath", "methodKey", "metricSet", "workflowCount",
        "totalTaskCount", "finishedTaskCount", "totalRentalCost", "resourceUtilization", "timeViolationSignedRatio",
        "deadlineDeviationSignedRatio", "positiveTimeViolationRatio", "countViolationRatio", "successRatePercent",
        "usedVmCount", "schedulingTimeTotalMs", "schedulingTimePerTaskMs", "runtimeMs",
        "variantKey", "inputSha256", "sourceSha256", "protocolFingerprint", "experimentProtocolSha256",
        "recordPath", "recordSha256", "decisionCount", "decisionMeanMs", "decisionP95Ms", "decisionP99Ms",
        "decisionMaxMs", "decisionNanos", "preprocessingNanos", "maxReadyCount", "maxVmOptions", "maxFilteredOptions",
        "firstPeriodCost", "extensionCost", "billedPeriods", "meanVmPrice", "runMode", "jobId");

    /** 从实际终态计算统一指标，不对算法排名或做显著性判断。 */
    //把一次运行的结果整理成一行
    // TODO [新算法接入] 06 输出兼容：各算法统一计算指标，新算法不另建一套结果字段。
    private static List<String> resultValues(String family, int scale, long seed, Path workloadPath,
            String methodKey, String variant, Map<String,Object> metrics, Map<String,Object> diagnostics,
            long runtimeNanos, GlobalPotentialSchedulingPolicy policy,String traceIdentity) throws IOException {
        double scheduleMs=((Number)diagnostics.get("scheduleNanos")).doubleValue()/1e6;
        int totalTasks=((Number)metrics.get("totalTaskCount")).intValue();
        Map<String,Object> row=new LinkedHashMap<String,Object>();
        row.put("family",family);row.put("scale",scale);row.put("seed",seed);
        row.put("workloadPath",workloadPath.toAbsolutePath().toString());row.put("methodKey",methodKey);row.put("metricSet",METRIC_SET);
        row.putAll(metrics);row.put("schedulingTimeTotalMs",scheduleMs);
        row.put("schedulingTimePerTaskMs",totalTasks==0?0:scheduleMs/totalTasks);row.put("runtimeMs",runtimeNanos/1e6);
        row.put("variantKey",variant);row.put("inputSha256",RunProtocol.sealInput(workloadPath));
        row.put("runMode",System.getProperty("gpops.runMode","standard"));
        row.put("jobId",System.getProperty("gpops.jobId","development"));
        row.put("sourceSha256",RunProtocol.sourceHash());row.put("protocolFingerprint",configurationFingerprint());
        row.put("experimentProtocolSha256",System.getProperty("gpops.experimentProtocolSha256","development"));
        row.put("recordPath","records/"+family+"-"+scale+"-seed"+seed+"-"+methodKey+"-"+variant+".json");
        row.put("recordSha256","");
        row.put("decisionCount",diagnostics.get("decisionCount"));row.put("decisionMeanMs",diagnostics.get("meanMs"));
        row.put("decisionP95Ms",diagnostics.get("p95Ms"));row.put("decisionP99Ms",diagnostics.get("p99Ms"));
        row.put("decisionMaxMs",diagnostics.get("maxMs"));
        for(String key:new String[]{"decisionNanos","preprocessingNanos","maxReadyCount","maxVmOptions","maxFilteredOptions"})row.put(key,diagnostics.get(key));
        List<String> values=new ArrayList<String>();
        for(String column:COLUMNS) {
            Object value=row.get(column);
            if(value==null)throw new IllegalStateException("Missing result column "+column);
            if(value instanceof Double && !Double.isFinite((Double)value))throw new IllegalStateException("Nonfinite result "+column);
            values.add(String.valueOf(value));
        }
        Map<String,Object> record=new LinkedHashMap<String,Object>();
        record.put("schema","unified-run-v3");record.put("status","complete");
        for(String key:new String[]{"family","scale","seed","methodKey","variantKey","inputSha256","sourceSha256","protocolFingerprint","experimentProtocolSha256","runMode","jobId"})record.put(key,row.get(key));
        record.put("runtimeEnvironment",runtimeEnvironment());
        record.put("parameters",environmentParameters());record.put("templates",templateIdentities());
        record.put("metrics",metrics);record.put("diagnostics",diagnostics);record.put("runtimeNanos",runtimeNanos);
        record.put("decisionTraceIdentity",traceIdentity);record.put("profileDirectory",System.getProperty("gpops.profileDir",""));
        record.put("gpopsAudit",policy==null?null:policyAudit(policy,false));
        record.put("opportunityMechanism",policy==null?null:policyAudit(policy,true));
        record.put("csvColumns",COLUMNS);record.put("csvValues",new ArrayList<String>(values));
        Path recordPath=OUTPUT_DIR.resolve(String.valueOf(row.get("recordPath")));
        RunProtocol.writeAtomic(recordPath,JsonSupport.toJson(record)+"\n");
        values.set(COLUMNS.indexOf("recordSha256"),WorkloadFingerprint.fromFile(recordPath));
        return values;
    }

    private static Object policyAudit(GlobalPotentialSchedulingPolicy policy,boolean mechanism) {
        try { return policy.getClass().getMethod(mechanism?"mechanismSummary":"auditSummary").invoke(policy); }
        catch(ReflectiveOperationException e) { throw new IllegalStateException("GPOPS diagnostics interface is not integrated",e); }
    }
    //把已完成的所有结果行写成 CSV 表格
    // TODO [新算法接入] 07 输出兼容：恢复原版 algorithm44_long.csv 的保存格式。
    private static void writeLongCsv(List<List<String>> rows) throws IOException {
    	//创建文件写入器
        Path target=OUTPUT_DIR.resolve("algorithm44_long.csv");
        Path temporary=Files.createTempFile(OUTPUT_DIR,"results-",".tmp");
        try (BufferedWriter writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            writeCsvLine(writer, COLUMNS);//先写表头
            for (List<String> row : rows) 
            	writeCsvLine(writer, row);//再逐行写数据
        }
        try {Files.move(temporary,target,java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING);}
        catch(java.nio.file.AtomicMoveNotSupportedException e) {Files.move(temporary,target,java.nio.file.StandardCopyOption.REPLACE_EXISTING);}
    }
    /** 参数随每批结果落盘；宿主机环境及源码/输入哈希由 Python 入口补齐。 */
    //把实验参数和完成进度写成 JSON
    // TODO [新算法接入] 08 输出兼容：恢复原版 algorithm44_summary.json 的字段。
    private static void writeSummary(int count, boolean complete) throws IOException {
        Map<String,Object> s = new LinkedHashMap<String,Object>();
        s.put("status", complete ? "complete" : "partial"); s.put("methodRows", count);
        s.put("family", templateLabel); s.put("templateFiles", Arrays.asList(xmlFiles));
        s.put("methods", Arrays.asList(methods)); s.put("scales", scaleList()); s.put("seeds", seedList());
        s.put("arrivalLambda", arrivalLambda); s.put("deadlineFactorGamma", deadlineFactor);
        s.put("executionVarianceAlpha", executionVarianceAlpha); s.put("transferVarianceBeta", transferVarianceBeta);
        s.put("varDeviation", VAR_DEVIATION); s.put("metricSet", METRIC_SET); s.put("schema", "unified-run-v3");
        s.put("gpopsVariant",gpopsVariant);s.put("sourceSha256",RunProtocol.sourceHash());
        s.put("runMode",System.getProperty("gpops.runMode","standard"));
        s.put("jobId",System.getProperty("gpops.jobId","development"));
        s.put("experimentProtocolSha256",System.getProperty("gpops.experimentProtocolSha256","development"));
        s.put("rmwsPublishedProtocol", rmwsProtocol());
        s.put("rmwsImplementation","existing-fixed-weight-adaptation");
        s.put("protocolFingerprint",configurationFingerprint());
        RunProtocol.writeAtomic(OUTPUT_DIR.resolve("algorithm44_summary.json"),JsonSupport.toJson(s)+"\n");
    }
    //决定允许从哪些模板里抽取
    //根据一个类别名称选择模板
	private static void applyTemplateFilter(String filter)
	{
		String normalized = filter.toLowerCase(Locale.ROOT).replace('_', '-');//统一输入格式
		//空字符串、mixed、all：使用全部模板
		if(normalized.isEmpty() || "mixed".equals(normalized) || "all".equals(normalized))
		{
			templateLabel = "mixed";
			xmlFiles = MIXED_XML_FILES;
			return;
		}
		//small-medium、medium、non-large：排除大模板
		if("small-medium".equals(normalized) || "medium".equals(normalized) || "non-large".equals(normalized))
		{
			templateLabel = "small-medium";
			xmlFiles = filterXmlFiles(false, null);//(选择非大模板，不限制工作流家族)
			return;
		}
		//large、large-only：只选大模板
		if("large".equals(normalized) || "large-only".equals(normalized))
		{
			templateLabel = "large";
			xmlFiles = filterXmlFiles(true, null);
			return;
		}
		//其他名称：尝试按工作流家族筛选
		String family = canonicalFamilyLabel(normalized);
		if(family != null)
		{
			templateLabel = family;
			xmlFiles = filterXmlFiles(false, family);
			return;
		}
		throw new IllegalArgumentException("Unknown template filter: " + filter);
	}
	//不按类别筛选，直接指定文件
	private static void applyXmlList(String rawList)
	{
		if(rawList.isEmpty())
		{
			throw new IllegalArgumentException("--xml-list cannot be empty");
		}
		String[] parts = rawList.split(",");
		List<String> selected = new ArrayList<String>();
		//遍历每一项并去掉前后空格
		for(String part: parts)
		{
			String value = part.trim();
			if(value.isEmpty())
			{
				continue;
			}
			//没有.xml 后缀就补上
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
	//把家族名称统一成标准名称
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
	//真正执行文件筛选
	private static String[] filterXmlFiles(boolean largeOnly, String family)
	{
		List<String> selected = new ArrayList<String>();
		for(String xmlFile: MIXED_XML_FILES)
		{
			String lower = xmlFile.toLowerCase(Locale.ROOT);
			//如果指定了家族，就检查文件名前缀
			if(family != null && !lower.startsWith(family.toLowerCase(Locale.ROOT)))
			{
				continue;
			}
			//判断这个文件是不是大模板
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
	//把标签整理成适合文件名的格式：：转小写、把连续的非英文字母、非数字字符替换为一个 -、去掉开头或结尾的 -
	private static String sanitizeFileLabel(String value)
	{
		return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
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
	
	//生成方法接收工作流数量
	private static List<Workflow> generateWorkload(List<TempWorkflow> tempWorkflows, int workflowCount, long seed)
	{
		List<Workflow> templates = materializeTemplateWorkflows(tempWorkflows);//可选模板
		Random random = new Random(seed);//随机数生成器的创建
		List<Workflow> workflows = new ArrayList<Workflow>();//已经生成的工作流列表
		int workflowId = 0;//下一个工作流编号
		int arrivalTime = 0;//当前处理的仿真到达时刻
		//用循环限制生成数量
		while(workflows.size() < workflowCount)
		{
			// 每个仿真时间单位抽取到达数量；λ 越大，平均到达的工作流越多。
			int arrivingWorkflowCount = poisson(StaticfinalTags.arrivalLamda, random);//随机生成到达数量，进而确定到达时间
			//抽到0，表示这个时刻没有请求，跳到下一时刻
			if(arrivingWorkflowCount == 0)
			{
				arrivalTime++;
				continue;
			}
			for(int index = 0; index < arrivingWorkflowCount && workflows.size() < workflowCount; index++)
			{
				Workflow template = templates.get(random.nextInt(templates.size()));//随机选择已有工作流模板
				List<WTask> copiedTasks = cloneWorkflowTasks(template, workflowId,
						new Random(seed + 7919L * (workflowId + 1L)));//复制任务并生成传输扰动：
				bindTaskDependencies(copiedTasks);//建立实际任务对象之间的依赖
				// 工作流截止时刻 D = 到达时刻 A + 模板基准 makespan × 截止期系数 γ。
				int deadline = (int)(arrivalTime + template.getMakespan() * StaticfinalTags.deadlineBase);
				//构造工作流并加入列表
				Workflow workflow = new Workflow(workflowId, template.getWorkflowName(), arrivalTime,
						template.getMakespan(), deadline);
				workflow.setTaskList(copiedTasks);
				workflows.add(workflow);
				workflowId++;
			}
			arrivalTime++;
		}
		// 保存本组仿真的实际执行时长输入；三种算法随后分别读取这同一份负载。
		assignSeededRealTaskExecutionTimes(workflows, random);
		return workflows;
	}
	//读取选中的模板文件
	private static List<TempWorkflow> readMixedTemplates() throws IOException, DocumentException
	{
		List<TempWorkflow> templates = new ArrayList<TempWorkflow>();//先创建一个空列表，用于保存读取好的模板
		for(String xmlFile: xmlFiles)
		{
			Path path = XML_DIR.resolve(xmlFile);//把模板目录与当前文件名组合起来
			if(!Files.exists(path))
			{
				throw new IllegalStateException("Missing XML template: " + path);
			}
			templates.add(readWorkflowTemplate(path));
		}
		return templates;
	}
	//打开一个 XML，读取任务
	private static TempWorkflow readWorkflowTemplate(Path xmlPath) throws DocumentException
	{
		SAXReader reader = new SAXReader();//建 XML 读取工具
		Document document = reader.read(xmlPath.toFile());//读取文件，得到整份 XML 文档
		Element root = document.getRootElement();//获取文档最外层元素
		List<Element> taskElements = root.elements("job");//取出所有任务
		List<TempWTask> tempTasks = new ArrayList<TempWTask>();//创建空的临时任务列表，用来存接下来创建的任务对象
		for(Element taskElement: taskElements)
		{
			String taskId = taskElement.attributeValue("id");//读取id
			double runtime = Double.parseDouble(taskElement.attributeValue("runtime"));//读取运行时长
			tempTasks.add(new TempWTask(taskId, -1, runtime, 1.0));//（任务编号，尚未分配实际工作流实例编号，从模板读取的执行时长，临时任务对象中的利用率字段值）
		}
		List<Element> childElements = root.elements("child");//读取 <child>
		for(Element childElement: childElements)
		{
			String childTaskId = childElement.attributeValue("ref");//读取当前子任务编号。
			List<String> inputFiles = collectInputFiles(taskElements, childTaskId);//查找子任务需要哪些输入文件。
			//准备一个遍历工具 iterator，只要还有下一个元素，就继续循环
			for(java.util.Iterator<Element> iterator = childElement.elementIterator(); iterator.hasNext();)
			{
				Element parentElement = iterator.next();//遍历其中的父元素：
				String parentTaskId = parentElement.attributeValue("ref");//读取父任务编号
				long dataSize = resolveDataSize(taskElements, parentTaskId, inputFiles);//计算父任务 A 输出、同时又被子任务 B 使用的数据总量
				if(dataSize == 0)
				{
					dataSize = 1;
				}
				for(TempWTask childTask: tempTasks)
				{
					if(childTask.getTaskId().equals(childTaskId))
					{
						//找到正在读取的子任务，将其父任务和数据传输量输入
						childTask.getParentTaskList().add(new Constraint(parentTaskId, dataSize));
						break;
					}
				}
			}
		}
		//建立后继列表。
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
	//找出子任务需要哪些文件
	private static List<String> collectInputFiles(List<Element> taskElements, String taskId)
	{
		List<String> inputFiles = new ArrayList<String>();
		for(Element taskElement: taskElements)
		{
			if(!taskId.equals(taskElement.attributeValue("id")))
			{
				continue;
			}
			//遍历任务内部的 XML 子元素
			for(java.util.Iterator<Element> iterator = taskElement.elementIterator(); iterator.hasNext();)
			{
				Element dataElement = iterator.next();//取出一个子元素
				if("input".equals(dataElement.attributeValue("link")))
				{
					//判断它的 link 属性是不是 input，如果是，就读取文件名并保存：
					inputFiles.add(dataElement.attributeValue("file"));
				}
			}
			break;
		}
		return inputFiles;
	}
	//计算父任务向当前子任务传多少数据
	private static long resolveDataSize(List<Element> taskElements, String parentTaskId, List<String> inputFiles)
	{
		long dataSize = 0;
		for(Element taskElement: taskElements)
		{
			if(!parentTaskId.equals(taskElement.attributeValue("id")))
			{
				continue;
			}
			//找到该父任务后，遍历它里面的元素
			for(java.util.Iterator<Element> iterator = taskElement.elementIterator(); iterator.hasNext();)
			{
				Element dataElement = iterator.next();
				//只保留父任务的输出文件，
				if(!"output".equals(dataElement.attributeValue("link")))
				{
					continue;
				}
				String outputFile = dataElement.attributeValue("file");
				for(String inputFile: inputFiles)
				{				
					//找到输出文件，判断当前子任务是否需要这个文件
					if(inputFile.equals(outputFile))
					{
						dataSize = Math.addExact(dataSize, Math.round(Double.parseDouble(dataElement.attributeValue("size"))));
					}
				}
			}
			break;
		}
		return dataSize;
	}
	//把临时对象转换为后续使用的模板对象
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
				task.getParentIDList().addAll(copyConstraintList(tempTask.getParentTaskList()));//复制前驱依赖记录
				task.getSuccessorIDList().addAll(copyConstraintList(tempTask.getSuccessorTaskList()));//复制后继依赖记录
				taskList.add(task);//把这个新任务加入当前模板的任务列表
			}
			//（工作流编号，名称，到达时间，makespan，截止时间）
			Workflow workflow = new Workflow(-1, tempWorkflow.getWorkflowName(), -1, -1, -1);
			workflow.setTaskList(taskList);//将新建的任务列表放进工作流模板
			workflow.setMakespan(WorkflowProducer.CalculateMakespan(workflow));//计算基准makespan
			templateInstances.add(workflow);//把转换好的模板放进工作流列表。
		}
		return templateInstances;
	}
	//逐条复制依赖记录
	private static List<Constraint> copyConstraintList(List<Constraint> constraints)
	{
		List<Constraint> copied = new ArrayList<Constraint>(constraints.size());
		for(Constraint constraint: constraints)
		{
			copied.add(new Constraint(constraint.getTaskId(), constraint.getDataSize()));
		}
		return copied;
	}
	//复制任务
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
		applySeededTransferVariance(copiedTasks, transferRandom);//开始传输数据量扰动
		return copiedTasks;
	}
	
	//传输数据量扰动
	private static void applySeededTransferVariance(List<WTask> tasks, Random random)
	{
		if(transferVarianceBeta <= 0.0)
		{
			return;
		}
		Map<String, Long> variedEdgeSizes = new LinkedHashMap<String, Long>();
		for(WTask child: tasks)
		{
			for(Constraint parent: child.getParentIDList())
			{
				String key = edgeKey(parent.getTaskId(), child.getTaskId());
				if(!variedEdgeSizes.containsKey(key))
				{
					variedEdgeSizes.put(key, Long.valueOf(variedTransferSize(parent.getDataSize(), random)));//数据量随机
				}
			}
		}
		//把数据传输量随机后的结果分别写给子任务和父任务
		for(WTask task: tasks)
		{
			List<Constraint> variedParents = new ArrayList<Constraint>();
			for(Constraint parent: task.getParentIDList())
			{
				String key = edgeKey(parent.getTaskId(), task.getTaskId());
				Long dataSize = variedEdgeSizes.get(key);
				variedParents.add(new Constraint(parent.getTaskId(),
						dataSize == null ? parent.getDataSize() : dataSize.longValue()));
			}
			task.getParentIDList().clear();
			task.getParentIDList().addAll(variedParents);

			List<Constraint> variedSuccessors = new ArrayList<Constraint>();
			for(Constraint successor: task.getSuccessorIDList())
			{
				String key = edgeKey(task.getTaskId(), successor.getTaskId());
				Long dataSize = variedEdgeSizes.get(key);
				variedSuccessors.add(new Constraint(successor.getTaskId(),
						dataSize == null ? successor.getDataSize() : dataSize.longValue()));
			}
			task.getSuccessorIDList().clear();
			task.getSuccessorIDList().addAll(variedSuccessors);
		}
	}
	private static String edgeKey(String parentTaskId, String childTaskId)
	{
		return parentTaskId + "->" + childTaskId;
	}
	private static long variedTransferSize(long baseSize, Random random)
	{
		double multiplier = 1.0 + random.nextGaussian() * transferVarianceBeta;//随机生成每条依赖边的传输数据量
		if(multiplier < 0.05)
		{
			multiplier = 0.05;
		}
		double bytes=Math.max(1L,baseSize)*multiplier;
            if(!Double.isFinite(bytes) || bytes>=Long.MAX_VALUE)throw new IllegalArgumentException("Transfer size exceeds supported 64-bit bytes");
            return Math.max(1L,Math.round(bytes));
	}
	//从任务编号关联到任务对象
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
						connectedTask.getParentTaskList().add(new ConstraintWTask(parentTask, parentConstraint.getDataSize()));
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
						connectedTask.getSuccessorTaskList().add(new ConstraintWTask(successorTask, successorConstraint.getDataSize()));
						break;
					}
				}
			}
		}
	}
	//生成任务真实基础执行时间
	private static void assignSeededRealTaskExecutionTimes(List<Workflow> workflows, Random random)
	{
		for(Workflow workflow: workflows)
		{
			for(WTask task: workflow.getTaskList())
			{
				double standardDeviation = task.getBaseExecutionTime() * StaticfinalTags.standardDeviation;
				//随机生成每个任务的实际基础执行时长
				int realBaseExecutionTime =(int)Math.round(task.getBaseExecutionTime() + random.nextGaussian() * standardDeviation);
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
	//计算每个时刻随机到达数量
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
	//把 RMWS 实现标签和权重说明写进汇总信息
    private static Map<String,Object> rmwsProtocol() {
        Map<String,Object> p=new LinkedHashMap<String,Object>();
        p.put("methodKey","rmws-published");p.put("implementation","published-PUR-LFT-incremental-cost-v2");
        p.put("theta",1.5);p.put("authorCodeVerified",Boolean.FALSE);
        p.put("source","Ma et al. 2021, Algorithms 1-3, Eqs. 1-12; adapted to common simulator");
        return p;
    }
    static String configurationFingerprint() throws IOException {
        String identity="unified-v3-physical-forecast;source="+RunProtocol.sourceHash()
                +";environment="+JsonSupport.toJson(environmentParameters())+";templates="+JsonSupport.toJson(templateIdentities());
        return WorkloadFingerprint.sha256(identity.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String,Object> environmentParameters() {
        Map<String,Object> p=new LinkedHashMap<String,Object>();
        p.put("alpha",executionVarianceAlpha);p.put("beta",transferVarianceBeta);
        p.put("gamma",deadlineFactor);p.put("lambda",arrivalLambda);p.put("z",VAR_DEVIATION);
        p.put("startupSeconds",StaticfinalTags.createVmTime);p.put("billingSeconds",StaticfinalTags.VmSlot);
        p.put("bandwidthBytesPerSecond",StaticfinalTags.bandwidth);
        List<Object> vmTypes=new ArrayList<Object>();
        for(vmInfo.VmResource.VmParameter vm:vmInfo.VmResource.VmParameter.values()) {
            Map<String,Object> type=new LinkedHashMap<String,Object>();
            type.put("name",vm.getVmType());type.put("durationMultiplier",vm.getFactor());type.put("price",vm.getPrice());vmTypes.add(type);
        }
        p.put("vmTypes",vmTypes);return p;
    }

    private static Map<String,Object> templateIdentities() throws IOException {
        Map<String,Object> ids=new LinkedHashMap<String,Object>();
        for(String file:xmlFiles)ids.put(file,WorkloadFingerprint.fromFile(XML_DIR.resolve(file)));
        return ids;
    }

    private static Map<String,Object> outputIdentity() throws IOException {
        Map<String,Object> p=new LinkedHashMap<String,Object>();
        p.put("schema","unified-run-v3");p.put("configurationFingerprint",configurationFingerprint());
        p.put("sourceSha256",RunProtocol.sourceHash());
        p.put("experimentProtocolSha256",System.getProperty("gpops.experimentProtocolSha256","development"));
        p.put("methods",Arrays.asList(methods));p.put("gpopsVariant",gpopsVariant);
        p.put("scales",scaleList());p.put("seeds",seedList());
        p.put("runMode",System.getProperty("gpops.runMode","standard"));
        p.put("jobId",System.getProperty("gpops.jobId","development"));
        p.put("runtimeEnvironment",runtimeEnvironment());
        p.put("mechanismEnabled",Boolean.getBoolean("gpops.mechanism"));
        p.put("decisionTraceEnabled",!System.getProperty("gpops.profileDir","").isEmpty());
        p.put("javaRuntime",System.getProperty("java.runtime.version"));
        p.put("javaVm",System.getProperty("java.vm.name"));
        p.put("osArch",System.getProperty("os.arch"));
        Map<String,Object> libs=new LinkedHashMap<String,Object>();
        List<Path> libraries=new ArrayList<Path>();
        try(java.util.stream.Stream<Path> paths=Files.list(Paths.get("lib"))) {
            paths.filter(path -> path.toString().endsWith(".jar")).forEach(libraries::add);
        }
        java.util.Collections.sort(libraries);
        for(Path path:libraries)libs.put(path.getFileName().toString(),WorkloadFingerprint.fromFile(path));
        p.put("libraries",libs);return p;
    }

    private static Map<String,Object> runtimeEnvironment() {
        Map<String,Object> p=new LinkedHashMap<String,Object>();
        p.put("maxHeapBytes",Runtime.getRuntime().maxMemory());
        p.put("availableProcessors",Runtime.getRuntime().availableProcessors());
        p.put("executionConcurrencyCap",Integer.getInteger("gpops.concurrencyCap",1));
        p.put("javaVmArguments",java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
        Map<String,Object> effective=new LinkedHashMap<String,Object>();
        try {
            javax.management.MBeanServer server=java.lang.management.ManagementFactory.getPlatformMBeanServer();
            javax.management.ObjectName diagnostic=new javax.management.ObjectName("com.sun.management:type=HotSpotDiagnostic");
            for(String name:new String[]{"MaxHeapSize","ActiveProcessorCount","ParallelGCThreads","ConcGCThreads"}) {
                javax.management.openmbean.CompositeData option=(javax.management.openmbean.CompositeData)server.invoke(
                    diagnostic,"getVMOption",new Object[]{name},new String[]{"java.lang.String"});
                effective.put(name,Long.valueOf(String.valueOf(option.get("value"))));
            }
        } catch(Exception exception) {
            throw new IllegalStateException("Cannot capture effective JVM heap/thread settings",exception);
        }
        p.put("effectiveJvmOptions",effective);
        return p;
    }

    private static void validateRunMode() {
        String mode=System.getProperty("gpops.runMode","standard");
        boolean trace=!System.getProperty("gpops.profileDir","").isEmpty();
        boolean mechanism=Boolean.getBoolean("gpops.mechanism");
        if(!mode.equals("standard") && !mode.equals("overhead") && !mode.equals("mechanism"))throw new IllegalArgumentException("Unknown run mode");
        if(trace!=!mode.equals("standard") || mechanism!=mode.equals("mechanism"))
            throw new IllegalArgumentException("Run mode, decision trace and mechanism flags disagree");
        if(!mode.equals("standard") && (methods.length!=1 || !methods[0].equals("gpops")))
            throw new IllegalArgumentException("Internal profile/mechanism mode requires GPOPS alone");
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
	//将规模数组转换成列表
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

	/** 敏感性入口复用相同的工作流生成、调度和指标计算，不写主实验结果表。 */
	// TODO [新算法接入] 09 敏感性接入：复用运行流程，将新算法的六项指标交给独立敏感性入口。
	static void runSensitivityCase(String[] args, Path temporaryDirectory,
			SensitivityResultConsumer consumer) throws Exception
	{
		parseArgs(args);//解析敏感性入口传过来的设置
		if(seeds.length != 1 || scales.length != 1)
		{
			throw new IllegalArgumentException("A sensitivity case requires one seed and one scale.");
		}
		applyExperimentParameters();//把当前实验设置应用到原程序使用的公共参数中
		OUTPUT_DIR=temporaryDirectory.resolve("run-records");
		Files.createDirectories(OUTPUT_DIR);
		Files.createDirectories(temporaryDirectory);//确保临时工作流目录存在
		//创建一个文件名不重复的临时文件，保存本次实验的工作流输入
		Path workloadPath = Files.createTempFile(temporaryDirectory, "workload-", ".dat");
		try
		{
			//生成工作流
			List<Workflow> workflows = generateWorkload(readMixedTemplates(), scales[0],
					seeds[0] * 1000003L + scales[0]);
			WorkflowDatasetIO.writeWorkflows(workloadPath, workflows);//把刚生成的工作流保存到临时文件
			for(String methodKey: methods)//遍历本次需要运行的算法
			{	
				runMethod(scales[0], seeds[0], workloadPath, methodKey, consumer);
			}
		}
		finally
		{
			Files.deleteIfExists(workloadPath);//清理这次临时工作流文件
		}
	}

	interface SensitivityResultConsumer
	{
		void accept(String methodKey, double[] metrics) throws IOException;
	}

	private static void loadExistingRows(List<List<String>> rows, Set<String> completedKeys) throws IOException
	{
		Path csvPath = OUTPUT_DIR.resolve("algorithm44_long.csv");
		List<String> lines = Files.exists(csvPath)?Files.readAllLines(csvPath, StandardCharsets.UTF_8):new ArrayList<String>();
		if(Files.exists(csvPath)) {
		if(lines.isEmpty() || !parseCsvLine(lines.get(0)).equals(COLUMNS))
			throw new IOException("Resume requires the sealed current unified-run-v3 schema");
		for(int index = 1; index < lines.size(); index++)
		{
			if(lines.get(index).trim().isEmpty()) continue;
			List<String> values = parseCsvLine(lines.get(index));
			if(values.size() != COLUMNS.size()) throw new IOException("Incomplete CSV row: " + (index + 1));
			validateStoredRow(values);
			String key=runKey(values.get(0),Integer.parseInt(values.get(1)),Long.parseLong(values.get(2)),values.get(4));
			if(!completedKeys.add(key))throw new IOException("Duplicate completed run: "+key);
			rows.add(values);
		}
		}
		// A record is committed before the CSV. Recover a validated orphan after interruption.
		Path records=OUTPUT_DIR.resolve("records");
		if(Files.isDirectory(records))try(java.util.stream.Stream<Path> paths=Files.list(records)) {
			List<Path> files=new ArrayList<Path>();paths.filter(p -> p.toString().endsWith(".json")).forEach(files::add);
			java.util.Collections.sort(files);
			for(Path file:files) {
				Map<?,?> record=(Map<?,?>)JsonSupport.parseJson(JsonSupport.readString(file));
				List<?> raw=(List<?>)record.get("csvValues");
				if(raw==null || raw.size()!=COLUMNS.size())throw new IOException("Unsealed run record: "+file);
				List<String> values=new ArrayList<String>();for(Object value:raw)values.add((String)value);
				values.set(COLUMNS.indexOf("recordSha256"),WorkloadFingerprint.fromFile(file));
				validateStoredRow(values);
				String key=runKey(values.get(0),Integer.parseInt(values.get(1)),Long.parseLong(values.get(2)),values.get(4));
				if(completedKeys.add(key))rows.add(values);
			}
		}
	}

	private static void validateStoredRow(List<String> values) throws IOException {
		if(!values.get(COLUMNS.indexOf("sourceSha256")).equals(RunProtocol.sourceHash())
				|| !values.get(COLUMNS.indexOf("protocolFingerprint")).equals(configurationFingerprint())
				|| !values.get(COLUMNS.indexOf("experimentProtocolSha256")).equals(System.getProperty("gpops.experimentProtocolSha256","development")))
			throw new IOException("Run identity differs from this source/protocol");
		String method=values.get(4);
		if(!Arrays.asList(methods).contains(method))throw new IOException("Unexpected stored method");
		String expectedVariant=method.equals("gpops")?gpopsVariant:"default";
		if(!expectedVariant.equals(values.get(COLUMNS.indexOf("variantKey"))))throw new IOException("Stored variant differs");
		Path file=OUTPUT_DIR.resolve(values.get(COLUMNS.indexOf("recordPath"))).normalize();
		if(!file.toAbsolutePath().startsWith(OUTPUT_DIR.toAbsolutePath().normalize()))throw new IOException("Invalid record path");
		if(!Files.exists(file) || !WorkloadFingerprint.fromFile(file).equals(values.get(COLUMNS.indexOf("recordSha256"))))
			throw new IOException("Record checksum mismatch: "+file);
		Map<?,?> record=(Map<?,?>)JsonSupport.parseJson(JsonSupport.readString(file));
		List<String> withoutHash=new ArrayList<String>(values);withoutHash.set(COLUMNS.indexOf("recordSha256"),"");
		if(!withoutHash.equals(record.get("csvValues")) || !COLUMNS.equals(record.get("csvColumns")) || !"complete".equals(record.get("status")))
			throw new IOException("CSV disagrees with sealed run record");
		Path input=Paths.get(values.get(3));
		if(Files.exists(input) && !RunProtocol.sealInput(input).equals(values.get(COLUMNS.indexOf("inputSha256"))))
			throw new IOException("Stored input checksum mismatch");
	}

	private static void validateResumedInput(List<List<String>> rows,int scale,long seed,String method,Path input) throws IOException {
		String expected=RunProtocol.sealInput(input);
		for(List<String> row:rows)if(Integer.parseInt(row.get(1))==scale && Long.parseLong(row.get(2))==seed && row.get(4).equals(method)) {
			if(!expected.equals(row.get(COLUMNS.indexOf("inputSha256"))))throw new IOException("Regenerated paired input differs from stored record");
			return;
		}
		throw new IOException("Missing supposedly complete row");
	}

	private static List<String> parseCsvLine(String line) throws IOException
	{
		List<String> values = new ArrayList<String>();
		StringBuilder cell = new StringBuilder();
		boolean quoted = false;
		for(int index = 0; index < line.length(); index++)
		{
			char c = line.charAt(index);
			if(c == '"')
			{
				if(quoted && index + 1 < line.length() && line.charAt(index + 1) == '"')
				{
					cell.append('"');
					index++;
				}
				else quoted = !quoted;
			}
			else if(c == ',' && !quoted)
			{
				values.add(cell.toString());
				cell.setLength(0);
			}
			else cell.append(c);
		}
		if(quoted) throw new IOException("Incomplete quoted CSV field");
		values.add(cell.toString());
		return values;
	}

	private static String runKey(String family, int scale, long seed, String methodKey)
	{
		return family + "|" + seed + "|" + scale + "|" + methodKey;
	}
}
