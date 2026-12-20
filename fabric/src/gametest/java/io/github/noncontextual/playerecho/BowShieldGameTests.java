package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.skill.ranged.BowShot;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/**
 * 0.9.3 F1 对着举起的盾不射（design/shield_axe_093.md F1，AC-BOW-SHIELD-1）：档 3 士兵（默认 kit + 快捷栏一把弓、背包一组箭）对 12 格外一名 Carpet 假人，
 * 假人副手盾、按住右键举盾（player use continuous），每 2 tick 转头。伤害走原版（AFTER_DAMAGE 的 blocked 标记 = 盾挡下），箭按兵射出的箭实体逐支记出手 tick。
 * <ul>
 * <li>front：一直正对兵举盾 600 tick。断言被盾挡下的箭 ≤ 1，且兵不呆站（预拉拿满收弓后贴上去：最近距离 &lt; 7 格）；照报每 50 tick 的距离与第一次进 7 格的 tick。</li>
 * <li>window：每 100 tick 放下盾 20 tick（第 80–99 tick 放下），兵贴近到 10 格内时把假人挪回兵前方 12 格（只为了让兵一直在弓的距离带里，量出手时机）。
 *   断言：兵射出 ≥ 8 支箭，其中 ≥ 70% 在放下的窗口里或窗口结束后 2 tick 内出手（+3 tick 出手的到时盾已举起）；照报打中的支数。</li>
 * <li>away：一直背对兵举盾。断言照常射：至少一支箭打中、没有箭被挡、没有收弓。</li>
 * </ul>
 */
public class BowShieldGameTests {
    enum Mode { FRONT, WINDOW, AWAY }

    static final double RANGE = 12;
    /**
     * 窗口两头的余量（11-14）：兵看对手有视图延迟（档 3 约 3–4 tick），盾重新举起后 2–3 tick 才放出去的箭是按「看到盾还放着」放的；
     * 窗口打开前 1–2 tick 放、飞到时盾已放下的箭是打中的。原来只给后 2 tick，12 支箭里 78h、79h（命中）和 2b、3b、3b、3m 都算在窗口外，占比 50%
     */
    static final int CYCLE = 100, OPEN_AT = 80, AFTER = 4, BEFORE = 3;

    private static final Map<UUID, Probe> ACTIVE = new HashMap<>();
    private static boolean registered;

    private static final class Probe {
        final ServerPlayer shooter;
        int arrowLanded, arrowBlocked, meleeLanded, meleeBlocked;
        final Map<UUID, Boolean> arrowBlockedById = new HashMap<>();

        Probe(ServerPlayer shooter) {
            this.shooter = shooter;
        }
    }

    private static void register() {
        if (registered) return;
        registered = true;
        ServerLivingEntityEvents.AFTER_DAMAGE.register((victim, source, base, taken, blocked) -> {
            Probe probe = ACTIVE.get(victim.getUUID());
            if (probe == null || source.getEntity() != probe.shooter) return;
            if (source.is(DamageTypes.ARROW)) {
                if (blocked) probe.arrowBlocked++;
                else probe.arrowLanded++;
                if (source.getDirectEntity() != null) probe.arrowBlockedById.put(source.getDirectEntity().getUUID(), blocked);
            } else if (source.is(DamageTypes.PLAYER_ATTACK)) {
                if (blocked) probe.meleeBlocked++;
                else probe.meleeLanded++;
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_shield_front", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_bow_shield_front(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, Mode.FRONT, 9301, "GtShieldF"); }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_shield_window", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2100, required = false)
    public void ac_bow_shield_window(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, Mode.WINDOW, 9302, "GtShieldW"); }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_shield_window_strict", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2100)
    public void visibleOpenWindowsAndTwoTicksOfGrace(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, Mode.WINDOW, 9302, "GtShieldW", true); }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_shield_away", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_bow_shield_away(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, Mode.AWAY, 9303, "GtShieldA"); }

    private static void run(GameTestHelper ctx, Mode mode, long seed, String target) {
        run(ctx, mode, seed, target, false);
    }

    private static void run(GameTestHelper ctx, Mode mode, long seed, String target, boolean strict) {
        register();
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 8);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        SoldierGameTests.spawn(ctx, new Vec3(20.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, target, new Vec3(20.5 + RANGE, 1, 40.5), mode == Mode.AWAY ? -90 : 90);
        int length = mode == Mode.WINDOW ? 1600 : mode == Mode.FRONT ? 600 : 500;
        ServerPlayer[] bot = {null};
        Probe[] probe = {null};
        long[] start = {-1};
        double[] nearest = {Double.POSITIVE_INFINITY};
        Map<UUID, Long> released = new LinkedHashMap<>();
        Map<String, Integer> hands = new TreeMap<>(), whys = new TreeMap<>();
        int[] moved = {0};
        long[] closeAt = {-1};
        List<String> track = new ArrayList<>();
        ctx.failIfEver(() -> {
            if (start[0] == -2) return;
            var t = server.getPlayerList().getPlayerByName(target);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            ServerPlayer p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                t.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                t.setHealth(1024);
                var inv = p.getInventory();
                GtFixtures.clearBuffSupplies(p);
                int free = 8;
                for (int i = 0; i < 9; i++) if (inv.getItem(i).isEmpty()) { free = i; break; }
                inv.setItem(free, new ItemStack(Items.BOW));
                for (int i = 9; i < 36; i++) if (inv.getItem(i).isEmpty()) { inv.setItem(i, new ItemStack(Items.ARROW, 64)); break; }
                NullArmy.unitOf(p).habits.profile().set("tier.bowShot", 3);
                if (mode == Mode.AWAY) {
                    var h = NullArmy.unitOf(p).habits.profile();
                    h.set("tier.aim", 3);
                    BotInput.of(p).aim = null;
                    for (String style : java.util.List.of("chase", "knock", "crit", "skirmish")) h.set("style." + style, 0);
                }
                CritFixGameTests.command(ctx, "player " + target + " use continuous");
                p.releaseUsingItem();
                BotInput.of(p).useHeld = false;
                probe[0] = new Probe(p);
                ACTIVE.put(t.getUUID(), probe[0]);
                start[0] = ctx.getTick();
                SoldierGameTests.log("AC-BOW-SHIELD-1 %s: bow in hotbar slot %d", mode, free);
                return;
            }
            long age = ctx.getTick() - start[0];
            if (mode == Mode.WINDOW) {
                long phase = age % CYCLE;
                if (phase == OPEN_AT) {
                    CritFixGameTests.command(ctx, "player " + target + " stop");
                    t.releaseUsingItem();
                } else if (phase == 0 && age > 0) {
                    CritFixGameTests.command(ctx, "player " + target + " use continuous");
                }
                double d = Math.hypot(t.getX() - p.getX(), t.getZ() - p.getZ());
                if (d < 10) {
                    // 只为了让兵一直在弓的距离带里：把假人挪回兵前方 12 格（沿当前连线；出场时放到兵的另一侧）
                    Vec3 dir = new Vec3(t.getX() - p.getX(), 0, t.getZ() - p.getZ()).normalize();
                    Vec3 to = p.position().add(dir.scale(RANGE));
                    Vec3 rel = ctx.relativeVec(to);
                    if (rel.x < 6 || rel.x > 74 || rel.z < 6 || rel.z > 74) to = p.position().subtract(dir.scale(RANGE));
                    t.teleportTo(to.x, p.getY(), to.z);
                    moved[0]++;
                }
            }
            if (age % 2 == 0) {
                Vec3 at = mode == Mode.AWAY ? t.position().scale(2).subtract(p.position()) : p.position();
                CritFixGameTests.command(ctx, "player " + target + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", at.x, p.getEyeY(), at.z));
            }
            if (age % 20 == 0) t.setHealth(1024);
            double dist = Math.hypot(t.getX() - p.getX(), t.getZ() - p.getZ());
            nearest[0] = Math.min(nearest[0], dist);
            if (closeAt[0] < 0 && dist < 7) closeAt[0] = age;
            if (age % 50 == 0) track.add(String.format(Locale.ROOT, "%d:%.1f%s", age, dist, p.isUsingItem() ? "u" : ""));
            hands.merge(p.getMainHandItem().isEmpty() ? "empty" : p.getMainHandItem().getItem().toString(), 1, Integer::sum);
            if (age % 10 == 0) {
                var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID());
                whys.merge(why == null ? "noBrain" : why.situation() + "/" + why.winner(), 1, Integer::sum);
                if (strict) {
                    var unit = NullArmy.unitOf(p);
                    if (unit != null) {
                        var brain = BrainProbe.of(unit);
                        var view = brain.legacy("shadow.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                        var enemy = view == null ? null : view.target();
                        SoldierGameTests.log("AC-SHIELD-TRACE age=%d tick=%s frame=%s raising=%s exposed=%s raised=%s draw=%d",
                                age, view == null ? null : view.tick, enemy == null ? null : enemy.shieldFrame, enemy == null ? null : enemy.raising,
                                brain.legacy("shadow.bow.shieldTiming.exposed.samples", Integer.class),
                                brain.legacy("shadow.bow.shieldTiming.raised.samples", Integer.class), p.getTicksUsingItem());
                    }
                }
            }
            for (AbstractArrow a : ctx.getLevel().getEntitiesOfClass(AbstractArrow.class, p.getBoundingBox().inflate(64), a -> a.getOwner() == p))
                released.putIfAbsent(a.getUUID(), age);
            if (age < length) return;
            start[0] = -2;
            ACTIVE.remove(t.getUUID());
            BotUnit u = NullArmy.unitOf(p);
            BowShot bow = u == null ? null : BrainProbe.of(u).legacy("shadow.bow", BowShot.class);
            int inWindow = 0, hit = 0, hitInWindow = 0;
            Probe pr = probe[0];
            List<String> phases = new ArrayList<>();
            for (Map.Entry<UUID, Long> r : released.entrySet()) {
                long ph = r.getValue() % CYCLE;
                boolean in = strict ? ph >= OPEN_AT || ph <= 2 : ph >= OPEN_AT - BEFORE || ph < AFTER;
                boolean landed = Boolean.FALSE.equals(pr.arrowBlockedById.get(r.getKey()));
                if (in) inWindow++;
                if (landed) hit++;
                if (in && landed) hitInWindow++;
                phases.add(ph + (landed ? "h" : pr.arrowBlockedById.containsKey(r.getKey()) ? "b" : "m"));
            }
            String summary = String.format(Locale.ROOT,
                    "AC-BOW-SHIELD-1 %s ticks=%d released=%d inWindow=%d hit=%d hitInWindow=%d arrowLanded=%d arrowBlocked=%d meleeLanded=%d meleeBlocked=%d nearest=%.1f closeAt=%d shots=%d cancels=%d shieldAways=%d moved=%d phases=%s dist=%s hands=%s whys=%s",
                    mode, length, released.size(), inWindow, hit, hitInWindow, pr.arrowLanded, pr.arrowBlocked, pr.meleeLanded, pr.meleeBlocked, nearest[0], closeAt[0],
                    bow == null ? -1 : bow.shots(), bow == null ? -1 : bow.cancels(), bow == null ? -1 : bow.shieldAways(), moved[0], phases, track, hands, whys);
            SoldierGameTests.log("%s", summary);
            String fail = switch (mode) {
                case FRONT -> pr.arrowBlocked > 1 ? "arrows blocked by a shield facing the soldier > 1"
                        : !(nearest[0] < 7) ? "soldier did not leave bow range to close in" : null;
                case WINDOW -> released.size() < 8 || inWindow < 0.7 * released.size()
                        ? "need >= 8 arrows and >= 70% released inside the open windows (" + (strict ? "through +2" : "-" + BEFORE + " / +" + AFTER) + " ticks)" : null;
                case AWAY -> pr.arrowLanded < 1 || pr.arrowBlocked > 0 || bow != null && bow.shieldAways() > 0
                        ? "target facing away must be shot as before" : null;
            };
            CritFixGameTests.kill(ctx, target);
            if (fail != null) throw SoldierGameTests.error(ctx, "%s: %s", fail, summary);
            SoldierGameTests.finish(ctx);
        });
    }
}
