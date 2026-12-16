package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.GlideCall;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FlightEntryRescueGateTest {
    @Test void onlyAFreshAuthorizedPreflightLaunchCanDeferStartingANewRescue(){
        for(boolean active:new boolean[]{false,true})for(boolean authority:new boolean[]{false,true})
            for(boolean entry:new boolean[]{false,true})for(boolean launching:new boolean[]{false,true})
                for(boolean route:new boolean[]{false,true}){
                    boolean all=!active&&authority&&entry&&launching&&route;
                    assertEquals(all,ElytraNet.deferNewRescue(active,authority,entry,launching,route,0));
                    assertEquals(all,ElytraNet.deferNewRescue(active,authority,entry,launching,route,1));
                    assertFalse(ElytraNet.deferNewRescue(active,authority,entry,launching,route,-1));
                    assertFalse(ElytraNet.deferNewRescue(active,authority,entry,launching,route,2));
                }
    }
    @Test void pendingFirstHeadProofIsBoundToThisSavedCallLifeWorldAndActualPreparedRoute(){
        Object token=new Object();var opening=new GlideCall.Opening("call","life","world",100,token);
        assertTrue(opening.accepts("call","life","world",100,100,token,true),"first HEAD has authority before a fresh launching snapshot exists");
        assertTrue(opening.accepts("call","life","world",100,120,token,true));
        assertFalse(opening.accepts("new-call","life","world",100,100,token,true));
        assertFalse(opening.accepts("call","new-life","world",100,100,token,true));
        assertFalse(opening.accepts("call","life","other-world",100,100,token,true));
        assertFalse(opening.accepts("call","life","world",101,101,token,true));
        assertFalse(opening.accepts("call","life","world",100,100,new Object(),true));
        assertFalse(opening.accepts("call","life","world",100,100,null,true));
        assertFalse(opening.accepts("call","life","world",100,100,token,false));
        assertFalse(opening.accepts("call","life","world",100,121,token,true));
        assertFalse(opening.accepts("call","life","world",100,99,token,true));
        assertFalse(new GlideCall.Opening("call","life","world",100,null).accepts("call","life","world",100,100,null,true));
    }
    @Test void theRealPreflightWindowExpiresAfterTwentyTicksAndNeverAcceptsClockRollback(){
        assertFalse(GlideCall.entryWindow(-1));assertTrue(GlideCall.entryWindow(0));
        assertTrue(GlideCall.entryWindow(20));assertFalse(GlideCall.entryWindow(21));
        assertFalse(GlideCall.entryWindow(Long.MAX_VALUE));assertFalse(GlideCall.entryWindow(Long.MIN_VALUE));
        assertFalse(ElytraNet.deferNewRescue(false,true,GlideCall.entryWindow(21),true,true,0));
    }
}
