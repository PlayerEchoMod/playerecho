package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * VexBot 学习程序批 2 近战的档 3 验收（docs/design/vexbot_mpr_1116.md §3.3）：先只量、不判（required = false），量出来再按对照定阈值。
 * 档 3 = 该技能 tier = 3、mistake.scale = 0
 */
public class MeleeTier3GameTests {
    /** 档 3 的习惯：tier.&lt;技能&gt; = 3、不失误 */
    static void tier3(ServerPlayer p, String... skills) {
        var h = NullArmy.unitOf(p).habits.profile();
        // -Dplayerecho.mt3Tier=2 拿同一场景量档 2（批 3 对录像）
        int tier = Integer.getInteger("playerecho.mt3Tier", 3);
        // -Dplayerecho.mt3TierOverride=jumpCrit:2,aim:2 单独改某几项（找是哪一项的档引起的）
        Map<String, Integer> only = new java.util.HashMap<>();
        for (String kv : System.getProperty("playerecho.mt3TierOverride", "").split(","))
            if (kv.contains(":")) only.put(kv.split(":")[0], Integer.parseInt(kv.split(":")[1]));
        for (String s : skills) {
            int v = only.getOrDefault(s, tier);
            try {
                h.override("tier." + s, v);
            } catch (IllegalArgumentException missing) {
                h.set("tier." + s, v);
            }
        }
        try {
            h.override("mistake.scale", 0);
        } catch (IllegalArgumentException missing) {
            h.set("mistake.scale", 0);
        }
    }

    /**
     * ShieldUse（§3.3）：副手是盾的档 3 兵对一名每 20 tick 在触及边缘（约 2.8 格）砍一刀的木桩。量木桩出手那一 tick 兵的盾已经生效（原版 isBlocking：
     * 举起够格挡延迟）的比例；对照 = 机制上限 1.0（兵自己出手前要松盾，所以达不到 1.0 的部分看 why 分布）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mt3_shield", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void mt3_shield(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 9611);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String dummy = "GtShieldDummy";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, dummy, new Vec3(33.3, 1, 40.5), 90);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] swings = {0}, blocked = {0}, raising = {0};
        Map<Integer, Integer> usedFor = new TreeMap<>();
        Map<String, Integer> notBlocked = new TreeMap<>();
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(dummy);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_SWORD));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                NullArmy.setHabit(p.getName().getString(), "offhand.default", "shield");
                tier3(p, "shieldUse");
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) {
                t.setHealth(1024);
                p.setHealth(p.getMaxHealth());
            }
            // 木桩一直面向兵（真人不会背对着人突然转身出刀；只在出刀前一 tick 转过来时，兵看到它「没朝着我」，预举的前提不成立）
            CritFixGameTests.command(ctx, "player " + dummy + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY() - 0.3, p.getZ()));
            if (age > 60 && age % 20 == 1) {
                swings[0]++;
                if (p.isBlocking()) blocked[0]++;
                else {
                    if (p.isUsingItem() && p.getUseItem().is(Items.SHIELD)) {
                        raising[0]++;
                        usedFor.merge(p.getTicksUsingItem(), 1, Integer::sum);
                    }
                    var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID());
                    notBlocked.merge(why == null ? "noBrain" : why.situation() + "/" + why.winner() + (p.getOffhandItem().is(Items.SHIELD) ? "" : "/offhand=" + p.getOffhandItem().getItem()), 1, Integer::sum);
                }
                CritFixGameTests.command(ctx, "player " + dummy + " attack once");
            }
            if (age < 1260) return;
            SoldierGameTests.log("MT3-SHIELD raisingNotYet by ticks already raised=%s", usedFor);
            SoldierGameTests.log("MT3-SHIELD swings=%d blocked=%d (%.2f) raisingNotYet=%d notBlocked=%s", swings[0], blocked[0],
                    blocked[0] / (double) Math.max(1, swings[0]), raising[0], notBlocked);
            CritFixGameTests.kill(ctx, dummy);
            SoldierGameTests.finish(ctx);
        });
    }

    /** 近战出手只留 keep 这一种（每兵倍数 prefsUnit.engage.*：其余钉 0） */
    static void only(ServerPlayer p, String keep) {
        var h = NullArmy.unitOf(p).habits.profile();
        for (String c : new String[]{"critTiming", "sprintHit", "plainHit", "hitSelect", "tradeHit", "pCrit", "kbDisplacement", "hitBait"}) {
            double v = c.equals(keep) ? 1 : 0;
            try {
                h.override("prefsUnit.engage." + c, v);
            } catch (IllegalArgumentException missing) {
                h.set("prefsUnit.engage." + c, v);
            }
        }
    }

    /** 眼睛到碰撞箱的距离（原版触及口径） */
    static double eyeBox(ServerPlayer p, net.minecraft.world.entity.Entity t) {
        Vec3 eye = p.getEyePosition();
        var b = t.getBoundingBox();
        double dx = Math.max(0, Math.max(b.minX - eye.x, eye.x - b.maxX)), dy = Math.max(0, Math.max(b.minY - eye.y, eye.y - b.maxY)),
                dz = Math.max(0, Math.max(b.minZ - eye.z, eye.z - b.maxZ));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 准星（视线）穿过对方碰撞箱 */
    static boolean aimed(ServerPlayer p, net.minecraft.world.entity.Entity t) {
        Vec3 eye = p.getEyePosition(), end = eye.add(p.getViewVector(1f).scale(6));
        return t.getBoundingBox().clip(eye, end).isPresent();
    }

    /**
     * PlainHit（§3.3）：出手表只留 plainHit 的档 3 兵对一名原地不动的木桩。上一 tick 末「冷却 ≥ 0.9、眼→碰撞箱 ≤ 2.9、准星在木桩上、木桩不在受击无敌里」的
     * tick，这一 tick 打中的比例；对照 = 机制上限 1.0
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mt3_plain", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void mt3_plain(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9621);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String dummy = "GtPlainDummy";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, dummy, new Vec3(34.5, 1, 40.5), 90);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        boolean[] prevReady = {false};
        int[] ready = {0}, hit = {0}, lastHurt = {0}, hits = {0};
        Map<String, Integer> missed = new TreeMap<>();
        float[] prevCd = {0};
        long[] lastHitAt = {-1};
        java.util.List<Integer> gaps = new java.util.ArrayList<>();
        java.util.List<Float> cdAtHit = new java.util.ArrayList<>();
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(dummy);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                tier3(p, "base", "aim", "swing", "reaction");
                only(p, "plainHit");
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) t.setHealth(1024);
            boolean hitNow = t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p;
            lastHurt[0] = t.hurtTime;
            if (hitNow) {
                hits[0]++;
                cdAtHit.add(prevCd[0]);
                if (lastHitAt[0] >= 0) gaps.add((int) (age - lastHitAt[0]));
                lastHitAt[0] = age;
            }
            if (age > 60 && prevReady[0]) {
                ready[0]++;
                if (hitNow) hit[0]++;
                else {
                    var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID());
                    missed.merge(why == null ? "noBrain" : why.situation() + "/" + why.winner(), 1, Integer::sum);
                }
            }
            prevCd[0] = p.getAttackStrengthScale(0.5f);
            prevReady[0] = prevCd[0] >= 0.9f && eyeBox(p, t) <= 2.9 && aimed(p, t) && t.hurtTime == 0;
            if (age < 1260) return;
            java.util.Collections.sort(gaps);
            java.util.Collections.sort(cdAtHit);
            SoldierGameTests.log("MT3-PLAIN readyTicks=%d hitSameTick=%d (%.2f) hits=%d gap p10/p50/p90=%s/%s/%s cdAtHit p10/p50=%s/%s full=%d missedBy=%s",
                    ready[0], hit[0], hit[0] / (double) Math.max(1, ready[0]), hits[0],
                    gaps.isEmpty() ? "-" : gaps.get(gaps.size() / 10), gaps.isEmpty() ? "-" : gaps.get(gaps.size() / 2), gaps.isEmpty() ? "-" : gaps.get(gaps.size() * 9 / 10),
                    cdAtHit.isEmpty() ? "-" : cdAtHit.get(cdAtHit.size() / 10), cdAtHit.isEmpty() ? "-" : cdAtHit.get(cdAtHit.size() / 2),
                    cdAtHit.stream().filter(c -> c >= 1f).count(), missed);
            CritFixGameTests.kill(ctx, dummy);
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * KbDisplacement（§3.3）：出手表只留 kbDisplacement 的档 3 兵对一名原地木桩。每次命中记：木桩被推的水平方向相对「兵 → 木桩」偏了几度、偏向哪侧，
     * 兵此刻横移在哪侧。对照 = 设计（档 ≥ 2 推向自己横移的那一侧）：同侧比例 1.0；偏角约 0.7θ
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mt3_kb", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void mt3_kb(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9631);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String dummy = "GtKbDummy";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, dummy, new Vec3(34.5, 1, 40.5), 90);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] lastHurt = {0}, same = {0}, opposite = {0}, noStrafe = {0};
        java.util.List<Double> angles = new java.util.ArrayList<>();
        Vec3[] home = {null};
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(dummy);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                tier3(p, "base", "aim", "swing", "reaction", "kbDisplacement", "strafe");
                only(p, "kbDisplacement");
                home[0] = t.position();
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) t.setHealth(1024);
            boolean hitNow = t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p;
            lastHurt[0] = t.hurtTime;
            if (hitNow && age > 40) {
                double dx = t.getX() - p.getX(), dz = t.getZ() - p.getZ(), len = Math.hypot(dx, dz);
                Vec3 v = t.getDeltaMovement(), sv = p.getDeltaMovement();
                double along = (v.x * dx + v.z * dz) / len, lat = (v.x * -dz + v.z * dx) / len, sLat = (sv.x * -dz + sv.z * dx) / len;
                angles.add(Math.toDegrees(Math.atan2(Math.abs(lat), along)));
                if (Math.abs(sLat) < 0.02) noStrafe[0]++;
                else if (Math.signum(lat) == Math.signum(sLat)) same[0]++;
                else opposite[0]++;
            }
            // 木桩被推远了就放回原处（只量方向，不量追击）
            if (age % 40 == 0 && t.position().distanceTo(home[0]) > 3) t.teleportTo(home[0].x, home[0].y, home[0].z);
            if (age < 1260) return;
            java.util.Collections.sort(angles);
            SoldierGameTests.log("MT3-KB hits=%d sameSide=%d oppositeSide=%d soldierNotStrafing=%d knockAngle p10/p50/p90=%s/%s/%s", angles.size(), same[0], opposite[0], noStrafe[0],
                    angles.isEmpty() ? "-" : String.format(Locale.ROOT, "%.1f", angles.get(angles.size() / 10)),
                    angles.isEmpty() ? "-" : String.format(Locale.ROOT, "%.1f", angles.get(angles.size() / 2)),
                    angles.isEmpty() ? "-" : String.format(Locale.ROOT, "%.1f", angles.get(angles.size() * 9 / 10)));
            CritFixGameTests.kill(ctx, dummy);
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * HitSelect（§3.3）：出手表只留 hitSelect 的档 3 兵，木桩每 15 tick 在触及内砍兵一刀。量兵挨打（hurtTime 跳起）到它打中木桩的 tick 数；
     * 对照 = 机制下限（挨打下一 tick 就能出手，冷却够时）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mt3_hitselect", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void mt3_hitselect(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 9641);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String dummy = "GtSelectDummy";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, dummy, new Vec3(33.0, 1, 40.5), 90);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, hurtAt = {-1};
        int[] lastHurt = {0}, lastSelf = {0}, unanswered = {0}, chargedHurts = {0}, chargedWithin3 = {0};
        java.util.List<java.util.List<Double>> aimErr = new java.util.ArrayList<>();
        Map<String, java.util.List<Double>> byWinner = new TreeMap<>();
        java.util.List<Double> yawVsStrafe = new java.util.ArrayList<>(), pitchOff = new java.util.ArrayList<>(), absYaw = new java.util.ArrayList<>();
        for (int k = 0; k <= 5; k++) aimErr.add(new java.util.ArrayList<>());
        boolean[] charged = {false};
        java.util.List<Integer> lag = new java.util.ArrayList<>();
        Vec3[] home = {null};
        Map<String, Integer> pending = new TreeMap<>();
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(dummy);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.WOODEN_SWORD));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                tier3(p, "base", "aim", "swing", "reaction", "hitSelect");
                only(p, "hitSelect");
                home[0] = t.position();
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) {
                t.setHealth(1024);
                p.setHealth(p.getMaxHealth());
            }
            if (age % 40 == 0 && t.position().distanceTo(home[0]) > 2) t.teleportTo(home[0].x, home[0].y, home[0].z);
            boolean selfHurt = p.hurtTime > lastSelf[0];
            lastSelf[0] = p.hurtTime;
            boolean hitNow = t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p;
            lastHurt[0] = t.hurtTime;
            if (age > 60 && selfHurt) {
                if (hurtAt[0] >= 0) unanswered[0]++;
                hurtAt[0] = age;
                charged[0] = p.getAttackStrengthScale(0.5f) >= 0.9f;
                if (charged[0]) chargedHurts[0]++;
            }
            if (hitNow && hurtAt[0] >= 0) {
                lag.add((int) (age - hurtAt[0]));
                if (charged[0] && age - hurtAt[0] <= 3) chargedWithin3[0]++;
                hurtAt[0] = -1;
            }
            if (age > 60 && eyeBox(p, t) <= 3.0) {
                // 准星相对碰撞箱中心：水平偏（正 = 偏向兵此刻横移的那一侧）、竖直偏（正 = 偏高），度
                Vec3 c = t.getBoundingBox().getCenter(), to = c.subtract(p.getEyePosition());
                double wantYaw = Math.toDegrees(Math.atan2(-to.x, to.z)), wantPitch = -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z)));
                double dYaw = net.minecraft.util.Mth.wrapDegrees(p.getYRot() - wantYaw), dPitch = wantPitch - p.getXRot();
                double len = Math.hypot(to.x, to.z), lat = (p.getDeltaMovement().x * -to.z + p.getDeltaMovement().z * to.x) / Math.max(1e-6, len);
                // 原版 yaw 增大 = 向右转；横移向右（lat < 0 时朝右？）按符号对齐：偏差与横移同号记正
                double side = Math.abs(lat) < 0.02 ? 0 : Math.signum(lat);
                if (side != 0) yawVsStrafe.add(-dYaw * side);
                pitchOff.add(dPitch);
                absYaw.add(Math.abs(dYaw));
            }
            if (hurtAt[0] >= 0 && age - hurtAt[0] <= 5) {
                Vec3 to = t.getEyePosition().subtract(p.getEyePosition()).normalize(), look = p.getViewVector(1f);
                double err = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, to.dot(look)))));
                aimErr.get((int) (age - hurtAt[0])).add(aimed(p, t) ? 1.0 : 0.0);
                if (age == hurtAt[0]) {
                    var why0 = io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID());
                    byWinner.computeIfAbsent(why0 == null ? "noBrain" : why0.winner(), k -> new java.util.ArrayList<>()).add(aimed(p, t) ? 1.0 : 0.0);
                }
            }
            if (hurtAt[0] >= 0 && age - hurtAt[0] == 3) {
                var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID());
                pending.merge((why == null ? "noBrain" : why.situation() + "/" + why.winner()) + (eyeBox(p, t) > 3.0 ? "/outOfReach" : "")
                        + (p.getAttackStrengthScale(0.5f) < 0.9f ? "/cooldown" : "") + (aimed(p, t) ? "" : "/notAimed"), 1, Integer::sum);
            }
            if (age > 60 && age % 15 == 0) {
                CritFixGameTests.command(ctx, "player " + dummy + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY() - 0.3, p.getZ()));
                CritFixGameTests.command(ctx, "player " + dummy + " attack once");
            }
            if (age < 1260) return;
            java.util.Collections.sort(lag);
            StringBuilder ae = new StringBuilder();
            for (int k = 0; k <= 5; k++) {
                var l = aimErr.get(k);
                java.util.Collections.sort(l);
                ae.append(String.format(Locale.ROOT, " +%d:%.2f", k, l.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN)));
            }
            SoldierGameTests.log("MT3-HITSELECT crosshair-on-hitbox share after hurt%s", ae);
            StringBuilder bw = new StringBuilder();
            byWinner.forEach((k, l) -> {
                java.util.Collections.sort(l);
                bw.append(String.format(Locale.ROOT, " %s n=%d onBox=%.2f;", k, l.size(), l.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN)));
            });
            SoldierGameTests.log("MT3-HITSELECT crosshair-on-hitbox at hurt by winner:%s", bw);
            java.util.Collections.sort(yawVsStrafe);
            java.util.Collections.sort(pitchOff);
            java.util.Collections.sort(absYaw);
            SoldierGameTests.log("MT3-HITSELECT in-reach aim offset: |yaw| p50/p90=%.1f/%.1f, yaw toward strafe side p50=%.1f (n=%d), pitch p50=%.1f",
                    absYaw.get(absYaw.size() / 2), absYaw.get(absYaw.size() * 9 / 10), yawVsStrafe.isEmpty() ? Double.NaN : yawVsStrafe.get(yawVsStrafe.size() / 2),
                    yawVsStrafe.size(), pitchOff.get(pitchOff.size() / 2));
            SoldierGameTests.log("MT3-HITSELECT pending@3=%s", pending);
            long within3 = lag.stream().filter(x -> x <= 3).count();
            SoldierGameTests.log("MT3-HITSELECT tier=%d hurts=%d answeredWithin3=%d (%.2f) | chargedAtHurt=%d answeredWithin3=%d (%.2f)", Integer.getInteger("playerecho.mt3Tier", 3),
                    lag.size() + unanswered[0], within3, within3 / (double) Math.max(1, lag.size() + unanswered[0]),
                    chargedHurts[0], chargedWithin3[0], chargedWithin3[0] / (double) Math.max(1, chargedHurts[0]));
            SoldierGameTests.log("MT3-HITSELECT answered=%d unanswered=%d lag p10/p50/p90=%s/%s/%s", lag.size(), unanswered[0],
                    lag.isEmpty() ? "-" : lag.get(lag.size() / 10), lag.isEmpty() ? "-" : lag.get(lag.size() / 2), lag.isEmpty() ? "-" : lag.get(lag.size() * 9 / 10));
            CritFixGameTests.kill(ctx, dummy);
            SoldierGameTests.finish(ctx);
        });
    }

    /** Backstab 木桩的转身限速（度 / tick） */
    static final double TURN = 10;

    /**
     * Backstab（§3.3）：档 3 兵对一名一直举盾、每 tick 转身面向它的木桩。量打出伤害的命中（盾没挡住）之间的间隔与其中从背后半平面打的比例；
     * 对照 = 原版疾跑 0.28 格 / tick 绕木桩半圈（半径约 2.5 格、弧长约 7.9 格）的最短时间约 28 tick + 冷却
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mt3_backstab", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void mt3_backstab(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 9651);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String dummy = "GtBackDummy";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, dummy, new Vec3(34.5, 1, 40.5), 90);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, lastDmgAt = {-1};
        float[] lastHp = {1024};
        int[] damaging = {0}, fromBehind = {0}, swings = {0};
        Map<String, Integer> how = new TreeMap<>();
        java.util.List<Integer> gaps = new java.util.ArrayList<>();
        Vec3[] home = {null};
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(dummy);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                tier3(p, "base", "aim", "swing", "reaction", "backstab", "strafe");
                home[0] = t.position();
                CritFixGameTests.command(ctx, "player " + dummy + " use continuous");
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            // 木桩转身限速 TURN° / tick（真人量级；瞬间转身的木桩永远面对兵，原版盾按出手那一刻攻击者在不在正面判，绕背无从谈起）
            double want = Math.toDegrees(Math.atan2(-(p.getX() - t.getX()), p.getZ() - t.getZ()));
            double cur = t.getYHeadRot(), d = net.minecraft.util.Mth.wrapDegrees(want - cur);
            float yaw = (float) (cur + Math.max(-TURN, Math.min(TURN, d)));
            CritFixGameTests.command(ctx, "player " + dummy + " look " + String.format(Locale.ROOT, "%.2f 0", yaw));
            if (age % 40 == 0 && t.position().distanceTo(home[0]) > 2) t.teleportTo(home[0].x, home[0].y, home[0].z);
            if (p.swinging && p.swingTime == 0) swings[0]++;
            float hp = t.getHealth();
            if (age > 60 && hp < lastHp[0] - 0.01f) {
                damaging[0]++;
                double hy = Math.toRadians(t.getYHeadRot());
                double fx = -Math.sin(hy), fz = Math.cos(hy), ax = p.getX() - t.getX(), az = p.getZ() - t.getZ();
                if (fx * ax + fz * az < 0) fromBehind[0]++;
                how.merge((t.isBlocking() ? "dummyBlocking" : "dummyNotBlocking") + "/" + p.getMainHandItem().getItem(), 1, Integer::sum);
                if (lastDmgAt[0] >= 0) gaps.add((int) (age - lastDmgAt[0]));
                lastDmgAt[0] = age;
            }
            if (age % 20 == 0) t.setHealth(1024);
            lastHp[0] = t.getHealth();
            if (age < 1260) return;
            java.util.Collections.sort(gaps);
            SoldierGameTests.log("MT3-BACKSTAB how=%s", how);
            SoldierGameTests.log("MT3-BACKSTAB damaging=%d fromBehind=%d swings=%d gap p10/p50/p90=%s/%s/%s", damaging[0], fromBehind[0], swings[0],
                    gaps.isEmpty() ? "-" : gaps.get(gaps.size() / 10), gaps.isEmpty() ? "-" : gaps.get(gaps.size() / 2), gaps.isEmpty() ? "-" : gaps.get(gaps.size() * 9 / 10));
            CritFixGameTests.kill(ctx, dummy);
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * Crowd（§3.3）：3 名档 3 兵围一名原地木桩。量兵两两水平距离 &lt; 1 格的「兵对 × tick」占比与每名兵的命中数；对照 = 作者陪练录像（待取），先作基线
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mt3_crowd", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void mt3_crowd(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9661);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String dummy = "GtCrowdDummy";
        for (int i = 0; i < 3; i++) SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 38.5 + 2 * i), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, dummy, new Vec3(35.5, 1, 40.5), 90);
        java.util.List<ServerPlayer> bots = new java.util.ArrayList<>();
        long[] start = {-1};
        int[] pairTicks = {0}, close = {0}, hits = {0}, lastHurt = {0};
        Map<String, Integer> blocked = new TreeMap<>();
        Vec3[] home = {null};
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(dummy);
            if (bots.size() < 3) {
                bots.clear();
                for (BotUnit u : NullArmy.units().values()) {
                    var q = server.getPlayerList().getPlayer(u.id);
                    if (q != null && q.tickCount > 3) bots.add(q);
                }
                return;
            }
            if (t == null || t.tickCount < 3) return;
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                for (var b : bots) tier3(b, "base", "aim", "swing", "reaction", "strafe");
                home[0] = t.position();
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) t.setHealth(1024);
            // 木桩每 tick 钉回原位（顶着往前走的对手；只量围打的出手，不量追击）
            if (t.position().distanceTo(home[0]) > 0.3) t.teleportTo(home[0].x, home[0].y, home[0].z);
            if (t.hurtTime > lastHurt[0]) hits[0]++;
            lastHurt[0] = t.hurtTime;
            if (age > 60) for (var b : bots) if (b.getAttackStrengthScale(0.5f) >= 0.9f && !(b.swinging && b.swingTime == 0)) {
                var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(b.getUUID());
                blocked.merge((eyeBox(b, t) > 3.0 ? "outOfReach" : aimed(b, t) ? (t.hurtTime > 0 ? "inReach/aimed/targetHurt" : "inReach/aimed")
                        : "inReach/notAimed") + "/" + (why == null ? "noBrain" : why.winner()), 1, Integer::sum);
            }
            if (age > 60) for (int i = 0; i < 3; i++) for (int j = i + 1; j < 3; j++) {
                pairTicks[0]++;
                if (Math.hypot(bots.get(i).getX() - bots.get(j).getX(), bots.get(i).getZ() - bots.get(j).getZ()) < 1.0) close[0]++;
            }
            if (age < 1260) return;
            SoldierGameTests.log("MT3-CROWD readyNotSwinging=%s", blocked);
            SoldierGameTests.log("MT3-CROWD pairTicks=%d closeUnder1=%d (%.3f) dummyHits=%d", pairTicks[0], close[0], close[0] / (double) Math.max(1, pairTicks[0]), hits[0]);
            CritFixGameTests.kill(ctx, dummy);
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * 借鉴项 #6（§3.3 末）：档 3 兵对一名每 24 tick 自己起跳一次的木桩（对手想打跳劈时）。木桩过顶点那一 tick 兵已蓄满（≥ 0.9）、在触及内的，
     * 记到兵打中它（落地前）的 tick 数；落地前没打中记错过。对照 VexBot：对手下落段 ≤ 6 tick 压刀。（第一版让兵自己把木桩打飞：腾空约 10 tick、
     * 无敌 10 tick、剑冷却 12.5 tick，同一次腾空按原版不可能补第二刀，测法作废）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mt3_fallpress", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void mt3_fallpress(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 9671);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String dummy = "GtFallDummy";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, dummy, new Vec3(33.5, 1, 40.5), 90);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, apexAt = {-1};
        int[] lastHurt = {0}, missed = {0}, notReady = {0};
        double[] lastVy = {0};
        java.util.List<Integer> press = new java.util.ArrayList<>();
        Map<String, Integer> missWhy = new TreeMap<>();
        Vec3[] home = {null};
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(dummy);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                tier3(p, "base", "aim", "swing", "reaction", "jumpCrit", "pCrit");
                home[0] = t.position();
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) t.setHealth(1024);
            CritFixGameTests.command(ctx, "player " + dummy + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY(), p.getZ()));
            if (age > 40 && age % 24 == 0 && t.onGround()) CritFixGameTests.command(ctx, "player " + dummy + " jump");
            boolean hitNow = t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p;
            lastHurt[0] = t.hurtTime;
            double vy = t.getDeltaMovement().y;
            if (age > 60 && !t.onGround() && lastVy[0] > 0 && vy <= 0 && apexAt[0] < 0) {
                if (p.getAttackStrengthScale(0.5f) >= 0.9f && eyeBox(p, t) <= 3.0 && t.hurtTime == 0) apexAt[0] = age;
                else notReady[0]++;
            }
            if (apexAt[0] >= 0) {
                if (hitNow) {
                    press.add((int) (age - apexAt[0]));
                    apexAt[0] = -1;
                } else if (t.onGround()) {
                    missed[0]++;
                    var why = io.github.noncontextual.playerecho.brain.BrainSystem.why(p.getUUID());
                    missWhy.merge(why == null ? "noBrain" : why.winner() + (aimed(p, t) ? "" : "/notAimed"), 1, Integer::sum);
                    apexAt[0] = -1;
                }
            }
            lastVy[0] = vy;
            if (age % 40 == 0 && t.onGround() && t.position().distanceTo(home[0]) > 1.5) t.teleportTo(home[0].x, home[0].y, home[0].z);
            if (age < 1260) return;
            java.util.Collections.sort(press);
            SoldierGameTests.log("MT3-FALLPRESS readyAtApex=%d pressed=%d missedBeforeLanding=%d notReadyAtApex=%d delay p10/p50/p90=%s/%s/%s within6=%d missWhy=%s",
                    press.size() + missed[0], press.size(), missed[0], notReady[0],
                    press.isEmpty() ? "-" : press.get(press.size() / 10), press.isEmpty() ? "-" : press.get(press.size() / 2),
                    press.isEmpty() ? "-" : press.get(press.size() * 9 / 10), press.stream().filter(x -> x <= 6).count(), missWhy);
            CritFixGameTests.kill(ctx, dummy);
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * 跳劈节奏（批 3 对录像，§3.4）：出手表只留 critTiming 的兵（-Dplayerecho.mt3Tier 定档）对原地木桩。记每次打中时距自己上一次起跳（离地）几 tick、是否暴击；
     * 对照 11-11 剑斗：起跳到出手众数 作者 8–10 / 真人对手 7–8 / Dryshoe_ 8–9
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mt3_crit", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void mt3_crit(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9681);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String dummy = "GtCritDummy";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, dummy, new Vec3(33.5, 1, 40.5), 90);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, jumpAt = {-1};
        int[] lastHurt = {0}, crits = {0}, hits = {0};
        boolean[] wasGround = {true};
        Map<Integer, Integer> jumpToHit = new TreeMap<>();
        Vec3[] home = {null};
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(dummy);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                tier3(p, "base", "aim", "swing", "reaction", "jumpCrit");
                only(p, "critTiming");
                home[0] = t.position();
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) t.setHealth(1024);
            if (wasGround[0] && !p.onGround() && p.getDeltaMovement().y > 0.3) jumpAt[0] = age;
            wasGround[0] = p.onGround();
            boolean hitNow = t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p;
            lastHurt[0] = t.hurtTime;
            if (hitNow && age > 60) {
                hits[0]++;
                if (!p.onGround() && p.fallDistance > 0 && !p.isSprinting()) crits[0]++;
                if (jumpAt[0] >= 0 && age - jumpAt[0] <= 25) jumpToHit.merge((int) (age - jumpAt[0]), 1, Integer::sum);
            }
            // -Dplayerecho.mt3Pin=true：木桩每 tick 钉回原位（挨了击退会自己走回来的对手）；缺省每 40 tick 拉回一次
            if (Boolean.getBoolean("playerecho.mt3Pin") ? t.position().distanceTo(home[0]) > 0.3 && t.onGround()
                    : age % 40 == 0 && t.onGround() && t.position().distanceTo(home[0]) > 1.5) t.teleportTo(home[0].x, home[0].y, home[0].z);
            if (age < 1260) return;
            SoldierGameTests.log("MT3-CRIT tier=%d hits=%d critLike=%d jumpToHit=%s", Integer.getInteger("playerecho.mt3Tier", 3), hits[0], crits[0], jumpToHit);
            CritFixGameTests.kill(ctx, dummy);
            SoldierGameTests.finish(ctx);
        });
    }

    /**
     * JumpReset（反射族批 2，§3.5）：兵对一名每 15 tick 在触及内砍它一刀的木桩。每次挨打记：挨打那一 tick 之前 1 tick 内是否起跳、挨打后下一 tick 的水平速度（击退）。
     * 用 -Dplayerecho.mt3TierOverride=jumpReset:0 跑「不会」作对照；卸力的意义 = 起跳且疾跑面朝攻击方时击退被抵掉一部分（原版 jump 疾跑加 0.2）
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mt3_jumpreset", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void mt3_jumpreset(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 9691);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String dummy = "GtResetDummy";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, dummy, new Vec3(33.0, 1, 40.5), 90);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, jumpAt = {-1000}, hurtAt = {-1};
        int[] lastSelf = {0}, hurts = {0}, jumped = {0};
        String[] lastState = {"-"};
        Map<String, Integer> prevState = new TreeMap<>();
        boolean[] wasGround = {true};
        java.util.List<Double> kb = new java.util.ArrayList<>(), kbJump = new java.util.ArrayList<>();
        Vec3[] home = {null};
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(dummy);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.WOODEN_SWORD));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                tier3(p, "base", "aim", "swing", "reaction", "jumpReset");
                home[0] = t.position();
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) {
                t.setHealth(1024);
                p.setHealth(p.getMaxHealth());
            }
            if (wasGround[0] && !p.onGround() && p.getDeltaMovement().y > 0.3) jumpAt[0] = age;
            wasGround[0] = p.onGround();
            // 每 tick 记兵的状态，挨打时取上一 tick 的（JumpReset 的前提：着地、疾跑、面朝对手）
            Vec3 toT = t.position().subtract(p.position());
            double fdot = (p.getViewVector(1f).x * toT.x + p.getViewVector(1f).z * toT.z) / Math.max(1e-6, Math.hypot(toT.x, toT.z));
            String stNow = (p.onGround() ? "ground" : "air") + "/" + (p.isSprinting() ? "sprint" : "walk") + "/" + (fdot > 0.7 ? "facing" : "notFacing");
            if (hurtAt[0] >= 0 && age == hurtAt[0] + 1) {
                double h = Math.hypot(p.getDeltaMovement().x, p.getDeltaMovement().z);
                (hurtAt[0] - jumpAt[0] <= 1 ? kbJump : kb).add(h);
                hurtAt[0] = -1;
            }
            boolean selfHurt = p.hurtTime > lastSelf[0];
            lastSelf[0] = p.hurtTime;
            if (age > 60 && selfHurt) {
                hurts[0]++;
                if (age - jumpAt[0] <= 1) jumped[0]++;
                hurtAt[0] = age;
                prevState.merge(lastState[0], 1, Integer::sum);
            }
            lastState[0] = stNow;
            CritFixGameTests.command(ctx, "player " + dummy + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY() - 0.3, p.getZ()));
            if (age > 60 && age % 15 == 0) CritFixGameTests.command(ctx, "player " + dummy + " attack once");
            if (age % 40 == 0 && t.position().distanceTo(home[0]) > 1.5) t.teleportTo(home[0].x, home[0].y, home[0].z);
            if (age < 1260) return;
            SoldierGameTests.log("MT3-JUMPRESET state the tick before each hit=%s", prevState);
            SoldierGameTests.log("MT3-JUMPRESET override=%s hurts=%d jumpedAtHit=%d (%.2f) knockback after hit: jumped mean=%.3f n=%d | not jumped mean=%.3f n=%d",
                    System.getProperty("playerecho.mt3TierOverride", "-"), hurts[0], jumped[0], jumped[0] / (double) Math.max(1, hurts[0]),
                    kbJump.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN), kbJump.size(),
                    kb.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN), kb.size());
            CritFixGameTests.kill(ctx, dummy);
            SoldierGameTests.finish(ctx);
        });
    }

    /** Reproduce the sword replay's eye-to-standing-box distance and four-tick horizontal displacement. */
    @GameTest(environment = "fakesoldiers-gametest:ac_mt3_human", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600, required = false)
    public void mt3_human(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 9701);
        SoldierGameTests.arena(ctx, 3);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String dummy = "GtHumanDummy";
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        CritFixGameTests.spawn(ctx, dummy, new Vec3(36.5, 1, 40.5), 90);
        ServerPlayer[] bot = {null};
        long[] start = {-1}, lastRev = {-1};
        int[] lastHurt = {0}, hits = {0}, swings = {0}, lastSide = {0};
        var pauses = new DuelPauses();
        java.util.ArrayDeque<Vec3> trail = new java.util.ArrayDeque<>();
        java.util.List<Integer> revGaps = new java.util.ArrayList<>();
        ctx.failIfEver(() -> {
            var t = server.getPlayerList().getPlayerByName(dummy);
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null || t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                tier3(p, "base", "aim", "swing", "reaction", "jumpCrit", "strafe", "pCrit", "hitSelect", "kbDisplacement", "keepRange");
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 30 == 0) CritFixGameTests.command(ctx, "player " + dummy + ((age / 30) % 2 == 0 ? " move backward" : " move forward"));
            if (age % 30 == 0) CritFixGameTests.command(ctx, "player " + dummy + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY(), p.getZ()));
            if (age % 20 == 0) t.setHealth(1024);
            boolean hitNow = t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p;
            lastHurt[0] = t.hurtTime;
            boolean hurt = p.hurtTime > pauses.lastHurt;
            pauses.lastHurt = p.hurtTime;
            if (age <= 60) return;
            if (hitNow) hits[0]++;
            if (p.swinging && p.swingTime == 0) swings[0]++;
            trail.addLast(p.position());
            if (trail.size() > 5) trail.removeFirst();
            double d = p.position().distanceTo(t.position());
            boolean inReplayRange = DuelPauses.replayDistance(p.position(), t.position()) <= 6;
            if (trail.size() == 5) {
                Vec3 delta = trail.getLast().subtract(trail.getFirst());
                boolean still = Math.hypot(delta.x, delta.z) / 4 < 0.02;
                pauses.sample(inReplayRange, d <= 6, still, hurt, BotInput.of(p));
            }
            if (age >= 1260) {
                java.util.Collections.sort(revGaps);
                pauses.closeRun();
                ctx.assertTrue(pauses.near > 0, "no valid four-tick samples within six blocks of the replay target box");
                SoldierGameTests.log("MT3-HUMAN tier=%d stillShare=%.3f (%d/%d) hitsPerSwing=%.2f (%d/%d) strafeReversal p50=%s n=%d",
                        Integer.getInteger("playerecho.mt3Tier", 3), pauses.still / (double) pauses.near, pauses.still, pauses.near,
                        hits[0] / (double) Math.max(1, swings[0]), hits[0], swings[0], revGaps.isEmpty() ? "-" : revGaps.get(revGaps.size() / 2), revGaps.size());
                SoldierGameTests.log("MT3-HUMAN-PAUSES footStill=%d/%d runLengthCounts=%s moveByNear=%s moveByStill=%s neutralKeysNear=%d neutralKeysStill=%d hurtEventsNear=%d hurtEventsStill=%d",
                        pauses.footStill, pauses.footNear, pauses.runLengths, pauses.nearOwners, pauses.stillOwners,
                        pauses.neutralNear, pauses.neutralStill, pauses.hurtNear, pauses.hurtStill);
                CritFixGameTests.kill(ctx, dummy);
                SoldierGameTests.finish(ctx);
                return;
            }
            if (!inReplayRange || trail.size() < 5) return;
            Vec3 to = t.position().subtract(p.position()), a4 = trail.getFirst(), b4 = trail.getLast();
            double len = Math.max(1e-6, Math.hypot(to.x, to.z)), mx = (b4.x - a4.x) / 4, mz = (b4.z - a4.z) / 4;
            double lat = (mx * -to.z + mz * to.x) / len;
            int side = lat > 0.03 ? 1 : lat < -0.03 ? -1 : 0;
            if (side != 0 && side != lastSide[0]) {
                if (lastSide[0] != 0 && lastRev[0] >= 0) revGaps.add((int) (age - lastRev[0]));
                lastRev[0] = age;
                lastSide[0] = side;
            }
        });
    }

    private static final class DuelPauses {
        int near, still, footNear, footStill, run, lastHurt, hurtNear, hurtStill, neutralNear, neutralStill;
        final java.util.Map<Integer,Integer> runLengths = new java.util.TreeMap<>();
        final java.util.Map<String,Integer> nearOwners = new java.util.TreeMap<>(), stillOwners = new java.util.TreeMap<>();

        // tools/replay/duel_profile.py reconstructs a standing 0.6 x 1.8 box and a 1.62 eye from feet samples.
        static double replayDistance(Vec3 bot, Vec3 target) {
            double dx = Math.max(0, Math.abs(bot.x - target.x) - .3);
            double dz = Math.max(0, Math.abs(bot.z - target.z) - .3);
            double eye = bot.y + 1.62;
            double dy = Math.max(0, Math.max(target.y - eye, eye - (target.y + 1.8)));
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        void sample(boolean inRange, boolean inFootRange, boolean stopped, boolean hurt, BotInput input) {
            if (inFootRange) {
                footNear++;
                if (stopped) footStill++;
            }
            if (inRange) {
                near++;
                String owner = input.moveBy == null ? "(none)" : input.moveBy;
                nearOwners.merge(owner, 1, Integer::sum);
                boolean neutral = input.forward == 0 && input.strafe == 0;
                if (neutral) neutralNear++;
                if (hurt) hurtNear++;
                if (stopped) {
                    still++;
                    run++;
                    stillOwners.merge(owner, 1, Integer::sum);
                    if (neutral) neutralStill++;
                    if (hurt) hurtStill++;
                    return;
                }
            }
            closeRun();
        }

        void closeRun() {
            if (run > 0) runLengths.merge(run, 1, Integer::sum);
            run = 0;
        }
    }
}
