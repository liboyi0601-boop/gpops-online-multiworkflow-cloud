package main;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 单因素敏感性实验：在 Eclipse 中直接运行本类即可。 */
public final class SensitivityAnalysisRunner
{
	// 下一轮独立运行四个参数的敏感性分析，不会自动启动默认参数主实验。
	private static final String[] PARAMETERS = {"alpha", "beta", "gamma", "lambda"};
	private static final String SCALES_ALPHA_BETA_GAMMA = "200,1000";
	private static final String SCALES_LAMBDA = "200,500";
	private static final String SEEDS = "311,313,317,331,337";
	// TODO [新算法接入] 10 敏感性算法列表：增加 String-parallel，支持四算法一起比较。
	private static final String METHODS = "nosf,rmws,gpops,smwdsa,rmws-published";
	private static final String OUTPUT_DIRECTORY = "sensitivity-results";
	// 首次运行本批次时在原目录备份旧结果后重新计算；同批次再次启动则自动续跑。
	// 以后需要整轮重跑时只改这个批次名，不必改输出目录。
	// TODO [新算法接入] 11 四算法实验批次：旧批次首次备份重算，同批次后续续跑。
	private static final String EXPERIMENT_BATCH = "unified-five-implementations-handoff-2026-10-25";

	// 每次只改变一个参数，其余三个参数都从这里取默认值。
	private static final String DEFAULT_ALPHA = "0.2";
	private static final String DEFAULT_BETA = "0.2";
	private static final String DEFAULT_GAMMA = "4";
	private static final String DEFAULT_LAMBDA = "0.2";
	private static final String[] ALPHA_VALUES = {"0.10", "0.15", "0.20", "0.25", "0.30", "0.35", "0.40", "0.45", "0.50"};
	private static final String[] BETA_VALUES = {"0.10", "0.15", "0.20", "0.25", "0.30", "0.35", "0.40", "0.45", "0.50"};
	private static final String[] GAMMA_VALUES = {"2", "3", "4", "5", "6", "7", "8"};
	private static final String[] LAMBDA_VALUES = {"0.05", "0.1", "0.2", "0.4", "0.8"};
	private static final String METRICS = "totalCost,resourceUtilization,positiveTimeViolation,"
			+ "timeViolationAuxiliary,countViolation,successRatePercent";
	private static final String CONTEXT = "parameter,parameterValue,alpha,beta,gamma,lambda,scale,";
	//设置表头
	private static final String SEED_HEADER = CONTEXT + "seed,methodKey," + METRICS;
	private static final String MEAN_HEADER = CONTEXT + "methodKey,seedCount," + METRICS;

	private SensitivityAnalysisRunner() {}

	public static void main(String[] args) throws Exception
	{
		if(Arrays.asList(args).contains("--help"))
		{
			//打印支持的运行参数说明
			System.out.println("SensitivityAnalysisRunner [--parameter=all|alpha|beta|gamma|lambda]"
					+ " [--scales=200,1000] [--seeds=311,313,...]"
					+ " [--methods=nosf,rmws,gpops,smwdsa,rmws-published] [--output-dir=sensitivity-results]"
					+ " [--xml-dir=data/templates/xml] [--xml-list=Montage_25.xml] [--dry-run]");
			System.out.println("Defaults: alpha,beta,gamma,lambda; alpha/beta/gamma scales=200,1000; lambda scales=200,500."
						+ " New batch backs up old results in the same output directory; the same batch resumes."
						+ " --scales overrides scales for every selected parameter.");
			return;
		}
		Config config = new Config(args);//创建一个配置对象
		for(String parameter: config.parameters)//依次遍历需要分析的参数
		{
			long runs = (long)values(parameter).length * config.scalesFor(parameter).length
					* config.seeds.length * config.methods.length;//运行次数
			//打印当前参数的实验计划
			System.out.println("Sensitivity " + parameter + ": values=" + Arrays.toString(values(parameter))
					+ ", scales=" + Arrays.toString(config.scalesFor(parameter)) + ", seeds=" + config.seeds.length
					+ ", methods=" + config.methods.length + ", runs=" + runs
					+ ", batch=" + EXPERIMENT_BATCH
					+ ", output=" + config.output.resolve(parameter).toAbsolutePath());
			if(!config.dryRun)//如果不是只查看计划模式
			{
				runParameter(config, parameter);
			}
		}
	}
     //完成一整组敏感性分析
	private static void runParameter(final Config config, String parameter) throws Exception
	{
		final Path directory = config.output.resolve(parameter);//得到当前分析的目录
		Files.createDirectories(directory);//创建目录
		verifyConfiguration(config, parameter, directory);//检查已有配置能不能与当前实验继续使用
		final Map<String, String[]> planned = buildPlan(config, parameter, config.scalesFor(parameter));//建立完整实验计划
		final Map<String, double[]> results = loadResults(directory.resolve("seed_results.csv"), planned);//读取已经完成的实验结果
		writeTables(config, parameter, directory, planned, results);//根据当前已完成结果，先整理一次两张表
		System.out.println("Completed records loaded: " + results.size() + "/" + planned.size());
		for(String value: values(parameter))//遍历当前参数的每个取值
		{
			final Point point = new Point(parameter, value);//建立当前参数点
			for(final int scale: config.scalesFor(parameter))//遍历当前参数对应的规模
			{
				for(final long seed: config.seeds)//依次遍历种子
				{
					List<String> pending = new ArrayList<String>();//新建一个空列表，保存当前参数点、规模、种子下尚未运行的算法。
					for(String method: config.methods)//遍历本次选择的算法
						if(!results.containsKey(key(point.context(scale, seed, method))))
							pending.add(method);
					if(pending.isEmpty()) continue;
					//打印即将运行的条件和待运行算法
					System.out.println("Start " + parameter + "=" + value + " scale=" + scale
							+ " seed=" + seed + " methods=" + pending);
					//调用原实验，并规定结果返回后怎么处理
					Algorithm44PaperScaleMixedMainRunner.runSensitivityCase(
							point.runnerArgs(config, scale, seed, pending), directory.resolve(".workloads"),
							new Algorithm44PaperScaleMixedMainRunner.SensitivityResultConsumer()
					{
						@Override
						//定义接收结果的方法
						public void accept(String method, double[] metrics) throws IOException
						{
							checkMetrics(metrics);//检查结果
							results.put(key(point.context(scale, seed, method)), metrics);//把本次实验结果放入已完成结果集合
							// 每完成一个算法就保存；中断后再次运行会跳过已完成记录。
							writeTables(config, point.parameter, directory, planned, results);
							System.out.println("Saved " + results.size() + "/" + planned.size()
									+ " " + point.parameter + "=" + point.value + " scale=" + scale
									+ " seed=" + seed + " method=" + method);
						}
					});
				}
			}
		}
		System.out.println("Sensitivity complete: " + directory.toAbsolutePath());
	}
    //建立全部实验组合
	private static Map<String, String[]> buildPlan(Config config, String parameter, int[] scales)
	{
		return buildPlan(config, parameter, scales, config.methods);
	}

	private static Map<String, String[]> buildPlan(Config config, String parameter, int[] scales, String[] methods)
	{
		Map<String, String[]> planned = new LinkedHashMap<String, String[]>();//建立一个保存实验计划的表
		for(String value: values(parameter))
		{
			Point point = new Point(parameter, value);
			for(int scale: scales)
				for(long seed: config.seeds)
					for(String method: methods)
					{
						String[] context = point.context(scale, seed, method);//整理这一条实验的条件
						planned.put(key(context), context);//把这次实验登记到计划中
					}
		}
		return planned;
	}
	
    //检查新旧配置
	private static void verifyConfiguration(Config config, String parameter, Path directory) throws IOException
	{
		String signature = "sensitivity-schema=1\nbatch=" + EXPERIMENT_BATCH + "\nparameter=" + parameter
				+ "\nvalues=" + Arrays.toString(values(parameter))
				+ "\ndefaults=" + DEFAULT_ALPHA + "," + DEFAULT_BETA + "," + DEFAULT_GAMMA + "," + DEFAULT_LAMBDA
				+ "\nscales=" + Arrays.toString(config.scalesFor(parameter)) + "\nseeds=" + Arrays.toString(config.seeds)
				+ "\nmethods=" + Arrays.toString(config.methods) + "\nxmlDir=" + config.xmlDirectory
				+ "\nxmlList=" + config.xmlList;
		Path manifest = directory.resolve("configuration.txt");//得到配置记录文件的路径
		if(Files.exists(manifest))
		{
			//按 UTF-8 读取全部行，再用换行符拼成一个字符串
			String previous = String.join("\n", Files.readAllLines(manifest, StandardCharsets.UTF_8));
			if(!Arrays.asList(previous.split("\n")).contains("batch=" + EXPERIMENT_BATCH))
				startNewBatch(config, parameter, directory, signature);
			else if(!signature.equals(previous))//同一批次仍检查实验设置，避免把不同条件的结果混用
				migrateCompatibleConfiguration(config, parameter, directory, previous, signature);
		}
		else
		{
			if(Files.exists(directory.resolve("seed_results.csv")) || Files.exists(directory.resolve("mean_results.csv")))
				startNewBatch(config, parameter, directory, signature);
			else
				writeAtomic(manifest, Arrays.asList(signature.split("\n", -1)));//写入当前配置
		}
	}

	/** 只在新启动的进程运行到当前参数时执行；编辑源码不会立即改写已有实验文件。 */
	private static void startNewBatch(Config config, String parameter, Path directory, String signature) throws IOException
	{
		Path backup = backupResultFiles(directory, parameter + "-before-new-batch-");
		Map<String, String[]> planned = buildPlan(config, parameter, config.scalesFor(parameter));
		writeTables(config, parameter, directory, planned, new LinkedHashMap<String, double[]>());
		// 配置最后写入：如果重置途中中断，下次仍会识别为旧批次；旧数据已在备份中。
		writeAtomic(directory.resolve("configuration.txt"), Arrays.asList(signature.split("\n", -1)));
		System.out.println("New experiment batch " + EXPERIMENT_BATCH + ": " + parameter
				+ " starts from zero; previous files backed up to " + backup.toAbsolutePath());
	}

	private static Path backupResultFiles(Path directory, String prefix) throws IOException
	{
		Path backupRoot = directory.getParent().resolve("_backups");
		Files.createDirectories(backupRoot);
		Path backup = Files.createTempDirectory(backupRoot, prefix);
		for(String filename: new String[] {"configuration.txt", "seed_results.csv", "mean_results.csv"})
			if(Files.exists(directory.resolve(filename)))
				Files.copy(directory.resolve(filename), backup.resolve(filename));
		return backup;
	}

	/** 允许缩小规模集合或增加算法；先备份再复用旧记录，不迁移已有 α 文件。 */
	private static void migrateCompatibleConfiguration(Config config, String parameter, Path directory,
			String previous, String signature) throws IOException
	{
		String scaleLine = null;
		String methodLine = null;
		for(String line: previous.split("\n"))
		{
			if(line.startsWith("scales=[") && line.endsWith("]")) scaleLine = line;
			if(line.startsWith("methods=[") && line.endsWith("]")) methodLine = line;
		}
		if("alpha".equals(parameter) || scaleLine == null || methodLine == null
				|| !previous.replace("\n" + scaleLine,
						"\nscales=" + Arrays.toString(config.scalesFor(parameter)))
						.replace("\n" + methodLine, "\nmethods=" + Arrays.toString(config.methods)).equals(signature))
			throw new IllegalArgumentException("Experiment settings differ from " + directory.resolve("configuration.txt")
					+ ". Use a new --output-dir; existing alpha results are preserved.");
		int[] previousScales = Config.parseScales(scaleLine.substring("scales=[".length(), scaleLine.length() - 1));
		for(int scale: config.scalesFor(parameter))
			if(!Arrays.stream(previousScales).anyMatch(oldScale -> oldScale == scale))
				throw new IllegalArgumentException("Only a subset of existing scales can be reused; use a new --output-dir.");
		String[] previousMethods = splitUnique(methodLine.substring("methods=[".length(), methodLine.length() - 1));
		if(!Arrays.asList(config.methods).containsAll(Arrays.asList(previousMethods)))
			throw new IllegalArgumentException("Existing methods must be retained when adding algorithms; use a new --output-dir.");

		Map<String, double[]> previousResults = loadResults(directory.resolve("seed_results.csv"),
				buildPlan(config, parameter, previousScales, previousMethods));
		Map<String, String[]> planned = buildPlan(config, parameter, config.scalesFor(parameter));
		Map<String, double[]> retained = new LinkedHashMap<String, double[]>();
		for(String key: planned.keySet())
			if(previousResults.containsKey(key)) retained.put(key, previousResults.get(key));

		Path backup = backupResultFiles(directory, parameter + "-before-config-change-");
		writeTables(config, parameter, directory, planned, retained);
		// 最后更新配置：若此前写表中断，旧配置仍能接受已筛选的明细，下次启动可再次迁移。
		writeAtomic(directory.resolve("configuration.txt"), Arrays.asList(signature.split("\n", -1)));
		System.out.println("Configuration change: retained " + retained.size() + "/" + previousResults.size()
				+ " completed records; original files backed up to " + backup.toAbsolutePath());
	}
	
     //读取明细表
	private static Map<String, double[]> loadResults(Path path, Map<String, String[]> planned) throws IOException
	{
		Map<String, double[]> results = new LinkedHashMap<String, double[]>();
		if(!Files.exists(path)) return results;
		List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
		if(lines.isEmpty() || !SEED_HEADER.equals(lines.get(0)))
			throw new IOException("Unexpected sensitivity CSV header: " + path);
		for(int index = 1; index < lines.size(); index++)
		{
			String[] cells = lines.get(index).split(",", -1);
			if(cells.length != 15) throw new IOException("Invalid sensitivity row " + (index + 1));//检查列数
			String[] context = Arrays.copyOf(cells, 9);//复制前九列实验条件
			String key = key(context);//生成实验标识
			if(!Arrays.equals(context, planned.get(key)) || results.containsKey(key))
				throw new IOException("Unexpected or duplicate sensitivity row " + (index + 1));
			double[] metrics = new double[6];//生成实验标识
			for(int metric = 0; metric < metrics.length; metric++)
				metrics[metric] = Double.parseDouble(cells[9 + metric]);
			checkMetrics(metrics);
			results.put(key, metrics);
		}
		return results;
	}
    //生成单次实验表
	private static void writeTables(Config config, String parameter, Path directory,
			Map<String, String[]> planned, Map<String, double[]> results) throws IOException
	{
		List<String> seedLines = new ArrayList<String>();
		seedLines.add(SEED_HEADER);
		for(Map.Entry<String, String[]> entry: planned.entrySet())
			if(results.containsKey(entry.getKey()))//只处理已经有结果的实验
				//写入实验结果
				seedLines.add(String.join(",", entry.getValue()) + metricCells(results.get(entry.getKey())));
		writeAtomic(directory.resolve("seed_results.csv"), seedLines);//保存到文件

		List<String> meanLines = new ArrayList<String>();//生成五个种子的均值表
		meanLines.add(MEAN_HEADER);
		for(String value: values(parameter))
		{
			Point point = new Point(parameter, value);
			for(int scale: config.scalesFor(parameter))
			{
				for(String method: config.methods)//固定在某个参数取值、规模下某算法的实验结果
				{
					double[] sum = new double[6];//6个累加器
					int count = 0;
					for(long seed: config.seeds)
					{
						double[] metrics = results.get(key(point.context(scale, seed, method)));
						if(metrics == null) continue;
						//把六个指标分别加到对应累加器
						for(int index = 0; index < sum.length; index++) sum[index] += metrics[index];
						count++;
					}
					// 只有这一组的所有 seed 都完成后才输出均值，避免把部分结果当作完整均值。
					if(count != config.seeds.length) continue;
					for(int index = 0; index < sum.length; index++) sum[index] /= count;
					meanLines.add(point.prefix(scale) + "," + method + "," + count + metricCells(sum));
				}
			}
		}
		writeAtomic(directory.resolve("mean_results.csv"), meanLines);
	}
	
     //如何保存文件
	private static void writeAtomic(Path target, List<String> lines) throws IOException
	{
		Path temporary = Files.createTempFile(target.getParent(), ".csv-", ".tmp");
		try
		{
			Files.write(temporary, lines, StandardCharsets.UTF_8);//先把完整内容写入临时文件
			try
			{
				//把临时文件移动到正式文件位置
				Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			}
			catch(AtomicMoveNotSupportedException ex)
			{
				Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
			}
		}
		finally { Files.deleteIfExists(temporary); }
	}

	//把条件数组用逗号连起来，形成实验身份
	private static String key(String[] context) { return String.join(",", context); }

	//把指标数组转换成 CSV 文字
	private static String metricCells(double[] metrics)
	{
		StringBuilder result = new StringBuilder();
		for(double metric: metrics) result.append(',').append(Double.toString(metric));
		return result.toString();
	}

	//定义指标检查方法
	private static void checkMetrics(double[] metrics) throws IOException
	{
		if(metrics.length != 6) throw new IOException("Expected six sensitivity metrics.");
		for(double metric: metrics)
			if(!Double.isFinite(metric)) throw new IOException("Non-finite sensitivity metric: " + metric);
	}

	//根据参数名称返回取值数组
	private static String[] values(String parameter)
	{
		if("alpha".equals(parameter)) return ALPHA_VALUES;
		if("beta".equals(parameter)) return BETA_VALUES;
		if("gamma".equals(parameter)) return GAMMA_VALUES;
		if("lambda".equals(parameter)) return LAMBDA_VALUES;
		throw new IllegalArgumentException("Unknown parameter: " + parameter);
	}
	
    //拆分设置并检查重复
	private static String[] splitUnique(String text)
	{
		String[] parts = text.split(",", -1);
		Set<String> unique = new LinkedHashSet<String>();
		for(int index = 0; index < parts.length; index++)
		{
			parts[index] = parts[index].trim();
			if(parts[index].isEmpty() || !unique.add(parts[index]))
				throw new IllegalArgumentException("Empty or duplicate item: " + text);
		}
		return parts;
	}

	//Config 保存整体设置
	private static final class Config
	{
		private String[] parameters = PARAMETERS.clone();//复制默认分析参数数组
		private int[] scales;
		private long[] seeds;
		private String[] methods;
		private Path output = Paths.get(OUTPUT_DIRECTORY);
		private Path xmlDirectory = Paths.get("data", "templates", "xml").toAbsolutePath().normalize();
		private String xmlList = "";
		private boolean dryRun;

		private Config(String[] args)
		{
			String scaleText = null, seedText = SEEDS, methodText = METHODS;
			for(String arg: args)
			{
				if(arg.startsWith("--parameter="))//判断使用哪个参数
				{
					String text = arg.substring("--parameter=".length());
					parameters = "all".equals(text) ? new String[] {"alpha", "beta", "gamma", "lambda"} : splitUnique(text);
				}
				else if(arg.startsWith("--scales=")) scaleText = arg.substring("--scales=".length());
				else if(arg.startsWith("--seeds=")) seedText = arg.substring("--seeds=".length());
				else if(arg.startsWith("--methods=")) methodText = arg.substring("--methods=".length());
				else if(arg.startsWith("--output-dir=")) output = Paths.get(arg.substring("--output-dir=".length()));
				else if(arg.startsWith("--xml-dir=")) xmlDirectory = Paths.get(arg.substring("--xml-dir=".length())).toAbsolutePath().normalize();
				else if(arg.startsWith("--xml-list=")) xmlList = String.join(",", splitUnique(arg.substring("--xml-list=".length())));
				else if("--dry-run".equals(arg)) dryRun = true;
				else throw new IllegalArgumentException("Unknown argument: " + arg);
			}
			scales = scaleText == null ? null : parseScales(scaleText);
			for(String parameter: parameters)
			{
				values(parameter);
				scalesFor(parameter);
			}
			String[] seedParts = splitUnique(seedText);
			seeds = new long[seedParts.length];
			Set<Long> seedSet = new LinkedHashSet<Long>();
			for(int i = 0; i < seeds.length; i++)
			{
				seeds[i] = Long.parseLong(seedParts[i]);
				if(!seedSet.add(seeds[i])) throw new IllegalArgumentException("Duplicate seed.");
			}
			methods = splitUnique(methodText);
			Set<String> methodSet = new LinkedHashSet<String>();
			for(int i = 0; i < methods.length; i++)
			{
				methods[i] = Algorithm44PaperScaleMixedMainRunner.canonicalMethod(methods[i]);
				if(!Arrays.asList("nosf", "rmws", "gpops", "smwdsa", "rmws-published").contains(methods[i])
						|| !methodSet.add(methods[i]))
					throw new IllegalArgumentException("Use distinct methods from nosf, rmws, gpops, smwdsa, rmws-published.");
			}
		}

		//选择规模
		private int[] scalesFor(String parameter)
		{
			// 显式 --scales 仍可统一覆盖；未指定时按敏感性参数选择规模。
			return scales != null ? scales : parseScales("lambda".equals(parameter)
					? SCALES_LAMBDA : SCALES_ALPHA_BETA_GAMMA);
		}

		//解析规模字符串
		private static int[] parseScales(String text)
		{
			String[] parts = splitUnique(text);
			int[] parsed = new int[parts.length];
			Set<Integer> unique = new LinkedHashSet<Integer>();
			for(int i = 0; i < parts.length; i++)
			{
				parsed[i] = Integer.parseInt(parts[i]);
				if(parsed[i] <= 0 || !unique.add(parsed[i])) throw new IllegalArgumentException("Invalid/duplicate scale.");
			}
			return parsed;
		}
	}

	//保证每次只改变一个参数
	private static final class Point  //定义参数取值点
	{
		private final String parameter, value, alpha, beta, gamma, lambda;
		private Point(String parameter, String value)
		{
			this.parameter = parameter;
			this.value = value;
			alpha = "alpha".equals(parameter) ? value : DEFAULT_ALPHA;
			beta = "beta".equals(parameter) ? value : DEFAULT_BETA;
			gamma = "gamma".equals(parameter) ? value : DEFAULT_GAMMA;
			lambda = "lambda".equals(parameter) ? value : DEFAULT_LAMBDA;
		}
		
		//生成实验条件文字和条件数组
		private String prefix(int scale)
		{
			return parameter + "," + value + "," + alpha + "," + beta + "," + gamma + "," + lambda + "," + scale;
		}
		
		//生成一次实验的完整九项条件
		private String[] context(int scale, long seed, String method)
		{
			return (prefix(scale) + "," + seed + "," + method).split(",");
		}
		
		//把设置交给原实验入口
		private String[] runnerArgs(Config config, int scale, long seed, List<String> methods)
		{
			List<String> args = new ArrayList<String>(Arrays.asList("--seed=" + seed, "--scales=" + scale,
					"--methods=" + String.join(",", methods), "--execution-variance=" + alpha,
					"--transfer-variance=" + beta, "--deadline-factor=" + gamma, "--arrival-lambda=" + lambda,
					"--xml-dir=" + config.xmlDirectory, "--template-filter=mixed"));
			if(!config.xmlList.isEmpty()) args.add("--xml-list=" + config.xmlList);
			return args.toArray(new String[args.size()]);
		}
	}
}
