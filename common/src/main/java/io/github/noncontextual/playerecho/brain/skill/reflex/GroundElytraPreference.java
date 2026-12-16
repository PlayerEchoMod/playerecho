package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.data.HabitView;

/** A ground clothing preference, never an air/combat equipment override. */
public final class GroundElytraPreference {
    private long safeSince=Long.MIN_VALUE;
    private boolean desired;

    public static boolean desired(Snapshot s,HabitView habit) {
        return habit!=null && habit.required("equipment.groundElytra")>0 && s.mace.elytraUsable
                && s.self.onGround && !s.self.gliding && !s.self.inWater && !s.self.climbing && !s.self.vehicle
                && s.self.hp>=s.self.maxHp && !s.hpLow && s.self.food>=18 && !s.self.activeConsumable
                && s.self.hurtTime==0 && !s.self.freshHit && !s.self.justPopped
                && s.target()==null && s.mace.others.isEmpty() && s.threats.isEmpty() && !s.idle.enemyNear
                && !s.compose.escape && !s.mace.airSkillActive && !s.descend.aheadBlocked
                // Classification precedes reflexes; command idle/marching flags are still reset at this point.
                && s.situation==Situation.IDLE && s.idle.spots!=null && s.idle.safe(s.self.pos);
    }
    public void update(Snapshot s,HabitView habit) {
        desired=desired(s,habit);
        if(!desired)safeSince=Long.MIN_VALUE;
        else if(safeSince==Long.MIN_VALUE||s.tick<safeSince)safeSince=s.tick;
    }
    public boolean keep() {return desired;}
    public boolean canStart(Snapshot s) {
        return desired && s.tick-safeSince>=20 && !s.self.usingItem && !s.descend.screenOpen
                && s.inv.cursorEmpty && !s.mace.inventoryBusy && s.inv.slotLock==0;
    }
}
