package io.github.noncontextual.playerecho.brain.core;

import java.util.ArrayList;
import java.util.List;

/** Conservative swept body bounds for a bounded set of constant-heading flight predictions. */
public final class FlightEnvelope {
    public enum Boost { NONE, ATTACHED, STARTING }
    public record Heading(double yaw,double pitch) {}
    public record Bounds(Vec3 min,Vec3 max) {
        public boolean contains(Vec3 point){return point.x()>=min.x()&&point.x()<=max.x()&&point.y()>=min.y()&&point.y()<=max.y()&&point.z()>=min.z()&&point.z()<=max.z();}
        public long cells(){return cells(0);}
        public long paddedCells(){return cells(2);}
        private long cells(int padding){
            if(!finite(min)||!finite(max)||min.x()>max.x()||min.y()>max.y()||min.z()>max.z())return Long.MAX_VALUE;
            if(Math.min(min.x(),Math.min(min.y(),min.z()))<Integer.MIN_VALUE+2d||Math.max(max.x(),Math.max(max.y(),max.z()))>Integer.MAX_VALUE-2d)return Long.MAX_VALUE;
            long x=(long)Math.floor(max.x())-(long)Math.floor(min.x())+1+2*padding;
            long y=(long)Math.floor(max.y())-(long)Math.floor(min.y())+1+2*padding;
            long z=(long)Math.floor(max.z())-(long)Math.floor(min.z())+1+2*padding;
            try{return Math.multiplyExact(Math.multiplyExact(x,y),z);}catch(ArithmeticException overflow){return Long.MAX_VALUE;}
        }
    }
    public record Prediction(List<Bounds> slices,int steps,boolean known) {
        public Prediction { slices=List.copyOf(slices); }
    }
    @FunctionalInterface public interface Clearance { boolean clear(Bounds body); }
    /** Shared by all body and optional rocket proofs in ONE decision, not renewed per heading. */
    public static final class Budget {
        public static final int MAX_QUERIES=NetFlightSafety.MAX_SAMPLES;
        // Old .5-spaced segment queries each visited two FlightRoutes bodies, at most 3^3 danger cells each.
        public static final int MAX_CELLS=MAX_QUERIES*2*27;
        // A separately reported conservative voxel-volume accounting proxy, including a two-cell margin.
        public static final int MAX_PADDED_CELLS=MAX_QUERIES*2*343;
        private int queries;private long cells,padded;
        public int queries(){return queries;}
        public long cells(){return cells;}
        public long paddedCells(){return padded;}
        public boolean clear(Prediction prediction,Clearance clearance){
            if(prediction==null||!prediction.known()||prediction.slices().size()!=NetFlightSafety.TICKS||clearance==null)return false;
            for(var bounds:prediction.slices()){
                if (!clear(bounds, clearance)) return false;
            }
            return true;
        }
        public boolean clear(Bounds bounds, Clearance clearance) {
            if(bounds==null||clearance==null)return false;
            long count=bounds.cells(), expanded=bounds.paddedCells();
            if(queries>=MAX_QUERIES||count>MAX_CELLS-cells||expanded>MAX_PADDED_CELLS-padded)return false;
            queries++;cells+=count;padded+=expanded;
            return clearance.clear(bounds);
        }
    }
    private record State(Vec3 position,Vec3 velocity,double distance,boolean powered,boolean started) {}
    private static final class Slice {
        double x0=Double.POSITIVE_INFINITY,y0=x0,z0=x0,x1=Double.NEGATIVE_INFINITY,y1=x1,z1=x1;
        void include(Vec3 p){x0=Math.min(x0,p.x());y0=Math.min(y0,p.y());z0=Math.min(z0,p.z());x1=Math.max(x1,p.x());y1=Math.max(y1,p.y());z1=Math.max(z1,p.z());}
        Bounds body(){return new Bounds(new Vec3(x0-.6,y0,z0-.6),new Vec3(x1+.6,y1+1.9,z1+.6));}
    }
    private FlightEnvelope() {}
    public static Prediction predict(Vec3 position,Vec3 velocity,Boost boost,Heading... headings){
        if(headings==null||headings.length<1||headings.length>2)return unknown(0);
        return integrate(position,velocity,boost,headings,null);
    }

    /** Integrate each observed or proposed sequence, including rocket ignition and premature expiry. */
    public static Prediction predictPaths(Vec3 position,Vec3 velocity,Boost boost,Heading[]... paths){
        if(paths==null||paths.length<1||paths.length>3)return unknown(0);
        return integrate(position,velocity,boost,null,paths);
    }

    private static Prediction integrate(Vec3 position,Vec3 velocity,Boost boost,Heading[] fixed,Heading[][] paths){
        if(!finite(position)||!finite(velocity)||boost==null)return unknown(0);
        var slices=new Slice[NetFlightSafety.TICKS];for(int i=0;i<slices.length;i++)slices[i]=new Slice();int steps=0;
        for(int h=0;h<(fixed==null ? paths.length : fixed.length);h++){
            var path=fixed==null ? paths[h] : null;
            if(fixed==null && (path==null||path.length!=NetFlightSafety.TICKS))return unknown(steps);
            if(h>0 && (fixed==null ? java.util.Arrays.equals(path,paths[0]) : java.util.Objects.equals(fixed[h],fixed[0])))continue;
            var states=new ArrayList<State>();states.add(new State(position,velocity,0,boost==Boost.ATTACHED,boost==Boost.ATTACHED));
            for(int tick=0;tick<NetFlightSafety.TICKS;tick++){
                var heading=fixed==null ? path[tick] : fixed[h];
                if(heading==null||!Double.isFinite(heading.yaw())||!Double.isFinite(heading.pitch())||Math.abs(heading.pitch())>90)return unknown(steps);
                var next=new ArrayList<State>();
                for(var state:states){
                    double[] v={state.velocity.x(),state.velocity.y(),state.velocity.z()};Ballistics.glideStep(v,heading.yaw(),heading.pitch());steps++;
                    var delta=new Vec3(v[0],v[1],v[2]);var at=state.position.add(delta);double distance=state.distance+delta.length();
                    if(!finite(at)||!finite(delta)||!Double.isFinite(distance)||distance>NetFlightSafety.DISTANCE||distance==NetFlightSafety.DISTANCE&&tick<NetFlightSafety.TICKS-1)return unknown(steps);
                    slices[tick].include(state.position);slices[tick].include(at);
                    if(tick==NetFlightSafety.TICKS-1)continue;
                    var moved=new State(at,delta,distance,state.powered,state.started);
                    if(boost==Boost.NONE){next.add(moved);continue;}
                    // Native attached rockets also raycast and may disappear after any impulse.
                    // STARTING covers WAITING -> POWERED -> FINISHED, with no second ignition.
                    // ATTACHED: 21 integrations/heading; STARTING: 1+2+4+7+11+16=41.
                    if(state.powered){
                        next.add(new State(at,delta,distance,false,true));next.add(powered(moved,heading));
                    }else if(boost==Boost.STARTING&&!state.started){
                        next.add(moved);next.add(powered(moved,heading));
                    }else next.add(moved);
                }
                states=next;
            }
        }
        var result=new ArrayList<Bounds>();for(var slice:slices)result.add(slice.body());
        return new Prediction(result,steps,true);
    }
    private static State powered(State state,Heading heading){
        double[] v={state.velocity.x(),state.velocity.y(),state.velocity.z()};Ballistics.fireworkStep(v,Ballistics.direction(heading.yaw(),heading.pitch()));
        return new State(state.position,new Vec3(v[0],v[1],v[2]),state.distance,true,true);
    }
    private static Prediction unknown(int steps){return new Prediction(List.of(),steps,false);}
    private static boolean finite(Vec3 p){return p!=null&&Double.isFinite(p.x())&&Double.isFinite(p.y())&&Double.isFinite(p.z());}
}
