package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.idle.CeremonyPosture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/**
 * 仪态（stance_v3 §4、§5；原 ceremony_v2 11-07 面板定稿 AC-CEREMONY-2-11 起）：真军队、真命令。设了一直生效、打起来也照设定（作者 11-07），
 * 命令改用 ceremony posture / equip / look（只改写了的项）
 */
public class CeremonyOwnerRulingsGameTests {
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    static Snapshot snap(BotUnit u) {
        return BrainProbe.of(u).legacy("shadow.snap", Snapshot.class);
    }

    static CeremonyPosture posture(BotUnit u) {
        return BrainProbe.of(u).legacy("shadow.ceremonyPosture", CeremonyPosture.class);
    }

    static void ceremony(GameTestHelper ctx, ServerPlayer owner, String... args) {
        var r = LeaderDispatcher.dispatch(LeaderDispatcher.Issuer.of(owner), LeaderDispatcher.Action.of("null", "ceremony", args));
        ctx.assertTrue(r.ok(), "ceremony request accepted: " + r.text());
    }

    /** 出 n 名兵，首领在 (30.5, 1, 30.5)，兵在 x = 22.5 起每 3 格一名 */
    static List<String> spawn(GameTestHelper ctx, ServerPlayer leader, int n) {
        var server = ctx.getLevel().getServer();
        var at = ctx.absoluteVec(new Vec3(30.5, 1, 30.5));
        leader.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), 0, 0, false);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(22.5 + i * 3, 1, 25.5)), 0,
                    TroopFixture.SOLDIER, leader.getUUID(), false), "spawn actual army soldier");
            names.add(BotSpawning.lastSpawned);
        }
        return names;
    }

    /** 兵都到场（age ≥ 3）时按名字取；没到齐为 null */
    static List<ServerPlayer> actors(GameTestHelper ctx, List<String> names, List<BotUnit> units) {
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

    // ---------------- 穿脱甲的随机等待（11-07 第 4 条，AC-CEREMONY-2-11） ----------------

    /**
     * 4 名兵四件铁甲，钉住每兵的 ceremony.seed（101–104）与 armorStart = 10、armorGap = 4，把装备设成盔甲脱：每名兵从看到这一设置到第一件开始的等待
     * = 按种子预言的值（同一式子 CeremonyPosture.jitter，可复现），4 名兵里至少 2 种不同的等待；600 tick 内四件都脱进背包
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ceremony_2_armor_timing", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void armorTakeOffStartsAfterAPerSoldierReproducibleWait(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        int[] phase = {0}, since = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_cer_armor_wait", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 1100, "armor timing must finish (phase " + phase[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(spawn(ctx, leader, 4));
                    phase[0] = 1;
                    return false;
                }
                var ps = actors(ctx, names, units);
                if (ps == null) return false;
                if (phase[0] == 1) {
                    if (tick < 60) return false;
                    for (int i = 0; i < ps.size(); i++) {
                        var p = ps.get(i);
                        p.getInventory().clearContent();
                        p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
                        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
                        var h = units.get(i).habits.profile();
                        h.override("ceremony.seed", 101 + i);
                        h.override("ceremony.armorStart", 10);
                        h.override("ceremony.armorGap", 4);
                    }
                    ceremony(ctx, leader, "equip", "all", "armor", "off", "hands", "normal");
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                boolean done = true;
                Set<Long> waits = new HashSet<>();
                for (int i = 0; i < ps.size(); i++) {
                    var p = ps.get(i);
                    long seen = posture(units.get(i)).armorStartDelay();
                    long want = CeremonyPosture.jitter(10, Rng.seeded((101 + i) ^ CeremonyPosture.ARMOR_SALT));
                    if (seen >= 0) {
                        ctx.assertTrue(seen == want, "soldier " + i + " waits the seed-predicted " + want + " ticks, saw " + seen);
                        waits.add(seen);
                    }
                    for (var slot : ARMOR) done &= p.getItemBySlot(slot).isEmpty();
                    done &= seen >= 0;
                }
                if (!done) {
                    ctx.assertTrue(tick - since[0] < 600, "all armour comes off within 600 ticks");
                    return false;
                }
                ctx.assertTrue(waits.size() >= 2, "soldiers start at different ticks: " + waits);
                SoldierGameTests.log("AC-CEREMONY-2-11 PASS armor start waits=%s done after %d ticks", waits, tick - since[0]);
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

    private static double wrap(double a) {
        return ((a % 360) + 540) % 360 - 180;
    }

    private static void teleportLeader(GameTestHelper ctx, ServerPlayer leader, Vec3 rel, float yaw) {
        var at = ctx.absoluteVec(rel);
        leader.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), yaw, 0, false);
    }

    // ---------------- 视线（11-07 第 5 条，AC-CEREMONY-2-12） ----------------

    /**
     * 1 名兵，首领站定朝 yaw 37：依次设 +X / +Z / −X / −Z / 面朝领袖 / 外朝领袖 / 领袖同向 / +Z 抬头 45° / 只设低头 30°，
     * 每一项 SIGHT_TICKS tick 内转到（水平差 &lt; 8°、俯仰差 &lt; 6°），连续 5 tick 稳住才算
     */
    static final int SIGHT_TICKS = 60;

    @GameTest(environment = "fakesoldiers-gametest:ac_ceremony_2_sight", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void everyYawOptionAndAPitchAngleAreReachedSmoothly(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        List<String[]> steps = new ArrayList<>();
        int[] phase = {0}, since = {0}, step = {0}, stable = {0};
        float[] yawAtStep = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        List<Integer> took = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_cer_sight", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 1300, "sight steps must finish (step " + step[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(spawn(ctx, leader, 1));
                    teleportLeader(ctx, leader, new Vec3(30.5, 1, 30.5), 37);
                    phase[0] = 1;
                    return false;
                }
                var ps = actors(ctx, names, units);
                if (ps == null) return false;
                var p = ps.get(0);
                if (phase[0] == 1) {
                    if (tick < 80) return false;
                    var floor = ctx.absolutePos(new net.minecraft.core.BlockPos(30, 0, 40));
                    for (String f : new String[]{"plus_x", "plus_z", "minus_x", "minus_z", "leader", "away", "same"}) steps.add(new String[]{"facing", f});
                    steps.add(new String[]{"facing", "block", "faceBlock", floor.getX() + "," + floor.getY() + "," + floor.getZ()});
                    steps.add(new String[]{"facing", "player", "facePlayer", leader.getStringUUID(), "facePlayerName", leader.getName().getString()});
                    steps.add(new String[]{"facing", "plus_z", "pitch", "45"});
                    steps.add(new String[]{"facing", "default", "pitch", "-30"});
                    phase[0] = 2;
                    since[0] = -1;
                }
                if (since[0] < 0) {
                    List<String> args = new ArrayList<>(List.of("look", "all"));
                    args.addAll(List.of(steps.get(step[0])));
                    ceremony(ctx, leader, args.toArray(String[]::new));
                    since[0] = tick;
                    stable[0] = 0;
                    yawAtStep[0] = p.getYRot();
                    return false;
                }
                var k = snap(units.get(0)).ceremony.settings;
                double wantYaw, wantPitch = 0;
                Vec3 at = switch (k.facing()) {
                    case LEADER, AWAY, PLAYER -> leader.getEyePosition();
                    case BLOCK -> new Vec3(k.faceBlock().x() + .5, k.faceBlock().y() + .5, k.faceBlock().z() + .5);
                    default -> null;
                };
                if (at != null) {
                    var to = at.subtract(p.getEyePosition());
                    wantYaw = Math.toDegrees(Math.atan2(-to.x, to.z));
                    if (k.facing() == Ceremony.Facing.AWAY) wantYaw += 180;
                    else wantPitch = -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z)));
                } else wantYaw = k.facing() == Ceremony.Facing.DEFAULT ? p.getYRot() : k.facing() == Ceremony.Facing.SAME ? leader.getYRot() : k.facing().fixedYaw();
                if (k.pitch() != Ceremony.NO_PITCH) wantPitch = -k.pitch();
                boolean there = Math.abs(wrap(p.getYRot() - wantYaw)) < 8 && Math.abs(p.getXRot() - wantPitch) < 6;
                stable[0] = there ? stable[0] + 1 : 0;
                if (stable[0] < 5) {
                    ctx.assertTrue(tick - since[0] < SIGHT_TICKS, "step " + String.join(" ", steps.get(step[0])) + " reached within " + SIGHT_TICKS + " ticks: yaw "
                            + p.getYRot() + " want " + wantYaw + ", pitch " + p.getXRot() + " want " + wantPitch);
                    return false;
                }
                int t = tick - since[0] - 4;
                took.add(t);
                // 不瞬转：转过 60° 以上的那几步不是一 tick 到位（视角平滑）
                if (Math.abs(wrap(yawAtStep[0] - wantYaw)) > 60) ctx.assertTrue(t > 1, "a big turn takes more than one tick (no snap): " + String.join(" ", steps.get(step[0])));
                step[0]++;
                since[0] = -1;
                if (step[0] < steps.size()) return false;
                SoldierGameTests.log("AC-CEREMONY-2-12 PASS ticks to reach per step=%s", took);
                army.ceremonies(old);
                WorldState.save();
                return true;
            } catch (RuntimeException | Error failure) {
                army.ceremonies(old);
                WorldState.save();
                throw failure;
            }
        });
    }

    // ---------------- 阵型（11-07 第 6 条，AC-CEREMONY-2-13） ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_ceremony_2_formation", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void eachFormationPutsSoldiersOnLeaderRelativeStations(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        String[] shapes = {"line", "column", "square", "circle"};
        int[] phase = {0}, since = {0}, step = {0}, stable = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        List<Integer> took = new ArrayList<>();
        LeaderPanelGameTests.run(ctx, "gt_cer_formation", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 2300, "formation steps must finish (step " + step[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(spawn(ctx, leader, 4));
                    teleportLeader(ctx, leader, new Vec3(30.5, 1, 30.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var ps = actors(ctx, names, units);
                if (ps == null) return false;
                if (phase[0] == 1) {
                    if (tick < 80) return false;
                    phase[0] = 2;
                    since[0] = -1;
                }
                if (since[0] < 0) {
                    ceremony(ctx, leader, "posture", "all", "formation", shapes[step[0]], "spacing", "2");
                    since[0] = tick;
                    stable[0] = 0;
                    return false;
                }
                var k = army.ceremony(Squad.POOL_SOLDIER);
                boolean all = true;
                Set<Integer> slots = new HashSet<>();
                StringBuilder where = new StringBuilder();
                for (int i = 0; i < ps.size(); i++) {
                    var u = units.get(i);
                    var p = ps.get(i);
                    if (u.ceremonySlot < 0) { all = false; continue; }
                    ctx.assertTrue(u.ceremonyCount == 4, "all four soldiers share one formation group: " + u.ceremonyCount);
                    slots.add(u.ceremonySlot);
                    var off = io.github.noncontextual.playerecho.brain.core.CeremonyFormation.offset(k.formation(), u.ceremonySlot, u.ceremonyCount, k.spacing(), leader.getYRot());
                    var want = leader.position().add(off.x(), 0, off.z());
                    double d = Math.hypot(p.getX() - want.x, p.getZ() - want.z);
                    all &= d < 1.3 && p.onGround();
                    where.append(String.format(Locale.ROOT, " #%d d=%.2f", u.ceremonySlot, d));
                }
                stable[0] = all ? stable[0] + 1 : 0;
                if (stable[0] < 20) {
                    ctx.assertTrue(tick - since[0] < 400, "formation " + shapes[step[0]] + " reached within 400 ticks:" + where);
                    return false;
                }
                ctx.assertTrue(slots.size() == 4, "stations are distinct: " + slots);
                took.add(tick - since[0] - 19);
                step[0]++;
                since[0] = -1;
                if (step[0] < shapes.length) return false;
                SoldierGameTests.log("AC-CEREMONY-2-13 PASS ticks to form line/column/square/circle=%s", took);
                army.ceremonies(old);
                WorldState.save();
                return true;
            } catch (RuntimeException | Error failure) {
                army.ceremonies(old);
                WorldState.save();
                throw failure;
            }
        });
    }

    // ---------------- 跳跃键与蹲键（11-07 面板定稿，AC-CEREMONY-2-14） ----------------

    /** AC-CEREMONY-2-14：长按、点按检查原版按键结果；照常检查仪态交还两个通道。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_ceremony_2_gait_jump", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void jumpAndCrouchKeysDriveTheLegs(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        String[][] steps = {{"jump", "hold"}, {"jump", "default", "crouch", "hold"}, {"crouch", "tap"}, {"jump", "default", "crouch", "default"}};
        int[] phase = {0}, since = {0}, step = {0}, jumps = {0}, down = {0}, up = {0};
        boolean[] ground = {true};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        StringBuilder log = new StringBuilder();
        LeaderPanelGameTests.run(ctx, "gt_cer_keys", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 1300, "key steps must finish (step " + step[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(spawn(ctx, leader, 1));
                    teleportLeader(ctx, leader, new Vec3(30.5, 1, 30.5), 0);
                    phase[0] = 1;
                    return false;
                }
                var ps = actors(ctx, names, units);
                if (ps == null) return false;
                var p = ps.get(0);
                if (phase[0] == 1) {
                    if (tick < 100) return false;
                    units.get(0).habits.profile().override("idle.style", "stand");
                    phase[0] = 2;
                    since[0] = -1;
                }
                String[] st = steps[step[0]];
                if (since[0] < 0) {
                    List<String> args = new ArrayList<>(List.of("posture", "all"));
                    args.addAll(List.of(st));
                    ceremony(ctx, leader, args.toArray(String[]::new));
                    since[0] = tick;
                    jumps[0] = down[0] = up[0] = 0;
                    ground[0] = p.onGround();
                    return false;
                }
                int t = tick - since[0];
                if (ground[0] && !p.onGround() && p.getDeltaMovement().y > 0.2) jumps[0]++;
                ground[0] = p.onGround();
                if (t > 5) {
                    if (p.getLastClientInput().shift()) down[0]++;
                    else up[0]++;
                    if (step[0] == 3) {
                        var brain = BrainProbe.of(units.getFirst());
                        String jump = brain.channelOwner(Channel.JUMP), sneak = brain.channelOwner(Channel.SNEAK);
                        ctx.assertTrue(!"ceremony".equals(jump) && !"ceremony".equals(sneak),
                                "defaults release both posture channels: jump=" + jump + " sneak=" + sneak);
                    }
                }
                if (t < 100) return false;
                String what = String.join(" ", st);
                switch (what) {
                    case "jump hold" -> ctx.assertTrue(jumps[0] >= 3, "跳跃键长按：keeps jumping (" + jumps[0] + ")");
                    case "jump default crouch hold" -> ctx.assertTrue(up[0] == 0 && down[0] > 50, "蹲键长按：sneak held every tick (" + down[0] + "/" + up[0] + ")");
                    case "crouch tap" -> ctx.assertTrue(down[0] > 5 && up[0] > 5, "蹲键点按：keeps tapping (" + down[0] + "/" + up[0] + ")");
                    case "jump default crouch default" -> { }
                    default -> throw new IllegalStateException(what);
                }
                log.append(String.format(Locale.ROOT, " %s[jumps=%d sneak=%d/%d]", what, jumps[0], down[0], up[0]));
                step[0]++;
                since[0] = -1;
                if (step[0] < steps.length) return false;
                SoldierGameTests.log("AC-CEREMONY-2-14 PASS%s", log);
                army.ceremonies(old);
                WorldState.save();
                return true;
            } catch (RuntimeException | Error failure) {
                army.ceremonies(old);
                WorldState.save();
                throw failure;
            }
        });
    }

    // ---------------- 装备行：一键预设 → 脱甲 + 空手行军，开打拔武器、没目标收起、甲一直脱着，设回穿 + 照常穿回去（AC-CEREMONY-4-2） ----------------

    /**
     * 2 名兵四件铁甲、主手铁剑、副手图腾、背包一瓶长效隐身喷溅药，跟随中下「一键预设」：都隐身、四格空、两只手都空（图腾也收，作者「不留」）、首领挪动时照常跟随；
     * 在一名兵旁放尸壳并让它打这名兵：拔武器打（尸壳掉血）；尸壳没了：200 tick 内两只手又空、甲一直没穿回去；装备设回 穿 + 照常：400 tick 内四件甲穿回、副手图腾回来
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ceremony_3_strip_stays", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3000)
    public void presetMarchesStrippedAndEmptyHandedDrawsToFightAndStowsAfter(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        var oldEquips = army.equips.clone();
        int[] phase = {0}, since = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        java.util.Map<java.util.UUID, Vec3> from = new java.util.HashMap<>();
        net.minecraft.world.entity.monster.zombie.Husk[] husk = {null};
        Runnable restore = () -> {
            army.ceremonies(old);
            System.arraycopy(oldEquips, 0, army.equips, 0, army.equips.length);
            WorldState.save();
            if (husk[0] != null) husk[0].discard();
        };
        LeaderPanelGameTests.run(ctx, "gt_cer_equip", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 2900, "equip-row test must finish (phase " + phase[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(spawn(ctx, leader, 2));
                    phase[0] = 1;
                    return false;
                }
                var ps = actors(ctx, names, units);
                if (ps == null) return false;
                java.util.function.Predicate<ServerPlayer> unarmoured = p -> {
                    for (var slot : ARMOR) if (!p.getItemBySlot(slot).isEmpty()) return false;
                    return true;
                };
                if (phase[0] == 1) {
                    if (tick < 60) return false;
                    for (var p : ps) {
                        p.getInventory().clearContent();
                        p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                        p.getInventory().setItem(9, net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.SPLASH_POTION, net.minecraft.world.item.alchemy.Potions.LONG_INVISIBILITY));
                        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
                        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
                        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    }
                    ceremony(ctx, leader, "action", "stealth", "all");
                    ctx.assertTrue(army.equip(Squad.POOL_SOLDIER).equals(Ceremony.Equip.STRIPPED), "预设 sets the squad's 仪态 to 盔甲脱 + 主副手空手");
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    boolean done = true;
                    for (var p : ps)
                        done &= p.hasEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY) && unarmoured.test(p)
                                && p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty() && LeaderArmy.forcedFor(p.getName().getString()) == null;
                    if (!done) {
                        ctx.assertTrue(tick - since[0] < 600, "preset: invisible, unarmoured, both hands empty (totem stowed too)");
                        return false;
                    }
                    for (var p : ps) from.put(p.getUUID(), p.position());
                    var to = leader.position().add(10, 0, 0);
                    leader.teleportTo(ctx.getLevel(), to.x, to.y, to.z, Set.of(), 0, 0, false);
                    since[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                for (var p : ps) ctx.assertTrue(phase[0] >= 7 || unarmoured.test(p), "armour stays off until the squad is set back to 穿 (phase " + phase[0] + ")");
                if (phase[0] == 3) {
                    boolean marched = true;
                    for (var p : ps) {
                        ctx.assertTrue(p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty(), "empty-handed march");
                        marched &= p.position().distanceTo(from.get(p.getUUID())) > 4;
                    }
                    if (!marched) {
                        ctx.assertTrue(tick - since[0] < 400, "they keep following empty-handed");
                        return false;
                    }
                    var rel = ctx.relativeVec(ps.get(0).position().add(1.2, 0, 0));
                    husk[0] = SoldierGameTests.dummy(ctx, new Vec3(rel.x, 1, rel.z));
                    since[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    var p0 = ps.get(0);
                    if ((tick - since[0]) % 10 == 0) p0.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(husk[0]), 1f);
                    ctx.assertTrue(p0.getMainHandItem().isEmpty(), "engaged: the 仪态 holds while fighting, fists only (owner 11-07)");
                    if (husk[0].getHealth() >= 1024f) {
                        ctx.assertTrue(tick - since[0] < 300, "engaged: fights empty-handed");
                        return false;
                    }
                    husk[0].discard();
                    husk[0] = null;
                    since[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                if (phase[0] == 5) {
                    boolean stowed = ps.stream().allMatch(p -> p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty());
                    if (!stowed) {
                        ctx.assertTrue(tick - since[0] < 200, "target gone: both hands still empty");
                        return false;
                    }
                    since[0] = tick;
                    phase[0] = 6;
                    return false;
                }
                if (phase[0] == 6) {
                    if (tick - since[0] < 100) return false;
                    ceremony(ctx, leader, "equip", "all", "armor", "on", "hands", "normal");
                    since[0] = tick;
                    phase[0] = 7;
                    return false;
                }
                boolean back = ps.stream().allMatch(p -> !unarmoured.test(p) && p.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE)
                        && p.getOffhandItem().is(Items.TOTEM_OF_UNDYING));
                if (!back) {
                    ctx.assertTrue(tick - since[0] < 400, "装备 back to 穿 + 照常：armour and the offhand totem come back");
                    return false;
                }
                SoldierGameTests.log("AC-CEREMONY-4-2 PASS stripped + empty-handed march, fought with fists, re-equipped after %d ticks", tick - since[0]);
                restore.run();
                return true;
            } catch (RuntimeException | Error failure) {
                restore.run();
                throw failure;
            }
        });
    }
}
