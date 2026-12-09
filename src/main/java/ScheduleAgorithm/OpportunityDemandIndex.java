package ScheduleAgorithm;

import java.util.Arrays;
import java.util.Comparator;

/** Exact inclusive residual-fit sum, without individual or aggregate empirical clipping. */
public final class OpportunityDemandIndex {
    private final double[] duration;
    private final double[] prefix;
    public OpportunityDemandIndex(double[] durations,double[] pressure) {
        if(durations.length!=pressure.length)throw new IllegalArgumentException("Demand array sizes differ");
        Integer[] order=new Integer[durations.length];
        for(int i=0;i<order.length;i++) {
            if(!Double.isFinite(durations[i]) || durations[i]<0 || !Double.isFinite(pressure[i]) || pressure[i]<0)
                throw new IllegalArgumentException("Invalid observable demand");
            order[i]=i;
        }
        Arrays.sort(order,new Comparator<Integer>(){public int compare(Integer a,Integer b){return Double.compare(durations[a],durations[b]);}});
        duration=new double[order.length];prefix=new double[order.length];double sum=0;
        for(int i=0;i<order.length;i++){duration[i]=durations[order[i]];sum+=pressure[order[i]];prefix[i]=sum;}
    }
    public double pressureAt(double paidResidual) {
        int low=0,high=duration.length;
        while(low<high){int mid=(low+high)>>>1;if(duration[mid]<=paidResidual)low=mid+1;else high=mid;}
        return low==0?0:prefix[low-1];
    }
}
