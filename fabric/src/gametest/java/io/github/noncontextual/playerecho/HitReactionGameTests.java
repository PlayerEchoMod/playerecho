package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.SimpleTargetPolicy;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.phys.Vec3;

import static io.github.noncontextual.playerecho.SoldierGameTests.*;

/** AC-HITBY-1 / AC-XHAIR-1 */
public class HitReactionGameTests {
    /** design/threat_1201.md */
    @GameTest(environment = "fakesoldiers-gametest:ac_hit_react_behind", structure = "fakesoldiers-gametest:arena_open", maxTicks = 500)
    public void struck_from_behind_turns_to_the_attacker_and_swings(GameTestHelper ctx) {
        reset(ctx, 11071);
        arena(ctx, 3);
        spawn(ctx, new Vec3(20.5, 1, 20.5), -90f, TroopFixture.SOLDIER, null);
        Husk[] a = {null}, b = {null};
        long[] engaged = {-1}, lightAt = {-1}, hitAt = {-1}, switchedAt = {-1};
        ctx.failIfEver(() -> {
            var us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer p = us.getFirst();
            BotUnit u = NullArmy.unitOf(p);
            if (u == null || p.tickCount < 40) return;
            long t = ctx.getTick();
            if (a[0] == null) {
                p.getInventory().clearContent();
                p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
                a[0] = armored(dummy(ctx, new Vec3(22.5, 1, 20.5)));
                a[0].setSilent(true);
                return;
            }
            if (engaged[0] < 0) {
                if (u.target == a[0]) engaged[0] = t;
                ctx.assertTrue(t < 200, "AC-HITBY-1: soldier never engaged A; target=" + u.target);
                return;
            }
            if (hitAt[0] < 0) {
                if (t - engaged[0] < 20) return;
                ctx.assertTrue(u.target == a[0], "AC-HITBY-1: light damage should not displace A");
                if (lightAt[0] >= 0 && t - lightAt[0] < 20) return;
                Vec3 behind = p.position().add(p.getLookAngle().multiply(1, 0, 1).normalize().scale(-2));
                if (b[0] == null) {
                    b[0] = armored(dummy(ctx, ctx.relativeVec(behind)));
                    b[0].setSilent(true);
                    lightAt[0] = t;
                } else {
                    b[0].setPos(behind);
                    hitAt[0] = t;
                }
                float damage = hitAt[0] < 0 ? 1f : 12f;
                float before = p.getHealth();
                p.hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(b[0]), damage);
                ctx.assertTrue(before - p.getHealth() == damage, "AC-HITBY-1: damage " + (before - p.getHealth()) + " expected " + damage);
                p.setDeltaMovement(Vec3.ZERO);
                p.needsSync = true;
                return;
            }
            p.setHealth(20f);
            if (switchedAt[0] < 0) {
                if (u.target == b[0]) {
                    switchedAt[0] = t;
                    ctx.assertTrue(u.targeting.lastAcquiredSource() == SimpleTargetPolicy.Source.HIT_BY,
                            "AC-HITBY-1: switched to the attacker through " + u.targeting.lastAcquiredSource() + ", not HIT_BY");
                    ctx.assertTrue(t - hitAt[0] >= 1, "AC-HITBY-1: switched before any reaction delay");
                    return;
                }
                ctx.assertTrue(t - hitAt[0] <= 23, "AC-HITBY-1: not on the attacker after he became worth more than A; target=" + u.target);
                return;
            }
            ctx.assertTrue(u.target == b[0], "AC-HITBY-1: after the switch the attacker must be retained; target=" + u.target);
            if (b[0].getHealth() < 1024f) {
                log("AC-HITBY-1 switched %d ticks after the hit, hit B %d ticks after the switch", switchedAt[0] - hitAt[0], t - switchedAt[0]);
                a[0].discard();
                b[0].discard();
                finish(ctx);
                return;
            }
            ctx.assertTrue(t - switchedAt[0] <= 120, "AC-HITBY-1: turned to the attacker but did not hit it within 120 ticks");
        });
    }

    /** 穿下界合金套：几刀打不倒，兵不会先收掉 A 再转身 */
    private static Husk armored(Husk h) {
        h.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.NETHERITE_HELMET));
        h.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.NETHERITE_CHESTPLATE));
        h.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.NETHERITE_LEGGINGS));
        h.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.NETHERITE_BOOTS));
        return h;
    }

    /** AC-XHAIR-1：目标 A 在触及内，B 挡在兵与 A 之间（准星落在 B 身上），兵照点、打中 B */
    @GameTest(environment = "fakesoldiers-gametest:ac_hit_react_xhair", structure = "fakesoldiers-gametest:arena_open", maxTicks = 500)
    public void crosshair_on_another_enemy_still_swings_and_lands_on_it(GameTestHelper ctx) {
        reset(ctx, 11072);
        arena(ctx, 3);
        spawn(ctx, new Vec3(20.5, 1, 20.5), -90f, TroopFixture.SOLDIER, null);
        Husk[] a = {null}, b = {null};
        long[] engaged = {-1}, placed = {-1};
        int[] seen = {0};
        ctx.failIfEver(() -> {
            var us = units(ctx);
            if (us.isEmpty()) return;
            ServerPlayer p = us.getFirst();
            BotUnit u = NullArmy.unitOf(p);
            if (u == null || p.tickCount < 40) return;
            long t = ctx.getTick();
            if (a[0] == null) {
                a[0] = dummy(ctx, new Vec3(23.6, 1, 20.5));
                a[0].setSilent(true);
                return;
            }
            if (engaged[0] < 0) {
                if (u.target == a[0]) engaged[0] = t;
                ctx.assertTrue(t < 200, "AC-XHAIR-1: soldier never engaged A; target=" + u.target);
                return;
            }
            if (placed[0] < 0) {
                if (t - engaged[0] < 10) return;
                // B 放在兵与 A 的连线中点（同高），兵瞄 A 的射线先碰到 B
                Vec3 mid = p.position().add(a[0].position()).scale(0.5);
                b[0] = dummy(ctx, ctx.relativeVec(mid));
                b[0].setSilent(true);
                placed[0] = t;
                return;
            }
            var snap = BrainProbe.of(u).legacy("shadow.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
            if (snap != null && snap.target() != null && snap.target().enemyInCrosshair) seen[0]++;
            if (b[0].getHealth() < 1024f) {
                log("AC-XHAIR-1 swing landed on B %d ticks after it stepped in (target %s, enemyInCrosshair ticks %d, source %s)",
                        t - placed[0], u.target == a[0] ? "A" : u.target == b[0] ? "B" : String.valueOf(u.target), seen[0], u.targeting.source());
                a[0].discard();
                b[0].discard();
                finish(ctx);
                return;
            }
            ctx.assertTrue(t - placed[0] <= 160, "AC-XHAIR-1: no swing landed on the enemy under the crosshair within 160 ticks; enemyInCrosshair ticks "
                    + seen[0] + ", target " + (u.target == a[0] ? "A" : String.valueOf(u.target)));
        });
    }
}
