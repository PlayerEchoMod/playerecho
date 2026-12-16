package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** 跟随视距圈（v3_contracts §7）：圈是唯一追击上限；只自卫承诺只由需要层开（ReturnCommitment.begin 出界），本类读它、按到位 / 换任务解除 */
class FollowCombatScopeTest {
    final ReturnCommitment ret = new ReturnCommitment();
    final FollowCombatScope scope = new FollowCombatScope(ret);
    final Object order = new Object();
    final UUID leader = new UUID(1,1), enemy = new UUID(2,2), other = new UUID(3,3);
    void update(Object task, Vec3 self, Vec3 centre, UUID attack) {
        scope.update(task,leader,"overworld",true,self,centre,FollowCombatScope.radius(2),attack,2.5);
    }
    /** 需要层：打 → 执行命令、原因出界 */
    void outOfScope() { ret.begin(0, ReturnCommitment.Reason.OUT_OF_SCOPE); }
    @Test void renderLimitIsHorizontalAndNotPerceptionFogOr128Cap() {
        assertEquals(128,FollowCombatScope.radius(10));
        assertEquals(409.6,FollowCombatScope.radius(32),1e-9);
        update(order,Vec3.ZERO,Vec3.ZERO,null);
        assertTrue(scope.allowed(enemy,new Vec3(25.6,200,0),false));
        assertFalse(scope.allowed(enemy,new Vec3(25.61,0,0),false));
    }
    @Test void enemyBeyondTheLimitIsFilteredButOnlyTheNeedLayerCommitsReturn() {
        update(order,new Vec3(24,0,0),Vec3.ZERO,null);
        assertTrue(scope.allowed(enemy,new Vec3(25,0,0),false));
        assertFalse(scope.allowed(enemy,new Vec3(26,0,0),false));
        assertFalse(scope.returning(),"the scope filters; it no longer commits return by itself");
        assertFalse(scope.beyond());
        outOfScope();
        assertTrue(scope.returning());
        for(int i=0;i<10;i++) {
            update(order,new Vec3(24-i,0,0),Vec3.ZERO,null);
            assertFalse(scope.allowed(other,new Vec3(23-i,0,0),false));
            assertTrue(scope.allowed(other,new Vec3(24-i,0,0),true));
            assertTrue(scope.returning(),"nearby defence must not end return commitment");
        }
        ret.end();
        assertTrue(scope.returning(),"the regroup leg ending does not release the commitment; arrival does");
    }
    /** 11-07 B2：回到圈内一段余量（圈 25.6、余量 max(2.5, 2.56) → 23.04）即解除，不看在不在地上、高差；或到了站位（在地上、高差 ≤ VERTICAL），不看命令层站定 / 走不回来 */
    @Test void releasedBackInsideTheCircleByAMarginOrAtTheStation() {
        update(order,new Vec3(26,0,0),Vec3.ZERO,null);
        outOfScope();
        assertEquals(23.04,scope.backInside(),1e-9);
        scope.arrived(new Vec3(25,0,0),new Vec3(10,0,0),true); assertTrue(scope.returning(),"just back over the edge: not yet");
        scope.arrived(new Vec3(23.5,0,0),new Vec3(10,0,0),true); assertTrue(scope.returning(),"inside, but not by the margin");
        scope.arrived(new Vec3(23,30,0),new Vec3(10,0,0),false); assertFalse(scope.returning(),"back inside by the margin: airborne and any height");
        assertFalse(ret.defending(),"one source: the commitment itself is released");
        outOfScope();
        scope.arrived(new Vec3(24.5,0,0),new Vec3(24,0,0),false); assertTrue(scope.returning(),"at the edge station but airborne");
        scope.arrived(new Vec3(24.5,5,0),new Vec3(24,0,0),true); assertTrue(scope.returning(),"5 above the station is not at it");
        scope.arrived(new Vec3(24.5,3,0),new Vec3(24,0,0),true); assertFalse(scope.returning(),"at the station within VERTICAL: released (no settled / cantReturn gate)");
        outOfScope();
        scope.arrived(new Vec3(40,0,0),null,true); assertTrue(scope.returning(),"still beyond, no station: keeps defending");
    }
    /** 11-07 B2 作者裁定：跟随时情境 outOfScope 只认兵自己在圈外；圈内挡掉过一个圈外的敌人不算（牵引区照旧，LeashZoneBandTest） */
    @Test void followingIsOutOfScopeOnlyWhenTheSoldierItselfIsBeyondTheCircle() {
        LeashZoneBand leash=new LeashZoneBand(ret);
        ConstraintChain.FollowScope rule=new ConstraintChain.FollowScope(scope);
        update(order,new Vec3(10,0,0),Vec3.ZERO,null);
        rule.fresh();
        assertFalse(rule.allows(new ConstraintChain.Fact(1,enemy,new Vec3(40,0,0),false,false),false),"a far enemy is filtered");
        assertTrue(rule.rejected(),"and noted (diagnostics)");
        assertFalse(ConstraintChain.outOfScope(scope,leash),"deep inside: filtering a far enemy is not out of scope");
        assertTrue(rule.allows(new ConstraintChain.Fact(2,other,new Vec3(14,0,0),false,false),false),"enemies inside are fought as usual");
        update(order,new Vec3(26,0,0),Vec3.ZERO,null);
        assertTrue(ConstraintChain.outOfScope(scope,leash),"the soldier itself beyond the circle");
        update(order,new Vec3(26,0,0),Vec3.ZERO,enemy);
        assertFalse(ConstraintChain.outOfScope(scope,leash),"chasing a named target is not out of scope");
        assertFalse(ConstraintChain.outOfScope(scope,null),"no leash zone");
    }
    @Test void explicitAttackExemptsOnlyNamedUuidAndRestoresExistingCommitment() {
        update(order,new Vec3(26,0,0),Vec3.ZERO,null);
        outOfScope();
        update(order,new Vec3(26,0,0),Vec3.ZERO,enemy);
        assertTrue(scope.allowed(enemy,new Vec3(300,0,0),false));
        assertFalse(scope.allowed(other,new Vec3(300,0,0),false));
        assertFalse(scope.defendOnly(enemy)); assertTrue(scope.defendOnly(other));
        assertFalse(scope.beyond(),"chasing a named target beyond the circle is not out of scope");
        scope.arrived(Vec3.ZERO,Vec3.ZERO,true); assertTrue(scope.returning(),"a named attack does not release by position");
        update(order,new Vec3(24,0,0),Vec3.ZERO,null); assertTrue(scope.defendOnly(enemy));
    }
    @Test void outsideTheCircleIsDefendOnlyAndOutOfScopeWithoutACommitment() {
        update(order,new Vec3(26,0,0),Vec3.ZERO,null);
        assertTrue(scope.beyond());
        assertTrue(scope.defendOnly(enemy));
        assertFalse(scope.returning());
        update(order,new Vec3(24,0,0),Vec3.ZERO,null);
        assertFalse(scope.beyond());
        assertFalse(scope.defendOnly(enemy),"back inside without a commitment: normal pursuit inside the circle");
        update(order,new Vec3(26,0,0),null,null);
        assertFalse(scope.beyond(),"leader absent is not out of scope (leaderLeftWorld is its own reason)");
    }
    @Test void stanceWrapperDoesNotChangeTaskIdentityButNewTaskDoes() {
        update(order,new Vec3(26,0,0),Vec3.ZERO,null);
        outOfScope();
        update(order,Vec3.ZERO,Vec3.ZERO,null); assertTrue(scope.returning());
        update(new Object(),Vec3.ZERO,Vec3.ZERO,null); assertFalse(scope.returning());
        assertFalse(ret.defending());
    }
    @Test void leavingFollowReleasesTheCommitment() {
        update(order,new Vec3(26,0,0),Vec3.ZERO,null);
        outOfScope();
        scope.update(order,leader,"overworld",false,Vec3.ZERO,Vec3.ZERO,25.6,null,2.5);
        assertFalse(ret.defending());
    }
    /** 牵引区（驻扎 / 巡逻 / 自由活动）的只自卫承诺与跟随同一份 ReturnCommitment：不跟随的每 tick 不再解除它，只在不再跟随的那一 tick 解除 */
    @Test void notFollowingLeavesTheLeashCommitmentAlone() {
        for(int i=0;i<3;i++)scope.update(order,leader,"overworld",false,Vec3.ZERO,Vec3.ZERO,25.6,null,2.5);
        outOfScope();
        for(int i=0;i<5;i++){
            scope.update(order,leader,"overworld",false,new Vec3(i,0,0),Vec3.ZERO,25.6,null,2.5);
            assertTrue(ret.defending(),"hold / patrol / free commitment is the leash zone's to release");
            assertFalse(scope.returning()); assertFalse(scope.defendOnly(enemy));
        }
        scope.arrived(new Vec3(1,0,0),new Vec3(1,0,0),true);
        assertTrue(ret.defending(),"deep inside the leader's circle while not following: arrived() is not the release");
        scope.update(new Object(),leader,"overworld",false,Vec3.ZERO,Vec3.ZERO,25.6,null,2.5);
        assertFalse(ret.defending(),"a new order still releases it");
    }
    @Test void absentLeaderUsesOnlySameWorldMemoryAndDoesNotPermitRemotePursuit() {
        update(order,Vec3.ZERO,Vec3.ZERO,null);
        update(order,new Vec3(4,0,0),null,null);
        assertEquals(Vec3.ZERO,scope.centre()); assertTrue(scope.defendOnly(enemy));
        assertFalse(scope.allowed(enemy,new Vec3(10,0,0),false));
        scope.update(order,leader,"nether",true,Vec3.ZERO,null,0,null,2.5);
        assertNull(scope.centre()); assertTrue(scope.defendOnly(enemy));
        scope.update(order,new UUID(4,4),"overworld",true,Vec3.ZERO,null,0,null,2.5);
        assertNull(scope.centre(),"a different leader cannot inherit the previous leader's coordinates");
    }
    @Test void holdFreeAndPatrolHaveNoPlayerRenderLeash() {
        for(String kind:new String[]{"hold","free","patrol"}) {
            scope.update(kind,leader,"overworld",false,new Vec3(500,0,0),Vec3.ZERO,25.6,null,2.5);
            assertTrue(scope.allowed(enemy,new Vec3(900,0,0),false));
            assertFalse(scope.defendOnly(enemy)); assertFalse(scope.returning()); assertFalse(scope.beyond());
        }
    }
    @Test void merelySeeingFarEnemyDoesNotStartReturnWhileAtHomeAndNoKnowledgeCannotAcquire() {
        update(order,Vec3.ZERO,Vec3.ZERO,null);
        assertFalse(scope.allowed(enemy,new Vec3(100,0,0),false)); assertFalse(scope.returning());
        assertFalse(scope.allowed(enemy,null,false));
    }

    /** BF1128 #3（作者 11-28「超时后自由活动」）：首领不在先只自卫；连续不在满 absentFree 后圈与只自卫都放开、承诺解除；首领回来恢复 */
    @Test void leaderAbsentPastTheDrawnTimeoutFreesTheSoldierUntilTheLeaderReturns() {
        long limit = 300;
        scope.update(order,leader,"overworld",true,new Vec3(5,0,0),Vec3.ZERO,FollowCombatScope.radius(2),null,2.5,0,limit);
        outOfScope();
        for (long t = 1; t < 1 + limit; t += 50) {
            scope.update(order,leader,"overworld",true,new Vec3(5,0,0),null,0,null,2.5,t,limit);
            assertTrue(scope.defendOnly(enemy),"leader away, before the timeout: defend only (t=" + t + ")");
            assertFalse(scope.released());
        }
        scope.update(order,leader,"overworld",true,new Vec3(5,0,0),null,0,null,2.5,1 + limit,limit);
        assertTrue(scope.released(),"absent for the whole drawn time");
        assertFalse(scope.defendOnly(enemy),"free activity: not defend-only");
        assertTrue(scope.allowed(enemy,new Vec3(200,0,0),false),"no follow circle while free");
        assertFalse(scope.returning());
        assertFalse(ret.defending(),"the return commitment is released at the switch");
        scope.update(order,leader,"overworld",true,new Vec3(5,0,0),Vec3.ZERO,FollowCombatScope.radius(2),null,2.5,2 + limit,limit);
        assertFalse(scope.released(),"leader back in this world: follow again");
        assertFalse(scope.allowed(enemy,new Vec3(200,0,0),false),"the circle is back");
        scope.update(order,leader,"overworld",true,new Vec3(5,0,0),null,0,null,2.5,3 + limit,limit);
        assertFalse(scope.released(),"a new absence starts a new count");
    }

    /** leaderless_roam_1210：首领不在（死亡 / 信物离身 / 下线）时按维度保住最后在线位置；同一人不清、换了人才清；没见过的维度为 null */
    @Test void lastSeenSurvivesAbsenceAndClearsOnlyOnANewLeader() {
        Vec3 died = new Vec3(10,64,-3), nether = new Vec3(1,70,1);
        scope.update(order,leader,"overworld",true,Vec3.ZERO,new Vec3(5,64,0),FollowCombatScope.radius(2),null,2.5);
        scope.update(order,leader,"overworld",true,Vec3.ZERO,died,FollowCombatScope.radius(2),null,2.5);
        assertEquals(died,scope.lastSeen("overworld"));
        assertNull(scope.lastSeen("the_nether"),"never saw the leader in this dimension");
        for (int i=0;i<50;i++) scope.update(order,leader,"overworld",true,new Vec3(i,64,0),null,0,null,2.5,i,400);
        assertEquals(died,scope.lastSeen("overworld"),"absent leader (same holder) keeps the last position");
        scope.update(new Object(),leader,"overworld",false,Vec3.ZERO,null,0,null,2.5);
        assertEquals(died,scope.lastSeen("overworld"),"a fixed-anchor order in between does not clear it");
        scope.update(order,leader,"the_nether",true,Vec3.ZERO,nether,FollowCombatScope.radius(2),null,2.5);
        assertEquals(died,scope.lastSeen("overworld"));
        assertEquals(nether,scope.lastSeen("the_nether"));
        scope.update(order,other,"overworld",true,Vec3.ZERO,null,0,null,2.5);
        assertNull(scope.lastSeen("overworld"),"a different leader clears every dimension");
        assertNull(scope.lastSeen("the_nether"));
    }

    /** gate_network_1210 §3.1：首领穿门跳出圈后旧圈心再认 jumpGrace tick；兵进了新圈或到期作废 */
    @Test void leaderJumpKeepsTheRearCircleForTheGrace() {
        double r = FollowCombatScope.radius(2);
        Vec3 far = new Vec3(500, 0, 0);
        scope.update(order, leader, "overworld", true, new Vec3(10, 0, 0), Vec3.ZERO, r, null, 2.5, 0, 400, 100);
        assertFalse(scope.rearGrace());
        scope.update(order, leader, "overworld", true, new Vec3(10, 0, 0), far, r, null, 2.5, 1, 400, 100);
        assertTrue(scope.rearGrace(), "a jump of more than half the circle leaves a rear circle");
        assertFalse(scope.beyond(), "still inside the rear circle: not out of bounds");
        assertTrue(scope.allowed(enemy, new Vec3(12, 0, 0), false), "keeps fighting the enemy next to it");
        assertTrue(scope.allowed(enemy, new Vec3(495, 0, 0), false), "the new circle counts too");
        scope.update(order, leader, "overworld", true, new Vec3(10, 0, 0), far, r, null, 2.5, 101, 400, 100);
        assertFalse(scope.rearGrace(), "expired");
        assertTrue(scope.beyond());
        assertFalse(scope.allowed(enemy, new Vec3(12, 0, 0), false));
    }

    @Test void rearCircleEndsOnceInsideTheNewOneAndWithoutGraceNothingChanges() {
        double r = FollowCombatScope.radius(2);
        scope.update(order, leader, "overworld", true, Vec3.ZERO, Vec3.ZERO, r, null, 2.5, 0, 400, 100);
        scope.update(order, leader, "overworld", true, Vec3.ZERO, new Vec3(200, 0, 0), r, null, 2.5, 1, 400, 100);
        assertTrue(scope.rearGrace());
        scope.update(order, leader, "overworld", true, new Vec3(195, 0, 0), new Vec3(200, 0, 0), r, null, 2.5, 2, 400, 100);
        assertFalse(scope.rearGrace(), "back inside the new circle");
        FollowCombatScope plain = new FollowCombatScope(new ReturnCommitment());
        plain.update(order, leader, "overworld", true, Vec3.ZERO, Vec3.ZERO, r, null, 2.5, 0, 400);
        plain.update(order, leader, "overworld", true, Vec3.ZERO, new Vec3(200, 0, 0), r, null, 2.5, 1, 400);
        assertFalse(plain.rearGrace());
        assertTrue(plain.beyond(), "jumpGrace 0 = old behaviour");
        scope.update(order, leader, "overworld", true, Vec3.ZERO, new Vec3(201, 0, 0), r, null, 2.5, 3, 400, 100);
        assertFalse(scope.rearGrace(), "a small step is not a jump");
    }
}
