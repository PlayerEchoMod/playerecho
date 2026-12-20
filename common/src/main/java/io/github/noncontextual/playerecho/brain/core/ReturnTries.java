package io.github.noncontextual.playerecho.brain.core;



/** 归队失败后的重试 */
public final class ReturnTries {
    private final CommandLayer layer;

    ReturnTries(CommandLayer layer) {
        this.layer = layer;
    }

    /** 这一段跟随在远处 FAR_GIVE_UP tick 没进展、就地驻扎了（宿主给首领发一次"回不来"提示）；重新跟随 / 重新归队时清掉 */
    boolean cantReturn;
    /** 这一段跟随在远处走不回来、就地驻扎了（AC-RET-1；宿主据此给首领发一次动作栏提示） */
    public boolean cantReturn() {
        return cantReturn && layer.stuck != null;
    }

    void retryReturn(long tick, CommandLayer.Leader at, boolean hasTarget) {
        if (hasTarget || layer.hold || layer.roaming || at == null) { layer.retryAt = -1; return; }
        // A nearby same-level settle is still valid until navigation reports an actual blocked return.
        if (layer.navUnreachable && layer.stuck != null && !layer.homing && !layer.wantsLift()) cantReturn = true;
        boolean failed = cantReturn || layer.stuck != null && !layer.homing && !layer.wantsLift()
                && Math.abs(layer.stuck.y()-at.pos().y())>CommandLayer.EXACT_DY;
        if (failed && layer.settled != null && (io.github.noncontextual.playerecho.brain.core.Vec3.horizontalDistance(at.pos(),layer.settled)>layer.hr()*layer.settleK
                || Math.abs(at.pos().y()-layer.settled.y())>CommandLayer.REFOLLOW_DY || layer.settledWorld!=null && !layer.settledWorld.equals(at.world()))) {
            layer.retryAt = -1; layer.retryFailures = 0;
            layer.highStuck = false; layer.highBest = Double.POSITIVE_INFINITY;
            refollow(at);
            return;
        }
        if (!failed) {
            layer.retryAt = -1;
            if (!layer.homing && layer.stuck == null && !layer.highStuck) layer.retryFailures = 0;
            return;
        }
        if (layer.retryAt < 0) {
            // Existing per-unit phase gives staggering without advancing any combat or idle RNG.
            int phase = (int)(layer.homeAngle / (Math.PI*2) * 80);
            layer.retryAt = tick + (100 << Math.min(2,layer.retryFailures)) + phase;
            layer.retryFailures = Math.min(3,layer.retryFailures+1);
        }
        if (tick < layer.retryAt || !layer.grounded || layer.navQueued) return;
        layer.retryAt = -1;
        layer.returnRetries++;
        // The host clears the old route after layer update; do not fail the new attempt on its old evidence.
        layer.navUnreachable = false;
        layer.stuck = null; cantReturn = false; layer.highStuck = false;
        layer.homing = true;
        layer.homeBest = layer.highBest = Double.POSITIVE_INFINITY;
        layer.homeBestAt = layer.highAt = tick;
        layer.buildBanned = false;
        layer.climbSpot = null;
        if (layer.climbEpisode) layer.climbTries = (layer.climbTries+1) % (CommandLayer.CLIMB_TRIES+1);
        layer.homeAngle = (layer.homeAngle + 2.399963229728653) % (Math.PI*2);
        layer.settled = at.pos();
    }

    void refollow(CommandLayer.Leader at) {
        cantReturn = false;
        layer.buildBanned = false;
        layer.climbSpot = null;
        layer.climbTries = 0;
        layer.climbEpisode = false;
        layer.settled = at.pos();
        layer.homing = true;
        layer.homeBest = Double.POSITIVE_INFINITY;
        layer.stuck = null;
        layer.settleK = layer.drawSettle();
    }
}
