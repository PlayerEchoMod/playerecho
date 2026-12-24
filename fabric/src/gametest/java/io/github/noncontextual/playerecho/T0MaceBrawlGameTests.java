package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** 八套带重锤的 kit，完全体，互为敌人，打到剩一个或到时限；只观察，逐人记账（docs/design/tier0_reach_1218.md） */
public class T0MaceBrawlGameTests {
    private static final int SIZE = 120, RING = 24, CAP = 6000;
    private static final String[][] WHO = {
            {"T0Spoke", "troop:null_commander.spoke"}, {"T0Slicee", "person:slicee.null"}, {"T0Jamato", "troop:null_commander.jamato"},
            {"T0Under", "person:underscore.null"}, {"T0Tiers", "mctiers:mace.standard"}, {"T0Minute", "person:MinuteTech.end_guardian"},
            {"T0Law", "troop:law_elytramacer.lettuce"}, {"T0Wemmbu", "person:Wemmbu.kingdoms"}};

    private static final class Row {
        final String name, kit;
        ServerPlayer p;
        MacePack host;
        int smash, blockedSmash, melee, blockedMelee, kills, pops, air, still, stillMax, stares, lifts, strikes;
        double smashDamage, meleeDamage, best, peak;
        long died = -1, actedAt;
        String killer = "-", lastLift = "-";
        Vec3 anchor;
        long landedAt = -1, smashedAt = -1;
        boolean old, wasUp, blocking, eating, charging, gliding, grounded = true;
        int pearls, winds, rockets, totems, swing;
        String macro = "", held = "air", knob = "";
        long heldAt;
        boolean shieldCd;
        Vec3 was = Vec3.ZERO;
        final List<Long> regap = new ArrayList<>(), chain = new ArrayList<>();
        final Map<String, Integer> lift = new TreeMap<>(), smashBy = new TreeMap<>(), idle = new TreeMap<>(), events = new TreeMap<>();

        Row(String name, String kit) {this.name = name;this.kit = kit;}
    }

    /** 一次从头顶砸下来：谁砸谁、对方在这期间做了什么、结果 */
    private static final class Dive {
        final Row by, on;
        final long at = now;
        final Vec3 from;
        final int pops;
        boolean shield, axe, air, pearl, wind, eat, sawIt;
        /** 落下来的人挑中砸的是不是他（从旁边掉过去的不算砸空） */
        boolean meant;
        double moved, height;
        String out, mind = "", think = "";

        Dive(Row by, Row on) {this.by = by;this.on = on;from = on.p.position();pops = on.pops;height = by.p.getY() - on.p.getY();}
    }

    /** 逐招流水：谁、什么事、当时的身体（地面 / 空中、水平速度、竖直速度、离地高度、血量、与目标距离） */
    private static void ev(Row r, String what) {
        ServerPlayer p = r.p;
        var t = r.host == null || r.host.snap == null ? null : r.host.snap.target();
        SoldierGameTests.log("T0BRAWL seq t=%d %s %s | g=%b glide=%b vh=%.2f vy=%.2f h=%.1f hp=%.0f dist=%.1f", now, r.name, what, r.grounded, p.isFallFlying(), r.was.horizontalDistance(), r.was.y,
                p.getY() - floor, p.getHealth() + p.getAbsorptionAmount(), t == null ? -1 : t.dist);
    }

    private static int used(ServerPlayer p, net.minecraft.world.item.Item item) {
        return p.getStats().getValue(Stats.ITEM_USED.get(item));
    }

    private static String item(net.minecraft.world.item.ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
    }

    /** 每次左键打人，伤害结算前：手上这件、上一 tick 那件（同 tick 切的就是来源）、蓄力、暴击条件、对方的盾 */
    private static void attack(ServerPlayer p, net.minecraft.world.entity.Entity target) {
        Row a = active == null ? null : active.get(p.getUUID()), v = active == null ? null : active.get(target.getUUID());
        if (a == null || v == null || v.died >= 0) return;
        String with = item(p.getMainHandItem());
        float charge = p.getAttackStrengthScale(0.5f);
        boolean crit = charge > 0.9f && p.fallDistance > 0 && !p.onGround() && !p.onClimbable() && !p.isInWater() && !p.isPassenger() && !p.isSprinting();
        SoldierGameTests.log("T0STAT atk t=%d %s>%s with=%s src=%s held=%d charge=%.2f crit=%b fall=%.1f ground=%b glide=%b vblock=%b vcd=%b invul=%d", now, a.name, v.name, with, a.held,
                with.equals(a.held) ? now - a.heldAt : 0, charge, crit, p.fallDistance, p.onGround(), p.isFallFlying(), v.p.isBlocking(),
                v.p.getCooldowns().isOnCooldown(new net.minecraft.world.item.ItemStack(Items.SHIELD)), v.p.invulnerableTime);
    }

    /** 与上一 tick 比：扔了什么、戳了没有、举盾 / 进食 / 长按矛 / 滑翔的开始与结束、换了哪招 */
    private static void sequence(Row r) {
        ServerPlayer p = r.p;
        int pearls = used(p, Items.ENDER_PEARL), winds = used(p, Items.WIND_CHARGE), rockets = used(p, Items.FIREWORK_ROCKET), totems = used(p, Items.TOTEM_OF_UNDYING);
        if (pearls > r.pearls) ev(r, "pearl");
        if (winds > r.winds) ev(r, "wind");
        if (rockets > r.rockets) ev(r, "rocket");
        if (totems > r.totems) ev(r, "pop");
        r.pearls = pearls;r.winds = winds;r.rockets = rockets;r.totems = totems;
        boolean spear = p.getMainHandItem().is(net.minecraft.tags.ItemTags.SPEARS);
        if (p.swinging && p.swingTime <= 1 && r.swing != p.swingTime && spear && r.swing <= 0)
        {
            ev(r, String.format(Locale.ROOT, "stab gain=%.2f", p.getDeltaMovement().horizontalDistance() - r.was.horizontalDistance()));
            SoldierGameTests.log("T0STAT stab t=%d %s src=%s held=%d gain=%.2f ground=%b", now, r.name, r.held, item(p.getMainHandItem()).equals(r.held) ? now - r.heldAt : 0,
                    p.getDeltaMovement().horizontalDistance() - r.was.horizontalDistance(), r.grounded);
        }
        boolean cd = p.getCooldowns().isOnCooldown(new net.minecraft.world.item.ItemStack(Items.SHIELD));
        if (cd && !r.shieldCd) SoldierGameTests.log("T0STAT broken t=%d %s", now, r.name);
        r.shieldCd = cd;
        String hand = item(p.getMainHandItem());
        if (!hand.equals(r.held)) {r.held = hand;r.heldAt = now;}
        r.swing = p.swinging ? p.swingTime : -1;
        boolean using = p.isUsingItem(), charge = using && p.getUseItem().is(net.minecraft.tags.ItemTags.SPEARS), eat = using && p.getUseItem().has(net.minecraft.core.component.DataComponents.FOOD);
        if (p.isBlocking() != r.blocking) ev(r, p.isBlocking() ? "shield on" : "shield off");
        if (charge != r.charging) ev(r, charge ? "charge on" : "charge off");
        if (eat && !r.eating) ev(r, "eat");
        if (p.isFallFlying() != r.gliding) ev(r, p.isFallFlying() ? "glide on" : "glide off");
        r.blocking = p.isBlocking();r.charging = charge;r.eating = eat;r.gliding = p.isFallFlying();
        var probe = BrainProbe.of(p);
        String macro = r.host == null ? "" : UnitFixtures.state(r.host) + " " + (probe == null ? "" : probe.need() + "/" + probe.primarySkill());
        if (!macro.equals(r.macro)) ev(r, "macro " + macro);
        r.macro = macro;
        if (p.onGround() && !r.grounded) ev(r, "land");
        r.grounded = p.onGround();
        r.was = p.getDeltaMovement();
    }

    private static double floor;
    private static final List<Dive> dives = new ArrayList<>(), past = new ArrayList<>();
    private static Map<UUID, Row> active;
    private static boolean registered;
    private static long now;

    private static void register() {
        if (registered) return;
        registered = true;
        net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.register((player, world, hand, target, hit) -> {
            if (player instanceof ServerPlayer p) attack(p, target);
            return net.minecraft.world.InteractionResult.PASS;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((victim, source, base, taken, blocked) -> hurt(victim, source, taken, blocked));
        ServerLivingEntityEvents.AFTER_DEATH.register((victim, source) -> {
            Row v = active == null ? null : active.get(victim.getUUID());
            if (v == null || v.died >= 0) return;
            v.died = now;
            Row a = source.getEntity() == null ? null : active.get(source.getEntity().getUUID());
            v.killer = (a == null ? "-" : a.name) + ":" + source.getMsgId();
            hurt(victim, source, 0, false);
            if (a != null && a != v) a.kills++;
            SoldierGameTests.log("T0BRAWL death t=%d %s by %s", now, v.name, v.killer);
        });
    }

    private static void hurt(LivingEntity victim, net.minecraft.world.damagesource.DamageSource source, float taken, boolean blocked) {
        if (active == null || source.getEntity() == null || source.getEntity() == victim) return;
        Row a = active.get(source.getEntity().getUUID()), v = active.get(victim.getUUID());
        if (a == null || v == null) return;
        // 死亡事件只用来结算，不是又一下
        if (v.died < 0) ev(a, (source.typeHolder().getRegisteredName().equals("minecraft:mace_smash") ? "SMASH " : "hit ") + v.name + (blocked ? " blocked" : String.format(Locale.ROOT, " %.0f", taken)));
        if (v.died < 0 && v.p != null && source.getEntity() instanceof ServerPlayer by)
            SoldierGameTests.log("T0BRAWL blow t=%d %s>%s %s with=%s selected=%s taken=%.1f blocked=%b victim{use=%s ticks=%d blocking=%b shieldCd=%b off=%s abs=%.0f invul=%d}", now, a.name, v.name,
                    source.getMsgId(), source.getWeaponItem() == null ? "-" : source.getWeaponItem().getItem(), by.getMainHandItem().getItem(), taken, blocked,
                    v.p.isUsingItem() ? v.p.getUseItem().getItem() : "-", v.p.getTicksUsingItem(), v.p.isBlocking(),
                    v.p.getCooldowns().isOnCooldown(new net.minecraft.world.item.ItemStack(Items.SHIELD)), v.p.getOffhandItem().getItem(), v.p.getAbsorptionAmount(), v.p.invulnerableTime);
        a.actedAt = now;
        for (Dive d : past) if (d.on == a && d.by == v && now - d.at < 80 && !d.out.contains("+back")) d.out += "+back";
        if (source.typeHolder().getRegisteredName().equals("minecraft:mace_smash")) {
            for (Dive d : dives) if (d.by == a && d.on == v) d.out = blocked ? "blocked" : "hit";
            if (blocked) {a.blockedSmash++;return;}
            if (a.smashedAt >= 0) a.chain.add(now - a.smashedAt);
            a.smashedAt = now;
            a.smash++;a.smashDamage += taken;a.best = Math.max(a.best, taken);a.smashBy.merge(a.lastLift, 1, Integer::sum);
        } else if (blocked) a.blockedMelee++;
        else {a.melee++;a.meleeDamage += taken;}
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_t0mace_brawl", structure = "fakesoldiers-gametest:arena_open", maxTicks = CAP + 600)
    public void t0_mace_brawl(GameTestHelper ctx) {
        brawl(ctx, -1);
    }

    /** 同一局里一半人用旧的防锤选法：分组看被砸中的比例 */
    @GameTest(environment = "fakesoldiers-gametest:ac_t0mace_split", structure = "fakesoldiers-gametest:arena_open", maxTicks = CAP + 600)
    public void t0_mace_split(GameTestHelper ctx) {
        brawl(ctx, 0);
    }

    /** 另一半 */
    @GameTest(environment = "fakesoldiers-gametest:ac_t0mace_split2", structure = "fakesoldiers-gametest:arena_open", maxTicks = CAP + 600)
    public void t0_mace_split2(GameTestHelper ctx) {
        brawl(ctx, 1);
    }

    /** 一对一，没有第三个人分心：四对各打一场 */
    @GameTest(environment = "fakesoldiers-gametest:ac_t0mace_duel1", structure = "fakesoldiers-gametest:arena_open", maxTicks = CAP + 600)
    public void t0_mace_duel1(GameTestHelper ctx) {
        brawl(ctx, -1, 0, 1);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_t0mace_duel2", structure = "fakesoldiers-gametest:arena_open", maxTicks = CAP + 600)
    public void t0_mace_duel2(GameTestHelper ctx) {
        brawl(ctx, -1, 2, 3);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_t0mace_duel3", structure = "fakesoldiers-gametest:arena_open", maxTicks = CAP + 600)
    public void t0_mace_duel3(GameTestHelper ctx) {
        brawl(ctx, -1, 4, 5);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_t0mace_duel4", structure = "fakesoldiers-gametest:arena_open", maxTicks = CAP + 600)
    public void t0_mace_duel4(GameTestHelper ctx) {
        brawl(ctx, -1, 6, 7);
    }

    /** -PgtLevel：参战的 Bot 是几级；0 = 黑客 */
    private static final int LEVEL = Integer.getInteger("fakesoldiers.duelLevel", 0);

    private static void brawl(GameTestHelper ctx, int old, int... who) {
        brawl(ctx, "maceDef.weighOff", old, who);
    }

    private static void brawl(GameTestHelper ctx, String knob, int old, int... who) {
        SoldierGameTests.reset(ctx, 12190);
        SoldierGameTests.arena(ctx, 20);
        register();
        var server = ctx.getLevel().getServer();
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < WHO.length; i++) {
            int at = i;
            if (who.length > 0 && java.util.Arrays.stream(who).noneMatch(x -> x == at)) continue;
            String[] w = WHO[i];
            Row r = new Row(w[0], w[1]);
            r.old = old >= 0 && rows.size() % 2 == old;
            r.knob = knob;
            rows.add(r);
        }
        // 换位置：每个种子整圈错开
        Collections.rotate(rows, (int) Math.floorMod(SoldierGameTests.SEED_SALT * 3, rows.size()));
        boolean[] asked = new boolean[rows.size()], done = {false};
        long[] begin = {-1};
        Runnable cleanup = () -> {
                active = null;
            Dismissal.dismissWhere(server, q -> rows.stream().anyMatch(r -> r.p == q));
        };
        ctx.failIfEver(() -> {
            if (done[0]) return;
            try {
                if (begin[0] < 0) {
                    for (int i = 0; i < rows.size(); i++) {
                        Row r = rows.get(i);
                        double a = i * Math.PI * 2 / rows.size();
                        Vec3 at = ctx.absoluteVec(new Vec3(40.5 + Math.cos(a) * RING, 1, 40.5 + Math.sin(a) * RING));
                        if (!asked[i]) {
                            float yaw = (float) Math.toDegrees(Math.atan2(Math.cos(a), -Math.sin(a)));
                            var src = server.createCommandSourceStack().withLevel(ctx.getLevel()).withPosition(at).withRotation(new Vec2(0, yaw));
                            var out = CommandGameTests.run(src, String.format(Locale.ROOT, "pecho bot %s spawn kit %s tier %d ffa at %.1f %.1f %.1f", r.name, r.kit, Math.max(1, LEVEL), at.x, at.y, at.z));
                            asked[i] = true;
                            SoldierGameTests.log("T0BRAWL summon %s %s: %d %s", r.name, r.kit, out.result(), out.out().strings());
                        }
                        ServerPlayer p = server.getPlayerList().getPlayerByName(r.name);
                        if (p != null && MacePack.LIVE.get(p.getUUID()) != null) r.p = p;
                    }
                    ctx.assertTrue(ctx.getTick() < 500, "not ready: " + rows.stream().filter(r -> r.p == null).map(r -> r.name).toList());
                    if (rows.stream().anyMatch(r -> r.p == null)) return;
                    begin[0] = ctx.getTick();
                    floor = ctx.absoluteVec(Vec3.ZERO).y + 1;
                    active = new HashMap<>();dives.clear();past.clear();
                    for (Row r : rows) {active.put(r.p.getUUID(), r);r.anchor = r.p.position();}
                }
                now = ctx.getTick() - begin[0];
                int alive = 0;
                for (Row r : rows) {
                    if (r.died >= 0) continue;
                    if (r.p.isRemoved() || !r.p.isAlive()) {r.died = now;r.killer = "left";SoldierGameTests.log("T0BRAWL left t=%d %s", now, r.name);continue;}
                    alive++;
                    sample(ctx, r, rows);
                    sequence(r);
                }
                dives(rows);
                if (now % 600 == 0) SoldierGameTests.log("T0BRAWL t=%d alive=%d", now, alive);
                if (alive > 1 && now < CAP) return;
                for (Row r : rows) SoldierGameTests.log("T0BRAWL row %s %s kit=%s lived=%d killer=%s kills=%d pops=%d smash=%d/%d dmg=%.0f best=%.0f melee=%d/%d dmg=%.0f lifts=%d %s smashAfter=%s strikes=%d air=%d peak=%.1f stares=%d idleMax=%d idle=%s",
                        r.name, r.old ? "old" : "new", r.kit, r.died < 0 ? now : r.died, r.killer, r.kills, r.pops, r.smash, r.blockedSmash, r.smashDamage, r.best, r.melee, r.blockedMelee, r.meleeDamage,
                        r.lifts, r.lift, r.smashBy, r.strikes, r.air, r.peak, r.stares, r.stillMax, r.idle);
                for (Row r : rows) SoldierGameTests.log("T0BRAWL events %s %s", r.name, r.events);
                for (Row r : rows) SoldierGameTests.log("T0BRAWL chain %s regap=%s smashGap=%s", r.name, r.regap, r.chain);
                SoldierGameTests.log("T0BRAWL END t=%d alive=%d smashes=%d", now, alive, rows.stream().mapToInt(r -> r.smash).sum());
                done[0] = true;
                cleanup.run();
                SoldierGameTests.finish(ctx);
            } catch (RuntimeException | AssertionError failed) {
                done[0] = true;
                cleanup.run();
                throw failed;
            }
        });
    }

    private static void sample(GameTestHelper ctx, Row r, List<Row> rows) {
        ServerPlayer p = r.p;
        MacePack host = MacePack.LIVE.get(p.getUUID());
        if (host != null && host != r.host) {
            r.host = host;
            if (LEVEL == 0) host.habits.profile().set("tier.perfect", 1);
            if (r.old) host.habits.profile().set(r.knob, 1);
            host.air.listener((ev, sn) -> {
                r.events.merge(ev.replaceAll("[-+]?\\d.*", "").trim(), 1, Integer::sum);
                if (ev.startsWith("lift ")) {
                    if (r.landedAt >= 0) {r.regap.add(now - r.landedAt);r.landedAt = -1;}
                    ev(r, "LIFT " + ev.substring(5));
                    r.lastLift = ev.substring(5);r.lifts++;r.lift.merge(r.lastLift, 1, Integer::sum);
                    SoldierGameTests.log("T0BRAWL lift t=%d %s %s dist=%.1f", now, r.name, r.lastLift, sn.target() == null ? -1 : sn.target().dist);
                } else if (ev.startsWith("strike")) r.strikes++;
                else if (ev.contains("gave up") || ev.contains("failed") || ev.startsWith("recover") || ev.contains("abort")) {
                    ev(r, "DROP " + ev.split(" [-+=]?\\d")[0]);
                    SoldierGameTests.log("T0BRAWL drop t=%d %s %s | %s", now, r.name, ev, r.lastLift);
                }
            });
        }
        var foe = r.host == null || r.host.snap == null || !p.isAlive() ? null : r.host.snap.target();
        if (foe != null && !p.onGround() && !p.isFallFlying() && p.getDeltaMovement().y < -0.3 && foe.dist < 5.5 && r.host.smash != null)
            SoldierGameTests.log("T0STAT fall t=%d %s block=%s dist=%.2f cross=%s fall=%.1f pitch=%.0f need=%.0f yaw=%.0f needYaw=%.0f delay=%d hand=%s using=%b state=%s foe=%d chosen=%d look=%s want=%.0f turned=%.0f tol=%.1f %s", now, r.name, r.host.smash.block(), foe.dist,
                    foe.visible, p.fallDistance, p.getXRot(), Math.toDegrees(Math.atan2(p.getEyeY() - foe.eye.y(), Math.hypot(p.getX() - foe.pos.x(), p.getZ() - foe.pos.z()))),
                    net.minecraft.util.Mth.wrapDegrees(p.getYRot()), Math.toDegrees(Math.atan2(-(foe.pos.x() - p.getX()), foe.pos.z() - p.getZ())), foe.viewDelay,
                    item(p.getMainHandItem()), p.isUsingItem(), UnitFixtures.state(r.host), foe.id, r.host.air.strike().chosen(), r.host.lookOwner,
                    net.minecraft.util.Mth.wrapDegrees(io.github.noncontextual.playerecho.input.BotInput.of(p).wantYaw), io.github.noncontextual.playerecho.input.BotInput.of(p).pitch, io.github.noncontextual.playerecho.input.BotInput.of(p).aimTol,
                    r.host.air.strike().fallTrace(r.host.snap));
        r.pops = p.getStats().getValue(Stats.ITEM_USED.get(Items.TOTEM_OF_UNDYING));
        double h = p.getY() - ctx.absoluteVec(Vec3.ZERO).y - 1;
        r.peak = Math.max(r.peak, h);
        if (!p.onGround()) r.air++;
        if (h > 4) r.wasUp = true;
        if (p.onGround() && r.wasUp) {r.wasUp = false;r.landedAt = now;}
        // 两秒内没挪出两格、没打中人、没在用东西
        if (p.position().distanceTo(r.anchor) > 2 || p.isUsingItem() || now - r.actedAt < 2) {r.anchor = p.position();r.still = 0;}
        else {
            r.still++;
            r.stillMax = Math.max(r.stillMax, r.still);
            if (r.still == 40) {
                var probe = BrainProbe.of(p);
                String why = probe == null ? "?" : probe.need() + "/" + probe.primarySkill();
                r.idle.merge(why, 1, Integer::sum);
                SoldierGameTests.log("T0BRAWL idle t=%d %s h=%.1f hp=%.1f %s state=%s hand=%s target=%s", now, r.name, h, p.getHealth() + p.getAbsorptionAmount(), why, host == null ? "-" : UnitFixtures.state(host),
                        BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).getPath(), host == null || host.snap == null || host.snap.target() == null ? "-" : String.format(Locale.ROOT, "%.1f seen=%b", host.snap.target().dist, host.snap.target().visible));
            }
        }
        // 有人正拿锤从头顶 6 格内落下，自己站在地上既没举盾也没在动
        if (p.onGround() && !p.isBlocking() && p.getDeltaMovement().horizontalDistance() < 0.05) for (Row o : rows)
            if (o != r && o.died < 0 && o.p.fallDistance > 3 && o.p.getMainHandItem().is(Items.MACE) && o.p.position().subtract(p.position()).horizontalDistance() < 3 && o.p.getY() - p.getY() < 6 && o.p.getY() > p.getY()) {
                r.stares++;
                break;
            }
    }

    /** 被砸的人此刻：看没看到他、防锤在想什么、手脚被谁占着、盾能不能用 */
    private static String mind(Dive d) {
        Row v = d.on;
        if (v.host == null || v.host.snap == null) return "?";
        var s = v.host.snap;
        int id = d.by.p.getId();
        boolean seen = s.threats.stream().anyMatch(t -> t.id == id), target = s.target() != null && s.target().id == id;
        boolean shield = v.p.getOffhandItem().is(Items.SHIELD);
        return (seen ? "seen" : "unseen") + (target ? "/target" : "") + "/" + v.host.maceDefence.traceState(now) + (v.host.maceDefence.traceState(now).startsWith("-") ? "" : v.host.maceDefence.why()) + "/" + UnitFixtures.state(v.host)
                + (v.p.onGround() ? "/ground" : v.p.isFallFlying() ? "/glide" : "/air") + (shield ? v.p.getCooldowns().isOnCooldown(v.p.getOffhandItem()) ? "/shieldCd" : "/shield" : "/noShield");
    }

    private static void dives(List<Row> rows) {
        for (Row a : rows) {
            if (a.died >= 0 || a.p.fallDistance <= 3 || a.p.isFallFlying() || a.p.getDeltaMovement().y > -0.3) continue;
            for (Row v : rows) {
                if (v == a || v.died >= 0 || a.p.getY() - v.p.getY() > 8 || a.p.getY() < v.p.getY() + 1 || a.p.position().subtract(v.p.position()).horizontalDistance() > 3.5) continue;
                if (dives.stream().noneMatch(d -> d.by == a && d.on == v)) dives.add(new Dive(a, v));
            }
        }
        for (var it = dives.iterator(); it.hasNext(); ) {
            Dive d = it.next();
            ServerPlayer p = d.on.p;
            String mind = mind(d);
            if (!mind.equals(d.mind)) d.think += " +" + (now - d.at) + ":" + mind;
            d.mind = mind;
            d.shield |= p.isBlocking();
            d.axe |= p.getMainHandItem().getItem() instanceof net.minecraft.world.item.AxeItem;
            d.air |= !p.onGround() && p.getY() - d.from.y > 2;
            d.pearl |= p.getCooldowns().isOnCooldown(new net.minecraft.world.item.ItemStack(Items.ENDER_PEARL));
            d.wind |= p.getMainHandItem().is(Items.WIND_CHARGE);
            d.eat |= p.isUsingItem() && p.getUseItem().has(net.minecraft.core.component.DataComponents.FOOD);
            var look = d.by.p.getBoundingBox().getCenter().subtract(p.getEyePosition()).normalize();
            d.sawIt |= p.getLookAngle().dot(look) > Math.cos(Math.toRadians(50));
            d.meant |= d.by.host != null && d.by.host.air.strike().chosen() == p.getId();
            d.moved = Math.max(d.moved, p.position().subtract(d.from).horizontalDistance());
            if (d.out == null && d.by.died < 0 && d.on.died < 0 && now - d.at < 40 && !(d.by.p.onGround() || d.by.p.getDeltaMovement().y > 0)) continue;
            if (d.out == null) d.out = "miss";
            if (d.on.pops > d.pops) d.out += "+pop";
            it.remove();
            past.add(d);
            SoldierGameTests.log("T0BRAWL mind t=%d %s>%s %s %s |%s", d.at, d.by.name, d.on.name, d.on.old ? "old" : "new", d.out, d.think);
            SoldierGameTests.log("T0BRAWL dive t=%d %s>%s h=%.1f ticks=%d out=%s saw=%b shield=%b air=%b pearl=%b wind=%b eat=%b moved=%.1f meant=%b", d.at, d.by.name, d.on.name, d.height, now - d.at, d.out,
                    d.sawIt, d.shield, d.air, d.pearl, d.wind, d.eat, d.moved, d.meant);
        }
        past.removeIf(d -> {
            if (now - d.at < 80) return false;
            if (d.out.contains("+back")) SoldierGameTests.log("T0BRAWL counter t=%d %s>%s", d.at, d.on.name, d.by.name);
            return true;
        });
    }
}
