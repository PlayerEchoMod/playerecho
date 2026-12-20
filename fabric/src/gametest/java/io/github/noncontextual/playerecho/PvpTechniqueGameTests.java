package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.GtBot;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.brain.skill.ranged.TntCart;
import io.github.noncontextual.playerecho.brain.skill.ranged.TridentThrow;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.Position;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;

public class PvpTechniqueGameTests {
    private static final String JADEN = "person:Jaden_MAN.riptidemace";
    /** 他的副手激流偏好写在打法上（offhand.riptide，ontology §8 第 4 步） */
    private static final String JADEN_STYLE = "preset:person:Jaden_MAN";
    private static final String WRAITH = "troop:null_wraith_cart.spoke";
    private static final String EGG = "person:eggchan.avengers";
    private static final Vec3 START = new Vec3(31.5, 1, 40.5);
    private static final Vec3 END = new Vec3(35.5, 1, 40.5);
    private enum CartCase { NORMAL, CROSSBOW, FLAME, ALLY_PRESENT, ALLY_ARRIVES, FAR }

    @GameTest(environment = "fakesoldiers-gametest:ac_pvp_riptide", structure = "fakesoldiers-gametest:arena_open", maxTicks = 420)
    public void nativeRiptideLaunchSmashesAndLands(GameTestHelper ctx) {
        riptide(ctx, Trident.HOTBAR);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_combat_riptide_offhand", structure = "fakesoldiers-gametest:arena_open", maxTicks = 420)
    public void riptideCanStartWithOnlyTheOffhandTrident(GameTestHelper ctx) {
        riptide(ctx, Trident.OFFHAND);
    }

    /** hotbar_lru_1207 §5 / riptide_1207 §4.3：激流戟在背包主区（Wemmbu 摆位），开场先取物 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pvp_riptide_pack", structure = "fakesoldiers-gametest:arena_open", maxTicks = 420)
    public void riptideFromBackpackTridentSmashesAndLands(GameTestHelper ctx) {
        riptide(ctx, Trident.PACK);
    }

    /** riptide_1207 §1.3：目标横移（约步行速度），只要求激流起飞；[lift] 探针记自弃原因 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pvp_riptide_strafe", structure = "fakesoldiers-gametest:arena_open", maxTicks = 420)
    public void riptideLaunchesAtStrafingTarget(GameTestHelper ctx) {
        riptide(ctx, Trident.STRAFE);
    }

    /** 作者 12-07 水桶自湿：干着、身上有水桶、档 3 → 先在脚下倒水再激流，落地后够得着就收回 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pvp_riptide_bucket", structure = "fakesoldiers-gametest:arena_open", maxTicks = 420)
    public void dryRiptideWetsItselfWithTheBucket(GameTestHelper ctx) {
        riptide(ctx, Trident.BUCKET);
    }

    private enum Trident { HOTBAR, OFFHAND, PACK, STRAFE, BUCKET }

    private static void riptide(GameTestHelper ctx, Trident mode) {
        boolean offhand = mode == Trident.OFFHAND;
        SoldierGameTests.reset(ctx, mode.ordinal() < 2 ? 11301 : 11301 + 10 * mode.ordinal());
        SoldierGameTests.arena(ctx, 4);
        var level = ctx.getLevel();
        var server = level.getServer();
        String actorName = switch (mode) {
            case OFFHAND -> "pvpRiptideOff";
            case PACK -> "pvpRiptidePack";
            case STRAFE -> "pvpRiptideStrafe";
            case BUCKET -> "pvpRiptideBucket";
            default -> "pvpRiptide";
        };
        ctx.assertTrue(PvpBench.spawn(server.createCommandSourceStack(), level, ctx.absoluteVec(START), -90, actorName, JADEN, JADEN_STYLE, 3), "spawn Jaden");
        var target = SoldierGameTests.dummy(ctx, END);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        boolean[] launched = {false}, smashed = {false}, swapped = {false};
        long[] began = {-1};
        int[] water0 = {-1};
        double[] peak = {0};
        ctx.failIfEver(() -> {
            ServerPlayer actor = PvpBench.online(server, actorName);
            if (actor == null || actor.tickCount < 25) return;
            MacePack mace = MacePack.LIVE.get(actor.getUUID());
            if (began[0] < 0) {
                ctx.assertTrue(owns(actor, Items.TRIDENT) && owns(actor, Items.MACE), "Jaden kit must carry real trident and mace");
                ctx.assertTrue(!actor.isInWaterOrRain(), "fixture must start dry");
                var h = mace.habits.profile();
                for (String key : List.of("windJumpSmash:height", "windJumpSmash:approach", "windJumpSmash:moving",
                        "pearlWind:height", "pearlWind:approach", "elytraDive", "elytraSpear", "windLunge:entry", "lungeChase"))
                    h.overridePref("mace", key, 0);
                h.overridePref("mace", "riptideMace", 1);
                h.overridePref("mace", "groundMelee", 0);
                h.overridePref("mace", "pursue", 0);
                h.override("tier.aim", 3);
                h.override("tier.maceSmash", 3);
                h.override("tier.quickSwap", 3);
                PvpBench.configure(actor, null, target.getUUID());
                if (offhand) moveTridentToOffhand(actor);
                if (mode == Trident.PACK) moveTridentToBackpack(actor);
                // 干的阶段测「没水不激流」：水桶自湿只在 BUCKET 变体里留着水桶
                if (mode != Trident.BUCKET) removeWaterBuckets(actor);
                water0[0] = count(actor, Items.WATER_BUCKET);
                PvpBench.release(actor);
                began[0] = ctx.getTick();
                return;
            }
            launched[0] |= actor.isAutoSpinAttack() && !actor.onGround();
            swapped[0] |= launched[0] && !actor.onGround() && actor.getMainHandItem().is(Items.MACE);
            peak[0] = Math.max(peak[0], actor.getY() - ctx.absoluteVec(START).y);
            var source = target.getLastDamageSource();
            smashed[0] |= source != null && source.getEntity() == actor && source.is(DamageTypes.MACE_SMASH);
            long elapsed = ctx.getTick() - began[0];
            if (mode == Trident.STRAFE && target.isAlive()) {
                var at = ctx.absoluteVec(END);
                target.teleportTo(at.x, at.y, at.z + 2.5 * Math.sin(elapsed / 8.0));
            }
            if (mode == Trident.BUCKET) {
                // riptide_1207 §7：倒的水要收回，不留在场上
                if (launched[0] && actor.onGround() && !mace.slot.airRunning() && count(actor, Items.WATER_BUCKET) >= water0[0]) {
                    SoldierGameTests.log("AC-PVP-RIPTIDE-BUCKET t=%d rise=%.2f smashed=%s waterBuckets=%d", elapsed, peak[0], smashed[0], count(actor, Items.WATER_BUCKET));
                    SoldierGameTests.finish(ctx);
                    return;
                }
                ctx.assertTrue(elapsed < 245, "dry Jaden with a water bucket never wet itself, launched and took the water back: launched=" + launched[0]
                        + " waterBuckets=" + count(actor, Items.WATER_BUCKET) + "/" + water0[0] + " state=" + mace.slot.state() + " pos=" + ctx.relativeVec(actor.position()));
                return;
            }
            if (mode == Trident.STRAFE && elapsed > 45 && launched[0] && actor.onGround() && !mace.slot.airRunning()) {
                SoldierGameTests.log("AC-PVP-RIPTIDE-STRAFE t=%d rise=%.2f smashed=%s", elapsed, peak[0], smashed[0]);
                SoldierGameTests.finish(ctx);
                return;
            }
            if (elapsed <= 40) {
                ctx.assertTrue(!launched[0] && !smashed[0], "dry trident launched or smashed");
                if (elapsed == 40) {
                    BlockPos water = actor.blockPosition();
                    for (var direction : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                        level.setBlockAndUpdate(water.relative(direction), Blocks.COPPER_GRATE.defaultBlockState());
                    }
                    level.setBlockAndUpdate(water, Blocks.WATER.defaultBlockState());
                    ctx.assertTrue(level.getFluidState(water).is(net.minecraft.tags.FluidTags.WATER), "water must occupy the launch block");
                }
            } else if (elapsed == 45) {
                ctx.assertTrue(actor.isInWaterOrRain(), "wet launch fixture must touch water: " + level.getBlockState(actor.blockPosition()));
                var facts = mace.snap.mace;
                SoldierGameTests.log("AC-PVP-RIPTIDE fixture wet=%s slot=%d strength=%.2f ground=%s headroom=%.2f",
                        facts.riptideWet, facts.riptideSlot, facts.riptideStrength, actor.onGround(), facts.headroom);
                ctx.assertTrue(facts.riptideWet && facts.riptideSlot >= 0, "Jaden must expose an available riptide trident");
            } else if (smashed[0] && actor.onGround() && !mace.slot.airRunning()) {
                ctx.assertTrue(launched[0] && swapped[0] && peak[0] > 2, "smash must follow native riptide and aerial hotbar swap");
                SoldierGameTests.log("AC-PVP-RIPTIDE t=%d rise=%.2f remaining target HP=%.1f", elapsed, peak[0], target.getHealth());
                SoldierGameTests.finish(ctx);
            } else {
                ctx.assertTrue(elapsed < 245, "no native riptide smash + recovery: launched=" + launched[0] + " swapped=" + swapped[0]
                        + " smashed=" + smashed[0] + " peak=" + peak[0] + " state=" + mace.slot.state() + " pos=" + ctx.relativeVec(actor.position()));
            }
        });
    }

    private static void removeWaterBuckets(ServerPlayer actor) {
        var inv = actor.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (inv.getItem(i).is(Items.WATER_BUCKET)) inv.setItem(i, ItemStack.EMPTY);
    }

    private static void moveTridentToBackpack(ServerPlayer actor) {
        var inv = actor.getInventory();
        for (int i = 0; i < 9; i++) {
            if (!inv.getItem(i).is(Items.TRIDENT)) continue;
            for (int j = 9; j < 36; j++) {
                if (!inv.getItem(j).isEmpty()) continue;
                inv.setItem(j, inv.getItem(i));
                inv.setItem(i, ItemStack.EMPTY);
                return;
            }
        }
    }

    private static void moveTridentToOffhand(ServerPlayer actor) {
        for (int i = 0; i < 36; i++) {
            var stack = actor.getInventory().getItem(i);
            if (stack.is(Items.TRIDENT)) {
                actor.setItemSlot(EquipmentSlot.OFFHAND, stack);
                actor.getInventory().setItem(i, ItemStack.EMPTY);
            }
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_combat_trident_throw", structure = "fakesoldiers-gametest:arena_open", maxTicks = 420)
    public void dryLoyaltyTridentIsThrownAndReturns(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 11303);
        SoldierGameTests.arena(ctx, 4);
        var level = ctx.getLevel();
        var server = level.getServer();
        String actorName = "pvpTrident";
        String kit = "person:Boosfer.kings_arc";
        ctx.assertTrue(PvpBench.spawn(server.createCommandSourceStack(), level, ctx.absoluteVec(START), -90, actorName, kit, 3),
                "spawn Boosfer with the authentic loyalty trident");
        var target = SoldierGameTests.dummy(ctx, START.add(12, 0, 0));
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        long[] began = {-1};
        boolean[] selected = {false}, sawTrident = {false}, hit = {false};
        ctx.failIfEver(() -> {
            ServerPlayer actor = PvpBench.online(server, actorName);
            if (actor == null || actor.tickCount < 25) return;
            var probe = BrainProbe.of(actor);
            if (began[0] < 0) {
                PvpBench.configure(actor, null, target.getUUID());
                ctx.assertTrue(owns(actor, Items.TRIDENT) && !actor.isInWaterOrRain(), "requires Boosfer's trident on dry ground");
                PvpBench.release(actor);
                began[0] = ctx.getTick();
                return;
            }
            selected[0] |= TridentThrow.ID.equals(probe.primarySkill());
            sawTrident[0] |= !level.getEntitiesOfClass(ThrownTrident.class, ctx.getBounds(), e -> e.getOwner() == actor).isEmpty();
            var source = target.getLastDamageSource();
            hit[0] |= source != null && source.getEntity() == actor && source.is(DamageTypes.TRIDENT);
            ctx.assertTrue(!actor.isAutoSpinAttack(), "a loyalty trident uses a native throw on dry ground");
            if (hit[0] && owns(actor, Items.TRIDENT)) {
                ctx.assertTrue(selected[0] && sawTrident[0], "the projectile and loyalty return must come from the normal fight candidate");
                SoldierGameTests.log("AC-COMBAT-TRIDENT t=%d target HP=%.1f", ctx.getTick() - began[0], target.getHealth());
                SoldierGameTests.finish(ctx);
            } else {
                ctx.assertTrue(ctx.getTick() - began[0] < 250, "no loyalty trident throw + return: selected=" + selected[0]
                        + " sawTrident=" + sawTrident[0] + " hit=" + hit[0] + " primary=" + probe.primarySkill());
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_combat_cart_normal", structure = "fakesoldiers-gametest:arena_open", maxTicks = 460)
    public void wraithChoosesCartAfterNormalCombatApproach(GameTestHelper ctx) {
        cart(ctx, CartCase.NORMAL);
    }

    /** CART1211：20 格外起步（弓偏好 0.3、矿车按走到时间折）：矿车手自己走近放车，不站着射 */
    @GameTest(environment = "fakesoldiers-gametest:ac_combat_cart_normal", structure = "fakesoldiers-gametest:arena_open", maxTicks = 560)
    public void wraithCartClosesFromTwentyBlocks(GameTestHelper ctx) {
        cart(ctx, CartCase.FAR);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pvp_cart_hit", structure = "fakesoldiers-gametest:arena_open", maxTicks = 430)
    public void wraithCartDamagesStationaryEnemy(GameTestHelper ctx) {
        cart(ctx, CartCase.CROSSBOW);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pvp_cart_flame", structure = "fakesoldiers-gametest:arena_open", maxTicks = 430)
    public void flameBowDamagesStationaryEnemyWithCart(GameTestHelper ctx) {
        cart(ctx, CartCase.FLAME);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pvp_cart_friendly", structure = "fakesoldiers-gametest:arena_open", maxTicks = 350)
    public void wraithDoesNotDeployCartNearOwnArmy(GameTestHelper ctx) {
        cart(ctx, CartCase.ALLY_PRESENT);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pvp_cart_late_ally", structure = "fakesoldiers-gametest:arena_open", maxTicks = 430)
    public void wraithWithholdsShotWhenAnAllyArrives(GameTestHelper ctx) {
        cart(ctx, CartCase.ALLY_ARRIVES);
    }

    private static void cart(GameTestHelper ctx, CartCase scene) {
        SoldierGameTests.reset(ctx, 11302 + 10 * scene.ordinal());
        SoldierGameTests.arena(ctx, 4);
        var world = ctx.getLevel();
        var server = world.getServer();
        boolean friendly = scene == CartCase.ALLY_ARRIVES || scene == CartCase.ALLY_PRESENT;
        boolean normal = scene == CartCase.NORMAL || scene == CartCase.FAR;
        Vec3 closeAlly = END.add(0, 0, 2);
        String actorName = switch (scene) {
            case NORMAL -> "pvpCartNormal";
            case CROSSBOW -> "pvpCartShooter";
            case FLAME -> "pvpCartFlame";
            case ALLY_PRESENT -> "pvpCartGuard";
            case ALLY_ARRIVES -> "pvpCartLate";
            case FAR -> "pvpCartFar";
        };
        String allyName = scene == CartCase.ALLY_ARRIVES ? "pvpCartLateAlly" : "pvpCartAlly";
        var row = Position.bot(Players.DEFAULT_BOT, 1);
        var cart = GtBot.select(null, Players.DEFAULT_BOT, actorName, WRAITH, null, null, 3);
        Vec3 start = scene == CartCase.FAR ? START.add(-16, 0, 0) : normal ? START.add(-4, 0, 0) : START;
        ctx.assertTrue(cart.member(world, ctx.absoluteVec(start), -90, row, true), "spawn Wraith cart");
        if (friendly) {
            var friend = GtBot.select(null, Players.DEFAULT_BOT, allyName, "troop:null_soldier.spoke", null, null, 3);
            Vec3 allyStart = scene == CartCase.ALLY_PRESENT ? closeAlly : END.add(0, 0, 28);
            ctx.assertTrue(friend.member(world, ctx.absoluteVec(allyStart), -90, row, true),
                    "spawn authentic same-army bot");
        }
        var target = SoldierGameTests.dummy(ctx, END);
        target.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        long[] began = {-1};
        int[] cartCount = {-1}, railCount = {-1}, arrowCount = {-1};
        boolean[] selected = {false}, sawCart = {false}, entered = {false}, fought = {false};
        ctx.failIfEver(() -> {
            ServerPlayer actor = PvpBench.online(server, actorName);
            ServerPlayer ally = friendly ? PvpBench.online(server, allyName) : null;
            if (actor == null || actor.tickCount < 25 || friendly && ally == null) return;
            var unit = NullArmy.unitOf(actor);
            var probe = BrainProbe.of(actor);
            if (began[0] < 0) {
                if (friendly) {
                    ctx.assertTrue(Relations.friendly(actor, unit, ally), "ally must belong to the same army");
                    PvpBench.release(ally);
                    NullArmy.unitOf(ally).command.hold(true);
                    ctx.assertTrue(!ally.isSpectator() && !ally.isInvulnerable(), "same-army bot must be vulnerable");
                    if (scene == CartCase.ALLY_PRESENT) {
                        ctx.assertTrue(ally.distanceTo(target) < 4, "ally starts inside the blast zone");
                        // CARTUNIFY1212：只护会被这一车炸死的队友（CartProbe.lethal）
                        ally.setHealth(4f);
                    }
                }
                var h = unit.habits.profile();
                if (!normal) {
                    for (String style : List.of("knock", "crit", "bow", "crossbow", "skirmish", "dragonWait", "mace", "chase")) h.override("style." + style, 0);
                    h.override("heal.enchantedApple", "emergency");
                }
                PvpBench.configure(actor, null, target.getUUID());
                if (scene == CartCase.FLAME) equipFlame(actor);
                cartCount[0] = count(actor, Items.TNT_MINECART);
                railCount[0] = count(actor, Items.RAIL);
                arrowCount[0] = countArrows(actor);
                ctx.assertTrue(cartCount[0] > 0 && railCount[0] > 0 && arrowCount[0] > 0
                        && (scene == CartCase.FLAME ? owns(actor, Items.BOW) : owns(actor, Items.CROSSBOW) && owns(actor, Items.FLINT_AND_STEEL)),
                        "cart fixture must have real ammunition and ignition");
                PvpBench.release(actor);
                began[0] = ctx.getTick();
                return;
            }
            String primary = probe.primarySkill();
            if (!selected[0] && probe.need() == io.github.noncontextual.playerecho.brain.core.Need.FIGHT
                    && primary != null && !TntCart.ID.equals(primary)) fought[0] = true;
            selected[0] |= TntCart.ID.equals(primary);
            // 弩先射、车落下同 tick 引爆时看不到车实体：身上的车少了也算放过
            sawCart[0] |= !world.getEntitiesOfClass(MinecartTNT.class, ctx.getBounds()).isEmpty() || count(actor, Items.TNT_MINECART) < cartCount[0];
            long elapsed = ctx.getTick() - began[0];
            var source = target.getLastDamageSource();
            boolean exploded = source != null && source.is(DamageTypeTags.IS_EXPLOSION) && source.getEntity() == actor;
            // CARTUNIFY1212：队友一直是一炸就死的血量（会吃东西回血，每 tick 压回 4）
            if (friendly && (scene == CartCase.ALLY_PRESENT || entered[0]) && ally.getHealth() > 4f) ally.setHealth(4f);
            if (scene == CartCase.ALLY_PRESENT) {
                ctx.assertTrue(!exploded && !sawCart[0] && ally.getHealth() >= 4f, "cart reached the same-army ally: exploded=" + exploded
                        + " placed=" + sawCart[0] + " allyHp=" + ally.getHealth() + " allyHit=" + (ally.getLastDamageSource() == null ? "-" : ally.getLastDamageSource().getMsgId()
                        + "/" + (ally.getLastDamageSource().getEntity() == null ? "-" : ally.getLastDamageSource().getEntity().getName().getString())) + " primary=" + probe.primarySkill());
                if (elapsed >= 100) {
                    ctx.assertTrue(selected[0] && count(actor, Items.TNT_MINECART) == cartCount[0]
                            && count(actor, Items.RAIL) == railCount[0], "same-army guard must reject the eligible attempt before deployment");
                    SoldierGameTests.finish(ctx);
                }
            } else if (scene == CartCase.ALLY_ARRIVES) {
                // 弩车放车后同 tick 就射：队友在铺好轨时进场
                if (!entered[0] && count(actor, Items.RAIL) < railCount[0]) {
                    Vec3 at = ctx.absoluteVec(closeAlly);
                    ally.teleportTo(world, at.x, at.y, at.z, java.util.Set.of(), -90, 0, false);
                    ally.setHealth(4f);
                    entered[0] = true;
                }
                ctx.assertTrue(!exploded && ally.getHealth() >= (entered[0] ? 4f : ally.getMaxHealth()), "shot must stay blocked after the ally enters: allyHp=" + ally.getHealth());
                if (elapsed >= 220) {
                    ctx.assertTrue(entered[0] && ally.distanceTo(target) < 4 && actor.distanceTo(target) > 2.5
                                    && count(actor, Items.TNT_MINECART) >= cartCount[0] - 1
                                    && SoldierGameTests.count(actor, s -> s.is(Items.CROSSBOW) && net.minecraft.world.item.CrossbowItem.isCharged(s)) > 0,
                            "the actor must hold its fire (at most one cart down) while retaining a loaded crossbow: entered=" + entered[0]
                                    + " allyDist=" + String.format("%.1f", ally.distanceTo(target)) + " actorDist=" + String.format("%.1f", actor.distanceTo(target))
                                    + " carts=" + count(actor, Items.TNT_MINECART) + "/" + cartCount[0] + " charged="
                                    + SoldierGameTests.count(actor, st -> st.is(Items.CROSSBOW) && net.minecraft.world.item.CrossbowItem.isCharged(st)));
                    SoldierGameTests.finish(ctx);
                }
            } else if (exploded) {
                ctx.assertTrue(selected[0] && sawCart[0] && target.getHealth() < target.getMaxHealth(), "genuine soldier cart blast must damage victim: selected=" + selected[0]
                        + " placed=" + sawCart[0] + " hp=" + target.getHealth() + "/" + target.getMaxHealth());
                ctx.assertTrue(!normal || fought[0], "the cart must replace an ordinary fighting candidate during approach");
                ctx.assertTrue(count(actor, Items.TNT_MINECART) == cartCount[0] - 1 && count(actor, Items.RAIL) == railCount[0] - 1
                        && countArrows(actor) < arrowCount[0] && actor.isAlive(),
                        "native setup must spend a rail, a cart and an arrow, and the shooter survives (owner 11-30: close VexBot timing trades health under blast protection)");
                SoldierGameTests.log("AC-PVP-CART t=%d remaining target HP=%.1f shooter=%s", elapsed, target.getHealth(), ctx.relativeVec(actor.position()));
                SoldierGameTests.finish(ctx);
            } else {
                ctx.assertTrue(elapsed < (scene == CartCase.FAR ? 495 : normal ? 395 : 350), "no soldier cart blast: selected=" + selected[0] + " placed=" + sawCart[0]
                        + " remaining carts=" + count(actor, Items.TNT_MINECART) + " pos=" + ctx.relativeVec(actor.position()));
            }
        });
    }

    private static void equipFlame(ServerPlayer p) {
        var flame = p.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.FLAME);
        var bow = new ItemStack(Items.BOW);
        bow.enchant(flame, 1);
        for (int i = 0; i < 36; i++) {
            if (p.getInventory().getItem(i).is(Items.CROSSBOW)) {
                p.getInventory().setItem(i, bow);
                return;
            }
        }
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_pvp_technique_kits", structure = "fakesoldiers-gametest:arena", maxTicks = 60)
    public void kitEligibilityFollowsTheActualItems(GameTestHelper ctx) {
        var server = ctx.getLevel().getServer();
        var enchant = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.RIPTIDE);
        var flame = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.FLAME);
        var jaden = Kits.builtinEntry(server, JADEN, new com.google.gson.JsonObject());
        var egg = Kits.builtinEntry(server, EGG, new com.google.gson.JsonObject());
        var wraith = Kits.builtinEntry(server, WRAITH, new com.google.gson.JsonObject());
        var smokebomb = Kits.builtinEntry(server, "person:smokebomb_.base", new com.google.gson.JsonObject());
        ctx.assertTrue(jaden.items().stream().anyMatch(s -> s.is(Items.TRIDENT) && s.getEnchantments().getLevel(enchant) > 0)
                && has(jaden.items(), Items.MACE), "Jaden riptide era carries both pieces");
        ctx.assertTrue(egg.items().stream().anyMatch(s -> s.is(Items.TRIDENT) && s.getEnchantments().getLevel(enchant) > 0)
                && !has(egg.items(), Items.MACE), "eggchan Avengers carries the trident; the combo requires a mace too");
        ctx.assertTrue(List.of(Items.RAIL, Items.TNT_MINECART, Items.CROSSBOW, Items.FLINT_AND_STEEL).stream()
                .allMatch(item -> has(wraith.items(), item)) && hasArrow(wraith.items()), "Wraith carries the rail-cart-crossbow loadout");
        var pack = smokebomb.items().subList(0, 36);
        ctx.assertTrue(List.of(Items.MACE, Items.RAIL, Items.TNT_MINECART, Items.ARROW).stream().allMatch(item -> has(pack, item))
                && pack.stream().anyMatch(s -> s.is(Items.BOW) && s.getEnchantments().getLevel(flame) > 0),
                "Smokebomb_ carries the mace and full flame-bow cart loadout in the main inventory");
        ctx.succeed();
    }

    /** 雨天实战：Jaden_MAN（激流重锤） vs Wraith（三叉戟重锤），实测副手激流常驻、激流起飞次数、重锤砸击与鞘翅限距表现 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pvp_riptide", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void jadenManVsWraithRainDuel(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 120922);
        NullMirrorGameTests.arena(ctx);
        var level = ctx.getLevel();
        var server = level.getServer();
        level.setWeatherParameters(0, 6000, true, false);
        PvpBench.team(server, "jm_rain_a", net.minecraft.ChatFormatting.AQUA);
        PvpBench.team(server, "jm_rain_b", net.minecraft.ChatFormatting.DARK_PURPLE);
        GtFixtures.enemyTeam("jm_rain_a", true);
        GtFixtures.enemyTeam("jm_rain_b", true);
        var src = server.createCommandSourceStack().withSuppressedOutput();
        Vec3 posA = ctx.absoluteVec(new Vec3(32.5, 1, 40.5));
        Vec3 posB = ctx.absoluteVec(new Vec3(48.5, 1, 40.5));
        Vec3 center = ctx.absoluteVec(new Vec3(40.5, 1, 40.5));
        ctx.assertTrue(PvpBench.spawn(src, level, posA, -90f, "Jaden_MAN", JADEN, JADEN_STYLE, 3), "spawn Jaden_MAN");
        ctx.assertTrue(PvpBench.spawn(src, level, posB, 90f, "wraithRiptide", "troop:null_wraith.spoke", 3), "spawn wraith");
        long[] began = {-1};
        boolean[] prevSpin = {false, false};
        int[] launches = {0, 0}, offTrident = {0, 0}, hits = {0, 0}, prevHurt = {0, 0}, glides = {0, 0};
        double[] maxDist = {0, 0}, peakY = {0, 0};
        ctx.failIfEver(() -> {
            ServerPlayer jaden = PvpBench.online(server, "Jaden_MAN");
            ServerPlayer wraith = PvpBench.online(server, "wraithRiptide");
            if (began[0] < 0) {
                if (jaden == null || wraith == null || jaden.tickCount < 35 || wraith.tickCount < 35) return;
                var sb = server.getScoreboard();
                sb.addPlayerToTeam(jaden.getScoreboardName(), sb.getPlayerTeam("jm_rain_a"));
                sb.addPlayerToTeam(wraith.getScoreboardName(), sb.getPlayerTeam("jm_rain_b"));
                MacePack wm = MacePack.LIVE.get(wraith.getUUID());
                if (wm != null) {
                    wm.habits.profile().override("offhand.riptide", 1);
                    wm.habits.profile().override("mace.riptideBias", 1.6);
                }
                PvpBench.configure(jaden, null, wraith.getUUID());
                PvpBench.configure(wraith, null, jaden.getUUID());
                PvpBench.release(jaden);
                PvpBench.release(wraith);
                began[0] = ctx.getTick();
                return;
            }
            ServerPlayer[] pair = {jaden, wraith};
            for (int i = 0; i < 2; i++) {
                ServerPlayer p = pair[i];
                if (p == null || !p.isAlive()) continue;
                boolean spin = p.isAutoSpinAttack();
                if (spin && !prevSpin[i]) launches[i]++;
                prevSpin[i] = spin;
                if (p.getOffhandItem().is(Items.TRIDENT)) offTrident[i]++;
                if (p.isFallFlying()) glides[i]++;
                double dist = Math.hypot(p.getX() - center.x, p.getZ() - center.z);
                maxDist[i] = Math.max(maxDist[i], dist);
                peakY[i] = Math.max(peakY[i], p.getY() - center.y);
                ServerPlayer opp = pair[1 - i];
                if (opp != null && opp.hurtTime > prevHurt[1 - i] && opp.getLastHurtByMob() == p) hits[i]++;
            }
            prevHurt[0] = jaden == null ? 0 : jaden.hurtTime;
            prevHurt[1] = wraith == null ? 0 : wraith.hurtTime;
            long elapsed = ctx.getTick() - began[0];
            boolean over = jaden == null || !jaden.isAlive() || wraith == null || !wraith.isAlive() || elapsed >= 600;
            if (!over) return;
            SoldierGameTests.log("RAIN-DUEL t=%d | Jaden_MAN: alive=%s hp=%.1f launches=%d offTrident=%d hits=%d glides=%d peakY=%.1f maxDist=%.1f | Wraith: alive=%s hp=%.1f launches=%d offTrident=%d hits=%d glides=%d peakY=%.1f maxDist=%.1f",
                    elapsed, jaden != null && jaden.isAlive(), jaden == null ? 0f : jaden.getHealth(), launches[0], offTrident[0], hits[0], glides[0], peakY[0], maxDist[0],
                    wraith != null && wraith.isAlive(), wraith == null ? 0f : wraith.getHealth(), launches[1], offTrident[1], hits[1], glides[1], peakY[1], maxDist[1]);
            level.setWeatherParameters(6000, 0, false, false);
            PvpBench.dismiss(server, "Jaden_MAN");
            PvpBench.dismiss(server, "wraithRiptide");
            GtFixtures.enemyTeam("jm_rain_a", false);
            GtFixtures.enemyTeam("jm_rain_b", false);
            ctx.assertTrue(launches[0] + launches[1] >= 1, "rain duel must trigger riptide launches: jaden=" + launches[0] + " wraith=" + launches[1]);
            ctx.assertTrue(maxDist[0] < 110 && maxDist[1] < 110, "elytra escape must stay bounded: maxDist=" + maxDist[0] + "/" + maxDist[1]);
            SoldierGameTests.finish(ctx);
        });
    }

    private static boolean has(List<ItemStack> items, Item item) { return items.stream().anyMatch(s -> s.is(item)); }
    private static boolean hasArrow(List<ItemStack> items) { return items.stream().anyMatch(s -> s.is(Items.ARROW) || s.is(Items.TIPPED_ARROW)); }
    private static boolean owns(ServerPlayer player, Item item) { return count(player, item) > 0; }
    private static int count(ServerPlayer player, Item item) { return SoldierGameTests.count(player, s -> s.is(item)); }
    private static int countArrows(ServerPlayer player) { return SoldierGameTests.count(player, s -> s.is(Items.ARROW) || s.is(Items.TIPPED_ARROW)); }
}
