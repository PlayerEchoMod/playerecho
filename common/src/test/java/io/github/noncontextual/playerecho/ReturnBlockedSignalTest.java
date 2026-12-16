package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.SoldierNavHost;
import io.github.noncontextual.playerecho.move.Navigator;
import io.github.noncontextual.playerecho.move.PlanState;
import io.github.noncontextual.playerecho.move.QueueGate;
import io.github.noncontextual.playerecho.brain.control.nav.BlockGrid;
import io.github.noncontextual.playerecho.brain.control.nav.Cell;
import io.github.noncontextual.playerecho.brain.data.NavParams;
import io.github.noncontextual.playerecho.brain.control.nav.PathSearch;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReturnBlockedSignalTest {
    private static void set(Navigator nav,String name,Object value) throws Exception {
        // 规划字段在 PlanState（arch_split_0806 §2.4 第 3 步）、排队字段在 QueueGate（第 4 步），其余仍在 Navigator
        Object owner=nav;java.lang.reflect.Field field;
        try{field=Navigator.class.getDeclaredField(name);}catch(NoSuchFieldException moved){
            try{owner=nav.plan;field=PlanState.class.getDeclaredField(name);}
            catch(NoSuchFieldException queued){var q=Navigator.class.getDeclaredField("queue");q.setAccessible(true);owner=q.get(nav);field=QueueGate.class.getDeclaredField(name);}
        }
        field.setAccessible(true);field.set(owner,value);
    }
    private static Navigator exhausted() throws Exception {
        var nav=new Navigator(0, SoldierNavHost.NAVIGATION);set(nav,"stuckSince",0);set(nav,"waitPos",new Vec3(0,0,0));return nav;
    }
    @Test void exhaustedGroundWaitKeepsExisting240TickBoundaryAndFlightPolicy() throws Exception {
        var nav=exhausted();
        assertFalse(nav.returnBlocked(239));assertFalse(nav.flightFallback(239));
        assertTrue(nav.returnBlocked(240));assertTrue(nav.flightFallback(240));
        set(nav,"waitPos",null);assertFalse(nav.returnBlocked(300));
    }
    @Test void queueAndActiveClimbSuppressBothReturnAndFlightFallback() throws Exception {
        var nav=exhausted();
        set(nav,"queuedAt",300);assertFalse(nav.returnBlocked(300));assertFalse(nav.flightFallback(300));
        set(nav,"queuedAt",Integer.MIN_VALUE/2);set(nav,"climbingAt",300);
        assertFalse(nav.returnBlocked(300));assertFalse(nav.flightFallback(300));
        set(nav,"climbingAt",Integer.MIN_VALUE/2);assertTrue(nav.returnBlocked(300));
    }
    @Test void pendingSearchIsNotAnExhaustedGroundFailure() throws Exception {
        var nav=exhausted();
        BlockGrid grid=new BlockGrid() {
            public int cell(int x,int y,int z){return y<0?Cell.SOLID:Cell.OPEN;}
            public int breakTicks(int x,int y,int z){return NO_BREAK;}
            public boolean hasBlocks(){return false;}
        };
        var search=new PathSearch(grid,io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav,0,0,0,new PathSearch.Goal(8,0,0,0),false);
        set(nav,"search",search);assertFalse(nav.returnBlocked(300));
        assertEquals(PathSearch.Status.RUNNING,search.status());
    }
}
