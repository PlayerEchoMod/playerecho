package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.army.TroopFixture;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * movement_fit_o11 §9 第 12 条（作者 11-21 R4「弩手可以边跳边瞄准」）：弩将军追一个往外走的目标、边走边上弦时，上弦中也会起跳（原版允许用物品时跳）。现行代码已经这样（5eef5300：600 tick 上弦 170 tick、其中 32 tick 腾空），这一项守住它。
 * 夹具同 GroundFirstGameTests (c)：将军 kit 的弩、剑与七星烟花；目标 = 地面尸壳，绕场地中心半径 30 格的圈每 tick 走 0.2 格
 */
public class CrossbowJumpGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_crossbow_jump_charge", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void aCrossbowGeneralJumpsWhileChargingOnTheChase(GameTestHelper ctx) {
        int[] stage = {0}, mark = {0}, charging = {0}, chargingAir = {0};
        double[] chargingRun = {0};
        Vec3[] last = {null};
        Husk[] foe = {null};
        LeaderOrderGameTests.army(ctx, 11210904, "gt_xbow_j", new TroopFixture[]{TroopFixture.GENERAL}, (leader, tick) -> {
            ctx.assertTrue(NullArmy.soldiers().size() == 1, "fixture requires exactly one real soldier");
            BotUnit u = NullArmy.soldiers().iterator().next();
            var a = ctx.getLevel().getServer().getPlayerList().getPlayer(u.id);
            ctx.assertTrue(a != null && a.isAlive(), "the general stays alive");
            if (stage[0] == 0) {
                var server = ctx.getLevel().getServer();
                a.releaseUsingItem();
                a.getInventory().clearContent();
                a.getInventory().setItem(0, GtGear.crossbow(server));
                a.getInventory().setItem(1, GtGear.sword(server));
                a.getInventory().setItem(7, GtGear.blackRockets(64));
                a.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                a.getInventory().setSelectedSlot(0);
                GtScope.pin(u, 160);
                foe[0] = SoldierGameTests.dummy(ctx, new Vec3(70.5, 1, 40.5));
                foe[0].setSilent(true);
                stage[0] = 1;
                mark[0] = tick.intValue();
                return false;
            }
            int t = tick.intValue() - mark[0];
            double ang = t * 0.2 / 30;
            Vec3 f = ctx.absoluteVec(new Vec3(40.5 + Math.cos(ang) * 30, 1, 40.5 + Math.sin(ang) * 30));
            foe[0].snapTo(f.x, f.y, f.z);
            boolean charge = a.isUsingItem() && ItemCaps.crossbow(a.getUseItem());
            if (charge && last[0] != null) {
                charging[0]++;
                if (!a.onGround()) chargingAir[0]++;
                chargingRun[0] += Math.hypot(a.getX() - last[0].x, a.getZ() - last[0].z);
            }
            last[0] = a.position();
            if (t < 600) return false;
            ctx.assertTrue(charging[0] > 20, "the general charged the crossbow on the chase (" + charging[0] + " ticks)");
            ctx.assertTrue(chargingAir[0] > 0, "the general jumped while charging (" + chargingAir[0] + " of " + charging[0] + " charging ticks airborne)");
            SoldierGameTests.log("AC-XBOW-JUMP R4 charging %d ticks, airborne %d, mean speed while charging %.3f b/t",
                    charging[0], chargingAir[0], chargingRun[0] / charging[0]);
            foe[0].discard();
            return true;
        });
    }

    /**
     * replay_fix_1121 §C（作者 11-21「装填完等待发射的时候的走位可以加上跳跃」）：弩将军拿着已上弦的弩、在站定段后撤 / 横移时也会起跳，命中率不低于不跳。
     * 3 个种子 × {不跳（hopChance 0）, 跳（hopChance 0.25 = 习惯分布中会的兵的均值）} 共 6 场，每场 600 tick。目标 = 地面尸壳，绕将军半径 6.5 格的圈每 tick 走 0.15 格
     * （8 格后撤线内、5 格贴身线外：站定段一直在后撤）；命中 = 发射后 40 tick 内尸壳掉血
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_crossbow_hop_wait", structure = "fakesoldiers-gametest:arena_open", maxTicks = 10000)
    public void aCrossbowGeneralHopsWhileWaitingToFire(GameTestHelper ctx) {
        long[] seeds = {11211101, 11211102, 11211103, 11211104, 11211105, 11211106};
        int rounds = seeds.length * 2;
        int[] airShots = new int[2], airHits = new int[2], shots = new int[2], hits = new int[2], wait = new int[2], waitAir = new int[2], standHops = new int[2], hops = new int[2];
        LeaderOrderGameTests.rounds(ctx, rounds, k -> seeds[k / 2], k -> "gt_xbow_h" + k, new TroopFixture[]{TroopFixture.GENERAL}, k -> {
            int on = k % 2;
            int[] stage = {0}, mark = {0}, pending = {-1};
            boolean[] air = {false};
            boolean[] was = {false};
            float[] hp = {0};
            Husk[] foe = {null};
            return (leader, tick) -> {
                // 上一场的兵下线要几 tick：没换完前不开场
                if (stage[0] == 0 && NullArmy.soldiers().size() != 1) return false;
                ctx.assertTrue(NullArmy.soldiers().size() == 1, "fixture requires exactly one real soldier (round " + k + ", " + NullArmy.soldiers().size()
                        + " soldiers, " + (tick.intValue() - mark[0]) + " ticks in)");
                BotUnit u = NullArmy.soldiers().iterator().next();
                var a = ctx.getLevel().getServer().getPlayerList().getPlayer(u.id);
                if (stage[0] == 0 && a == null) return false;
                ctx.assertTrue(a != null && a.isAlive(), "the general stays alive");
                if (stage[0] == 0) {
                    var server = ctx.getLevel().getServer();
                    a.releaseUsingItem();
                    a.getInventory().clearContent();
                    a.getInventory().setItem(0, GtGear.crossbow(server));
                    a.getInventory().setItem(1, GtGear.sword(server));
                    a.getInventory().setItem(7, GtGear.blackRockets(64));
                    a.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    a.getInventory().setSelectedSlot(0);
                    GtScope.pin(u, 160);
                    u.hopChance = on == 1 ? 0.25 : 0;
                    // 齐射的爆炸会波及站在旁边的领袖（领袖死了全军解散）
                    leader.setInvulnerable(true);
                    foe[0] = SoldierGameTests.dummy(ctx, new Vec3(47, 1, 20.5));
                    foe[0].setSilent(true);
                    hp[0] = foe[0].getHealth();
                    stage[0] = 1;
                    mark[0] = tick.intValue();
                    return false;
                }
                int t = tick.intValue() - mark[0];
                double ang = t * 0.15 / 6.5;
                foe[0].snapTo(a.getX() + Math.cos(ang) * 6.5, ctx.absoluteVec(new Vec3(0, 1, 0)).y, a.getZ() + Math.sin(ang) * 6.5);
                foe[0].setHealth(Math.max(foe[0].getHealth(), 200f));
                ItemStack bow = a.getMainHandItem();
                boolean charged = ItemCaps.crossbow(bow) && net.minecraft.world.item.CrossbowItem.isCharged(bow);
                if (was[0] && !charged && ItemCaps.crossbow(bow)) {
                    shots[on]++;
                    air[0] = !a.onGround();
                    if (air[0]) airShots[on]++;
                    pending[0] = t;
                    hp[0] = foe[0].getHealth();
                }
                if (pending[0] >= 0 && foe[0].getHealth() < hp[0] - 0.01f) {
                    hits[on]++;
                    if (air[0]) airHits[on]++;
                    pending[0] = -1;
                }
                if (pending[0] >= 0 && t - pending[0] > 40) pending[0] = -1;
                if (pending[0] < 0) hp[0] = foe[0].getHealth();
                if (charged && was[0] && !a.isUsingItem()) {
                    wait[on]++;
                    if (!a.onGround()) waitAir[on]++;
                }
                was[0] = charged;
                if (t < 600) return false;
                SoldierGameTests.log("AC-XBOW-HOP round %d (hop %d): hops %d (stand-off %d), shots so far %d / %d", k, on, GtInput.hits(u).loadedHops, GtInput.hits(u).loadedStandHops, shots[0], shots[1]);
                standHops[on] += GtInput.hits(u).loadedStandHops;
                hops[on] += GtInput.hits(u).loadedHops;
                foe[0].discard();
                if (k < rounds - 1) return true;
                double off = shots[0] == 0 ? 0 : (double) hits[0] / shots[0], hop = shots[1] == 0 ? 0 : (double) hits[1] / shots[1];
                for (int m = 0; m < 2; m++)
                    SoldierGameTests.log("AC-XBOW-HOP %s: waiting %d ticks, airborne %d; hops %d (stand-off %d); shots %d, hits %d", m == 0 ? "no-hop" : "hop",
                            wait[m], waitAir[m], hops[m], standHops[m], shots[m], hits[m]);
                for (int m = 0; m < 2; m++) SoldierGameTests.log("AC-XBOW-HOP %s: airborne shots %d, hits %d", m == 0 ? "no-hop" : "hop", airShots[m], airHits[m]);
                SoldierGameTests.log("AC-XBOW-HOP hit rate no-hop %.3f, hop %.3f", off, hop);
                ctx.assertTrue(shots[0] >= 10 && shots[1] >= 10, "the general fired (" + shots[0] + " / " + shots[1] + " shots)");
                ctx.assertTrue(standHops[1] > 0, "the general hopped in the stand-off segment with a loaded crossbow (" + standHops[1] + ")");
                ctx.assertTrue(waitAir[1] > 0, "airborne while holding a loaded crossbow (" + waitAir[1] + " of " + wait[1] + ")");
                ctx.assertTrue(hops[0] == 0, "hopChance 0 never hops (" + hops[0] + ")");
                ctx.assertTrue(hop >= off - HIT_SLACK, String.format("hit rate with hops %.3f below no-hop %.3f - %.2f", hop, off, HIT_SLACK));
                return true;
            };
        });
    }

    /** 跳与不跳命中率之差的容许（replay_fix_1121 §C：两组各约 80–90 发，差 2–3 发在抽样噪声内） */
    static final double HIT_SLACK = 0.05;
}
