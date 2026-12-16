package io.github.noncontextual.playerecho.brain.core;

/** A timed burst may rearm only after actual clearance, never merely because its timestamp is negative. */
public final class NetEvadeGate {
    private NetEvadeGate() {}
    public static long next(long since,long now,double distance,double near,double clear,int maxTicks) {
        if(distance>clear)return -1;
        if(since==-1&&distance<near)since=now;
        if(since>=0&&(now<since||now-since>maxTicks))return -2;
        return since;
    }
    /** Last legal positions may finish a burst, but only a fresh observation can arm one. */
    public static long observed(long since,long now,double knownDistance,double near,double clear,int maxTicks,boolean fresh) {
        if(!Double.isFinite(knownDistance))return since>=0?-2:since;
        if(fresh)return next(since,now,knownDistance,near,clear,maxTicks);
        if(knownDistance>clear)return -1;
        if(since>=0&&(now<since||now-since>maxTicks))return -2;
        return since;
    }
}
