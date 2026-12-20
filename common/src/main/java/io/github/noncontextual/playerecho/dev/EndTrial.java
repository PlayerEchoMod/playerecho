package io.github.noncontextual.playerecho.dev;

import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.unit.ElytraNet;
import io.github.noncontextual.playerecho.unit.EndRing;
import io.github.noncontextual.playerecho.army.BotProfiles;
import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.deploy.StrikeJob;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.platform.Hooks;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.bot.Bots;
import io.github.noncontextual.playerecho.brain.core.CommandLayer;
import io.github.noncontextual.playerecho.brain.core.GlobalRng;
import io.github.noncontextual.playerecho.brain.core.Rng;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.projectile.hurtingprojectile.DragonFireball;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.EndPlatformFeature;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * AC-END-9 末地测量（design/end_campaign.md §1，照报、不改行为）：/playerecho dev endtrial &lt;seed&gt; [minutes]。
 * 在本服末地（LawFight 原档副本：flat 全空气，只有进门平台与中心返回门）布置首领假人 + 3 指挥官 + 3 将军 + 10 士兵（默认档 / kit / SpokeIsHere），
 * 首领按脚本走（平台站 100 tick → 悬空走向原点 → 绕返回门转），兵自己想办法跟；逐兵逐 tick 写 &lt;存档&gt;/endtrial_&lt;seed&gt;.csv，掉虚空按五类分类，结束打汇总
 */
public final class EndTrial {
    private static final String TAG = "[endtrial] ";
    static final String LEADER_NAME = "EndTrialLead";
    /** 首领步行速度（格 / tick，同 FollowCmdGameTests.WALK） */
    private static final double WALK = 0.2158;
    private static final int STAND = 100, RING = 256;
    /** 每 tick 标记位（每兵一个 64 tick 环） */
    private static final int DMG_DRAGON = 1, DMG_BREATH = 2, DMG_CRYSTAL = 4, DMG_OTHER = 8, WING = 16, GLIDE = 32, ROCKET = 64, NAV_EDIT = 128,
            NAV_RUN = 256, ON_PLACED = 512, TOUCH = 1024, SHOVE = 2048, GROUND = 4096, MOVE_KEY = 8192, JUMP = 16384;
    /** 被推：水平速度一 tick 内变化超过这个（格 / tick）、且这一 tick 没受伤 */
    private static final double SHOVE_DV = 0.3;
    public static final String[] KINDS = {"knock", "elytra", "bridge", "crowd", "jump", "walk", "other"};

    static EndTrial active;

    private final MinecraftServer server;
    private final ServerLevel end;
    private final long seed;
    private final int ticks;
    private final Long oldTestSeed;
    private int phase;
    private long mark, t0 = -1;
    private ServerPlayer leader;
    private double platY;
    private Vec3 leadAt, ringCentre;
    private double ringR, ringY, ringAngle;
    private long leaderArrive = -1;
    private final Map<UUID, U> units = new LinkedHashMap<>();
    private final Map<UUID, Integer> pending = new HashMap<>();
    private final Map<UUID, StringBuilder> pendingWhat = new HashMap<>();
    private final int[] hits = new int[3];
    private double hitDamage;
    /** 对龙造成的伤害：按军衔累计（C / G / S），每兵这一 tick 的（写进 csv 的 dealt 列）与整局累计 */
    private final double[] dealtByRank = new double[3];
    /** §2.9 第 5 条：衔接俯冲后 CHAIN_HIT_WINDOW tick 内打中龙的次数与伤害 */
    private int chainHits;
    private double chainDamage;
    static final int CHAIN_HIT_WINDOW = 100;
    private final Map<UUID, Double> dealtTick = new HashMap<>(), dealtTotal = new HashMap<>();
    private float dragonMaxSeen = -1;
    private long dragonDead = -1;
    private final List<String> hpCurve = new ArrayList<>();
    private int crowdTicks, placedTicks, maxCluster;
    /** AC-END-15：龙在栖息 / 扫射且离兵 < 20 格时，返回门 8 格内的兵-tick 按碗内 / 碗沿 / 碗外分 */
    private final long[] bowlTicks = new long[3];
    /** AC-END-16：龙第一次栖息的 tick、那时门边站立面最宽一段的宽度、第一次有一段宽 ≥ 3 的 tick、最近一次的环报告 */
    private long firstPerch = -1, ringWideAt = -1;
    private int widthAtPerch = -1;
    private int[] ring;
    private BufferedWriter csv;
    private Path csvPath;

    private static final class U {
        public final UUID id;
        public final String name;
        /** 兵种短名 commander / general / soldier（Bot 家族去掉 troop:null_） */
        public final String rank;
        public final int[] ring = new int[RING];
        double lastVx, lastVz, lastX = Double.NaN, lastY, lastZ;
        public int rockets = -1;
        public long island = -1, fell = -1, died = -1;
        String fellAs, fellFlags, deathCause;
        boolean rescued, wasGround;
        /** 上一 tick 带锤、鞘翅能用、有烟花（§2.9 反射的适用条件） */
        public boolean armed;
        /** 最近一次离地（落地清掉）：跳空类看它 */
        public Takeoff takeoff, fellTakeoff;

        U(UUID id, String name, String rank) {
            this.id = id;
            this.name = name;
            this.rank = rank;
        }

        public boolean any(long now, int window, int mask) {
            return anyIn(now - window + 1, now, mask);
        }

        /** [from, to] 闭区间（相对 tick），只回看环里还在的 RING tick */
        boolean anyIn(long from, long to, int mask) {
            for (long k = Math.max(from, to - RING + 1); k <= to; k++) if ((ring[(int) Math.floorMod(k, RING)] & mask) != 0) return true;
            return false;
        }

        boolean bothIn(long from, long to, int a, int b) {
            for (long k = Math.max(from, to - RING + 1); k <= to; k++) {
                int f = ring[(int) Math.floorMod(k, RING)];
                if ((f & a) != 0 && (f & b) != 0) return true;
            }
            return false;
        }
    }

    /**
     * 一次离地：jumped = 离地前 15 tick 内按过跳；voidBelow = 离地那一 tick 脚下这列往下没有方块。stepUp = 起跳点四邻有高 1 格的可站格且正前方（水平速度方向，
     * 速度太小用朝向）是虚空（作者 11-01 描述的"前面是虚空、左边高一格"）；否则按跨空隙，目标 = 前方半圆 6 格内最近的可站格（高差 −2…+1）。
     * 角度：yawOff = 朝向与目标格中心方向的夹角，velOff = 水平速度方向与目标方向的夹角（度）；dy / dist = 目标格站立高度差与水平距离
     */
    public record Takeoff(long t, boolean jumped, boolean voidBelow, boolean stepUp, boolean hasTarget, double yawOff, double velOff, boolean sprint, double speed,
                   int dy, double dist) {
        public String describe() {
            return String.format(Locale.ROOT, "%s target %s yawOff %.0f velOff %.0f sprint %b speed %.3f dy %d dist %.2f", stepUp ? "step-up" : "gap",
                    hasTarget ? "yes" : "none", yawOff, velOff, sprint, speed, dy, dist);
        }
    }

    private EndTrial(MinecraftServer server, ServerLevel end, long seed, int minutes) {
        this.server = server;
        this.end = end;
        this.seed = seed;
        this.ticks = minutes * 1200;
        this.oldTestSeed = BotUnit.testSeed;
    }

    public static void clearRuntime() { active = null; }

    public static void register() {
        Hooks.TICK_END.register(s -> {
            if (active != null) active.tick();
        });
        Hooks.AFTER_DAMAGE.register((e, src, base, taken, blocked) -> {
            if (active != null) active.damaged(e, src, taken);
        });
        Hooks.AFTER_DEATH.register((e, src) -> {
            if (active != null) active.died(e, src);
        });
    }

    static int start(CommandSourceStack src, long seed, int minutes) {
        MinecraftServer server = src.getServer();
        if (active != null) {
            src.sendFailure(Component.literal("[PlayerEcho] endtrial 已在跑（seed " + active.seed + "）"));
            return 0;
        }
        ServerLevel end = server.getLevel(Level.END);
        if (end == null) {
            src.sendFailure(Component.literal("[PlayerEcho] 本服没有末地"));
            return 0;
        }
        active = new EndTrial(server, end, seed, minutes);
        src.sendSuccess(() -> Component.literal("[PlayerEcho] endtrial seed " + seed + "，" + minutes + " 分钟，开始"), false);
        return 1;
    }

    private static void log(String fmt, Object... args) {
        ModLog.LOG.info(TAG + String.format(Locale.ROOT, fmt, args));
    }

    private void tick() {
        long now = server.getTickCount();
        try {
            switch (phase) {
                case 0 -> prepare(now);
                case 1 -> setupLeader(now);
                case 2 -> waitUnits(now);
                case 3 -> run(now);
                default -> {}
            }
        } catch (RuntimeException e) {
            ModLog.LOG.error(TAG + "seed " + seed + " crashed", e);
            finish("crashed: " + e);
        }
    }

    private void prepare(long now) {
        GlobalRng.set(Rng.of(new Random(seed)));
        BotUnit.testSeed = seed;
        // 原版从末地门进来的平台（EndPortalBlock 的做法：END_SPAWN_POS 的底面中心下一格，5×5 黑曜石、上方 3 格清空）
        BlockPos plat = BlockPos.containing(ServerLevel.END_SPAWN_POINT.getBottomCenter()).below();
        EndPlatformFeature.createEndPlatform(end, plat, true);
        platY = plat.getY();
        for (int y = plat.getY() + 2; y > plat.getY() - 4; y--) if (end.getBlockState(new BlockPos(100, y, 0)).is(Blocks.OBSIDIAN)) {
            platY = y + 1;
            break;
        }
        leadAt = new Vec3(100.5, platY, 0.5);
        BotProfiles.spawn(server, LEADER_NAME, NullIds.fresh(LEADER_NAME), leadAt, 90f, Level.END.identifier(),
                io.github.noncontextual.playerecho.world.SkinCards.get().troop(LeaderArmy.ROOT_KEYED, null, "commander"));
        log("seed %d: platform obsidian top y %.0f (plat feature at %s), leader spawning", seed, platY - 1, plat);
        phase = 1;
        mark = now;
    }

    private void setupLeader(long now) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(LEADER_NAME);
        if (p == null || p.tickCount < 2) {
            if (now - mark > 400) finish("leader did not join");
            return;
        }
        leader = p;
        p.getInventory().clearContent();
        // NULL 第一位领袖 Bot 领的 kit（Bot 键 = kit 键，ontology §2.1）
        String leaderKit = io.github.noncontextual.playerecho.kits.FactionDefs.leader(io.github.noncontextual.playerecho.army.LeaderArmy.ROOT_KEYED, null).leaderKits().getFirst();
        for (Kits.Kit k : Kits.list(server)) if (leaderKit.equals(k.builtin())) {
            ArmyKits.claim(p, k);
            break;
        }
        p.setNoGravity(true);
        // 兵在平台 5×5 上散开（原版走门进来都落在同一点；这里错开免得出生就叠在一起）
        List<String> ranks = new ArrayList<>();
        for (int i = 0; i < 3; i++) ranks.add(StagedBots.troopBot(LeaderArmy.ROOT_KEYED, "commander"));
        for (int i = 0; i < 3; i++) ranks.add(StagedBots.troopBot(LeaderArmy.ROOT_KEYED, "general"));
        for (int i = 0; i < 10; i++) ranks.add(StagedBots.troopBot(LeaderArmy.ROOT_KEYED, "soldier"));
        for (int i = 0; i < ranks.size(); i++) {
            double x = 98.5 + i % 5, z = -1.5 + (i / 5) % 4;
            BotSpawning.spawn(server.createCommandSourceStack(), end, new Vec3(x, platY, z), 90f, ranks.get(i), p.getUUID(), null);
        }
        phase = 2;
        mark = now;
    }

    private static String rankOf(String bot) {
        String family = io.github.noncontextual.playerecho.army.Squad.family(bot);
        return family == null ? "?" : family.substring(family.indexOf('_') + 1);
    }

    private void waitUnits(long now) {
        pinLeader(leadAt, 90f);
        List<BotUnit> on = new ArrayList<>();
        for (BotUnit u : NullArmy.soldiers()) {
            ServerPlayer q = server.getPlayerList().getPlayer(u.id);
            if (q != null && WorldScope.same(q, end) && !q.getTags().contains(StrikeJob.DEPLOY_TAG)) on.add(u);
        }
        if (on.size() < 16) {
            if (now - mark > 800) finish("only " + on.size() + " / 16 units joined");
            return;
        }
        for (BotUnit u : on) units.put(u.id, new U(u.id, server.getPlayerList().getPlayer(u.id).getName().getString(), rankOf(u.spec.bot())));
        csvPath = server.getWorldPath(LevelResource.ROOT).resolve("endtrial_" + seed + ".csv");
        try {
            csv = Files.newBufferedWriter(csvPath, StandardCharsets.UTF_8);
            csv.write("t,unit,rank,x,y,z,ground,glide,dmg,mode,navEdit,navRun,onPlaced,touch,shove,wing,fwd,strafe,jump,sprint,sneak,hp,dragonHp,dragonPhase,rocket,dealt,net\n");
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        t0 = now;
        t0Server = now;
        phase = 3;
        log("seed %d: %d units joined %d ticks after the leader; t0", seed, units.size(), now - mark);
    }

    // ---------------- 首领脚本 ----------------

    private void pinLeader(Vec3 at, float yaw) {
        ServerPlayer p = leader;
        if (p == null || p.isRemoved()) return;
        p.snapTo(at);
        p.setDeltaMovement(Vec3.ZERO);
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setYBodyRot(yaw);
        p.fallDistance = 0;
        // 首领只当锚点：每 tick 回满（伤害事件照常发生，兵的护主反应不受影响），不会被打死、不掉
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
    }

    /** 返回门：原点那一列最高的方块；外圈半径 = x 轴上离原点最远、还有方块的那一列 */
    private void findRing() {
        ringCentre = new Vec3(0.5, platY, 0.5);
        ringR = 6;
        ringY = platY;
        int top = topY(0, 0);
        if (top < 0) return;
        for (int x = 7; x >= 2; x--) {
            int t = topY(x, 0);
            if (t >= 0) {
                ringR = x;
                ringY = t + 1;
                return;
            }
        }
        ringY = top + 1;
    }

    private int topY(int x, int z) {
        for (int y = end.getMaxY(); y >= end.getMinY(); y--) if (!end.getBlockState(new BlockPos(x, y, z)).isAir()) return y;
        return -1;
    }

    private void leaderStep(long t) {
        if (t < STAND) {
            pinLeader(leadAt, 90f);
            return;
        }
        if (t == STAND) {
            findRing();
            log("seed %d: return portal ring radius %.0f stand y %.0f (origin column top %d)", seed, ringR, ringY, topY(0, 0));
        }
        if (leaderArrive < 0) {
            Vec3 goal = new Vec3(ringCentre.x + ringR, ringY, ringCentre.z);
            double dx = goal.x - leadAt.x, dz = goal.z - leadAt.z, d = Math.hypot(dx, dz);
            float yaw = (float) Ballistics.yawTo(dx, dz);
            if (d <= WALK) {
                leadAt = goal;
                leaderArrive = t;
                log("seed %d: leader at the return portal t=%d", seed, t);
            } else {
                // 虚空上方悬空走（首领脚下没有方块：兵不能借首领的路）；离返回门 3 格内换到门沿高度
                double y = d < 3 ? ringY : platY;
                leadAt = new Vec3(leadAt.x + dx / d * WALK, y, leadAt.z + dz / d * WALK);
            }
            pinLeader(leadAt, yaw);
            return;
        }
        ringAngle += WALK / ringR;
        Vec3 at = new Vec3(ringCentre.x + Math.cos(ringAngle) * ringR, ringY, ringCentre.z + Math.sin(ringAngle) * ringR);
        float yaw = (float) Math.toDegrees(Math.atan2(Math.sin(ringAngle), Math.cos(ringAngle)));
        leadAt = at;
        pinLeader(at, yaw);
    }

    // ---------------- 记录 ----------------

    private U unit(Entity e) {
        return e == null ? null : units.get(e.getUUID());
    }

    private static int sourceBit(DamageSource src) {
        Entity s = src.getDirectEntity(), a = src.getEntity();
        if (s instanceof EndCrystal || a instanceof EndCrystal) return DMG_CRYSTAL;
        if (s instanceof AreaEffectCloud || s instanceof DragonFireball || src.is(DamageTypes.DRAGON_BREATH)) return DMG_BREATH;
        if (a instanceof EnderDragon || s instanceof EnderDragon || s instanceof EnderDragonPart) return DMG_DRAGON;
        return DMG_OTHER;
    }

    private static String sourceName(DamageSource src) {
        int b = sourceBit(src);
        return b == DMG_CRYSTAL ? "crystal" : b == DMG_BREATH ? "breath" : b == DMG_DRAGON ? "dragon" : src.getMsgId();
    }

    private void damaged(LivingEntity e, DamageSource src, float taken) {
        if (phase != 3) return;
        if (e instanceof EnderDragon) {
            U by = unit(src.getEntity());
            if (by != null) {
                hits[by.rank.equals("commander") ? 0 : by.rank.equals("general") ? 1 : 2]++;
                hitDamage += taken;
                dealtByRank[by.rank.equals("commander") ? 0 : by.rank.equals("general") ? 1 : 2] += taken;
                dealtTick.merge(by.id, (double) taken, Double::sum);
                if (server.getTickCount() - ElytraNet.lastChain(by.id) <= CHAIN_HIT_WINDOW) {
                    chainHits++;
                    chainDamage += taken;
                }
                dealtTotal.merge(by.id, (double) taken, Double::sum);
            }
            return;
        }
        U u = unit(e);
        if (u == null) return;
        pending.merge(u.id, sourceBit(src), (x, y) -> x | y);
        pendingWhat.computeIfAbsent(u.id, k -> new StringBuilder()).append(pendingWhat.get(u.id).isEmpty() ? "" : ";").append(sourceName(src))
                .append(String.format(Locale.ROOT, ":%.1f", taken));
    }

    private void died(LivingEntity e, DamageSource src) {
        if (phase != 3) return;
        U u = unit(e);
        if (u == null || u.died >= 0) return;
        u.died = server.getTickCount() - t0;
        u.deathCause = src.is(DamageTypes.FELL_OUT_OF_WORLD) ? "void" : src.is(DamageTypes.FALL) ? "fall" : sourceName(src);
        // 死时背包已掉落：按上一 tick 记下的"带锤、鞘翅能用、有烟花"判
        if ("void".equals(u.deathCause) && u.armed) armedVoidDeaths.add(u.name + "@t" + u.died);
        if (u.rank.equals("commander") && e instanceof ServerPlayer sp) log("seed %d t=%d: %s elytra net at death: %s", seed, u.died, u.name, ElytraNet.describe(sp));
        log("seed %d t=%d: %s (%s) died: %s at %s", seed, u.died, u.name, u.rank, u.deathCause, fmt(e.position()));
    }

    private static String fmt(Vec3 v) {
        return String.format(Locale.ROOT, "(%.1f %.1f %.1f)", v.x, v.y, v.z);
    }

    /** 兵脚下这格不是地图原有的（进门平台的黑曜石、返回门的基岩 / 火把 / 门方块）＝ 兵自己放的 */
    private static boolean placed(BlockPos pos, BlockState s) {
        if (s.isAir()) return false;
        if (s.is(Blocks.OBSIDIAN) && Math.abs(pos.getX() - 100) <= 2 && Math.abs(pos.getZ()) <= 2) return false;
        return !(s.is(Blocks.BEDROCK) || s.is(Blocks.END_PORTAL) || s.is(Blocks.TORCH) || s.is(Blocks.WALL_TORCH) || s.is(Blocks.DRAGON_EGG));
    }

    private void run(long now) {
        long t = now - t0;
        leaderStep(t);
        EnderDragon dragon = end.getDragons().isEmpty() ? null : end.getDragons().get(0);
        float dhp = dragon == null ? Float.NaN : dragon.getHealth();
        if (dragon != null) dragonMaxSeen = Math.max(dragonMaxSeen, dhp);
        String dphase = dragon == null ? "-" : dragon.getPhaseManager().getCurrentPhase().getPhase().toString();
        List<AABB> wings = new ArrayList<>();
        if (dragon != null && dragon.hurtTime == 0)
            for (EnderDragonPart part : dragon.getSubEntities()) if (part.name.equals("wing")) wings.add(part.getBoundingBox().inflate(4, 2, 4).move(0, -2, 0));
        List<ServerPlayer> alive = new ArrayList<>();
        Map<UUID, ServerPlayer> ps = new HashMap<>();
        for (U u : units.values()) {
            ServerPlayer q = server.getPlayerList().getPlayer(u.id);
            if (q != null && q.isAlive() && WorldScope.same(q, end)) {
                alive.add(q);
                ps.put(u.id, q);
            }
        }
        StringBuilder rows = new StringBuilder();
        int onPlacedNow = 0;
        for (U u : units.values()) {
            int slot = (int) Math.floorMod(t, RING);
            ServerPlayer q = ps.get(u.id);
            int f = pending.getOrDefault(u.id, 0);
            String what = pendingWhat.containsKey(u.id) ? pendingWhat.get(u.id).toString() : "";
            if (q == null) {
                u.ring[slot] = 0;
                continue;
            }
            u.armed = ElytraNet.missing(q) == null;
            Vec3 pos = q.position();
            double vx = Double.isNaN(u.lastX) ? 0 : pos.x - u.lastX, vz = Double.isNaN(u.lastX) ? 0 : pos.z - u.lastZ;
            double dv = Math.hypot(vx - u.lastVx, vz - u.lastVz);
            boolean ground = q.onGround();
            if (ground) f |= GROUND;
            if (q.isFallFlying()) f |= GLIDE;
            int rk = rockets(q);
            if (u.rockets >= 0 && rk < u.rockets) f |= ROCKET;
            u.rockets = rk;
            BotUnit ns = NullArmy.unitOf(q);
            int st = server.getTickCount();
            boolean edit = ns != null && ns.nav().editing(st, 1) && !ns.nav().mining(st, 1), runB = ns != null && ns.nav().bridging(st);
            if (edit) f |= NAV_EDIT;
            if (runB) f |= NAV_RUN;
            boolean onPlaced = false;
            if (ground) {
                BlockPos below = q.mainSupportingBlockPos.orElse(q.blockPosition().below());
                onPlaced = placed(below, end.getBlockState(below));
                if (!placed(below, end.getBlockState(below)) && u.island < 0 && Math.hypot(pos.x - 0.5, pos.z - 0.5) <= 8
                        && !end.getBlockState(below).isAir()) u.island = t;
            }
            if (onPlaced) {
                f |= ON_PLACED;
                onPlacedNow++;
            }
            AABB bb = q.getBoundingBox();
            for (ServerPlayer o : alive) if (o != q && o.getBoundingBox().intersects(bb)) {
                f |= TOUCH;
                break;
            }
            if ((f & (DMG_DRAGON | DMG_BREATH | DMG_CRYSTAL | DMG_OTHER)) == 0 && dv > SHOVE_DV && Math.hypot(vx, vz) < 3) f |= SHOVE;
            for (AABB w : wings) if (w.intersects(bb)) {
                f |= WING;
                break;
            }
            BotInput.Frame in = BotInput.of(q).frame();
            if (in.forward() != 0 || in.strafe() != 0) f |= MOVE_KEY;
            if (in.jump()) f |= JUMP;
            u.ring[slot] = f;
            if (dragon != null && ringCentre != null && io.github.noncontextual.playerecho.brain.mech.BowlProbe.PHASES.contains(dragon.getPhaseManager().getCurrentPhase().getPhase()) && q.distanceTo(dragon) < 20) {
                double hd = Math.hypot(pos.x - ringCentre.x, pos.z - ringCentre.z);
                if (hd <= 8) bowlTicks[hd <= 2.5 && pos.y < ringY - 0.5 ? 0 : hd <= 3.6 ? 1 : 2]++;
            }
            if (ground) u.takeoff = null;
            else if (u.wasGround && !Double.isNaN(u.lastX)) u.takeoff = takeoff(u, q, t, vx, vz, in.sprint() || q.isSprinting());
            u.lastVx = vx;
            u.lastVz = vz;
            u.lastX = pos.x;
            u.lastY = pos.y;
            u.lastZ = pos.z;
            u.wasGround = ground;
            if (u.fell >= 0 && !u.rescued && ground && pos.y >= 0) u.rescued = true;
            if (u.fell < 0 && pos.y < 0) classifyFall(u, t, pos);
            CommandLayer.Order o = ns == null ? null : ns.order();
            rows.append(String.format(Locale.ROOT, "%d,%s,%s,%.2f,%.2f,%.2f,%d,%d,%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.1f,%.1f,%s,%d,%.1f,%d\n", t, u.name, u.rank,
                    pos.x, pos.y, pos.z, ground ? 1 : 0, q.isFallFlying() ? 1 : 0, what, o == null ? "-" : o.mode(), edit ? 1 : 0, runB ? 1 : 0, onPlaced ? 1 : 0,
                    (f & TOUCH) != 0 ? 1 : 0, (f & SHOVE) != 0 ? 1 : 0, (f & WING) != 0 ? 1 : 0, in.forward(), in.strafe(), in.jump() ? 1 : 0, in.sprint() ? 1 : 0,
                    in.sneak() ? 1 : 0, q.getHealth(), dhp, dphase, (f & ROCKET) != 0 ? 1 : 0, dealtTick.getOrDefault(u.id, 0.0), ElytraNet.active(q) ? 1 : 0));
        }
        pending.clear();
        pendingWhat.clear();
        dealtTick.clear();
        // 桥上挤：站在兵放的方块上、2 格内还有别的兵的兵-tick
        int cluster = 0;
        for (ServerPlayer q : alive) {
            BlockPos below = q.mainSupportingBlockPos.orElse(q.blockPosition().below());
            if (!q.onGround() || !placed(below, end.getBlockState(below))) continue;
            placedTicks++;
            int n = 0;
            for (ServerPlayer o : alive) if (o != q && o.distanceToSqr(q) <= 4) n++;
            if (n > 0) crowdTicks++;
            cluster = Math.max(cluster, n + 1);
        }
        maxCluster = Math.max(maxCluster, cluster);
        try {
            csv.write(rows.toString());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        if (t % 20 == 0 || firstPerch < 0 && dragon != null && io.github.noncontextual.playerecho.brain.mech.BowlProbe.perched(dragon)) {
            int[] r = EndRing.report(end);
            if (r != null) {
                ring = r;
                if (ringWideAt < 0 && r[0] >= io.github.noncontextual.playerecho.brain.core.PortalRing.MIN_WIDTH) ringWideAt = t;
            }
        }
        if (firstPerch < 0 && dragon != null && io.github.noncontextual.playerecho.brain.mech.BowlProbe.perched(dragon)) {
            firstPerch = t;
            widthAtPerch = ring == null ? -1 : ring[0];
            log("seed %d t=%d: dragon first perch (%s); portal ring widest arc %d layers", seed, t, dphase, widthAtPerch);
        }
        if (t % 600 == 0) periodic(t, dragon, dhp, dphase, alive, onPlacedNow, cluster);
        if (dragon == null && dragonMaxSeen > 0 && dragonDead < 0 || dragon != null && (dragon.isDeadOrDying() || dhp <= 0)) {
            dragonDead = t;
            log("seed %d: dragon dead at t=%d", seed, t);
            finish("dragon dead");
            return;
        }
        if (alive.isEmpty() && t > STAND) finish("no units left");
        else if (t >= ticks) finish("time");
    }

    private void periodic(long t, EnderDragon dragon, float dhp, String dphase, List<ServerPlayer> alive, int onPlaced, int cluster) {
        int plat = 0, air = 0, glide = 0, nearPortal = 0;
        double dLead = 0;
        for (ServerPlayer q : alive) {
            BlockPos below = q.mainSupportingBlockPos.orElse(q.blockPosition().below());
            if (q.onGround() && end.getBlockState(below).is(Blocks.OBSIDIAN) && Math.abs(below.getX() - 100) <= 2) plat++;
            if (!q.onGround()) air++;
            if (q.isFallFlying()) glide++;
            if (Math.hypot(q.getX() - 0.5, q.getZ() - 0.5) <= 8) nearPortal++;
            dLead += leader == null ? 0 : Math.sqrt(q.distanceToSqr(leader));
        }
        int fell = 0;
        for (U u : units.values()) if (u.fell >= 0) fell++;
        String line = String.format(Locale.ROOT, "t=%d dragon %s hp %.1f; alive %d, on platform %d, on placed %d (max cluster %d), airborne %d (gliding %d), "
                        + "within 8 of portal %d, fell %d, mean dist to leader %.1f, leader %s, dragon at %s", t, dphase, dhp, alive.size(), plat, onPlaced, cluster, air, glide,
                nearPortal, fell, alive.isEmpty() ? 0 : dLead / alive.size(), fmt(leadAt), dragon == null ? "-" : fmt(dragon.position()));
        hpCurve.add(String.format(Locale.ROOT, "%d:%.0f", t, dhp));
        log("seed %d %s", seed, line);
    }

    private static int rockets(ServerPlayer p) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.FIREWORK_ROCKET)) n += inv.getItem(i).getCount();
        return n;
    }

    private boolean standable(int x, int y, int z) {
        return io.github.noncontextual.playerecho.brain.mech.StandShape.anySupport(end, new BlockPos(x, y, z));
    }

    private boolean voidColumn(int x, int y, int z) {
        for (int k = y; k >= end.getMinY(); k--) if (!end.getBlockState(new BlockPos(x, k, z)).isAir()) return false;
        return true;
    }

    private static double angle(double ax, double az, double bx, double bz) {
        double la = Math.hypot(ax, az), lb = Math.hypot(bx, bz);
        if (la < 1e-6 || lb < 1e-6) return Double.NaN;
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, (ax * bx + az * bz) / (la * lb)))));
    }

    /** 离地那一 tick：起跳点 = 上一 tick 的位置（着地的最后一 tick） */
    private Takeoff takeoff(U u, ServerPlayer q, long t, double vx, double vz, boolean sprint) {
        Vec3 pos = q.position();
        int fx = (int) Math.floor(u.lastX), fz = (int) Math.floor(u.lastZ), fy = (int) Math.floor(u.lastY + 1e-3);
        boolean jumped = u.any(t, 15, JUMP);
        // 离地后第一 tick 的位置那一列（起跳带出去的那一点），从起跳点脚下往下
        boolean voidBelow = voidColumn((int) Math.floor(pos.x), fy - 1, (int) Math.floor(pos.z));
        double yaw = Math.toRadians(q.getYRot());
        double lx = -Math.sin(yaw), lz = Math.cos(yaw);
        double mx = Math.hypot(vx, vz) > 0.03 ? vx : lx, mz = Math.hypot(vx, vz) > 0.03 ? vz : lz;
        double ml = Math.hypot(mx, mz);
        int ax = (int) Math.floor(u.lastX + mx / ml), az = (int) Math.floor(u.lastZ + mz / ml);
        boolean frontVoid = voidColumn(ax, fy, az);
        int[][] four = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int[] best = null;
        double bestD = 1e9;
        boolean stepUp = false;
        if (frontVoid) for (int[] d : four) if (standable(fx + d[0], fy + 1, fz + d[1])) {
            double dd = Math.hypot(fx + d[0] + 0.5 - u.lastX, fz + d[1] + 0.5 - u.lastZ);
            if (dd < bestD) {
                bestD = dd;
                best = new int[]{fx + d[0], fy + 1, fz + d[1]};
                stepUp = true;
            }
        }
        if (best == null) for (int dx = -6; dx <= 6; dx++) for (int dz = -6; dz <= 6; dz++) {
            double cx = fx + dx + 0.5 - u.lastX, cz = fz + dz + 0.5 - u.lastZ, dd = Math.hypot(cx, cz);
            if (dd < 1.5 || dd > 6 || dd >= bestD || cx * mx + cz * mz <= 0) continue;
            for (int dy = 1; dy >= -2; dy--) if (standable(fx + dx, fy + dy, fz + dz)) {
                bestD = dd;
                best = new int[]{fx + dx, fy + dy, fz + dz};
                break;
            }
        }
        if (best == null) return new Takeoff(t, jumped, voidBelow, false, false, Double.NaN, Double.NaN, sprint, Math.hypot(vx, vz), 0, Double.NaN);
        double tx = best[0] + 0.5 - u.lastX, tz = best[2] + 0.5 - u.lastZ;
        return new Takeoff(t, jumped, voidBelow, stepUp, true, angle(lx, lz, tx, tz), angle(vx, vz, tx, tz), sprint, Math.hypot(vx, vz), best[1] - fy, Math.hypot(tx, tz));
    }

    /**
     * design/end_campaign.md §1 六类：按 击飞 → 鞘翅 → 搭路 → 挤落 → 跳空 → 自走 的顺序取第一类，都不是 = other；命中的全部标记另记。
     * 回看窗口的终点是离地那一 tick（a = 最近一次离地；没有就用落到 y 0 那一 tick）：平台 y 48 到 y 0 自由落体约 40 tick，从 y 0 那一刻往前数 20 / 40 tick
     * 只看得到空中（seed 1 首跑实例：前 8 次掉落 6 次无任何标记）。击飞、鞘翅看 [a − 40 / 60, 落到 y 0]，搭路看 [a − 40, a]，挤落、自走看 [a − 20, a]
     */
    private void classifyFall(U u, long t, Vec3 pos) {
        u.fell = t;
        Takeoff to = u.takeoff;
        long a = to == null ? t : to.t;
        boolean knock = u.anyIn(a - 40, t, DMG_DRAGON | DMG_CRYSTAL) || u.bothIn(a - 40, t, WING, SHOVE);
        boolean elytra = u.anyIn(a - 60, t, GLIDE | ROCKET);
        boolean bridge = u.anyIn(a - 40, a, NAV_EDIT | NAV_RUN | ON_PLACED);
        boolean crowd = u.anyIn(a - 20, a, TOUCH | SHOVE);
        boolean jump = to != null && to.jumped && to.voidBelow;
        boolean walk = u.bothIn(a - 20, a, GROUND, MOVE_KEY);
        u.fellAs = knock ? "knock" : elytra ? "elytra" : bridge ? "bridge" : crowd ? "crowd" : jump ? "jump" : walk ? "walk" : "other";
        u.fellTakeoff = to;
        StringBuilder fl = new StringBuilder();
        if (knock) fl.append(u.anyIn(a - 40, t, DMG_DRAGON | DMG_CRYSTAL) ? "knock(dmg) " : "knock(wing-only) ");
        if (elytra) fl.append("elytra ");
        if (bridge) fl.append(u.anyIn(a - 40, a, ON_PLACED) ? "bridge(placed) " : "bridge(nav) ");
        if (crowd) fl.append(u.anyIn(a - 20, a, TOUCH) ? "crowd(touch) " : "crowd(shove) ");
        if (jump) fl.append(to.stepUp ? "jump(step-up) " : "jump(gap) ");
        if (walk) fl.append("walk ");
        u.fellFlags = fl.toString().trim();
        log("seed %d t=%d: %s (%s) fell below y 0 at %s -> %s [%s]; last takeoff %s", seed, t, u.name, u.rank, fmt(pos), u.fellAs, u.fellFlags,
                to == null ? "-" : "t=" + to.t + " jumped " + to.jumped + " voidBelow " + to.voidBelow + " " + to.describe());
    }

    private String dealtSummary() {
        StringBuilder b = new StringBuilder();
        for (U u : units.values()) b.append(String.format(Locale.ROOT, "%s(%s)=%.1f ", u.name, u.rank.substring(0, 1), dealtTotal.getOrDefault(u.id, 0.0)));
        return b.toString().trim();
    }

    /**
     * §2.9 鞘翅兜底：本局每次触发一行（ElytraNet.ENTRIES 从开局起的部分），以及带锤带鞘翅烟花的指挥官虚空死亡数（死时身上有锤、鞘翅、烟花）
     */
    private void netSummary() {
        int landed = 0, died = 0, other = 0, chains = 0;
        for (ElytraNet.Entry e : ElytraNet.ENTRIES) {
            if (e.end() < t0Server) continue;
            if (units.values().stream().noneMatch(u -> u.name.equals(e.unit()))) continue;
            if (e.result().contains(": landed")) landed++;
            else if (e.result().contains(": died")) died++;
            else if (e.result().contains("chained")) chains++;
            else other++;
            log("AC-END-19 seed %d net %s tier %d trigger t=%d deployed %s rockets %d target %s -> %s", seed, e.unit(), e.tier(), e.trigger() - t0Server,
                    e.deployed() < 0 ? "never" : "+" + (e.deployed() - e.trigger()), e.rockets(), e.target(), e.result());
        }
        log("AC-END-19 seed %d: elytra net triggers %d (landed %d, died %d, chained to a dive %d, other %d); dives after a chain hit the dragon %d times for %.1f; "
                        + "armed commanders dead in the void %d %s", seed, landed + died + chains + other, landed, died, chains, other, chainHits, chainDamage,
                armedVoidDeaths.size(), armedVoidDeaths);
    }

    /** 带锤、带能用的鞘翅和烟花时死于虚空的指挥官（AC-END-19 线：= 0） */
    private final List<String> armedVoidDeaths = new ArrayList<>();
    private long t0Server = -1;

    private void finish(String why) {
        phase = 9;
        long t = t0 < 0 ? -1 : server.getTickCount() - t0;
        try {
            if (csv != null) csv.close();
        } catch (IOException e) {
            ModLog.LOG.error(TAG + "csv close", e);
        }
        if (t0 >= 0) summary(t, why);
        else log("seed %d FAILED: %s", seed, why);
        // 末地待命平台上的兵不是这一局的（0.9.7 起待命平台在末地）
        Dismissal.dismissWhere(server, q -> WorldScope.same(q, end) && !q.getTags().contains(StrikeJob.DEPLOY_TAG));
        if (server.getPlayerList().getPlayerByName(LEADER_NAME) != null) {
            BotInput.remove(server.getPlayerList().getPlayerByName(LEADER_NAME).getUUID());
            Bots.despawn(server.getPlayerList().getPlayerByName(LEADER_NAME));
        }
        BotUnit.testSeed = oldTestSeed;
        log("endtrial done seed %d (%s)", seed, why);
        active = null;
    }

    private void summary(long t, String why) {
        Map<String, Integer> kinds = new LinkedHashMap<>();
        for (String k : KINDS) kinds.put(k, 0);
        int wingOnly = 0, deaths = 0, byDragon = 0, byVoid = 0, rescued = 0;
        List<Long> isl = new ArrayList<>();
        for (U u : units.values()) {
            if (u.fell >= 0) {
                kinds.merge(u.fellAs, 1, Integer::sum);
                if (u.fellFlags.contains("wing-only")) wingOnly++;
                if (u.rescued) rescued++;
            }
            if (u.died >= 0) {
                deaths++;
                if (u.deathCause.equals("void")) byVoid++;
                if (u.deathCause.equals("dragon") || u.deathCause.equals("breath") || u.deathCause.equals("crystal")) byDragon++;
            }
            if (u.island >= 0) isl.add(u.island);
        }
        java.util.Collections.sort(isl);
        int falls = kinds.values().stream().mapToInt(Integer::intValue).sum();
        long crystals = end.getEntities(net.minecraft.world.entity.EntityType.END_CRYSTAL, new AABB(-200, -64, -200, 200, 320, 200), e -> true).size();
        EnderDragon dragon = end.getDragons().isEmpty() ? null : end.getDragons().get(0);
        log("AC-END-9 seed %d (%s, %d ticks): dragon %s hp %.1f / %.0f; crystals left %d; falls %d %s (knock wing-only %d, rescued after falling %d); "
                        + "deaths %d (dragon %d, void %d); leader at portal t=%d; units at portal %d / %d (t median %s, p90 %s, first %s); dragon hits C/G/S %d/%d/%d (dmg %.1f); "
                        + "bridge unit-ticks %d, of which with another unit within 2 blocks %d (max cluster %d)",
                seed, why, t, dragonDead >= 0 ? "KILLED t=" + dragonDead : "alive", dragon == null ? (dragonDead >= 0 ? 0f : Float.NaN) : dragon.getHealth(), Math.max(dragonMaxSeen, 0f),
                crystals, falls, kinds, wingOnly, rescued, deaths, byDragon, byVoid, leaderArrive, isl.size(), units.size(),
                isl.isEmpty() ? "-" : isl.get(isl.size() / 2), isl.isEmpty() ? "-" : isl.get((int) Math.min(isl.size() - 1, Math.ceil(isl.size() * 0.9) - 1)),
                isl.isEmpty() ? "-" : isl.get(0), hits[0], hits[1], hits[2], hitDamage, placedTicks, crowdTicks, maxCluster);
        log("AC-END-9 seed %d dragon hp curve: %s", seed, String.join(" ", hpCurve));
        long near = bowlTicks[0] + bowlTicks[1] + bowlTicks[2];
        log("AC-END-15 seed %d: unit-ticks within 8 of the return portal while the dragon perches / strafes within 20: bowl %d rim %d outside %d (rim+outside share %s)",
                seed, bowlTicks[0], bowlTicks[1], bowlTicks[2], near == 0 ? "-" : String.format(Locale.ROOT, "%.3f", (bowlTicks[1] + bowlTicks[2]) / (double) near));
        int knockN = 0, knockSaved = 0, knockAlive = 0, knockAliveS = 0, savedAlive = 0;
        for (U u : units.values()) {
            if (u.fell >= 0 && u.rescued && u.died < 0) savedAlive++;
            if (!"knock".equals(u.fellAs)) continue;
            knockN++;
            if (!u.rescued) continue;
            knockSaved++;
            if (u.died >= 0) continue;
            knockAlive++;
            if (u.rank.equals("soldier")) knockAliveS++;
        }
        log("AC-END-16 seed %d: knock falls %d, knocked and rescued %d, of which alive at the end %d (soldiers %d); rescued and alive (any fall) %d; "
                        + "portal ring: first perch t=%d widest arc %d layers, first arc >= %d layers t=%d, at the end widest %s, arcs >= %d layers %s / %d, ring cells standable %s",
                seed, knockN, knockSaved, knockAlive, knockAliveS, savedAlive, firstPerch, widthAtPerch, io.github.noncontextual.playerecho.brain.core.PortalRing.MIN_WIDTH, ringWideAt,
                ring == null ? "-" : ring[0], io.github.noncontextual.playerecho.brain.core.PortalRing.MIN_WIDTH, ring == null ? "-" : ring[1],
                io.github.noncontextual.playerecho.brain.core.PortalRing.SEGMENTS, ring == null ? "-" : ring[2] + " / " + ring[3]);
        log("AC-END-19 seed %d: damage dealt to the dragon by rank C/G/S %.1f / %.1f / %.1f; per unit %s", seed, dealtByRank[0], dealtByRank[1], dealtByRank[2], dealtSummary());
        netSummary();
        for (boolean step : new boolean[]{true, false}) {
            List<String> rows = new ArrayList<>();
            for (U u : units.values()) if ("jump".equals(u.fellAs) && u.fellTakeoff.stepUp == step) rows.add(u.fellTakeoff.describe());
            log("AC-END-9 seed %d jump falls %s: %d %s", seed, step ? "step-up" : "gap", rows.size(), rows);
        }
        for (U u : units.values())
            log("AC-END-9 seed %d unit %s %s: portal t=%d, fell %s, died %s", seed, u.name, u.rank, u.island,
                    u.fell < 0 ? "-" : "t=" + u.fell + " " + u.fellAs + " [" + u.fellFlags + "]" + (u.rescued ? " rescued" : ""),
                    u.died < 0 ? "-" : "t=" + u.died + " " + u.deathCause);
        log("AC-END-9 seed %d csv %s", seed, csvPath);
    }
}
