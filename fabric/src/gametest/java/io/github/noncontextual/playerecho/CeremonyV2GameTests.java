package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.Need;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/**
 * 即时指令与仪态的按键（stance_v3 §4、§5；原 ceremony_v2 AC-CEREMONY-3-1、2-2、2-4）：真军队、真命令，不挪兵。
 * ①一键预设（喷隐身 + 脱甲 + 主副手空手）：跟随中的兵各做一次、接着跟随、挨打马上还手（空手打，作者 11-07「打起来也照设定」）；
 * ②左键点按只挥空一下、不打到准星前 / 头顶的实体；④按键只在所选编队生效、另一队照常。原 ③「仪式中不换站位」随仪式档撤掉（stance_v3 §1）
 */
public class CeremonyV2GameTests {
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private static Snapshot snap(BotUnit u) {
        return BrainProbe.of(u).legacy("shadow.snap", Snapshot.class);
    }

    private static void ceremony(GameTestHelper ctx, ServerPlayer owner, String... args) {
        var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(owner), LeaderDispatcher.Action.of("null", "ceremony", args));
        ctx.assertTrue(r.ok(), "ceremony request accepted: " + r.text());
    }

    /** 出 n 名兵（首领在 (30.5, 1, 30.5)）；返回兵名 */
    private static List<String> spawn(GameTestHelper ctx, ServerPlayer leader, int n) {
        var server = ctx.getLevel().getServer();
        var at = ctx.absoluteVec(new Vec3(30.5, 1, 30.5));
        leader.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), 0, 0, false);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(24.5 + i * 4, 1, 25.5)), 0,
                    TroopFixture.SOLDIER, leader.getUUID(), false), "spawn actual army soldier");
            names.add(BotSpawning.lastSpawned);
        }
        return names;
    }

    /** 兵都到场（age ≥ 3）时按名字取；没到齐为 null */
    private static List<ServerPlayer> actors(GameTestHelper ctx, List<String> names, List<BotUnit> units) {
        var server = ctx.getLevel().getServer();
        List<ServerPlayer> out = new ArrayList<>();
        units.clear();
        for (String name : names) {
            var u = NullArmy.units().get(name);
            var p = server.getPlayerList().getPlayerByName(name);
            if (u == null || p == null || p.tickCount < 3) return null;
            ctx.assertTrue(p.isAlive(), "retain the original soldiers");
            units.add(u);
            out.add(p);
        }
        return out;
    }

    private static int count(ServerPlayer p, java.util.function.Predicate<ItemStack> m) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (m.test(p.getInventory().getItem(i))) n++;
        return n;
    }

    // ---------------- ① 隐身行军 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_ceremony_2_stealth_march", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void stealthMarchThrowsStripsFollowsEmptyHandedNeverHitsBackThenFightsAfterReset(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        int[] phase = {0}, since = {0}, hits = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        Map<UUID, Vec3> before = new HashMap<>();
        Husk[] husk = {null};
        LeaderPanelGameTests.run(ctx, "gt_cer2_stealth", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 2300, "stealth march must finish its bounded window (phase " + phase[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(spawn(ctx, leader, 2));
                    phase[0] = 1;
                    return false;
                }
                var ps = actors(ctx, names, units);
                if (ps == null) return false;
                if (phase[0] == 1) {
                    for (int i = 0; i < ps.size(); i++) {
                        var p = ps.get(i);
                        p.getInventory().clearContent();
                        p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                        p.getInventory().setItem(4, new ItemStack(Items.COOKED_BEEF, 16));
                        p.getInventory().setItem(9, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
                        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
                        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                        units.get(i).habits.profile().override("offhand.default", "totem");
                    }
                    // 一键预设 = 喷隐身 + 编队仪态 脱甲 + 主副手空手，每名兵喷一次就照常
                    ceremony(ctx, leader, "action", "stealth", "all");
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    boolean done = true;
                    for (var p : ps) {
                        boolean stripped = true;
                        for (var slot : ARMOR) stripped &= p.getItemBySlot(slot).isEmpty();
                        done &= p.hasEffect(MobEffects.INVISIBILITY) && stripped
                                && count(p, s -> s.is(Items.IRON_HELMET) || s.is(Items.IRON_CHESTPLATE) || s.is(Items.IRON_LEGGINGS) || s.is(Items.IRON_BOOTS)) == 4
                                && LeaderArmy.forcedFor(p.getName().getString()) == null;
                    }
                    if (!done) {
                        ctx.assertTrue(tick - since[0] < 600, "the action must throw, strip into the backpack and finish its order");
                        return false;
                    }
                    for (var p : ps) before.put(p.getUUID(), p.position());
                    var to = leader.position().add(12, 0, 0);
                    leader.teleportTo(ctx.getLevel(), to.x, to.y, to.z, Set.of(), 0, 0, false);
                    SoldierGameTests.log("AC-CEREMONY-2-1 stripped+invisible after %d ticks", tick - since[0]);
                    since[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    boolean followed = true;
                    for (int i = 0; i < ps.size(); i++) {
                        var p = ps.get(i);
                        ctx.assertTrue(snap(units.get(i)).ceremony.settings.equals(Ceremony.DEFAULT), "an action leaves no key / gaze setting behind");
                        ctx.assertTrue(p.getItemBySlot(EquipmentSlot.CHEST).isEmpty() && p.hasEffect(MobEffects.INVISIBILITY), "still unarmoured and invisible");
                        followed &= p.position().distanceTo(before.get(p.getUUID())) > 4;
                    }
                    if (!followed) {
                        ctx.assertTrue(tick - since[0] < 400, "they keep following the leader after the action");
                        return false;
                    }
                    var p0 = ps.get(0);
                    var rel = ctx.relativeVec(p0.position().add(1.2, 0, 0));
                    husk[0] = SoldierGameTests.dummy(ctx, new Vec3(rel.x, 1, rel.z));
                    since[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                var p0 = ps.get(0);
                if ((tick - since[0]) % 10 == 0 && husk[0].getHealth() >= 1024f) p0.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(husk[0]), 1f);
                if (husk[0].getHealth() < 1024f) {
                    for (var p : ps) ctx.assertTrue(p.getItemBySlot(EquipmentSlot.CHEST).isEmpty(), "the stripped armour stays off (actions leave no state)");
                    SoldierGameTests.log("AC-CEREMONY-3-1 PASS hit back an attacker %d ticks after the action", tick - since[0]);
                    husk[0].discard();
                    army.ceremonies(old); java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT);
                    WorldState.save();
                    return true;
                }
                ctx.assertTrue(tick - since[0] < 300, "right after the action the soldiers fight as usual");
                return false;
            } catch (RuntimeException | Error failure) {
                army.ceremonies(old); java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT);
                WorldState.save();
                if (husk[0] != null) husk[0].discard();
                throw failure;
            }
        });
    }

    /**
     * AC-KIT-17②（11-07 作者「补 kit 物品，例如隐身药水」，审计 G1）：士兵、将军、指挥官各领内置默认 kit（不加任何夹具物品），
     * 动作「喷隐身」让三人都真的喷到自己身上隐身（原版效果 + 背包里少一瓶长效喷溅隐身）。改前只有 Wraith 有喷溅隐身，其余人脱了甲仍可见
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_kit_stealth_ranks", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void stealthMarchMakesSoldierGeneralAndCommanderInvisibleWithBuiltinKits(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        TroopFixture[] ranks = {TroopFixture.SOLDIER, TroopFixture.GENERAL, TroopFixture.COMMANDER};
        int[] phase = {0}, since = {0};
        List<String> names = new ArrayList<>();
        Map<String, Integer> before = new HashMap<>();
        java.util.function.Predicate<ItemStack> invis = s -> s.is(Items.SPLASH_POTION)
                && s.getOrDefault(net.minecraft.core.component.DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(Potions.LONG_INVISIBILITY);
        LeaderPanelGameTests.run(ctx, "gt_kit_stealth", (leader, tick) -> {
            try {
                var server = ctx.getLevel().getServer();
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    var at = ctx.absoluteVec(new Vec3(30.5, 1, 30.5));
                    leader.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), 0, 0, false);
                    for (int i = 0; i < ranks.length; i++) {
                        ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(24.5 + i * 4, 1, 25.5)), 0,
                                ranks[i], leader.getUUID(), false), "spawn actual " + ranks[i]);
                        names.add(BotSpawning.lastSpawned);
                    }
                    phase[0] = 1;
                    return false;
                }
                var ps = actors(ctx, names, new ArrayList<>());
                if (ps == null) return false;
                if (phase[0] == 1) {
                    for (int i = 0; i < ps.size(); i++) {
                        // 内置默认本身（存档覆盖 / 别的用例钉的老排版都不算）
                        var kit = Kits.builtinDefault(server, io.github.noncontextual.playerecho.army.TroopFixture.kit(io.github.noncontextual.playerecho.army.LeaderArmy.nullPreset(), ranks[i].key));
                        KitIssue.apply(ps.get(i), kit, null);
                        int n = count(ps.get(i), invis);
                        ctx.assertTrue(n >= 2, ranks[i] + " builtin kit carries at least 2 long splash invisibility, got " + n);
                        before.put(names.get(i), n);
                    }
                    // 每个兵种池各下一单（stance_v3 §5 站得近的合用一瓶：分开下单才是每人用自己 kit 里的那瓶）
                    for (String pool : new String[]{"0s", "0g", "0c"}) ceremony(ctx, leader, "action", "splash", pool);
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                boolean done = true;
                for (int i = 0; i < ps.size(); i++) {
                    var p = ps.get(i);
                    done &= p.hasEffect(MobEffects.INVISIBILITY) && count(p, invis) < before.get(names.get(i));
                }
                if (!done) {
                    if ((tick - since[0]) % 100 == 0) for (int i = 0; i < ps.size(); i++)
                        SoldierGameTests.log("AC-KIT-17 %s invisible=%s splash=%d main=%s", ranks[i], ps.get(i).hasEffect(MobEffects.INVISIBILITY),
                                count(ps.get(i), invis), ps.get(i).getMainHandItem());
                    ctx.assertTrue(tick - since[0] < 900, "every rank splashes itself invisible with its own builtin kit");
                    return false;
                }
                SoldierGameTests.log("AC-KIT-17 PASS soldier/general/commander invisible after %d ticks", tick - since[0]);
                army.ceremonies(old); java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT);
                WorldState.save();
                return true;
            } catch (RuntimeException | Error failure) {
                army.ceremonies(old); java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT);
                WorldState.save();
                throw failure;
            }
        });
    }

    // ---------------- ② 左键一直挥只挥空 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_ceremony_2_air_swing", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void continuousLeftSwingNeverHitsAnEntityInFrontOrAbove(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        String[] oldStance = new String[army.squads.length];
        for (int n = 0; n < oldStance.length; n++) oldStance[n] = army.squads[n].state.stance();
        Runnable restoreStance = () -> { for (int n = 0; n < oldStance.length; n++) army.stance(List.of(army.squads[n]), oldStance[n]); };
        int[] phase = {0}, since = {0}, swings = {0}, settled = {0}, lastSwingTicks = {0}, swungBefore = {0};
        boolean[] wasSwinging = {false};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        List<LivingEntity> around = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_cer2_swing", (leader, tick) -> {
            try {
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(spawn(ctx, leader, 1));
                    phase[0] = 1;
                    return false;
                }
                var ps = actors(ctx, names, units);
                if (ps == null) return false;
                var p = ps.get(0);
                if (phase[0] == 1) {
                    // 等它到阵位站定，再在四周眼高处摆不动的牛：闲置、命令不要走、着地、几乎不动，连续 20 tick（出生后起步前的一瞬闲置不算：
                    // 合并 int3 后整套里这里在 tick 55 就放行，兵随后才走去阵位，200 tick 的观察窗都在赶路，只挥成 1 下）
                    var o = units.get(0).order();
                    boolean arrived = snap(units.get(0)).need == Need.IDLE && o != null && o.dest() != null && !o.move() && p.onGround()
                            && p.getDeltaMovement().horizontalDistance() <= .01;
                    settled[0] = arrived ? settled[0] + 1 : 0;
                    if (settled[0] < 20) return false;
                    p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                    // 闲置不做随机挥手（原仪式里闲置本来就不动手；仪态不管闲置，这里钉住免得把闲置的挥手数进来）
                    units.get(0).habits.profile().override("idle.style", "stand");
                    for (double[] d : new double[][]{{1.3, 0}, {-1.3, 0}, {0, 1.3}, {0, -1.3}}) {
                        var at = ctx.relativeVec(p.position().add(d[0], 0, d[1]));
                        var cow = ctx.spawn(EntityType.COW, at);
                        cow.setNoAi(true);
                        cow.setNoGravity(true);
                        around.add(cow);
                    }
                    ceremony(ctx, leader, "equip", "all", "left", "tap");
                    // 头顶那只尸壳是敌对怪：主动姿态下兵会真去打它，那是交战、不是仪态的挥手（stance_v3 §4「打起来也照设定」，0.9.0 验收日志 need=FIGHT
                    // primary=knockStyle → CLICK）。原仪式 = 不打不还手，v3 里就是交战姿态「停火」（§1「仪式取消」、§6 迁移 on true → 停火，
                    // §4「停火姿态从不交战，所以一直按仪态」）：设停火，挥手就只剩仪态那一下，断言不变
                    var st = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(leader), LeaderDispatcher.Action.of("null", "stance", "ceasefire").at("all"));
                    ctx.assertTrue(st.ok(), "stance ceasefire accepted: " + st.text());
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                // 一下挥手 = 挥手动画开始或重新开始（swingHand 把 handSwingTicks 置 −1）：一直挥每 5 tick 一下，比原版挥手动画（6 tick）短，
                // 动画不落地就接着下一下，只数 handSwinging 的上升沿会把连挥数成 1 下（cerfix 5e3fe617 满速后 swings=2；之前 LOD 降频到每 8 tick 才挥一下）
                boolean swinging = p.swinging;
                if (swinging && (!wasSwinging[0] || p.swingTime < lastSwingTicks[0])) swings[0]++;
                wasSwinging[0] = swinging;
                lastSwingTicks[0] = p.swingTime;
                for (var e : around)
                    ctx.assertTrue(e.isAlive() && e.getHealth() >= e.getMaxHealth() && e.hurtTime == 0, "a posture swing must never hit " + e.getType());
                if (phase[0] == 2) {
                    if (tick - since[0] < 200) return false;
                    ctx.assertTrue(swings[0] >= 1 && swings[0] <= 2, "左键点按 = one press that swings into the air: " + swings[0]);
                    swungBefore[0] = swings[0];
                    // 头顶 2 格放一只不动的尸壳：抬头挥空时准星在它身上，输入层复查后不点
                    var head = ctx.relativeVec(p.getEyePosition().add(0, 1.2, 0));
                    var husk = SoldierGameTests.dummy(ctx, head);
                    husk.setNoGravity(true);
                    around.add(husk);
                    SoldierGameTests.log("AC-CEREMONY-2-2 open-air swings=%d", swings[0]);
                    since[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                ctx.assertTrue(swings[0] == swungBefore[0], "one press only: no further swings");
                if (tick - since[0] < 200) return false;
                SoldierGameTests.log("AC-CEREMONY-2-2 PASS swings=%d entities untouched=%d", swings[0], around.size());
                army.ceremonies(old); java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT); restoreStance.run();
                WorldState.save();
                for (var e : around) e.discard();
                return true;
            } catch (RuntimeException | Error failure) {
                army.ceremonies(old); java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT); restoreStance.run();
                WorldState.save();
                for (var e : around) e.discard();
                throw failure;
            }
        });
    }

    private static Vec3 vec(io.github.noncontextual.playerecho.brain.core.Vec3 v) {
        return new Vec3(v.x(), v.y(), v.z());
    }

    // ---------------- ④ 只勾第 2 队 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_ceremony_2_squad_scope", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void onlyPickedSquadHoldsTheKeyAndBothFightAsTheirStanceSays(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        int[] phase = {0}, since = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        Set<UUID> hitters = new HashSet<>();
        Husk[] husk = {null};
        LeaderPanelGameTests.run(ctx, "gt_cer2_squads", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 1100, "squad scope check must finish (phase " + phase[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(spawn(ctx, leader, 2));
                    phase[0] = 1;
                    return false;
                }
                var ps = actors(ctx, names, units);
                if (ps == null) return false;
                if (phase[0] == 1) {
                    army.move(names.get(0).toLowerCase(Locale.ROOT), 1);
                    army.move(names.get(1).toLowerCase(Locale.ROOT), 2);
                    for (var p : ps) p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                    ceremony(ctx, leader, "equip", "2", "crouch", "hold");
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    if (snap(units.get(1)).ceremony.settings.crouch() != Ceremony.Crouch.HOLD || !ps.get(1).isShiftKeyDown()) {
                        ctx.assertTrue(tick - since[0] < 100, "squad 2 holds the crouch key");
                        return false;
                    }
                    ctx.assertTrue(snap(units.get(0)).ceremony.settings.equals(Ceremony.DEFAULT), "squad 1 is not picked");
                    // 两名兵中间放一个不动的尸壳
                    var mid = ps.get(0).position().add(ps.get(1).position()).scale(.5);
                    var rel = ctx.relativeVec(mid);
                    husk[0] = SoldierGameTests.dummy(ctx, new Vec3(Math.floor(rel.x) + .5, 1, Math.floor(rel.z) + .5));
                    since[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (husk[0].hurtTime > 0 && husk[0].getLastDamageSource() != null && husk[0].getLastDamageSource().getEntity() instanceof ServerPlayer a)
                    hitters.add(a.getUUID());
                ctx.assertTrue(snap(units.get(1)).ceremony.settings.crouch() == Ceremony.Crouch.HOLD && snap(units.get(0)).ceremony.settings.equals(Ceremony.DEFAULT),
                        "scope stays per squad");
                if (tick - since[0] < 200) return false;
                ctx.assertTrue(hitters.contains(ps.get(0).getUUID()), "the squad-1 soldier fights as usual");
                ctx.assertTrue(hitters.contains(ps.get(1).getUUID()), "the squad-2 soldier holds its key and still fights (keys are not an engagement stance)");
                SoldierGameTests.log("AC-CEREMONY-2-4 PASS both fought, squad2 crouched, husk hp=%.0f", husk[0].getHealth());
                army.ceremonies(old); java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT);
                WorldState.save();
                husk[0].discard();
                return true;
            } catch (RuntimeException | Error failure) {
                army.ceremonies(old); java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT);
                WorldState.save();
                if (husk[0] != null) husk[0].discard();
                throw failure;
            }
        });
    }
}
