package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.data.NavParams;

/** Revalidates each saved edge against the borrower's current grid and movement limits. */
public final class SharedRouteValidation {
    public record Result(boolean valid,int expanded) {}
    private SharedRouteValidation() {}
    private static final class Match implements Moves.Sink {
        Path.Step to;
        boolean found;
        public void edge(int x,int y,int z,double cost,Moves.Kind kind,long[] edits) {
            if(x==to.x()&&y==to.y()&&z==to.z()&&kind==to.kind()&&(edits==null||edits.length==0))found=true;
        }
    }

    static boolean shareable(Path path) {
        return path!=null&&path.complete()&&segmentShape(path);
    }
    static boolean segmentShape(Path path) {
        if(path==null||path.steps()==null||path.size()<2||path.size()>64)return false;
        for(int i=0;i<path.size();i++){
            var s=path.get(i);if(s==null||s.kind()==null||s.edits()!=null&&s.edits().length!=0)return false;
            if(i==0){if(s.kind()!=Moves.Kind.START)return false;}
            else if(s.kind()!=Moves.Kind.WALK&&s.kind()!=Moves.Kind.ASCEND&&s.kind()!=Moves.Kind.DESCEND&&s.kind()!=Moves.Kind.CLIMB)return false;
        }
        return true;
    }
    public static Result validate(BlockGrid grid,NavParams params,Moves.Style style,Path path) {
        return validate(grid,params,style,path,false);
    }
    /** Geometry only: a validated partial segment still does not reach its final task goal. */
    public static Result validateSegment(BlockGrid grid,NavParams params,Moves.Style style,Path path) {
        return validate(grid,params,style,path,true);
    }
    private static Result validate(BlockGrid grid,NavParams params,Moves.Style style,Path path,boolean partial) {
        if(grid==null||params==null||style==null||!(partial?segmentShape(path):shareable(path)))return new Result(false,0);
        var start=path.get(0);
        if(!Moves.standable(grid,start.x(),start.y(),start.z())||grid.terminal(start.x(),start.y(),start.z()))return new Result(false,0);
        int expanded=0;var match=new Match();
        for(int i=1;i<path.size();i++){
            var from=path.get(i-1);var to=path.get(i);
            if(grid.terminal(from.x(),from.y(),from.z())||grid.terminal(to.x(),to.y(),to.z())||grid.reserved(to.x(),to.z()))return new Result(false,expanded);
            match.to=to;match.found=false;expanded++;
            Moves.expand(grid,params,from.x(),from.y(),from.z(),false,false,style,match);
            if(!match.found)return new Result(false,expanded);
        }
        return new Result(true,expanded);
    }
}
