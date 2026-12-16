package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * P-119（BotShieldStillMixin，docs/design/shield_axe_093.md F8.2）：疾跑满蓄力的铁剑一击打在举盾正对的 BotPlayer 上（完全格挡），
 * 被打者 0–10 tick 水平位移 < 0.05、不升高；对照组同样一击、不举盾，照常击退（修前修后都约 3.13）。
 * 被打者不经大脑（每 tick release，举盾组 holdUse），攻击方直接 attack（同服务端处理攻击包）。修前举盾组位移约 0.67、竖直峰值约 1.15（本机 data/20261202_kb）。
 */
public class ShieldBlockStillGameTests {
    static final int REPS = 6, SETTLE = 30, RECORD = 10;

    @GameTest(environment = "fakesoldiers-gametest:ac_shield_block_still", structure = "fakesoldiers-gametest:arena", maxTicks = 1200)
    public void ac_shield_block_still(GameTestHelper ctx) {
        CritFixGameTests.floor(ctx);
        String an = "gt_sbs_atk", dn = "gt_sbs_def";
        Vec3 aAt = new Vec3(5.5, 1, 12.5), dAt = new Vec3(8.0, 1, 12.5);
        CritFixGameTests.spawn(ctx, an, aAt, -90);
        CritFixGameTests.spawn(ctx, dn, dAt, 90);
        long[] st = {-1, -1};          // {开局 tick, 本回合出手 tick}
        int[] rep = {0};
        int n = 2 * REPS;
        double[] cum = new double[n], peak = new double[n], dmg = new double[n], rise = new double[n];
        Vec3[] hitPos = {null, null};  // {被打者, 攻击方} 出手前位置
        ctx.failIfEver(() -> tick(ctx, an, dn, aAt, dAt, st, rep, cum, peak, dmg, rise, hitPos));
    }

    private static void tick(GameTestHelper ctx, String an, String dn, Vec3 aAt, Vec3 dAt, long[] st, int[] rep,
            double[] cum, double[] peak, double[] dmg, double[] rise, Vec3[] hitPos) {
        var pl = ctx.getLevel().getServer().getPlayerList();
        ServerPlayer a = pl.getPlayerByName(an), d = pl.getPlayerByName(dn);
        if (a == null || d == null) return;
        if (st[0] < 0) {
            // 头 60 tick 是假人加载期 / 出生无敌（同 CritFix 的 80 tick 等待），之后才开第一回合
            st[0] = ctx.getTick() + 60;
            a.getInventory().clearContent();
            a.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
            BotInput.selectSlot(a, 0);
            d.getInventory().clearContent();
            d.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        }
        boolean blockGroup = rep[0] % 2 == 0;
        String grp = blockGroup ? "BLOCK" : "NOSHIELD";
        BotInput.of(a).release(a);
        BotInput.of(d).release(d);
        if (blockGroup) BotInput.holdUse(d);
        else if (d.isUsingItem()) d.releaseUsingItem();
        d.getOffhandItem().setDamageValue(0);
        long t = ctx.getTick() - st[0];
        if (st[1] < 0) {
            // 摆位：每回合开头 SETTLE tick 钉住两人、回满血，等盾举满、无敌帧和攻击冷却走完
            if (t < SETTLE - 5) {
                a.snapTo(ctx.absoluteVec(aAt), -90, 0);
                d.snapTo(ctx.absoluteVec(dAt), 90, 0);
                a.setDeltaMovement(Vec3.ZERO);
                d.setDeltaMovement(Vec3.ZERO);
                d.setHealth(d.getMaxHealth());
                a.setHealth(a.getMaxHealth());
            }
            d.setYRot(90);
            d.setYHeadRot(90);
            d.setYBodyRot(90);
            a.setYRot(-90);
            a.setYHeadRot(-90);
            if (t != SETTLE) return;
            int r = rep[0];
            boolean blocking = d.isBlocking();
            float strength = a.getAttackStrengthScale(0.5f);
            hitPos[0] = d.position();
            hitPos[1] = a.position();
            float hp0 = d.getHealth();
            a.setSprinting(true);
            a.attack(d);
            boolean marked = d.hurtMarked;
            a.setSprinting(false);
            st[1] = ctx.getTick();
            dmg[r] = hp0 - d.getHealth();
            Vec3 v = d.getDeltaMovement();
            SoldierGameTests.log("SHIELD-STILL rep %d group %s HIT blocking=%s strength=%.3f dist=%.3f dmg=%.3f hurtMarkedAfter=%s dv=(%.4f, %.4f, %.4f)",
                    r, grp, blocking, strength, hitPos[0].distanceTo(hitPos[1]), dmg[r], marked, v.x, v.y, v.z);
            ctx.assertTrue(strength >= 0.9f, "SHIELD-STILL: attack not charged, strength " + strength);
            if (blockGroup) {
                ctx.assertTrue(blocking, "SHIELD-STILL: shield not raised at hit, rep " + r);
                ctx.assertTrue(dmg[r] == 0, "SHIELD-STILL: blocked hit dealt damage " + dmg[r]);
            } else ctx.assertTrue(dmg[r] > 0, "SHIELD-STILL: unblocked hit dealt no damage, rep " + r);
            peak[r] = Math.hypot(v.x, v.z);
            rise[r] = d.getY() - hitPos[0].y;
            return;
        }
        int k = (int) (ctx.getTick() - st[1]);
        int r = rep[0];
        Vec3 v = d.getDeltaMovement(), p = d.position();
        peak[r] = Math.max(peak[r], Math.hypot(v.x, v.z));
        cum[r] = Math.hypot(p.x - hitPos[0].x, p.z - hitPos[0].z);
        rise[r] = Math.max(rise[r], p.y - hitPos[0].y);
        if (k < RECORD) return;
        SoldierGameTests.log("SHIELD-STILL rep %d group %s dmg=%.3f horizDisp0to10=%.4f peakHv=%.4f peakRise=%.4f", r, grp, dmg[r], cum[r], peak[r], rise[r]);
        st[1] = -1;
        st[0] = ctx.getTick() + 1;
        if (++rep[0] < cum.length) return;
        StringBuilder sb = new StringBuilder();
        for (int g = 0; g < 2; g++) {
            double sd = 0, mx = 0, mn = 9, rz = -9;
            for (int i = g; i < cum.length; i += 2) {
                sd += cum[i];
                mx = Math.max(mx, cum[i]);
                mn = Math.min(mn, cum[i]);
                rz = Math.max(rz, rise[i]);
            }
            String name = g == 0 ? "BLOCK" : "NOSHIELD";
            sb.append(String.format(java.util.Locale.ROOT, " %s n=%d meanDisp=%.4f [%.4f..%.4f] maxRise=%.4f;", name, REPS, sd / REPS, mn, mx, rz));
            // 全挡：不动、不升高；不举盾：照常击退，下限给 2.5（实测约 3.13）
            ctx.assertTrue(g == 0 ? mx < 0.05 && rz <= 1e-6 : mn > 2.5,
                    "SHIELD-STILL " + name + " out of range: disp [" + mn + ".." + mx + "] maxRise " + rz);
        }
        SoldierGameTests.log("SHIELD-STILL RESULT%s", sb);
        CritFixGameTests.kill(ctx, an);
        CritFixGameTests.kill(ctx, dn);
        ctx.succeed();
    }
}
