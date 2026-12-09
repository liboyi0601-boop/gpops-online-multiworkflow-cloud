#!/usr/bin/env python3
"""Plan, freeze, execute and independently validate the complete NEW experiment grid."""
from __future__ import annotations
import argparse
from collections import Counter, defaultdict
from datetime import datetime, timezone
import hashlib
import importlib.util
import json
import math
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys
import time
import zipfile
import threading
from concurrent.futures import ThreadPoolExecutor, as_completed
from contextlib import contextmanager

ROOT=Path(__file__).resolve().parents[1]
HANDOFF=ROOT
PROTOCOL=HANDOFF/'EXPERIMENT_PROTOCOL.json'
METHODS=['nosf','rmws','gpops','smwdsa','rmws-published']
DEFAULT_OUTPUT=ROOT/'outputs/unified'
EXECUTION_CONFIG={'standardConcurrency':4,'profileConcurrency':1,'heap':'8g',
    'jvmFlags':['-XX:ActiveProcessorCount=2','-XX:ParallelGCThreads=2','-XX:ConcGCThreads=1'],
    'profileBarrier':'All standard jobs finish before serialized overhead and mechanism jobs.'}

def canonical(value):
    return json.dumps(value,sort_keys=True,separators=(',',':'),ensure_ascii=False,allow_nan=False)

def sha(path):
    h=hashlib.sha256()
    with Path(path).open('rb') as stream:
        for chunk in iter(lambda:stream.read(1024*1024),b''):h.update(chunk)
    return h.hexdigest()

def identity(value):return hashlib.sha256(canonical(value).encode()).hexdigest()

def write_json(path,value):
    path=Path(path);path.parent.mkdir(parents=True,exist_ok=True)
    temporary=path.with_name(path.name+'.tmp')
    temporary.write_text(json.dumps(value,ensure_ascii=False,indent=2,allow_nan=False)+'\n')
    temporary.replace(path)

def source_hash():
    h=hashlib.sha256()
    for path in sorted((ROOT/'src').rglob('*.java')):
        h.update(path.relative_to(ROOT).as_posix().encode());h.update(b'\0');h.update(path.read_bytes())
    return h.hexdigest()

def factor_key(key):
    return key.replace('-half','-x05').replace('-double','-x15')

def comparison_families():
    return [{'family':name,'count':count} for name,count in [
        ('main_overall',9),('main_by_scale',54),('environment_alpha',81),
        ('environment_beta',81),('environment_gamma',63),('environment_lambda',45),
        ('rmws_comparison',93),('components',15),('flows',9),('weights',81),('cost_gate',3)]]

def make_plan(protocol):
    observations=[];runs={};jobs={}
    default={k:float(protocol['defaults'][k]) for k in ['alpha','beta','gamma','lambda']}
    def add(group,scale,seed,method='gpops',variant='full',params=None,mode='standard',axis=None,value=None):
        if method!='gpops':variant='default'
        p=dict(default);p.update(params or {})
        run={'params':p,'scale':int(scale),'seed':int(seed),'method':method,'variant':variant,'mode':mode}
        rid=identity(run)[:24];run['runId']=rid
        jkey={'params':p,'scale':int(scale),'seed':int(seed),'variant':variant if method=='gpops' else 'full','mode':mode}
        # Non-GPOPS implementations share the same full-variant input case/job.
        jid=identity(jkey)[:24];run['jobId']=jid
        runs[rid]=run
        job=jobs.setdefault(jid,{**jkey,'jobId':jid,'runIds':[],'methods':[]})
        if rid not in job['runIds']:job['runIds'].append(rid);job['methods'].append(method)
        obs={'group':group,'scale':int(scale),'seed':int(seed),'method':method,'variant':variant,'runId':rid}
        if axis is not None:obs.update(axis=axis,value=float(value))
        observations.append(obs)
    for scale in protocol['main']['scales']:
        for seed in protocol['main']['seeds']:
            for method in METHODS:add('main',scale,seed,method)
    env=protocol['environment_sensitivity']
    for axis,grid in env['axes'].items():
        for value in grid['values']:
            for scale in grid['scales']:
                for seed in env['seeds']:
                    for method in METHODS:add('environment',scale,seed,method,params={axis:float(value)},axis=axis,value=value)
    internal=protocol['gpops_internal']
    weights=[factor_key(v.get('recommended_key',v.get('key',v.get('current_factory_key','')))) for v in internal['single_coefficient_variants']]
    weights += [factor_key(v) for v in internal['joint_variants']]
    for group,variants in [('components',internal['components']),('flows',internal['flows']),('weights',weights)]:
        for variant in ['full',*variants]:
            for scale in internal['scales']:
                for seed in internal['seeds']:add(group,scale,seed,variant=variant)
    cost=protocol['cost_gate_diagnostic']
    for variant in cost['variants']:
        for scale in cost['scales']:
            for rate in cost['arrival_rates']:
                for seed in cost['seeds']:add('cost_gate',scale,seed,variant=variant,params={'lambda':float(rate)},axis='lambda',value=rate)
    overhead=protocol['overhead_profile']
    for scale in overhead['scales']:
        for rate in overhead['arrival_rates']:
            for seed in overhead['seeds']:add('overhead',scale,seed,params={'lambda':float(rate)},mode='overhead',axis='lambda',value=rate)
    mechanism=protocol['opportunity_mechanism']
    for scale in mechanism['scales']:
        for seed in mechanism['seeds']:add('mechanism',scale,seed,mode='mechanism')
    return {'schema':'unified-experiment-plan-v1','status':'draft','defaults':default,
        'observations':observations,'runs':list(runs.values()),'jobs':list(jobs.values()),
        'comparisonFamilies':comparison_families(),'countsByGroup':dict(Counter(x['group'] for x in observations)),
        'reuseRule':'A shared runId is one NEW validated raw record, never an independent replicate.',
        'executionConfig':EXECUTION_CONFIG,'methodOrder':METHODS}

def plan_command(output):
    path=output/'plan.json'
    if path.exists() and json.loads(path.read_text()).get('status')=='frozen':
        raise ValueError('Cannot replace a frozen plan')
    if (output/'jobs').exists():raise ValueError('Cannot replace a plan with job outputs')
    protocol=json.loads(PROTOCOL.read_text())
    plan=make_plan(protocol);write_json(path,plan)
    print(canonical({'status':'draft','observations':len(plan['observations']),'uniqueRuns':len(plan['runs']),
        'jobs':len(plan['jobs']),'countsByGroup':plan['countsByGroup']}))
    return plan

def java_environment():
    candidates=[]
    if os.environ.get('JAVA_HOME'):candidates.append(Path(os.environ['JAVA_HOME'])/'bin')
    found=shutil.which('javac')
    if found:candidates.append(Path(found).parent)
    for candidate in candidates:
        java=candidate/'java';javac=candidate/'javac'
        if not java.exists() or not javac.exists():continue
        check=subprocess.run([str(java),'-version'],capture_output=True,text=True)
        if check.returncode==0:
            env=dict(os.environ,PATH=str(candidate)+os.pathsep+os.environ.get('PATH',''),PYTHONDONTWRITEBYTECODE='1')
            return str(java),str(javac),env,(check.stdout+check.stderr).strip()
    raise RuntimeError('No usable java + javac runtime; set JAVA_HOME to an existing JDK')

def immutable_files():
    files=[*sorted((ROOT/'src').rglob('*.java')),*sorted((ROOT/'lib').glob('*.jar')),
        *sorted((ROOT/'data/templates/xml').glob('*.xml')),ROOT/'scripts/run_unified.py',
        ROOT/'scripts/analyze_unified.py',ROOT/'plotting/make_gpops_paper_figures.py',*sorted(p for p in (ROOT/'tests').rglob('*')
            if p.is_file() and '__pycache__' not in p.parts and p.suffix not in ('.pyc','.pyo')),PROTOCOL]
    files += [path for path in [ROOT/'configs/python-runtime-20261025.txt',HANDOFF/'requirements.txt'] if path.exists()]
    return {str(p.relative_to(HANDOFF)):sha(p) for p in files}

def freeze_command(output):
    if (output/'freeze.json').exists():raise ValueError('Already frozen; validate or resume, never refreeze existing results')
    old_plan=output/'plan.json'
    if old_plan.exists() and json.loads(old_plan.read_text()).get('status')=='frozen':
        if (output/'jobs').exists():raise ValueError('Uncommitted freeze has job outputs; preserve and inspect before recovery')
        backup=output/'uncommitted_freezes'/str(time.time_ns());backup.mkdir(parents=True)
        for name in ['plan.json','frozen_protocol.json','comparison_definitions.json','source_snapshot.zip']:
            path=output/name
            if path.exists():path.rename(backup/name)
    plan=plan_command(output)
    before=immutable_files();java,javac,env,version=java_environment()
    listing=ROOT/'build/unified_sources.list';listing.parent.mkdir(exist_ok=True)
    listing.write_text('\n'.join(p.relative_to(ROOT).as_posix() for p in sorted((ROOT/'src').rglob('*.java')))+'\n')
    for old in (ROOT/'build/classes').rglob('*.class'):old.unlink()
    with (output/'freeze_build.log').open('w') as log:
        subprocess.run([javac,'-encoding','UTF-8','--release','8','-cp','lib/*','-d','build/classes','@build/unified_sources.list'],cwd=ROOT,env=env,stdout=log,stderr=subprocess.STDOUT,check=True)
    with (output/'freeze_tests.log').open('w') as log:
        subprocess.run([sys.executable,'-B','-m','unittest','discover','-s','tests','-v'],cwd=ROOT,env=env,stdout=log,stderr=subprocess.STDOUT,check=True)
    if before!=immutable_files():raise ValueError('Code changed during freeze validation; finish edits and freeze again')
    # Definitions are generated without consuming any results, then locked by hash.
    definition_tool=ROOT/'scripts/analyze_unified.py'
    if not definition_tool.exists():raise ValueError('Statistical comparison definitions are not ready')
    subprocess.run([sys.executable,str(definition_tool),'--write-definitions',str(output/'comparison_definitions.json')],cwd=ROOT,check=True)
    definitions=json.loads((output/'comparison_definitions.json').read_text())
    source=source_hash();protocol=json.loads(PROTOCOL.read_text())
    frozen_protocol={'protocol':protocol,'planDesignSha256':identity(plan),
        'comparisonDefinitionsSha256':sha(output/'comparison_definitions.json'),
        'sourceSha256':source,'immutableFiles':before,'executionConfig':EXECUTION_CONFIG,
        'informationContract':'Perturbed edge bytes are known workflow input shared by all methods; actual transfer timing is independent of policy forecasts.',
        'statisticalUnit':'Independent seed; scales averaged within seed for overall comparisons.'}
    protocol_hash=identity(frozen_protocol)
    write_json(output/'frozen_protocol.json',frozen_protocol)
    plan.update(status='frozen',sourceSha256=source,experimentProtocolSha256=protocol_hash,
        comparisonSpecs=definitions,comparisonDefinitionsSha256=sha(output/'comparison_definitions.json'))
    write_json(output/'plan.json',plan)
    import importlib.metadata
    packages={name:importlib.metadata.version(name) for name in ['numpy','scipy','matplotlib','pypdf','python-docx']}
    freeze={'status':'frozen','frozenAtUtc':datetime.now(timezone.utc).isoformat(),
        'sourceSha256':source,'experimentProtocolSha256':protocol_hash,'immutableFiles':before,
        'planSha256':sha(output/'plan.json'),'java':java,'javaVersion':version,
        'python':sys.version,'pythonExecutable':sys.executable,'pythonPackages':packages,'platform':platform.platform(),
        'processor':platform.processor(),'cpuCount':os.cpu_count(),'executionConfig':EXECUTION_CONFIG,
        'comparisonDefinitionsSha256':sha(output/'comparison_definitions.json'),
        'classFiles':{str(p.relative_to(ROOT)):sha(p) for p in sorted((ROOT/'build/classes').rglob('*.class'))}}
    archive_path=output/'source_snapshot.zip'
    if archive_path.exists():
        archive_path.rename(output/f'source_snapshot_uncommitted_{time.time_ns()}.zip')
    archive_temporary=output/f'source_snapshot_{time.time_ns()}.zip.tmp'
    with zipfile.ZipFile(archive_temporary,'w',compression=zipfile.ZIP_DEFLATED) as archive:
        for name in before:archive.write(HANDOFF/name,name)
        archive.write(output/'plan.json','plan.json');archive.write(output/'frozen_protocol.json','frozen_protocol.json')
        archive.write(output/'comparison_definitions.json','comparison_definitions.json')
    archive_temporary.replace(archive_path)
    freeze['sourceSnapshotSha256']=sha(archive_path)
    write_json(output/'freeze.json',freeze)  # Commit marker is last, after the snapshot is durable.
    print(canonical({'status':'frozen','sourceSha256':source,'experimentProtocolSha256':protocol_hash,'observations':len(plan['observations']),'runs':len(plan['runs'])}))

def read_frozen(output,check_classes=True):
    plan=json.loads((output/'plan.json').read_text())
    if plan.get('status')!='frozen':raise ValueError('Formal execution/validation requires a frozen plan')
    freeze=json.loads((output/'freeze.json').read_text())
    frozen_protocol=json.loads((output/'frozen_protocol.json').read_text())
    protocol_hash=identity(frozen_protocol)
    if protocol_hash!=plan.get('experimentProtocolSha256') or protocol_hash!=freeze.get('experimentProtocolSha256'):
        raise ValueError('Frozen protocol artifact no longer matches its content hash')
    if freeze['planSha256']!=sha(output/'plan.json'):raise ValueError('Frozen plan was modified')
    if freeze['immutableFiles']!=immutable_files():raise ValueError('Frozen source/templates/protocol/driver changed; results cannot be resumed under this freeze')
    if source_hash()!=plan['sourceSha256']:raise ValueError('Source hash differs from frozen plan')
    if sha(output/'comparison_definitions.json')!=freeze['comparisonDefinitionsSha256']:raise ValueError('Frozen comparison definitions changed')
    if not (output/'source_snapshot.zip').exists() or sha(output/'source_snapshot.zip')!=freeze['sourceSnapshotSha256']:
        raise ValueError('Frozen source snapshot is missing or changed')
    if check_classes:
        classes={str(p.relative_to(ROOT)):sha(p) for p in sorted((ROOT/'build/classes').rglob('*.class'))}
        if classes!=freeze['classFiles']:raise ValueError('Compiled classes differ from frozen source build')
    return plan,freeze

def validate_runtime_environment(runtime,config,mode):
    """Check unique requested settings and the JVM's independently observed values."""
    import re
    arguments=runtime.get('javaVmArguments')
    if not isinstance(arguments,list) or any(not isinstance(flag,str) for flag in arguments):
        raise ValueError('Missing raw JVM argument list')
    heap_flags=[flag for flag in arguments if flag.startswith('-Xmx') or flag.startswith('-XX:MaxHeapSize=')]
    if heap_flags!=['-Xmx'+config['heap']]:
        raise ValueError('Raw JVM heap flags are missing, duplicated or overridden')
    heap=re.fullmatch(r'([1-9][0-9]*)([kKmMgG]?)',config['heap'])
    if heap is None:raise ValueError('Unsupported frozen JVM heap size')
    heap_bytes=int(heap.group(1))*1024**{'':0,'k':1,'m':2,'g':3}[heap.group(2).lower()]
    expected={'MaxHeapSize':heap_bytes}
    for name in ['ActiveProcessorCount','ParallelGCThreads','ConcGCThreads']:
        prefix='-XX:'+name+'='
        frozen=[flag for flag in config['jvmFlags'] if flag.startswith(prefix)]
        actual=[flag for flag in arguments if flag.startswith(prefix)]
        if len(frozen)!=1 or actual!=frozen:
            raise ValueError('Raw JVM '+name+' flag is missing, duplicated or overridden')
        expected[name]=int(frozen[0][len(prefix):])
    effective=runtime.get('effectiveJvmOptions')
    if not isinstance(effective,dict) or any(type(effective.get(key)) is not int or effective[key]!=value
            for key,value in expected.items()):
        raise ValueError('Effective JVM heap/thread options differ from frozen contract')
    if type(runtime.get('maxHeapBytes')) is not int or runtime['maxHeapBytes']!=heap_bytes:
        raise ValueError('Actual JVM maximum heap differs from frozen contract')
    cap=config['standardConcurrency'] if mode=='standard' else config['profileConcurrency']
    if runtime.get('availableProcessors')!=expected['ActiveProcessorCount'] or runtime.get('executionConcurrencyCap')!=cap:
        raise ValueError('Raw JVM processor/concurrency settings differ from frozen contract')

def load_job(output,job,plan):
    directory=output/'jobs'/job['jobId']
    summary_path=directory/'algorithm44_summary.json'
    if not summary_path.exists():raise ValueError('Job has no completion summary: '+job['jobId'])
    summary=json.loads(summary_path.read_text())
    if summary.get('status')!='complete' or summary.get('methodRows')!=len(job['runIds']):raise ValueError('Incomplete job '+job['jobId'])
    if summary.get('sourceSha256')!=plan['sourceSha256'] or summary.get('experimentProtocolSha256')!=plan['experimentProtocolSha256']:raise ValueError('Job protocol/source mismatch')
    records=[];expected={x['runId']:x for x in plan['runs'] if x['runId'] in job['runIds']}
    import csv
    with (directory/'algorithm44_long.csv').open() as handle:rows=list(csv.DictReader(handle))
    if len(rows)!=len(expected):raise ValueError('Duplicate or missing CSV job rows')
    seen=set()
    for row in rows:
        rid=next((rid for rid,r in expected.items() if r['method']==row['methodKey']),None)
        if rid is None or rid in seen:raise ValueError('Unexpected or duplicate method')
        seen.add(rid);spec=expected[rid]
        record_path=directory/row['recordPath']
        if not record_path.resolve().is_relative_to(directory.resolve()):raise ValueError('Unsafe record reference')
        if sha(record_path)!=row['recordSha256']:raise ValueError('Raw record hash mismatch')
        record=json.loads(record_path.read_text());metrics=record['metrics'];diagnostics=record['diagnostics']
        if record['schema']!='unified-run-v3' or record['status']!='complete':raise ValueError('Unsealed raw record')
        for key,wanted in [('sourceSha256',plan['sourceSha256']),('experimentProtocolSha256',plan['experimentProtocolSha256']),
            ('methodKey',spec['method']),('variantKey',spec['variant']),('scale',spec['scale']),('seed',spec['seed']),
            ('runMode',spec['mode']),('jobId',job['jobId'])]:
            if record[key]!=wanted:raise ValueError('Run identity mismatch for '+key)
        enabled=bool((record.get('opportunityMechanism') or {}).get('enabled',False))
        traced=bool(record.get('profileDirectory'))
        if enabled!=(spec['mode']=='mechanism') or traced!=(spec['mode']!='standard'):
            raise ValueError('Run mode disagrees with actual mechanism or trace collection')
        config=plan.get('executionConfig')
        if config is not None:
            validate_runtime_environment(record['runtimeEnvironment'],config,spec['mode'])
        for key,value in spec['params'].items():
            if record['parameters'][key]!=value:raise ValueError('Environment parameter mismatch')
        for key,value in metrics.items():
            if not isinstance(value,(int,float)) or not math.isfinite(value):raise ValueError('Nonfinite metric '+key)
        if metrics['finishedTaskCount']!=metrics['totalTaskCount'] or metrics['workflowCount']!=spec['scale']:raise ValueError('Incomplete workload')
        if diagnostics['decisionCount']!=metrics['totalTaskCount'] or diagnostics['decisionNanos']<=0 or diagnostics['preprocessingNanos']<=0:raise ValueError('Missing real diagnostic observations')
        if not math.isclose(metrics['firstPeriodCost']+metrics['extensionCost'],metrics['totalRentalCost'],rel_tol=1e-10,abs_tol=1e-9):raise ValueError('Bill decomposition mismatch')
        if metrics['totalBusySeconds']>metrics['totalActiveSeconds']:raise ValueError('Impossible utilization')
        without_hash=dict(row);without_hash['recordSha256']=''
        if list(without_hash)!=record['csvColumns'] or list(without_hash.values())!=record['csvValues']:raise ValueError('CSV values do not match raw record')
        workload=Path(row['workloadPath'])
        if not workload.exists() or sha(workload)!=record['inputSha256']:raise ValueError('Missing/corrupted paired raw input')
        if spec['mode'] in ('overhead','mechanism'):
            import gzip
            trace=Path(record['profileDirectory'])/(record['decisionTraceIdentity']+'-decisions.csv.gz')
            with gzip.open(trace,'rt') as handle:
                reader=csv.DictReader(handle);count=0;total=0
                for decision in reader:count+=1;total+=int(decision['latencyNs'])
            if count!=diagnostics['decisionCount'] or total!=diagnostics['decisionNanos']:raise ValueError('Decision trace disagrees with raw summary')
        if spec['mode']=='mechanism' and not record['opportunityMechanism']['enabled']:raise ValueError('Mechanism observations not collected')
        record.update(runId=rid,jobId=job['jobId'],mode=spec['mode'],rawRecord=str(record_path.relative_to(output)),rawRecordSha256=sha(record_path))
        records.append(record)
    return records

def run_command(output,args):
    plan,freeze=read_frozen(output);java,_,env,version=java_environment()
    if version!=freeze['javaVersion']:raise ValueError('Java runtime changed since freeze')
    config=freeze['executionConfig']
    if args.workers!=config['standardConcurrency'] or args.heap!=config['heap']:
        raise ValueError('Worker count and heap must match the frozen execution configuration')
    groups=set(args.groups.split(',')) if args.groups else None
    selected={o['runId'] for o in plan['observations'] if groups is None or o['group'] in groups}
    total=len(plan['jobs']);completed=0;executed=0;active={};state_lock=threading.Lock();stop=threading.Event()
    pending=[]
    for number,job in enumerate(plan['jobs'],1):
        if not selected.intersection(job['runIds']):continue
        directory=output/'jobs'/job['jobId']
        summary=directory/'algorithm44_summary.json'
        if summary.exists() and json.loads(summary.read_text()).get('status')=='complete':
            load_job(output,job,plan);completed+=1;continue
        pending.append((number,job))
    if args.max_jobs is not None:pending=pending[:args.max_jobs]

    def run_one(number,job):
        nonlocal completed,executed
        if stop.is_set():return
        directory=output/'jobs'/job['jobId']
        # Check immutable files before every fresh JVM, not merely at launch.
        read_frozen(output)
        directory.mkdir(parents=True,exist_ok=True)
        profiles=directory/'profiles'
        params=job['params']
        command=[java,'-Xmx'+config['heap'],*config['jvmFlags'],'-Dgpops.sourceHash='+plan['sourceSha256'],
            '-Dgpops.experimentProtocolSha256='+plan['experimentProtocolSha256'],
            '-Dgpops.runMode='+job['mode'],'-Dgpops.jobId='+job['jobId'],
            '-Dgpops.concurrencyCap='+str(config['standardConcurrency'] if job['mode']=='standard' else config['profileConcurrency'])]
        if job['mode'] in ('overhead','mechanism'):command+=['-Dgpops.profileDir='+str(profiles.resolve())]
        if job['mode']=='mechanism':command+=['-Dgpops.mechanism=true']
        ordered=[method for method in METHODS if method in job['methods']]
        command+=['-cp',os.pathsep.join(['build/classes','lib/*']),'main.Algorithm44PaperScaleMixedMainRunner',
            '--scales='+str(job['scale']),'--seeds='+str(job['seed']),'--methods='+','.join(ordered),
            '--gpops-variant='+job['variant'],'--output-dir='+str(directory.resolve()),
            '--workload-dir='+str((output/'inputs').resolve()),'--execution-variance='+str(params['alpha']),
            '--transfer-variance='+str(params['beta']),'--deadline-factor='+str(params['gamma']),
            '--arrival-lambda='+str(params['lambda'])]
        if (directory/'protocol_lock.json').exists():command+=['--resume']
        attempt=1+sum(1 for _ in directory.glob('attempt-*.json'))
        start=time.time();record={'jobId':job['jobId'],'attempt':attempt,'command':command,'cwd':str(ROOT),
            'startUtc':datetime.now(timezone.utc).isoformat(),'executionConfig':config,'javaVersion':version,'status':'running'}
        write_json(directory/f'attempt-{attempt}.json',record)
        with state_lock:
            active[job['jobId']]=job
            write_json(output/'progress.json',{'status':'running','jobs':total,'completedJobsThisInvocation':completed,
                'activeJobs':list(active.values()),'executionConfig':config,'updatedAtUtc':datetime.now(timezone.utc).isoformat()})
        print(f'[{number}/{total}] scale={job["scale"]} seed={job["seed"]} {job["variant"]} {job["mode"]} {params}',flush=True)
        try:
            with (directory/f'attempt-{attempt}.log').open('w') as log:
                subprocess.run(command,cwd=ROOT,env=env,stdout=log,stderr=subprocess.STDOUT,timeout=args.timeout,check=True)
            load_job(output,job,plan)
            record.update(status='complete',elapsedSeconds=time.time()-start)
            with state_lock:completed+=1;executed+=1
        except Exception as error:
            stop.set()
            record.update(status='failed',elapsedSeconds=time.time()-start,error=str(error))
            write_json(directory/f'attempt-{attempt}.json',record)
            with state_lock:
                active.pop(job['jobId'],None)
                write_json(output/'progress.json',{'status':'failed','activeJobs':list(active.values()),'failedJob':job,'error':str(error)})
            raise
        write_json(directory/f'attempt-{attempt}.json',record)
        with state_lock:
            active.pop(job['jobId'],None)
            if not stop.is_set():write_json(output/'progress.json',{'status':'running','jobs':total,
                'completedJobsThisInvocation':completed,'activeJobs':list(active.values()),'executionConfig':config})

    standard=[item for item in pending if item[1]['mode']=='standard']
    with ThreadPoolExecutor(max_workers=config['standardConcurrency']) as pool:
        futures=[pool.submit(run_one,number,job) for number,job in standard]
        for future in as_completed(futures):
            try:future.result()
            except Exception:
                stop.set()
                for other in futures:other.cancel()
                raise
    # This barrier drains all standard workers before collecting any profile.
    for number,job in pending:
        if job['mode']!='standard':run_one(number,job)
    write_json(output/'progress.json',{'status':'invocation_finished','completedJobsThisInvocation':completed,'executedJobs':executed,
        'note':'Only full validate establishes complete coverage; group/max-job runs can be partial.'})
    if groups is None and args.max_jobs is None:validate_command(output)

@contextmanager
def exclusive_executor(output):
    output.mkdir(parents=True,exist_ok=True)
    with (output/'executor.lock').open('a+b') as handle:
        try:
            if os.name=='nt':
                import msvcrt
                handle.seek(0);handle.write(b'0');handle.flush();handle.seek(0)
                msvcrt.locking(handle.fileno(),msvcrt.LK_NBLCK,1)
            else:
                import fcntl
                fcntl.flock(handle.fileno(),fcntl.LOCK_EX|fcntl.LOCK_NB)
        except OSError as error:raise RuntimeError('Another executor owns this result directory') from error
        try:yield
        finally:
            if os.name=='nt':
                handle.seek(0);msvcrt.locking(handle.fileno(),msvcrt.LK_UNLCK,1)
            else:fcntl.flock(handle.fileno(),fcntl.LOCK_UN)

def validate_command(output):
    plan,freeze=read_frozen(output)
    records=[];failures=[]
    for job in plan['jobs']:
        try:records.extend(load_job(output,job,plan))
        except Exception as error:failures.append({'jobId':job['jobId'],'error':str(error)})
    ids=[r['runId'] for r in records]
    if len(set(ids))!=len(ids):raise ValueError('Duplicate raw run identity')
    paired=defaultdict(set)
    for record in records:
        params={key:record['parameters'][key] for key in ['alpha','beta','gamma','lambda']}
        paired[(canonical(params),record['scale'],record['seed'])].add(record['inputSha256'])
    mismatched=[key for key,hashes in paired.items() if len(hashes)!=1]
    validation={'status':'complete' if not failures and not mismatched and len(ids)==len(plan['runs']) else 'incomplete',
        'validatedRuns':len(ids),'expectedRuns':len(plan['runs']),'plannedObservations':len(plan['observations']),
        'missingOrFailedJobs':failures,'inputPairingMismatches':mismatched,'sourceSha256':plan['sourceSha256'],
        'experimentProtocolSha256':plan['experimentProtocolSha256'],'countsByGroup':plan['countsByGroup']}
    write_json(output/'validation.json',validation)
    if validation['status']!='complete':raise ValueError(f'Coverage incomplete: {len(ids)}/{len(plan["runs"])} runs; {len(failures)} missing/failed jobs')
    temporary=output/'validated_records.jsonl.tmp'
    with temporary.open('w') as handle:
        for record in records:handle.write(json.dumps(record,ensure_ascii=False,allow_nan=False)+'\n')
    temporary.replace(output/'validated_records.jsonl')
    print(canonical(validation))

def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('action',choices=['plan','freeze','run','validate'])
    parser.add_argument('--output',type=Path,default=DEFAULT_OUTPUT);parser.add_argument('--groups')
    parser.add_argument('--max-jobs',type=int);parser.add_argument('--workers',type=int,default=EXECUTION_CONFIG['standardConcurrency'])
    parser.add_argument('--heap',default=EXECUTION_CONFIG['heap']);parser.add_argument('--timeout',type=float,default=21600)
    args=parser.parse_args();output=args.output.resolve()
    if args.action=='plan':plan_command(output)
    elif args.action=='freeze':
        with exclusive_executor(output):freeze_command(output)
    elif args.action=='run':
        with exclusive_executor(output):run_command(output,args)
    else:validate_command(output)

if __name__=='__main__':
    try:main()
    except Exception as error:
        print(f'UNIFIED EXPERIMENT ERROR: {error}',file=sys.stderr);sys.exit(1)
