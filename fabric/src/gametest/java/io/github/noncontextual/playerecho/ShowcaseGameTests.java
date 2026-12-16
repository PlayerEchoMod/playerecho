package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.unit.UnitFixtures;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.github.noncontextual.playerecho.army.GtBot;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.Proficiencies;
import io.github.noncontextual.playerecho.army.Styles;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.escape.WebEscape;
import io.github.noncontextual.playerecho.brain.skill.reflex.MaceWeb;
import io.github.noncontextual.playerecho.dev.PvpBench;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.unit.MacePack;
import io.github.noncontextual.playerecho.unit.Position;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;

/** 九场共用一个 Bot 定义。只改对手、地形和开场状态，观察真实动作。 */
public class ShowcaseGameTests {
    @GameTest(environment = "fakesoldiers-gametest:showcase_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520, required = false)
    public void showcase_1(GameTestHelper ctx) { new Round(ctx, 1, Kit.ALL).start(); }

    @GameTest(environment = "fakesoldiers-gametest:showcase_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520, required = false)
    public void showcase_2(GameTestHelper ctx) { new Round(ctx, 2, Kit.ALL).start(); }

    @GameTest(environment = "fakesoldiers-gametest:showcase_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520, required = false)
    public void showcase_3(GameTestHelper ctx) { new Round(ctx, 3, Kit.ALL).start(); }

    @GameTest(environment = "fakesoldiers-gametest:showcase_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520, required = false)
    public void showcase_4(GameTestHelper ctx) { new Round(ctx, 4, Kit.ALL).start(); }

    @GameTest(environment = "fakesoldiers-gametest:showcase_5", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520, required = false)
    public void showcase_5(GameTestHelper ctx) { new Round(ctx, 5, Kit.ALL).start(); }

    @GameTest(environment = "fakesoldiers-gametest:showcase_6", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520, required = false)
    public void showcase_6(GameTestHelper ctx) { new Round(ctx, 6, Kit.ALL).start(); }

    @GameTest(environment = "fakesoldiers-gametest:showcase_7", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520, required = false)
    public void showcase_7(GameTestHelper ctx) { new Round(ctx, 7, Kit.ALL).start(); }

    @GameTest(environment = "fakesoldiers-gametest:showcase_8", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520, required = false)
    public void showcase_8(GameTestHelper ctx) { new Round(ctx, 8, Kit.ALL).start(); }

    @GameTest(environment = "fakesoldiers-gametest:showcase_9", structure = "fakesoldiers-gametest:arena_open", maxTicks = 520, required = false)
    public void showcase_9(GameTestHelper ctx) { new Round(ctx, 9, Kit.ALL).start(); }

    private enum Kit {
        ALL("showcase_kit"), CART("mace_web_cart_kit"), LANDING("mace_landing_kit");
        final String file;
        Kit(String file) { this.file = file; }
    }

    static void defence(GameTestHelper ctx, boolean cart) {
        new Round(ctx, 6, cart ? Kit.CART : Kit.LANDING).start();
    }

    private static Styles.Style style(Kit kit) {
        Map<String, JsonElement> habits = new LinkedHashMap<>();
        for (String key : List.of("knock", "crit", "skirmish", "bow", "crossbow", "mace", "tntCart", "chase", "dragonWait"))
            habits.put("style." + key, new JsonPrimitive(1));
        for (String key : List.of("offhand.riptide", "webPlay.use", "webPlay.hit", "firework.mace"))
            habits.put(key, new JsonPrimitive(1));
        habits.put("maceDef.response.web", new JsonPrimitive(kit == Kit.CART ? 1.5 : 1));
        habits.put("maceDef.response.landingWeb", new JsonPrimitive(kit == Kit.LANDING ? 1.5 : 1));
        return new Styles.Style("全装备", "minecraft:mace", Players.DEFAULT_BOT, habits,
                Map.of("engage.axeBreak", 1.0, "maceOpener.windJump", 1.0, "maceOpener.elytra", 1.0,
                        "maceOpener.pearlWind", 1.0, "maceOpener.ground", 1.0), List.of());
    }

    private static void spawn(GameTestHelper ctx, Kit kit, String name, Vec3 at) {
        var world = ctx.getLevel();
        var owner = UUID.nameUUIDFromBytes(("gametest:" + kit.file).getBytes(StandardCharsets.UTF_8));
        try (var in = ShowcaseGameTests.class.getResourceAsStream("/" + kit.file + ".json")) {
            var row = JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(in), StandardCharsets.UTF_8)).getAsJsonObject();
            io.github.noncontextual.playerecho.kits.KitFixtures.checkShared(world.getServer(), row);
            var prof = new Proficiencies.Proficiency("满档", "minecraft:diamond", new JsonPrimitive(3), 0, Map.of());
            String ref = GtBot.custom(owner, name, row, style(kit), prof);
            var bot = GtBot.select(owner, ref, null, null, null, null, 0);
            ctx.assertTrue(bot.member(world, ctx.absoluteVec(at), -90, Position.bot(ref, 1), true), "spawn " + ref);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static final Vec3 HOME = new Vec3(31.5, 1, 40.5);
    private static final List<Item> TRACK = List.of(Items.WIND_CHARGE, Items.CROSSBOW, Items.BOW, Items.ENDER_PEARL,
            Items.GOLDEN_APPLE, Items.WATER_BUCKET, Items.COBWEB, Items.FLINT_AND_STEEL);

    private static final class Round {
        final GameTestHelper ctx;
        final int scene;
        final Kit kit;
        final String name;
        final Map<Item, Integer> stats = new HashMap<>();
        final Map<String, Integer> uses = new LinkedHashMap<>();
        final Map<String, Integer> selected = new LinkedHashMap<>();
        final Vec3 home;
        LivingEntity foe;
        ServerPlayer[] player;
        ServerPlayer actor;
        Vec3 target;
        DiveForecast.Body dive;
        long began = -1;
        int hits, carts, nets, counters, trapAge, mined, selfNets;
        float hp;
        double damage;
        String primary;
        boolean spin, glide, cooling, cut, falling, hit, done;
        BlockPos webCell;

        Round(GameTestHelper ctx, int scene, Kit kit) {
            this.ctx = ctx;
            this.scene = scene;
            this.kit = kit;
            name = kit == Kit.ALL ? "GtShowcase" : kit == Kit.CART ? "GtWebCart" : "GtWebLanding";
            home = ctx.absoluteVec(HOME);
        }

        void start() {
            if (!GtBots.requireCarpet(ctx)) return;
            SoldierGameTests.reset(ctx, 121300 + scene);
            SoldierGameTests.arena(ctx, 24);
            Vec3 rel = HOME.add(switch (scene) {
                case 1 -> 3;
                case 4 -> 24;
                case 6 -> kit == Kit.CART ? 0 : 6;
                case 7 -> -5;
                default -> 4;
            }, scene == 2 ? 2 : scene == 6 ? 20 : 0, 0);
            target = ctx.absoluteVec(rel);
            if (scene == 2) GtFixtures.fillQuiet(ctx, 35, 1, 39, 37, 2, 41, Blocks.STONE);
            if (scene == 5) GtFixtures.fillQuiet(ctx, 28, 1, 37, 34, 1, 43, Blocks.WATER);
            if (scene == 1 || scene == 6) {
                player = MaceDefenceGameTests.diver(ctx, rel, scene == 6, false);
            } else if (scene != 8 && scene != 9) {
                var dummy = SoldierGameTests.dummy(ctx, rel);
                dummy.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                dummy.addTag("sr.enemy");
                foe = dummy;
            }
            spawn(ctx, kit, name, HOME);
            ctx.failIfEver(this::tick);
        }

        void begin() {
            PvpBench.configure(actor, null, foe == null ? null : foe.getUUID());
            if (scene == 1) foe.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            if (scene == 6) {
                double dx = target.x - home.x;
                dive = new DiveForecast.Body(dx, target.y - home.y, 0, dx == 0 ? 0 : -MaceDefenceGameTests.lobVx(dx, 20), 0, 0);
            }
            if (scene == 7) {
                actor.setHealth(6);
                var pursuer = (net.minecraft.world.entity.monster.zombie.Husk) foe;
                pursuer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
                pursuer.setNoAi(false);
                pursuer.setTarget(actor);
            }
            if (scene == 8) {
                actor.snapTo(home.add(0, 20, 0), -90, 0);
                actor.setOnGround(false);
                actor.setDeltaMovement(0, -0.4, 0);
            }
            if (scene == 9) {
                mined = actor.getStats().getValue(Stats.BLOCK_MINED.get(Blocks.COBWEB));
                trap();
            }
            for (Item item : TRACK) stats.put(item, used(item));
            carts = count(Items.TNT_MINECART);
            hp = foe == null ? 0 : foe.getHealth();
            PvpBench.release(actor);
            began = ctx.getTick();
        }

        void trap() {
            webCell = actor.blockPosition();
            ctx.getLevel().setBlockAndUpdate(webCell, Blocks.COBWEB.defaultBlockState());
            cut = false;
            trapAge = 0;
        }

        int used(Item item) { return actor.getStats().getValue(Stats.ITEM_USED.get(item)); }
        int count(Item item) { return SoldierGameTests.count(actor, stack -> stack.is(item)); }
        void record(String skill) { uses.merge(skill, 1, Integer::sum); }
        boolean seen(String skill) { return uses.containsKey(skill); }

        void tick() {
            if (done) return;
            if (began < 0) {
                actor = PvpBench.online(ctx.getLevel().getServer(), name);
                if (player != null) foe = player[0];
                if (actor == null || actor.tickCount < 25 || player != null && foe == null) return;
                begin();
                return;
            }
            long age = ctx.getTick() - began;
            if (foe != null) damage();
            if (!actor.isAlive() || actor.isRemoved()) { finish(); return; }
            if (scene == 1) shield();
            if (scene == 6) descend(age);
            observe();
            if (age >= 340 || foe != null && !foe.isAlive() || scene == 9 && seen("cutWeb")
                    || kit == Kit.LANDING && seen("landingWeb")
                    || scene == 8 && falling && actor.onGround()) finish();
        }

        void shield() {
            ServerPlayer enemy = player[0];
            float yaw = (float) (Math.toDegrees(Math.atan2(actor.getZ() - enemy.getZ(), actor.getX() - enemy.getX())) - 90);
            enemy.snapTo(target, yaw, 0);
            enemy.setYHeadRot(yaw);
            enemy.setYBodyRot(yaw);
            enemy.setOnGround(true);
            BotInput.of(enemy).release(enemy);
            BotInput.holdUse(enemy);
            boolean cd = enemy.getCooldowns().isOnCooldown(enemy.getOffhandItem());
            if (cd && !cooling && actor.getMainHandItem().is(Items.NETHERITE_AXE)) record("axeBreak");
            cooling = cd;
        }

        void descend(long age) {
            ServerPlayer enemy = player[0];
            if (age > 3 && dive.y() > 0) dive = DiveForecast.ballisticStep(dive);
            Vec3 pos = home.add(dive.x(), Math.max(0, dive.y()), dive.z());
            enemy.snapTo(pos, 90, 60);
            enemy.setYHeadRot(90);
            enemy.setOnGround(dive.y() <= 0);
            if (!hit && dive.y() > 0 && dive.vy() < 0 && enemy.distanceTo(actor) <= 2.5
                    && !ctx.getLevel().getBlockState(enemy.blockPosition()).is(Blocks.COBWEB)
                    && !ctx.getLevel().getBlockState(actor.blockPosition().above()).is(Blocks.COBWEB)) {
                enemy.fallDistance = 20 - dive.y();
                enemy.attack(actor);
                hit = true;
            }
        }

        void damage() {
            float now = foe.getHealth();
            var src = foe.getLastDamageSource();
            if (now < hp && src != null && src.getEntity() == actor) {
                hits++;
                damage += hp - now;
                if (src.is(DamageTypes.MACE_SMASH)) record("maceSmash");
                if (src.is(DamageTypeTags.IS_EXPLOSION) && seen("tntCart")) record("cartBlast");
            }
            hp = now;
        }

        void observe() {
            var probe = BrainProbe.of(actor);
            String choice = probe.primarySkill();
            if (choice != null && !choice.equals(primary)) selected.merge(choice, 1, Integer::sum);
            primary = choice;
            var report = BotInput.of(actor).report;
            if (report.attack == Snapshot.Outcome.EXECUTED && report.hitEntity && actor.getMainHandItem().is(Items.NETHERITE_SWORD))
                record(seen("axeBreak") ? "swordFollow" : "sword");
            var pack = MacePack.LIVE.get(actor.getUUID());
            boolean windJump = pack != null && UnitFixtures.state(pack).startsWith("windJumpSmash");
            if (actor.isAutoSpinAttack() && !spin && !actor.onGround()) record("riptide");
            spin = actor.isAutoSpinAttack() && !actor.onGround();
            if (actor.isFallFlying() && !glide) record("elytra");
            glide = actor.isFallFlying();
            boolean air = !actor.onGround() && actor.getY() > home.y;
            for (Item item : TRACK) {
                int now = used(item);
                int n = now - stats.put(item, now);
                if (n <= 0) continue;
                String key = item == Items.WIND_CHARGE ? windJump ? "windJumpSmash" : "wind"
                        : item == Items.CROSSBOW ? "crossbow" : item == Items.BOW ? "flameBow"
                        : item == Items.ENDER_PEARL ? "pearl" : item == Items.GOLDEN_APPLE ? "goldenApple"
                        : item == Items.WATER_BUCKET ? "water" : item == Items.COBWEB ? "web" : "flint";
                uses.merge(key, n, Integer::sum);
            }
            int now = count(Items.TNT_MINECART);
            if (now < carts) {
                uses.merge("tntCart", carts - now, Integer::sum);
            }
            carts = now;
            if (scene == 6) {
                MaceWeb route = probe.legacy("shadow.maceDefence.web()", MaceWeb.class);
                if (route != null) {
                    if (route.selfNets() > selfNets) record("selfWeb");
                    selfNets = route.selfNets();
                    if (route.landingNets() > nets) record("landingWeb");
                    nets = route.landingNets();
                    if (route.counterCarts() > counters) record("selfWebCart");
                    counters = route.counterCarts();
                }
            }
            if (scene == 8 && (air || falling)) {
                falling |= air;
                if (seen("water") && !seen("waterClutch")) record("waterClutch");
                if (seen("web") && !seen("webClutch")) record("webClutch");
            }
            if (scene == 9) {
                var escape = probe.legacy("shadow.webEscape", WebEscape.class);
                cut |= escape != null && escape.branch() == WebEscape.Branch.CUT;
                if (!ctx.getLevel().getBlockState(webCell).is(Blocks.COBWEB)) {
                    if (cut && (actor.getStats().getValue(Stats.BLOCK_MINED.get(Blocks.COBWEB)) > mined
                            || escape != null && escape.done[WebEscape.Branch.CUT.ordinal()] > 0)) record("cutWeb");
                    else if (++trapAge >= 40 && actor.onGround() && !actor.isInWater()) trap();
                }
            }
        }

        boolean passed() {
            if (kit == Kit.CART) return seen("selfWeb") && seen("pearl") && seen("selfWebCart") && seen("tntCart") && seen("flameBow");
            if (kit == Kit.LANDING) return seen("landingWeb");
            return switch (scene) {
                case 1 -> seen("axeBreak");
                case 2 -> seen("windJumpSmash");
                case 3 -> seen("tntCart");
                case 4 -> seen("crossbow") || seen("flameBow") || seen("elytra");
                case 5 -> seen("riptide");
                case 6 -> seen("landingWeb") || seen("selfWebCart");
                case 7 -> seen("goldenApple") || seen("pearl");
                case 8 -> seen("waterClutch") || seen("webClutch");
                case 9 -> seen("cutWeb");
                default -> false;
            };
        }

        void finish() {
            done = true;
            String id = kit == Kit.ALL ? "showcase_" + scene : kit.file;
            StringJoiner skills = new StringJoiner(",", "", "").setEmptyValue("none");
            uses.forEach((k, v) -> skills.add(k + "=" + v));
            int total = uses.entrySet().stream().filter(e -> !Set.of("selfWeb", "selfWebCart", "landingWeb", "waterClutch",
                    "webClutch", "cartBlast").contains(e.getKey())).mapToInt(Map.Entry::getValue).sum();
            ModLog.LOG.info(String.format(Locale.ROOT, "[%s] %s skill=%s uses=%d hits=%d dmg=%.2f",
                    kit == Kit.ALL ? "showcase" : "mace-def", id, skills, total, hits, damage));
            if (kit == Kit.ALL) append(id, skills.toString(), total, hits, damage, selected);
            ctx.assertTrue(passed(), id + " uses=" + uses + " selected=" + selected);
            SoldierGameTests.finish(ctx);
        }
    }

    private static synchronized void append(String id, String skills, int total, int hits, double damage, Map<String, Integer> selected) {
        Path path = Path.of("showcase_results.tsv");
        try {
            String head = !Files.exists(path) || Files.size(path) == 0 ? "scene\tskill\tuses\thits\tdmg\tselected\n" : "";
            Files.writeString(path, head + String.format(Locale.ROOT, "%s\t%s\t%d\t%d\t%.2f\t%s%n",
                    id, skills, total, hits, damage, selected), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
