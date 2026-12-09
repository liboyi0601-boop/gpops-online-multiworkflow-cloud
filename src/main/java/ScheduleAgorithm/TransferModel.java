package ScheduleAgorithm;

import share.StaticfinalTags;

/** Byte counts are wide integers; the simulator consistently uses integer seconds. */
public final class TransferModel {
    private TransferModel() {}
    public static int seconds(long bytes) {
        if(bytes<0 || StaticfinalTags.bandwidth<=0)throw new IllegalArgumentException("Invalid transfer bytes/bandwidth");
        return Math.toIntExact(bytes/StaticfinalTags.bandwidth);
    }
}
