package ScheduleAgorithm;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** One process runs one algorithm at a time. Diagnostics never feed a scheduling decision. */
public final class RunDiagnostics {
    private static long[] latency=new long[1024];
    private static int count,maxReady,maxVmOptions,maxFiltered;
    private static long decisionNanos,preprocessingNanos;
    private static BufferedWriter trace;
    private RunDiagnostics(){}
    public static void reset(){reset(null);}
    public static void reset(String identity) {
        close();count=0;maxReady=0;maxVmOptions=0;maxFiltered=0;decisionNanos=0;preprocessingNanos=0;
        String directory=System.getProperty("gpops.profileDir","");
        if(identity!=null && !directory.isEmpty())try {
            Path dir=Paths.get(directory);Files.createDirectories(dir);
            trace=new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(dir.resolve(identity+"-decisions.csv.gz"),StandardOpenOption.CREATE_NEW)),StandardCharsets.UTF_8));
            trace.write("latencyNs,readyCount,vmOptions,filteredOptions\n");
        } catch(IOException e){throw new UncheckedIOException(e);}
    }
    public static void addPreprocessing(long elapsed) {
        if(elapsed<0)throw new IllegalArgumentException("Negative elapsed time");
        preprocessingNanos+=elapsed;
    }
    public static void recordDecision(long elapsed,int ready,int vmOptions,int filteredOptions) {
        if(elapsed<0 || ready<1 || vmOptions<7 || filteredOptions<0 || filteredOptions>vmOptions)
            throw new IllegalArgumentException("Invalid decision profile");
        if(count==latency.length)latency=Arrays.copyOf(latency,latency.length*2);
        latency[count++]=elapsed;decisionNanos+=elapsed;
        maxReady=Math.max(maxReady,ready);maxVmOptions=Math.max(maxVmOptions,vmOptions);maxFiltered=Math.max(maxFiltered,filteredOptions);
        if(trace!=null)try{trace.write(elapsed+","+ready+","+vmOptions+","+filteredOptions+"\n");}
        catch(IOException e){throw new UncheckedIOException(e);}
    }
    public static long scheduleNanos(){return preprocessingNanos+decisionNanos;}
    public static int decisionCount(){return count;}
    public static Map<String,Object> summary() {
        long[] sorted=Arrays.copyOf(latency,count);Arrays.sort(sorted);
        Map<String,Object> out=new LinkedHashMap<String,Object>();
        out.put("decisionCount",count);out.put("meanMs",count==0?0:decisionNanos/1e6/count);
        out.put("p95Ms",quantile(sorted,.95)/1e6);out.put("p99Ms",quantile(sorted,.99)/1e6);
        out.put("maxMs",count==0?0:sorted[count-1]/1e6);
        out.put("decisionNanos",decisionNanos);out.put("preprocessingNanos",preprocessingNanos);out.put("scheduleNanos",scheduleNanos());
        out.put("maxReadyCount",maxReady);out.put("maxVmOptions",maxVmOptions);out.put("maxFilteredOptions",maxFiltered);
        out.put("quantiles","linear interpolation over this run's per-decision observations");
        out.put("scope","decision: ready ordering/selection, VM candidate construction, ranking and dispatch; cumulative adds initial estimation and arrival/completion preprocessing; event advancement and output excluded");
        return out;
    }
    private static double quantile(long[] x,double p) {
        if(x.length==0)return 0;
        double pos=(x.length-1)*p;int lo=(int)pos,hi=(int)Math.ceil(pos);
        return x[lo]+(pos-lo)*(x[hi]-x[lo]);
    }
    public static void close() {
        if(trace!=null)try{trace.close();}catch(IOException e){throw new UncheckedIOException(e);}finally{trace=null;}
    }
}
