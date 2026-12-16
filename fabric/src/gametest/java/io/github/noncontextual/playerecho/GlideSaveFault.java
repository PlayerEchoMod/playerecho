package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.world.WorldState;
/** Reject only the chosen recall's waiting-to-enroute write, never an unrelated autosave. */
public final class GlideSaveFault {
    private static String task;
    static boolean rejected;

    private GlideSaveFault() {}
    static void arm(String id) { task = id; rejected = false; }
    static void clear() { task = null; }

    public static boolean reject() {
        if (task == null || !(WorldState.root().get(DeploymentClaims.BATCH_KEY) instanceof com.google.gson.JsonObject batches)
                || !(batches.get(task) instanceof com.google.gson.JsonObject record) || !PearlRecord.text(record, "state").equals("enroute")) return false;
        task = null; rejected = true; return true;
    }
}
