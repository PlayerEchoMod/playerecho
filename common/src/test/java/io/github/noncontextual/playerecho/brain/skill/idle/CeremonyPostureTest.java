package io.github.noncontextual.playerecho.brain.skill.idle;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 仪态 / 即时指令的姿态车道（stance_v3 §4、§5，AC-STANCE3-5..7）：按键（左右键互斥、点按一次 / 长按、举盾 = 右键长按 + 副手盾）、主 / 副手物品
 * （没有 → 空手，主副手同一件主手优先）、打起来也照设定（隐身投送那一层除外）、跳跃键 / 蹲键、朝向；喷隐身一单做一次（合用一瓶的角色、习惯上 / 下）、随机等待的盔甲
 */
class CeremonyPostureTest {
    private static final class Unit {
        final Snapshot s = new Snapshot();
        final CeremonyPosture skill = new CeremonyPosture();
        final List<Intent> out = new ArrayList<>();
        final Map<String, Double> habits = new HashMap<>();
        final Map<String, String> strs = new HashMap<>();
        final SkillContext c = new SkillContext(s, null, null, new io.github.noncontextual.playerecho.brain.data.HabitView() {
            @Override
            public double num(String key, double def) {
                return habits.getOrDefault(key, def);
            }

            @Override
            public String str(String key, String def) {
                return strs.getOrDefault(key, def);
            }
        }, null, Rng.seeded(1));
        final SkillRun run = new SkillRun(skill, null, Band.COMMAND, 0, 0, null);

        Unit(Ceremony k) {
            s.ceremony.settings = k;
            s.inv.selected = 0;
            s.need = Need.IDLE;
        }

        Unit hands(Ceremony.Hold main, Ceremony.Hold off) {
            s.ceremony.main = main;
            s.ceremony.off = off;
            return this;
        }

        /** 只有即时指令 */
        static Unit forced(Ceremony.Forced kind, long id) {
            Unit u = new Unit(Ceremony.DEFAULT);
            u.s.ceremony.forced = kind;
            u.s.ceremony.forcedId = id;
            return u;
        }

        void habit(String key, double v) {
            habits.put(key, v);
        }

        void tick(long t) {
            s.tick = t;
            out.clear();
            skill.tick(run, c, out::add);
        }

        Object hotbar() {
            for (Intent i : out) if (i.has(Channel.HOTBAR)) return i.get(Channel.HOTBAR);
            return null;
        }

        Intent with(Channel ch) {
            for (Intent i : out) if (i.has(ch)) return i;
            return null;
        }

        /** 从 from 起逐 tick 跑到交出背包活（盔甲先等一小段随机时间）；返回那一 tick */
        long untilHotbar(long from) {
            for (long t = from; t < from + 40; t++) {
                tick(t);
                if (hotbar() != null) return t;
            }
            throw new AssertionError("no inventory work within 40 ticks of " + from);
        }
    }

    private static final Ceremony K = Ceremony.DEFAULT;

    @Test void keysAreMutuallyExclusiveAndEverythingRoundTrips() {
        Ceremony k = K.withLeft(Ceremony.Press.TAP);
        assertEquals(Ceremony.Press.NONE, k.withRight(Ceremony.Press.HOLD).left(), "setting the right key clears the left");
        assertEquals(Ceremony.Press.NONE, k.withRight(Ceremony.Press.HOLD).withLeft(Ceremony.Press.HOLD).right(), "and vice versa");
        assertThrows(IllegalArgumentException.class, () -> new Ceremony(Ceremony.Press.TAP, Ceremony.Press.TAP, Ceremony.Jump.DEFAULT, Ceremony.Crouch.DEFAULT,
                Ceremony.NO_PITCH, Ceremony.Facing.DEFAULT, null, null, null, Ceremony.Formation.KEEP, 2));
        assertEquals(k, Ceremony.read(k.json()));
        Ceremony gaze = K.withFacing(Ceremony.Facing.SAME).withPitch(-45).withCrouch(Ceremony.Crouch.HOLD).withJump(Ceremony.Jump.HOLD);
        assertEquals(gaze, Ceremony.read(gaze.json()));
        Ceremony.Equip e = new Ceremony.Equip(true, Ceremony.Hold.BOW, Ceremony.Hold.SHIELD);
        assertEquals(e, Ceremony.Equip.read(e.json()));
        assertEquals(Ceremony.Equip.DEFAULT, Ceremony.Equip.read(Ceremony.Equip.DEFAULT.json()));
        assertEquals("{}", Ceremony.Equip.DEFAULT.json().toString(), "defaults are not written");
    }

    @Test void allDefaultSubmitsNothing() {
        Unit u = new Unit(K);
        u.s.ceremony.armorWorn[1] = true;
        for (int t = 0; t < 40; t++) {
            u.tick(t);
            assertTrue(u.out.isEmpty());
        }
    }

    /** AC-STANCE3-5：主手剑 + 副手盾 + 右键长按 = 举盾行军；来了敌人也照设定（作者 11-07「打起来也照设定」） */
    @Test void swordAndShieldWithRightHoldRaisesTheShieldAlsoWhenFighting() {
        Unit u = new Unit(K.withRight(Ceremony.Press.HOLD)).hands(Ceremony.Hold.SWORD, Ceremony.Hold.SHIELD);
        var v = u.s.ceremony;
        v.offEmpty = false; v.offFrom = 13; v.emptyHotbar = 6; v.emptyPack = 20; v.mainHotbar = 2;
        u.tick(0);
        assertEquals(List.of(InvOp.swapPlayer(13, 40)), ((InvTxn) u.hotbar()).clicks(), "the backpack shield goes into the off hand first");
        assertTrue(u.with(Channel.HOTBAR).posture, "posture inventory work is exempt from the main-hand pin");
        assertEquals(CeremonyPosture.FORCED_SUB, u.with(Channel.HOTBAR).subPriority());
        ((InvTxn) u.hotbar()).finish(AtomResult.DONE);
        v.offFrom = -1; v.offMatch = v.shieldOff = true;
        u.tick(1);
        assertEquals(new HotbarSlot(2), u.hotbar(), "then the sword is selected");
        v.mainMatch = true; v.mainHotbar = -1;
        u.tick(2);
        Intent hold = u.with(Channel.MOUSE_R);
        assertEquals(Button.HOLD, hold.get(Channel.MOUSE_R), "right key held every tick");
        assertFalse(hold.passiveShield, "a plain vanilla hold: main hand first, then the off-hand shield");
        assertFalse(u.skill.everyTick(), "a held key survives LOD backfill");
        u.s.targets.add(new Snapshot.EnemyView());
        u.tick(3);
        assertEquals(Button.HOLD, u.with(Channel.MOUSE_R).get(Channel.MOUSE_R), "an enemy: still as set");
        assertTrue(u.s.mainHeld() && u.s.offHeld(), "the weapon / offhand invariants keep standing aside while fighting");
    }

    /** 主副手要同一件、只有一件：主手优先，副手空（stance_v3 §4） */
    @Test void bothHandsWantTheOnlyShieldMainWins() {
        Unit u = new Unit(K).hands(Ceremony.Hold.SHIELD, Ceremony.Hold.SHIELD);
        var v = u.s.ceremony;
        v.mainInOff = true; v.offMatch = true; v.offEmpty = false; v.emptyPack = 20; v.mainEmpty = false;
        assertEquals(Ceremony.Hold.EMPTY, CeremonyPosture.effectiveOff(Ceremony.Hold.SHIELD, Ceremony.Hold.SHIELD, v), "the off hand gives the shield up");
        assertEquals(Ceremony.Hold.SHIELD, CeremonyPosture.effectiveMain(Ceremony.Hold.SHIELD, v), "the main hand still wants it (it is in the off hand)");
        u.tick(0);
        assertEquals(List.of(InvOp.swapPlayer(20, 40)), ((InvTxn) u.hotbar()).clicks(), "first the off-hand shield goes into the pack");
        ((InvTxn) u.hotbar()).finish(AtomResult.DONE);
        v.mainInOff = false; v.offMatch = false; v.offEmpty = true; v.mainPack = 20; v.offFrom = -1;
        u.s.inv.mainKinds[20] = "SHIELD";
        u.s.inv.mainCounts[20] = 1;
        u.tick(1);
        assertTrue(!(u.hotbar() instanceof InvTxn t) || !t.clicks().contains(InvOp.swapPlayer(20, 40)), "the shield is not put back into the off hand");
        assertEquals(Ceremony.Hold.EMPTY, CeremonyPosture.effectiveOff(Ceremony.Hold.SHIELD, Ceremony.Hold.SHIELD, v), "no second shield: the off hand stays empty");
    }

    @Test void tapIsOnePressAndLeftSwingsOnlyIntoAir() {
        Unit right = new Unit(K.withRight(Ceremony.Press.TAP)).hands(Ceremony.Hold.FOOD, Ceremony.Hold.DEFAULT);
        right.s.ceremony.mainMatch = true;
        right.tick(0);
        assertEquals(Button.CLICK, right.with(Channel.MOUSE_R).get(Channel.MOUSE_R));
        assertTrue(right.skill.everyTick());
        right.s.report.use = Snapshot.Outcome.EXECUTED;
        right.tick(1);
        assertNull(right.with(Channel.MOUSE_R), "点按 = one press: done once executed");
        right.s.report.use = Snapshot.Outcome.NONE;
        for (int t = 2; t < 30; t++) {
            right.tick(t);
            assertNull(right.with(Channel.MOUSE_R));
        }
        for (Ceremony.Press p : new Ceremony.Press[]{Ceremony.Press.TAP, Ceremony.Press.HOLD}) {
            Unit left = new Unit(K.withLeft(p));
            left.tick(0);
            Intent hit = left.with(Channel.MOUSE_L);
            assertTrue(hit.airSwing, "every posture swing is rechecked against the crosshair at input time");
            assertNotNull(left.with(Channel.LOOK), "idle without a gaze setting: aim at the sky first");
            left.tick(1);
            assertNotNull(left.with(Channel.MOUSE_L), "not executed: try again");
            left.s.report.swung = true;
            left.tick(2);
            left.s.report.swung = false;
            for (int t = 3; t < 30; t++) {
                left.tick(t);
                assertNull(left.with(Channel.MOUSE_L), p + ": the press is done; holding left only mines in vanilla and the posture never mines");
            }
        }
    }

    @Test void missingItemMeansEmptyHandAndNoPress() {
        Unit u = new Unit(K.withRight(Ceremony.Press.TAP)).hands(Ceremony.Hold.BANNER, Ceremony.Hold.DEFAULT);
        var v = u.s.ceremony;
        v.mainEmpty = false; v.emptyHotbar = 7;
        u.tick(0);
        assertEquals(new HotbarSlot(7), u.hotbar(), "no banner anywhere: empty hand = select an empty hotbar slot");
        v.mainEmpty = true;
        u.tick(1);
        assertNull(u.with(Channel.MOUSE_R), "the item is gone: the key is not pressed with something else");
    }

    @Test void explicitOffWinsKeysAndDefaultReleasesThem() {
        Ceremony off = K.withJump(Ceremony.Jump.OFF).withCrouch(Ceremony.Crouch.OFF);
        assertEquals(off, Ceremony.read(off.json()));
        assertEquals(off, K.set("jump", "off").set("crouch", "off"));
        Unit u = new Unit(off);
        var arb = new Arbiter();
        var other = new SkillRun(u.skill, null, Band.REFLEX, 0, 1, null);
        for (int t = 0; t < 3; t++) {
            u.tick(t);
            var intents = new ArrayList<>(u.out);
            intents.add(Intent.of(other).put(Channel.JUMP, true).put(Channel.SNEAK, true));
            arb.resolve(t, intents, List.of());
            assertEquals(false, arb.get(Channel.JUMP), "explicit off suppresses active jump requests");
            assertEquals(false, arb.get(Channel.SNEAK), "explicit off suppresses active sneak requests");
        }
        assertTrue(u.skill.everyTick(), "keep explicit releases current across LOD");
        u.s.ceremony.settings = K;
        u.tick(3);
        assertNull(u.with(Channel.JUMP));
        assertNull(u.with(Channel.SNEAK));
        u.s.ceremony.settings = K.withJump(Ceremony.Jump.HOLD).withCrouch(Ceremony.Crouch.HOLD);
        u.tick(4);
        assertEquals(true, u.with(Channel.JUMP).get(Channel.JUMP));
        assertEquals(true, u.with(Channel.SNEAK).get(Channel.SNEAK));
    }

    @Test void jumpAndCrouchKeys() {
        Unit jump = new Unit(K.withJump(Ceremony.Jump.HOLD));
        jump.tick(0);
        assertEquals(true, jump.with(Channel.JUMP).get(Channel.JUMP));
        assertEquals(CeremonyPosture.KEY_SUB, jump.with(Channel.JUMP).subPriority());
        assertTrue(jump.skill.everyTick(), "LOD backfill does not replay jumps");
        Unit def = new Unit(K.withCrouch(Ceremony.Crouch.HOLD));
        def.tick(0);
        assertNull(def.with(Channel.JUMP), "跳跃键默认：the navigator's own jumps (step up, gaps) are untouched");
        assertEquals(true, def.with(Channel.SNEAK).get(Channel.SNEAK));
        assertEquals(CeremonyPosture.KEY_SUB, def.with(Channel.SNEAK).subPriority());
        Unit a = new Unit(K.withCrouch(Ceremony.Crouch.TAP)), b = new Unit(K.withCrouch(Ceremony.Crouch.TAP));
        int downs = 0;
        for (int t = 0; t < 120; t++) {
            a.tick(t);
            Intent i = a.with(Channel.SNEAK);
            assertEquals(Band.BASELINE, i.band());
            boolean expected = t % 20 < 4;
            assertEquals(expected, i.get(Channel.SNEAK), "点按 = continuous tapping on the shared server beat");
            if (t >= 37) {
                b.tick(t);
                assertEquals(i.get(Channel.SNEAK), b.with(Channel.SNEAK).get(Channel.SNEAK), "late joiner on the same beat");
            }
            if (expected) downs++;
        }
        assertEquals(24, downs);
        assertEquals(6, a.skill.counts()[3]);
    }

    /** AC-STANCE3-6：水平朝向（含与首领同向）与俯仰各自独立 */
    @Test void gazeAnglesForEveryFacingAndPitch() {
        Snapshot.SelfView self = new Snapshot.SelfView();
        self.eye = new Vec3(0, 1.62, 0);
        self.yaw = 33;
        Snapshot.CeremonyView v = new Snapshot.CeremonyView();
        v.leaderHere = true;
        v.leaderEye = new Vec3(5, 1.62, 5);
        v.leaderYaw = 120;
        v.playerHere = true;
        v.playerEye = new Vec3(-5, 1.62, 0);
        Object[][] want = {{Ceremony.Facing.PLUS_X, -90.0}, {Ceremony.Facing.PLUS_Z, 0.0}, {Ceremony.Facing.MINUS_X, 90.0}, {Ceremony.Facing.MINUS_Z, 180.0},
                {Ceremony.Facing.LEADER, -45.0}, {Ceremony.Facing.AWAY, 135.0}, {Ceremony.Facing.SAME, 120.0}, {Ceremony.Facing.PLAYER, 90.0}};
        for (Object[] w : want) {
            double[] a = CeremonyPosture.sightAngles(K.withFacing((Ceremony.Facing) w[0]), self, v);
            assertEquals((double) w[1], a[0], 1e-6, w[0].toString());
            assertEquals(0, a[1], 1e-6, w[0] + " pitch");
            double[] tilted = CeremonyPosture.sightAngles(K.withFacing((Ceremony.Facing) w[0]).withPitch(-60), self, v);
            assertEquals((double) w[1], tilted[0], 1e-6, w[0] + ": the pitch never changes the facing");
            assertEquals(60, tilted[1], 1e-6, w[0] + ": 低头 60 whatever the facing");
        }
        double[] block = CeremonyPosture.sightAngles(K.withFacing(Ceremony.Facing.BLOCK).withFaceBlock(new Ceremony.Block(0, -4, 4)), self, v);
        assertEquals(Math.toDegrees(Math.atan2(-0.5, 4.5)), block[0], 1e-6, "towards the block centre (0.5, -3.5, 4.5)");
        assertTrue(block[1] > 30, "and down at it: " + block[1]);
        double[] up = CeremonyPosture.sightAngles(K.withPitch(30), self, v);
        assertEquals(33, up[0], 1e-6, "pitch only: keep the current yaw");
        assertEquals(-30, up[1], 1e-6, "positive = look up (vanilla pitch is negative up)");
        v.leaderHere = false;
        assertEquals(33, CeremonyPosture.sightAngles(K.withFacing(Ceremony.Facing.LEADER), self, v)[0], 1e-6, "no leader here: leave the yaw alone");
        assertEquals(33, CeremonyPosture.sightAngles(K.withFacing(Ceremony.Facing.SAME), self, v)[0], 1e-6, "same: no leader here, leave the yaw alone");
        Unit u = new Unit(K.withFacing(Ceremony.Facing.MINUS_X).withPitch(15));
        u.s.self.eye = new Vec3(0, 1.62, 0);
        u.s.targets.add(new Snapshot.EnemyView());
        u.tick(0);
        Intent look = u.with(Channel.LOOK);
        assertNotNull(look, "the gaze holds while fighting too (owner 11-07)");
        assertEquals(CeremonyPosture.SIGHT_SUB, look.subPriority());
        assertTrue(CeremonyPosture.SIGHT_SUB > CeremonyPosture.LOOK_SUB && CeremonyPosture.THROW_SUB > CeremonyPosture.SIGHT_SUB);
        assertInstanceOf(Aim.class, look.get(Channel.LOOK), "an aim target: the input layer's smoothing turns the head, no snap");
    }

    /** 喷隐身 / 一键预设这一单（AC-STANCE3-7）：主手拿药、低头、按一下；做完报 forcedDone；没药当场做完；新单再做；团里不扔的当场做完；习惯 up 往正上方扔 */
    @Test void splashActionThrowsOnceByRoleAndHabit() {
        Unit u = Unit.forced(Ceremony.Forced.STEALTH, 7);
        var v = u.s.ceremony;
        v.mainHotbar = 4; v.mainEmpty = false;
        u.tick(0);
        assertEquals(new HotbarSlot(4), u.hotbar(), "the splash potion is selected first");
        assertEquals(CeremonyPosture.FORCED_SUB, u.with(Channel.HOTBAR).subPriority(), "above inventory upkeep in the same band");
        v.mainMatch = true; u.s.inv.selected = 4;
        u.tick(1);
        assertNotNull(u.with(Channel.LOOK), "then look down at the feet (habit default feet)");
        assertNull(u.with(Channel.MOUSE_R), "not thrown before the pitch reaches 80");
        u.s.self.pitch = 85;
        u.tick(2);
        assertEquals(Button.CLICK, u.with(Channel.MOUSE_R).get(Channel.MOUSE_R));
        u.s.report.use = Snapshot.Outcome.EXECUTED;
        u.tick(3);
        assertTrue(u.skill.forcedDone(7), "thrown once: the order is done");
        Unit none = Unit.forced(Ceremony.Forced.SPLASH, 1);
        none.tick(0);
        assertTrue(none.skill.forcedDone(1), "no potion anywhere: skipped");
        none.s.ceremony.forcedId = 2;
        none.s.ceremony.mainHotbar = 3;
        none.tick(1);
        assertFalse(none.skill.forcedDone(2), "a new order runs again");
        Unit skip = Unit.forced(Ceremony.Forced.SPLASH, 5);
        skip.s.ceremony.forcedRole = SplashClusters.Role.SKIP;
        skip.s.ceremony.mainHotbar = 3;
        skip.tick(0);
        assertTrue(skip.skill.forcedDone(5), "a cluster member that does not throw is done at once");
        assertTrue(skip.out.isEmpty());
        Unit up = Unit.forced(Ceremony.Forced.SPLASH, 9);
        up.strs.put("splash.aim", "up");
        up.s.ceremony.mainMatch = true;
        up.s.self.eye = new Vec3(0, 1.62, 0);
        up.s.self.pitch = 0;
        up.tick(0);
        Intent look = up.with(Channel.LOOK);
        assertNotNull(look);
        assertNull(look.get(Channel.MOUSE_R), "up: not thrown before looking up");
        up.s.self.pitch = -85;
        up.tick(1);
        assertEquals(Button.CLICK, up.with(Channel.MOUSE_R).get(Channel.MOUSE_R), "habit up: thrown straight up");
        Unit feet = Unit.forced(Ceremony.Forced.SPLASH, 10);
        feet.strs.put("splash.aim", "up");
        feet.s.ceremony.forcedRole = SplashClusters.Role.FEET;
        feet.s.ceremony.mainMatch = true;
        feet.s.self.pitch = -85;
        feet.tick(0);
        assertNull(feet.with(Channel.MOUSE_R), "the cluster thrower always aims at its feet, whatever its habit");
        assertTrue(CeremonyPosture.aimUp(up.c.habit) && !CeremonyPosture.aimUp(null));
    }

    private static Unit equip(boolean armorOff, boolean handsEmpty) {
        Unit u = new Unit(K);
        u.s.ceremony.armorOff = armorOff;
        u.s.ceremony.handsEmpty(handsEmpty);
        return u;
    }

    /** 盔甲脱：先等每兵的随机时间、一件一件脱进背包；打一仗（有目标）之后还是脱着的那一格补位也不补；设回穿 = 姿态车道不再动，补位照常穿 */
    @Test void armourOffStripsWithTheRandomDelayAndStaysOffAfterAFight() {
        Unit u = equip(true, false);
        var v = u.s.ceremony;
        v.emptyPack = 20;
        v.armorWorn[0] = v.armorWorn[1] = true;
        u.tick(0);
        assertNull(u.hotbar(), "the strip waits its random start delay");
        long first = u.untilHotbar(1);
        assertTrue(first >= 4 && first <= 12, "start wait = 8 x [0.5, 1.5) without a habit: " + first);
        assertEquals(List.of(InvOp.pickup(5), InvOp.pickup(20)), ((InvTxn) u.hotbar()).clicks());
        assertEquals(CeremonyPosture.FORCED_SUB, u.with(Channel.HOTBAR).subPriority(), "the strip beats inventory upkeep");
        ((InvTxn) u.hotbar()).finish(AtomResult.DONE);
        v.armorWorn[0] = false; v.emptyPack = 21;
        long second = u.untilHotbar(first + 1);
        assertTrue(second - first >= 2 && second - first <= 7, "gap between pieces = 4 x [0.5, 1.5): " + (second - first));
        ((InvTxn) u.hotbar()).finish(AtomResult.DONE);
        v.armorWorn[1] = false;
        u.s.targets.add(new Snapshot.EnemyView());
        for (long t = second + 1; t < second + 40; t++) {
            u.tick(t);
            assertNull(u.hotbar(), "nothing left to strip, fight or not");
        }
        u.s.targets.clear();
        assertFalse(io.github.noncontextual.playerecho.brain.mech.ArmorProbe.open(true, true, false), "盔甲脱：the armour top-up never refills, also after the fight");
        assertTrue(io.github.noncontextual.playerecho.brain.mech.ArmorProbe.open(true, false, false), "穿：the top-up refills an empty slot");
        assertFalse(io.github.noncontextual.playerecho.brain.mech.ArmorProbe.open(true, false, true), "never during equipment escrow");
        v.armorOff = false;
        u.tick(second + 41);
        assertTrue(u.out.isEmpty(), "back to 穿 with hands 照常：the posture lane leaves armour to the top-up");
    }

    /**
     * 主副手空手（stance_v3 §4 + 作者 11-07「打起来也照设定」）：两只手都收（图腾也收，「不留」）；来了敌人也空着手（不拔武器）；
     * 隐身投送那一层（stealth）开打时照常拔武器、没目标了再收
     */
    @Test void emptyHandsStayEmptyWhileFightingExceptTheStealthLayer() {
        Unit u = equip(false, true);
        var v = u.s.ceremony;
        v.offEmpty = false; v.mainEmpty = false; v.emptyPack = 20; v.emptyHotbar = 6;
        assertTrue(u.s.mainHeld() && u.s.offHeld(), "空手：the offhand / totem / main-weapon invariants stand aside");
        u.tick(0);
        assertEquals(List.of(InvOp.swapPlayer(20, 40)), ((InvTxn) u.hotbar()).clicks(), "the offhand totem goes into the pack too");
        ((InvTxn) u.hotbar()).finish(AtomResult.DONE);
        v.offEmpty = true;
        u.tick(1);
        assertEquals(new HotbarSlot(6), u.hotbar(), "then the main hand empties");
        v.mainEmpty = true;
        u.tick(2);
        assertTrue(u.out.isEmpty(), "both hands empty: nothing more to do");
        u.s.targets.add(new Snapshot.EnemyView());
        v.mainEmpty = false;
        assertTrue(u.s.mainHeld(), "engaged: still 空手 (fists)");
        u.tick(3);
        assertEquals(new HotbarSlot(6), u.hotbar(), "a weapon drawn by someone else is put away again");
        Unit st = equip(false, true);
        st.s.ceremony.stealth = true;
        st.s.ceremony.mainEmpty = false; st.s.ceremony.emptyHotbar = 6;
        st.s.targets.add(new Snapshot.EnemyView());
        assertFalse(st.s.mainHeld() || st.s.offHeld(), "the stealth layer: engaged soldiers draw their weapons as before");
        for (int t = 0; t < 20; t++) {
            st.tick(t);
            assertNull(st.hotbar(), "stealth + engaged: the lane does not touch the hands");
        }
        st.s.targets.clear();
        st.tick(20);
        assertNotNull(st.hotbar(), "no target any more: stow again");
    }

    /** 穿甲那一段（装备设回穿、隐身投送的隐身结束后）：先等每兵的随机时间，一次一件，穿完报 wearDone */
    @Test void wearPathPutsArmourOnWithTheRandomDelayOnePieceAtATime() {
        Unit u = equip(false, false);
        var v = u.s.ceremony;
        v.wearArmour = true;
        v.armorFrom[0] = 12; v.armorFrom[3] = 14;
        u.tick(0);
        assertNull(u.hotbar(), "the first piece waits its random start delay");
        assertFalse(u.skill.wearDone());
        long first = u.untilHotbar(1);
        assertTrue(first >= 4 && first <= 12, "start wait = 8 x [0.5, 1.5): " + first);
        assertEquals(CeremonyPosture.FORCED_SUB, u.with(Channel.HOTBAR).subPriority(), "beats the armour top-up / inventory upkeep");
        ((InvTxn) u.hotbar()).finish(AtomResult.DONE);
        v.armorWorn[0] = true; v.armorFrom[0] = -1;
        long second = u.untilHotbar(first + 1);
        assertTrue(second - first >= 2, "one piece at a time with a gap: " + (second - first));
        ((InvTxn) u.hotbar()).finish(AtomResult.DONE);
        v.armorWorn[3] = true; v.armorFrom[3] = -1;
        u.tick(second + 1);
        u.tick(second + 2);
        assertTrue(u.skill.wearDone(), "nothing left to wear: the host hands the slots back to the top-up");
        assertFalse(io.github.noncontextual.playerecho.brain.mech.ArmorProbe.open(true, true, false), "while the wear path runs the host keeps the top-up closed (armorOff || wearing)");
    }

    /** 盔甲的随机等待：每兵习惯 × 抖动，抖动走自己的流（种子 = 习惯 ceremony.seed）；同种子同起始，不同兵不同 */
    @Test void armorStartWaitIsPerSoldierAndReproducible() {
        List<Long> starts = new ArrayList<>();
        for (int seed : new int[]{11, 11, 12, 13, 14, 15}) {
            Unit u = equip(true, false);
            u.habit("ceremony.seed", seed);
            u.habit("ceremony.armorStart", 10);
            u.s.ceremony.armorWorn[0] = true; u.s.ceremony.emptyPack = 20;
            starts.add(u.untilHotbar(0));
            assertTrue(u.skill.everyTick(), "armour work pending: the host decides every tick so the wait stays per tick");
        }
        assertEquals(starts.get(0), starts.get(1));
        assertTrue(new HashSet<>(starts).size() >= 3, "different soldiers start at different ticks: " + starts);
        for (long t : starts) assertTrue(t >= 5 && t <= 15, "10 x [0.5, 1.5): " + t);
        assertEquals(starts.get(0), CeremonyPosture.jitter(10, Rng.seeded(11 ^ CeremonyPosture.ARMOR_SALT)), "the GameTest predicts the wait with the same formula");
    }

    @Test void fullBackpackDropsWhatTheExistingJudgementCallsUselessNeverTheHand() {
        Unit u = equip(true, false);
        u.s.ceremony.armorWorn[2] = true;
        for (int i = 0; i < 36; i++) {
            u.s.inv.mainKinds[i] = "SWORD";
            u.s.inv.mainCounts[i] = 1;
        }
        u.s.inv.mainKinds[17] = "OTHER";
        u.untilHotbar(0);
        assertEquals(17, ((InvTxn) u.hotbar()).clicks().get(0).slot(), "the cheapest unneeded stack (OTHER, value 0) is thrown first");
        assertEquals(InvOp.Kind.THROW, ((InvTxn) u.hotbar()).clicks().get(0).kind());
        Unit h = equip(true, false);
        h.s.ceremony.armorWorn[2] = true;
        // SA1210 §9：其余每格都是盔甲：丢一件的边际损失不低于收进这一件，按 ItemValue 没有能丢的
        for (int i = 0; i < 36; i++) {
            h.s.inv.mainKinds[i] = "ARMOR";
            h.s.inv.mainCounts[i] = 1;
        }
        h.s.inv.mainKinds[0] = "OTHER";
        for (int t = 0; t < 30; t++) {
            h.tick(t);
            assertNull(h.hotbar(), "the only cheap stack is the selected hand: keep the armour on");
        }
        assertEquals("armorNoRoom", h.skill.blocked());
        assertFalse(h.skill.everyTick(), "blocked: no busy loop");
    }

    @Test void fullBackpackProtectsLastArrowStackWhenStrippingArmor() {
        Unit u = equip(true, false);
        u.s.ceremony.armorWorn[2] = true;
        for (int i = 0; i < 36; i++) {
            u.s.inv.mainKinds[i] = "TOTEM";
            u.s.inv.mainCounts[i] = 1;
        }
        u.s.inv.mainKinds[1] = "BOW";
        u.s.inv.mainKinds[14] = "ARROW";
        u.s.inv.mainCounts[14] = 64;
        u.s.inv.mainKinds[21] = "COBWEB";
        u.s.inv.mainCounts[21] = 16;
        u.untilHotbar(0);
        // SA1210 §9：按 ItemValue 边际损失丢，34 个图腾里的一个比 16 张蜘蛛网便宜；最后一组箭永远不丢
        Object first = u.hotbar();
        int dropped = first instanceof InvTxn t ? t.clicks().get(0).slot() : ((io.github.noncontextual.playerecho.brain.core.DropKey) first).slot();
        assertNotEquals(14, dropped, "never the last ARROW stack");
        assertNotEquals(1, dropped, "nor the only bow");

        Unit lastOnly = equip(true, false);
        lastOnly.s.ceremony.armorWorn[2] = true;
        for (int i = 0; i < 36; i++) {
            lastOnly.s.inv.mainKinds[i] = "TOTEM";
            lastOnly.s.inv.mainCounts[i] = 1;
        }
        lastOnly.s.inv.mainKinds[1] = "BOW";
        lastOnly.s.inv.mainKinds[14] = "ARROW";
        lastOnly.s.inv.mainCounts[14] = 64;
        for (int i = 0; i < 36; i++) if (i != 14 && i != 1) { lastOnly.s.inv.mainKinds[i] = "ARMOR"; lastOnly.s.inv.mainCounts[i] = 1; }
        for (int t = 0; t < 30; t++) {
            lastOnly.tick(t);
            assertNull(lastOnly.hotbar(), "everything else is armour (the next one is worth no more than the one stripped) and the arrows are the last stack: nothing goes");
        }
        assertEquals("armorNoRoom", lastOnly.skill.blocked());
    }
}
