package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.brain.assign.TierPins;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InputWriter;
import io.github.noncontextual.playerecho.dev.BenchStats;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.melee.MainSlot;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * F6 瞄准跟踪夹具（docs/design/shield_axe_093.md「F6」）：测量，不是门槛（required = false）。
 * 一名最好的兵（bestBot + 各技能档钉成 tier，同 NullMirrorGameTests 的钉法）对一名不还手的敌方假人。兵水平方向钉在原地（gtmixin/AimPinMixin，
 * 照常决策、按键、起跳，身体不平移），靶子每 tick 按路径放到以兵为圆心、半径 R 的圆上，切向速度 v、每 flip tick 换向（0 = 不换向，稳定绕圈），
 * 始终面朝兵。靶子血 1024、下界合金胸甲、击退抗性 1：兵照常出手、能打中，但打不死、打不飞，跟踪不受干扰。
 * 段（每段一份 CSV，前 WARM tick 是过渡）：v ∈ {0.11, 0.28} × flip ∈ {12, 30, 0}；跳跃（v 0.11、flip 30、每 12 tick 起跳）；
 * 瞬转对照（BotInput.aim = null：输入层直接转到申请的朝向，去掉转头模型，只作分解用）。另一组（extra）R = 2.8：
 * kb（允许击退：击退抗性 0，击退位移按地面摩擦衰减后以 0.11 格 / tick 走回路径）与 free（兵不钉，靶子仍绕兵出生点的固定圆）。
 * 每 tick 在兵决策之后（BrainSystem.tape）写一行：真实 / 客户端画出来的碰撞箱、兵的朝向与申请的朝向、快照的准星 / 触及 / 视图延迟 / 延迟视图位置与速度、
 * 外推的箱子中心、视角与左键通道的赢家、转头模型的状态。CSV 在 &lt;bench 目录&gt;/aimtrack/，离线 tools/replay/aim_track.py。
 */
public class AimTrackGameTests {
    /** AimPinMixin 读：水平钉住的实体 */
    public static final Set<Entity> PINNED = ConcurrentHashMap.newKeySet();

    static final int WARM = 20, MEASURE = 360, SETTLE = 60;

    record Seg(String name, double v, int flip, int jump, boolean kb, boolean free, int ticks) {
        Seg(String name, double v, int flip) {
            this(name, v, flip, 0, false, false, WARM + MEASURE);
        }
    }

    static final List<Seg> PINNED_SEGS = List.of(
            new Seg("v11_f12", 0.11, 12), new Seg("v11_f30", 0.11, 30), new Seg("v11_f0", 0.11, 0),
            new Seg("v28_f12", 0.28, 12), new Seg("v28_f30", 0.28, 30), new Seg("v28_f0", 0.28, 0),
            new Seg("v11_f30_jump", 0.11, 30, 12, false, false, WARM + MEASURE),
            new Seg("v11_f12_rep", 0.11, 12), new Seg("v11_f30_rep", 0.11, 30));
    static final List<Seg> EXTRA_SEGS = List.of(
            new Seg("v11_f30_kb", 0.11, 30, 0, true, false, WARM + 600),
            new Seg("v11_f30_free", 0.11, 30, 0, false, true, WARM + 600));

    @GameTest(environment = "fakesoldiers-gametest:aim_track_t3_d20", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4200, required = false)
    public void aim_track_t3_d20(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; run(ctx, 3, 2.0, PINNED_SEGS, "d20", 9601);}

    @GameTest(environment = "fakesoldiers-gametest:aim_track_t3_d28", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4200, required = false)
    public void aim_track_t3_d28(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; run(ctx, 3, 2.8, PINNED_SEGS, "d28", 9602);}

    @GameTest(environment = "fakesoldiers-gametest:aim_track_t3_extra", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800, required = false)
    public void aim_track_t3_extra(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; run(ctx, 3, 2.8, EXTRA_SEGS, "d28", 9603);}

    @GameTest(environment = "fakesoldiers-gametest:aim_track_t2_d20", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4200, required = false)
    public void aim_track_t2_d20(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; run(ctx, 2, 2.0, PINNED_SEGS, "d20", 9611);}

    @GameTest(environment = "fakesoldiers-gametest:aim_track_t2_d28", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4200, required = false)
    public void aim_track_t2_d28(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; run(ctx, 2, 2.8, PINNED_SEGS, "d28", 9612);}

    @GameTest(environment = "fakesoldiers-gametest:aim_track_t2_extra", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800, required = false)
    public void aim_track_t2_extra(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; run(ctx, 2, 2.8, EXTRA_SEGS, "d28", 9613);}

    @GameTest(environment = "fakesoldiers-gametest:aim_track_t1_d20", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4200, required = false)
    public void aim_track_t1_d20(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; run(ctx, 1, 2.0, PINNED_SEGS, "d20", 9621);}

    @GameTest(environment = "fakesoldiers-gametest:aim_track_t1_d28", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4200, required = false)
    public void aim_track_t1_d28(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; run(ctx, 1, 2.8, PINNED_SEGS, "d28", 9622);}

    @GameTest(environment = "fakesoldiers-gametest:aim_track_t1_extra", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1800, required = false)
    public void aim_track_t1_extra(GameTestHelper ctx) { if (!GtBots.requireCarpet(ctx)) return; run(ctx, 1, 2.8, EXTRA_SEGS, "d28", 9623);}

    static final String HEADER = "case,seg,tier,R,v,flip,tick,age,dir,sinceFlip,phi,"
            + "sx,sy,sz,eyeY,yaw,pitch,nyaw,npitch,wantYaw,reqYaw,reqPitch,lookBy,look,aimTol,aimSteady,aimMoving,aimOff,aimErr,atX,atY,atZ,"
            + "tx,ty,tz,tGround,tHurt,cx,cminY,cz,"
            + "need,hasT,vis,inReach,xh,seenOn,realOn,vd,epx,epy,epz,evx,evy,evz,eGround,kpred,px,py,pz,"
            + "mouseL,slot,due,clicked,report,prog,sinceSwing,selfGround,using,selfVy";

    private static void run(GameTestHelper ctx, int tier, double radius, List<Seg> segs, String dtag, long seed) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 4);
        PINNED.clear();
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String target = "GtAim" + tier + (segs == EXTRA_SEGS ? "X" : dtag.substring(1));
        String label = "t" + tier + "_" + (segs == EXTRA_SEGS ? "x" : dtag);
        net.minecraft.world.phys.Vec3 spawnRel = new net.minecraft.world.phys.Vec3(30.5, 1, 40.5);
        SoldierGameTests.spawn(ctx, spawnRel, -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        ServerPlayer[] tgt = {null};
        // 阶段：0 等兵 / 1 等靶子 / 2 安顿 / 3 测量 / 4 完
        long[] st = {0, 0};
        double[] anchor = new double[3];
        // 路径状态：φ（弧度）、方向、换向后 tick 数、段号、段内 tick；击退位移与速度
        double[] path = {0, 1, 0};
        int[] seg = {-1, 0};
        double[] kb = {0, 0, 0, 0};
        BufferedWriter[] out = {null};
        int[] rows = {0};
        Path dir = BenchStats.dir().resolve("aimtrack");
        ctx.failIfEver(() -> {
            if (st[0] == 4) return;
            if (st[0] == 0) {
                if ((bot[0] = SoldierGameTests.unit(ctx)) == null) return;
                var p = bot[0];
                TierPins.tierHabits(tier).forEach(NullArmy.unitOf(p).habits.profile()::override);
                anchor[0] = p.getX();
                anchor[1] = p.getY();
                anchor[2] = p.getZ();
                PINNED.add(p);
                CritFixGameTests.spawn(ctx, target, ctx.relativeVec(new net.minecraft.world.phys.Vec3(anchor[0] + radius, anchor[1], anchor[2])), 90);
                st[0] = 1;
                return;
            }
            var p = bot[0];
            if (st[0] == 1) {
                var t = server.getPlayerList().getPlayerByName(target);
                if (t == null || t.tickCount < 3) return;
                tgt[0] = t;
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                t.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                var prof = NullArmy.unitOf(p).habits.profile();
                SoldierGameTests.log("AIM-TRACK %s soldier=%s tier.aim=%.1f tier.reaction=%.1f tier.base=%.1f aim.speed=%.3f aim.sensitivity=%.3f cooldownTarget=%.2f", label,
                        p.getName().getString(), prof.num("tier.aim", -1), prof.num("tier.reaction", -1), prof.num("tier.base", -1),
                        prof.num("aim.speed", 1), prof.num("aim.sensitivity", 0.45), prof.num("cooldownTarget", 0.9));
                st[0] = 2;
                st[1] = ctx.getTick();
                return;
            }
            var t = tgt[0];
            if (!p.isAlive() || !t.isAlive()) throw SoldierGameTests.error(ctx, "AIM-TRACK %s: soldier or target died", label);
            if (ctx.getTick() % 20 == 0) t.setHealth(1024);
            if (st[0] == 2) {
                place(t, p, anchor, radius, path[0], kb);
                if (ctx.getTick() - st[1] < SETTLE) return;
                st[0] = 3;
                seg[0] = -1;
                seg[1] = Integer.MAX_VALUE;
                BrainSystem.tape = (id, b) -> {
                    if (out[0] == null || !id.equals(p.getUUID())) return;
                    try {
                        out[0].write(row(label, segs.get(seg[0]), tier, radius, seg[1], path, p, t, b));
                        out[0].newLine();
                        rows[0]++;
                    } catch (IOException | RuntimeException e) {
                        SoldierGameTests.log("AIM-TRACK %s row failed: %s", label, e);
                        out[0] = null;
                    }
                };
            }
            // 段切换
            if (seg[0] < 0 || seg[1] >= segs.get(seg[0]).ticks()) {
                close(out, label, seg[0] < 0 ? null : segs.get(seg[0]), rows);
                seg[0]++;
                seg[1] = 0;
                if (seg[0] >= segs.size()) {
                    BrainSystem.tape = null;
                    PINNED.clear();
                    st[0] = 4;
                    CritFixGameTests.kill(ctx, target);
                    SoldierGameTests.finish(ctx);
                    return;
                }
                Seg s = segs.get(seg[0]);
                t.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(s.kb() ? 0 : 1);
                kb[0] = kb[1] = kb[2] = kb[3] = 0;
                if (s.free()) PINNED.remove(p);
                else PINNED.add(p);
                try {
                    Files.createDirectories(dir);
                    out[0] = Files.newBufferedWriter(dir.resolve(label + "_" + s.name() + ".csv"), StandardCharsets.UTF_8);
                    out[0].write(HEADER);
                    out[0].newLine();
                    rows[0] = 0;
                } catch (IOException e) {
                    throw new IllegalStateException("aim track csv", e);
                }
            }
            Seg s = segs.get(seg[0]);
            // 路径推进：本 tick 的位置 = 上一 tick 的 φ 加一步；flip 到点换向
            if (s.flip() > 0 && path[2] >= s.flip()) {
                path[1] = -path[1];
                path[2] = 0;
            }
            path[0] += path[1] * s.v() / radius;
            path[2]++;
            if (s.jump() > 0 && seg[1] % s.jump() == 0 && t.onGround()) CritFixGameTests.command(ctx, "player " + target + " jump");
            if (s.kb()) {
                net.minecraft.world.phys.Vec3 v = t.getDeltaMovement();
                if (Math.hypot(v.x, v.z) > 0.08) {
                    kb[2] = v.x;
                    kb[3] = v.z;
                }
                kb[0] += kb[2];
                kb[1] += kb[3];
                kb[2] *= 0.546;
                kb[3] *= 0.546;
                if (Math.hypot(kb[2], kb[3]) < 0.02) {
                    kb[2] = kb[3] = 0;
                    double off = Math.hypot(kb[0], kb[1]);
                    double back = Math.min(off, 0.11);
                    if (off > 1e-9) {
                        kb[0] -= kb[0] / off * back;
                        kb[1] -= kb[1] / off * back;
                    }
                }
            }
            place(t, p, anchor, radius, path[0], kb);
            seg[1]++;
        });
    }

    /** 靶子放到圆上（圆心 = 兵的出生点，兵钉着时就是兵），水平速度清零（竖直照常：跳、击退的上抛），面朝兵的眼睛 */
    private static void place(ServerPlayer t, ServerPlayer p, double[] anchor, double radius, double phi, double[] kb) {
        double x = anchor[0] + radius * Math.cos(phi) + kb[0], z = anchor[2] + radius * Math.sin(phi) + kb[1];
        t.setPos(x, t.getY(), z);
        net.minecraft.world.phys.Vec3 v = t.getDeltaMovement();
        t.setDeltaMovement(0, v.y, 0);
        double dx = p.getX() - x, dz = p.getZ() - z, dy = p.getEyeY() - t.getEyeY();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)), pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        t.setYRot(yaw);
        t.setYHeadRot(yaw);
        t.setYBodyRot(yaw);
        t.setXRot(pitch);
    }

    private static void close(BufferedWriter[] out, String label, Seg s, int[] rows) {
        if (out[0] == null) return;
        try {
            out[0].close();
        } catch (IOException ignored) {
        }
        out[0] = null;
        if (s != null) SoldierGameTests.log("AIM-TRACK %s %s rows=%d", label, s.name(), rows[0]);
    }

    private static String f(double v) {
        return Double.isNaN(v) ? "NA" : String.format(Locale.ROOT, "%.4f", v);
    }

    /** 兵决策完的一行（BrainSystem.tape）：列见 HEADER */
    private static String row(String label, Seg s, int tier, double radius, int age, double[] path, ServerPlayer p, ServerPlayer t, Brain b) {
        StringBuilder r = new StringBuilder(640);
        r.append(label).append(',').append(s.name()).append(',').append(tier).append(',').append(radius).append(',').append(s.v()).append(',').append(s.flip())
                .append(',').append(p.level().getServer().getTickCount()).append(',').append(age).append(',').append((int) path[1]).append(',')
                .append((int) path[2]).append(',').append(f(Math.toDegrees(path[0])));
        BotInput in = BotInput.of(p);
        net.minecraft.world.phys.Vec3 eye = p.getEyePosition();
        // 视角通道这一捆的值（Aim：申请的世界点；Look：直接给的朝向）
        Vec3 at = null;
        float reqYaw = Float.NaN, reqPitch = Float.NaN;
        @SuppressWarnings("unchecked") List<Intent> granted = BrainProbe.legacyOf(b, "arbiter.granted()", List.class);
        for (Intent it : granted)
            if (it.has(Channel.LOOK)) {
                Object v = it.get(Channel.LOOK);
                if (v instanceof Aim a) {
                    at = a.at();
                    net.minecraft.world.phys.Vec3 d = new net.minecraft.world.phys.Vec3(at.x() - eye.x, at.y() - eye.y, at.z() - eye.z);
                    reqYaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
                    reqPitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z)));
                } else if (v instanceof InputWriter.Look l) {
                    reqYaw = l.yaw();
                    reqPitch = l.pitch();
                }
                break;
            }
        var aim = in.aim;
        int off = aim == null ? -1 : BrainProbe.legacyOf(aim, "off", Integer.class);
        r.append(',').append(f(p.getX())).append(',').append(f(p.getY())).append(',').append(f(p.getZ())).append(',').append(f(eye.y))
                .append(',').append(f(p.getYRot())).append(',').append(f(p.getXRot())).append(',').append(f(in.look ? in.yaw : Double.NaN))
                .append(',').append(f(in.look ? in.pitch : Double.NaN)).append(',').append(f(in.look ? in.wantYaw : Double.NaN))
                .append(',').append(f(reqYaw)).append(',').append(f(reqPitch)).append(',').append(in.lookBy == null ? "-" : in.lookBy)
                .append(',').append(in.look ? 1 : 0).append(',').append(f(in.aimTol)).append(',').append(in.aimSteady ? 1 : 0)
                .append(',').append(aim != null && aim.moving() ? 1 : 0).append(',').append(off).append(',').append(f(aim == null ? Double.NaN : aim.errorYaw()))
                .append(',').append(f(at == null ? Double.NaN : at.x())).append(',').append(f(at == null ? Double.NaN : at.y())).append(',')
                .append(f(at == null ? Double.NaN : at.z()));
        AABB seen = Sight.seenBox(p, t);
        r.append(',').append(f(t.getX())).append(',').append(f(t.getY())).append(',').append(f(t.getZ())).append(',').append(t.onGround() ? 1 : 0)
                .append(',').append(t.hurtTime).append(',').append(f((seen.minX + seen.maxX) / 2)).append(',').append(f(seen.minY)).append(',')
                .append(f((seen.minZ + seen.maxZ) / 2));
        Snapshot sn = b.snap();
        Snapshot.EnemyView e = sn == null ? null : sn.target();
        r.append(',').append(sn == null ? "-" : String.valueOf(sn.need));
        if (e == null || e.id != t.getId()) {
            r.append(",0,NA,NA,NA,NA,NA,NA,NA,NA,NA,NA,NA,NA,NA,NA,NA,NA,NA");
        } else {
            double k = Math.max(0, e.viewDelay - Snapshot.EnemyView.CLIENT_LAG + 1.5);
            double aimTier = NullArmy.unitOf(p).habits.profile().num("tier.aim", 2);
            Vec3 pred = aimTier >= 3 ? io.github.noncontextual.playerecho.brain.skill.MaceKit.physics(sn, e, k) : e.pos.add(e.lead().scale(k));
            r.append(",1,").append(e.visible ? 1 : 0).append(',').append(e.inReach ? 1 : 0).append(',').append(e.crosshair ? 1 : 0).append(',')
                    .append(e.inReach && Sight.aimsAt(p, t) ? 1 : 0).append(',').append(Crosshair.aimsAtReal(p, t) ? 1 : 0).append(',').append(e.viewDelay)
                    .append(',').append(f(e.pos.x())).append(',').append(f(e.pos.y())).append(',').append(f(e.pos.z()))
                    .append(',').append(f(e.estVel.x())).append(',').append(f(e.estVel.y())).append(',').append(f(e.estVel.z()))
                    .append(',').append(e.onGround ? 1 : 0).append(',').append(f(k)).append(',').append(f(pred.x())).append(',').append(f(pred.y()))
                    .append(',').append(f(pred.z()));
        }
        BotUnit u = NullArmy.unitOf(p);
        MainSlot slot = u == null || u.shadow == null ? null : u.shadow.engage;
        SkillRun run = slot == null ? null : slot.current();
        String key = slot == null ? null : slot.currentKey();
        long planned = run == null ? IntentOwner.NO_PLAN : run.plannedAttack;
        long tick = sn == null ? 0 : sn.tick;
        r.append(',').append(b.channelOwner(Channel.MOUSE_L)).append(',').append(key == null ? "-" : key).append(',')
                .append(planned == IntentOwner.NO_PLAN ? "NA" : Long.toString(planned - tick)).append(',').append(slot != null && slot.pendingConfirm() ? 1 : 0)
                .append(',').append(sn == null ? "-" : String.valueOf(sn.report.attack)).append(',').append(f(p.getAttackStrengthScale(0.5f)))
                .append(',').append(sn == null ? -1 : sn.self.sinceSwing).append(',').append(p.onGround() ? 1 : 0).append(',').append(p.isUsingItem() ? 1 : 0)
                .append(',').append(f(p.getDeltaMovement().y));
        return r.toString();
    }
}
