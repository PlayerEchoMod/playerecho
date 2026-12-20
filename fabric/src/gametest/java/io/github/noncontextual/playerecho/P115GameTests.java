package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.perception.LosCache;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.Set;

/**
 * P-115（12-03 定，design/p115_body_los.md §4）：眼睛线被挡、身体露在触及内时兵照样看得见、瞄露出的那截打。
 * 一名兵定在原地（移动速度、跳跃力 0），2.55 格外的敌方假人站在离地 1 格的基岩门楣后：眼睛到眼睛被门楣挡住，只露出靠近兵那一侧的脚。
 * 假人抗击退 1（不被打出触及）。400 tick 内打中 ≥ 3 次（改前判看不见、只看得见名牌，不出手）
 */
public class P115GameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_p115_lintel", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void p115_lintel_hit(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        SoldierGameTests.reset(ctx, 11503);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 5);
        for (int z = 30; z <= 50; z++) ctx.setBlock(new BlockPos(22, 2, z), Blocks.BEDROCK);
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String target = "GtP115";
        Vec3 post = new Vec3(20.95, 1, 40.5);
        SoldierGameTests.spawn(ctx, post, -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        boolean[] spawned = {false};
        long[] start = {-1};
        int[] hits = {0}, lastHurt = {0}, firstHit = {-1}, seen = {0}, body = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            var p = bot[0];
            if (!spawned[0]) {
                spawned[0] = true;
                p.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
                p.getAttribute(Attributes.JUMP_STRENGTH).setBaseValue(0);
                CritFixGameTests.spawn(ctx, target, new Vec3(23.5, 1, 40.5), 90);
                return;
            }
            Vec3 rel = ctx.relativeVec(p.position());
            if (Math.abs(rel.x - post.x) > 0.05 || Math.abs(rel.z - post.z) > 0.05 || Math.abs(rel.y - post.y) > 0.05) {
                Vec3 at = ctx.absoluteVec(post);
                p.teleportTo(ctx.getLevel(), at.x, at.y, at.z, Set.of(), p.getYRot(), p.getXRot(), false);
            }
            var t = server.getPlayerList().getPlayerByName(target);
            if (t == null || t.tickCount < 3) return;
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                t.setHealth(1024);
                NullArmy.setHabit(p.getName().getString(), "tier.aim", "3");
                LosCache.resetStats();
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) {
                t.setHealth(1024);
                p.setHealth(p.getMaxHealth());
            }
            var u = NullArmy.unitOf(p);
            var view = u == null || u.shadow == null || u.shadow.snap == null ? null : u.shadow.snap.target();
            if (view != null && view.id == t.getId() && view.visible) {
                seen[0]++;
                if (view.exposed != io.github.noncontextual.playerecho.brain.core.Snapshot.EnemyView.BODY_NONE) body[0]++;
            }
            if (t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p && hits[0]++ == 0) firstHit[0] = (int) age;
            lastHurt[0] = t.hurtTime;
            if (age % 100 == 0) {
                Vec3 eye = p.getEyePosition(), feet = new Vec3(t.getX() - 0.27, t.getY() + 0.03, t.getZ());
                double need = -Math.toDegrees(Math.atan2(feet.y - eye.y, Math.hypot(feet.x - eye.x, feet.z - eye.z)));
                SoldierGameTests.log("P115-LINTEL age=%d hits=%d visibleTicks=%d bodyOnly=%d target=%s yaw=%.1f pitch=%.1f feetPitch=%.1f xhair=%s %s", age, hits[0], seen[0], body[0],
                        u == null || u.target == null ? "-" : u.target.getName().getString(), p.getYRot(), p.getXRot(), need,
                        io.github.noncontextual.playerecho.input.Crosshair.aimsAtReal(p, t), LosCache.explain(p, t));
            }
            if (age < 400) return;
            int[] st = LosCache.stats();
            SoldierGameTests.log("P115-LINTEL hits=%d firstHit=t%d visibleTicks=%d bodyOnly=%d; LOS casts %d, body rays %d over 400 ticks", hits[0], firstHit[0], seen[0], body[0], st[0], st[3]);
            CritFixGameTests.kill(ctx, target);
            if (hits[0] < 3) throw SoldierGameTests.error(ctx, "P-115: only %d hits in 400 ticks on a target whose feet show under the lintel (visible %d ticks, body-only %d)", hits[0], seen[0], body[0]);
            SoldierGameTests.finish(ctx);
        });
    }
}
