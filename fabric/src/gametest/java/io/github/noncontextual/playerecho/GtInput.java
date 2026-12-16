package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.reflex.BlastDefence;
import io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.IdleWatch;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public final class GtInput {
    private GtInput() {}

    public static final java.util.Set<BiConsumer<UUID, String>> clickProbes = java.util.concurrent.ConcurrentHashMap.newKeySet();
    public static volatile BiConsumer<UUID, String> jumpProbe;
    public static volatile Consumer<String> useProbe;
    public static MaceDefence.Listener maceDefenceLog;
    public static BlastDefence.Listener blastDefenceLog;

    public static final BlastDefence.Listener BLAST_LOG = new BlastDefence.Listener() {
        public void latched(long t, int r, int n) { var l = blastDefenceLog; if (l != null) l.latched(t, r, n); }
        public void decided(long t, BlastDefence.Choice c, double here, int left, double run) { var l = blastDefenceLog; if (l != null) l.decided(t, c, here, left, run); }
        public void acted(long t, BlastDefence.Choice c) { var l = blastDefenceLog; if (l != null) l.acted(t, c); }
        public void ended(long t) { var l = blastDefenceLog; if (l != null) l.ended(t); }
    };

    public static void granted(BotUnit u, List<Intent> granted) {
        if (jumpProbe != null) for (Intent it : granted)
            if (Boolean.TRUE.equals(it.get(Channel.JUMP))) jumpProbe.accept(u.id, it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner()));
        if (!clickProbes.isEmpty()) for (Intent it : granted) {
            Object l = it.get(Channel.MOUSE_L);
            if (l == io.github.noncontextual.playerecho.brain.core.Button.CLICK || l instanceof io.github.noncontextual.playerecho.brain.core.Flick) {
                String owner = it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner());
                for (var probe : clickProbes) probe.accept(u.id, owner);
            }
        }
    }

    public static void use(List<Intent> granted) {
        if (useProbe != null) {
            StringBuilder b = new StringBuilder();
            for (Intent it : granted) if (it.get(Channel.MOUSE_R) == io.github.noncontextual.playerecho.brain.core.Button.HOLD)
                b.append(it.owner() instanceof SkillRun r ? r.skill.id() : String.valueOf(it.owner())).append(' ');
            useProbe.accept(b.toString());
        }
    }

    public static boolean dragonStance = true;
    public static int greetingScans;
    public static Consumer<String> tap;
    public static boolean measure;
    public static long nanos, calls;
    public static final Map<IdleWatch, String> idleReason = new WeakHashMap<>();

    public static final class Hits {
        public int pokes, weaponPokes, loadedHops, loadedStandHops;

        public void record(boolean empty) {
            if (empty) pokes++;
            else weaponPokes++;
        }
    }

    private static final Map<BotUnit, Hits> HITS = new WeakHashMap<>();

    public static Hits hits(BotUnit soldier) {
        return HITS.computeIfAbsent(soldier, ignored -> new Hits());
    }
}
