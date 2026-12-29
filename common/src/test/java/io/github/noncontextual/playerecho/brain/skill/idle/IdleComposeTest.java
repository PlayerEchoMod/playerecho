package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.Angles;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.control.AimModel;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.sustain.Eat;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-IDLE-13..16：空闲 compose 引擎。模拟沿用 IdleTest 的运动学兵（原版行走、AimModel 档 1），另加：起跳后 12 tick 离地、
 * 按住右键拿着吃的 32 tick 吃一口（+ 4 饱食），饱食每 600 tick − 1、快捷栏选格照申请变。
 */
class IdleComposeTest {
    static final int HOUR = 72_000;
    static final String[] STYLES = {"stand", "lookAround", "walk", "fidget"};

    static HabitView habit(String style, String engine, String engagement) {
        return new HabitView() {
            @Override
            public double num(String path, double fallback) {
                return fallback;
            }

            @Override
            public String str(String path, String fallback) {
                return switch (path) {
                    case "idle.style" -> style;
                    case "idle.engine" -> engine;
                    case "idle.compose.engagement" -> engagement;
                    default -> fallback;
                };
            }
        };
    }

    /** 一次模拟的计数 */
    static final class Run {
        int ticks, moving, walkTurn, walkJump, sneakHotbar, jumps, hotbar, sneaks, swings, walks, eats;
        int sneakSprint, useSprint, airJump, useHotbar, useSwing, idleSprint;
        /** 4w2：疾跑中起跳、走着蹲、来回跑跳的 tick；来回跑跳中的最大 x（shuttleStaysOnSafeGround） */
        int sprintJump, walkSneak, shuttle;
        double maxX = Double.NEGATIVE_INFINITY;
        long nanos;
    }

    static Run simulate(String style, String engine, String engagement, long seed, int ticks) {
        Stepper st = new Stepper(style, engine, engagement, seed);
        for (int t = 0; t < ticks; t++) st.step(t);
        return st.done();
    }

    /** 一名模拟兵，一 tick 一步（AC-IDLE-16 让两套引擎同一循环里交替走） */
    static final String BREAD = "minecraft:bread";

    static final class Stepper {
        final Idle idle = new Idle();
        final Snapshot s = new Snapshot();
        final SkillContext c;
        final SkillRun r;
        final AimModel m;
        final IdleTest.Sim sim = new IdleTest.Sim();
        int food = 17, eatHeld = 0, air = 0, selected = 0, ticks;
        boolean sneakPrev = false, movingPrev = false;
        final Run out = new Run();
        final List<Intent> list = new ArrayList<>();
        double prevYaw = 0;
        /** 录下每 tick 交给 Idle 的快照字段（AC-IDLE-16 回放计时用）；null = 不录 */
        double[][] rec;

        Stepper(String style, String engine, String engagement, long seed) {
            c = new SkillContext(s, null, null, habit(style, engine, engagement), null, Rng.seeded(seed));
            r = idle.start(c);
            m = IdleTest.aim(seed + 1000);
            s.inv.slots.put("#sword", 0);
            s.inv.slots.put("#axe", 1);
            s.inv.slots.put(ItemIds.FOOD, 8);
            s.inv.hotbarItems[8] = BREAD;
            s.idle.hotbarUsed = 1 | 2 | 16 | 256;
        }

        Run done() {
            out.hotbar = idle.hotbarSwitches;
            out.ticks = ticks;
            return out;
        }

        void step(int t) {
            ticks++;
            s.tick = t;
            s.idle.on = true;
            s.idle.spot = Vec3.ZERO;
            s.self.pos = new Vec3(sim.x, 0, sim.z);
            s.self.eye = new Vec3(sim.x, 1.62, sim.z);
            s.self.yaw = (float) sim.yaw;
            s.self.pitch = (float) sim.pitch;
            s.self.onGround = air == 0;
            s.self.food = food;
            s.self.usingItem = s.self.activeConsumable = eatHeld > 0;
            s.self.activeItem = eatHeld > 0 ? BREAD : null;
            s.inv.selected = selected;
            if (rec != null) rec[t] = new double[]{sim.x, sim.z, sim.yaw, sim.pitch, air == 0 ? 1 : 0, food, eatHeld > 0 ? 1 : 0, selected};
            list.clear();
            long t0 = System.nanoTime();
            idle.tick(r, c, list::add);
            out.nanos += System.nanoTime() - t0;
            Aim look = null;
            Steer steer = null;
            boolean jump = false, sprint = false, sneak = false, swing = false, use = false;
            int hot = -1;
            for (Intent i : list) {
                if (i.has(Channel.LOOK)) look = (Aim) i.get(Channel.LOOK);
                if (i.has(Channel.MOVE_PLANAR)) {
                    Object move = i.get(Channel.MOVE_PLANAR);
                    if (move instanceof Steer direction) steer = direction;
                    else assertEquals(io.github.noncontextual.playerecho.brain.core.Move.NONE,move);
                }
                if (i.has(Channel.JUMP)) jump |= (Boolean) i.get(Channel.JUMP);
                if (i.has(Channel.SPRINT)) sprint |= (Boolean) i.get(Channel.SPRINT);
                if (i.has(Channel.SNEAK)) sneak |= (Boolean) i.get(Channel.SNEAK);
                if (i.has(Channel.MOUSE_L)) swing |= i.get(Channel.MOUSE_L) == Button.CLICK;
                if (i.has(Channel.MOUSE_R)) use |= i.get(Channel.MOUSE_R) == Button.HOLD;
                if (i.has(Channel.HOTBAR)) {
                    Object v = i.get(Channel.HOTBAR);
                    hot = v instanceof HotbarSlot hs ? hs.slot() : s.inv.slotOf((String) v);
                }
            }
            boolean using = s.self.usingItem;
            // 硬约束（输出层）
            if (sneak && sprint) out.sneakSprint++;
            if ((using || use) && sprint) out.useSprint++;
            if (jump && !s.self.onGround) out.airJump++;
            if (using && hot >= 0 && hot != selected && hot != 8) out.useHotbar++;
            if ((using || use) && swing) out.useSwing++;
            if (sprint && steer == null) out.idleSprint++;
            // 视角、移动
            if (look != null) {
                Vec3 d = look.at().sub(s.self.eye);
                double dy = Math.toDegrees(Math.atan2(-d.x(), d.z())), dp = -Math.toDegrees(Math.atan2(d.y(), Math.hypot(d.x(), d.z())));
                float[] o = m.step((float) sim.yaw, (float) sim.pitch, (float) dy, (float) dp, look.tolDeg(), look.steady());
                sim.yaw = o[0];
                sim.pitch = o[1];
            }
            int[] keys = steer == null ? new int[]{0, 0} : sim.steer(steer.dx(), steer.dz());
            sim.move(keys[0], keys[1]);
            boolean moving = steer != null;
            boolean turned = Math.abs(Angles.wrap(sim.yaw - prevYaw)) > 2;
            prevYaw = sim.yaw;
            boolean changed = hot >= 0 && hot != selected;
            if (moving) out.moving++;
            if (moving && !movingPrev) out.walks++;
            movingPrev = moving;
            if (moving && turned) out.walkTurn++;
            if (moving && jump) out.walkJump++;
            if (sneak && changed) out.sneakHotbar++;
            if (sprint && jump) out.sprintJump++;
            if (moving && sneak) out.walkSneak++;
            if (idle.shuttling()) {
                out.shuttle++;
                out.maxX = Math.max(out.maxX, sim.x);
            }
            if (jump) out.jumps++;
            if (sneak && !sneakPrev) out.sneaks++;
            sneakPrev = sneak;
            if (swing) out.swings++;
            // 世界：起跳离地 12 tick；按住右键拿着吃的 32 tick 吃一口
            if (air > 0) air--;
            else if (jump) air = 12;
            if (hot >= 0) selected = hot;
            if (use && selected == 8 && food < 20) {
                if (++eatHeld >= 32) {
                    food = Math.min(20, food + 4);
                    eatHeld = 0;
                    out.eats++;
                }
            } else {
                eatHeld = 0;
            }
            if (t % 600 == 599) food = Math.max(0, food - 1);
        }
    }

    @Test
    void heldForwardMustPauseBeforeSwitchingFromSprintToSneakOrItemUse() {
        int transitions=0;
        for(int seed=0;seed<5;seed++) {
            var st=new Stepper("fidget","compose","restless",seed+410);
            boolean clientSprint=false;
            for(int tick=0;tick<10000;tick++) {
                st.s.self.sprinting=clientSprint;st.step(tick);
                boolean move=false,sprint=false,sneak=false,use=st.s.self.usingItem;
                for(var intent:st.list) {
                    if(intent.get(Channel.MOVE_PLANAR) instanceof Steer)move=true;
                    sprint|=Boolean.TRUE.equals(intent.get(Channel.SPRINT));
                    sneak|=Boolean.TRUE.equals(intent.get(Channel.SNEAK));
                    use|=intent.get(Channel.MOUSE_R)==Button.HOLD;
                }
                if(clientSprint&&(sneak||use)) {
                    transitions++;
                    assertFalse(move,"releasing only sprint while holding forward keeps the native sprint latch");
                }
                if(!move)clientSprint=false;else if(sprint)clientSprint=true;
            }
        }
        assertTrue(transitions>0,"fixture must exercise real sprint-to-slow transitions; observed="+transitions);
    }

    @Test
    void combinationsOccur() {
        Run sum = new Run();
        for (int i = 0; i < 20; i++) {
            Run r = simulate(STYLES[i % 4], "compose", "draw", 300 + i, HOUR);
            sum.walkTurn += r.walkTurn;
            sum.walkJump += r.walkJump;
            sum.sneakHotbar += r.sneakHotbar;
            sum.ticks += r.ticks;
            sum.moving += r.moving;
        }
        System.out.printf(Locale.ROOT, "AC-IDLE-13: walk+turn %.4f, walk+jump %.4f, sneak+hotbar %.5f of ticks (moving %.3f), n = 20 x 1 h%n",
                sum.walkTurn / (double) sum.ticks, sum.walkJump / (double) sum.ticks, sum.sneakHotbar / (double) sum.ticks, sum.moving / (double) sum.ticks);
        assertTrue(sum.walkTurn > 0, "walking while turning");
        assertTrue(sum.walkJump > 0, "jumping while walking");
        assertTrue(sum.sneakHotbar > 0, "sneaking while scrolling the hotbar");
    }

    /** AC-IDLE-19 单元：4w2 的三种新组合（疾跑中连跳、走着蹲、附近来回跑跳）都出现；照报占全部 tick 的比例 */
    @Test
    void newCouplingsOccur() {
        Run sum = new Run();
        int shuttles = 0, legs = 0;
        for (int i = 0; i < 20; i++) {
            Stepper st = new Stepper(STYLES[i % 4], "compose", "draw", 300 + i);
            for (int t = 0; t < HOUR; t++) st.step(t);
            Run r = st.done();
            sum.sprintJump += r.sprintJump;
            sum.walkSneak += r.walkSneak;
            sum.shuttle += r.shuttle;
            sum.walkTurn += r.walkTurn;
            sum.walkJump += r.walkJump;
            sum.sneakHotbar += r.sneakHotbar;
            sum.ticks += r.ticks;
            int[] k = st.idle.composeCounts();
            shuttles += k[2];
            legs += k[3];
        }
        double n = sum.ticks;
        System.out.printf(Locale.ROOT, "AC-IDLE-19 unit: sprint+jump %.5f, walk+sneak %.4f, shuttle %.4f of ticks (%d shuttles, %.1f legs each); walk+turn %.4f, walk+jump %.4f, sneak+hotbar %.5f; n = 20 x 1 h%n",
                sum.sprintJump / n, sum.walkSneak / n, sum.shuttle / n, shuttles, legs / (double) Math.max(1, shuttles), sum.walkTurn / n, sum.walkJump / n, sum.sneakHotbar / n);
        assertTrue(sum.sprintJump > 0, "jumping while sprinting");
        assertTrue(sum.walkSneak > 0, "sneaking while walking");
        assertTrue(sum.shuttle > 0 && shuttles > 0, "shuttle runs");
    }

    /**
     * AC-IDLE-19 单元：落点检查只放行 x &lt; 1 的地面时，来回跑跳的落点与冲出余量都过检查，来回跑跳中兵始终在 x &lt; 1。
     * 只量来回跑跳的 tick：普通步行的落点不带冲出余量（真实的落点检查自带离边余量），首版连普通步行一起量时滑行越过 0.04 格
     */
    @Test
    void shuttleStaysOnSafeGround() {
        int shuttles = 0;
        double maxX = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            Stepper st = new Stepper(STYLES[i % 4], "compose", "restless", 900 + i);
            st.s.idle.spots = (x, y, z) -> x < 1.0;
            for (int t = 0; t < HOUR / 3; t++) st.step(t);
            Run r = st.done();
            shuttles += st.idle.composeCounts()[2];
            maxX = Math.max(maxX, r.maxX);
        }
        System.out.printf(Locale.ROOT, "AC-IDLE-19 unit safe ground: %d shuttles, max x %.3f%n", shuttles, maxX);
        assertTrue(shuttles > 0, "no shuttle started");
        assertTrue(maxX < 1.0, "left the safe ground: max x " + maxX);
    }

    @Test
    void restlessRatesInBand() {
        Run sum = new Run();
        for (int i = 0; i < 20; i++) {
            Run r = simulate(STYLES[i % 4], "compose", "restless", 500 + i, HOUR);
            sum.jumps += r.jumps;
            sum.hotbar += r.hotbar;
            sum.sneaks += r.sneaks;
            sum.swings += r.swings;
            sum.walks += r.walks;
            sum.eats += r.eats;
            sum.ticks += r.ticks;
        }
        double min = sum.ticks / 1200.0;
        double jump = sum.jumps / min, hot = sum.hotbar / min, sneak = sum.sneaks / min, swing = sum.swings / min, walk = sum.walks / min;
        System.out.printf(Locale.ROOT, "AC-IDLE-14 restless per min: jump %.1f, hotbar %.1f, sneak %.2f, swing %.2f, walk starts %.2f, eat bites %.2f%n",
                jump, hot, sneak, swing, walk, sum.eats / min);
        assertTrue(jump >= 30 && jump <= 46, "jump " + jump);
        assertTrue(hot >= 18 && hot <= 28, "hotbar " + hot);
        assertTrue(Math.abs(sneak - 6.0) <= 0.3 * 6.0, "sneak " + sneak);
        assertTrue(Math.abs(swing - 6.0) <= 0.3 * 6.0, "swing " + swing);
        assertTrue(Math.abs(walk - 4.0) <= 0.3 * 4.0, "walk " + walk);
    }

    @Test
    void noHardConstraintViolations() {
        for (int i = 0; i < 20; i++) {
            Run r = simulate(STYLES[i % 4], "compose", i % 2 == 0 ? "draw" : "restless", 700 + i, HOUR / 2);
            int[] v = {r.sneakSprint, r.useSprint, r.airJump, r.useHotbar, r.useSwing, r.idleSprint};
            assertArrayEquals(new int[6], v, "unit " + i + " sneakSprint/useSprint/airJump/useHotbar/useSwing/idleSprint " + Arrays.toString(v));
        }
    }

    /** 按录下的快照字段重放：新 Idle、同种子同习惯，输出与录的时候逐 tick 相同；只计 tick 调用本身（整段一次计时，没有每次调用的计时开销） */
    static long replay(String style, String engine, long seed, double[][] rec) {
        Idle idle = new Idle();
        Snapshot s = new Snapshot();
        SkillContext c = new SkillContext(s, null, null, habit(style, engine, "draw"), null, Rng.seeded(seed));
        SkillRun r = idle.start(c);
        s.inv.slots.put("#sword", 0);
        s.inv.slots.put("#axe", 1);
        s.inv.slots.put(ItemIds.FOOD, 8);
        s.idle.hotbarUsed = 1 | 2 | 16 | 256;
        s.idle.on = true;
        s.idle.spot = Vec3.ZERO;
        Vec3[] pos = new Vec3[rec.length], eye = new Vec3[rec.length];
        for (int t = 0; t < rec.length; t++) {
            pos[t] = new Vec3(rec[t][0], 0, rec[t][1]);
            eye[t] = new Vec3(rec[t][0], 1.62, rec[t][1]);
        }
        IntentSinkCounter sink = new IntentSinkCounter();
        long t0 = System.nanoTime();
        for (int t = 0; t < rec.length; t++) {
            double[] v = rec[t];
            s.tick = t;
            s.self.pos = pos[t];
            s.self.eye = eye[t];
            s.self.yaw = (float) v[2];
            s.self.pitch = (float) v[3];
            s.self.onGround = v[4] > 0;
            s.self.food = (int) v[5];
            s.self.usingItem = v[6] > 0;
            s.inv.selected = (int) v[7];
            idle.tick(r, c, sink);
        }
        return System.nanoTime() - t0;
    }

    static final class IntentSinkCounter implements io.github.noncontextual.playerecho.brain.core.IntentSink {
        int n;

        @Override
        public void submit(Intent i) {
            n++;
        }
    }

    @Test
    void costNotAboveChain() {
        int n = 100_000;
        double[][][] recChain = new double[4][][], recComp = new double[4][][];
        for (int i = 0; i < 4; i++) {
            Stepper a = new Stepper(STYLES[i], "chain", "draw", 1000 + i), b = new Stepper(STYLES[i], "compose", "draw", 1000 + i);
            a.rec = new double[n][];
            b.rec = new double[n][];
            for (int t = 0; t < n; t++) {
                a.step(t);
                b.step(t);
            }
            recChain[i] = a.rec;
            recComp[i] = b.rec;
        }
        // 计时受机器负载影响：连续三次都测出变慢才判未过
        CostVerdict v = measure(recChain, recComp);
        for (int again = 0; again < 2 && v.regressed(); again++) v = measure(recChain, recComp);
        assertFalse(v.regressed(), "compose slower with evidence: " + v);
    }

    private static CostVerdict measure(double[][][] recChain, double[][][] recComp) {
        // 两套成对交替重放：预热 3 对，再计 15 对；对内先后次序轮换，抵消 JIT / 频率漂移
        int pairs = 15;
        long[] chain = new long[pairs], comp = new long[pairs];
        for (int k = -3; k < pairs; k++) {
            long ch = 0, co = 0;
            for (int i = 0; i < 4; i++) {
                if ((k & 1) == 0) {
                    ch += replay(STYLES[i], "chain", 1000 + i, recChain[i]);
                    co += replay(STYLES[i], "compose", 1000 + i, recComp[i]);
                } else {
                    co += replay(STYLES[i], "compose", 1000 + i, recComp[i]);
                    ch += replay(STYLES[i], "chain", 1000 + i, recChain[i]);
                }
            }
            if (k >= 0) {
                chain[k] = ch;
                comp[k] = co;
            }
        }
        CostVerdict v = costVerdict(chain, comp);
        System.out.printf(Locale.ROOT, "AC-IDLE-16: median ns/tick chain %.1f, compose %.1f; compose slower in %d/%d pairs, median diff %.1f vs noise %.1f ns/tick (400,000 ticks, replay)%n",
                v.chainMedian() / 4e5, v.compMedian() / 4e5, v.slower(), pairs, v.diffMedian() / 4e5, v.noise() / 4e5);
        return v;
    }

    static final java.nio.file.Path OUTPUT_GOLDEN = java.nio.file.Path.of("common/src/test/resources/idle/compose_output_59d9e9b.txt");

    /**
     * AC-IDLE-16 优化的自证（AI 助手 11-01：只改算力、不改行为）：同 costNotAboveChain 的 4 种风格 × 100,000 tick，每 tick compose 交出的全部申请
     * （Intent.toString，含通道、值、带）按 1,000 tick 一块取 FNV-1a 64 位指纹，与 int087 59d9e9b（4w2 合并时、优化前）录下的逐块相同。
     * 闭环模拟：哪一 tick 的输出变了，之后的位置 / 朝向跟着变，第一个不同的块就是变化发生的地方。文件不在时按现行代码录下并判未过（只在优化前录）
     */
    @Test
    void composeOutputUnchanged() throws java.io.IOException {
        List<String> got = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Stepper b = new Stepper(STYLES[i], "compose", "draw", 1000 + i);
            long h = 0xcbf29ce484222325L;
            for (int t = 0; t < 100_000; t++) {
                b.step(t);
                h = fnv(h, "t" + t);
                for (Intent in : b.list) h = fnv(h, in.toString());
                if (t % 1000 == 999) {
                    got.add(STYLES[i] + " " + t + " " + Long.toHexString(h));
                    h = 0xcbf29ce484222325L;
                }
            }
        }
        if (!java.nio.file.Files.exists(OUTPUT_GOLDEN)) {
            java.nio.file.Files.createDirectories(OUTPUT_GOLDEN.getParent());
            java.nio.file.Files.write(OUTPUT_GOLDEN, got);
            fail("recorded " + got.size() + " blocks to " + OUTPUT_GOLDEN.toAbsolutePath());
        }
        List<String> want = java.nio.file.Files.readAllLines(OUTPUT_GOLDEN);
        assertEquals(want.size(), got.size(), "block count");
        for (int k = 0; k < want.size(); k++) assertEquals(want.get(k), got.get(k), "first differing 1,000-tick block");
    }

    static long fnv(long h, String s) {
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return h;
    }

    /** 判定函数自身的对照：真相同不判未过，真慢 10%（噪声 3%）判未过 */
    @Test
    void costVerdictCatchesARealRegression() {
        java.util.Random r = new java.util.Random(7);
        int sameFails = 0, slowCaught = 0;
        for (int trial = 0; trial < 200; trial++) {
            long[] a = new long[15], b = new long[15], c = new long[15];
            for (int k = 0; k < 15; k++) {
                a[k] = Math.round(1e7 * (1 + 0.03 * r.nextGaussian()));
                b[k] = Math.round(1e7 * (1 + 0.03 * r.nextGaussian()));
                c[k] = Math.round(1.1e7 * (1 + 0.03 * r.nextGaussian()));
            }
            if (costVerdict(a, b).regressed()) sameFails++;
            if (costVerdict(a, c).regressed()) slowCaught++;
        }
        assertTrue(sameFails <= 6, "equal engines judged slower " + sameFails + "/200");
        assertTrue(slowCaught >= 190, "10% regression caught only " + slowCaught + "/200");
    }

    record CostVerdict(long chainMedian, long compMedian, int slower, double diffMedian, double noise, boolean regressed) {}

    /** AC-IDLE-16 判定：compose 更慢的对数 ≥ 12/15（单侧符号检验 p = 0.018）且配对差中位 > 旧链计时噪声（1.4826 × MAD） */
    static CostVerdict costVerdict(long[] chain, long[] comp) {
        int n = chain.length, slower = 0;
        double[] diff = new double[n];
        for (int k = 0; k < n; k++) {
            diff[k] = comp[k] - chain[k];
            if (comp[k] > chain[k]) slower++;
        }
        double chainMed = median(Arrays.stream(chain).asDoubleStream().toArray());
        double noise = 1.4826 * median(Arrays.stream(chain).mapToDouble(x -> Math.abs(x - chainMed)).toArray());
        double diffMed = median(diff);
        return new CostVerdict((long) chainMed, (long) median(Arrays.stream(comp).asDoubleStream().toArray()), slower, diffMed, noise,
                slower >= (int) Math.ceil(n * 0.8) && diffMed > noise);
    }

    static double median(double[] xs) {
        double[] s = xs.clone();
        Arrays.sort(s);
        int m = s.length / 2;
        return s.length % 2 == 1 ? s[m] : (s[m - 1] + s[m]) / 2;
    }
}
