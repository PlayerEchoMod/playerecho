package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.HealingFood;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.Arbiter;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentOwner;
import io.github.noncontextual.playerecho.brain.core.Steer;
import io.github.noncontextual.playerecho.brain.core.Purpose;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Eat 的时间线、EatInterrupt、EatMove（docs/SKILLS.md §4.7；AC-C6-4、7、8、9、11） */
class EatTest {
    private static final String BEEF = "minecraft:cooked_beef", SHIELD = "minecraft:shield";

    private final EatFix f = new EatFix();
    private final Eat eat = new Eat();

    /** 开吃到按住第一 tick：按下捆 → 下一 tick 在吃 */
    private SkillRun holding(Purpose p, String item, int left) {
        SkillContext c = f.ctx(p);
        SkillRun r = eat.start(c);
        assertEquals(Status.RUNNING, eat.tick(r, c, f));
        f.next();
        f.eating(item, left);
        return r;
    }

    @Test
    void pressIsOneBundleOfSlotAndRightClick() {
        SkillContext c = f.ctx(Purpose.HEAL);
        SkillRun r = eat.start(c);
        assertEquals(Status.RUNNING, eat.tick(r, c, f));
        assertEquals(1, f.out.size());
        Intent press = f.out.get(0);
        assertEquals(ItemIds.HEAL, press.get(Channel.HOTBAR));
        assertEquals(Button.HOLD, press.get(Channel.MOUSE_R));
        assertEquals(Band.MAIN, press.band());
    }

    /** AC-C6-7：举着盾时先松右键，下一 tick 才选格 + 按下 */
    @Test
    void shieldUpReleasesFirst() {
        f.using(SHIELD);
        SkillContext c = f.ctx(Purpose.HEAL);
        SkillRun r = eat.start(c);
        eat.tick(r, c, f);
        assertEquals(1, f.out.size());
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R));
        assertNull(f.get(Channel.HOTBAR));
        f.next();
        eat.tick(r, c, f);
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R), "盾还在用：继续只松");
        f.next();
        f.idle();
        eat.tick(r, c, f);
        assertEquals(ItemIds.HEAL, f.get(Channel.HOTBAR));
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
    }

    /** AC-C6-7、AC-C6-11 back / toward：每 tick 占住右键，视角对着对手眼睛，移动方向 = 自己 − 对手；从不交左键 */
    @Test
    void holdKeepsRightAndBacksOff() {
        SkillRun r = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        for (int t = 0; t < 30; t++) {
            assertEquals(Status.RUNNING, eat.tick(r, f.ctx(Purpose.HEAL), f));
            assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
            assertNull(f.get(Channel.MOUSE_L));
            // 按住时同捆申请当前格：仲裁里持有快捷栏到吃完（AC-HOTBAR-1），不换格
            assertEquals(new io.github.noncontextual.playerecho.brain.core.HotbarSlot(f.snap.inv.selected), f.get(Channel.HOTBAR));
            assertEquals(new Aim(f.snap.target().eye), f.get(Channel.LOOK));
            Steer s = (Steer) f.get(Channel.MOVE_PLANAR);
            assertEquals(0, s.dx(), 1e-9);
            assertEquals(-f.snap.target().dist, s.dz(), 1e-9);
            assertTrue(eat.moved());
            assertEquals(3, f.out.size(), "右键、视角、移动各一捆");
            f.next();
            f.eating(ItemIds.GOLDEN_APPLE, 30 - t);
        }
    }

    /** 边走边吃（作者 11-06 晚）：宿主判成立的 tick 只占右键（同捆当前格），不交 EatMove 的视角 / 移动；不成立（交战中）照旧后退 */
    @Test
    void walkingEatLeavesLookAndLegsToTheTravel() {
        boolean[] walking = {true};
        Eat w = new Eat(null, () -> walking[0]);
        SkillContext c = f.ctx(Purpose.FEED);
        SkillRun r = w.start(c);
        w.tick(r, c, f);
        f.next();
        f.eating(BEEF, 31);
        for (int t = 0; t < 5; t++) {
            assertEquals(Status.RUNNING, w.tick(r, f.ctx(Purpose.FEED), f));
            assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
            assertNull(f.get(Channel.LOOK));
            assertNull(f.get(Channel.MOVE_PLANAR));
            assertFalse(w.moved());
            assertEquals(1, f.out.size(), "只有右键那一捆");
            f.next();
            f.eating(BEEF, 30 - t);
        }
        walking[0] = false;
        w.tick(r, f.ctx(Purpose.FEED), f);
        assertNotNull(f.get(Channel.MOVE_PLANAR), "不在边走边吃：EatMove 照旧");
        assertTrue(w.moved());
    }

    @Test
    void finishedWhenItemConsumed() {
        SkillRun r = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        f.next();
        f.idle();
        f.snap.self.ate = ItemIds.GOLDEN_APPLE;
        assertEquals(Status.SUCCESS, eat.tick(r, f.ctx(Purpose.HEAL), f));
        assertEquals(Eat.Outcome.FINISHED, eat.outcome());
        assertTrue(f.out.isEmpty());
    }

    /** AC-C6-8 / 9：按住期间停止使用而物品还在（切格、右键被松开）= 外部中止，返回 SUCCESS（不进失败冷却） */
    @Test
    void hotbarChangeOrReleaseIsBroken() {
        SkillRun r = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        f.next();
        f.idle();
        f.snap.inv.selected = 3;
        assertEquals(Status.SUCCESS, eat.tick(r, f.ctx(Purpose.HEAL), f));
        assertEquals(Eat.Outcome.BROKEN, eat.outcome());
    }

    /** 审计修正：确认步要在吃这一用途的物品；按住期间在用的换了物品 = 外部中止；物品被挪走（没吃完、没有 ate）= 外部中止，不是吃完 */
    @Test
    void itemIdentityAndRealConsumption() {
        SkillContext c = f.ctx(Purpose.HEAL);
        SkillRun r = eat.start(c);
        eat.tick(r, c, f);
        f.next();
        f.eating(BEEF, 31);
        assertEquals(Status.FAILURE, eat.tick(r, c, f), "HEAL 按下后在吃牛排：不认");
        assertEquals(Eat.Outcome.STUCK, eat.outcome());

        Eat feed = new Eat();
        f.next();
        f.idle();
        SkillContext fc = f.ctx(Purpose.FEED);
        SkillRun r2 = feed.start(fc);
        feed.tick(r2, fc, f);
        f.next();
        f.eating(ItemIds.GOLDEN_APPLE, 31);
        assertEquals(Status.FAILURE, feed.tick(r2, fc, f), "FEED 按下后在吃金苹果：不认");

        f.next();
        f.idle();
        SkillRun r3 = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        eat.tick(r3, f.ctx(Purpose.HEAL), f);
        f.next();
        f.eating("minecraft:bread", 30);
        assertEquals(Status.SUCCESS, eat.tick(r3, f.ctx(Purpose.HEAL), f));
        assertEquals(Eat.Outcome.BROKEN, eat.outcome(), "在用的换成了面包");

        f.next();
        f.idle();
        SkillRun r4 = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        eat.tick(r4, f.ctx(Purpose.HEAL), f);
        f.next();
        f.idle();
        f.snap.report.consumed = ItemIds.GOLDEN_APPLE;
        assertEquals(Status.SUCCESS, eat.tick(r4, f.ctx(Purpose.HEAL), f));
        assertEquals(Eat.Outcome.BROKEN, eat.outcome(), "快捷栏少了一个（挪进背包）但原版没吃完：外部中止");
    }

    /** AC-C6-9：按下后下一 tick 没在吃 = 进食卡死 FAILURE */
    @Test
    void notAcceptedIsStuck() {
        SkillContext c = f.ctx(Purpose.FEED);
        SkillRun r = eat.start(c);
        eat.tick(r, c, f);
        assertEquals(ItemIds.FOOD, f.get(Channel.HOTBAR));
        f.next();
        assertEquals(Status.FAILURE, eat.tick(r, c, f));
        assertEquals(Eat.Outcome.STUCK, eat.outcome());
    }

    /** AC-C6-4：剩余 > k 且目标在 dist 内才放下；牛排 k = 16，金苹果 k = 32（开吃就吃完） */
    @Test
    void interruptByRemainingTicks() {
        SkillRun r = holding(Purpose.FEED, BEEF, 20);
        f.enemy(3.6);
        assertEquals(Status.RUNNING, eat.tick(r, f.ctx(Purpose.FEED), f), "3.6 ≥ 3.5：不放下");
        f.next();
        f.eating(BEEF, 17);
        f.enemy(3.4);
        assertEquals(Status.SUCCESS, eat.tick(r, f.ctx(Purpose.FEED), f));
        assertEquals(Eat.Outcome.INTERRUPTED, eat.outcome());
        assertEquals(Button.RELEASE, f.get(Channel.MOUSE_R));
        assertEquals(1, f.out.size(), "放下那一 tick 只交松右键");
        assertEquals(17, eat.endLeft());
        assertEquals(16, eat.endK());

        f.next();
        Eat other = new Eat();
        SkillContext c = f.ctx(Purpose.FEED);
        f.idle();
        SkillRun r2 = other.start(c);
        other.tick(r2, c, f);
        f.next();
        f.eating(BEEF, 16);
        f.enemy(1.0);
        assertEquals(Status.RUNNING, other.tick(r2, c, f), "剩余 16 ≤ k：吃完");

        f.next();
        Eat apple = new Eat();
        f.idle();
        SkillRun r3 = apple.start(f.ctx(Purpose.HEAL));
        apple.tick(r3, f.ctx(Purpose.HEAL), f);
        for (int left = 31; left > 0; left--) {
            f.next();
            f.eating(ItemIds.GOLDEN_APPLE, left);
            f.enemy(1.0);
            assertEquals(Status.RUNNING, apple.tick(r3, f.ctx(Purpose.HEAL), f), "金苹果剩余永远 ≤ 32，left " + left);
        }

        f.habits.nums.put("eatInterrupt.k.golden_apple", 8.0);
        f.next();
        f.idle();
        f.noEnemy();
        Eat custom = new Eat();
        SkillRun r4 = custom.start(f.ctx(Purpose.BUFF));
        custom.tick(r4, f.ctx(Purpose.BUFF), f);
        f.next();
        f.eating(ItemIds.GOLDEN_APPLE, 9);
        f.noEnemy();
        f.enemy(1.0);
        assertEquals(Status.SUCCESS, custom.tick(r4, f.ctx(Purpose.BUFF), f), "补吸收 k 改成 8：剩余 9 放下");
    }

    /** EATSTOP1212：回血吃不按距离放下（停不停归需要层），对手贴身、剩余远超打断线也照吃 */
    @Test
    void healIsNotDroppedByDistance() {
        f.habits.nums.put("eatInterrupt.k.golden_apple", 8.0);
        f.habits.nums.put("commit.eat", 0.0);
        f.idle();
        f.noEnemy();
        Eat e = new Eat();
        SkillRun r = e.start(f.ctx(Purpose.HEAL));
        e.tick(r, f.ctx(Purpose.HEAL), f);
        for (int left = 31; left > 20; left--) {
            f.next();
            f.eating(ItemIds.GOLDEN_APPLE, left);
            f.noEnemy();
            f.enemy(1.0);
            assertEquals(Status.RUNNING, e.tick(r, f.ctx(Purpose.HEAL), f), "left " + left);
        }
    }

    /**
     * D3（AI 助手代定（11-05 夜，作者授权））：生效打断线 = eatInterrupt.k × commit.eat。金苹果 k 32：承诺 0.5 的兵剩 17 时对手贴身放下、剩 16 吃完；
     * 承诺 0 的兵剩 1 也放下；承诺 1 的兵开吃就吃完（同 eatInterruptAndK 的现行值）
     */
    @Test
    void interruptLineScalesWithCommitment() {
        f.habits.nums.put("commit.eat", 0.5);
        assertEquals(Status.SUCCESS, holdAndCloseIn(17), "0.5 × 32 = 16: 17 left is dropped");
        assertEquals(Eat.Outcome.INTERRUPTED, eat.outcome());
        assertEquals(16, eat.endK());
        assertEquals(Status.RUNNING, holdAndCloseIn(16), "16 left: finishes");
        f.habits.nums.put("commit.eat", 0.0);
        assertEquals(Status.SUCCESS, holdAndCloseIn(1), "commitment 0 drops whatever is left");
        f.habits.nums.put("commit.eat", 1.0);
        assertEquals(Status.RUNNING, holdAndCloseIn(31), "commitment 1: k 32, finishes from the first bite");
    }

    /** 补吸收按住金苹果、剩 left tick 时对手贴到 1 格：这一 tick 的结果（回血吃不按距离放下，EATSTOP1212） */
    private Status holdAndCloseIn(int left) {
        f.next();
        f.idle();
        f.enemy(8.0);
        SkillRun r = holding(Purpose.BUFF, ItemIds.GOLDEN_APPLE, left);
        f.enemy(1.0);
        return eat.tick(r, f.ctx(Purpose.BUFF), f);
    }

    /** AC-C6-8：TotemSwap（REFLEX）同 tick 拿走 HOTBAR → Eat 整捆不生效（不会只按右键），下一 tick 原样重试；连续被拒超过 3 tick FAILURE */
    @Test
    void totemSwapWinsHotbarAndEatRetries() {
        IntentOwner totem = new IntentOwner() {
            @Override
            public Band band() {
                return Band.REFLEX;
            }

            @Override
            public int regOrder() {
                return 0;
            }

            @Override
            public void denied(Intent intent) {
                fail("totem denied");
            }
        };
        Arbiter arb = new Arbiter();
        SkillContext c = f.ctx(Purpose.HEAL);
        SkillRun r = eat.start(c);
        for (int t = 1; t <= 4; t++) {
            eat.tick(r, c, f);
            List<Intent> all = new ArrayList<>(f.out);
            all.add(Intent.of(totem).put(Channel.HOTBAR, "minecraft:totem_of_undying"));
            arb.resolve(t, all, List.of());
            assertEquals(1, arb.granted().size());
            assertSame(totem, arb.granted().get(0).owner());
            assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R), "按下捆整捆作废，右键没按");
            assertEquals(Eat.PRESS, r.step, "退回按下步");
            f.next();
        }
        assertEquals(Status.FAILURE, eat.tick(r, c, f), "连续被拒 4 tick");
        assertEquals(Eat.Outcome.STUCK, eat.outcome());

        Eat again = new Eat();
        f.next();
        SkillRun r2 = again.start(c);
        again.tick(r2, c, f);
        arb.resolve(10, new ArrayList<>(f.out), List.of());
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R), "没有争抢时按下");
        assertEquals(Eat.CONFIRM, r2.step);
    }

    /** AC-C6-11 strafe：移动方向垂直于"对手 → 自己"，按 strafe.reversalTicks 换向 */
    @Test
    void strafeIsPerpendicularAndReverses() {
        f.habits.strs.put("heal.moveWhileEating", "strafe");
        f.habits.nums.put("strafe.reversalTicks.0", 5.0);
        f.habits.nums.put("strafe.reversalTicks.1", 5.0);
        SkillRun r = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        int flips = 0;
        double prev = 0;
        for (int t = 0; t < 21; t++) {
            eat.tick(r, f.ctx(Purpose.HEAL), f);
            Steer s = (Steer) f.get(Channel.MOVE_PLANAR);
            double ax = 0 - f.snap.target().pos.x(), az = 0 - f.snap.target().pos.z();
            double cos = (s.dx() * ax + s.dz() * az) / Math.hypot(s.dx(), s.dz()) / Math.hypot(ax, az);
            assertEquals(90, Math.toDegrees(Math.acos(cos)), 1);
            if (prev != 0 && Math.signum(prev) != Math.signum(s.dx())) flips++;
            prev = s.dx();
            f.next();
            f.eating(ItemIds.GOLDEN_APPLE, 30 - t);
        }
        assertEquals(4, flips, "每 5 tick 换一次向");
    }

    /** AC-C6-11 none / away：不交移动；视角水平方向与"自己 → 对手"相反 */
    @Test
    void noneStandsAndAwayLooksAway() {
        f.habits.strs.put("heal.moveWhileEating", "none");
        f.habits.strs.put("heal.facing", "away");
        SkillRun r = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        assertNull(f.get(Channel.MOVE_PLANAR));
        assertFalse(eat.moved());
        Aim a = (Aim) f.get(Channel.LOOK);
        double lx = a.at().x() - f.snap.self.eye.x(), lz = a.at().z() - f.snap.self.eye.z();
        double tx = f.snap.target().eye.x() - f.snap.self.eye.x(), tz = f.snap.target().eye.z() - f.snap.self.eye.z();
        double cos = (lx * tx + lz * tz) / Math.hypot(lx, lz) / Math.hypot(tx, tz);
        assertEquals(180, Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos)))), 1);
        assertEquals(f.snap.self.eye.y(), a.at().y(), 1e-9, "俯仰水平");
    }

    @Test
    void noTargetStandsStill() {
        f.noEnemy();
        SkillRun r = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        assertEquals(1, f.out.size());
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
    }

    @Test
    void standStillTierNeverMoves() {
        SkillRun r = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        SkillContext c = new SkillContext(f.snap, null, new io.github.noncontextual.playerecho.brain.data.ProfParams() {
            @Override
            public int tier() {
                return 1;
            }

            @Override
            public String method() {
                return "standStill";
            }

            @Override
            public io.github.noncontextual.playerecho.brain.core.Dist dist(String key) {
                throw new IllegalArgumentException(key);
            }

            @Override
            public double num(String key, double fallback) {
                return fallback;
            }
        }, f.habits, Purpose.HEAL, f.rng);
        eat.tick(r, c, f);
        assertNull(f.get(Channel.MOVE_PLANAR));
    }

    /** AC-EAT-MOVE-1：strafe 在看得见的对手 8 格内带后撤分量（横移 1 : 后撤 0.5 归一，离"远离对手"方向 63.4°），8 格外或看不见时纯横移 */
    @Test
    void strafeAddsBackWithinEight() {
        f.habits.strs.put("heal.moveWhileEating", "strafe");
        for (double d : new double[]{5, 7.9, 8.5, 12}) {
            for (boolean visible : new boolean[]{true, false}) {
                f.enemy(d).visible = visible;
                SkillRun r = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
                eat.tick(r, f.ctx(Purpose.HEAL), f);
                Steer s = (Steer) f.get(Channel.MOVE_PLANAR);
                double ax = -f.snap.target().pos.x(), az = -f.snap.target().pos.z();
                double deg = Math.toDegrees(Math.acos((s.dx() * ax + s.dz() * az) / Math.hypot(s.dx(), s.dz()) / Math.hypot(ax, az)));
                assertEquals(1, Math.hypot(s.dx(), s.dz()), 1e-9, "归一");
                assertEquals(visible && d < 8 ? Math.toDegrees(Math.atan2(1, 0.5)) : 90, deg, 0.5, "d " + d + " visible " + visible);
                f.next();
                f.idle();
            }
        }
    }

    /** AC-EAT-MOVE-1：heal.jump = true 只在看得见对手且着地时起跳；没有对手、看不见对手、腾空都不跳 */
    @Test
    void jumpsOnlyWithVisibleEnemyOnGround() {
        f.habits.strs.put("heal.jump", "true");
        f.enemy(8).visible = true;
        SkillRun r = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        assertEquals(Boolean.TRUE, f.get(Channel.JUMP));
        f.next();
        f.snap.self.onGround = false;
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        assertNull(f.get(Channel.JUMP), "腾空不按");
        f.next();
        f.snap.self.onGround = true;
        f.snap.target().visible = false;
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        assertNull(f.get(Channel.JUMP), "看不见对手不跳");
        f.next();
        f.noEnemy();
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        assertNull(f.get(Channel.JUMP), "没有对手不原地蹦");
        f.next();
        f.habits.strs.put("heal.jump", "false");
        f.enemy(8).visible = true;
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        assertNull(f.get(Channel.JUMP), "heal.jump = false 不跳");
    }

    /** AC-EAT-MOVE-1：档 3 的兵（tier.base）不站着吃，抽到 none 按 strafe 走；档 2 照旧站着 */
    @Test
    void tierThreeNeverStands() {
        f.habits.strs.put("heal.moveWhileEating", "none");
        f.habits.nums.put("tier.base", 2.0);
        assertEquals(io.github.noncontextual.playerecho.brain.control.EatMove.Mode.NONE, io.github.noncontextual.playerecho.brain.control.EatMove.mode(f.habits));
        f.habits.nums.put("tier.base", 3.0);
        assertEquals(io.github.noncontextual.playerecho.brain.control.EatMove.Mode.STRAFE, io.github.noncontextual.playerecho.brain.control.EatMove.mode(f.habits));
        SkillRun r = holding(Purpose.HEAL, ItemIds.GOLDEN_APPLE, 31);
        eat.tick(r, f.ctx(Purpose.HEAL), f);
        assertNotNull(f.get(Channel.MOVE_PLANAR), "档 3 抽到 none 也在动");
        f.habits.strs.put("heal.moveWhileEating", "back");
        assertEquals(io.github.noncontextual.playerecho.brain.control.EatMove.Mode.BACK, io.github.noncontextual.playerecho.brain.control.EatMove.mode(f.habits));
    }

    /** W5 11-23 B1：红心与吸收分开算；满红心缺黄心仍算收益，满红心满黄心为 0；GapTechnique.AVOID 只看有没有回血手段 */
    @Test
    void healGainSplitsRedAndAbsorptionAndAvoidChecksMeansOnly() {
        var s = f.snap;
        s.inv.counts.put(ItemIds.GOLDEN_APPLE, 4);
        s.self.maxHp = 20;
        // 满红心缺黄心
        s.self.hp = 20;
        s.self.absorption = 0;
        assertEquals(4.0, HealingFood.healGain(s), 1e-9);
        assertTrue(HealingFood.healPays(s));
        // 满红心满黄心
        s.self.absorption = 4;
        assertEquals(0.0, HealingFood.healGain(s), 1e-9);
        assertFalse(HealingFood.healPays(s));
        // 残血（缺 3 红心 + 缺 4 黄心 = 7）
        s.self.hp = 17;
        s.self.absorption = 0;
        assertEquals(7.0, HealingFood.healGain(s), 1e-9);
        assertTrue(HealingFood.healPays(s));
        // GapTechnique AVOID：满红心满黄心带金苹果时 healMeans 仍为真，AVOID 可行而 HEAL 不可行
        s.self.hp = 20;
        s.self.absorption = 4;
        assertTrue(io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique.healMeans(s));
        var gap = new io.github.noncontextual.playerecho.brain.skill.escape.GapTechnique(0, null) {
            @Override protected boolean means(SkillContext c) { return true; }
            @Override public String id() { return "testGap"; }
            @Override public java.util.Set<Purpose> purposes() { return java.util.Set.of(); }
            @Override public double suitability(SkillContext c) { return 1; }
            @Override public io.github.noncontextual.playerecho.brain.core.Range effectiveRange(SkillContext c) { return new io.github.noncontextual.playerecho.brain.core.Range(0, 0); }
            @Override public SkillRun start(SkillContext c) { throw new UnsupportedOperationException(); }
            @Override public Status tick(SkillRun r, SkillContext c, io.github.noncontextual.playerecho.brain.core.IntentSink out) { return Status.SUCCESS; }
            @Override public io.github.noncontextual.playerecho.brain.skill.Interruptibility interruptibility(SkillRun r) { return io.github.noncontextual.playerecho.brain.skill.Interruptibility.ANY; }
        };
        SkillContext c = f.ctx(Purpose.HEAL);
        assertTrue(gap.feasible(c, io.github.noncontextual.playerecho.brain.core.Need.AVOID), "full hp + full absorption with apple still allows AVOID");
        assertFalse(gap.feasible(c, io.github.noncontextual.playerecho.brain.core.Need.HEAL), "full hp + full absorption does not pay for HEAL gap");
    }

    /** 刚举起的盾在 SHIELD_HOLD 期内被仲裁器保住时，Eat 在 FREE 步的松右键被拒不计入 PRESS 连续被拒；盾放下后顺利开吃不误判 STUCK */
    @Test
    void eatWaitsOutYoungShieldWithoutTurningStuck() {
        Arbiter arb = new Arbiter();
        IntentOwner shield = new IntentOwner() {
            @Override public Band band() { return Band.PARALLEL; }
            @Override public int regOrder() { return 5; }
            @Override public void denied(Intent intent) {}
        };
        Intent raise = Intent.of(shield).put(Channel.MOUSE_R, Button.HOLD);
        raise.minHold = true;
        arb.resolve(1, List.of(raise), List.of(), false);
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R));

        f.using(SHIELD);
        SkillContext c = f.ctx(Purpose.HEAL);
        SkillRun r = eat.start(c);
        // 连续 9 tick（> SkillRun.MAX_DENIED）在 FREE 步被 young 盾拒掉松右键
        for (int t = 2; t <= Arbiter.SHIELD_HOLD; t++) {
            f.next();
            assertEquals(Status.RUNNING, eat.tick(r, c, f));
            arb.resolve(t, new ArrayList<>(f.out), List.of(), true);
            assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R), "t=" + t + " 盾仍在 SHIELD_HOLD 内");
        }
        // 满 SHIELD_HOLD 后松右键成功，下一 tick 进入 PRESS 顺利按下金苹果，不报 STUCK
        f.next();
        assertEquals(Status.RUNNING, eat.tick(r, c, f));
        arb.resolve(Arbiter.SHIELD_HOLD + 1, new ArrayList<>(f.out), List.of(), true);
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R), "SHIELD_HOLD 结束，松盾成功");

        f.next();
        f.idle();
        assertEquals(Status.RUNNING, eat.tick(r, c, f), "不被 FREE 步的被拒次数毒死");
        assertNull(eat.outcome());
        assertEquals(ItemIds.HEAL, f.get(Channel.HOTBAR));
        assertEquals(Button.HOLD, f.get(Channel.MOUSE_R));
    }
}
