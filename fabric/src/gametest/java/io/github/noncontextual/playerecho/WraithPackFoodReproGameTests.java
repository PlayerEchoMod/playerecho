package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.control.Fetch;
import io.github.noncontextual.playerecho.brain.perception.ItemFacts;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.sustain.Sustain;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Diagnostic reproduction for TODO 4zal / AC-FEED-PACK-1 (0.8.9 game log docs/research/game_log_1107b.md): a real Wraith spawned through
 * BotSpawning.spawn with the builtin Spoke kit (golden carrots in pack slots 17 / 18, hotbar full, hotbar 6 = trident), hungry (food 8,
 * saturation 0) and safe. In 0.8.9 every pack->hotbar fetch targeted hotbar 6 and slot 6 never held food. Logs every tick the selected slot,
 * hotbar, Brain prelude / HostFetch fetches (source -> target, requester), the runner's transaction and the eat skill; run with -PgtDebug=1
 * for the [fetch] / [txn] / [eat] lines. Asserts the Wraith eats (food rises) within WATCH ticks; expected red until the fetch cause is fixed.
 * Variant: the trident removed from the hotbar first (target becomes the empty slot: swap-with-item vs move-into-empty).
 */
public class WraithPackFoodReproGameTests {
    static final int WATCH = 400, SETTLE = 40, FOOD = 8;

    @GameTest(environment = "fakesoldiers-gametest:ac_repro_wraith_pack_food", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void hungryWraithFetchesPackFoodAndEats(GameTestHelper ctx) {
        run(ctx, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_repro_wraith_pack_food_no_trident", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void hungryWraithWithoutTheHotbarTridentFetchesPackFoodAndEats(GameTestHelper ctx) {
        run(ctx, true);
    }

    private static void run(GameTestHelper ctx, boolean noTrident) {
        var root = WorldState.root();
        var oldEra = root.has(LeaderArmy.PRESET_KEY) ? root.get(LeaderArmy.PRESET_KEY).deepCopy() : null;
        var oldOverrides = root.has(KitStore.KEY) ? root.get(KitStore.KEY).deepCopy() : null;
        Runnable restore = () -> {
            if (oldEra == null) root.remove(LeaderArmy.PRESET_KEY); else root.add(LeaderArmy.PRESET_KEY, oldEra.deepCopy());
            if (oldOverrides == null) root.remove(KitStore.KEY); else root.add(KitStore.KEY, oldOverrides.deepCopy());
        };
        String tag = noTrident ? "REPRO-FEED-NT" : "REPRO-FEED";
        int[] phase = {0}, began = {0}, issued = {0}, failed = {0}, landed = {0}, selectedSix = {0};
        String[] name = {null};
        // fetch object -> label while it is open; finished ones are logged once and dropped
        Map<Fetch, String> open = new IdentityHashMap<>();
        Map<Fetch, Boolean> seen = new IdentityHashMap<>();
        Map<Integer, Integer> targets = new TreeMap<>();
        Map<String, Integer> results = new TreeMap<>();
        LeaderPanelGameTests.run(ctx, noTrident ? "gt_rp_wfood_nt" : "gt_rp_wfood", (leader, tick) -> {
            try {
                var world = ctx.getLevel();
                var server = world.getServer();
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    root.addProperty(LeaderArmy.PRESET_KEY,"spokeishere");
                    KitStore.removeOverride(root, "troop:null_wraith.spoke");
                    ctx.assertTrue(LeaderArmy.nullPreset().id().equals("spokeishere") && TroopFixture.inEra(TroopFixture.WRAITH, LeaderArmy.nullPreset()) && KitStore.override(root, "troop:null_wraith.spoke", Kits.SIZE) == null,
                            "fixture must use the builtin troop:null_wraith.spoke kit of the SpokeIsHere squad, not a saved custom kit");
                    SoldierGameTests.log("%s builtin kit %s", tag, layout(Kits.builtinDefault(server, "troop:null_wraith.spoke")));
                    ctx.assertTrue(GtFixtures.troop(world, leader.position().add(3, 0, 0), -90,
                            TroopFixture.WRAITH, leader.getUUID(), false, -1), "spawn a real Wraith through the normal army path");
                    name[0] = BotSpawning.lastSpawned;
                    phase[0] = 1;
                    return false;
                }
                var unit = NullArmy.units().get(name[0]);
                var actor = server.getPlayerList().getPlayerByName(name[0]);
                if (phase[0] == 2) ctx.assertTrue(unit != null && actor != null && actor.isAlive(), "the Wraith must stay alive and online");
                if (unit == null || actor == null) return false;
                if (phase[0] == 1) {
                    if (actor.tickCount < SETTLE) return false;
                    ctx.assertTrue(GtFixtures.defaultTroop(unit, TroopFixture.WRAITH), "fixture actor must be a Wraith");
                    var inv = actor.getInventory();
                    SoldierGameTests.log("%s %s after spawn settle: %s armor=[%s %s %s %s] offhand=%s", tag, name[0], layout(inventory(actor)),
                            actor.getItemBySlot(EquipmentSlot.HEAD).getItem(), actor.getItemBySlot(EquipmentSlot.CHEST).getItem(),
                            actor.getItemBySlot(EquipmentSlot.LEGS).getItem(), actor.getItemBySlot(EquipmentSlot.FEET).getItem(), actor.getOffhandItem());
                    int hotFood = -1, packFood = -1, empty = 0;
                    for (int i = 0; i < 9; i++) {
                        if (inv.getItem(i).is(Items.GOLDEN_CARROT)) hotFood = i;
                        if (inv.getItem(i).isEmpty()) empty++;
                    }
                    for (int i = 9; i < 36 && packFood < 0; i++) if (inv.getItem(i).is(Items.GOLDEN_CARROT)) packFood = i;
                    ctx.assertTrue(hotFood < 0 && packFood >= 0, "fixture: golden carrots must be pack-only as in 0.8.9 (hotbar " + hotFood + ", pack " + packFood + ")");
                    SoldierGameTests.log("%s fixture: carrots first in pack slot %d, hotbar empty slots %d, hotbar6=%s", tag, packFood, empty, inv.getItem(6));
                    if (noTrident) {
                        int trident = -1;
                        for (int i = 0; i < 9; i++) if (inv.getItem(i).is(Items.TRIDENT)) trident = i;
                        // 0.9.0 的内置 Wraith kit 快捷栏 6 是三叉戟；11-08 起（留 5 格 dc73a94b 之后）出兵整理完三叉戟在背包主区、快捷栏 6 空着——本变体要的「快捷栏没有三叉戟」已经成立
                        if (trident >= 0) inv.setItem(trident, ItemStack.EMPTY);
                        SoldierGameTests.log("%s variant: %s", tag, trident >= 0 ? "removed the trident from hotbar " + trident : "the kit already has no trident on the hotbar");
                    }
                    actor.getFoodData().setFoodLevel(FOOD);
                    actor.getFoodData().setSaturation(0);
                    began[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                int elapsed = tick - began[0];
                var probe = BrainProbe.of(unit);
                var hunger = actor.getFoodData();
                var in = BotInput.of(actor);
                if (actor.getInventory().getSelectedSlot() == 6) selectedSix[0]++;
                // Brain prelude fetches: mount index -> Fetch
                @SuppressWarnings("unchecked") Map<Integer, Fetch> fetches = probe.legacy("brain.fetching.fetches", Map.class);
                @SuppressWarnings("unchecked") List<SkillRun> runs = probe.legacy("brain.runs", List.class);
                StringBuilder now = new StringBuilder();
                for (var e : fetches.entrySet()) {
                    String who = e.getKey() < runs.size() ? runs.get(e.getKey()).skill.id() : "#" + e.getKey();
                    now.append(who).append(':').append(e.getValue()).append(' ');
                    track(tag, e.getValue(), who, actor, elapsed, open, seen, targets, issued);
                }
                Fetch host = BrainProbe.legacyOf(HostFetch.of(actor), "fetch", Fetch.class);
                if (host != null) track(tag, host, "host", actor, elapsed, open, seen, targets, issued);
                for (var it = open.entrySet().iterator(); it.hasNext(); ) {
                    var e = it.next();
                    if (!e.getKey().finished()) continue;
                    String r = e.getKey().done() ? "DONE" : String.valueOf(e.getKey().result());
                    results.merge(r.split(" ")[0], 1, Integer::sum);
                    if (e.getKey().done()) landed[0]++; else failed[0]++;
                    SoldierGameTests.log("%s t=%d fetch end %s %s -> %s hotbar%d=%s", tag, elapsed, e.getValue(), e.getKey(), r,
                            e.getKey().to(), e.getKey().to() < 9 ? actor.getInventory().getItem(e.getKey().to()) : "-");
                    it.remove();
                }
                Sustain sustain = null;
                for (SkillRun r : runs) if (r.skill.underlying() instanceof Sustain s) sustain = s;
                Object eatRun = sustain == null ? null : BrainProbe.legacyOf(sustain, "run", Object.class);
                Object eatOutcome = sustain == null ? null : BrainProbe.legacyOf(sustain, "eat.outcome()", Object.class);
                var txn = in.txns.current();
                SoldierGameTests.log("%s t=%d food=%d sat=%.1f sel=%d main=%s using=%s(%d) hot=%s carrots=%s need=%s primary=%s sustain=%s eatRun=%s eatOutcome=%s "
                                + "fetches=[%s] host=%s txn=%s busy=%s menu=%s cursor=%s selectBy=%s holdBy=%s lastBy=%s net=%s escrow=%s ground=%s pos=%s",
                        tag, elapsed, hunger.getFoodLevel(), hunger.getSaturationLevel(), actor.getInventory().getSelectedSlot(),
                        ItemFacts.id(actor.getMainHandItem()), actor.isUsingItem() ? ItemFacts.id(actor.getUseItem()) : "-", actor.getTicksUsingItem(),
                        hotbar(actor), carrots(actor), probe.need(), probe.primarySkill(), probe.running("sustain"), eatRun, eatOutcome,
                        now.toString().trim(), host, txn, in.txns.busy(),
                        actor.containerMenu == actor.inventoryMenu ? "player" : actor.containerMenu.getClass().getSimpleName(),
                        actor.containerMenu.getCarried(), in.selectBy, in.holdBy, in.hotbar.lastBy(), in.netActive, EquipmentEscrow.held(actor),
                        actor.onGround(), ctx.relativeVec(actor.position()));
                if (hunger.getFoodLevel() > FOOD) {
                    SoldierGameTests.log("%s PASS ate at t=%d food=%d issued=%d landed=%d failed=%d targets=%s results=%s", tag, elapsed,
                            hunger.getFoodLevel(), issued[0], landed[0], failed[0], targets, results);
                    restore.run();
                    return true;
                }
                ctx.assertTrue(elapsed < WATCH, tag + ": a hungry safe Wraith with pack-only food did not eat in " + WATCH + " ticks: food="
                        + hunger.getFoodLevel() + " fetches issued=" + issued[0] + " landed=" + landed[0] + " failed=" + failed[0]
                        + " targets(slot=count)=" + targets + " results=" + results + " ticksSelected6=" + selectedSix[0] + " hotbar=" + hotbar(actor)
                        + " carrots=" + carrots(actor));
                return false;
            } catch (RuntimeException | Error failure) {
                restore.run();
                throw failure;
            }
        });
    }

    private static void track(String tag, Fetch f, String who, ServerPlayer actor, int elapsed, Map<Fetch, String> open, Map<Fetch, Boolean> seen,
                              Map<Integer, Integer> targets, int[] issued) {
        if (seen.put(f, true) != null) return;
        issued[0]++;
        targets.merge(f.to(), 1, Integer::sum);
        open.put(f, who);
        SoldierGameTests.log("%s t=%d fetch new #%d by %s %s sel=%d src=%s dst=%s", tag, elapsed, issued[0], who, f, actor.getInventory().getSelectedSlot(),
                f.from() >= 9 && f.from() < 36 ? actor.getInventory().getItem(f.from()) : "slot" + f.from(),
                f.to() < 9 ? actor.getInventory().getItem(f.to()) : "slot" + f.to());
    }

    private static List<ItemStack> inventory(ServerPlayer p) {
        List<ItemStack> l = new ArrayList<>();
        for (int i = 0; i < 36; i++) l.add(p.getInventory().getItem(i));
        return l;
    }

    /** non-empty slots as index:id×count */
    private static String layout(List<ItemStack> stacks) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < stacks.size(); i++) {
            ItemStack s = stacks.get(i);
            if (s != null && !s.isEmpty()) b.append(i).append(':').append(ItemFacts.id(s)).append('x').append(s.getCount()).append(' ');
        }
        return b.toString().trim();
    }

    private static String hotbar(ServerPlayer p) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < 9; i++) {
            ItemStack s = p.getInventory().getItem(i);
            b.append(i).append('=').append(s.isEmpty() ? "-" : ItemFacts.id(s).replace("minecraft:", "") + "x" + s.getCount());
            if (i < 8) b.append(' ');
        }
        return b.append(']').toString();
    }

    private static String carrots(ServerPlayer p) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).is(Items.GOLDEN_CARROT)) b.append(i).append(':').append(p.getInventory().getItem(i).getCount()).append(' ');
        return b.toString().trim();
    }
}
