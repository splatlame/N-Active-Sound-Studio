package com.grandeur5w.activesound;

/** PCM-server frame accounting, not a measurement of speaker or CAN latency. */
public final class SampleQueue {
    public static final int INITIAL_TARGET = 3072, MAX_TARGET = 6144;
    private long written, played, previousHead;
    private final int limit;private int target,periodFloor=INITIAL_TARGET;
    public SampleQueue(){this(MAX_TARGET);}
    public SampleQueue(int capacity){if(capacity<256)throw new IllegalArgumentException("queue capacity");int maxCap=SimBuild.ENABLED?Math.max(MAX_TARGET,capacity):MAX_TARGET;int initTarget=SimBuild.ENABLED?Math.min(maxCap,6144):INITIAL_TARGET;limit=Math.min(maxCap,capacity);target=Math.min(initTarget,limit);periodFloor=target;}
    public int periodFloor(){return Math.min(limit,periodFloor);}
    private boolean steady, empty = true;
    // Retain every recent positive head advance, including coalesced batches.
    // Only a full recent window plus measured render headroom permits recovery.
    private final int[] recentSteps=new int[64];private int recentCount,recentCursor;
    private long recoveryFrames,recoveryRenderNs;public long reserveReductions;
    private void resetRecovery(){recoveryFrames=recoveryRenderNs=0;}
    private void rememberStep(long delta){if(delta<=0||delta>limit)return;recentSteps[recentCursor]=(int)delta;recentCursor=(recentCursor+1)%recentSteps.length;if(recentCount<recentSteps.length)recentCount++;}
    public int recentHeadStep(){int max=0;for(int n=0;n<recentCount;n++)max=Math.max(max,recentSteps[n]);return max;}
    private int floorFor(long delta){return (int)Math.min(limit,Math.max(INITIAL_TARGET,((2*delta+511)/256)*256));}
    public long emptyEpisodes, maxSteadyQueued, maxHeadStep,minSteadyQueued=Long.MAX_VALUE;

    public void wrote(int count) {
        if (count <= 0 || written > Long.MAX_VALUE - count) throw new IllegalArgumentException("write count");
        written += count;
        empty = false;
        peak();
    }
    public long observe(int rawHead) {
        long current = rawHead & 0xffffffffL;
        long delta = (current - previousHead) & 0xffffffffL;
        if (delta > written - played) throw new IllegalStateException("Playback head reset or invalid advance");
        maxHeadStep = Math.max(maxHeadStep, delta);
        // The mixer may need its next whole input batch plus frames still held by
        // the resampler even while our pending counter is nonzero.
        if(steady){rememberStep(delta);if(delta>=256&&delta<=limit){periodFloor=Math.max(periodFloor,floorFor(delta));target=Math.max(target,periodFloor);}}
        previousHead = current;
        played += delta;
        long pending = pending();
        if (steady && pending == 0 && !empty) {
            emptyEpisodes++;resetRecovery();
            target = Math.min(limit, target + 1024);
        }
        empty = pending == 0;
        peak();
        return pending;
    }
    public void beginSteady() {
        if (steady) return;
        if (pending() > target) throw new IllegalStateException("Prime has not drained to live target");
        steady = true;
        empty = pending() == 0;
        maxSteadyQueued = pending();minSteadyQueued=pending();
    }
    public boolean canWrite(int frames) { return frames > 0 && frames <= target && pending() <= target - frames; }
    /** Keep a bounded reserve after a genuine scheduler/GC stall, including partial underruns. */
    public void noteRenderGap(long nanos) {
        if(!steady)return;
        if(nanos<0)throw new IllegalArgumentException("render duration");
        if(nanos>=20000000L){target=Math.min(limit,target+512);resetRecovery();return;}
        recoveryFrames+=256;recoveryRenderNs+=nanos;
        // Two seconds of rendered PCM with >=20% measured wall-time headroom.
        // A near-deadline producer must keep its reserve, even without full empties.
        if(recoveryFrames>=96000){
            if(recentCount==recentSteps.length&&recoveryRenderNs<=recoveryFrames*1000000000L/48000*4/5){
                periodFloor=floorFor(recentHeadStep());
                int reduced=Math.max(periodFloor,Math.min(limit,target)-512);
                if(reduced<target){target=reduced;reserveReductions++;}
            }
            resetRecovery();
        }
    }
    public long pending() { return written - played; }
    public long played() { return played; }
    public int target() { return target; }
    private void peak() { if (steady){maxSteadyQueued=Math.max(maxSteadyQueued,pending());minSteadyQueued=Math.min(minSteadyQueued,pending());} }
}
