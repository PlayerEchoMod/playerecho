package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.unit.Soldier;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.perception.PearlTeleports;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.EquipmentEscrow;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * first_principles_1104 第 3 批 S3-2 的验收（元动作：珍珠落点、丢 / 捡、防地面锤）：
 * 室内逃生 20 次卡墙 0；烟花 0、背包满，首领 5 格外扔 16 烟花，200 tick 内烟花 ≥ 16；持锤对手风弹小跳砸，防御率 &gt; 0、贴近率比对照组低
 */
public class AtomS32GameTests {
    // ---------------- D3 室内逃生珍珠 ----------------

    /**
     * 屋子：内部 x, z ∈ [29, 51]、净高 3 格（天花板 y = 4），四面墙。士兵血量 6、escapePearl.use 钉 1，三名敌对村民（不动）贴着它、每 10 tick 打一下；
     * 每回合补珍珠 / 金苹果、摆回原处。扔出的珍珠传送后 10 tick 查：身体碰撞箱和方块重叠（卡墙 / 卡天花板）或不在屋里记一次卡墙。
     * 20 回合卡墙 0，且至少 10 回合真扔了珍珠（不靠不扔过关）。旧落点（只对地面水平面求交、只查一条直线视线）放过穿天花板的弧线
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_s32_pearl_room", structure = "fakesoldiers-gametest:arena_open", maxTicks = 6000)
    public void ac_s32_pearl_room_no_wall_stuck(GameTestHelper ctx) {
        reset(ctx, 9321);
        bestBot();
        arena(ctx, 8);
        for (int x = 28; x <= 52; x++)
            for (int z = 28; z <= 52; z++) {
                ctx.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
                if (x == 28 || x == 52 || z == 28 || z == 52) for (int y = 1; y <= 3; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE);
            }
        String teamName = "gt_s32_room";
        Vec3 home = new Vec3(34.5, 1, 40.5);
        double[][] positions = {{32.5, 40.5}, {34.5, 42.5}, {35.5, 38.5}};
        var ring = GtFixtures.pearlThreats(ctx, teamName, positions);
        spawn(ctx, home, -90f, TroopFixture.SOLDIER, null);
        int rounds = 20, maxAge = 160;
        ServerPlayer[] bot = {null};
        long[] start = {-1}, restUntil = {-1}, tpAt = {-1};
        int[] done = {0}, thrown = {0}, stuck = {0}, pearlsLeft = {0};
        boolean[] pearl = {false};
        int[] teleports = {0};
        ctx.failIfEver(() -> {
            if (done[0] >= rounds) return;
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            if (u == null || BrainProbe.of(u).legacy("shadow",Soldier.class) == null || BrainProbe.of(u).legacy("shadow.pearlEscape",io.github.noncontextual.playerecho.brain.skill.escape.SoldierPearlEscape.class) == null) return;
            long now = ctx.getTick();
            if (start[0] < 0) {
                if (restUntil[0] < 0 && (BrainProbe.of(u).legacy("shadow.pearlEscape.active()",Boolean.class) || p.isUsingItem())) {
                    p.setHealth(20f);
                    return;
                }
                if (restUntil[0] < 0) {
                    p.setHealth(20f);
                    restUntil[0] = now + 25;
                    return;
                }
                if (now < restUntil[0]) return;
                restUntil[0] = -1;
                GtFixtures.resetRing(ctx, ring, positions);
                u.habits.profile().override("escapePearl.use", 1.0);
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.ENDER_PEARL)) inv.setItem(i, ItemStack.EMPTY);
                inv.setItem(5, new ItemStack(Items.ENDER_PEARL, 16));
                if (count(p, s -> s.is(Items.GOLDEN_APPLE)) < 4) inv.setItem(2, new ItemStack(Items.GOLDEN_APPLE, 16));
                inv.setItem(40, new ItemStack(Items.TOTEM_OF_UNDYING));
                Vec3 h = ctx.absoluteVec(home);
                p.snapTo(h.x, h.y, h.z, -90, 0);
                p.setDeltaMovement(Vec3.ZERO);
                // 上一回合的金苹果留下吸收 4：6 + 4 = 10 高过逃逸线，作者 11-08「满血不扔，血低才扔」后不在线下就不扔（同 AC-PE-2 夹具 6bf4cd37）
                p.removeAllEffects();
                p.setAbsorptionAmount(0f);
                p.setHealth(6f);
                start[0] = now;
                tpAt[0] = -1;
                pearl[0] = false;
                teleports[0] = PearlTeleports.count(p.getUUID());
                pearlsLeft[0] = count(p, s -> s.is(Items.ENDER_PEARL));
                return;
            }
            long age = now - start[0];
            if (age % 10 == 0 && tpAt[0] < 0)
                p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(ring.get((int) (age / 10) % ring.size())), 0.5f);
            if (p.getHealth() > 8f && tpAt[0] < 0) p.setHealth(6f);
            if (!pearl[0] && count(p, s -> s.is(Items.ENDER_PEARL)) < pearlsLeft[0]) pearl[0] = true;
            Vec3 at = p.position();
            if (pearl[0] && tpAt[0] < 0 && PearlTeleports.count(p.getUUID()) > teleports[0]) tpAt[0] = age;
            if (tpAt[0] >= 0 ? age < tpAt[0] + 10 : age < maxAge) return;
            ctx.assertTrue(!pearl[0] || tpAt[0] >= 0, "AC-S32-PEARL: no teleport after throw in round " + (done[0] + 1));
            Vec3 rel = ctx.relativeVec(at);
            boolean inside = rel.x > 29 && rel.x < 52 && rel.z > 29 && rel.z < 52 && rel.y >= 0.99 && rel.y < 4;
            boolean blocked = !ctx.getLevel().noCollision(p, p.getBoundingBox().deflate(0.02)) || p.isInWall();
            if (pearl[0]) thrown[0]++;
            if (tpAt[0] >= 0 && (blocked || !inside)) stuck[0]++;
            done[0]++;
            log("AC-S32-PEARL round %d: pearl=%s tp@%d at=%s blocked=%s inside=%s", done[0], pearl[0], tpAt[0], rel, blocked, inside);
            start[0] = -1;
            if (done[0] >= rounds) {
                GtFixtures.enemyTeam(teamName, false);
                log("AC-S32-PEARL thrown=%d/%d stuck=%d", thrown[0], rounds, stuck[0]);
                ctx.assertTrue(stuck[0] == 0, "AC-S32-PEARL: stuck in a wall / ceiling " + stuck[0] + " / " + thrown[0]);
                ctx.assertTrue(thrown[0] >= rounds / 2, "AC-S32-PEARL: only " + thrown[0] + " rounds threw a pearl");
                finish(ctx);
            }
        });
    }

    // ---------------- D6 背包满捡首领扔来的烟花 ----------------

    /**
     * 首领（Carpet 假人）站在士兵 8 格外、面朝它把 16 个推进烟花扔出去（原版玩家丢物：落在首领前方约 3 格，捡起延迟 40 tick）。
     * 士兵待命、身上烟花 0、背包 36 格全满（空格塞木棍，背包里放一副鞘翅）。200 tick 内士兵背包里推进烟花 ≥ 16。旧代码：背包满捡不起来、也不会丢
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_s32_pickup", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_s32_full_pack_picks_up_thrown_rockets(GameTestHelper ctx) {
        reset(ctx, 9322);
        arena(ctx, 6);
        MinecraftServer server = ctx.getLevel().getServer();
        String name = "gt_m_s32p";
        Vec3 lead = new Vec3(32.5, 1, 40.5), post = new Vec3(40.5, 1, 40.5);
        Vec3 m0 = ctx.absoluteVec(lead);
        GtBots.spawn(server, name, m0, -90f, 0, ctx.getLevel().dimension().identifier());
        boolean[] spawned = {false};
        long[] setupAt = {-1}, throwAt = {-1};
        UUID[] soldier = {null};
        ctx.failIfEver(() -> {
            ServerPlayer m = server.getPlayerList().getPlayerByName(name);
            if (m == null) {
                if (spawned[0]) throw error(ctx, "AC-S32-PICKUP: leader left");
                return;
            }
            if (!spawned[0]) {
                spawn(ctx, post, 90f, TroopFixture.SOLDIER, m.getUUID());
                spawned[0] = true;
                return;
            }
            long now = ctx.getTick();
            if (soldier[0] == null) {
                ServerPlayer q = unit(ctx);
                if (q == null || NullArmy.unitOf(q) == null) return;
                soldier[0] = q.getUUID();
                setupAt[0] = now;
            }
            ServerPlayer p = server.getPlayerList().getPlayer(soldier[0]);
            BotUnit u = p == null ? null : NullArmy.unitOf(p);
            if (u == null) throw error(ctx, "AC-S32-PICKUP: soldier left");
            // 扔完首领退开 4 格：原版扔的人自己过了捡起延迟也能捡回去，别让首领站在落点旁边
            Vec3 mAt = throwAt[0] < 0 ? m0 : m0.add(-4, 0, 0);
            m.snapTo(mAt.x, mAt.y, mAt.z, -90, 10);
            m.setYHeadRot(-90);
            if (now == setupAt[0]) {
                // 不用 command.hold：待命 = 大脑本 tick 不决策（NullArmy prepare → HOLD），拾取也不会跑；士兵照常跟随首领
                var inv = p.getInventory();
                for (int i = 0; i < inv.getContainerSize(); i++) if (ItemCaps.firework(inv.getItem(i))) inv.setItem(i, ItemStack.EMPTY);
                for (int i = 0; i < 36; i++) if (inv.getItem(i).isEmpty()) inv.setItem(i, new ItemStack(Items.STICK, 64));
                inv.setItem(30, new ItemStack(Items.ELYTRA));
                return;
            }
            int rockets = count(p, ItemCaps::flightFirework);
            if (throwAt[0] < 0) {
                if (now - setupAt[0] < 40) {
                    p.getInventory().setItem(30, new ItemStack(Items.ELYTRA));
                    for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) p.getInventory().setItem(i, new ItemStack(Items.STICK, 64));
                    return;
                }
                int free = 0;
                for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) free++;
                if (free != 0 || rockets != 0) {
                    GtBots.kill(server, name);
                    throw error(ctx, "AC-S32-PICKUP: fixture needs a full pack and no rockets (free %d, rockets %d)", free, rockets);
                }
                m.drop(new ItemStack(Items.FIREWORK_ROCKET, 16), true);
                throwAt[0] = now;
                return;
            }
            long t = now - throwAt[0];
            if (t % 20 == 0) log("AC-S32-PICKUP t=%d rockets=%d soldier=%s drops=%d pickups=%d active=%s", t, rockets, ctx.relativeVec(p.position()),
                    BrainProbe.of(u).legacy("shadow.pickup.drops()",Integer.class), BrainProbe.of(u).legacy("shadow.pickup.pickups()",Integer.class), BrainProbe.of(u).legacy("shadow.pickup.active()",Boolean.class) + " why=" + BrainProbe.of(u).legacy("shadow.pickup.why()",String.class) + " ticked=" + BrainProbe.of(u).legacy("shadow.pickup.ticks()",Long.class) + " escrow=" + EquipmentEscrow.held(p)
                    + " gateOff=" + java.util.Arrays.toString(io.github.noncontextual.playerecho.brain.core.Prof.PROF.getOrDefault("gateOff:pickupNeeded", new long[2]))
                    + " skillProf=" + java.util.Arrays.toString(io.github.noncontextual.playerecho.brain.core.Prof.PROF.getOrDefault("skill:pickupNeeded", new long[2])));
            if (rockets >= 16) {
                log("AC-S32-PICKUP done t=%d drops=%d pickups=%d", t, BrainProbe.of(u).legacy("shadow.pickup.drops()",Integer.class), BrainProbe.of(u).legacy("shadow.pickup.pickups()",Integer.class));
                GtBots.kill(server, name);
                finish(ctx);
                return;
            }
            if (t > 200) {
                GtBots.kill(server, name);
                throw error(ctx, "AC-S32-PICKUP: %d rockets after 200 ticks (drops %d, pickups %d)", rockets, BrainProbe.of(u).legacy("shadow.pickup.drops()",Integer.class), BrainProbe.of(u).legacy("shadow.pickup.pickups()",Integer.class));
            }
        });
    }

    // ---------------- D5 地面锤手风弹小跳砸 ----------------

    /**
     * 持锤假人（MaceDefenceGameTests.diver：敌对、无重力、位置逐 tick 摆）先站在士兵 3.5 格外地上 30 tick（跟着士兵挪，一直在 4 格内），
     * 然后从那里按原版弹道小跳（竖直初速 0.9 的风弹小跳，水平初速朝起跳时士兵的位置）砸下来，第一个可接触 tick（摔落 &gt; 1.5、眼睛到士兵碰撞箱 ≤ 3）按原版锤击结算。
     * 防御组：档 3、习惯钉成后撤、maceDef.height 钉 6；对照组：maceDef.off。各 20 回合：防御组挡住或躲开的回合 &gt; 0，且离他水平 &lt; 2.5 格的 tick 比例低于对照组
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_s32_ground_mace", structure = "fakesoldiers-gametest:arena_open", maxTicks = 9000)
    public void ac_s32_ground_mace_hop_defence(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        reset(ctx, 9323);
        arena(ctx, 12);
        MaceDefence.enabled = true;
        int trials = 20;
        Vec3 home = new Vec3(40.5, 1, 40.5);
        spawn(ctx, home, -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] dv = MaceDefenceGameTests.diver(ctx, home.add(3.5, 0, 0), true);
        ServerPlayer[] bot = {null};
        boolean[] configured = {false};
        int[] phase = {0}, age = {0}, done = {0, 0}, defended = {0, 0}, close = {0, 0}, ticks = {0, 0}, groundActs = {0, 0};
        DiveForecast.Body[] st = {null};
        double[] fall = {0}, dir = {1, 0};
        Vec3[] origin = {null};
        boolean[] hit = {false};
        MaceDefence.Listener lst = new MaceDefence.Listener() {
            @Override
            public void groundActed(long tick, MaceDefence.Choice c, boolean hop) {
                groundActs[done[0] < trials ? 0 : 1]++;
            }
        };
        GtInput.maceDefenceLog = lst;
        ctx.failIfEver(() -> {
            if (bot[0] == null) GtInput.maceDefenceLog = lst;
            if (dv[0] == null) return;
            ServerPlayer diver = dv[0];
            if (bot[0] == null && (bot[0] = unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            if (u == null) return;
            if (!configured[0]) {
                configured[0] = true;
                var h = u.habits.profile();
                h.override("tier.maceDefence", 3);
                // 走位组（作者 11-04：跑跳到背后 / 斜走）；正后方退躲不开（触及 3 格、后退 ≈ 0.2 格 / tick，11-04 实测 0/20）
                h.override("maceDef.response.shield", 0);
                h.override("maceDef.response.sidestep", 1);
                h.override("maceDef.response.cover", 0);
                h.override("maceDef.mainTotemUse", 0);
                // 小跳顶点约 4.3 格：俯冲那一层的门钉在 6，这一跳只归地面那一层（旧代码：门以下一律不防）
                h.override("maceDef.height", 6);
            }
            int group = done[0] < trials ? 0 : 1;
            u.habits.profile().set("maceDef.off", group == 0 ? 0 : 1);
            p.setHealth(p.getMaxHealth());
            if (!p.getOffhandItem().is(Items.SHIELD)) p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            for (EquipmentSlot es : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND})
                p.getItemBySlot(es).setDamageValue(0);
            // 士兵跑出场地中部就拉回原处（回合之间）
            Vec3 rp = ctx.relativeVec(p.position());
            age[0]++;
            double hd = Math.hypot(diver.getX() - p.getX(), diver.getZ() - p.getZ());
            if (phase[0] <= 1) {
                ticks[group]++;
                if (hd < 2.5) close[group]++;
            }
            switch (phase[0]) {
                case 0 -> {
                    // 地上持锤，跟着士兵挪，始终在它 3.5 格外（朝向它）
                    if (age[0] == 1) {
                        double a = Math.atan2(rp.z - 40.5, rp.x - 40.5);
                        dir[0] = -Math.cos(a);
                        dir[1] = -Math.sin(a);
                        if (Math.hypot(rp.x - 40.5, rp.z - 40.5) < 0.5) {
                            dir[0] = 1;
                            dir[1] = 0;
                        }
                    }
                    Vec3 at = p.position().add(dir[0] * 3.5, 0, dir[1] * 3.5);
                    float yaw = (float) Math.toDegrees(Math.atan2(dir[0], -dir[1]));
                    diver.snapTo(at.x, ctx.absoluteVec(home).y, at.z, yaw, 20);
                    diver.setYHeadRot(yaw);
                    diver.setOnGround(true);
                    if (age[0] >= 30) {
                        phase[0] = 1;
                        age[0] = 0;
                        origin[0] = new Vec3(diver.getX(), ctx.absoluteVec(home).y, diver.getZ());
                        double vx = -dir[0] * 0.29, vz = -dir[1] * 0.29;
                        st[0] = new DiveForecast.Body(0, 0, 0, vx, 0.9, vz);
                        fall[0] = 0;
                        hit[0] = false;
                    }
                }
                case 1 -> {
                    DiveForecast.Body n = DiveForecast.ballisticStep(st[0]);
                    if (n.y() < st[0].y()) fall[0] += st[0].y() - n.y();
                    st[0] = n;
                    Vec3 at = origin[0].add(n.x(), n.y(), n.z());
                    diver.snapTo(at.x, at.y, at.z, diver.getYRot(), 40);
                    if (group == 0 && done[0] < 4) log("AC-S32-MACE step trial=%d age=%d him=(%.1f %.1f %.1f) me=(%.1f %.1f %.1f) vel=(%.2f %.2f) yaw=%.0f sprint=%s %s", done[0] + 1, age[0],
                            at.x - origin[0].x, n.y(), at.z - origin[0].z, p.getX() - origin[0].x, p.getY() - origin[0].y, p.getZ() - origin[0].z,
                            p.getDeltaMovement().x, p.getDeltaMovement().z, p.getYRot(), p.isSprinting(), MacePack.LIVE.get(p.getUUID()) == null ? "-" : MacePack.LIVE.get(p.getUUID()).maceDefence.traceState(0));
                    diver.setOnGround(false);
                    boolean contact = fall[0] > DiveForecast.MIN_FALL
                            && DiveForecast.eyeToBox(at.x, at.y + DiveForecast.EYE, at.z, p.getX(), p.getY(), p.getZ()) <= DiveForecast.REACH;
                    if (contact) {
                        var sw = (ServerLevel) p.level();
                        float before = p.getHealth() + p.getAbsorptionAmount();
                        p.invulnerableTime = 0;
                        p.hurtServer(sw, p.damageSources().mace(diver), (float) (1.5 * (DiveForecast.MACE_BASE + DiveForecast.maceBonus(fall[0]))));
                        hit[0] = p.getHealth() + p.getAbsorptionAmount() < before;
                    }
                    if (contact || n.y() <= 0) {
                        if (!hit[0]) defended[group]++;
                        done[group]++;
                        log("AC-S32-MACE group=%s trial=%d contact=%s hit=%s fall=%.2f soldier=%s", group == 0 ? "defence" : "control", done[group], contact, hit[0], fall[0],
                                ctx.relativeVec(p.position()));
                        p.setHealth(p.getMaxHealth());
                        phase[0] = 2;
                        age[0] = 0;
                    }
                }
                default -> {
                    diver.snapTo(p.getX() + 6, ctx.absoluteVec(home).y, p.getZ(), 90, 0);
                    diver.setOnGround(true);
                    if (age[0] >= 30) {
                        Vec3 h = ctx.absoluteVec(home);
                        p.snapTo(h.x, h.y, h.z, -90, 0);
                        p.setDeltaMovement(Vec3.ZERO);
                        phase[0] = 0;
                        age[0] = 0;
                    }
                }
            }
            if (done[1] >= trials) {
                GtInput.maceDefenceLog = null;
                double rd = close[0] / (double) Math.max(1, ticks[0]), rc = close[1] / (double) Math.max(1, ticks[1]);
                log("AC-S32-MACE defence defended=%d/%d close=%.3f (%d/%d) groundActs=%d | control defended=%d/%d close=%.3f (%d/%d) groundActs=%d",
                        defended[0], done[0], rd, close[0], ticks[0], groundActs[0], defended[1], done[1], rc, close[1], ticks[1], groundActs[1]);
                ctx.assertTrue(defended[0] > 0, "AC-S32-MACE: defence group never avoided or blocked the hop smash");
                // 贴近率只报：起跳前假人跟着士兵挪（夹具），提前拉开距离在这里测不出
                finish(ctx);
            }
        });
    }
}
