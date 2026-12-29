package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.DropKey;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.InvTxn;
import io.github.noncontextual.playerecho.brain.core.Move;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.SituationTags;
import io.github.noncontextual.playerecho.brain.core.Situations;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.PickupRequests;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** PickupNeeded（first_principles_1104 S3-2 D6）：缺的才捡、背包满先丢最便宜的、不丢自己缺的 / 比要捡的贵的、失败记忆 */
class PickupNeededTest {
    final PickupNeeded skill = new PickupNeeded(() -> true, PickupRequests.Params.of(ContentRegistry.get().skill("pickupNeeded").json));
    final SkillRun run = new SkillRun(skill, null, Band.COMMAND, 0, 0, null);

    static Snapshot base(long tick) {
        Snapshot s = new Snapshot();
        s.tick = tick;
        s.self.pos = Vec3.ZERO;
        s.self.eye = new Vec3(0, 1.62, 0);
        s.self.onGround = true;
        s.self.chestSlot = "minecraft:elytra";
        // M5-S：新的一件只在被选为补给的主技能时开始（Snapshot.primary）
        s.primary = "pickupNeeded";
        return s;
    }

    /** 背包 36 格全是 kind（每格 64） */
    static void full(Snapshot s, String kind) {
        for (int i = 0; i < 36; i++) {
            s.inv.mainKinds[i] = kind;
            s.inv.mainCounts[i] = 64;
        }
    }

    static Snapshot.ItemView rockets(int id, Vec3 at, int room) {
        Snapshot.ItemView v = new Snapshot.ItemView();
        v.id = id;
        v.kind = "FLIGHT_FIREWORK";
        v.pos = at;
        v.count = 16;
        v.room = room;
        return v;
    }

    List<Intent> tick(Snapshot s) {
        List<Intent> out = new ArrayList<>();
        skill.tick(run, new SkillContext(s, null, null, null, null, Rng.seeded(1)), out::add);
        return out;
    }

    static Object hotbar(List<Intent> out) {
        for (Intent i : out) if (i.has(Channel.HOTBAR)) return i.get(Channel.HOTBAR);
        return null;
    }

    @Test
    void fullInventoryDropsTheCheapestStackThenWalksToTheRockets() {
        Snapshot s0 = base(0);
        full(s0, "BLOCKS");
        s0.inv.mainKinds[0] = "SWORD";
        s0.inv.mainCounts[0] = 1;
        s0.inv.mainKinds[17] = "OTHER";
        s0.inv.mainCounts[17] = 1;
        s0.items.add(rockets(5, new Vec3(1.5, 0, 0.5), 0));
        Object v = hotbar(tick(s0));
        assertInstanceOf(InvTxn.class, v, "最便宜的是背包格 17 的杂物：开背包 Ctrl-Q");
        assertTrue(skill.active());
        // 丢出：格 17 空了、身边多了一个杂物掉落物，烟花现在塞得下
        Snapshot s1 = base(1);
        full(s1, "BLOCKS");
        s1.inv.mainKinds[0] = "SWORD";
        s1.inv.mainCounts[0] = 1;
        s1.inv.mainKinds[17] = null;
        s1.inv.mainCounts[17] = 0;
        Snapshot.ItemView junk = new Snapshot.ItemView();
        junk.id = 9;
        junk.kind = "OTHER";
        junk.pos = new Vec3(0.5, 1, 0.5);
        s1.items.add(junk);
        s1.items.add(rockets(5, new Vec3(1.5, 0, 0.5), 64));
        List<Intent> out = tick(s1);
        assertEquals(1, skill.drops());
        Intent walk = out.stream().filter(i -> i.has(Channel.MOVE_PLANAR)).findFirst().orElseThrow();
        assertEquals(new Move(1, 0), walk.get(Channel.MOVE_PLANAR), "近处直接走过去");
        assertTrue(walk.has(Channel.LOOK));
        // 捡到
        Snapshot s2 = base(2);
        full(s2, "BLOCKS");
        s2.inv.mainKinds[17] = "FLIGHT_FIREWORK";
        s2.inv.mainCounts[17] = 16;
        tick(s2);
        assertEquals(1, skill.pickups());
        assertFalse(skill.active());
    }

    /**
     * 只剩预留空间、烟花要占新格 → 不直接去捡，照背包满先丢一组更便宜的（空格数不变）；能并进已有那组的照捡；比预留多一格照捡
     */
    @Test
    void pickupsRespectReservedSpace() {
        Snapshot s0 = base(0);
        full(s0, "BLOCKS");
        int keepStart = 36 - Snapshot.InventoryView.RESERVE;
        for (int i = keepStart; i < 36; i++) { s0.inv.mainKinds[i] = null; s0.inv.mainCounts[i] = 0; }
        s0.inv.mainKinds[17] = "OTHER";
        s0.inv.mainCounts[17] = 1;
        assertEquals(Snapshot.InventoryView.RESERVE, s0.inv.freeMain());
        s0.items.add(rockets(5, new Vec3(1.5, 0, 0.5), 5 * 64));
        assertInstanceOf(InvTxn.class, hotbar(tick(s0)), "at RESERVE free: drop the junk first instead of filling a reserved slot");
        PickupNeeded merge = new PickupNeeded(() -> true, PickupRequests.Params.of(ContentRegistry.get().skill("pickupNeeded").json));
        Snapshot s1 = base(0);
        full(s1, "BLOCKS");
        for (int i = keepStart; i < 36; i++) { s1.inv.mainKinds[i] = null; s1.inv.mainCounts[i] = 0; }
        Snapshot.ItemView v = rockets(5, new Vec3(1.5, 0, 0.5), 5 * 64 + 16);
        v.stackRoom = 16;
        s1.items.add(v);
        List<Intent> out = new ArrayList<>();
        merge.tick(new SkillRun(merge, null, Band.COMMAND, 0, 0, null), new SkillContext(s1, null, null, null, null, Rng.seeded(1)), out::add);
        assertTrue(out.stream().anyMatch(i -> i.has(Channel.MOVE_PLANAR) && new Move(1, 0).equals(i.get(Channel.MOVE_PLANAR))), "merges into a partial stack: walks over");
        PickupNeeded six = new PickupNeeded(() -> true, PickupRequests.Params.of(ContentRegistry.get().skill("pickupNeeded").json));
        Snapshot s2 = base(0);
        full(s2, "BLOCKS");
        for (int i = keepStart - 1; i < 36; i++) { s2.inv.mainKinds[i] = null; s2.inv.mainCounts[i] = 0; }
        s2.items.add(rockets(5, new Vec3(1.5, 0, 0.5), 6 * 64));
        List<Intent> out2 = new ArrayList<>();
        six.tick(new SkillRun(six, null, Band.COMMAND, 0, 0, null), new SkillContext(s2, null, null, null, null, Rng.seeded(1)), out2::add);
        assertTrue(out2.stream().anyMatch(i -> i.has(Channel.MOVE_PLANAR) && new Move(1, 0).equals(i.get(Channel.MOVE_PLANAR))), "6 free: walks over");
    }

    @Test
    void hotbarJunkDropsWithTheKey() {
        Snapshot s0 = base(0);
        full(s0, "FOOD");
        s0.inv.mainKinds[6] = "OTHER";
        s0.inv.mainCounts[6] = 1;
        s0.items.add(rockets(5, new Vec3(1.5, 0, 0.5), 0));
        assertEquals(new DropKey(6), hotbar(tick(s0)));
    }

    /** SA1210 §9：丢不丢按 ItemValue 边际损失与这组烟花的增益比；自己缺的（低于 want）不丢 */
    @Test
    void neverDropsWhatIsWorthMoreOrWhatItLacks() {
        // 每格都是自己还缺的（36 件风弹 < want 64）：不丢、不去捡
        Snapshot s0 = base(0);
        full(s0, "WIND");
        for (int i = 0; i < 36; i++) s0.inv.mainCounts[i] = 1;
        s0.items.add(rockets(5, new Vec3(1.5, 0, 0.5), 0));
        assertNull(hotbar(tick(s0)));
        assertFalse(skill.active());
        // 方块边际值最低，但方块自己也缺（< 64 个）：丢的是别的（多出来的珍珠），不是方块
        Snapshot s1 = base(1);
        for (int i = 0; i < 36; i++) {
            s1.inv.mainKinds[i] = i == 3 ? "BLOCKS" : "PEARL";
            s1.inv.mainCounts[i] = i == 3 ? 10 : 16;
        }
        var prm = PickupRequests.Params.of(ContentRegistry.get().skill("pickupNeeded").json);
        int slot = prm.dropFor(s1, "FLIGHT_FIREWORK", 16);
        assertTrue(slot >= 0 && slot != 3, "560 pearls: a stack of 16 is worth less than 16 rockets; the 10 blocks stay, got " + slot);
        assertTrue(io.github.noncontextual.playerecho.brain.core.ItemValue.slotLoss(s1.inv, slot)
                < io.github.noncontextual.playerecho.brain.core.ItemValue.pickupGain("FLIGHT_FIREWORK", 0, 16, s1.inv));
    }

    @Test
    void onlyWhatIsLacking() {
        // 没鞘翅：推进烟花不算缺
        Snapshot s0 = base(0);
        s0.self.chestSlot = "minecraft:diamond_chestplate";
        s0.items.add(rockets(5, new Vec3(3, 0, 0), 64));
        tick(s0);
        assertFalse(skill.active());
        // 近处的目标（距离 0）：不安全，不捡（M5-S：安全是手段；有目标去打归需要层）
        Snapshot s1 = base(1);
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.visible = true;
        s1.targets.add(e);
        s1.items.add(rockets(5, new Vec3(3, 0, 0), 64));
        tick(s1);
        assertFalse(skill.active());
    }

    @Test
    void farItemsGoThroughTheHostPathfinderAndFailuresAreRemembered() {
        PickupNeeded k = new PickupNeeded(() -> true, PickupRequests.Params.of(ContentRegistry.get().skill("pickupNeeded").json));
        SkillRun r = new SkillRun(k, null, Band.COMMAND, 0, 0, null);
        long t = 1000;
        Vec3 far = new Vec3(8, 0, 0);
        int ticks = 0;
        // 一直捡不到：耐心 = 60 + 15 × 8 = 180 tick
        while (ticks < 400) {
            Snapshot s = base(t + ticks);
            s.items.add(rockets(5, far, 64));
            k.tick(r, new SkillContext(s, null, null, null, null, Rng.seeded(1)), i -> {});
            if (ticks == 0) assertEquals(far, k.walking(), "远处交给宿主寻路");
            if (!k.active()) break;
            ticks++;
        }
        assertTrue(ticks > 150 && ticks < 200, "耐心到了就放弃：" + ticks);
        Snapshot again = base(t + ticks + 1);
        again.items.add(rockets(5, far, 64));
        k.tick(r, new SkillContext(again, null, null, null, null, Rng.seeded(1)), i -> {});
        assertFalse(k.active(), "失败记忆：retryAfter 内不再原样重试同一个物品");
    }

    // ---- M5-S：捡东西服务补给需要（v3_contracts「M5-S 差异清单」）----

    static Snapshot.EnemyView enemy(double dist, boolean visible) {
        Snapshot.EnemyView e = new Snapshot.EnemyView();
        e.dist = dist;
        e.visible = visible;
        e.pos = new Vec3(dist, 0, 0);
        return e;
    }

    @Test
    void startsOnlyAsThePrimaryAndNeverTriggersOnTheSituation() {
        Snapshot s0 = base(0);
        s0.primary = null;
        s0.items.add(rockets(5, new Vec3(1.5, 0, 0.5), 64));
        tick(s0);
        assertFalse(skill.active(), "not chosen: the need layer decides whether to pick up");
        assertTrue(skill.why().startsWith("notChosen"), skill.why());
        // 残血、旧六类的逃生情境、远处的目标都不再挡：要不要去捡归需要层
        Snapshot s1 = base(1);
        s1.hpLow = true;
        s1.situation = Situation.ESCAPE;
        s1.targets.add(enemy(30, false));
        s1.items.add(rockets(5, new Vec3(1.5, 0, 0.5), 64));
        tick(s1);
        assertTrue(skill.active(), skill.why());
    }

    @Test
    void feasibilityIsTheMeansOnly() {
        Snapshot s = base(0);
        SkillContext c = new SkillContext(s, null, null, null, null, Rng.seeded(1));
        assertFalse(skill.feasible(c), "nothing wanted on the ground");
        s.items.add(rockets(5, new Vec3(3, 0, 0), 64));
        assertTrue(skill.feasible(c));
        s.targets.add(enemy(10, true));
        s.self.hp = 20;
        assertFalse(skill.feasible(c), "navigation is still unsafe");
        s.items.getFirst().pos = new Vec3(1, 0, 0);
        assertTrue(skill.feasible(c), "the pickup finishes before melee contact");
        s.smashDue = s.tick;
        s.smashDamage = 20;
        assertFalse(skill.feasible(c), "the pickup would miss a lethal impact");
        s.smashDamage = 0;
        s.targets.clear();
        s.self.freshHit = true;
        tick(s);
        s.self.freshHit = false;
        assertFalse(skill.feasible(c), "quiet time after a hit");
        assertEquals(s.tick + PickupRequests.Params.of(ContentRegistry.get().skill("pickupNeeded").json).quiet(), skill.feasibleAgainAt(c));
        // 背包满、没有比烟花便宜的能丢：手段不够
        Snapshot full = base(1000);
        full(full, "WIND");
        for (int i = 0; i < 36; i++) full.inv.mainCounts[i] = 1;
        full.items.add(rockets(6, new Vec3(3, 0, 0), 0));
        assertFalse(skill.feasible(new SkillContext(full, null, null, null, null, Rng.seeded(1))));
    }

    @Test
    void wantedItemNearbyIsTheSituationOfMissingSupplies() {
        Snapshot s = base(0);
        s.items.add(rockets(5, new Vec3(5, 0, 0), 0));
        assertTrue(PickupRequests.get().wantedNearby(s, false), "lacking rockets with a glider: wanted even when there is no room (room is a means)");
        Situations st = new Situations();
        st.eval(s, SituationTags.Context.NONE, null, 0);
        assertTrue(st.has("wantedItemNearby"));
        s.restock.working = true;
        st.eval(s, SituationTags.Context.NONE, null, 1);
        assertFalse(st.has("wantedItemNearby"), "supplyDue already holds: supply urgency is not counted twice");
        Snapshot far = base(2);
        far.items.add(rockets(5, new Vec3(40, 0, 0), 64));
        assertFalse(PickupRequests.get().wantedNearby(far, false), "beyond sight");
        Snapshot noGlider = base(3);
        noGlider.self.chestSlot = "minecraft:diamond_chestplate";
        noGlider.items.add(rockets(5, new Vec3(3, 0, 0), 64));
        assertFalse(PickupRequests.get().wantedNearby(noGlider, false), "nothing to use flight rockets with: not missing");
    }

    /** 一件方块掉落物在 3 格外、背包里 blocks 块方块；commanded = 命令层这一 tick 要走（情境 commandMove），fighting = 有交战目标，need = 上一 tick 的需要 */
    static boolean blocksWanted(int blocks, boolean commanded, boolean fighting, Need need) {
        Snapshot s = base(0);
        if (blocks > 0) {
            s.inv.mainKinds[9] = "BLOCKS";
            s.inv.mainCounts[9] = blocks;
        }
        Snapshot.ItemView v = rockets(7, new Vec3(3, 0, 0), 64);
        v.kind = "BLOCKS";
        s.items.add(v);
        s.commandMove = commanded;
        if (fighting) {
            Snapshot.EnemyView e = new Snapshot.EnemyView();
            e.pos = new Vec3(30, 0, 0);
            s.targets.add(e);
        }
        s.need = need;
        Situations st = new Situations();
        st.eval(s, SituationTags.Context.NONE, null, 0);
        return st.has("wantedItemNearby");
    }

    /**
     * AC-PICKUP-COMMANDED-1（作者 11-12）：在走命令或在打时方块要少于 blocksLowWater（16）才算想要；闲着照 want（64）；
     * 已经为补给出门（上一 tick 需要是补给）时照 want 补满；别的种类不受影响
     */
    @Test
    void blocksAreWantedWhileCommandedOrFightingOnlyBelowTheLowWaterMark() {
        assertFalse(blocksWanted(20, true, false, Need.COMMAND), "following with 20 blocks: enough, do not leave the command");
        assertTrue(blocksWanted(10, true, false, Need.COMMAND), "following with 10 blocks: running low, pick up");
        assertTrue(blocksWanted(20, false, false, Need.IDLE), "idle with 20 blocks: wanted up to 64 as before");
        assertFalse(blocksWanted(20, false, true, Need.FIGHT), "fighting with 20 blocks: enough");
        assertFalse(blocksWanted(16, true, false, Need.COMMAND), "at the low-water mark: enough");
        assertTrue(blocksWanted(15, true, false, Need.COMMAND), "one below the mark: wanted");
        assertTrue(blocksWanted(0, true, false, Need.COMMAND), "none left: wanted");
        assertTrue(blocksWanted(20, true, false, Need.SUPPLY), "already out on this pickup trip: top up to want");
        assertFalse(blocksWanted(64, true, false, Need.SUPPLY), "topped up to want: the trip ends");
        assertFalse(blocksWanted(64, false, false, Need.IDLE), "idle and full: not wanted");
        // 别的种类照旧：在走命令、方块够用，地上有缺的食物仍算想要
        Snapshot s = base(0);
        s.inv.mainKinds[9] = "BLOCKS";
        s.inv.mainCounts[9] = 40;
        s.commandMove = true;
        s.need = Need.COMMAND;
        Snapshot.ItemView food = rockets(8, new Vec3(3, 0, 0), 64);
        food.kind = "FOOD";
        s.items.add(food);
        Situations st = new Situations();
        st.eval(s, SituationTags.Context.NONE, null, 0);
        assertTrue(st.has("wantedItemNearby"), "food keeps its own rule while commanded");
    }

    @Test
    void suspendDropsTheHalfDoneAtoms() {
        Snapshot s0 = base(0);
        full(s0, "BLOCKS");
        s0.inv.mainKinds[17] = "OTHER";
        s0.inv.mainCounts[17] = 1;
        s0.items.add(rockets(5, new Vec3(1.5, 0, 0.5), 0));
        tick(s0);
        assertTrue(skill.active());
        skill.suspend(run, null);
        assertFalse(skill.active());
        assertNull(skill.walking());
        Snapshot s1 = base(1);
        s1.primary = null;
        full(s1, "BLOCKS");
        s1.inv.mainKinds[17] = "OTHER";
        s1.inv.mainCounts[17] = 12;
        s1.items.add(rockets(5, new Vec3(1.5, 0, 0.5), 0));
        tick(s1);
        assertFalse(skill.active(), "back without being chosen: the old drop is not resumed");
    }
}
