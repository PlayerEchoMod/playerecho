package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.skill.*;
import io.github.noncontextual.playerecho.brain.core.Snapshot.BuffView.Bottle;
import io.github.noncontextual.playerecho.brain.core.Snapshot.BuffView.Dose;
import io.github.noncontextual.playerecho.brain.skill.style.SplashValue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** pvp_skills_0806 §1 BuffSplash：每瓶按属性算分、前提（只等不计失败）、效果确认与失败记忆、不浪费 */
class BuffSplashTest {
    static final BuffSplash.Params P;

    static {
        try {
            P = BuffSplash.Params.of(ContentRegistry.load(ContentRegistry.classpath()).skill("buffSplash").json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // 原版喷溅药：治疗 II，抗火 3:00，力量 II、速度 II 1:30，神龟 II 20 秒（缓慢 VI、抗性 IV），再生 II 22 秒
    static final Bottle HEALING = Bottle.of(new Dose(0, 8, 0, 0, 0, 0, false)),
            FIRE_RES = Bottle.of(new Dose(3600, 0, 0, 0, 0, 0, true)),
            STRENGTH = Bottle.of(new Dose(1800, 0, 0, 6, 0, 0, false)),
            SWIFTNESS = Bottle.of(new Dose(1800, 0, 0, 0, .4, 0, false)),
            TURTLE = Bottle.of(new Dose(400, 0, 0, 0, -.9, .8, false)),
            REGEN = Bottle.of(new Dose(440, 0, 1 / 25.0, 0, 0, 0, false));

    final Snapshot snap = new Snapshot();
    final List<Intent> out = new ArrayList<>();
    final IntentSink sink = out::add;
    final AtomFailMemory fails = new AtomFailMemory();
    boolean hands = true;
    final BuffSplash skill = new BuffSplash(() -> hands, P);
    final SkillRun run = new SkillRun(skill, null, Band.COMMAND, 0, 0, Situation.IDLE);

    BuffSplashTest() {
        snap.tick = 1000;
        snap.self.hp = 20;
        snap.self.maxHp = 20;
        snap.self.onGround = true;
        snap.self.pitch = 90;
        snap.self.pos = new Vec3(0, 64, 0);
        snap.inv.selected = 0;
        carry(HEALING, 4);
        carry(FIRE_RES, 5);
        carry(STRENGTH, 6);
        carry(SWIFTNESS, 7);
        snap.inv.bestMeleeDmg = 8;
        snap.inv.bestMeleeCd = 12.5f;
    }

    /** slot < 9 在快捷栏，否则在背包主区 */
    void carry(Bottle b, int slot) {
        (slot < 9 ? snap.inv.slots : snap.inv.packSlots).put(b.selector(), slot);
        if (!snap.buff.bottles.contains(b)) snap.buff.bottles.add(b);
    }

    /** 从快捷栏挪到背包 */
    void stow(Bottle b, int slot) {
        snap.inv.slots.remove(b.selector());
        carry(b, slot);
    }

    /** 拿剑的对手在 d 格外，朝我走 closing 格/tick */
    Snapshot.EnemyView swordsman(double d, double closing) {
        var e = EatFix.swordsman(d);
        e.estVel = new Vec3(0, 0, -closing);
        snap.targets.clear();
        snap.targets.add(e);
        return e;
    }

    void only(Bottle... all) {
        snap.inv.slots.clear();
        snap.inv.packSlots.clear();
        snap.buff.bottles.clear();
        for (int i = 0; i < all.length; i++) carry(all[i], 4 + i);
    }

    double score(Bottle b) {
        return SplashValue.score(snap, b, null, 0);
    }

    List<Intent> tick() {
        out.clear();
        skill.tick(run, new SkillContext(snap, null, null, null, null, Rng.seeded(1), 0, fails), sink);
        snap.tick++;
        return List.copyOf(out);
    }

    Bottle pick() {
        return skill.pick(ctx(), false);
    }

    static boolean throwsPotion(List<Intent> intents) {
        return intents.stream().anyMatch(i -> i.get(Channel.MOUSE_R) == Button.CLICK);
    }

    static Object hotbar(List<Intent> intents) {
        return intents.stream().map(i -> i.get(Channel.HOTBAR)).filter(v -> v != null).findFirst().orElse(null);
    }

    Snapshot.EnemyView enemy(double dist, boolean visible) {
        var e = EatFix.swordsman(dist);
        e.visible = visible;
        snap.targets.add(e);
        return e;
    }

    // ---- 神龟：缓慢 VI 走不动，有人过来才用得上抗性 ----

    @Test void turtleWaitsForSomeoneWhoIsComing() {
        only(TURTLE);
        swordsman(20, 0);
        assertNull(pick(), "站着不动的人：喝完走不过去，药效里打不起来");
        swordsman(20, .28);
        assertEquals(TURTLE, pick(), "朝我跑来：药效里会挨打");
        snap.buff.resistanceTicks = 600;
        assertNull(pick(), "身上还有抗性");
        snap.targets.clear();
        snap.buff.resistanceTicks = 0;
        snap.commandMove = true;
        assertNull(pick(), "赶路、没有对手");
    }

    // ---- 触发 ----

    @Test void strengthBeforeAFight() {
        only(STRENGTH);
        assertNull(pick(), "没有对手");
        swordsman(12, 0);
        assertEquals(STRENGTH, pick());
        snap.buff.strengthTicks = 1800;
        assertNull(pick(), "身上的够打完这一架");
    }

    /** 逃生情境先逃（P2-34）X1 第 5 步起由手门判（buff 的 when + 打断表 escape → buff），见 SkillGatesTest.escapeSituationThrowsNothing；pick 不再看情境 */
    @Test void pickLeavesTheEscapeSituationToTheGate() {
        enemy(12, true);
        assertEquals(STRENGTH, pick());
        snap.situation = io.github.noncontextual.playerecho.brain.core.Situation.ESCAPE;
        assertEquals(STRENGTH, pick(), "情境由门判，pick 只管该不该丢、有没有药");
    }

    @Test void healingPaysForMissingBloodAndForStayingAlive() {
        only(HEALING);
        snap.self.hp = 19;
        assertNull(pick(), "只缺一点血，不值一瓶");
        snap.self.hp = 6;
        double calm = score(HEALING);
        assertEquals(HEALING, pick());
        enemy(6, true);
        assertTrue(score(HEALING) > calm, "有人过来、不回血会死，更值");
        snap.self.hp = 20;
        assertNull(pick(), "满血");
    }

    @Test void fireResistancePaysForTheBurnThatIsLeft() {
        only(FIRE_RES);
        assertNull(pick(), "没着火");
        snap.buff.onFire = true;
        snap.buff.fireTicks = 20;
        assertNull(pick(), "马上就灭");
        snap.buff.fireTicks = 200;
        double bare = score(FIRE_RES);
        assertEquals(FIRE_RES, pick());
        snap.self.protEpf = 16;
        assertTrue(score(FIRE_RES) < bare, "护甲已经挡掉一些");
        snap.self.protEpf = 0;
        snap.buff.fireResTicks = 200;
        assertNull(pick(), "身上的药效够烧完");
        snap.buff.fireResTicks = 0;
        snap.buff.inLava = true;
        assertTrue(score(FIRE_RES) > bare, "在岩浆里烧得更多");
    }

    /** 对手手里拿着岩浆桶、够得着我：还没着火也值得先扔；换成水桶就不值 */
    @Test void aLavaBucketInReachIsWorthDrinkingFor() {
        only(FIRE_RES);
        var e = swordsman(3.5, 0);
        double calm = score(FIRE_RES);
        e.heldFluid = Fluid.WATER;
        assertEquals(calm, score(FIRE_RES), 1e-9);
        e.heldFluid = Fluid.LAVA;
        assertTrue(score(FIRE_RES) > calm);
    }

    // ---- 涌现：代码里没有名字、只有效果列表的药 ----

    @org.junit.jupiter.api.BeforeAll static void registries() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    static Bottle brew(net.minecraft.world.effect.MobEffectInstance... effects) {
        var stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SPLASH_POTION);
        stack.set(net.minecraft.core.component.DataComponents.POTION_CONTENTS, new net.minecraft.world.item.alchemy.PotionContents(
                java.util.Optional.empty(), java.util.Optional.empty(), List.of(effects), java.util.Optional.empty()));
        var dose = io.github.noncontextual.playerecho.brain.perception.SnapshotBuilder.dose(stack);
        return dose == null ? null : Bottle.of(dose);
    }

    static net.minecraft.world.effect.MobEffectInstance effect(net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> kind, int ticks, int amp) {
        return new net.minecraft.world.effect.MobEffectInstance(kind, ticks, amp);
    }

    /** 抗火和生命恢复装在一瓶里：着火又掉血时扔它，比只有其中一样的瓶子都值；不着火不缺血就留着 */
    @Test void anUnnamedMixtureIsThrownForEverythingItDoes() {
        var fire = effect(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 1200, 0);
        var regen = effect(net.minecraft.world.effect.MobEffects.REGENERATION, 1200, 2);
        Bottle mixed = brew(fire, regen), onlyFire = brew(fire), onlyRegen = brew(regen);
        only(mixed);
        assertNull(pick(), "没着火、没缺血");
        snap.self.hp = 9;
        snap.buff.onFire = true;
        snap.buff.fireTicks = 160;
        assertEquals(mixed, pick());
        only(onlyFire, onlyRegen, mixed);
        assertEquals(mixed, pick(), "三瓶都带着，挑两样都管的");
        assertTrue(score(mixed) > score(onlyFire) && score(mixed) > score(onlyRegen));
        snap.inv.selected = snap.inv.slotOf(mixed.selector());
        assertTrue(throwsPotion(tick()), "真的扔出去");
        snap.self.splashUses++;
        tick();
        snap.buff.fireResTicks = snap.buff.regenTicks = 1200;
        tick();
        assertEquals(1, skill.thrown(), "两样效果都到身上才算扔中");
    }

    /** 数值从效果自带的属性修正里读：换等级、混上别的效果都不用改代码；算不出代价的坏效果不碰 */
    @Test void aBottleIsReadFromItsEffectList() {
        var strong = brew(effect(net.minecraft.world.effect.MobEffects.STRENGTH, 900, 1)).dose();
        var stronger = brew(effect(net.minecraft.world.effect.MobEffects.STRENGTH, 900, 3),
                effect(net.minecraft.world.effect.MobEffects.NIGHT_VISION, 60, 0)).dose();
        assertTrue(strong.damage() > 0 && stronger.damage() > strong.damage());
        assertEquals(strong.ticks(), stronger.ticks(), "没用的效果不缩短药效");
        var turtle = brew(effect(net.minecraft.world.effect.MobEffects.SLOWNESS, 400, 5),
                effect(net.minecraft.world.effect.MobEffects.RESISTANCE, 400, 3)).dose();
        assertTrue(turtle.run() < 0 && turtle.cover() > 0);
        assertNull(brew(effect(net.minecraft.world.effect.MobEffects.STRENGTH, 900, 1),
                effect(net.minecraft.world.effect.MobEffects.POISON, 900, 1)));
        assertNull(brew(effect(net.minecraft.world.effect.MobEffects.NIGHT_VISION, 900, 0)));
    }

    /** 作者 98 次拿喷溅药 84% 在 8 格外（HUM1223）：离得远时喝不耽误打、也不挨打 */
    @Test void strengthIsWorthMoreBeforeContactThanFaceToFace() {
        swordsman(12, 0);
        double far = score(STRENGTH);
        swordsman(2, 0);
        assertTrue(far > score(STRENGTH), far + " against " + score(STRENGTH));
        snap.foeEhp = 2;
        assertFalse(score(STRENGTH) > 0, "再一两下他就倒了");
    }

    /** 刀刀都在冷却好那一刻打中的人不用追，速度没用；追人花掉一半时间的人有用 */
    @Test void swiftnessPaysForTheTimeSpentChasing() {
        only(SWIFTNESS);
        swordsman(10, 0);
        snap.foeEhp = 40;
        assertNull(pick());
        snap.meleePace = 1 / 30f;
        assertEquals(SWIFTNESS, pick());
        snap.buff.speedTicks = 1800;
        assertNull(pick());
    }

    @Test void noStrengthWhileLeavingOrAboutToBeSmashed() {
        only(STRENGTH);
        snap.self.hp = 6;
        swordsman(3, 0);
        snap.need = Need.AVOID;
        assertNull(pick());
        snap.need = Need.FIGHT;
        swordsman(12, 0);
        assertEquals(STRENGTH, pick());
        snap.smashDue = snap.tick + 3;
        snap.smashDamage = 20;
        assertNull(pick());
    }

    /** 赶路时速度药值早到的那些 tick：越远省得越多，几步路不值一瓶 */
    @Test void swiftnessForChaseOrFarLeader() {
        only(SWIFTNESS);
        snap.commandMove = true;
        snap.buff.leaderDist = 30;
        double near = score(SWIFTNESS);
        assertNull(pick(), "几步就到");
        snap.buff.leaderDist = 400;
        assertTrue(score(SWIFTNESS) > near);
        assertEquals(SWIFTNESS, pick());
        snap.commandMove = false;
        assertNull(pick(), "不在走（驻扎）不丢");
        swordsman(20, -.2).facingDot = -1;
        assertEquals(SWIFTNESS, pick(), "他在跑，追得上");
        snap.buff.speedTicks = 1800;
        assertNull(pick());
    }

    @Test void aBottleInTheBackpackCountsAsCarried() {
        snap.self.hp = 6;
        enemy(5, true);
        only();
        assertNull(pick());
        carry(HEALING, 20);
        assertEquals(HEALING, pick(), "主背包里有也算有");
    }

    // ---- 不浪费 ----

    @Test void calmFullHealthNearLeaderNeverThrows() {
        snap.commandMove = true;
        snap.buff.leaderDist = 3;
        for (int i = 0; i < 400; i++) {
            List<Intent> it = tick();
            assertFalse(throwsPotion(it), "t=" + i);
            assertNull(hotbar(it), "也不切格、不开背包 t=" + i);
        }
    }

    // ---- 前提 ----

    @Test void premisesWaitWithoutCountingFailure() {
        enemy(6, true);
        snap.self.onGround = false;
        snap.self.fallDistance = 2;
        snap.self.eye = snap.self.pos.add(new Vec3(0, Ballistics.EYE, 0));
        assertTrue(tick().isEmpty(), "unknown floor and no predicted contact");
        assertEquals("noSplashImpact", skill.blockedBy());
        snap.self.fallDistance = 0;
        snap.self.gliding = true;
        assertTrue(tick().isEmpty());
        snap.self.gliding = false;
        snap.self.usingItem = true;
        assertTrue(tick().isEmpty(), "在吃东西");
        snap.self.usingItem = false;
        snap.descend.screenOpen = true;
        assertTrue(tick().isEmpty(), "开着别的界面");
        snap.descend.screenOpen = false;
        hands = false;
        assertTrue(tick().isEmpty(), "手被别的技能占着");
        hands = true;
        assertEquals(0, skill.failures());
        assertEquals(0, fails.size(AtomFailMemory.Kind.USE, (int) snap.tick));
        snap.self.vel = new Vec3(0, -0.1, 0);
        snap.inv.selected = 6;
        snap.self.gliding = true;
        snap.self.fallDistance = 4;
        snap.self.eye = snap.self.pos.add(new Vec3(0, 0.4, 0));
        snap.self.projectileMotion = snap.self.vel;
        snap.descend.probed = true;
        snap.descend.groundY = snap.self.pos.y() - 1;
        var airborne = tick();
        assertTrue(throwsPotion(airborne));
        var arbiter = new Arbiter();
        var pilot = new SkillRun(skill, null, Band.ESCAPE, 1, 0, Situation.IDLE);
        var compatible = Intent.of(pilot).put(Channel.LOOK, SplashPath.offer(snap).look(snap));
        var click = airborne.stream().filter(i -> i.get(Channel.MOUSE_R) == Button.CLICK).findFirst().orElseThrow();
        arbiter.resolve(snap.tick, List.of(compatible, click), List.of(), false);
        assertTrue(arbiter.granted().contains(click));
        assertFalse(click.has(Channel.LOOK));
        var away = Intent.of(pilot).put(Channel.LOOK, Aim.steady(snap.self.eye.add(new Vec3(0, 1, 0))));
        var other = SplashAim.aim(UseAtom.click(run), snap);
        arbiter.resolve(snap.tick + 1, List.of(away, other), List.of(), false);
        assertFalse(arbiter.granted().contains(other));
        assertEquals("busy", other.denyReason);
        assertTrue(airborne.stream().noneMatch(i -> i.has(Channel.MOVE_PLANAR) || i.has(Channel.JUMP) || i.has(Channel.SNEAK)));
    }

    // ---- 执行 ----

    @Test void hotbarPotionSelectedAimedDownThenThrown() {
        enemy(6, true);
        snap.self.pitch = 30;
        List<Intent> first = tick();
        assertFalse(throwsPotion(first), "没低头不扔");
        assertEquals(HotbarSlot.locked(6), hotbar(first));
        assertTrue(first.stream().anyMatch(i -> i.get(Channel.LOOK) != null), "经 LOOK 低头（AimModel）");
        assertTrue(skill.active(snap.tick));
        snap.self.pitch = 85;
        assertFalse(throwsPotion(tick()), "还没选中药格");
        snap.inv.selected = 6;
        assertTrue(throwsPotion(tick()));
    }

    @Test void inventoryFetchIsOneTransaction() {
        enemy(6, true);
        stow(STRENGTH, 22);
        InvTxn t = (InvTxn) hotbar(tick());
        assertNotNull(t);
        // hotbar_v2 §2 取物原子：一笔 SWAP 换到 LoadoutPlan.target（快照没填种类 = 快捷栏满，最右一格 8，选中格 0 不动）；原来是 拿起 → 点 44 → 点回
        assertEquals(List.of(InvOp.swapPlayer(22, 8)), t.clicks());
        assertFalse(throwsPotion(tick()));
        t.finish(AtomResult.DONE);
        snap.inv.packSlots.clear();
        carry(STRENGTH, 8);
        assertFalse(throwsPotion(tick()));
        snap.inv.selected = 8;
        assertTrue(throwsPotion(tick()));
    }

    // ---- 效果 ----

    @Test void effectSeenIsDoneAndNotThrownAgain() {
        enemy(6, true);
        snap.inv.selected = 6;
        assertTrue(throwsPotion(tick()));
        snap.self.splashUses++;
        tick();
        snap.buff.strengthTicks = 1800;
        for (int i = 0; i < 100; i++) assertFalse(throwsPotion(tick()));
        assertEquals(1, skill.thrown());
        assertEquals(0, skill.failures());
    }

    @Test void healConfirmedByHealthRise() {
        only(HEALING);
        snap.self.hp = 6;
        enemy(8, true);
        snap.inv.selected = 4;
        assertTrue(throwsPotion(tick()));
        snap.self.splashUses++;
        snap.self.hp = 14;
        tick();
        assertEquals(1, skill.thrown());
    }

    @Test void noEffectWritesFailMemoryAndDoesNotRepeatSamePotion() {
        swordsman(15, -.2).facingDot = -1;
        snap.buff.strengthTicks = 1800;
        snap.buff.speedTicks = 0;
        snap.inv.selected = 7;
        assertTrue(throwsPotion(tick()));
        snap.self.splashUses++;
        for (int i = 0; i < 10; i++) assertFalse(throwsPotion(tick()));
        assertEquals(1, skill.failures());
        assertEquals(0, skill.thrown());
        long until = snap.tick + 60;
        int thrown = 0;
        while (snap.tick < until - 12) if (throwsPotion(tick())) thrown++;
        assertEquals(0, thrown, "同一种药 60 tick 内不原样再扔");
        swordsman(6, 0);
        snap.buff.strengthTicks = 0;
        snap.buff.speedTicks = 1800;
        snap.inv.selected = 6;
        assertTrue(throwsPotion(tick()), "别的种类照常");
    }

    @Test void failMemoryExpiresAfterSixtyTicks() {
        fails.record(AtomFailMemory.Kind.USE, STRENGTH.selector().hashCode(), BuffSplash.land(snap), (int) snap.tick, 60);
        enemy(6, true);
        assertNull(pick());
        snap.tick += 60;
        assertEquals(STRENGTH, pick());
    }

    @Test void healPendingOnlyWhileHealIsUnderWay() {
        only(HEALING);
        snap.self.hp = 6;
        enemy(8, true);
        tick();
        assertTrue(skill.healPending(snap.tick - 1), "要丢治疗：Sustain 让开");
        snap.self.onGround = false;
        snap.self.fallDistance = 2;
        tick();
        assertFalse(skill.healPending(snap.tick - 1), "前提不成立在等：不挡 Eat");
    }

    // ---- 回血做法那一份（R2-5，11-05 夜） ----

    final BuffSplash heal = new BuffSplash(() -> hands, P).healOnly();
    final SkillRun healRun = new SkillRun(heal, null, Band.COMMAND, 0, 0, Situation.IDLE);

    SkillContext ctx() {
        return new SkillContext(snap, null, null, null, null, Rng.seeded(1), 0, fails);
    }

    List<Intent> tickHeal() {
        out.clear();
        heal.tick(healRun, ctx(), sink);
        snap.tick++;
        return List.copyOf(out);
    }

    /** 残血、敌人贴身、喷治疗被选中 */
    void healChosen() {
        snap.self.hp = 6;
        enemy(3, true).mainHandClass = null;
        snap.primary = heal.id();
    }

    /** (1) 取药 / 瞄准时报终锁（同吃到打断线以内），扔出后、没被选中时为 0 */
    @Test void healSplashInHandHoldsTheFinishLockUntilThrown() {
        healChosen();
        assertEquals(0, heal.commitment(ctx()), "还没开始");
        assertFalse(throwsPotion(tickHeal()), "药格没选中：先切格");
        assertEquals(Sustain.FINISH_LOCK, heal.commitment(ctx()), "瞄准中");
        assertEquals(Continuation.COMMITMENT, heal.continues(ctx()));
        snap.primary = null;
        assertEquals(0, heal.commitment(ctx()), "不是主技能不锁");
        snap.primary = heal.id();
        snap.inv.selected = 4;
        assertTrue(throwsPotion(tickHeal()));
        assertEquals(0, heal.commitment(ctx()), "扔出去了");
    }

    @Test void healSplashFetchingFromTheBackpackHoldsTheLockToo() {
        healChosen();
        stow(HEALING, 20);
        assertInstanceOf(InvTxn.class, hotbar(tickHeal()));
        assertEquals(Sustain.FINISH_LOCK, heal.commitment(ctx()), "取药中");
    }

    @Test void posturePotionsNeverLock() {
        enemy(6, true);
        tick();
        assertTrue(skill.active(snap.tick - 1), "姿态那一份在瞄准力量药");
        assertEquals(0, skill.commitment(ctx()));
    }

    /** (2) 单击被仲裁拒：药没离手，算放下——不写失败记忆，仍被选中下一 tick 重扔 */
    @Test void aDeniedClickIsPutDownWithoutFailMemory() {
        healChosen();
        snap.inv.selected = 4;
        List<Intent> first = tickHeal();
        Intent click = first.stream().filter(i -> i.get(Channel.MOUSE_R) == Button.CLICK).findFirst().orElseThrow();
        heal.denied(healRun, click);
        assertEquals(0, heal.commitment(ctx()), "放下了：这一 tick 放开承诺锁");
        assertEquals(0, heal.failures());
        assertEquals(0, fails.size(AtomFailMemory.Kind.USE, (int) snap.tick));
        assertTrue(throwsPotion(tickHeal()), "仍被选中：重扔");
        snap.self.splashUses++;
        snap.self.hp = 14;
        tickHeal();
        assertEquals(1, heal.thrown());
    }

    /** (2) 不再被选中、还在瞄准：回 IDLE 不占手，不写失败记忆 */
    @Test void noLongerChosenWhileAimingPutsThePotionDown() {
        healChosen();
        assertFalse(throwsPotion(tickHeal()));
        assertTrue(heal.active(snap.tick - 1), "瞄准中占手");
        snap.primary = "gap:sprintKnockback";
        assertTrue(tickHeal().isEmpty(), "放下：不切格、不低头、不停腿");
        assertFalse(heal.active(snap.tick - 1));
        assertFalse(heal.maintains(ctx()));
        assertEquals(0, heal.failures());
        assertEquals(0, fails.size(AtomFailMemory.Kind.USE, (int) snap.tick));
        snap.primary = heal.id();
        snap.inv.selected = 4;
        assertTrue(throwsPotion(tickHeal()), "回到回血、又被选中：照扔，没有失败记忆挡着");
    }

    @Test void suspendedWhileAimingPutsThePotionDown() {
        healChosen();
        tickHeal();
        heal.suspend(healRun, ctx());
        assertFalse(heal.maintains(ctx()));
        assertEquals(0, heal.commitment(ctx()));
        assertEquals(0, fails.size(AtomFailMemory.Kind.USE, (int) snap.tick));
    }

    /** (2) 单击后没扔出去（noThrow）时已不是主技能：算放下；仍是主技能照旧写失败记忆 */
    @Test void noThrowWhileNotChosenIsNotAFailure() {
        healChosen();
        snap.inv.selected = 4;
        assertTrue(throwsPotion(tickHeal()));
        snap.primary = null;
        for (int i = 0; i < 12; i++) tickHeal();
        assertEquals(0, heal.failures());
        assertEquals(0, fails.size(AtomFailMemory.Kind.USE, (int) snap.tick));

        snap.primary = heal.id();
        assertTrue(throwsPotion(tickHeal()));
        for (int i = 0; i < 12; i++) tickHeal();
        assertEquals(1, heal.failures(), "被选中时扔不出去照旧算失败");
    }

    @Test void healFailuresAndPutDownsLeaveADebugLine() {
        List<String> lines = new ArrayList<>();
        BuffSplash.debug = lines::add;
        try {
            healChosen();
            tickHeal();
            snap.primary = null;
            tickHeal();
            assertEquals(1, lines.size(), lines.toString());
            assertTrue(lines.get(0).startsWith("heal putDown phase=AIM reason=notChosen t"), lines.get(0));
        } finally {
            BuffSplash.debug = null;
        }
    }

    // ---- 喷不喝（作者 11-08「kit 药水都换成喷的，不要喝的」）与仪态锁死手上（作者 11-08） ----

    /** 残血、手边一瓶喷溅治疗：回血做法可行、被选中就低头对着自己脚下单击扔出（不是右键按住喝），血量上升算一次 */
    @Test void lowHpWithASplashHealThrowsItAtTheFeetInsteadOfDrinking() {
        healChosen();
        assertTrue(heal.feasible(ctx()), "喷治疗是回血的手段");
        snap.inv.selected = 4;
        List<Intent> first = tickHeal();
        Intent click = first.stream().filter(i -> i.get(Channel.MOUSE_R) == Button.CLICK).findFirst().orElseThrow(() -> new AssertionError("扔出：" + first));
        assertTrue(first.stream().noneMatch(i -> i.get(Channel.MOUSE_R) == Button.HOLD), "单击扔，不按住（按住 = 喝 / 吃）");
        Aim look = (Aim) click.get(Channel.LOOK);
        assertEquals(snap.self.pos.x(), look.at().x(), 1e-9);
        assertEquals(snap.self.pos.z(), look.at().z(), 1e-9);
        assertTrue(look.at().y() - snap.self.pos.y() < 0.1, "瞄自己脚下：" + look.at());
        snap.self.splashUses++;
        snap.self.hp = 14;
        tickHeal();
        assertEquals(1, heal.thrown());
    }

    /** 仪态把主手锁在剑（快捷栏 0）上：治疗药在快捷栏 4 = 不切格、不低头、不扔，回血做法不可行，诊断 postureHand */
    @Test void aLockedMainHandNeverSwitchesToThrow() {
        healChosen();
        snap.ceremony.main = Ceremony.Hold.SWORD;
        snap.ceremony.pinMask = 1;
        assertFalse(heal.feasible(ctx()), "锁住的手换不到药格：喷治疗不可行");
        for (int i = 0; i < 40; i++) {
            List<Intent> t = tickHeal();
            assertFalse(throwsPotion(t), "tick " + i);
            assertNull(hotbar(t), "不切格、不取药 tick " + i);
            assertTrue(t.stream().noneMatch(x -> x.get(Channel.LOOK) != null), "不低头 tick " + i);
        }
        assertEquals("postureHand", heal.blockedBy());
        assertEquals(0, heal.failures());
        // 姿态那一份同样：迅捷药只在背包
        stow(SWIFTNESS, 22);
        enemy(15, true);
        for (int i = 0; i < 20; i++) {
            List<Intent> t = tick();
            assertFalse(throwsPotion(t));
            assertNull(hotbar(t), "锁住时不开背包取药");
        }
    }

    /** 已经在瞄准时仪态锁上：放弃（不扔），手上能用的格（仪态主手 = 药水、药在 pinMask 里）照扔 */
    @Test void aLockArrivingWhileAimingAbortsAndAnAllowedSlotStillThrows() {
        healChosen();
        assertFalse(throwsPotion(tickHeal()));
        assertTrue(heal.active(snap.tick - 1), "瞄准中");
        snap.ceremony.main = Ceremony.Hold.SWORD;
        snap.ceremony.pinMask = 1;
        snap.inv.selected = 0;
        assertFalse(throwsPotion(tickHeal()));
        assertFalse(heal.active(snap.tick - 1), "锁上了：放下");
        assertEquals("postureHand", heal.blockedBy());
        snap.ceremony.main = Ceremony.Hold.POTION;
        snap.ceremony.pinMask = 1 << 4;
        snap.tick += P.retryTicks();
        assertTrue(heal.feasible(ctx()), "仪态主手就是药水：药格在手上能用的格里");
        assertFalse(throwsPotion(tickHeal()));
        snap.inv.selected = 4;
        assertTrue(throwsPotion(tickHeal()));
    }

    @Test void jsonParamsMatchSpec() {
        assertEquals(80, P.minPitch());
        assertEquals(10, P.effectWindow());
        assertEquals(60, P.failTicks());
        assertEquals(0, P.settle(), "档 3 不额外等待");
    }

    @Test void rejectedCloseExpiresAndReleasesHands() {
        enemy(6, true);
        stow(STRENGTH, 22);
        assertInstanceOf(InvTxn.class, hotbar(tick()));
        hands = false;
        snap.descend.screenOpen = true;
        for (int i = 0; i < 3; i++) assertEquals(InvOp.CLOSE, hotbar(tick()));
        var c = new SkillContext(snap, null, null, null, null, Rng.seeded(1), 0, fails);
        assertEquals(Status.FAILURE, skill.tick(run, c, i -> fail("claimed after timeout")));
        assertNull(hotbar(tick()));
    }
}
