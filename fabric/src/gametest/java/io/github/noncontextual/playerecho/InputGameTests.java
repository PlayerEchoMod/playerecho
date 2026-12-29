package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.boss.BossFixtures;
import io.github.noncontextual.playerecho.move.MiningInput;
import io.github.noncontextual.playerecho.ui.DevTools;
import io.github.noncontextual.playerecho.boss.BossBlockRule;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.NullIds;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.NullKits;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.Mouse;
import io.github.noncontextual.playerecho.input.Sight;
import io.github.noncontextual.playerecho.input.InputTick;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.input.InputTable;
import io.github.noncontextual.playerecho.input.InputWriter;
import io.github.noncontextual.playerecho.dev.PhysicsAudit;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.perception.WorldTape;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.Locale;
import java.util.function.Consumer;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** 直接给 Carpet 假人写输入，隔离技能选择；期望值由原版组件和网络包路径交叉核对。 */
public class InputGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_item_gesture", structure = "fakesoldiers-gametest:arena", maxTicks = 180)
    public void ac_item_gesture_denied_then_consumes_backpack_item(GameTestHelper ctx) {
        int[] uses = {0};
        fixture(ctx, "gt_i_gesture", f -> {
            var inv = f.p.getInventory();
            if (f.tick == 0) inv.setItem(17, new ItemStack(Items.SNOWBALL, 2));
            if (f.tick <= 1) {
                f.input.release(f.p);
                if (f.tick == 0) f.input.proposeSwap("survival", 1);
                else {
                    ctx.assertTrue(uses[0] == 0 && inv.getItem(17).getCount() == 2, "occupied hands cannot fire or consume");
                    inv.setItem(0, new ItemStack(Items.DIAMOND_CHESTPLATE));
                    f.input.proposeMove("chase", 1, 0);
                    f.input.proposeSelect("keepWeapon", 0);
                    f.input.proposeUseHeld("release", false);
                }
                BotInput.proposeItemFrame(f.p, "test", frame -> frame.swing(17, BotInput.ItemGesture.CONSUME, () -> {
                    ctx.assertTrue(f.p.getMainHandItem().is(Items.SNOWBALL), "the actual resource must be in hand at effect time");
                    uses[0]++;
                    return true;
                }));
                f.head();
            } else {
                ctx.assertTrue(uses[0] == 1 && inv.getItem(17).getCount() == 1, "one gesture executes and uses exactly one item");
                ctx.assertTrue(inv.getSelectedSlot() == 0 && f.p.getMainHandItem().is(Items.DIAMOND_CHESTPLATE), "original hand and slot restored");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_leap_builder_yield", structure = "fakesoldiers-gametest:arena", maxTicks = 220)
    public void plannedLeapYieldPacketsRespectGroundSprintAndAirStates(GameTestHelper ctx) {
        // Isolated input states; actual jumping and landing are covered by ac_queue_side_permission.
        fixture(ctx, "gt_jyield", f -> {
            f.input.release(f.p);
            var worker = f.shield;
            var build = BotInput.of(worker);
            if (f.tick == 0) {
                f.freeMotion = true;
                f.target.discard(); worker.releaseUsingItem(); worker.getInventory().clearContent(); worker.setNoGravity(true);
                // 台面 6 格宽（z 10..15）：计划好的跳坑起跳由起跳闸核对落点（ledge_guard §3，偏 ±12° 也要落在台上），窄台上这一跳本来就不该放
                for (int x = 8; x <= 14; x++) for (int z = 10; z <= 15; z++) ctx.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
                var actorAt = ctx.absoluteVec(new Vec3(8.5, 5, 12.5));
                var workerAt = ctx.absoluteVec(new Vec3(9.5, 5, 12.5));
                ctx.assertTrue(f.p.teleportTo(ctx.getLevel(),actorAt.x,actorAt.y,actorAt.z,java.util.Set.of(),-90,0,false)
                        && worker.teleportTo(ctx.getLevel(),workerAt.x,workerAt.y,workerAt.z,java.util.Set.of(),-90,60,false),
                        "synchronize both actors on the real ledge");
                f.p.setDeltaMovement(Vec3.ZERO); f.p.setOnGround(true); worker.setOnGround(true);
                var board = ctx.getLevel().getServer().getScoreboard();
                var team = board.getPlayerTeam("gt_jyield"); if (team == null) team = board.addPlayerTeam("gt_jyield");
                board.addPlayerToTeam(f.p.getScoreboardName(), team); board.addPlayerToTeam(worker.getScoreboardName(), team);
                worker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE, 2));
                build.release(worker); build.bridgeEdge = true;
                BotInput.useOnBlock(worker); f.head(worker);
                ctx.assertTrue(worker.getMainHandItem().getCount() == 1, "the friendly worker must actually place beside the ledge");
                f.input.audit.reset();
                f.input.forward = 1; f.input.sprint = true; f.input.jump = true; f.input.leap = true; f.input.leave(null); f.head();
                ctx.assertTrue(f.input.yieldDiag == 1 && !f.p.getLastClientInput().forward(), "the ground state must really yield to the builder");
                ctx.assertTrue(!f.p.getLastClientInput().jump() && f.p.getLastClientInput().shift(),
                        "ground yielding must cancel launch and hold the edge");
                return;
            }
            build.release(worker);
            if (f.tick <= 4) { f.head(worker); f.head(); return; }
            if (f.tick == 6) BotInput.face(worker, ctx.absoluteVec(new Vec3(9.5, 5, 13.5)));
            if (f.tick == 5 || f.tick == 6) {
                f.head(worker);
                f.p.setPose(f.tick == 5 ? net.minecraft.world.entity.Pose.CROUCHING : net.minecraft.world.entity.Pose.STANDING);
                f.input.forward = 1; f.input.sprint = true; f.input.jump = true; f.input.leap = true; f.input.leave(null); f.head();
                // 现行规则（合并轮撤掉 85c75e6d「起跳等疾跑」，饿的兵站在台边按着等会被让位放行后掉进坑）：输入层不再按疾跑旗扣住计划好的起跳，
                // 疾跑不够的跳坑在寻路一侧处理——3 格坑不规划、到起跳点没疾跑起来就作废这一步（StepExecutor LEAP_NO_SPRINT，AC-PARKOUR-HUNGRY-1 / AC-BRIDGE-16）。
                // 这里只核输入层：让位一结束，起跳与前进照交；蹲着的那一 tick 原版起不了疾跑、站起来那一 tick 疾跑旗真的立起来（red_ledger 第二轮）
                ctx.assertTrue(f.p.getLastClientInput().forward() && f.p.getLastClientInput().jump() && f.input.yieldDiag != 1,
                        "planned launch input passes through once the builder no longer blocks (tick " + f.tick + ")");
                ctx.assertTrue(f.input.sprinting.client() == (f.tick == 6),
                        "sprint flag must follow vanilla: not while crouched, up once standing (tick " + f.tick + ")");
                return;
            }
            build.bridgeEdge = true;
            BotInput.useOnBlock(worker); f.head(worker);
            ctx.assertTrue(worker.getMainHandItem().isEmpty(), "the worker must resume real placement for the air-input state");
            f.p.setOnGround(false);
            f.input.forward = 1; f.input.sprint = true; f.input.leap = true; f.input.leave(null); f.head();
            ctx.assertTrue(f.p.getLastClientInput().forward() && f.input.yieldDiag != 1,
                    "airborne planned-leap input must keep forward despite the active builder");
            f.done();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_slot_use_dependency", structure = "fakesoldiers-gametest:arena", maxTicks = 190)
    public void shieldRequestCannotUsePreviousItemWhenSelectIsLocked(GameTestHelper ctx) {
        var owner = new io.github.noncontextual.playerecho.brain.skill.SkillRun(new io.github.noncontextual.playerecho.brain.skill.reflex.ShieldReact(),
                null, io.github.noncontextual.playerecho.brain.core.Band.REFLEX, 0, 0, null);
        fixture(ctx, "gt_i_use_dep", f -> {
            f.target.discard();
            f.input.release(f.p);
            if (f.tick == 0) {
                f.p.getInventory().clearContent();
                f.p.getInventory().setItem(0, new ItemStack(Items.GOLDEN_APPLE, 2));
                f.p.getInventory().setItem(1, new ItemStack(Items.SHIELD));
                f.p.getInventory().setSelectedSlot(1);
                var select = io.github.noncontextual.playerecho.brain.core.Intent.of(owner)
                        .put(io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR, "minecraft:golden_apple");
                InputWriter.write(f.p, f.input, java.util.List.of(select), java.util.Map.of());
                f.head();
                ctx.assertTrue(f.p.getMainHandItem().is(Items.GOLDEN_APPLE) && f.input.slotLock > 0, "native selection set up the slot lock");
                return;
            }
            var shield = io.github.noncontextual.playerecho.brain.core.Intent.of(owner)
                    .put(io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR, new io.github.noncontextual.playerecho.brain.core.HotbarSlot(1))
                    .put(io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R, io.github.noncontextual.playerecho.brain.core.Button.HOLD);
            if (f.tick > 1 && f.input.slotLock > 0) return;
            InputWriter.write(f.p, f.input, java.util.List.of(shield), java.util.Map.of());
            f.head();
            boolean using = f.p.isUsingItem();
            SoldierGameTests.log("SLOT-USE tick=%d lock=%d slot=%d active=%s count=%d", f.tick, f.input.slotLock,
                    f.p.getInventory().getSelectedSlot(), f.p.getUseItem(), f.p.getInventory().getItem(0).getCount());
            if (f.tick == 1) {
                ctx.assertTrue(!using && f.p.getMainHandItem().is(Items.GOLDEN_APPLE) && f.p.getMainHandItem().getCount() == 2,
                        "a blocked shield selection used the previous item: " + f.p.getUseItem());
            } else {
                ctx.assertTrue(using && f.p.getUseItem().is(Items.SHIELD), "unlocked control selects and raises the shield");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_slot_use_dependency", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void ac_tap_hold1228(GameTestHelper ctx) {
        var owner = new io.github.noncontextual.playerecho.brain.skill.SkillRun(new io.github.noncontextual.playerecho.brain.skill.reflex.ShieldReact(),
                null, io.github.noncontextual.playerecho.brain.core.Band.REFLEX, 0, 0, null);
        fixture(ctx, "gt_i_tap_hold", f -> {
            f.target.discard();
            f.input.release(f.p);
            if (f.tick == 0) {
                f.p.getInventory().clearContent();
                f.p.getInventory().setSelectedSlot(0);
                f.p.getInventory().setItem(0, new ItemStack(Items.ELYTRA));
                f.p.getInventory().setItem(1, new ItemStack(Items.SHIELD));
                f.p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
                f.p.setXRot(-80);
            }
            var action = f.tick == 0 ? io.github.noncontextual.playerecho.brain.core.UseAtom.click(owner).select(0)
                    : io.github.noncontextual.playerecho.brain.core.UseAtom.hold(owner).select(1);
            InputWriter.write(f.p, f.input, java.util.List.of(action), java.util.Map.of());
            f.head();
            SoldierGameTests.log("TAP-HOLD tick=%d slot=%d use=%s age=%d", f.tick, f.p.getInventory().getSelectedSlot(),
                    f.p.getUseItem(), f.p.getTicksUsingItem());
            ctx.assertTrue(f.p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.ELYTRA), "tap must equip wings once");
            if (f.tick == 0) return;
            ctx.assertTrue(f.p.isUsingItem() && f.p.getUseItem().is(Items.SHIELD), "first hold must press immediately and stay held");
            if (f.tick >= 6) {
                ctx.assertTrue(f.p.isBlocking(), "the shield should now be active");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_bow_cancel_inputs", structure = "fakesoldiers-gametest:arena", maxTicks = 220)
    public void managedDrawWaitsForRealSwapThroughLockMenuAndMissingKeys(GameTestHelper ctx) {
        var owner = new io.github.noncontextual.playerecho.brain.skill.SkillRun(new io.github.noncontextual.playerecho.brain.skill.reflex.ShieldReact(),
                null, io.github.noncontextual.playerecho.brain.core.Band.MAIN, 0, 0, null);
        var right = io.github.noncontextual.playerecho.brain.core.Channel.MOUSE_R;
        var slot = io.github.noncontextual.playerecho.brain.core.Channel.HOTBAR;
        var hold = io.github.noncontextual.playerecho.brain.core.Intent.of(owner).put(slot, new io.github.noncontextual.playerecho.brain.core.HotbarSlot(0))
                .put(right, io.github.noncontextual.playerecho.brain.core.Button.HOLD);
        hold.chargedItem = io.github.noncontextual.playerecho.brain.core.ItemIds.BOW;
        var cancel = io.github.noncontextual.playerecho.brain.core.Intent.of(owner).put(slot, new io.github.noncontextual.playerecho.brain.core.HotbarSlot(1))
                .put(right, io.github.noncontextual.playerecho.brain.core.Button.RELEASE);
        var uses = net.minecraft.stats.Stats.ITEM_USED.get(Items.BOW);
        int[] start = {-1}, baseline = {0};
        fixture(ctx, "gt_i_bow_cancel", f -> {
            f.target.discard();
            f.input.release(f.p);
            if (f.tick == 0) {
                f.p.getInventory().clearContent();
                f.p.getInventory().setItem(0, new ItemStack(Items.BOW));
                f.p.getInventory().setItem(1, new ItemStack(Items.IRON_SWORD));
                f.p.getInventory().setItem(9, new ItemStack(Items.ARROW, 8));
                f.p.getInventory().setSelectedSlot(0);
                baseline[0] = f.p.getStats().getValue(uses);
            }
            if (start[0] < 0 && f.p.isUsingItem() && f.p.getTicksUsingItem() >= 20) start[0] = f.tick;
            if (start[0] < 0) {
                InputWriter.write(f.p, f.input, java.util.List.of(hold), java.util.Map.of());
                f.head();
                return;
            }
            int age = f.tick - start[0];
            if (age == 0) {
                f.input.slotLock = 2;
                InputWriter.write(f.p, f.input, java.util.List.of(cancel), java.util.Map.of());
            } else if (age == 2) {
                InventoryInput.openInventory(f.p);
            } else if (age == 4) {
                InventoryInput.closeInventory(f.p);
            } else if (age == 6) {
                InputWriter.write(f.p, f.input, java.util.List.of(cancel), java.util.Map.of());
            } else if (age >= 8) {
                // 对照：同一把弓由普通输入拉开、合法松手，原版仍射出一箭。
                BotInput.hold(f.p, 0);
                if (f.p.isUsingItem() && f.p.getTicksUsingItem() >= 20) BotInput.stopUsing(f.p);
                else BotInput.holdUse(f.p);
            }
            f.head();
            int fired = f.p.getStats().getValue(uses) - baseline[0];
            // P-121（12-03）：锁格那几 tick 接着拉；锁一解兵自己换格收弓（原版换格即停用），全程不放箭
            if (age <= 1) {
                ctx.assertTrue(fired == 0 && f.p.isUsingItem() && f.p.getUseItem().is(Items.BOW),
                        "keep the same drawn bow under a locked swap and implicit release, phase=" + age
                                + " fired=" + fired + " using=" + f.p.isUsingItem() + " use=" + f.p.getUseItem() + " main=" + f.p.getMainHandItem());
            } else if (age <= 6) {
                ctx.assertTrue(fired == 0 && !f.p.isUsingItem() && f.p.getMainHandItem().is(Items.IRON_SWORD),
                        "once the lock clears the unrequested draw ends by a real slot switch, no arrow, phase=" + age
                                + " fired=" + fired + " using=" + f.p.isUsingItem() + " main=" + f.p.getMainHandItem());
                if (age == 2) ctx.assertTrue(InventoryInput.inventoryOpen(f.p), "real player inventory opened");
            } else if (fired == 1) {
                ctx.assertTrue(f.p.getInventory().getItem(9).getCount() == 7, "only the subsequent unmanaged shot consumed an arrow");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_army_edit_inputs", structure = "fakesoldiers-gametest:arena", maxTicks = 220)
    public void independentSquadPermissionsGateRealMiningAndPlacement(GameTestHelper ctx) {
        checkBlockInputs(ctx, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_boss_edit_inputs", structure = "fakesoldiers-gametest:arena", maxTicks = 220)
    public void activeBossRulesGateRealMiningAndPlacement(GameTestHelper ctx) {
        checkBlockInputs(ctx, true);
    }

    private static void checkBlockInputs(GameTestHelper ctx, boolean bossRules) {
        var server = ctx.getLevel().getServer();
        var army = bossRules ? LeaderArmy.nul() : LeaderArmy.of("gt_independent_edits");
        var saved = army.file.json();
        boolean digBefore = BossBlockRule.DIG.enabled, placeBefore = BossBlockRule.PLACE.enabled;
        java.util.function.BiConsumer<Boolean, Boolean> permissions = (dig, place) -> {
            if (bossRules) {
                BossBlockRule.DIG.enabled = dig;
                BossBlockRule.PLACE.enabled = place;
            } else {
                army.squadDig.put(1, dig);
                army.squadPlace.put(1, place);
            }
        };
        Runnable restore = () -> {
            if (bossRules) {
                io.github.noncontextual.playerecho.boss.BossSummons.remove("jamatop", server);
                BossBlockRule.DIG.enabled = digBefore;
                BossBlockRule.PLACE.enabled = placeBefore;
            }
            army.file.read(saved);
        };
        boolean[] placed = {false};
        fixture(ctx, bossRules ? "gt_i_boss_edit" : "gt_i_edit", bossRules ? army : null, f -> {
            try {
                f.target.discard();
                f.input.release(f.p);
                BlockPos wall = new BlockPos(10, 2, 12);
                BlockPos absolute = ctx.absolutePos(wall);
                if (f.tick == 0) {
                    if (bossRules) {
                        var result = BossFixtures.spawn(server, ctx.getLevel(), ctx.absoluteVec(new Vec3(20.5, 1, 20.5)), 0, null, null);
                        ctx.assertTrue(BossSummons.leads(army), "active boss leads the test Bot's army: " + result);
                        army.squadDig.put(1, true);
                        army.squadPlace.put(1, true);
                    }
                    if (!bossRules) army.members.put(f.p.getName().getString().toLowerCase(Locale.ROOT), 1);
                    if (bossRules) {
                        BossBlockRule.DIG.enabled = true;
                        BossBlockRule.PLACE.enabled = true;
                        army.squadPlace.put(1, false);
                        ctx.assertTrue(LeaderArmy.digAllowed(f.p) && !LeaderArmy.placeAllowed(f.p), "an open Boss rule still obeys the squad");
                        army.squadPlace.put(1, true);
                    }
                    permissions.accept(true, false);
                    f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
                    ctx.setBlock(wall, Blocks.STONE);
                    var grid = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(f.p, pos -> false, 64);
                    ctx.assertTrue(grid.blocks() == 0 && !grid.hasBlocks()
                            && grid.breakTicks(absolute.getX(), absolute.getY(), absolute.getZ()) < Integer.MAX_VALUE,
                            "dig-only navigation must allow mining but expose no placement budget");
                }
                if (f.tick <= 7) {
                    BotInput.holdAttack(f.p); f.head();
                    if (f.tick == 7) ctx.assertTrue(ctx.getBlockState(wall).isAir(), "dig-only must physically break stone through vanilla inputs");
                } else if (f.tick <= 14) {
                    if (f.tick == 8) f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE, 3));
                    f.p.setXRot(60); BotInput.useOnBlock(f.p); f.head();
                    ctx.assertTrue(f.p.getMainHandItem().getCount() == 3, "dig-only must not place even through a direct right-click");
                } else if (f.tick <= 20) {
                    if (f.tick == 15) permissions.accept(false, true);
                    f.p.setXRot(60);
                    if (!placed[0]) BotInput.useOnBlock(f.p);
                    f.head();
                    placed[0] |= f.p.getMainHandItem().getCount() < 3;
                    if (f.tick == 20) ctx.assertTrue(placed[0], "place-only must physically place and consume a carried block");
                } else if (f.tick <= 29) {
                    if (f.tick == 21) {
                        f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
                        ctx.setBlock(wall, Blocks.STONE);
                        if (bossRules) ctx.assertTrue(NullArmy.unitOf(f.p) != null && LeaderArmy.ofUnit(NullArmy.unitOf(f.p)) == army
                                && army.squadOf(f.p.getName().getString().toLowerCase(Locale.ROOT)) == 1, "the Boss soldier is still in squad 1 after roster maintenance");
                        var grid = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(f.p, pos -> false, 64);
                        ctx.assertTrue(grid.blocks() == 64 && grid.hasBlocks()
                                && grid.breakTicks(absolute.getX(), absolute.getY(), absolute.getZ()) == Integer.MAX_VALUE,
                                "place-only navigation must preserve placement budget but reject mining");
                    }
                    BotInput.holdAttack(f.p); f.head();
                    ctx.assertTrue(ctx.getBlockState(wall).is(Blocks.STONE) && !f.input.mining.breaking(), "place-only must never start vanilla mining");
                } else if (f.tick <= 35) {
                    permissions.accept(true, true);
                    BotInput.holdAttack(f.p); f.head();
                    // Vanilla consumes the previous break's five cooldown updates only while attack is held.
                    if (f.tick == 35) ctx.assertTrue(f.input.mining.breaking() && ctx.getBlockState(wall).is(Blocks.STONE),
                            "enabling digging must begin real progress after the existing vanilla cooldown");
                } else if (f.tick == 36) {
                    permissions.accept(false, true);
                    BotInput.holdAttack(f.p); f.head();
                    ctx.assertTrue(!f.input.mining.breaking() && ctx.getBlockState(wall).is(Blocks.STONE), "revocation must abort an already held mining input");
                } else if (f.tick <= 43) {
                    permissions.accept(false, false);
                    if (f.tick == 37) f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE, 3));
                    BotInput.holdAttack(f.p); BotInput.useOnBlock(f.p); f.head();
                    ctx.assertTrue(!f.input.mining.breaking() && ctx.getBlockState(wall).is(Blocks.STONE)
                            && f.p.getMainHandItem().getCount() == 3, "both-disabled must retain the wall and placement stock");
                } else {
                    restore.run(); f.done();
                }
            } catch (RuntimeException | Error failure) { restore.run(); throw failure; }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_keys", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void keyboard_packets(GameTestHelper ctx) {
        fixture(ctx, "gt_i_keys", f -> {
            if (f.tick > 6) return;
            f.input.release(f.p);
            f.input.forward = 1;
            f.input.sprint = true;
            if (f.tick == 0) f.p.getFoodData().setFoodLevel(6);
            if (f.tick == 1) f.p.getFoodData().setFoodLevel(7);
            if (f.tick == 2) f.input.sprint = false;
            if (f.tick == 3) f.input.forward = 0;
            if (f.tick == 4) f.p.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.BLINDNESS, 40));
            if (f.tick == 5) {
                f.p.removeAllEffects();
                f.input.sneak = true;
                f.input.jump = true;
                f.input.sprint = false;
            }
            if (f.tick == 6) {
                f.input.forward = 0;
                f.input.sprint = false;
            }
            f.head();
            if (f.tick <= 4) ctx.assertTrue(f.input.sprinting.client() == (f.tick == 1 || f.tick == 2), "sprint rules tick=" + f.tick);
            if (f.tick == 5) ctx.assertTrue(f.p.isShiftKeyDown() && f.p.getLastClientInput().jump(), "PlayerInput sneak/jump missing");
            if (f.tick == 6) {
                ctx.assertTrue(!f.p.isShiftKeyDown() && !f.p.getLastClientInput().jump(), "released input stuck");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_inventory", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void inventory_and_hotbar_packets(GameTestHelper ctx) {
        fixture(ctx, "gt_i_inv", f -> {
            f.input.release(f.p);
            if (f.tick == 0) {
                f.p.getInventory().setItem(2, new ItemStack(Items.DIAMOND_CHESTPLATE));
                BotInput.hold(f.p, 2);
                InventoryInput.openInventory(f.p);
                BotInput.dropSelected(f.p, true);
                f.head();
                ctx.assertTrue(f.p.getInventory().getSelectedSlot() == 2 && !f.p.getMainHandItem().isEmpty(), "opening order allowed Q / lost hotbar");
            } else if (f.tick == 1) {
                InventoryInput.clickSlot(f.p, 38, 0, net.minecraft.world.inventory.ClickType.PICKUP);
                f.head();
                ctx.assertTrue(f.p.containerMenu.getCarried().is(Items.DIAMOND_CHESTPLATE), "ClickSlot failed pickup");
            } else if (f.tick == 2) {
                InventoryInput.clickSlot(f.p, 6, 0, net.minecraft.world.inventory.ClickType.PICKUP);
                InventoryInput.closeInventory(f.p);
                f.head();
                ctx.assertTrue(f.p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE), "ClickSlot failed armor equip");
                ctx.assertTrue(f.p.containerMenu.getCarried().isEmpty(), "close retained cursor");
            } else if (f.tick == 3) {
                f.p.getInventory().setItem(3, new ItemStack(Items.COBBLESTONE, 3));
                BotInput.hold(f.p, 3);
                f.input.swap = true;
                f.head();
                ctx.assertTrue(f.p.getOffhandItem().getCount() == 3 && f.p.getMainHandItem().isEmpty(), "F failed");
            } else if (f.tick == 4) {
                f.input.swap = true;
                BotInput.dropSelected(f.p, false);
                f.head();
                ctx.assertTrue(f.p.getMainHandItem().getCount() == 2 && f.p.getOffhandItem().isEmpty(), "Q / F order failed");
            } else if (f.tick == 5) {
                BotInput.dropSelected(f.p, true);
                f.head();
                ctx.assertTrue(f.p.getMainHandItem().isEmpty(), "Ctrl Q failed");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_attack", structure = "fakesoldiers-gametest:arena", maxTicks = 165)
    public void attack_hit_and_miss_lock(GameTestHelper ctx) {
        fixture(ctx, "gt_i_attack", f -> {
            f.input.release(f.p);
            if (f.tick == 0) {
                f.target.discard();
                Husk near = f.target(2, 0);
                BotInput.hold(f.p, 1);
                BotInput.attack(f.p);
                f.head();
                ctx.assertTrue(near.getHealth() < 100 && f.input.report.swung, "attack entity handler did no damage");
                near.discard();
            } else if (f.tick == 1) {
                // Horizontal ray misses; the arena has a ceiling within the upward interaction range.
                BotInput.attack(f.p);
                BotInput.holdAttack(f.p);
                f.head();
                ctx.assertTrue(missLock(f.input) == 9 && f.input.report.swung, "miss did not lock for ten input passes");
            } else if (f.tick >= 2 && f.tick <= 10) {
                BotInput.attack(f.p);
                BotInput.holdAttack(f.p);
                f.head();
                ctx.assertTrue(!f.input.report.swung && missLock(f.input) == 10 - f.tick, "held attack bypassed miss lock tick=" + f.tick + " lock=" + missLock(f.input) + " swung=" + f.input.report.swung);
            } else if (f.tick == 11) {
                BotInput.attack(f.p);
                f.head();
                ctx.assertTrue(f.input.report.swung && missLock(f.input) == 0, "miss lock did not expire / release");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_place", structure = "fakesoldiers-gametest:arena", maxTicks = 155)
    public void place_and_bucket_packets(GameTestHelper ctx) {
        fixture(ctx, "gt_i_place", f -> {
            if (f.tick > 2) return;
            f.target.discard();
            f.input.release(f.p);
            f.p.setXRot(60);
            if (f.tick == 0) {
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE, 2));
                BotInput.useOnBlock(f.p);
                f.head();
                ctx.assertTrue(f.p.getMainHandItem().getCount() == 1, "place block did not consume one block, hit=" + Sight.crosshair(f.p) + " stack=" + f.p.getMainHandItem());
            } else if (f.tick == 1) {
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WATER_BUCKET));
                var waterHit = (net.minecraft.world.phys.BlockHitResult) f.p.pick(f.p.blockInteractionRange(), 1, false);
                BlockPos waterAt = waterHit.getBlockPos().relative(waterHit.getDirection());
                BotInput.use(f.p);
                f.head();
                ctx.assertTrue(f.p.getMainHandItem().is(Items.BUCKET), "water bucket did not empty");
                ctx.assertTrue(ctx.getLevel().getBlockState(waterAt).is(Blocks.WATER), "water was not placed at hit");
                f.done();
            }
        });
    }

    @GameTest(environment="fakesoldiers-gametest:input_pack_background_ownership",structure="fakesoldiers-gametest:arena",maxTicks=240)
    public void backgroundReservesDoNotCycleTheOccupiedFlexSlotButExplicitNeedsStillSwap(GameTestHelper ctx){
        // 原 phase 0/1（Backpack 后台把烟花补进快捷栏、风弹 / 珍珠不挤掉它）随 §9 第 15 条「补货只归 Loadout」删掉（fix-designs R4-5），从方块需要开始
        int[] phase={2},since={0};
        fixture(ctx,"gt_i_pack_owner",f->{
            f.target.discard();f.input.release(f.p);
            if(f.tick==0){
                f.p.getInventory().clearContent();
                for(int i=0;i<9;i++)f.p.getInventory().setItem(i,new ItemStack(Items.STICK));
                f.p.getInventory().setItem(NullKits.BLOCK_SLOT,new ItemStack(Items.END_STONE,64));
                f.p.getInventory().setItem(9,new ItemStack(Items.FIREWORK_ROCKET,32));
                f.p.getInventory().setItem(10,new ItemStack(Items.WIND_CHARGE,32));
                f.p.getInventory().setItem(11,new ItemStack(Items.ENDER_PEARL,16));
                f.p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND,new ItemStack(Items.TOTEM_OF_UNDYING));
                f.p.setHealth(20);f.p.getFoodData().setFoodLevel(20);HostFetch.forget(f.p.getUUID());
                // 取物目标格不换下选中格（LoadoutPlan.target）：钉住选中 0 号，phase 4 的落格才确定是 8
                BotInput.selectSlot(f.p,0);
            }
            int now=ctx.getLevel().getServer().getTickCount();var bag=HostFetch.of(f.p);bag.observe(f.p);
            if(phase[0]==2||phase[0]==3)bag.want(ItemCaps::block,"blocks",now);
            if(phase[0]==4)bag.want(ItemCaps::pearl,"pearl",now);
            bag.tick(now);f.head();
            boolean settled=!bag.busy()&&!InventoryInput.inventoryOpen(f.p);
            if(phase[0]==2&&settled&&BotInput.hotbar(f.p,ItemCaps::block)>=0){phase[0]=3;since[0]=f.tick;}
            if(phase[0]==3){
                ctx.assertTrue(BotInput.hotbar(f.p,ItemCaps::block)>=0,"background reserves must yield while real block demand keeps the flex slot in use");
                if(f.tick-since[0]>=20)phase[0]=4;
            }
            if(phase[0]==4&&settled&&BotInput.hotbar(f.p,ItemCaps::pearl)>=0){
                // hotbar_v2 §2：取物的目标格由 LoadoutPlan.target 给（快捷栏满时最右一格不是保命物、不是选中格的，这里是 8 号的木棍），不再固定换进 flex 方块格
                ctx.assertTrue(f.p.getInventory().getItem(8).is(Items.ENDER_PEARL)&&ItemCaps.block(f.p.getInventory().getItem(NullKits.BLOCK_SLOT)),
                        "an explicit need must still work with a full hotbar, landing on the LoadoutPlan.target slot and leaving the blocks");
                f.done();return;
            }
            ctx.assertTrue(f.tick<110,"native background/blocks/explicit-item ownership sequence must complete, phase="+phase[0]+" "+bag.debug());
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_mining_best", structure = "fakesoldiers-gametest:arena", maxTicks = 220)
    public void mining_fetches_best_pack_tool_and_breaks_normally(GameTestHelper ctx) {
        fixture(ctx, "gt_i_minebest", f -> {
            f.target.discard();
            f.input.release(f.p);
            BlockPos pos = new BlockPos(10, 2, 12);
            if (f.tick == 0) {
                f.p.getInventory().clearContent();
                f.p.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
                f.p.getInventory().setItem(9, new ItemStack(Items.DIAMOND_PICKAXE));
                ItemStack fast = new ItemStack(Items.NETHERITE_PICKAXE);
                fast.enchant(ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.EFFICIENCY), 5);
                f.p.getInventory().setItem(20, fast);
                BotInput.selectSlot(f.p, 0);
                HostFetch.forget(f.p.getUUID());
                ctx.setBlock(pos, Blocks.STONE);
            }
            int now = ctx.getLevel().getServer().getTickCount();
            HostFetch.of(f.p).observe(f.p);
            MiningInput.selectTool(f.p, Blocks.STONE.defaultBlockState(), now);
            HostFetch.of(f.p).tick(now);
            BotInput.face(f.p, Vec3.atCenterOf(ctx.absolutePos(pos)));
            if (!BotInput.attackLocked(f.p)) BotInput.holdAttack(f.p);
            f.head();
            ctx.assertTrue(f.p.getInventory().getItem(9).is(Items.DIAMOND_PICKAXE), "fetched first improvement instead of best tool");
            if (ctx.getBlockState(pos).isAir()) {
                ctx.assertTrue(f.p.getMainHandItem().is(Items.NETHERITE_PICKAXE), "block broken without selected best tool");
                ctx.assertTrue(f.p.getMainHandItem().getDamageValue() > 0, "mining bypassed tool durability");
                f.done();
            } else if (f.tick > 70) throw ctx.assertionException(net.minecraft.network.chat.Component.literal("best-tool mining did not finish: " + HostFetch.of(f.p).debug()));
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_mining_keep", structure = "fakesoldiers-gametest:arena", maxTicks = 190)
    public void mining_keeps_tool_when_fetch_cost_exceeds_gain(GameTestHelper ctx) {
        fixture(ctx, "gt_i_minekeep", f -> {
            f.target.discard();
            f.input.release(f.p);
            if (f.tick == 0) {
                f.p.getInventory().clearContent();
                var ench = ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.EFFICIENCY);
                ItemStack held = new ItemStack(Items.DIAMOND_PICKAXE), pack = new ItemStack(Items.NETHERITE_PICKAXE);
                held.enchant(ench, 4); pack.enchant(ench, 5);
                f.p.getInventory().setItem(0, held); f.p.getInventory().setItem(20, pack);
                BotInput.selectSlot(f.p, 0);
                HostFetch.forget(f.p.getUUID());
            }
            int now = ctx.getLevel().getServer().getTickCount();
            HostFetch.of(f.p).observe(f.p);
            MiningInput.selectTool(f.p, Blocks.STONE.defaultBlockState(), now);
            HostFetch.of(f.p).tick(now);
            f.head();
            ctx.assertTrue(HostFetch.of(f.p).openedAt < 0 && f.p.getInventory().getItem(20).is(Items.NETHERITE_PICKAXE), "unnecessary inventory fetch");
            if (f.tick == 12) f.done();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_break", structure = "fakesoldiers-gametest:arena", maxTicks = 180)
    public void block_break_progress_and_abort(GameTestHelper ctx) {
        fixture(ctx, "gt_i_break", f -> {
            f.target.discard();
            BlockPos pos = new BlockPos(10, 2, 12);
            f.input.release(f.p);
            if (f.tick == 0) {
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
                ctx.setBlock(pos, Blocks.STONE);
                BotInput.holdAttack(f.p);
                f.head();
                ctx.assertTrue(f.input.mining.breaking() && !ctx.getBlockState(pos).isAir(), "START did not start mining");
            } else if (f.tick == 1) {
                f.head();
                ctx.assertTrue(!f.input.mining.breaking() && !ctx.getBlockState(pos).isAir(), "release did not ABORT");
            } else if (f.tick >= 2 && f.tick <= 8) {
                BotInput.holdAttack(f.p);
                f.head();
                if (f.tick == 8) {
                    ctx.assertTrue(ctx.getBlockState(pos).isAir() && f.input.mining.cooldown() == 5, "wrong break time / five tick delay");
                    ctx.setBlock(pos, Blocks.STONE);
                } else ctx.assertTrue(!ctx.getBlockState(pos).isAir(), "block broke before full client progress");
            } else if (f.tick >= 9 && f.tick <= 13) {
                BotInput.holdAttack(f.p);
                f.head();
                ctx.assertTrue(!f.input.mining.breaking() && f.input.mining.cooldown() == 13 - f.tick,
                        "five held updates must remain delayed tick=" + f.tick);
            } else if (f.tick == 14) {
                BotInput.holdAttack(f.p);
                f.head();
                ctx.assertTrue(f.input.mining.breaking(), "mining did not resume after cooldown");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_shield", structure = "fakesoldiers-gametest:arena", maxTicks = 170)
    public void use_shield(GameTestHelper ctx) { useFixture(ctx, "shield", Items.SHIELD, false); }

    @GameTest(environment = "fakesoldiers-gametest:input_eat", structure = "fakesoldiers-gametest:arena", maxTicks = 170)
    public void use_eat(GameTestHelper ctx) { useFixture(ctx, "eat", Items.GOLDEN_APPLE, false); }

    @GameTest(environment = "fakesoldiers-gametest:input_bow", structure = "fakesoldiers-gametest:arena", maxTicks = 170)
    public void use_bow(GameTestHelper ctx) { useFixture(ctx, "bow", Items.BOW, false); }

    @GameTest(environment = "fakesoldiers-gametest:input_crossbow", structure = "fakesoldiers-gametest:arena", maxTicks = 170)
    public void use_crossbow(GameTestHelper ctx) { useFixture(ctx, "crossbow", Items.CROSSBOW, false); }

    @GameTest(environment = "fakesoldiers-gametest:input_pearl", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void use_pearl(GameTestHelper ctx) { useFixture(ctx, "pearl", Items.ENDER_PEARL, true); }

    @GameTest(environment = "fakesoldiers-gametest:input_wind", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void use_wind_charge(GameTestHelper ctx) { useFixture(ctx, "wind", Items.WIND_CHARGE, true); }

    @GameTest(environment = "fakesoldiers-gametest:input_firework", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void use_firework(GameTestHelper ctx) { useFixture(ctx, "firework", Items.FIREWORK_ROCKET, true); }

    @GameTest(environment = "fakesoldiers-gametest:input_repeat", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void held_use_repeats_four_ticks(GameTestHelper ctx) {
        fixture(ctx, "gt_i_repeat", f -> {
            f.target.discard();
            f.input.release(f.p);
            if (f.tick == 0) {
                ctx.setBlock(new BlockPos(10, 2, 12), Blocks.NOTE_BLOCK);
                f.p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
            BotInput.holdUse(f.p);
            f.head();
            int expected = f.tick / 4 + 1;
            ctx.assertTrue(ctx.getBlockState(new BlockPos(10, 2, 12)).getValue(net.minecraft.world.level.block.NoteBlock.NOTE) == expected,
                    "held use repeat interval tick=" + f.tick);
            if (f.tick == 8) f.done();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_entity", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void entity_and_offhand_fallthrough(GameTestHelper ctx) {
        net.minecraft.world.entity.decoration.ArmorStand[] stand = {null};
        fixture(ctx, "gt_i_entity", f -> {
            f.input.release(f.p);
            f.target.discard();
            if (f.tick == 0) {
                stand[0] = ctx.spawn(EntityType.ARMOR_STAND, new Vec3(10.5, 1, 12.5));
                stand[0].setNoGravity(true);
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_CHESTPLATE));
                f.p.setXRot(15);
                BotInput.use(f.p);
                f.head();
                ctx.assertTrue(stand[0].getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE), "interactAt did not equip stand");
                ctx.assertTrue(f.p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty(), "entity use fell through to own armor");
                stand[0].discard();
            } else if (f.tick == 1) {
                var sheep = ctx.spawn(EntityType.SHEEP, new Vec3(10.5, 1, 12.5));
                sheep.setNoAi(true);
                sheep.setNoGravity(true);
                f.p.setXRot(25);
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.RED_DYE, 2));
                BotInput.use(f.p);
                f.head();
                ctx.assertTrue(sheep.getColor() == net.minecraft.world.item.DyeColor.RED && f.p.getMainHandItem().getCount() == 1, "interactAt -> interact fallthrough failed");
                sheep.discard();
            } else if (f.tick == 2) {
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
                f.p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                BotInput.use(f.p);
                f.head();
                ctx.assertTrue(f.p.isUsingItem() && f.p.getUsedItemHand() == InteractionHand.OFF_HAND, "main PASS did not fall through to offhand");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_motion_keys", structure = "fakesoldiers-gametest:arena", maxTicks = 180)
    public void jump_cooldown_and_elytra_edge(GameTestHelper ctx) {
        fixture(ctx, "gt_i_motion", f -> {
            f.input.release(f.p);
            f.target.discard();
            if (f.tick <= 10) {
                f.freeMotion = true;
                if (f.tick > 0) {
                    ctx.assertTrue(BrainProbe.legacyOf(f.p, "noJumpDelay", Integer.class) == 11 - f.tick, "natural jump cooldown tick=" + f.tick + " value=" + BrainProbe.legacyOf(f.p, "noJumpDelay", Integer.class));
                }
                f.p.setOnGround(true);
                f.p.setDeltaMovement(Vec3.ZERO);
                f.input.jump = true; // only the natural playerTick consumes this input
            } else if (f.tick == 11) {
                f.freeMotion = false;
                f.head(); // release edge before airborne press
            } else if (f.tick == 12) {
                f.p.setOnGround(false);
                f.p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                f.p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
                f.input.jump = true;
                f.head();
                ctx.assertTrue(f.p.isFallFlying(), "airborne jump did not send START_FALL_FLYING");
            } else if (f.tick == 13) {
                f.p.stopFallFlying(); // server correction while space remains down must not cause another start
                f.p.setOnGround(false);
                f.input.jump = true;
                f.head();
                ctx.assertTrue(!f.p.isFallFlying(), "held space restarted elytra without edge");
            } else if (f.tick == 14) {
                f.head();
            } else if (f.tick == 15) {
                f.p.setOnGround(false);
                f.p.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.LEVITATION, 20));
                f.input.jump = true;
                f.head();
                ctx.assertTrue(!f.p.isFallFlying(), "levitation allowed elytra start");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_sprint", structure = "fakesoldiers-gametest:arena", maxTicks = 165)
    public void sprint_collision_use_and_sneak(GameTestHelper ctx) {
        fixture(ctx, "gt_i_sprint", f -> {
            f.input.release(f.p);
            f.target.discard();
            f.input.forward = 1;
            f.input.sprint = true;
            if (f.tick == 0) {
                f.head();
                ctx.assertTrue(f.input.sprinting.client() && f.p.isSprinting(), "START_SPRINTING missing");
            } else if (f.tick == 1) {
                f.p.horizontalCollision = true;
                f.p.minorHorizontalCollision = false;
                f.head();
                ctx.assertTrue(!f.input.sprinting.client() && !f.p.isSprinting(), "collision did not stop sprint");
            } else if (f.tick == 2) {
                f.p.horizontalCollision = false;
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHIELD));
                BotInput.use(f.p);
                f.head();
                ctx.assertTrue(!f.input.sprinting.client(), "shield allowed starting sprint");
                ctx.assertTrue(Math.abs(f.p.zza - 0.2f) < 0.0001, "item use slowdown was not applied");
            } else if (f.tick == 3) {
                // Hotbar selection precedes the using-item branch; same-tick attack is now available.
                BotInput.hold(f.p, 1);
                BotInput.attack(f.p);
                f.head();
                ctx.assertTrue(!f.p.isUsingItem() && f.input.report.swung, "hotbar did not release shield before attack");
            } else if (f.tick == 4 || f.tick == 5) {
                f.input.sprint = false;
                f.input.sneak = true;
                f.head();
                if (f.tick == 5) {
                    ctx.assertTrue(f.p.isShiftKeyDown() && f.p.zza < 0.31, "sneak slowdown missing");
                    f.done();
                }
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_reject", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void inventory_handler_rejections(GameTestHelper ctx) {
        fixture(ctx, "gt_i_reject", f -> {
            f.input.release(f.p);
            if (f.tick != 0) return;
            f.p.getInventory().setItem(2, new ItemStack(Items.COBBLESTONE, 3));
            var screen = f.p.containerMenu;
            var changes = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<net.minecraft.network.HashedStack>();
            f.p.connection.handleContainerClick(new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(screen.containerId + 1,
                    screen.getStateId(), (short) 38, (byte) 0, net.minecraft.world.inventory.ClickType.PICKUP, changes, net.minecraft.network.HashedStack.EMPTY));
            ctx.assertTrue(f.p.getInventory().getItem(2).getCount() == 3 && screen.getCarried().isEmpty(), "wrong syncId mutated inventory");
            // A stale revision is accepted and fully resynchronized by vanilla, not rejected.
            f.p.connection.handleContainerClick(new net.minecraft.network.protocol.game.ServerboundContainerClickPacket(screen.containerId,
                    screen.getStateId() - 1, (short) 38, (byte) 0, net.minecraft.world.inventory.ClickType.PICKUP, changes, net.minecraft.network.HashedStack.EMPTY));
            ctx.assertTrue(f.p.getInventory().getItem(2).isEmpty() && screen.getCarried().getCount() == 3, "stale revision did not follow vanilla reconciliation");
            f.done();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_container", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void container_screen_clicks(GameTestHelper ctx) {
        fixture(ctx, "gt_i_container", f -> {
            f.input.release(f.p);
            if (f.tick == 0) {
                f.p.openMenu(new net.minecraft.world.SimpleMenuProvider(
                        (id, inventory, player) -> net.minecraft.world.inventory.ChestMenu.threeRows(id, inventory),
                        net.minecraft.network.chat.Component.literal("Input test")));
                f.p.containerMenu.getSlot(0).setByPlayer(new ItemStack(Items.COBBLESTONE, 3));
                InventoryInput.openInventory(f.p);
                f.head();
            } else if (f.tick == 1) {
                InventoryInput.clickSlot(f.p, 0, 0, net.minecraft.world.inventory.ClickType.QUICK_MOVE);
                f.head();
                ctx.assertTrue(f.p.containerMenu.getSlot(0).getItem().isEmpty() && f.p.getInventory().countItem(Items.COBBLESTONE) == 3,
                        "container QUICK_MOVE did not traverse ClickSlot");
                InventoryInput.closeInventory(f.p);
            } else if (f.tick == 2) {
                f.head();
                ctx.assertTrue(f.p.containerMenu == f.p.inventoryMenu, "CloseHandledScreen did not close container");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_shulker", structure = "fakesoldiers-gametest:arena", maxTicks = 180)
    public void physical_shulker_clicks_use_native_packets(GameTestHelper ctx) { shulkerClicks(ctx, 0); }

    @GameTest(environment = "fakesoldiers-gametest:input_shulker_reject", structure = "fakesoldiers-gametest:arena", maxTicks = 180)
    public void physical_shulker_rejects_nested_boxes_and_keeps_components(GameTestHelper ctx) { shulkerClicks(ctx, 1); }

    @GameTest(environment = "fakesoldiers-gametest:input_shulker_cursor", structure = "fakesoldiers-gametest:arena", maxTicks = 180)
    public void physical_shulker_close_drops_a_full_inventory_cursor_once(GameTestHelper ctx) { shulkerClicks(ctx, 2); }

    @GameTest(environment = "fakesoldiers-gametest:input_shulker_replaced", structure = "fakesoldiers-gametest:arena", maxTicks = 180)
    public void replaced_container_discards_old_clicks_and_close_requests(GameTestHelper ctx) {
        BlockPos pos = new BlockPos(10, 1, 12);
        fixture(ctx, "gt_i_menu_swap", f -> {
            f.target.discard(); f.input.release(f.p);
            if (f.tick == 0) {
                ctx.setBlock(pos, Blocks.BLUE_SHULKER_BOX);
                var box = (net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity) ctx.getLevel().getBlockEntity(ctx.absolutePos(pos)); box.setItem(0, new ItemStack(Items.EMERALD, 7));
                f.p.getInventory().clearContent(); f.p.getInventory().setItem(9, new ItemStack(Items.GOLDEN_APPLE));
                f.p.setXRot(30); BotInput.useOnBlock(f.p); f.head();
                ctx.assertTrue(f.p.containerMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu, "must really open the initial world menu");
            } else if (f.tick == 1) {
                var bag = HostFetch.of(f.p); bag.observe(f.p);
                ctx.assertTrue(bag.want(ItemCaps::apple, "apple", f.p.level().getServer().getTickCount()) < 0 && !bag.busy(),
                        "player inventory restocking must not start while a world container owns the screen");
                InventoryInput.clickSlot(f.p, 0, 0, net.minecraft.world.inventory.ClickType.QUICK_MOVE); InventoryInput.closeInventory(f.p);
                f.p.openMenu(new net.minecraft.world.SimpleMenuProvider(
                        (id, inventory, player) -> net.minecraft.world.inventory.ChestMenu.threeRows(id, inventory), net.minecraft.network.chat.Component.literal("Replacement")));
                var replacement = f.p.containerMenu; replacement.getSlot(0).setByPlayer(new ItemStack(Items.DIAMOND, 11));
                f.head();
                ctx.assertTrue(f.p.containerMenu == replacement && replacement.getSlot(0).getItem().getCount() == 11 && f.p.getInventory().countItem(Items.DIAMOND) == 0,
                        "the old menu's queued click and close must not target its replacement");
                InventoryInput.clickSlot(f.p, 0, 0, net.minecraft.world.inventory.ClickType.QUICK_MOVE);
            } else if (f.tick == 2) {
                f.head(); ctx.assertTrue(f.p.getInventory().countItem(Items.DIAMOND) == 11, "a new explicit click must act on the new menu");
                InventoryInput.closeInventory(f.p);
            } else if (f.tick == 3) {
                f.head(); var box = (net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity) ctx.getLevel().getBlockEntity(ctx.absolutePos(pos));
                ctx.assertTrue(f.p.containerMenu == f.p.inventoryMenu && box.getItem(0).getCount() == 7 && f.p.getInventory().countItem(Items.EMERALD) == 0,
                        "closing the new menu must leave the original box contents untouched");
                ctx.setBlock(pos, Blocks.AIR); f.done();
            }
        });
    }

    private static void shulkerClicks(GameTestHelper ctx, int mode) {
        BlockPos pos = new BlockPos(10, 1, 12);
        fixture(ctx, "gt_i_shulker_" + mode, f -> {
            f.target.discard(); f.input.release(f.p);
            if (f.tick == 0) {
                ctx.setBlock(pos, Blocks.BLUE_SHULKER_BOX);
                var box = (net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity) ctx.getLevel().getBlockEntity(ctx.absolutePos(pos));
                var item = new ItemStack(Items.EMERALD, 7);
                item.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("原样补给").withStyle(st -> st.withItalic(false)));
                box.setItem(0, item);
                f.p.getInventory().clearContent();
                if (mode == 1) f.p.getInventory().setItem(2, new ItemStack(Items.RED_SHULKER_BOX));
                if (mode == 2) for (int i = 0; i < 36; i++) f.p.getInventory().setItem(i, new ItemStack(Items.COBBLESTONE, 64));
                f.p.setXRot(30); BotInput.useOnBlock(f.p); f.head();
                ctx.assertTrue(f.p.containerMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu && InventoryInput.inventoryOpen(f.p), "native block interaction must open and expose the physical shulker, hit=" + Sight.crosshair(f.p));
            } else if (f.tick == 1) {
                if (mode == 1) {
                    io.github.noncontextual.playerecho.brain.mech.ClientInventory.click(f.p, 0, 2, net.minecraft.world.inventory.ClickType.SWAP);
                    ctx.assertTrue(f.p.getInventory().getItem(2).is(Items.RED_SHULKER_BOX) && f.p.containerMenu.getSlot(0).getItem().getCount() == 7,
                            "a shulker slot must not accept a nested box in exchange for its contents");
                }
                InventoryInput.clickSlot(f.p, 0, 0, mode == 0 ? net.minecraft.world.inventory.ClickType.QUICK_MOVE : net.minecraft.world.inventory.ClickType.PICKUP);
                f.input.forward = 1; f.input.jump = true; f.input.select = 4; f.head();
                ctx.assertTrue(f.p.getInventory().getSelectedSlot() == 0 && !f.p.getLastClientInput().forward() && !f.p.getLastClientInput().jump(), "a physical container must suppress ordinary movement and hotbar keys");
                ctx.assertTrue(f.p.containerMenu.getSlot(0).getItem().isEmpty(), "a native shulker click must actually take the stored stack");
                var item = mode == 0 ? f.p.getInventory().getItem(8) : f.p.containerMenu.getCarried();
                if (mode == 0) item = Kits.snapshotAll(f.p).stream().filter(it -> it.is(Items.EMERALD)).findFirst().orElseThrow();
                ctx.assertTrue(item.is(Items.EMERALD) && item.getCount() == 7 && item.get(DataComponents.CUSTOM_NAME).getString().equals("原样补给"), "real transfer must retain the exact item count and components");
                InventoryInput.closeInventory(f.p);
            } else if (f.tick == 2) {
                f.head();
                ctx.assertTrue(f.p.containerMenu == f.p.inventoryMenu && !InventoryInput.inventoryOpen(f.p), "native close packet must return from the physical container");
                var box = (net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity) ctx.getLevel().getBlockEntity(ctx.absolutePos(pos));
                ctx.assertTrue(box.getItem(0).isEmpty(), "the actual block entity must have consumed its stack once");
                if (mode == 2) {
                    var drops = ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, f.p.getBoundingBox().inflate(8), e -> e.getItem().is(Items.EMERALD));
                    ctx.assertTrue(drops.stream().mapToInt(e -> e.getItem().getCount()).sum() == 7 && f.p.getInventory().countItem(Items.EMERALD) == 0,
                            "a full-inventory cursor must drop exactly once, never from the detached prediction inventory");
                    drops.forEach(net.minecraft.world.entity.Entity::discard);
                } else ctx.assertTrue(f.p.getInventory().countItem(Items.EMERALD) == 7, "closing must preserve exactly one transferred stack");
                ctx.setBlock(pos, Blocks.AIR); f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_swim", structure = "fakesoldiers-gametest:arena", maxTicks = 165)
    public void swim_sprint_and_descend(GameTestHelper ctx) {
        fixture(ctx, "gt_i_swim", f -> {
            f.input.release(f.p);
            f.target.discard();
            if (f.tick == 0) {
                for (int x = 7; x <= 10; x++) for (int z = 11; z <= 14; z++) for (int y = 1; y <= 3; y++)
                    ctx.setBlock(new BlockPos(x, y, z), Blocks.WATER);
                f.head();
            } else if (f.tick == 1 || f.tick == 2) {
                f.input.forward = 1;
                f.input.sprint = true;
                f.p.setSwimming(true);
                f.head();
                if (f.tick == 2) ctx.assertTrue(f.input.sprinting.client() && f.p.isSprinting(), "underwater sprint did not start");
            } else if (f.tick == 3) {
                f.p.setSwimming(true);
                f.p.setOnGround(false);
                f.input.sneak = true;
                f.head();
                ctx.assertTrue(f.input.sprinting.client(), "swim sneak unexpectedly stopped sprint");
                ctx.assertTrue(f.p.getDeltaMovement().y < -0.039, "swim sneak did not apply client knockDownwards");
            } else if (f.tick == 4) {
                f.p.setSwimming(true);
                f.p.setOnGround(false);
                f.head();
                ctx.assertTrue(!f.input.sprinting.client(), "airborne swim without forward/sneak did not stop sprint");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_fluid_rescue", structure = "fakesoldiers-gametest:arena", maxTicks = 220)
    public void fluid_rescue_keys_during_combat(GameTestHelper ctx) {
        boolean[] recovered = {false}, movedWhileRising = {false}, hitWhileRising = {false}, startedInLava = {false};
        float[] previousHp = {100};
        fixture(ctx, "gt_i_fluid", LeaderArmy.of("gt_fluid_inputs"), f -> {
            f.input.release(f.p);
            if (f.tick == 0) {
                f.target.snapTo(ctx.absoluteVec(new Vec3(10.5, 1, 12.5)), 90, 0);
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.NETHERITE_SWORD));
                for (int x = 3; x <= 15; x++) for (int z = 8; z <= 17; z++)
                    if (x == 3 || x == 15 || z == 8 || z == 17)
                        for (int y = 1; y <= 3; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.GLASS);
                for (int x = 4; x <= 14; x++) for (int z = 9; z <= 16; z++) for (int y = 1; y <= 3; y++)
                    ctx.setBlock(new BlockPos(x, y, z), Blocks.WATER);
            } else if (f.tick >= 3 && f.tick < 53) {
                if (f.tick == 3) {
                    f.freeMotion = true;
                    f.p.setNoGravity(false);
                    f.p.setSwimming(true);
                    f.p.setAirSupply(0);
                }
                if (!f.p.isUnderWater() && f.p.getAirSupply() > 0) recovered[0] = true;
                var actual = f.p.getLastClientInput();
                if (f.p.isUnderWater() && actual.jump()) {
                    movedWhileRising[0] |= actual.forward() && f.p.getDeltaMovement().y > 0;
                    hitWhileRising[0] |= f.target.getHealth() < previousHp[0] && f.target.getLastHurtByMob() == f.p;
                }
                previousHp[0] = f.target.getHealth();
                BotInput.proposeFace(f.p, "combat", f.target.getBoundingBox().getCenter());
                float combatYaw = f.input.yaw, combatPitch = f.input.pitch;
                var swim = NullArmy.unitOf(f.p).nav().swim;
                swim.tier(3);
                var grid = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(f.p, at -> false, false);
                boolean drove = swim.drive(grid, f.p, f.p.position(), 0, Double.POSITIVE_INFINITY, f.p.level().getServer().getTickCount());
                if (f.tick == 3) {
                    ctx.assertTrue(drove && f.p.isUnderWater(), "swimming driver active under open water");
                    ctx.assertTrue(f.input.yaw == combatYaw && f.input.pitch == combatPitch, "surfacing must preserve the combat aim");
                }
                f.input.proposeMove("blastDefence", 1, 0);
                f.input.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.SPRINT, "blastDefence", true);
                f.input.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, "blastDefence", false);
                if (f.tick % 4 == 0) BotInput.attack(f.p);
            } else if (f.tick == 53) {
                ctx.assertTrue(recovered[0], "eyes must reach air and air must rise within 50 ticks");
                ctx.assertTrue(movedWhileRising[0] && hitWhileRising[0], "swim upward while moving and landing a real hit, moved=" +
                        movedWhileRising[0] + " hit=" + hitWhileRising[0]);
                Vec3 at = ctx.absoluteVec(new Vec3(20.5, 1, 12.5));
                ctx.setBlock(new BlockPos(20, 1, 12), Blocks.LAVA);
                for (int[] d : new int[][]{{1, 0}, {0, 1}, {0, -1}}) {
                    for (int y = 1; y <= 4; y++) ctx.setBlock(new BlockPos(20 + d[0], y, 12 + d[1]), Blocks.STONE);
                }
                ctx.assertTrue(f.p.teleportTo(ctx.getLevel(), at.x, at.y, at.z, java.util.Set.of(), -90, 0, false), "place the bot in shallow lava");
                f.p.setDeltaMovement(Vec3.ZERO);
                f.p.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 200, 0));
            } else if (f.tick > 53) {
                var lavaCell = ctx.getLevel().getBlockState(ctx.absolutePos(new BlockPos(20, 1, 12)));
                ctx.assertTrue(lavaCell.is(Blocks.LAVA), "fixture lava must stay liquid, got " + lavaCell);
                startedInLava[0] |= f.p.isInLava();
                f.input.proposeMove("webEscape", 0, 0);
                if (startedInLava[0] && !f.p.isInLava() && ctx.relativeVec(f.p.position()).x < 20) f.done();
                else ctx.assertTrue(f.tick < 113, "reach dry ground to the west within 60 ticks without a navigation call: pos=" +
                        ctx.relativeVec(f.p.position()) + " entered=" + startedInLava[0] + " inLava=" + f.p.isInLava() + " keys=" + f.p.getLastClientInput());
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_covered_air", structure = "fakesoldiers-gametest:arena", maxTicks = 220)
    public void covered_swimmer_finds_air_without_navigation(GameTestHelper ctx) {
        fixture(ctx, "gt_i_air_hole", LeaderArmy.of("gt_fluid_inputs"), f -> {
            f.input.release(f.p);
            if (f.tick == 0) {
                f.target.discard();
                for (int x = 3; x <= 15; x++) for (int z = 8; z <= 17; z++) {
                    boolean wall = x == 3 || x == 15 || z == 8 || z == 17;
                    for (int y = 1; y <= 3; y++) ctx.setBlock(new BlockPos(x, y, z), wall ? Blocks.STONE : Blocks.WATER);
                    if (x > 6 || z < 11 || z > 14) ctx.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
                }
            } else if (f.tick == 3) {
                f.freeMotion = true;
                f.p.setNoGravity(false);
                f.p.setAirSupply(100);
                NullArmy.unitOf(f.p).nav().swim.tier(0);
                ctx.assertTrue(f.p.isUnderWater(), "start submerged, facing east under the ceiling");
            } else if (f.tick > 3) {
                f.input.proposeLook("combat", true, -90, 0);
                if (!f.p.isUnderWater() && f.p.getAirSupply() > 105 && ctx.relativeVec(f.p.position()).x < 7) f.done();
                else ctx.assertTrue(f.tick < 133, "reach the west air hole and refill, pos=" + ctx.relativeVec(f.p.position()) +
                        " air=" + f.p.getAirSupply() + " keys=" + f.p.getLastClientInput());
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_cooldown", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void cooled_item_packet_and_offhand(GameTestHelper ctx) {
        fixture(ctx, "gt_i_cooldown", f -> {
            f.input.release(f.p);
            f.target.discard();
            if (f.tick == 0) {
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.ENDER_PEARL, 2));
                f.p.getCooldowns().addCooldown(f.p.getMainHandItem(), 20);
                BotInput.use(f.p);
                f.head();
                ctx.assertTrue(sequence(f.input) == 1 && f.p.getMainHandItem().getCount() == 2,
                        "client must send a sequenced use even while the item is cooling down");
            } else if (f.tick == 1) {
                f.p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.WIND_CHARGE, 2));
                BotInput.use(f.p);
                f.head();
                ctx.assertTrue(sequence(f.input) == 3 && f.p.getOffhandItem().getCount() == 1 && f.p.getMainHandItem().getCount() == 2,
                        "cooled main-hand PASS did not send main then offhand use packets");
                f.done();
            }
        });
    }

    private static int sequence(BotInput input) {
        return BrainProbe.legacyOf(input, "packets.sequence", Integer.class);
    }

    private static void useFixture(GameTestHelper ctx, String suffix, net.minecraft.world.item.Item item, boolean consumable) {
        fixture(ctx, "gt_i_" + suffix, f -> {
            f.target.discard();
            f.input.release(f.p);
            if (f.tick == 0) {
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item, consumable ? 2 : 1));
                f.p.getInventory().setItem(8, new ItemStack(Items.ARROW, 16));
                f.p.setXRot(consumable ? 50 : -40);
                BotInput.use(f.p);
                f.head();
                if (consumable) {
                    ctx.assertTrue(f.p.getMainHandItem().getCount() == 1, "item handler did not consume " + suffix);
                    ctx.assertTrue(!ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.Projectile.class,
                            f.p.getBoundingBox().inflate(8), e -> e.getOwner() == f.p).isEmpty(), "no projectile for " + suffix);
                    f.done();
                } else ctx.assertTrue(f.p.isUsingItem(), "item use did not start " + suffix);
            } else if (item == Items.CROSSBOW && f.tick >= 25 && f.tick < 33) {
                BotInput.stopUsing(f.p);
                f.head();
            } else if (item == Items.GOLDEN_APPLE && f.tick == 33) {
                ctx.assertTrue(f.p.getMainHandItem().isEmpty() && f.p.hasEffect(net.minecraft.world.effect.MobEffects.ABSORPTION), "eat did not finish / consume");
                f.done();
            } else if (item == Items.CROSSBOW && f.tick == 33) {
                ctx.assertTrue(!f.p.getMainHandItem().get(DataComponents.CHARGED_PROJECTILES).isEmpty(), "crossbow did not load");
                BotInput.use(f.p);
                f.head();
                ctx.assertTrue(f.p.getMainHandItem().get(DataComponents.CHARGED_PROJECTILES).isEmpty(), "crossbow did not fire loaded arrows");
                ctx.assertTrue(!ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.arrow.AbstractArrow.class,
                        f.p.getBoundingBox().inflate(8), e -> e.getOwner() == f.p).isEmpty(), "crossbow spawned no arrow");
                f.done();
            } else if (f.tick < (item == Items.GOLDEN_APPLE || item == Items.CROSSBOW ? 33 : 8)) {
                BotInput.holdUse(f.p);
                f.head();
                if (f.tick < (item == Items.CROSSBOW ? 25 : 32)) ctx.assertTrue(f.p.isUsingItem(), "held use stopped " + suffix);
                ctx.assertTrue(Math.abs(f.p.zza) < 0.0001, "unexpected use movement");
            } else if (f.tick == 8) {
                BotInput.stopUsing(f.p);
                f.head();
                ctx.assertTrue(!f.p.isUsingItem(), "release handler failed " + suffix);
                if (item == Items.BOW) ctx.assertTrue(!ctx.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.arrow.AbstractArrow.class,
                        f.p.getBoundingBox().inflate(8), e -> e.getOwner() == f.p).isEmpty(), "bow release did not shoot");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_charge", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void spear_charge(GameTestHelper ctx) {
        fixture(ctx, "gt_i_charge", f -> {
            if (f.tick == 0) {
                f.p.resetAttackStrengthTicker();
                f.input.release(f.p);
                BotInput.attack(f.p);
                f.head();
                ctx.assertTrue(f.target.getHealth() == 100 && f.p.getDeltaMovement().horizontalDistance() == 0,
                        "undercharged spear damaged / lunged");
                ctx.assertTrue(!f.input.report.swung, "undercharged spear sent HandSwing");
            } else if (f.tick == 19) {
                ctx.assertTrue(f.p.cannotAttackWithItem(f.p.getMainHandItem(), 0)
                        && !f.p.cannotAttackWithItem(f.p.getMainHandItem(), 5), "test must distinguish client charge from server slack");
                f.input.release(f.p);
                BotInput.attack(f.p);
                f.head();
                ctx.assertTrue(f.target.getHealth() == 100 && !f.input.report.swung, "server slack bypassed client full charge");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_full", structure = "fakesoldiers-gametest:arena", maxTicks = 180)
    public void spear_full_lunge_no_crit(GameTestHelper ctx) {
        float[] damage = {0};
        Vec3[] launch = {null};
        fixture(ctx, "gt_i_full", f -> {
            if (f.tick == 59) {
                f.freeMotion = true;
                f.input.release(f.p);
                PhysicsAudit.VIOLATIONS.clear();
            } else if (f.tick == 60) {
                ctx.assertTrue(f.input.audit.hasPrev, "Lunge audit lacks a preceding travel baseline");
                launch[0] = f.p.position();
                f.input.release(f.p);
                BotInput.attack(f.p);
            } else if (f.tick == 61) {
                ctx.assertTrue(f.p.position().subtract(launch[0]).horizontalDistance() > 1.3, "queued Lunge did not move through vanilla travel: delta=" + f.p.position().subtract(launch[0]) + " velocity=" + f.p.getDeltaMovement() + " charge=" + f.p.getAttackStrengthScale(0));
                ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "vanilla Lunge failed movement audit: " + PhysicsAudit.VIOLATIONS);
                f.done();
            }
            if (f.tick != 0 && f.tick != 30) return;
            f.p.setOnGround(f.tick == 0);
            f.p.fallDistance = f.tick == 0 ? 0 : 3;
            f.p.setSprinting(false);
            f.p.getFoodData().setFoodLevel(20);
            f.input.release(f.p);
            float before = f.target.getHealth();
            int durability = f.p.getMainHandItem().getDamageValue();
            if (f.tick == 0) {
                // OUTLINE 能选到草，COLLIDER 刺击穿过：证明刺击不使用客户端准星目标。
                ctx.setBlock(new BlockPos(10, 2, 12), Blocks.SHORT_GRASS);
                ctx.assertTrue(Sight.crosshair(f.p).getType() == HitResult.Type.BLOCK, "outline-only obstruction not selected");
            }
            BotInput.attack(f.p);
            f.head();
            ctx.setBlock(new BlockPos(10, 2, 12), Blocks.AIR);
            float dealt = before - f.target.getHealth();
            ctx.assertTrue(dealt > 0, "full spear failed to hit at four blocks");
            ctx.assertTrue(f.p.getDeltaMovement().x > 1.3 && Math.abs(f.p.getDeltaMovement().z) < 0.01, "Lunge III impulse missing / wrong direction");
            ctx.assertTrue(f.p.getMainHandItem().getDamageValue() > durability, "Lunge did not consume durability");
            ctx.assertTrue(f.input.report.swung && f.input.dbg.entityHit == 0, "spear did not swing or used ordinary attack");
            ctx.assertTrue(f.p.getAttackStrengthScale(0) == 0 && f.p.getItemSwapScale(0) == 0, "HandSwing did not reset both clocks");
            if (f.tick == 0) damage[0] = dealt;
            else {
                ctx.assertTrue(Math.abs(dealt - damage[0]) < 0.001, "falling spear applied a critical multiplier");
                ModLog.LOG.info("AC-INPUT-1: four-block spear damage standing={} falling={}, Lunge III vx={}", damage[0], dealt, f.p.getDeltaMovement().x);
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_miss", structure = "fakesoldiers-gametest:arena", maxTicks = 150)
    public void spear_miss_no_lock(GameTestHelper ctx) {
        int[] lock = {-1};
        fixture(ctx, "gt_i_miss", f -> {
            if (f.tick == 1) {
                f.input.release(f.p);
                BotInput.hold(f.p, 1);
                BotInput.attack(f.p);
                f.head();
                ctx.assertTrue(f.input.dbg.whiff == 1, "next-tick axe click was not executed");
            } else if (f.tick == 2) {
                f.input.release(f.p);
                BotInput.hold(f.p, 0);
                f.head();
            }
            if (f.tick != 0 && f.tick != 30) return;
            f.target.discard();
            f.p.getFoodData().setFoodLevel(f.tick == 0 ? 6 : 20);
            f.input.release(f.p);
            lock[0] = -1;
            // 在 handleBlockBreaking 松键清锁之前取值，避免普通 missLock 被末尾清零掩盖。
            f.input.act(BotInput.Kind.CLICK, p -> {
                Mouse.click(p);
                lock[0] = missLock(f.input);
            });
            f.head();
            if (f.tick == 0) ctx.assertTrue(f.p.getDeltaMovement().horizontalDistance() == 0, "food=6 allowed Lunge");
            else ctx.assertTrue(f.p.getDeltaMovement().x > 1.3, "charged spear miss did not Lunge");
            ctx.assertTrue(f.p.getAttackStrengthScale(0) == 0 && f.p.getItemSwapScale(0) == 0, "spear miss did not reset clocks");
            ctx.assertTrue(lock[0] == 0, "spear miss set missLock or click did not execute");
            ctx.assertTrue(f.input.dbg.whiff == (f.tick == 0 ? 0 : 1), "spear went through ordinary miss path");
            ctx.assertTrue(f.input.report.swung, "spear miss did not swing");
            if (f.tick == 30) f.done();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_swap", structure = "fakesoldiers-gametest:arena", maxTicks = 170)
    public void spear_axe_reach_swap_shield(GameTestHelper ctx) {
        fixture(ctx, "gt_i_swap", f -> {
            ServerPlayer shield = f.shield;
            if (f.tick != 0) return;
            ctx.assertTrue(shield.isBlocking(), "shield not raised");
            ctx.assertTrue(ctx.getLevel().isPvpAllowed(), "fixture PvP is disabled");
            ctx.assertTrue(!shield.isInvulnerableTo(ctx.getLevel(), f.p.damageSources().playerAttack(f.p)),
                    "fixture shield target is invulnerable; loaded=" + shield.connection.hasClientLoaded()
                            + " teleporting=" + shield.isChangingDimension());
            ctx.assertTrue(f.p.getEyePosition().distanceTo(shield.getEyePosition()) > 4.1, "swap target too close");
            ctx.assertTrue(Sight.crosshair(f.p) instanceof EntityHitResult hit && hit.getEntity() == shield, "spear did not select shielded target");
            PhysicsAudit.VIOLATIONS.clear();
            f.input.release(f.p);
            BotInput.hold(f.p, 1);
            BotInput.attack(f.p);
            f.head();
            ctx.assertTrue(f.input.report.hitId == shield.getId(), "same-tick swap lost spear pick");
            ctx.assertTrue(shield.getCooldowns().isOnCooldown(shield.getOffhandItem()), "accepted axe did not disable shield");
            ctx.assertTrue(PhysicsAudit.VIOLATIONS.isEmpty(), "legal reach swap failed audit: " + PhysicsAudit.VIOLATIONS);
            ctx.assertTrue(!(Sight.crosshair(f.p) instanceof EntityHitResult), "axe selected target outside normal reach");
            ModLog.LOG.info("AC-INPUT-3: spear -> axe accepted at 4.2 blocks, shield disabled, audit={}", PhysicsAudit.VIOLATIONS);
            f.done();
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_command", structure = "fakesoldiers-gametest:arena", maxTicks = 180)
    public void spear_command_gates(GameTestHelper ctx) {
        fixture(ctx, "gt_i_cmd", f -> {
            if (f.tick == 0) {
                f.p.resetAttackStrengthTicker();
                NullStrike.stab(f.p);
                ctx.assertTrue(f.target.getHealth() == 100 && f.p.getDeltaMovement().horizontalDistance() == 0, "command bypassed charge gate");
            } else if (f.tick == 30) {
                f.p.setGameMode(GameType.SPECTATOR);
                NullStrike.stab(f.p);
                ctx.assertTrue(f.target.getHealth() == 100 && f.p.getDeltaMovement().horizontalDistance() == 0, "spectator stabbed / lunged");
                ctx.assertTrue(f.p.getAttackStrengthScale(0) > 0 && f.p.getItemSwapScale(0) > 0, "spectator sent HandSwing (MinecraftClient.doAttack 333–353)");
                f.p.setGameMode(GameType.SURVIVAL);
                BotInput.selectSlot(f.p, 1);
                f.p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHIELD));
                f.p.startUsingItem(InteractionHand.MAIN_HAND);
            } else if (f.tick == 60) {
                ctx.assertTrue(f.p.isUsingItem(), "main-hand use not established");
                NullStrike.stab(f.p);
                ctx.assertTrue(f.p.getInventory().getSelectedSlot() == 0 && !f.p.isUsingItem(), "command slot swap did not clear active item");
                ctx.assertTrue(f.target.getHealth() < 100 && f.p.getDeltaMovement().x > 1.3, "command failed charged slot-swap stab");
                ctx.assertTrue(f.p.getAttackStrengthScale(0) == 0 && f.p.getItemSwapScale(0) == 0, "command failed swing reset");
                f.done();
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:input_crosshair", structure = "fakesoldiers-gametest:arena", maxTicks = 160)
    public void spear_crosshair(GameTestHelper ctx) {
        Husk[] moved = {null};
        fixture(ctx, "gt_i_pick", f -> {
            if (f.tick == 1) {
                ctx.assertTrue(Sight.crosshair(f.p) instanceof EntityHitResult e && e.getEntity() == moved[0],
                        "spear lost B1 interpolated hitbox after lateral move");
                ctx.assertTrue(!(f.p.getMainHandItem().get(DataComponents.ATTACK_RANGE)
                        .getClosesetHit(f.p, 1, net.minecraft.world.entity.EntitySelector.CAN_BE_PICKED) instanceof EntityHitResult),
                        "real box also hit: interpolation test does not separate models");
            } else if (f.tick == 8) {
                ctx.assertTrue(!(Sight.crosshair(f.p) instanceof EntityHitResult), "spear interpolation never caught up");
                moved[0].discard();
                f.done();
            }
            if (f.tick != 0) return;
            f.target.discard();
            f.pick(1, 0, 0, true); // MISS 回退到普通近距离实体准星。
            f.pick(4, 0, 0, true);
            f.pick(4, 0.36, 0, true); // 只命中 0.125 扩展箱，验证到原箱中心的射线。
            f.pick(5.2, 0, 0, false);
            f.pick(5.2, 0, 0.8, true);
            f.pick(5.2, 0, -0.8, false);
            ctx.setBlock(new BlockPos(10, 2, 12), Blocks.STONE);
            f.pick(1, 0, 0, false); // 起点前的方块优先，不能退回近处实体。
            f.pick(4, 0, 0, false);
            ctx.setBlock(new BlockPos(10, 2, 12), Blocks.AIR);
            // 生存模式长矛切斧不增加下一 tick 的选中距离。
            BotInput.selectSlot(f.p, 1);
            f.pick(4.2, 0, 0, false);
            BotInput.selectSlot(f.p, 0);
            moved[0] = f.target(4, 0);
            WorldTape.clientPos(moved[0], WorldTape.latest());
            moved[0].snapTo(moved[0].getX(), moved[0].getY(), moved[0].getZ() + 1.2, 0, 0);
        });
    }

    /**
     * AC-MDEF-2（0.8.0 part 7，design/mace_defence_drift_design.md §0.1 待核两点）：经 BotInput 的原版输入路径——
     * ①主手图腾、副手空吃致死伤害：存活、生命 1、主手图腾被消耗；主副手都是图腾：主手被消耗、副手保留；
     * ②副手盾举满 5 tick 后数字键切到图腾格：服务端仍在格挡，正面锤击伤害 0、盾掉耐久；③主手图腾、副手盾、未举时按右键：开始举副手盾
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mdef_2", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void ac_mdef_2_main_totem(GameTestHelper ctx) {
        fixture(ctx, "gt_i_mdef", f -> {
            var p = f.p;
            var sw = (net.minecraft.server.level.ServerLevel) p.level();
            var inv = p.getInventory();
            switch (f.tick) {
                case 0, 1 -> {
                    p.removeAllEffects();
                    p.setAbsorptionAmount(0);
                    p.setHealth(20);
                    inv.clearContent();
                    inv.setItem(0, new ItemStack(Items.TOTEM_OF_UNDYING));
                    if (f.tick == 1) p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
                    BotInput.selectSlot(p, 0);
                    p.invulnerableTime = 0;
                    p.hurtServer(sw, p.damageSources().generic(), 100f);
                    boolean alive = p.isAlive() && Math.abs(p.getHealth() - 1f) < 1e-4;
                    boolean off = p.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
                    SoldierGameTests.log("AC-MDEF-2 (1) case %d alive=%s hp=%.1f main=%s off=%s", f.tick, alive, p.getHealth(), p.getMainHandItem().getItem(), p.getOffhandItem().getItem());
                    ctx.assertTrue(alive, "AC-MDEF-2 (1): main-hand totem did not save, hp " + p.getHealth());
                    ctx.assertTrue(p.getMainHandItem().isEmpty(), "AC-MDEF-2 (1): main-hand totem not consumed");
                    if (f.tick == 1) ctx.assertTrue(off, "AC-MDEF-2 (1): offhand totem consumed although main hand had one");
                }
                case 2 -> {
                    p.removeAllEffects();
                    p.setAbsorptionAmount(0);
                    p.setHealth(20);
                    inv.clearContent();
                    inv.setItem(0, new ItemStack(Items.NETHERITE_SWORD));
                    inv.setItem(1, new ItemStack(Items.TOTEM_OF_UNDYING));
                    p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                    BotInput.selectSlot(p, 0);
                    f.input.release(p);
                    BotInput.use(p);
                    f.head();
                    ctx.assertTrue(p.isUsingItem() && p.getUsedItemHand() == InteractionHand.OFF_HAND, "sword in main hand: right click did not raise the offhand shield");
                }
                case 3, 4, 5, 6, 7, 8 -> {
                    BotInput.holdUse(p);
                    f.head();
                    if (f.tick == 8) ctx.assertTrue(p.isBlocking(), "offhand shield not blocking after 6 ticks");
                }
                case 9 -> {
                    // 数字键 = 客户端发 UpdateSelectedSlot 包（原版 onUpdateSelectedSlot 路径）；BotInput.hold 在夹具里被 slotLock 挡住（part 8 首跑选中格没变）
                    SoldierGameTests.log("AC-MDEF-2 (2) slotLock=%d", f.input.slotLock);
                    BotInput.selectSlot(p, 1);
                    BotInput.holdUse(p);
                    f.head();
                    SoldierGameTests.log("AC-MDEF-2 (2) hotbar->totem pressed: selected=%d using=%s hand=%s blocking=%s", inv.getSelectedSlot(), p.isUsingItem(), p.getUsedItemHand(), p.isBlocking());
                }
                case 10 -> {
                    // 数字键在下一 tick 开头执行（输入管线），切格是否打断举盾在这一 tick 看（part 8：原来在按键当 tick 判，选中格还没变）
                    BotInput.holdUse(p);
                    f.head();
                    boolean still = inv.getSelectedSlot() == 1 && p.getMainHandItem().is(Items.TOTEM_OF_UNDYING) && p.isUsingItem() && p.getUsedItemHand() == InteractionHand.OFF_HAND;
                    SoldierGameTests.log("AC-MDEF-2 (2) after hotbar->totem selected=%d main=%s using=%s hand=%s blocking=%s", inv.getSelectedSlot(), p.getMainHandItem().getItem(), p.isUsingItem(), p.getUsedItemHand(), p.isBlocking());
                    ctx.assertTrue(still, "AC-MDEF-2 (2): hotbar switch to the totem stopped the offhand shield");
                    float before = p.getHealth();
                    int dur = p.getOffhandItem().getDamageValue();
                    p.invulnerableTime = 0;
                    p.hurtServer(sw, p.damageSources().mace(f.target), 20f);
                    SoldierGameTests.log("AC-MDEF-2 (2) smash while main=totem: hp %.1f -> %.1f shieldDamage %d -> %d blocking=%s", before, p.getHealth(), dur, p.getOffhandItem().getDamageValue(), p.isBlocking());
                    ctx.assertTrue(p.getHealth() == before, "AC-MDEF-2 (2): smash not blocked while main hand held the totem");
                    ctx.assertTrue(p.getOffhandItem().getDamageValue() > dur, "AC-MDEF-2 (2): shield took no durability (not a block)");
                }
                case 11, 12 -> {
                    f.input.release(p);
                    f.head();
                    if (f.tick == 12) ctx.assertTrue(!p.isUsingItem(), "shield still up after releasing right click");
                }
                case 13, 14, 15, 16, 17, 18 -> {
                    // 右键冷却（itemUseCooldown 4，上一次右键在 case 10）没过时这一下被吞：最多试 6 tick（part 8 首跑 case 13 单次右键被冷却吞掉）
                    ctx.assertTrue(p.getMainHandItem().is(Items.TOTEM_OF_UNDYING), "main hand is not the totem");
                    // 夹具里 f.head() 从 case 9 起不再执行排队的按键（report.use 一直 NONE，hold 也没生效），这里直接走原版客户端 doItemUse 的物品分支：
                    // 主手发 PlayerInteractItem，没被接受再发副手（MinecraftClient.doItemUse 依次试两只手）
                    if (!p.isUsingItem()) {
                        var r = p.connection;
                        r.handleUseItem(new net.minecraft.network.protocol.game.ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
                        if (!p.isUsingItem()) r.handleUseItem(new net.minecraft.network.protocol.game.ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, p.getYRot(), p.getXRot()));
                    }
                    SoldierGameTests.log("AC-MDEF-2 (3) tick %d right click with main=totem: using=%s hand=%s shieldCooldown=%s use=%s off=%s", f.tick, p.isUsingItem(), p.getUsedItemHand(), p.getCooldowns().isOnCooldown(p.getOffhandItem()), f.input.report.use, p.getOffhandItem().getItem());
                    if (p.isUsingItem() && p.getUsedItemHand() == InteractionHand.OFF_HAND) {
                        SoldierGameTests.log("AC-MDEF-2 pass");
                        f.done();
                    } else if (f.tick == 18) ctx.assertTrue(false, "AC-MDEF-2 (3): right click with main-hand totem did not raise the offhand shield in 6 ticks");
                }
                default -> {}
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_idle_shield_input", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void idleShieldRechecksHandsAndInteractionRayAtExecution(GameTestHelper ctx) {
        fixture(ctx, "gt_i_idle_shield", f -> {
            f.input.release(f.p);
            if (f.tick == 0) {
                f.target.discard();f.p.getInventory().clearContent();
                f.p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.NETHERITE_SWORD));
                f.p.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Items.SHIELD));
                BotInput.holdIdleShield(f.p);f.head();
                ctx.assertTrue(f.p.isUsingItem() && f.p.getUsedItemHand()==InteractionHand.OFF_HAND,"guarded native packet must raise offhand shield");
            } else if (f.tick == 1) {
                BotInput.stopUsing(f.p);f.head();ctx.assertTrue(!f.p.isUsingItem(),"native release must lower shield");
            } else if (f.tick >= 2 && f.tick < 15) {
                var items=java.util.List.of(Items.ENDER_PEARL,Items.FISHING_ROD,Items.SALMON_BUCKET,Items.GOAT_HORN,
                        Items.GOLDEN_APPLE,Items.FIREWORK_ROCKET,Items.WIND_CHARGE,Items.TRIDENT,Items.END_STONE,
                        Items.FLINT_AND_STEEL,Items.NETHERITE_SPEAR);
                f.p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.NETHERITE_SWORD));
                BotInput.holdIdleShield(f.p);
                ItemStack replacement = f.tick < 13 ? new ItemStack(items.get(f.tick-2))
                        : f.tick == 13 ? Tokens.issue(ctx.getLevel().getServer(), LeaderArmy.nul()) : DevTools.tool();
                f.p.setItemInHand(InteractionHand.MAIN_HAND,replacement);
                ctx.assertTrue(!ItemCaps.passiveShieldHand(replacement),"dangerous main-hand item must be rejected");
                var before=f.p.getMainHandItem().copy();f.head();
                ctx.assertTrue(ItemStack.matches(before,f.p.getMainHandItem()) && !f.p.isUsingItem()
                        && f.p.getEnderPearls().isEmpty(),"late main-hand change must not use "+replacement);
            } else if (f.tick == 15) {
                f.p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.NETHERITE_SWORD));
                BotInput.holdIdleShield(f.p);
                ctx.setBlock(new BlockPos(10,2,12),Blocks.CHEST);
                f.head();
                ctx.assertTrue(!f.p.isUsingItem() && f.p.containerMenu==f.p.inventoryMenu,"late chest in ray must not open or receive use");
                ctx.setBlock(new BlockPos(10,2,12),Blocks.AIR);
            } else if (f.tick == 16) {
                BotInput.holdIdleShield(f.p);
                var stand=ctx.spawn(EntityType.ARMOR_STAND,new Vec3(10.5,1,12.5));f.head();
                ctx.assertTrue(!f.p.isUsingItem() && f.p.getMainHandItem().is(Items.NETHERITE_SWORD)
                        && stand.getMainHandItem().isEmpty(),"late entity in ray must not receive the held sword");stand.discard();
            } else if (f.tick == 17) {
                f.p.getCooldowns().addCooldown(f.p.getOffhandItem(),40);
                BotInput.holdIdleShield(f.p);f.head();ctx.assertTrue(!f.p.isUsingItem(),"cooling shield must not raise");
            } else if (f.tick == 18) {
                f.p.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);BotInput.holdIdleShield(f.p);f.head();
                ctx.assertTrue(!f.p.isUsingItem(),"missing shield must not activate anything else");
                SoldierGameTests.log("AC-IDLE-SHIELD-INPUT actual native raise/release; 13 late hand changes, chest, entity, cooldown and missing shield rejected");f.done();
            }
        });
    }

    private static void fixture(GameTestHelper ctx, String name, Consumer<Fixture> body) {
        fixture(ctx, name, null, body);
    }

    private static void fixture(GameTestHelper ctx, String name, LeaderArmy enlistedArmy, Consumer<Fixture> body) {
        boolean partner = name.equals("gt_i_swap") || name.equals("gt_jyield");
        for (ServerPlayer p : java.util.List.copyOf(ctx.getLevel().players())) {
            if (p.getName().getString().startsWith("gt_i_")) GtBots.kill(ctx.getLevel().getServer(), p.getName().getString());
        }
        InputSession.debug = true;
        InputSession.stats = true;
        for (int x = 0; x < 28; x++) for (int z = 0; z < 24; z++) {
            ctx.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            for (int y = 1; y < 6; y++) ctx.setBlock(new BlockPos(x, y, z), Blocks.AIR);
        }
        String actorName;
        if (enlistedArmy == null) {
            spawn(ctx, name, new Vec3(8.5, 1, 12.5), -90);
            actorName = name;
        } else {
            var world = ctx.getLevel();
            ctx.assertTrue(GtFixtures.troop(world, ctx.absoluteVec(new Vec3(8.5, 1, 12.5)),
                    -90, TroopFixture.SOLDIER, null, false, 1, enlistedArmy), "spawn a real soldier in squad 1");
            actorName = BotSpawning.lastSpawned;
        }
        if (partner) spawn(ctx, name + "_shield", new Vec3(12.7, 1, 12.5), 90);
        Fixture[] fixture = {null};
        long[] start = {-1};
        ctx.failIfEver(() -> {
            ServerPlayer p = ctx.getLevel().getServer().getPlayerList().getPlayerByName(actorName);
            if (p == null || fixture[0] != null && fixture[0].finished) return;
            if (fixture[0] == null) {
                if (enlistedArmy != null) {
                    if (NullArmy.unitOf(p) == null) return;
                    // 由测试驱动实体的真实输入，保留军籍，让服务器照常清理名册。
                    io.github.noncontextual.playerecho.brain.BrainSystem.remove(p.getUUID());
                }
                ServerPlayer shield = ctx.getLevel().getServer().getPlayerList().getPlayerByName(name + "_shield");
                if (partner && shield == null) return;
                fixture[0] = new Fixture(ctx, p, shield);
                start[0] = ctx.getTick();
            }
            Fixture f = fixture[0];
            if (!f.freeMotion) {
                f.p.setDeltaMovement(Vec3.ZERO);
                f.p.setKnownMovement(Vec3.ZERO);
                f.p.snapTo(ctx.absoluteVec(new Vec3(8.5, 1, 12.5)), -90, 0);
                f.p.setYHeadRot(-90);
                f.p.setOnGround(true);
                // 测试逐 tick 固定位置 / 速度，不把夹具的复位当成玩家移动来审计。
                f.input.audit.reset();
            }
            // Carpet 未发客户端加载完成包：等过原版 60 tick remainingLoadingTicks，再测试真实 PvP。
            f.tick = (int) (ctx.getTick() - start[0] - 65);
            if (f.tick == 0) ctx.assertTrue(p.connection.hasClientLoaded(), "fixture player still loading");
            if (f.tick >= 0) try { body.accept(f); }
            catch (RuntimeException failure) { f.cleanup(); throw failure; }
        });
    }

    private static final class Fixture {
        final GameTestHelper ctx;
        final ServerPlayer p, shield;
        final BotInput input;
        final Husk target;
        int tick;
        boolean freeMotion, finished;

        Fixture(GameTestHelper ctx, ServerPlayer p, ServerPlayer shield) {
            this.ctx = ctx;
            this.p = p;
            this.shield = shield;
            p.getInventory().clearContent();
            ItemStack spear = new ItemStack(Items.NETHERITE_SPEAR);
            spear.enchant(ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.LUNGE), 3);
            p.getInventory().setItem(0, spear);
            p.getInventory().setItem(1, new ItemStack(Items.NETHERITE_AXE));
            BotInput.selectSlot(p, 0);
            p.setNoGravity(true);
            input = BotInput.of(p);
            input.release(p);
            target = target(4, 0);
            if (shield != null) {
                target.discard();
                shield.getInventory().clearContent();
                shield.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
                shield.startUsingItem(InteractionHand.OFF_HAND);
                shield.setYHeadRot(90);
            }
        }

        Husk target(double distance, double sideways) {
            Husk h = ctx.spawn(EntityType.HUSK, new Vec3(8.5 + distance, 1, 12.5 + sideways));
            h.setNoAi(true);
            h.setNoGravity(true);
            h.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
            h.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
            h.setHealth(100);
            return h;
        }

        void head() {
            head(p);
        }

        void head(ServerPlayer actor) {
            var actorInput = BotInput.of(actor);
            InputTick.beforeTick(actor);
            InputTick.afterTick(actor);
            // Isolated input pass: natural player ticking must not consume these keys again.
            try {
                var stamp = InputTable.Entry.class.getDeclaredField("stamp");
                stamp.setAccessible(true);
                stamp.setInt(actorInput, actor.level().getServer().getTickCount() - 3);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            actorInput.audit.reset();
        }

        void pick(double distance, double sideways, double movement, boolean expected) {
            Husk h = target(distance, sideways);
            input.release(p);
            p.setKnownMovement(new Vec3(movement, 0, 0));
            HitResult hit = Sight.crosshair(p);
            ctx.assertTrue((hit instanceof EntityHitResult e && e.getEntity() == h) == expected,
                    "crosshair distance=" + distance + " sideways=" + sideways + " movement=" + movement + " got=" + hit.getType());
            var range = p.getMainHandItem().get(DataComponents.ATTACK_RANGE);
            if (range != null) {
                HitResult vanilla = range.getClosesetHit(p, 1, net.minecraft.world.entity.EntitySelector.CAN_BE_PICKED);
                if (vanilla.getType() != HitResult.Type.MISS) {
                    ctx.assertTrue(hit.getType() == vanilla.getType() && hit.getLocation().distanceTo(vanilla.getLocation()) < 0.00001,
                            "interpolated picker differs from vanilla on stationary box");
                }
            }
            h.discard();
        }

        void done() {
            cleanup();
            ctx.succeed();
        }

        void cleanup() {
            finished = true;
            target.discard();
            GtBots.kill(ctx.getLevel().getServer(), p.getName().getString());
            if (shield != null) GtBots.kill(ctx.getLevel().getServer(), shield.getName().getString());
        }
    }

    private static void spawn(GameTestHelper ctx, String name, Vec3 rel, float yaw) {
        Vec3 at = ctx.absoluteVec(rel);
        // 和 NULL 出兵一样使用本地档案，避免额外 Mojang 请求拖住其他场景的异步 Carpet 登录。
        GtBots.spawn(ctx.getLevel().getServer(), name, NullIds.fresh(name), at, yaw, 0, ctx.getLevel().dimension().identifier());
    }

    private static void command(GameTestHelper ctx, String command) {
        var server = ctx.getLevel().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    private static int missLock(BotInput input) {
        return BrainProbe.legacyOf(input, "missLock", Integer.class);
    }
}
