package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.unit.MaceKit;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.unit.Stance;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import io.github.noncontextual.playerecho.brain.perception.Visibility;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** AG1128 R4b：感知的「看见」过隐身判定（SKILLS §3.10，LosCache.sees）；自家驯服动物只在反击记录里时打（army_relations §9，Relations.ownPet） */
public class SightPetGameTests {
    /** 坚守原地的远程「看得见」：同一条通的身体射线，目标隐身、无装备就不算够得着 */
    @GameTest(environment = "fakesoldiers-gametest:ac_r4b_hold_invisible", structure = "fakesoldiers-gametest:arena", maxTicks = 120)
    public void holdStanceRangedReachNeedsADetectableBody(GameTestHelper ctx) {
        var held = new GtFixtures.Held();
        LeaderPanelGameTests.run(ctx, "gt_r4b_hold", (leader, tick) -> {
            if (tick < 3) return false;
            var unit = held.poll(ctx, leader.getUUID(), new Vec3(6.5, 1, 10.5));
            if (unit == null) return false;
            unit.view = new OrderView(OrderView.Anchor.SELF, null, OrderView.Station.STAND, OrderView.Gate.ENEMY, OrderView.Scan.DYNAMIC, null, null, 0, 0, null, 0);
            leader.getInventory().setItem(1, new ItemStack(Items.BOW));
            leader.getInventory().setItem(2, new ItemStack(Items.ARROW, 16));
            var husk = SoldierGameTests.dummy(ctx, ctx.relativeVec(leader.position()).add(10, 0, 0));
            try {
                for (var slot : EquipmentSlot.values()) husk.setItemSlot(slot, ItemStack.EMPTY);
                ctx.assertTrue(unit.holdSpot.standing() && Stance.ranged(leader) && !Sight.inReachSeen(leader, husk, Range.MELEE_REACH),
                        "fixture: holding with a usable bow, target outside melee reach");
                ctx.assertTrue(leader.hasLineOfSight(husk) && Visibility.detectable(leader, husk) && Stance.reachable(leader, husk, unit),
                        "control: a visible body on a clear ray is in ranged reach");
                husk.setInvisible(true);
                ctx.assertTrue(leader.hasLineOfSight(husk) && !Visibility.detectable(leader, husk), "fixture: clear geometric ray, undetectable invisible body");
                ctx.assertTrue(!Stance.reachable(leader, husk, unit), "hold stance counted an undetectable invisible body as seen for ranged reach");
                return true;
            } finally {
                husk.discard();
            }
        });
    }

    /** 首领的狼：冲着敌人生气不打、冲着兵生气没咬也不打；咬了兵（进反击记录）就还手，真打到它 */
    @GameTest(environment = "fakesoldiers-gametest:ac_r4b_own_pet", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ownLeadersWolfIsOnlyACounterTarget(GameTestHelper ctx) {
        String[] name = {null};
        int[] phase = {0}, since = {0};
        net.minecraft.world.entity.animal.wolf.Wolf[] wolf = {null};
        net.minecraft.world.entity.monster.zombie.Husk[] enemy = {null};
        Runnable cleanup = () -> {
            if (wolf[0] != null) wolf[0].discard();
            if (enemy[0] != null) enemy[0].discard();
        };
        LeaderPanelGameTests.run(ctx, "gt_r4b_pet", (leader, tick) -> {
            try {
                var world = ctx.getLevel();
                var server = world.getServer();
                ctx.assertTrue(tick < 560, "own-pet fixture did not finish, phase " + phase[0]);
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(14.5, 1, 10.5)), 0,
                            TroopFixture.SOLDIER, leader.getUUID(), false, Squad.POOL_SOLDIER), "spawn a real soldier owned by the live leader");
                    name[0] = BotSpawning.lastSpawned;
                    phase[0] = 1;
                    return false;
                }
                var u = NullArmy.units().get(name[0]);
                var actor = u == null ? null : server.getPlayerList().getPlayer(u.id);
                if (actor == null || actor.tickCount < 80 || u.view == null) return false;
                if (phase[0] == 1) {
                    enemy[0] = SoldierGameTests.dummy(ctx, new Vec3(22.5, 1, 18.5));
                    wolf[0] = ctx.spawn(EntityType.WOLF, new Vec3(18.5, 1, 18.5));
                    wolf[0].setPersistenceRequired();
                    wolf[0].tame(leader);
                    wolf[0].getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                    wolf[0].setHealth(1024);
                    wolf[0].setTarget(enemy[0]);
                    ctx.assertTrue(Relations.ownPet(actor, wolf[0]), "fixture: the leader's tamed wolf is an own pet");
                    ctx.assertTrue(!CalloutAnswer.enemyOf(actor, wolf[0]), "own leader's wolf angry at an enemy must not be a target");
                    wolf[0].setTarget(actor);
                    ctx.assertTrue(!MaceKit.isEnemy(actor, wolf[0]) && !Stance.passive(actor, wolf[0]) && !Stance.active(actor, wolf[0], null),
                            "proactive gates must skip an own pet that is angry at a soldier but has not bitten");
                    ctx.assertTrue(!CalloutAnswer.enemyOf(actor, wolf[0]), "own pet angry at a soldier but not in the counter record must not be a target");
                    actor.hurtServer(world, world.damageSources().mobAttack(wolf[0]), 1f);
                    ctx.assertTrue(LeaderArmy.ofUnit(u).counter.has(wolf[0].getUUID(), server.getTickCount()), "a wolf biting a soldier must enter the counter record");
                    ctx.assertTrue(CalloutAnswer.enemyOf(actor, wolf[0]), "a wolf that bit a soldier must be a counter target");
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                var src = wolf[0].getLastDamageSource();
                if (src == null || src.getEntity() != actor) {
                    ctx.assertTrue(tick - since[0] < 400, "soldier never hit back the wolf that bit it; target=" + (u.target == null ? "null" : u.target.getName().getString()));
                    return false;
                }
                cleanup.run();
                return true;
            } catch (RuntimeException failure) {
                cleanup.run();
                throw failure;
            }
        });
    }
}
