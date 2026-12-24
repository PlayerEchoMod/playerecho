package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.Brain;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.SituationLayer;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AC-C6-5 黄金测试：习惯钉在现行值时，新路径（Brain 的情境分类 + Sustain + Eat + 仲裁）逐 tick 的进食输出与旧 Survival.heal / feed 的
 * 纯 Java 移植相同。两边各驱动一份模拟玩家（输入下一 tick HEAD 生效：选格 → 松右键 → 按右键，HEAD 开头在用物品时丢弃按下；吃 32 tick；
 * 金苹果给生命恢复 II），环境（目标距离与方向、被击退、受伤、饥饿、近战段举盾 / 拉弩）每 tick 抽同样多的随机数，所以输出一样则状态一样。
 * 参考实现照旧代码逐行移植，EatInterrupt 保留旧的"已吃 < k"口径（k 金苹果 0、食物 16），借此同时验证新口径"剩余 > k"（k 32 / 16）等价。
 * 新路径的仲裁里另有两个一直想抢的对手（PARALLEL 松右键、BASELINE 选盾格，代表举盾和 EquipmentNormalizer）：进食接管的 tick 它们一捆都拿不到；
 * 每个按住的 tick（模拟里在吃、没放下）右键必须由 Eat 以 HOLD 持有（输出里看不到，单独断言，删掉按住申请时测试会失败）。
 * 唯一有意的差别：回血滞回在参考实现里也每 tick 按当前 health 更新（§6.1）；旧代码吃的过程中不更新，吃到一半血过退出线又掉回去时会多吃一口。
 */
class SustainGoldenTest {
    private static final int SCENARIOS = 200, TICKS = 600;
    private static final int APPLE_SLOT = 2, FOOD_SLOT = 8;
    private static final String SHIELD = "minecraft:shield", CROSSBOW = "minecraft:crossbow", BEEF = "minecraft:cooked_beef";

    enum Use { NONE, SHIELD, CROSSBOW, EAT }

    /** 一 tick 的进食输出：近战段要不要跑、选格、松 / 按右键、视角目标、移动方向 */
    record Out(boolean sustained, boolean release, int press, Vec3 look, double steerX, double steerZ) {
        static final Out IDLE = new Out(false, false, -1, null, Double.NaN, Double.NaN);
    }

    /** 模拟玩家 + 目标 */
    static final class Sim {
        float health, absorption;
        int food, apples, beef, selected, useLeft, regen, crossbowLeft;
        Use using = Use.NONE;
        String eatItem, consumed;
        boolean hasTarget;
        double dist, angle;
        int hurtTime;
        final Rng env;

        Sim(long seed) {
            env = Rng.seeded(seed);
            health = 3 + env.nextInt(18);
            food = 5 + env.nextInt(16);
            apples = env.nextInt(9);
            beef = env.nextInt(4) == 0 ? 0 : 1 + env.nextInt(32);
            selected = 0;
            hasTarget = env.nextBoolean();
            dist = 1 + env.nextDouble() * 20;
            angle = env.nextDouble() * Math.PI * 2;
        }

        Vec3 pos() {
            return Vec3.ZERO;
        }

        Vec3 targetPos() {
            return new Vec3(Math.sin(angle) * dist, 0, Math.cos(angle) * dist);
        }

        /** 下一 tick HEAD：照 InputTick.head 的顺序 */
        void head(Out o) {
            boolean usingAtHead = using != Use.NONE;
            if (o.press >= 0) {
                if (using == Use.EAT && selected != o.press) using = Use.NONE;
                selected = o.press;
            }
            if (o.release && using != Use.NONE) {
                using = Use.NONE;
                crossbowLeft = 0;
            }
            if (o.press >= 0 && !usingAtHead) {
                if (selected == APPLE_SLOT && apples > 0) startEat(ItemIds.GOLDEN_APPLE);
                else if (selected == FOOD_SLOT && beef > 0 && food < 20) startEat(BEEF);
            }
        }

        private void startEat(String item) {
            using = Use.EAT;
            useLeft = 32;
            eatItem = item;
        }

        /** 本 tick 的世界：吃、回血、环境；环境每 tick 抽固定数量的随机数 */
        void world(boolean sustained) {
            consumed = null;
            if (using == Use.EAT && --useLeft == 0) {
                using = Use.NONE;
                consumed = eatItem;
                if (eatItem.equals(ItemIds.GOLDEN_APPLE)) {
                    apples--;
                    regen = 100;
                    absorption = 4;
                    food = Math.min(20, food + 4);
                } else {
                    beef--;
                    food = Math.min(20, food + 8);
                }
            }
            if (regen > 0 && --regen % 25 == 0) health = Math.min(20, health + 1);
            double rTarget = env.nextDouble(), rMove = env.nextDouble(), rTurn = env.nextDouble(), rHurt = env.nextDouble(),
                    rDmg = env.nextDouble(), rDmgAmt = env.nextDouble(), rFood = env.nextDouble(), rShield = env.nextDouble(),
                    rBow = env.nextDouble(), rJump = env.nextDouble();
            if (rTarget < 0.01) hasTarget = !hasTarget;
            // 偶尔扑到身边（疾跑追上）或被击退拉远
            dist = rJump < 0.015 ? 1 + rMove * 2.5 : Math.max(0.5, Math.min(25, dist + (rMove - 0.5) * 1.6 + (rJump < 0.03 ? 6 : 0)));
            angle += (rTurn - 0.5) * 0.3;
            hurtTime = rHurt < 0.08 ? 10 : Math.max(0, hurtTime - 1);
            if (hasTarget && rDmg < 0.05) {
                float dmg = 1 + (float) Math.floor(rDmgAmt * 6);
                float fromAbs = Math.min(absorption, dmg);
                absorption -= fromAbs;
                health = Math.max(1, health - (dmg - fromAbs));
            }
            if (rFood < 0.03) food = Math.max(0, food - 1);
            // 近战段（没被进食接管时）举盾 / 放盾、拉弩
            if (crossbowLeft > 0 && --crossbowLeft == 0) using = Use.NONE;
            if (!sustained && using == Use.NONE && rShield < 0.05) using = Use.SHIELD;
            else if (using == Use.SHIELD && rShield > 0.85) using = Use.NONE;
            if (!sustained && using == Use.NONE && rBow < 0.01) {
                using = Use.CROSSBOW;
                crossbowLeft = 20;
            }
        }

        String state() {
            return String.format("hp=%.1f food=%d apples=%d beef=%d sel=%d using=%s left=%d", health, food, apples, beef, selected, using, useLeft);
        }
    }

    // ---------------- 旧 Survival.heal / feed 的移植 ----------------

    static final class Legacy {
        boolean eating, healing;

        Out step(Sim p) {
            int appleSlot = p.apples > 0 ? APPLE_SLOT : -1, foodSlot = p.beef > 0 ? FOOD_SLOT : -1;
            // 有意差别：滞回每 tick 更新（旧代码在 stillEating 返回之后才更新）
            if (!healing && p.health <= 8 && appleSlot >= 0) healing = true;
            if (healing && (p.health >= 14 || appleSlot < 0)) healing = false;
            boolean[] release = {false};
            int[] press = {-1};
            Vec3[] look = {null};
            double[] steer = {Double.NaN, Double.NaN};
            boolean sustained = heal(p, appleSlot, release, press, look, steer) || feed(p, foodSlot, release, press);
            return new Out(sustained, release[0], press[0], look[0], steer[0], steer[1]);
        }

        private boolean stillEating(Sim p) {
            if (!eating) return false;
            if (p.using == Use.EAT) return true;
            eating = false;
            return false;
        }

        private boolean heal(Sim p, int appleSlot, boolean[] release, int[] press, Vec3[] look, double[] steer) {
            double d = p.hasTarget ? p.dist : Double.MAX_VALUE;
            if (stillEating(p)) {
                int used = 32 - p.useLeft;
                int k = p.eatItem.equals(ItemIds.GOLDEN_APPLE) ? 0 : 16;
                boolean drop = d < 3.5 && used < k;
                if (drop) {
                    release[0] = true;
                    eating = false;
                    // 放下这一口的 tick 不再开新的一口（旧代码靠空档门挡：drop 要求 d < 3.5，恒无空档；UTIL1211 拆门后写明）
                    return false;
                } else {
                    if (p.hasTarget) {
                        Vec3 t = p.targetPos();
                        look[0] = new Vec3(t.x(), 1.62, t.z());
                        steer[0] = p.pos().x() - t.x();
                        steer[1] = p.pos().z() - t.z();
                    }
                    return true;
                }
            }
            // UTIL1211 第 3 步之四：回血开吃不再要空档（贴脸吃的代价在候选集的期望血量差里，这里的回血已是被选中的）
            if (!healing) return false;
            return startEating(p, appleSlot, release, press);
        }

        private boolean feed(Sim p, int foodSlot, boolean[] release, int[] press) {
            if (p.hasTarget && p.dist < 12) return false;
            if (p.food >= 18 || p.food >= 14 && p.health >= 20) return false;
            if (p.using != Use.NONE && p.using != Use.SHIELD) return false;
            return startEating(p, foodSlot, release, press);
        }

        private boolean startEating(Sim p, int slot, boolean[] release, int[] press) {
            if (slot < 0) return false;
            if (p.using != Use.NONE) {
                release[0] = true;
                return true;
            }
            press[0] = slot;
            eating = true;
            return true;
        }
    }

    // ---------------- 新路径 ----------------

    static final class Fresh implements IntentSink {
        final Snapshot snap = new Snapshot();
        final SituationLayer layer = new SituationLayer();
        final Sustain sustain = new Sustain(Sustain.SILENT);
        final SkillRun mount = new SkillRun(sustain, null, Band.MAIN, 0, 0, null);
        final EatFix.Habits habits = new EatFix.Habits();
        final Arbiter arbiter = new Arbiter();
        final List<Intent> intents = new ArrayList<>();
        final SituationLayer.Thresholds th;
        final Rng rng = Rng.seeded(99);
        final IntentOwner shield = competitor(Band.PARALLEL), normalizer = competitor(Band.BASELINE);
        int holdTicks;

        Fresh() throws Exception {
            th = new SituationLayer.Thresholds(8, 14, 8, 14, 4, 3.0, ContentRegistry.load(ContentRegistry.classpath()).geometry);
        }

        @Override
        public void submit(Intent intent) {
            intents.add(intent);
        }

        Out step(Sim p, long tick) {
            Snapshot s = snap;
            s.tick = tick;
            s.self.hp = p.health;
            s.self.absorption = p.absorption;
            s.self.maxHp = 20;
            s.self.food = p.food;
            s.self.pos = p.pos();
            s.self.eye = new Vec3(0, 1.62, 0);
            s.self.onGround = true;
            s.self.usingItem = p.using != Use.NONE;
            s.self.activeConsumable = p.using == Use.EAT;
            s.self.activeItem = switch (p.using) {
                case NONE -> null;
                case SHIELD -> SHIELD;
                case CROSSBOW -> CROSSBOW;
                case EAT -> p.eatItem;
            };
            s.self.useLeft = p.using == Use.NONE ? 0 : p.using == Use.EAT ? p.useLeft : 50;
            s.inv.slots.clear();
            s.inv.counts.clear();
            if (p.apples > 0) {
                s.inv.slots.put(ItemIds.HEAL, APPLE_SLOT);
                s.inv.counts.put(ItemIds.GOLDEN_APPLE, p.apples);
            }
            if (p.beef > 0) s.inv.slots.put(ItemIds.FOOD, FOOD_SLOT);
            s.inv.selected = p.selected;
            s.self.ate = p.consumed;
            s.targets.clear();
            if (p.hasTarget) {
                Snapshot.EnemyView e = new Snapshot.EnemyView();
                e.id = 1;
                e.dist = p.dist;
                e.pos = p.targetPos();
                e.eye = new Vec3(e.pos.x(), 1.62, e.pos.z());
                e.hurtTime = p.hurtTime;
                s.targets.add(e);
            }
            Brain.classify(s, th, layer);
            // 需要层 + 候选集的替身（v3_contracts §6 M5-A）：旧分支判回血的 tick 回血成立、吃是唯一的直接回血做法 → 主技能 sustain
            s.primary = s.situation == Situation.HEAL || s.situation == Situation.ESCAPE && s.hpLow ? "sustain" : null;
            intents.clear();
            sustain.tick(mount, new SkillContext(s, null, EatFix.EAT_L, habits, null, rng, 0), this);
            if (sustain.active()) {
                boolean pressing = intents.stream().anyMatch(it -> it.has(Channel.HOTBAR) && !(it.get(Channel.HOTBAR) instanceof HotbarSlot));
                intents.add(Intent.of(shield).put(Channel.MOUSE_R, Button.RELEASE));
                // 按住期间 Eat 申请的是当前格（持有快捷栏，AC-HOTBAR-1），不算按下；EquipmentNormalizer 只在按下那一 tick 来抢
                if (pressing) intents.add(Intent.of(normalizer).put(Channel.HOTBAR, SHIELD));
            }
            arbiter.resolve(tick, intents, List.of(mount));
            boolean held = false;
            for (Intent it : arbiter.granted()) {
                assertFalse(it.owner() == shield || it.owner() == normalizer, "tick " + tick + ": competitor won " + it);
                if (it.get(Channel.MOUSE_R) == Button.HOLD && it.owner() instanceof SkillRun r && r.skill instanceof Eat) held = true;
            }
            boolean release = false;
            int press = -1;
            Vec3 look = null;
            double sx = Double.NaN, sz = Double.NaN;
            for (Intent it : arbiter.granted()) {
                Object r = it.get(Channel.MOUSE_R), h = it.get(Channel.HOTBAR);
                if (r == Button.RELEASE) release = true;
                if (h instanceof HotbarSlot hs) {
                    assertEquals(Button.HOLD, r, "持有当前格总是和按住一捆");
                    assertEquals(s.inv.selected, hs.slot(), "按住时不换格");
                } else if (h != null) {
                    assertEquals(Button.HOLD, r, "选格总是和按下一捆");
                    press = ItemIds.HEAL.equals(h) ? APPLE_SLOT : FOOD_SLOT;
                } else if (r == Button.HOLD) {
                    // 按住：输入层在已经用着物品时不再按（InputWriter）
                    assertTrue(s.self.usingItem, "没在用物品时单独按住右键");
                }
                if (it.get(Channel.LOOK) instanceof Aim a) look = a.at();
                if (it.get(Channel.MOVE_PLANAR) instanceof Steer st) {
                    sx = st.dx();
                    sz = st.dz();
                }
            }
            if (sustain.active() && p.using == Use.EAT && !release) {
                assertTrue(held, "tick " + tick + ": eating but Eat does not hold MOUSE_R");
                holdTicks++;
            }
            return new Out(sustain.active(), release, press, look, sx, sz);
        }
    }

    @Test
    void newPathMatchesLegacyTickByTick() throws Exception {
        int diffs = 0, eatTicks = 0, presses = 0, drops = 0, releases = 0, heals = 0, feeds = 0, holdTicks = 0;
        List<String> report = new ArrayList<>();
        for (int sc = 0; sc < SCENARIOS; sc++) {
            Sim a = new Sim(1000 + sc), b = new Sim(1000 + sc);
            Legacy ref = new Legacy();
            Fresh neo = new Fresh();
            Out oa = Out.IDLE, ob = Out.IDLE;
            for (int t = 1; t <= TICKS && diffs == 0; t++) {
                a.head(oa);
                b.head(ob);
                a.world(oa.sustained());
                b.world(ob.sustained());
                if (!a.state().equals(b.state())) {
                    diffs++;
                    report.add("scenario " + sc + " tick " + t + " states diverged: legacy " + a.state() + " / new " + b.state());
                    break;
                }
                oa = ref.step(a);
                ob = neo.step(b, t);
                if (!same(oa, ob)) {
                    diffs++;
                    if (report.size() < 10) report.add("scenario " + sc + " tick " + t + " " + a.state() + "\n  legacy " + oa + "\n  new    " + ob);
                }
                if (oa.sustained()) eatTicks++;
                if (oa.press() >= 0) {
                    presses++;
                    if (oa.press() == APPLE_SLOT) heals++;
                    else feeds++;
                }
                if (oa.release()) releases++;
                if (oa.release() && a.using == Use.EAT) drops++;
            }
            holdTicks += neo.holdTicks;
        }
        System.out.printf("golden: %d scenarios x %d ticks, diffs=%d, eatTicks=%d presses=%d (heal %d, feed %d) drops=%d otherReleases=%d%n",
                SCENARIOS, TICKS, diffs, eatTicks, presses, heals, feeds, drops, releases - drops);
        assertEquals(0, diffs, String.join("\n", report));
        // 场景确实走到了各条分支
        assertTrue(eatTicks > 10_000, "eatTicks " + eatTicks);
        assertTrue(heals > 300 && feeds > 100, "heals " + heals + " feeds " + feeds);
        assertTrue(drops > 20, "EatInterrupt drops " + drops);
        assertTrue(releases > drops + 50, "shield / crossbow releases " + (releases - drops));
        assertTrue(presses > 400, "presses " + presses);
        assertTrue(holdTicks > 10_000, "hold ticks " + holdTicks);
    }

    private static IntentOwner competitor(Band band) {
        return new IntentOwner() {
            @Override
            public Band band() {
                return band;
            }

            @Override
            public int regOrder() {
                return 50;
            }

            @Override
            public void denied(Intent intent) {}
        };
    }

    private static boolean same(Out a, Out b) {
        return a.sustained() == b.sustained() && a.release() == b.release() && a.press() == b.press() && (a.look() == null) == (b.look() == null)
                && eq(a.steerX(), b.steerX()) && eq(a.steerZ(), b.steerZ());
    }

    private static boolean eq(double x, double y) {
        return Double.isNaN(x) ? Double.isNaN(y) : Math.abs(x - y) < 1e-12;
    }
}
