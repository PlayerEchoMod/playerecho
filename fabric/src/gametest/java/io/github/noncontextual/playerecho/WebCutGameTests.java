package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.brain.mech.WebProbe;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Sight;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;

/**
 * 作者 11-19「如果敌人躲在两格的蜘蛛网里，要会用剑剪掉其中一格，然后砍」：敌方假人站在脚格、头格两张蛛网里不动，原版准星（OUTLINE）先落在网上。
 * 持剑兵照原版按住左键把准星那一张网剪掉（剑对网 ×15，约 8 tick），网没了准星落到露出来的那一截身上再砍。
 * 对照：只拿斧子（斧子对网按空手，约 400 tick）不算可清除，不去剪
 */
public class WebCutGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_web_cut", structure = "fakesoldiers-gametest:arena_open", maxTicks = 40)
    public void cutOnlyTheWebTouchingTheBody(GameTestHelper ctx) {
        var p = ctx.makeMockServerPlayerInLevel();
        var web = new BlockPos(10, 1, 10);
        ctx.setBlock(web, Blocks.COBWEB);
        p.snapTo(ctx.absoluteVec(new Vec3(9.9, 1, 10.5)));
        p.makeStuckInBlock(Blocks.COBWEB.defaultBlockState(), new Vec3(0.25, 0.05, 0.25));
        ctx.assertTrue(ctx.absolutePos(web).equals(WebProbe.cutCell(p, null)), "the side of the body is still caught");
        p.snapTo(ctx.absoluteVec(new Vec3(9.6, 1, 10.5)));
        ctx.assertTrue(WebProbe.cutCell(p, null) == null, "a stale slowdown cannot authorize mining a nearby web");
        p.snapTo(ctx.absoluteVec(new Vec3(10.5, 1, 10.5)));
        ctx.setBlock(web.above(), Blocks.COBWEB);
        ctx.assertTrue(ctx.absolutePos(web.above()).equals(WebProbe.cutCell(p, null)), "head before feet");
        ctx.succeed();
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_web_cut", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void web_cut_sword(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, Items.DIAMOND_SWORD, 3, 9441); }

    /** 档 1（aim 档表 blindClick = 1：准星大致在人身上就点）：改前点到网上当 tick 松开、进度清零，同样剪不开 */
    @GameTest(environment = "fakesoldiers-gametest:ac_web_cut", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void web_cut_sword_t1(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, Items.DIAMOND_SWORD, 1, 9443); }

    @GameTest(environment = "fakesoldiers-gametest:ac_web_cut", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void web_cut_axe_control(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return; run(ctx, Items.DIAMOND_AXE, 3, 9442); }

    private static final BlockPos FEET = new BlockPos(36, 1, 40), HEAD = FEET.above();
    private static final int TICKS = 600;
    /** 逐 tick 诊断（前 160 tick）：-Dplayerecho.webCutTrace=true */
    private static final boolean TRACE = Boolean.getBoolean("playerecho.webCutTrace");

    private static void run(GameTestHelper ctx, Item weapon, int tier, long seed) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.bestBot();
        SoldierGameTests.arena(ctx, 4);
        boolean sword = weapon == Items.DIAMOND_SWORD;
        var server = ctx.getLevel().getServer();
        var board = server.getScoreboard();
        if (board.getPlayerTeam("gt_law") == null) board.addPlayerTeam("gt_law");
        GtFixtures.enemyTeam("gt_law", true);
        String target = (sword ? "GtWebS" : "GtWebA") + tier;
        SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 40.5), -90f, TroopFixture.SOLDIER, null);
        ServerPlayer[] bot = {null};
        boolean[] spawned = {false};
        long[] start = {-1};
        int[] hits = {0}, lastHurt = {0}, firstHit = {-1}, firstCut = {-1}, xhWeb = {0}, holding = {0}, websAtFirstHit = {-1}, lastLeft = {2};
        String[] cutFirst = {"-"};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            if (!spawned[0]) {
                spawned[0] = true;
                CritFixGameTests.spawn(ctx, target, new Vec3(FEET.getX() + 0.5, 1, FEET.getZ() + 0.5), 90);
                return;
            }
            var t = server.getPlayerList().getPlayerByName(target);
            if (t == null || t.tickCount < 3) return;
            var p = bot[0];
            if (start[0] < 0) {
                board.addPlayerToTeam(t.getScoreboardName(), board.getPlayerTeam("gt_law"));
                t.getInventory().clearContent();
                t.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
                t.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                t.setHealth(1024);
                ctx.setBlock(FEET, Blocks.COBWEB);
                ctx.setBlock(HEAD, Blocks.COBWEB);
                var inv = p.getInventory();
                inv.clearContent();
                inv.setItem(0, new ItemStack(weapon));
                inv.setSelectedSlot(0);
                if (sword) {
                    boolean grounded = p.onGround();
                    try {
                        p.setOnGround(true);
                        var web = ctx.absolutePos(HEAD);
                        int standing = Sight.clearTicks(p, web);
                        p.setOnGround(false);
                        int falling = Sight.clearTicks(p, web);
                        ctx.assertTrue(standing > 0 && falling == 0, "sword clear should require a short real break, standing="
                                + standing + ", falling=" + falling);
                    } finally {
                        p.setOnGround(grounded);
                    }
                }
                NullArmy.setHabit(p.getName().getString(), "tier.aim", String.valueOf(tier));
                start[0] = ctx.getTick();
                return;
            }
            long age = ctx.getTick() - start[0];
            if (age % 20 == 0) {
                t.setHealth(1024);
                p.setHealth(p.getMaxHealth());
                CritFixGameTests.command(ctx, "player " + target + " look at " + String.format(Locale.ROOT, "%.2f %.2f %.2f", p.getX(), p.getEyeY(), p.getZ()));
            }
            boolean feet = ctx.getBlockState(FEET).is(Blocks.COBWEB), head = ctx.getBlockState(HEAD).is(Blocks.COBWEB);
            if (firstCut[0] < 0 && !(feet && head)) {
                firstCut[0] = (int) age;
                cutFirst[0] = !head ? "head" : "feet";
            }
            int nowLeft = (feet ? 1 : 0) + (head ? 1 : 0);
            if (nowLeft < lastLeft[0]) SoldierGameTests.log("WEB-CUT %s t%d cobweb gone (left %d): target at %s, bot at %s dist=%.2f, L=%s", sword ? "sword" : "axe", age, nowLeft,
                    t.blockPosition().toShortString(), p.blockPosition().toShortString(), p.distanceTo(t), BrainProbe.of(p).mouseL());
            lastLeft[0] = nowLeft;
            HitResult xh = Sight.crosshair(p);
            boolean onWeb = xh instanceof BlockHitResult b && xh.getType() == HitResult.Type.BLOCK && p.level().getBlockState(b.getBlockPos()).is(Blocks.COBWEB);
            if (onWeb) xhWeb[0]++;
            if (BotInput.of(p).mining.breaking()) holding[0]++;
            if (t.hurtTime > lastHurt[0] && t.getLastHurtByMob() == p && hits[0]++ == 0) {
                firstHit[0] = (int) age;
                websAtFirstHit[0] = nowLeft;
            }
            lastHurt[0] = t.hurtTime;
            if (TRACE && age < 160) {
                var e = BrainProbe.of(p).targetView();
                SoldierGameTests.log("WEB-TR t%d xh=%s%s mining=%s webs=%s%s view=%s L=%s prog=%.2f gnd=%s", age, xh.getType(), onWeb ? "(web)" : "", BotInput.of(p).mining.breaking(),
                        feet ? "F" : "-", head ? "H" : "-", e == null ? "-" : "reach=" + e.inReach + " xh=" + e.crosshair + " clear=" + e.clearTicks,
                        BrainProbe.of(p).mouseL(), p.getAttackStrengthScale(0.5f), p.onGround());
            }
            if (age % 40 == 0) SoldierGameTests.log("WEB-CUT %s t%d dist=%.2f xh=%s%s mining=%s webs=%s%s hits=%d skill=%s hand=%s", sword ? "sword" : "axe", age,
                    p.distanceTo(t), xh.getType(), onWeb ? "(web)" : "", BotInput.of(p).mining.breaking(), feet ? "F" : "-", head ? "H" : "-", hits[0],
                    BrainProbe.of(p).primarySkill(), p.getMainHandItem().getItem());
            if (age < TICKS) return;
            int left = (feet ? 1 : 0) + (head ? 1 : 0);
            SoldierGameTests.log("WEB-CUT %s hits=%d firstHit=t%d (webs left then %d) webs cut=%d (first %s at t%d) xhOnWeb=%d miningTicks=%d", sword ? "sword" : "axe", hits[0], firstHit[0],
                    websAtFirstHit[0], 2 - left, cutFirst[0], firstCut[0], xhWeb[0], holding[0]);
            CritFixGameTests.kill(ctx, target);
            if (sword) {
                if (left == 2) throw SoldierGameTests.error(ctx, "WEB-CUT sword: no cobweb cut in %d ticks (hits %d, crosshair on web %d ticks, mining %d ticks)", TICKS, hits[0], xhWeb[0], holding[0]);
                if (hits[0] < 10) throw SoldierGameTests.error(ctx, "WEB-CUT sword: only %d hits in %d ticks (webs cut %d, first %s at t%d)", hits[0], TICKS, 2 - left, cutFirst[0], firstCut[0]);
                // 只剪准星那一格就砍：第一下打中时另一张网还在
                if (websAtFirstHit[0] != 1) throw SoldierGameTests.error(ctx, "WEB-CUT sword: %d cobweb(s) left at the first hit (want exactly one cut before hitting)", websAtFirstHit[0]);
            } else if (left < 2) {
                throw SoldierGameTests.error(ctx, "WEB-CUT axe: cut %d cobweb(s) without a sword (first %s at t%d)", 2 - left, cutFirst[0], firstCut[0]);
            }
            SoldierGameTests.finish(ctx);
        });
    }
}
