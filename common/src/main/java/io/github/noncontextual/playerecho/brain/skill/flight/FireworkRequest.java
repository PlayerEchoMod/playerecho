package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.core.*;

/** A submitted click is not an execution. Observe complete native input/report frames before another attempt. */
public final class FireworkRequest {
    static final int REPORT_WINDOW=4,OBSERVATIONS=2;
    private long sent=Long.MIN_VALUE,lastFrame,consumedAt=Long.MIN_VALUE,confirmedAt=Long.MIN_VALUE,submissions;
    private int stock,frames,maxLife;
    private boolean initialBoost,sawNoBoost,reported;
    private Intent input;

    public boolean ready(Snapshot s, int slot, boolean stack) {
        return !pending() && FlightActions.boostReady(s, slot, stack);
    }

    public boolean canUse(Snapshot s, int slot, boolean stack) {
        return !s.self.usingItem && ready(s, slot, stack);
    }

    public Intent use(IntentOwner owner, Snapshot s, int slot, int flight, boolean stack) {
        if (!canUse(s, slot, stack)) return null;
        submit(s.tick, s.mace.rocketStock, flight, s.self.fireworkBoostLeft > 0);
        input = UseAtom.click(owner).select(slot);
        return input;
    }

    public boolean observe(Snapshot s) {
        if (input != null && s.tick > sent && ShotReceipt.rejected(s, input, sent, false)) {
            reset();
            return false;
        }
        return observe(s.tick, s.mace.rocketStock, ItemIds.ROCKET.equals(s.report.consumed), s.self.fireworkBoostLeft > 0);
    }

    public boolean pending(){return sent!=Long.MIN_VALUE;}
    /** Same decision, before native item execution: do not clear an older or possibly consumed request. */
    public long submission(){return submissions;}
    public boolean rejectUnexecuted(long now,long expectedSubmission){
        if(!pending()||sent!=now||submissions!=expectedSubmission||possiblyConsumed())return false;
        reset();return true;
    }
    public boolean possiblyConsumed(){return consumedAt!=Long.MIN_VALUE;}
    public boolean reported() { return reported; }
    public void reset(){input=null;sent=consumedAt=confirmedAt=Long.MIN_VALUE;frames=0;reported=false;}
    public void submit(long now,int stock,int flight,boolean boosting){
        input=null;submissions++;sent=lastFrame=now;this.stock=stock;frames=0;consumedAt=confirmedAt=Long.MIN_VALUE;
        reported=false;maxLife=Ballistics.fireworkLifeMax(Math.max(0,flight));initialBoost=boosting;sawNoBoost=!boosting;
    }
    /** Returns only newly witnessed consumption/propulsion, never an arbitration grant. */
    public boolean observe(long now,int stock,boolean possibleConsumption,boolean boosting){
        if (!pending()) return now == confirmedAt;
        if (now <= sent) return false;
        if(now>lastFrame){frames=Math.min(OBSERVATIONS,frames+1);lastFrame=now;}
        if (possibleConsumption) reported = true;
        if (!possiblyConsumed() && (possibleConsumption || stock < this.stock)) consumedAt = Math.min(now, sent + REPORT_WINDOW);
        if (!boosting) sawNoBoost = true;
        if (!boosting || initialBoost && !reported && !sawNoBoost) return false;
        reset();
        confirmedAt = now;
        return true;
    }

    /** THRUST1228 */
    public int retryIn(long now) {
        if (!pending()) return 0;
        long wait = Math.max(OBSERVATIONS - frames, REPORT_WINDOW - (now - sent));
        if (possiblyConsumed()) wait = Math.max(wait, maxLife + REPORT_WINDOW - (now - consumedAt));
        return (int) Math.min(Integer.MAX_VALUE, wait);
    }

    public boolean expired(long now) {
        return pending() && retryIn(now) == 0;
    }
}
