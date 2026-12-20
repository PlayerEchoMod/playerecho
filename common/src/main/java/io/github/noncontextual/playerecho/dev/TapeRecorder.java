package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.BrainSystem;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.MeleeTrace;
import io.github.noncontextual.playerecho.brain.skill.melee.MainSlot;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;

/**
 * 开发服测量用的逐 tick 记录（docs/ENGINEERING.md §6 B1，近战决策见 docs/design/melee_trace.md）：所有玩家实体的位置、朝向、手持、是否在用盾、血量、图腾使用次数，
 * 这一 tick 的伤害事件，以及有大脑的兵每 tick 决策后的近战状态。离线脚本按 replay_2026-10-26 的定义算拟人指标、tools/replay/melee_trace.py 分桶。只在 debug 下开。
 * 行格式：
 * P,tick,id,name,unit,world,x,y,z,yaw,pitch,use,main,off,hp,abs,totems,onGround,sprint,sneak；
 * Q,tick,id,headYaw,bodyYaw,cooldown,blocking,shieldCd,useTime,fall,vx,vy,vz,hurtTime,slot（紧跟同一名的 P 行）；
 * H,tick,victim,attacker,type（PlayerEntity.applyDamage HEAD）；
 * A,tick,victim,attacker,type,amount,using,blocking,shieldCd,angleDeg,atkFall,atkGround,atkSprint,atkMain,victimHpAbs,victimHurtTime,victimRegen
 * （Fabric ALLOW_DAMAGE：原版与 VexBot 自己的伤害管线都触发，含被无敌帧吃掉的那一下）；
 * B,tick,victim,base,taken,blocked（Fabric AFTER_DAMAGE：只有原版管线）；
 * M 行见 MeleeTrace（BrainSystem.tape，每名兵决策完一行）；有锤的兵紧跟一行 X（锤战状态，见 maceRow）；
 * U,tick,id,key=value;…（每名兵在本磁带里第一行 M 之前一次：拟真对照用的每兵习惯与档，键见 HABITS；tools/replay/tape_profile.py 读）。
 */
public final class TapeRecorder {
    private static BufferedWriter out;
    private static MinecraftServer server;
    /** U 行写的习惯（design/sword_realism.md 拟真 R1 / R3 / R5 与档） */
    static final java.util.List<String> HABITS = java.util.List.of("knockShare", "postHitJump.p", "postHitJump.mu", "tier.base", "tier.sprintReset", "tier.jumpCrit", "tier.tradeHit");
    /** 本磁带已写过 U 行的实体 id */
    private static final java.util.Set<Integer> habitsWritten = new java.util.HashSet<>();
    private static boolean hooked;

    private TapeRecorder() {}

    static boolean active() {
        return out != null;
    }

    public static void start(Path file) throws IOException {
        stop();
        if (!hooked) {
            hooked = true;
            Hooks.ALLOW_DAMAGE.register((e, src, amount) -> {
                allow(e, src, amount);
                return true;
            });
            Hooks.AFTER_DAMAGE.register((e, src, base, taken, blocked) -> {
                if (out == null || !(e instanceof ServerPlayer p)) return;
                try {
                    out.write(String.format(Locale.ROOT, "B,%d,%d,%.3f,%.3f,%d%n", p.level().getServer().getTickCount(), p.getId(), base, taken, blocked ? 1 : 0));
                } catch (IOException ex) {
                    stop();
                }
            });
        }
        out = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
        habitsWritten.clear(); maceHabitsWritten.clear();
        BrainSystem.tape = TapeRecorder::melee;
        io.github.noncontextual.playerecho.brain.skill.melee.ClickProbe.on = true;
    }

    /** 陪练自动开的磁带（PvpSpar）：不要求 debug；已有手动磁带在记时不抢，返回 false */
    private static boolean auto;

    public static boolean startAuto(Path file) throws IOException {
        if (out != null) return false;
        Files.createDirectories(file.getParent());
        start(file);
        auto = true;
        return true;
    }

    /** 只停自动开的那一份；手动磁带不动 */
    public static void stopAuto() {
        if (auto) stop();
    }

    public static void stop() {
        auto = false;
        habitsWritten.clear(); maceHabitsWritten.clear();
        BrainSystem.tape = null;
        io.github.noncontextual.playerecho.brain.skill.melee.ClickProbe.on = false;
        server = null;
        if (out == null) return;
        try {
            out.close();
        } catch (IOException ignored) {
        }
        out = null;
    }

    public static void tick(MinecraftServer server) {
        if (out == null) return;
        if (!InputSession.debug && !auto) {
            stop();
            return;
        }
        TapeRecorder.server = server;
        int t = server.getTickCount();
        try {
            for (ServerLevel w : server.getAllLevels()) {
                String wk = w.dimension().identifier().getPath();
                for (ServerPlayer p : w.players()) {
                    if (!p.isAlive()) continue;
                    String use = !p.isUsingItem() ? "-" : p.getUseItem().is(Items.SHIELD) ? "S" : "U";
                    out.write(String.format(Locale.ROOT, "P,%d,%d,%s,%d,%s,%.3f,%.3f,%.3f,%.2f,%.2f,%s,%s,%s,%.1f,%.1f,%d,%d,%d,%d%n", t, p.getId(),
                            p.getName().getString(), BotInput.active(p) != null ? 1 : 0, wk, p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot(),
                            use, item(p.getMainHandItem()), item(p.getOffhandItem()), p.getHealth(), p.getAbsorptionAmount(),
                            p.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING)), p.onGround() ? 1 : 0,
                            p.isSprinting() ? 1 : 0, p.isShiftKeyDown() ? 1 : 0));
                    Vec3 v = p.getDeltaMovement();
                    out.write(String.format(Locale.ROOT, "Q,%d,%d,%.2f,%.2f,%.3f,%d,%d,%d,%.3f,%.3f,%.3f,%.3f,%d,%d%n", t, p.getId(), p.getYHeadRot(), p.yBodyRot,
                            p.getAttackStrengthScale(0.5f), p.getItemBlockingWith() != null ? 1 : 0, shieldCooling(p) ? 1 : 0,
                            p.isUsingItem() ? p.getTicksUsingItem() : -1, p.fallDistance, v.x, v.y, v.z, p.hurtTime, p.getInventory().getSelectedSlot()));
                }
            }
        } catch (IOException e) {
            ModLog.LOG.error("tape write failed", e);
            stop();
        }
    }

    /** BrainSystem.tape：一名兵决策完写一行 M；出错只停磁带，不让异常进大脑的恢复路径 */
    private static void melee(UUID id, Brain b) {
        if (out == null || server == null) return;
        try {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p == null) return;
            BotUnit u = NullArmy.unitOf(p);
            MainSlot slot = u == null || u.shadow == null ? null : u.shadow.engageState();
            var footwork = u == null || u.shadow == null ? null : u.shadow.footworkState();
            SkillRun run = slot == null ? null : slot.current();
            if (u != null && habitsWritten.add(p.getId())) {
                StringBuilder h = new StringBuilder();
                for (String k : HABITS) {
                    double v = u.habits.profile().num(k, Double.NaN);
                    if (!Double.isNaN(v)) h.append(h.length() == 0 ? "" : ";").append(k).append('=').append(String.format(Locale.ROOT, "%.3f", v));
                }
                out.write(String.format(Locale.ROOT, "U,%d,%d,%s%n", server.getTickCount(), p.getId(), h));
            }
            out.write(MeleeTrace.row(server.getTickCount(), p.getId(), b.snap(), slot == null ? null : slot.currentKey(), run == null ? IntentOwner.NO_PLAN : run.plannedAttack,
                    slot != null && slot.pendingConfirm(), b.channelOwner(Channel.MOUSE_L), b.channelOwner(Channel.LOOK), b.channelOwner(Channel.MOVE_PLANAR),
                    footwork == null ? null : footwork.style()));
            out.write(System.lineSeparator());
            var probe = footwork == null ? null : footwork.probe;
            if (probe != null && probe.tick == b.snap().tick) {
                out.write(clickRow(server.getTickCount(), p, b.snap(), probe));
                out.write(System.lineSeparator());
            }
            MacePack pack = u == null ? null : MacePack.LIVE.get(u.id);
            if (pack != null && pack.slot != null && pack.snap != null) {
                if (maceHabitsWritten.add(p.getId())) {
                    out.write(habitRow(server.getTickCount(), p.getId(), pack.habits.profile()));
                    out.write(System.lineSeparator());
                }
                out.write(maceRow(server.getTickCount(), p.getId(), b.snap(), pack));
                out.write(System.lineSeparator());
            }
        } catch (IOException | RuntimeException e) {
            ModLog.LOG.error("tape M row failed", e);
            stop();
        }
    }

    /**
     * 出手门诊断 K 行（design/sword_edge.md §1；本 tick 有出手技能问过 MeleeSkill.aimed 时紧跟 M 行）：
     * K,tick,id,skill,path,perr,tol,box,waited,patience,eyeX,eyeY,eyeZ,yaw,pitch,feetX,feetY,feetZ,atX,atY,atZ,viewX,viewY,viewZ,vd,
     * seenMinX,seenMinY,seenMinZ,seenMaxX,seenMaxY,seenMaxZ,srvMinX,…,srvMaxZ。path 见 ClickProbe；feet = 兵外推后的箱子脚下，at = 瞄准点，
     * view = 延迟视图里的脚下位置；seen = 兵的客户端画出来的碰撞箱（准星与左键打的那个，只在本 tick 已读过、读它不改录像带时写，否则 NA），srv = 服务端碰撞箱
     */
    static String clickRow(long tick, ServerPlayer p, io.github.noncontextual.playerecho.brain.core.Snapshot s,
                           io.github.noncontextual.playerecho.brain.skill.melee.ClickProbe k) {
        var t = s.target();
        StringBuilder b = new StringBuilder(320);
        b.append(String.format(Locale.ROOT, "K,%d,%d,%s,%c,%.2f,%.2f,%d,%d,%d,%.3f,%.3f,%.3f,%.2f,%.2f", tick, p.getId(), k.skill, k.path, k.perr, k.tol,
                k.box ? 1 : 0, k.waited, k.patience, p.getX(), p.getEyeY(), p.getZ(), p.getYRot(), p.getXRot()));
        for (var v : new io.github.noncontextual.playerecho.brain.core.Vec3[]{k.feet, k.at, t == null ? null : t.pos})
            b.append(v == null ? ",NA,NA,NA" : String.format(Locale.ROOT, ",%.3f,%.3f,%.3f", v.x(), v.y(), v.z()));
        b.append(',').append(t == null ? "NA" : Integer.toString(t.viewDelay));
        var e = t == null ? null : p.level().getEntity(t.id);
        net.minecraft.world.phys.AABB seen = e != null && Sight.seenBoxQuiet(p, e) ? Sight.seenBox(p, e) : null;
        for (var x : new net.minecraft.world.phys.AABB[]{seen, e == null ? null : e.getBoundingBox()})
            b.append(x == null ? ",NA,NA,NA,NA,NA,NA" : String.format(Locale.ROOT, ",%.3f,%.3f,%.3f,%.3f,%.3f,%.3f", x.minX, x.minY, x.minZ, x.maxX, x.maxY, x.maxZ));
        return b.toString();
    }

    /** 这一份磁带已写过 Y 行的兵 */
    private static final java.util.Set<Integer> maceHabitsWritten = new java.util.HashSet<>();
    /** Y 行的习惯键（锤战选招与连段相关的每兵抽值；缺的写 NA） */
    static final String[] HABIT_KEYS = {"windJump.minHp", "engage.air", "mace.opener.elytra", "mace.opener.windJump", "mace.opener.ground",
            "mace.opener.pearlWind", "chain.use", "diveRedive.use", "mace.decideEvery", "maceShield.use", "stunSlam.use", "tier.maceSmash", "tier.glide",
            "tier.windThrow", "tier.firework", "tier.axeBreak", "tier.quickSwap", "tier.maceDefence", "tier.base"};

    /** 每兵每份磁带一行 Y（第一次写 X 行之前）：Y,tick,id,键=值;…（HABIT_KEYS 顺序） */
    static String habitRow(long tick, int id, io.github.noncontextual.playerecho.brain.data.HabitView h) {
        StringBuilder b = new StringBuilder("Y,").append(tick).append(',').append(id).append(',');
        for (int i = 0; i < HABIT_KEYS.length; i++) {
            double v = h.num(HABIT_KEYS[i], Double.NaN);
            b.append(i == 0 ? "" : ";").append(HABIT_KEYS[i]).append('=').append(Double.isNaN(v) ? "NA" : String.format(Locale.ROOT, "%.3f", v));
        }
        return b.append(";mace.groundWeapon=").append(h.str("mace.groundWeapon", "NA")).toString();
    }

    /**
     * 锤战状态 X 行（docs/design/mace_mirror.md §2；有锤的兵紧跟它的 M 行，只读）：
     * X,tick,id,engage（EngageSlot.state：宏键：阶段 或 模式）,last（上一次宏的结局）,winds,fireworks,pearls（快捷栏数量）,windCd,pearlCd,
     * food,hpLow,defendOnly,def（MaceDefence.traceState）,tdy（目标高 − 自己）,tground,tglide,tmain（看到的目标主手类）,headroom,smashSwings,smashHits,
     * block（出锤反射这一 tick 没出手的原因 AirSmash.Block）
     */
    static String maceRow(long tick, int id, io.github.noncontextual.playerecho.brain.core.Snapshot s, MacePack pack) {
        var m = s.mace;
        var t = s.target();
        var cd = s.self.itemCooldowns;
        String def = pack.maceDefence == null ? "?" : pack.maceDefence.traceState(s.tick);
        return String.format(Locale.ROOT, "X,%d,%d,%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%s,%s,%s,%s,%s,%.1f,%d,%d,%s", tick, id, pack.slot.state(), pack.slot.last(),
                m.winds, m.fireworks, m.pearls, cd.containsKey("minecraft:wind_charge") ? 1 : 0, cd.containsKey("minecraft:ender_pearl") ? 1 : 0,
                s.self.food, s.hpLow ? 1 : 0, s.combatDefendOnly ? 1 : 0, def,
                t == null ? "NA" : String.format(Locale.ROOT, "%.2f", t.pos.y() - s.self.pos.y()), t == null ? "NA" : t.onGround ? "1" : "0",
                t == null ? "NA" : t.gliding ? "1" : "0", t == null || t.mainHandClass == null ? "-" : t.mainHandClass, m.headroom,
                pack.smash == null ? 0 : pack.smash.swings(), pack.smash == null ? 0 : pack.smash.hits(), pack.smash == null ? "-" : pack.smash.block().name());
    }

    /** PlayerEntity.applyDamage HEAD（玩家实体，含抗性吃掉的伤害）：记一行 H */
    public static void damage(LivingEntity e, DamageSource src) {
        if (out == null || !(e instanceof ServerPlayer p)) return;
        int a = src.getEntity() == null ? -1 : src.getEntity().getId();
        try {
            out.write(String.format(Locale.ROOT, "H,%d,%d,%d,%s%n", p.level().getServer().getTickCount(), p.getId(), a,
                    src.typeHolder().getRegisteredName()));
        } catch (IOException ex) {
            stop();
        }
    }

    /** ALLOW_DAMAGE：记一行 A；angleDeg = 受害者头朝向与「受害者 → 伤害来源位置」的水平夹角（没有来源位置为 −1），攻击者不是玩家时 atk* 为 −1 / - */
    private static void allow(LivingEntity e, DamageSource src, float amount) {
        if (out == null || !(e instanceof ServerPlayer p)) return;
        var at = src.getEntity();
        double ang = -1;
        Vec3 sp = src.getSourcePosition();
        if (sp != null) {
            Vec3 look = Vec3.directionFromRotation(0, p.getYHeadRot());
            Vec3 d = sp.subtract(p.position());
            d = new Vec3(d.x, 0, d.z).normalize();
            ang = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, d.dot(look)))));
        }
        ServerPlayer ap = at instanceof ServerPlayer sa ? sa : null;
        try {
            out.write(String.format(Locale.ROOT, "A,%d,%d,%d,%s,%.3f,%d,%d,%d,%.1f,%.3f,%d,%d,%s,%.2f,%d,%d%n", p.level().getServer().getTickCount(), p.getId(),
                    at == null ? -1 : at.getId(), src.typeHolder().getRegisteredName(), amount, p.isUsingItem() ? 1 : 0, p.getItemBlockingWith() != null ? 1 : 0,
                    shieldCooling(p) ? 1 : 0, ang, ap == null ? -1.0 : ap.fallDistance, ap == null ? -1 : ap.onGround() ? 1 : 0, ap == null ? -1 : ap.isSprinting() ? 1 : 0,
                    ap == null ? "-" : item(ap.getMainHandItem()), p.getHealth() + p.getAbsorptionAmount(), p.hurtTime, p.invulnerableTime));
        } catch (IOException ex) {
            stop();
        }
    }

    private static boolean shieldCooling(ServerPlayer p) {
        return p.getCooldowns().isOnCooldown(new ItemStack(Items.SHIELD));
    }

    private static String item(ItemStack s) {
        return s.isEmpty() ? "-" : BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
    }
}
