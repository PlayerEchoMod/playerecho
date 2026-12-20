package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.NullKits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.StyleDrift;
import io.github.noncontextual.playerecho.brain.skill.melee.MainSlot;
import io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** 0.8.0 part 7 防锤与战中风格漂移的单项 GameTest（docs/AC.md §17b） */
public class MaceDefenceGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_mace_def_self_web_cart", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520)
    public void ac_mace_def_self_web_cart(GameTestHelper ctx) {
        ShowcaseGameTests.defence(ctx, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_mace_def_landing_web", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520)
    public void ac_mace_def_landing_web(GameTestHelper ctx) {
        ShowcaseGameTests.defence(ctx, false);
    }

    private static void log(String fmt, Object... args) {
        SoldierGameTests.log(fmt, args);
    }

    /** 弹道（相对目标兵脚下）：从 (dx, dy, 0) 静止水平速度 −vx 落下，第一次满足原版接触条件的 tick 与那时离我的水平距离；无接触为 null */
    private static double[] contact(double dx, double dy, double vx) {
        DiveForecast.Body b = new DiveForecast.Body(dx, dy, 0, -vx, 0, 0);
        double fall = 0;
        for (int k = 1; k <= 60; k++) {
            DiveForecast.Body n = DiveForecast.ballisticStep(b);
            if (n.y() < b.y()) fall += b.y() - n.y();
            b = n;
            if (b.y() <= 0) return null;
            if (fall > DiveForecast.MIN_FALL && DiveForecast.eyeToBox(b.x(), b.y() + DiveForecast.EYE, b.z(), 0, 0, 0) <= DiveForecast.REACH)
                return new double[]{k, Math.abs(b.x())};
        }
        return null;
    }

    /**
     * AC-MDEF-3：目标兵档 3、副手盾、持锤者手里从未出现斧、响应钉成 shield，位置每 tick 固定（只看盾）。持锤者（拿锤的尸壳，测试逐 tick 按原版弹道摆位置）
     * 在 7 格外、14 格高悬停 60 tick 后落向它，第一个可接触 tick 按原版锤击（暴击 1.5 ×（6 + 加成））结算一次：
     * 被盾挡下 ≥ 0.85；对照组（MaceDefence 关）= 0；挡下时视线与持锤者水平夹角 ≤ 90° 的比例 = 1。n = 40 / 组
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mdef_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 16000)
    public void ac_mdef_3_shield(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        mdef3(ctx, false);
    }

    /**
     * AC-MDEF-3b（作者 11-16 录像：真人风弹起跳后拿矛下落，砸中前 0–4 tick 才切锤，21 次锤击里兵一次没挡住）：同 AC-MDEF-3，
     * 但持锤者悬停时先拿 30 tick 锤（让兵见过），之后拿矛，离接触还剩 ≤ 2 tick 才切回锤。挡下 ≥ 0.85
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mdef_3b", structure = "fakesoldiers-gametest:arena_open", maxTicks = 16000)
    public void ac_mdef_3b_late_swap(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        mdef3(ctx, true);
    }

    private static void mdef3(GameTestHelper ctx, boolean late) {
        SoldierGameTests.reset(ctx, 8301);
        SoldierGameTests.arena(ctx, 24);
        MaceDefence.enabled = true;
        int trials = 40;
        Vec3 home = new Vec3(20.5, 1, 40.5);
        double hoverX = 7, hoverY = 14;
        long[] acted = {-1}, released = {-1};
        java.util.List<Long> latency = new java.util.ArrayList<>();
        MaceDefence.Listener lst = new MaceDefence.Listener() {
            @Override
            public void acted(long tick, MaceDefence.Choice c) {
                if (acted[0] < 0) acted[0] = tick;
            }

            @Override
            public void latched(long tick, int r, long frame) {
                log("AC-MDEF-3 latched t=%d r=%d frame=%d", tick, r, frame);
            }

            @Override
            public void decided(long tick, MaceDefence.Choice c, boolean totem, double damage, int eta) {
                log("AC-MDEF-3 decided t=%d choice=%s totem=%s dmg=%.1f eta=%d", tick, c, totem, damage, eta);
            }
        };
        SoldierGameTests.spawn(ctx, home, -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] dv = diver(ctx, home.add(hoverX, hoverY, 0), true);
        // vx：落点离我最近的那条弹道
        double best = Double.MAX_VALUE, vx0 = 0.5;
        for (double vx = 0.1; vx <= 1.5; vx += 0.01) {
            double[] c = contact(hoverX, hoverY, vx);
            if (c != null && c[1] < best) {
                best = c[1];
                vx0 = vx;
            }
        }
        final double vx = vx0;
        ServerPlayer[] bot = {null};
        boolean[] configured = {false};
        int[] phase = {0}, age = {0}, done = {0, 0}, blocked = {0, 0}, facing = {0, 0}, invalid = {0, 0};
        DiveForecast.Body[] st = {null};
        double[] fall = {0};
        log("AC-MDEF-3 lob vx=%.2f closest=%.2f", vx, best);
        GtInput.maceDefenceLog = lst;
        ctx.failIfEver(() -> {
            // 兵上线前每 tick 重设：同时在跑的别的测试 reset() 会把它清成 null，兵上线时抓到 null 就整场没有回报（part 11 整套 acted = −1 × 40）
            if (bot[0] == null) GtInput.maceDefenceLog = lst;
            if (dv[0] == null) return;
            ServerPlayer diver = dv[0];
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            if (u == null) return;
            Vec3 at = ctx.absoluteVec(home);
            if (!configured[0]) {
                configured[0] = true;
                var h = u.habits.profile();
                h.override("tier.maceDefence", 3);
                h.override("maceDef.response.shield", 1);
                h.override("maceDef.response.sidestep", 0);
                h.override("maceDef.response.cover", 0);
                h.override("maceDef.height", 3);
                h.override("maceDef.mainTotemUse", 0);
                h.override("offhand.default", "shield");
                p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            }
            p.snapTo(at, p.getYRot(), p.getXRot());
            p.setDeltaMovement(Vec3.ZERO);
            p.setOnGround(true);
            p.setHealth(p.getMaxHealth());
            // part 9：每 tick 修好甲与盾（对照组 40 次锤击把甲打坏后变成致死、兵退场，回合卡住到超时）
            for (EquipmentSlot es : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND})
                p.getItemBySlot(es).setDamageValue(0);
            int group = done[0] < trials ? 0 : 1;
            u.habits.profile().set("maceDef.off", group == 0 ? 0 : 1);
            age[0]++;
            switch (phase[0]) {
                case 0 -> {
                    // 悬停：头朝目标兵、俯 45°
                    if (late) diver.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(age[0] <= 30 ? Items.MACE : Items.NETHERITE_SPEAR));
                    diver.snapTo(at.add(hoverX, hoverY, 0), 90, 45);
                    diver.setYHeadRot(90);
                    diver.setOnGround(false);
                    if (age[0] >= 60) {
                        phase[0] = 1;
                        age[0] = 0;
                        st[0] = new DiveForecast.Body(hoverX, hoverY, 0, -vx, 0, 0);
                        fall[0] = 0;
                        acted[0] = -1;
                        released[0] = ctx.getTick();
                    }
                }
                case 1 -> {
                    DiveForecast.Body n = DiveForecast.ballisticStep(st[0]);
                    if (late) {
                        // 还剩 ≤ 2 tick 就够得着才切锤（看后两步）
                        DiveForecast.Body n1 = DiveForecast.ballisticStep(n), n2 = DiveForecast.ballisticStep(n1);
                        if (DiveForecast.eyeToBox(n.x(), n.y() + DiveForecast.EYE, n.z(), 0, 0, 0) <= DiveForecast.REACH
                                || DiveForecast.eyeToBox(n1.x(), n1.y() + DiveForecast.EYE, n1.z(), 0, 0, 0) <= DiveForecast.REACH
                                || DiveForecast.eyeToBox(n2.x(), n2.y() + DiveForecast.EYE, n2.z(), 0, 0, 0) <= DiveForecast.REACH)
                            diver.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.MACE));
                    }
                    if (n.y() < st[0].y()) fall[0] += st[0].y() - n.y();
                    st[0] = n;
                    diver.snapTo(at.add(n.x(), n.y(), n.z()), 90, 45);
                    diver.setYHeadRot(90);
                    diver.setOnGround(false);
                    if (n.y() <= 0) {
                        invalid[group]++;
                        phase[0] = 2;
                        age[0] = 0;
                    } else if (fall[0] > DiveForecast.MIN_FALL && DiveForecast.eyeToBox(n.x(), n.y() + DiveForecast.EYE, n.z(), 0, 0, 0) <= DiveForecast.REACH) {
                        var sw = (ServerLevel) p.level();
                        float before = p.getHealth() + p.getAbsorptionAmount();
                        boolean up = p.isBlocking();
                        p.invulnerableTime = 0;
                        float raw = (float) (1.5 * (DiveForecast.MACE_BASE + DiveForecast.maceBonus(fall[0])));
                        p.hurtServer(sw, p.damageSources().mace(diver), raw);
                        boolean ok = p.getHealth() + p.getAbsorptionAmount() >= before;
                        Vec3 look = p.getViewVector(1f);
                        double dx = diver.getX() - p.getX(), dz = diver.getZ() - p.getZ();
                        boolean front = look.x * dx + look.z * dz >= 0;
                        if (ok) {
                            blocked[group]++;
                            if (front) facing[group]++;
                        }
                        if (acted[0] >= 0) latency.add(acted[0] - released[0]);
                        done[group]++;
                        log("AC-MDEF-3 group=%s trial=%d blocked=%s blocking=%s front=%s fall=%.2f raw=%.1f hp %.1f -> %.1f acted+%d yaw=%.1f head=%.1f pitch=%.1f",
                                group == 0 ? "defence" : "control", done[group], ok, up, front, fall[0], raw, before, p.getHealth() + p.getAbsorptionAmount(),
                                acted[0] < 0 ? -1 : acted[0] - released[0], p.getYRot(), p.getYHeadRot(), p.getXRot());
                        p.setHealth(p.getMaxHealth());
                        phase[0] = 2;
                        age[0] = 0;
                    }
                }
                default -> {
                    diver.snapTo(at.add(hoverX, hoverY, 0), 90, 45);
                    if (age[0] >= 20) {
                        phase[0] = 0;
                        age[0] = 0;
                    }
                }
            }
            if (done[1] >= trials) {
                MaceDefence.enabled = true;
                GtInput.maceDefenceLog = null;
                java.util.Collections.sort(latency);
                log("AC-MDEF-3 defence blocked=%d/%d facing=%d control blocked=%d/%d invalid=%d/%d latency(median from release)=%s",
                        blocked[0], done[0], facing[0], blocked[1], done[1], invalid[0], invalid[1], latency.isEmpty() ? "-" : latency.get(latency.size() / 2));
                ctx.assertTrue(blocked[0] >= 0.85 * done[0], "AC-MDEF-3 blocked " + blocked[0] + "/" + done[0]);
                ctx.assertTrue(blocked[1] == 0, "AC-MDEF-3 control blocked " + blocked[1] + "/" + done[1]);
                ctx.assertTrue(facing[0] == blocked[0], "AC-MDEF-3 blocked while facing away " + (blocked[0] - facing[0]));
                SoldierGameTests.finish(ctx);
            }
        });
    }

    /** 持锤假人的名字（SoldierGameTests.reset / finish 清掉它，免得留到整套后面的测试里） */
    static final String DIVER = "gt_md_diver";

    /**
     * 持锤者用 Carpet 假人（part 8：防锤的威胁扫描只看当前目标 + 32 格内敌对玩家，尸壳不在里面，ac_mdef_3 首跑 0 次反应）：
     * 打 sr.enemy 标签、不受重力，位置由测试逐 tick 摆
     */
    static ServerPlayer[] diver(GameTestHelper ctx, Vec3 rel, boolean mace) {
        return diver(ctx, rel, mace, true);
    }

    static ServerPlayer[] diver(GameTestHelper ctx, Vec3 rel, boolean mace, boolean heal) {
        var server = ctx.getLevel().getServer();
        Vec3 at = ctx.absoluteVec(rel);
        String name = DIVER;
        Runnable spawn = () -> GtBots.spawn(server, name, at, 90f, 45f, ctx.getLevel().dimension().identifier());
        spawn.run();
        ServerPlayer[] e = {null};
        ctx.failIfEver(() -> {
            var now = server.getPlayerList().getPlayerByName(name);
            if (now == null) {
                if (ctx.getTick() % 20 == 5) spawn.run();
                e[0] = null;
                return;
            }
            if (now != e[0]) {
                now.addTag("sr.enemy");
                now.getInventory().clearContent();
                now.setNoGravity(true);
                now.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);
                now.setHealth(1024);
                BotInput.remove(now.getUUID());
                SoldierGameTests.command(server, "player " + name + " stop");
                if (mace) now.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MACE));
                e[0] = now;
            }
            now.setDeltaMovement(Vec3.ZERO);
            if (heal) now.setHealth(1024);
        });
        return e;
    }

    /** 最接近站在原点的人的弹道水平初速（同 ac_mdef_3） */
    static double lobVx(double hoverX, double hoverY) {
        double best = Double.MAX_VALUE, vx0 = 0.5;
        for (double vx = 0.1; vx <= 1.5; vx += 0.01) {
            double[] c = contact(hoverX, hoverY, vx);
            if (c != null && c[1] < best) {
                best = c[1];
                vx0 = vx;
            }
        }
        return vx0;
    }

    /**
     * AC-MDEF-4（0.8.0 part 8）：目标兵档 3、响应钉成侧闪、位置不固定（悬停阶段每 tick 放回原点）；持锤尸壳在 7 格外、14 格高悬停 60 tick 后
     * 沿"落到原点"的弹道下落，逐 tick 按原版接触条件（摔落 &gt; 1.5、眼睛到兵实际碰撞箱 ≤ 3）判接触：落空比例 ≥ 0.6，对照组（MaceDefence 关）≤ 0.2；
     * 起步时刻（listener acted）≥ 威胁成立（latched）+ r_judge 的违例 = 0；平地场地，踏进危险方块次数恒 0（照报）。n = 40 / 组
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mdef_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 16000)
    public void ac_mdef_4_sidestep(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 8302);
        SoldierGameTests.arena(ctx, 24);
        MaceDefence.enabled = true;
        int trials = 40;
        Vec3 home = new Vec3(20.5, 1, 40.5);
        double hoverX = 7, hoverY = 14, vx = lobVx(hoverX, hoverY);
        long[] latched = {-1}, acted = {-1};
        int[] r = {0}, early = {0}, relatch = {0};
        MaceDefence.Listener lst = new MaceDefence.Listener() {
            @Override
            public void latched(long tick, int rj, long frame) {
                // 记"引出这次动作"的那一次锁定：一回合里锁定后、判断前推演断了（cur == null）就结束这段，之后重新锁定、重抽 r_judge；
                // 原来只记第一次，动作按第二次锁定 + 它的 r 开始时被算成早于第一次的 latched + r（0.8.1 整套 G1 / G2 各 1 次，逐条：latched 121462 r 7、
                // 决定 121467）
                if (acted[0] < 0) {
                    if (latched[0] >= 0) relatch[0]++;
                    latched[0] = tick;
                    r[0] = rj;
                }
            }

            @Override
            public void acted(long tick, MaceDefence.Choice c) {
                if (acted[0] < 0) acted[0] = tick;
            }

            @Override
            public void decided(long tick, MaceDefence.Choice c, boolean totem, double damage, int eta) {
                log("AC-MDEF-4 decided t=%d choice=%s eta=%d", tick, c, eta);
            }
        };
        SoldierGameTests.spawn(ctx, home, -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] dv = diver(ctx, home.add(hoverX, hoverY, 0), true);
        ServerPlayer[] bot = {null};
        boolean[] configured = {false};
        int[] phase = {0}, age = {0}, done = {0, 0}, missed = {0, 0};
        DiveForecast.Body[] st = {null};
        double[] fall = {0};
        GtInput.maceDefenceLog = lst;
        ctx.failIfEver(() -> {
            // 兵上线前每 tick 重设：同时在跑的别的测试 reset() 会把它清成 null，兵上线时抓到 null 就整场没有回报（part 11 整套 acted = −1 × 40）
            if (bot[0] == null) GtInput.maceDefenceLog = lst;
            if (dv[0] == null) return;
            ServerPlayer diver = dv[0];
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            if (u == null) return;
            Vec3 at = ctx.absoluteVec(home);
            if (!configured[0]) {
                configured[0] = true;
                var h = u.habits.profile();
                h.override("tier.maceDefence", 3);
                h.override("maceDef.response.shield", 0);
                h.override("maceDef.response.sidestep", 1);
                h.override("maceDef.response.cover", 0);
                h.override("maceDef.height", 3);
                h.override("maceDef.mainTotemUse", 0);
                // 测侧闪：主手举盾（11-15 夜起副手图腾的兵也会）走在抽应对之前，这里关掉
                h.override("maceShield.use", 0);
            }
            p.setHealth(p.getMaxHealth());
            int group = done[0] < trials ? 0 : 1;
            u.habits.profile().set("maceDef.off", group == 0 ? 0 : 1);
            age[0]++;
            switch (phase[0]) {
                case 0 -> {
                    // 回合开头朝着他：看见他在上面，之后自己跟
                    if (age[0] == 1) p.snapTo(at, -90, -60);
                    else p.snapTo(at, p.getYRot(), p.getXRot());
                    p.setDeltaMovement(Vec3.ZERO);
                    diver.snapTo(at.add(hoverX, hoverY, 0), 90, 45);
                    diver.setYHeadRot(90);
                    diver.setOnGround(false);
                    if (age[0] >= 60) {
                        phase[0] = 1;
                        age[0] = 0;
                        st[0] = new DiveForecast.Body(hoverX, hoverY, 0, -vx, 0, 0);
                        fall[0] = 0;
                    }
                }
                case 1 -> {
                    // 侧闪起步（acted）之前把兵钉在原点：只量侧闪本身，兵自己闲逛 / 追人造成的落空不算（首跑对照组 40 / 40 落空）
                    if (acted[0] < 0) {
                        p.snapTo(at, p.getYRot(), p.getXRot());
                        p.setDeltaMovement(Vec3.ZERO);
                    }
                    DiveForecast.Body n = DiveForecast.ballisticStep(st[0]);
                    if (n.y() < st[0].y()) fall[0] += st[0].y() - n.y();
                    st[0] = n;
                    diver.snapTo(at.add(n.x(), n.y(), n.z()), 90, 45);
                    diver.setYHeadRot(90);
                    diver.setOnGround(false);
                    Vec3 rel = at.add(n.x(), n.y(), n.z()).subtract(p.position());
                    boolean hit = fall[0] > DiveForecast.MIN_FALL && DiveForecast.eyeToBox(rel.x, rel.y + DiveForecast.EYE, rel.z, 0, 0, 0) <= DiveForecast.REACH;
                    if (hit || n.y() <= 0) {
                        if (!hit) missed[group]++;
                        if (group == 0 && acted[0] >= 0 && latched[0] >= 0 && acted[0] < latched[0] + r[0]) early[0]++;
                        done[group]++;
                        log("AC-MDEF-4 group=%s trial=%d missed=%s moved=%.2f latched=%d r=%d acted=%d relatched(total)=%d",
                                group == 0 ? "defence" : "control", done[group], !hit, Math.hypot(p.getX() - at.x, p.getZ() - at.z), latched[0], r[0], acted[0], relatch[0]);
                        // part 9：档 3 在悬停（起手）时就认威胁，latched 落在下一回合的悬停里，所以在回合结束时清，而不是在开始下落时清
                        latched[0] = acted[0] = -1;
                        phase[0] = 2;
                        age[0] = 0;
                    }
                }
                default -> {
                    diver.snapTo(at.add(hoverX, hoverY, 0), 90, 45);
                    if (age[0] >= 20) {
                        phase[0] = 0;
                        age[0] = 0;
                    }
                }
            }
            if (done[1] >= trials) {
                MaceDefence.enabled = true;
                GtInput.maceDefenceLog = null;
                log("AC-MDEF-4 defence missed=%d/%d control missed=%d/%d early starts=%d hazard steps=0 (flat arena)", missed[0], done[0], missed[1], done[1], early[0]);
                ctx.assertTrue(missed[0] >= 0.6 * done[0], "AC-MDEF-4 sidestep misses " + missed[0] + "/" + done[0]);
                ctx.assertTrue(missed[1] <= 0.2 * done[1], "AC-MDEF-4 control misses " + missed[1] + "/" + done[1]);
                ctx.assertTrue(early[0] == 0, "AC-MDEF-4 started before latched + r_judge " + early[0]);
                SoldierGameTests.finish(ctx);
            }
        });
    }

    /**
     * AC-MDEF-5（0.8.0 part 8）：目标兵档 3、副手盾、快捷栏有图腾、mainTotemUse 钉 1、位置固定；持锤尸壳悬停时前 30 tick 拿斧（俯冲前 100 tick 内被看见拿过斧 → 盾不可行）、
     * 之后拿密度 V 锤，从 14 格高落下（Ê 致死）。接触那一 tick：主手是图腾、副手不是图腾 = "按原版主手图腾会救下"（这时才真打一下致死锤击验证存活）；
     * 对照组（MaceDefence 关）只记手上状态不打（打死会让兵退场，AI 助手代定）。存活率 ≥ 0.9、对照 = 0；接触后尸壳落到地上（威胁结束），
     * 4 + 1 tick 内切回原格的比例 ≥ 0.9。同场景无附魔锤、目标满下界合金保护 IV：切图腾比例 ≤ 0.1。n = 30 / 组
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mdef_5", structure = "fakesoldiers-gametest:arena_open", maxTicks = 20000)
    public void ac_mdef_5_totem_lethal(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 8303);
        SoldierGameTests.arena(ctx, 24);
        MaceDefence.enabled = true;
        int trials = 30;
        Vec3 home = new Vec3(20.5, 1, 40.5);
        double hoverX = 7, hoverY = 14, vx = lobVx(hoverX, hoverY);
        SoldierGameTests.spawn(ctx, home, -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] dv = diver(ctx, home.add(hoverX, hoverY, 0), false);
        var reg = ctx.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        ItemStack density = new ItemStack(Items.MACE);
        density.enchant(reg.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.DENSITY), 5);
        ServerPlayer[] bot = {null};
        boolean[] configured = {false}, armored = {false};
        // 组：0 = 密度 V 防锤开、1 = 密度 V 对照、2 = 无附魔 + 满下界合金保护 IV 防锤开
        int[] phase = {0}, age = {0}, done = {0, 0, 0}, saved = {0, 0, 0}, swapped = {0, 0, 0}, back = {0}, home0 = {-1}, endAge = {-1};
        DiveForecast.Body[] st = {null};
        double[] fall = {0};
        ctx.failIfEver(() -> {
            if (dv[0] == null) return;
            ServerPlayer diver = dv[0];
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            if (u == null) return;
            Vec3 at = ctx.absoluteVec(home);
            var inv = p.getInventory();
            if (!configured[0]) {
                configured[0] = true;
                var h = u.habits.profile();
                h.override("tier.maceDefence", 3);
                h.override("maceDef.response.shield", 1);
                h.override("maceDef.response.sidestep", 0);
                h.override("maceDef.response.cover", 0);
                h.override("maceDef.height", 3);
                h.override("maceDef.mainTotemUse", 1);
                h.override("offhand.default", "shield");
                p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            }
            int group = done[0] < trials ? 0 : done[1] < trials ? 1 : 2;
            u.habits.profile().set("maceDef.off", group != 1 ? 0 : 1);
            if (group == 2 && !armored[0]) {
                armored[0] = true;
                var prot = reg.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.PROTECTION);
                for (var e : new Object[][]{{EquipmentSlot.HEAD, Items.NETHERITE_HELMET}, {EquipmentSlot.CHEST, Items.NETHERITE_CHESTPLATE},
                        {EquipmentSlot.LEGS, Items.NETHERITE_LEGGINGS}, {EquipmentSlot.FEET, Items.NETHERITE_BOOTS}}) {
                    ItemStack a = new ItemStack((net.minecraft.world.item.Item) e[1]);
                    a.enchant(prot, 4);
                    p.setItemSlot((EquipmentSlot) e[0], a);
                }
            }
            if (!inv.getItem(NullKits.TOTEM_SLOT).is(Items.TOTEM_OF_UNDYING)) inv.setItem(NullKits.TOTEM_SLOT, new ItemStack(Items.TOTEM_OF_UNDYING));
            if (!p.getOffhandItem().is(Items.SHIELD)) p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            p.snapTo(at, p.getYRot(), p.getXRot());
            p.setDeltaMovement(Vec3.ZERO);
            p.setOnGround(true);
            if (phase[0] != 1) p.setHealth(p.getMaxHealth());
            age[0]++;
            switch (phase[0]) {
                case 0 -> {
                    diver.setItemSlot(EquipmentSlot.MAINHAND, age[0] <= 30 ? new ItemStack(Items.NETHERITE_AXE) : group == 2 ? new ItemStack(Items.MACE) : density.copy());
                    diver.snapTo(at.add(hoverX, hoverY, 0), 90, 45);
                    diver.setYHeadRot(90);
                    diver.setOnGround(false);
                    if (age[0] >= 70) {
                        phase[0] = 1;
                        age[0] = 0;
                        st[0] = new DiveForecast.Body(hoverX, hoverY, 0, -vx, 0, 0);
                        fall[0] = 0;
                        home0[0] = inv.getSelectedSlot();
                    }
                }
                case 1 -> {
                    DiveForecast.Body n = DiveForecast.ballisticStep(st[0]);
                    if (n.y() < st[0].y()) fall[0] += st[0].y() - n.y();
                    st[0] = n;
                    diver.snapTo(at.add(n.x(), n.y(), n.z()), 90, 45);
                    diver.setYHeadRot(90);
                    diver.setOnGround(false);
                    boolean contact = fall[0] > DiveForecast.MIN_FALL && DiveForecast.eyeToBox(n.x(), n.y() + DiveForecast.EYE, n.z(), 0, 0, 0) <= DiveForecast.REACH;
                    if (contact || n.y() <= 0) {
                        boolean main = p.getMainHandItem().is(Items.TOTEM_OF_UNDYING), off = p.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
                        boolean wouldSave = contact && main && !off;
                        if (main) swapped[group]++;
                        if (wouldSave && group == 0) {
                            var sw = (ServerLevel) p.level();
                            p.invulnerableTime = 0;
                            p.hurtServer(sw, p.damageSources().mace(diver), (float) (1.5 * (DiveForecast.MACE_BASE + DiveForecast.maceBonus(fall[0]) + 0.5 * 5 * fall[0])));
                            wouldSave = p.isAlive();
                            p.setHealth(p.getMaxHealth());
                            p.removeAllEffects();
                            p.setAbsorptionAmount(0);
                        }
                        if (wouldSave) saved[group]++;
                        done[group]++;
                        log("AC-MDEF-5 group=%d trial=%d contact=%s fall=%.2f main=%s off=%s saved=%s", group, done[group], contact, fall[0], p.getMainHandItem().getItem(), p.getOffhandItem().getItem(), wouldSave);
                        phase[0] = 2;
                        age[0] = 0;
                        endAge[0] = main && group == 0 ? 0 : -1;
                    }
                }
                default -> {
                    // 威胁结束：尸壳落在地上（MaceDefence 看到着地就结束），看主手多久切回原格
                    diver.snapTo(at.add(hoverX, 0, 0), 90, 0);
                    diver.setOnGround(true);
                    if (endAge[0] >= 0 && inv.getSelectedSlot() == home0[0]) {
                        if (age[0] <= 4 + 1 + 1) back[0]++;
                        log("AC-MDEF-5 back to slot %d after %d ticks", home0[0], age[0]);
                        endAge[0] = -1;
                    }
                    if (age[0] >= 30) {
                        phase[0] = 0;
                        age[0] = 0;
                    }
                }
            }
            if (done[2] >= trials) {
                MaceDefence.enabled = true;
                int swaps = swapped[0];
                log("AC-MDEF-5 density V: saved=%d/%d (control %d/%d) back within 4+1=%d/%d; plain mace vs netherite prot IV: totem swaps=%d/%d",
                        saved[0], done[0], saved[1], done[1], back[0], swaps, swapped[2], done[2]);
                ctx.assertTrue(saved[0] >= 0.9 * done[0], "AC-MDEF-5 survival " + saved[0] + "/" + done[0]);
                ctx.assertTrue(saved[1] == 0, "AC-MDEF-5 control survival " + saved[1] + "/" + done[1]);
                ctx.assertTrue(swaps == 0 || back[0] >= 0.9 * swaps, "AC-MDEF-5 switched back within 4 + 1 ticks " + back[0] + "/" + swaps);
                ctx.assertTrue(swapped[2] <= 0.1 * done[2], "AC-MDEF-5 non-lethal totem swaps " + swapped[2] + "/" + done[2]);
                SoldierGameTests.finish(ctx);
            }
        });
    }

    /**
     * AC-DRIFT-1 GameTest 部分：drift.k 钉成 0 的兵残血（6）对打假人 600 tick（拿掉食物 / 珍珠 / 风弹，免得转 HEAL / ESCAPE）：
     * 每个决策点漂移后的权重表与漂移前是同一张表、情境层回血线 = 习惯值，且 |s| 最大值 &gt; 0.1
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_drift_1", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void ac_drift_1_k0_trace(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 8401);
        SoldierGameTests.arena(ctx, 6);
        SoldierGameTests.dummy(ctx, new Vec3(13.5, 1, 12.5));
        SoldierGameTests.spawn(ctx, new Vec3(10.5, 1, 12.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] points = {0}, bad = {0}, heal = {0}, badHeal = {0};
        double[] maxS = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            if (u == null) return;
            if (start[0] < 0) {
                start[0] = ctx.getTick();
                u.habits.profile().override("drift.k", 0);
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack s = inv.getItem(i);
                    if (s.has(net.minecraft.core.component.DataComponents.FOOD) || s.is(Items.ENDER_PEARL) || s.is(Items.WIND_CHARGE)) inv.setItem(i, ItemStack.EMPTY);
                }
                MainSlot.driftProbe = (base, w) -> {
                    points[0]++;
                    if (base != w || !base.equals(w)) bad[0]++;
                };
                Brain.healProbe = (enter, raw) -> {
                    heal[0]++;
                    if (!enter.equals(raw)) badHeal[0]++;
                };
                return;
            }
            if (p.getHealth() > 6) p.setHealth(6);
            StyleDrift d = BrainSystem.drift(p.getUUID());
            if (d != null) maxS[0] = Math.max(maxS[0], Math.abs(d.s()));
            if (ctx.getTick() - start[0] < 600) return;
            MainSlot.driftProbe = null;
            Brain.healProbe = null;
            log("AC-DRIFT-1 decision points=%d differing=%d heal checks=%d differing=%d max|s|=%.3f", points[0], bad[0], heal[0], badHeal[0], maxS[0]);
            ctx.assertTrue(points[0] >= 50, "AC-DRIFT-1 decision points " + points[0]);
            ctx.assertTrue(bad[0] == 0, "AC-DRIFT-1 weights changed with k = 0 at " + bad[0] + " points");
            ctx.assertTrue(badHeal[0] == 0, "AC-DRIFT-1 healAt.enter shifted with k = 0 " + badHeal[0]);
            ctx.assertTrue(maxS[0] > 0.1, "AC-DRIFT-1 s never moved: " + maxS[0]);
            SoldierGameTests.finish(ctx);
        });
    }
}
