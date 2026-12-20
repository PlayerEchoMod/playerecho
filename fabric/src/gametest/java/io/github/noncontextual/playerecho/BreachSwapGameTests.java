package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import io.github.noncontextual.playerecho.world.WorldState;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * AC-BREACH-SWAP-1（0.9.3 F4，design/shield_axe_093.md F4）：真大脑、真输入、真伤害。Wraith 的主包只给锋利 V 剑和破甲 IV 锤，
 * 只开地面近战、出手表只留跳劈与疾跑一击；同一名兵依次打尸壳靶（自带的 2 点护甲清零，护甲与保护附魔按 LivingEntity 同一套算，同玩家），
 * 每轮开打前吃满、清药水效果、等排法落定：会切（breachSwap.use 1）/ 不会切（0）对下界合金 + 保护 IV ×4 交替各 3 轮，最后一轮会切对无甲。tier.quickSwap 钉 3。
 * 判据（按组合并）：会切的每次命中平均伤害 ≥ 不会切的 1.5 倍、连击间隔（见 Arm.cadenceMedian）中位不比不会切多 2 tick 以上、不会切与无甲两组锤命中 0 次。
 */
public class BreachSwapGameTests {
    private static final Map<UUID, Arm> ACTIVE = new HashMap<>();
    private static boolean registered;
    static final int HITS = 30, ARM_TICKS = 2200, STABLE = 40;
    /** 剑满冷却 12.5 tick、切锤最多再晚 2 tick；20 以上已是出手间停过 */
    static final int CADENCE = 20;

    private static final class Arm {
        final String name;
        final ServerPlayer actor;
        final List<Float> damage = new ArrayList<>();
        final List<Integer> at = new ArrayList<>();
        int maceHits, swordHits, smashes, now;
        float hp = Float.NaN;

        Arm(String name, ServerPlayer actor) {
            this.name = name;
            this.actor = actor;
        }

        double mean() {
            return damage.stream().mapToDouble(Float::doubleValue).average().orElse(0);
        }

        /** 合并时外面直接填；没填时按 at 算 */
        final List<Integer> gaps = new ArrayList<>();

        List<Integer> intervals() {
            if (!gaps.isEmpty()) return gaps;
            List<Integer> d = new ArrayList<>();
            for (int i = 1; i < at.size(); i++) d.add(at.get(i) - at.get(i - 1));
            return d;
        }

        double meanInterval() {
            return intervals().stream().mapToInt(Integer::intValue).average().orElse(Double.NaN);
        }

        double medianInterval() {
            return median(intervals());
        }

        /**
         * 连击间隔（&lt; CADENCE tick：出手后没停顿、冷却一满就再出手）的中位。切锤的代价只落在这一段：切回剑让攻击计时比不切晚 ≤ 2 tick
         * （design/shield_axe_093.md F4 第 2 条）。全部间隔是双峰：连击 13–17、停顿后 20–80（跳劈节奏、重新贴近），连击约占一半，
         * 全体中位落在两峰之间来回跳，同一代码各轮差 −9 … +9（fix/batch2-mace 11-15 每提交 10 轮实测），量不出切锤的代价
         */
        double cadenceMedian() {
            return median(cadence());
        }

        List<Integer> cadence() {
            return intervals().stream().filter(x -> x < CADENCE).toList();
        }

        private static double median(List<Integer> src) {
            List<Integer> d = new ArrayList<>(src);
            d.sort(null);
            return d.isEmpty() ? Double.NaN : d.size() % 2 == 1 ? d.get(d.size() / 2) : (d.get(d.size() / 2 - 1) + d.get(d.size() / 2)) / 2.0;
        }

        String line() {
            return String.format(Locale.ROOT, "%s hits=%d mace=%d sword=%d smash=%d meanDmg=%.3f medianInterval=%.1f dmg=%s at=%s",
                    name, damage.size(), maceHits, swordHits, smashes, mean(), medianInterval(), damage, at);
        }
    }

    private static void register() {
        if (registered) return;
        registered = true;
        ServerLivingEntityEvents.AFTER_DAMAGE.register((victim, source, base, taken, blocked) -> {
            Arm arm = ACTIVE.get(victim.getUUID());
            if (arm == null || source.getEntity() != arm.actor || taken <= 0 || blocked) return;
            if (source.is(DamageTypes.MACE_SMASH)) {
                arm.smashes++;
                return;
            }
            if (!source.is(DamageTypes.PLAYER_ATTACK)) return;
            // 原版伤害结算之中：手上是出手那一下的物品（下一 tick 才切回剑）
            if (arm.actor.getMainHandItem().is(Items.MACE)) arm.maceHits++;
            else arm.swordHits++;
            // 实际掉血（护甲、保护之后）：回调里的血量减上一次记下的血量；尸壳不回血
            float now = victim.getHealth();
            arm.damage.add(arm.hp - now);
            arm.hp = now;
            arm.at.add(arm.now);
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_breach_swap", structure = "fakesoldiers-gametest:arena", maxTicks = 18000)
    public void ac_breach_swap_1(GameTestHelper ctx) {
        register();
        var root = WorldState.root();
        var saved = root.has(KitStore.KEY) ? root.get(KitStore.KEY).deepCopy() : null;
        Runnable restore = () -> {
            if (saved == null) root.remove(KitStore.KEY);
            else root.add(KitStore.KEY, saved.deepCopy());
        };
        String kit = "troop:null_wraith.spoke";
        String[] name = {null};
        int[] phase = {0}, began = {0}, arm = {0}, stable = {0};
        Husk[] target = {null};
        // 会切 / 不会切交替三轮（命中间隔受跳劈节奏的停顿影响、单轮噪声大，按组合并），最后一轮无甲
        int[] kind = {0, 1, 0, 1, 0, 1, 2};
        Arm[] arms = new Arm[kind.length];
        String[] armNames = {"A_netheriteP4_swap", "B_netheriteP4_noSwap", "C_bare_swap"};
        LeaderPanelGameTests.run(ctx, "gt_breach_swap", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            try {
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    KitStore.removeOverride(root, kit);
                    ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(10.5, 1, 12.5)), -90,
                            TroopFixture.WRAITH, leader.getUUID(), false, 4), "spawn wraith");
                    name[0] = BotSpawning.lastSpawned;
                    phase[0] = 1;
                    return false;
                }
                var unit = NullArmy.units().get(name[0]);
                var actor = unit == null ? null : server.getPlayerList().getPlayer(unit.id);
                if (actor == null || actor.tickCount < 4) return false;
                ctx.assertTrue(actor.isAlive(), "wraith alive");
                if (phase[0] == 1) {
                    if (tick < 80 || !actor.connection.hasClientLoaded() || HostFetch.of(actor).busy() || InventoryInput.inventoryOpen(actor)
                            || BrainProbe.of(unit).legacy("shadow.mace.loadout.active()", Boolean.class)) return false;
                    var ench = server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
                    ItemStack breach = new ItemStack(Items.MACE);
                    breach.enchant(ench.getOrThrow(Enchantments.BREACH), 4);
                    // 两击之间的总血差计入后一击，火焰附加、俯冲等额外伤害会污染对照。
                    var sword = new ItemStack(Items.NETHERITE_SWORD);
                    sword.enchant(ench.getOrThrow(Enchantments.SHARPNESS), 5);
                    var inv = actor.getInventory();
                    for (int i = 0; i < 36; i++) inv.setItem(i, ItemStack.EMPTY);
                    inv.setItem(0, breach);
                    inv.setItem(1, sword);
                    actor.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
                    actor.getEnderChestInventory().clearContent();
                    var h = unit.habits.profile();
                    h.override("tier.quickSwap", 3);
                    for (String c : List.of("elytraDive", "windJumpSmash:height", "windJumpSmash:approach", "windJumpSmash:moving", "pearlWind:height",
                            "pearlWind:approach", "lungeChase", "windLunge:entry", "elytraSpear", "groundMelee", "pursue"))
                        h.overridePref("mace", c, c.equals("groundMelee") ? 1 : c.equals("pursue") ? 1e-9 : 0);
                    for (String c : List.of("critTiming", "sprintHit", "plainHit", "hitSelect", "tradeHit", "pCrit", "kbDisplacement", "hitBait", "axeBreak", "backstab"))
                        h.overridePref("engage", c, c.equals("critTiming") || c.equals("sprintHit") ? 1 : 0);
                    began[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    // 每组开打前：吃饱（排法只在满饱食时把破甲锤留在快捷栏，同换属性那一条），等整理排法（LoadoutPlan 锤兵排法：会剑切破甲锤的
                    // 破甲锤进 8 格）落定——快照里破甲锤在快捷栏、背包事务空闲，连续 STABLE tick
                    // 三组都先让排法把破甲锤放上快捷栏（B 组开打时再改成不会切；交战中敌人在近处，排法不动快捷栏）
                    unit.habits.profile().override("breachSwap.use", 1);
                    actor.getFoodData().setFoodLevel(20);
                    actor.getFoodData().setSaturation(20);
                    var snap = BrainProbe.of(unit).legacy("shadow.mace.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
                    boolean ready = snap != null && (snap.mace.maceBreach >= 0 || snap.mace.mace >= 0 && snap.mace.breach > 0) && !HostFetch.of(actor).busy() && !InventoryInput.inventoryOpen(actor)
                            && !BrainProbe.of(unit).legacy("shadow.mace.loadout.active()", Boolean.class);
                    stable[0] = ready ? stable[0] + 1 : 0;
                    ctx.assertTrue(tick - began[0] < 600, "AC-BREACH-SWAP-1: breach mace never settled on the hotbar (breachInv "
                            + (snap == null ? -9 : snap.mace.maceBreachInv) + ", food " + actor.getFoodData().getFoodLevel() + ")");
                    if (stable[0] < STABLE) return false;
                    SoldierGameTests.log("AC-BREACH-SWAP-1 breach mace on hotbar slot %d after %d ticks", snap.mace.maceBreach >= 0 ? snap.mace.maceBreach : snap.mace.mace, tick - began[0]);
                    stable[0] = 0;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    // 开一组：新靶、按组设习惯、下令打它
                    unit.habits.profile().override("breachSwap.use", kind[arm[0]] == 1 ? 0 : 1);
                    // 三组同条件：清掉身上的药水效果与残留喷溅药水（防止 Wraith 补给或自溅隐身污染无甲靶）
                    actor.removeAllEffects();
                    for (int i = 0; i < 36; i++) if (actor.getInventory().getItem(i).is(Items.SPLASH_POTION)) actor.getInventory().setItem(i, ItemStack.EMPTY);
                    if (actor.getOffhandItem().is(Items.SPLASH_POTION)) actor.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
                    target[0] = SoldierGameTests.dummy(ctx, new Vec3(12.5, 1, 12.5));
                    target[0].getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                    target[0].getAttribute(Attributes.ARMOR).setBaseValue(0);
                    if (kind[arm[0]] < 2) armour(ctx, target[0]);
                    arms[arm[0]] = new Arm(armNames[kind[arm[0]]] + "#" + arm[0], actor);
                    arms[arm[0]].hp = target[0].getHealth();
                    ACTIVE.put(target[0].getUUID(), arms[arm[0]]);
                    LeaderArmy.nul().attack(List.of(LeaderArmy.nul().squads[4]), target[0], server.getTickCount(), true);
                    began[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                Arm a = arms[arm[0]];
                a.now = tick;
                if ((tick - began[0]) % 100 == 0) diagnose(a, tick - began[0], actor, unit, target[0]);
                ctx.assertTrue(tick - began[0] < ARM_TICKS, "AC-BREACH-SWAP-1 arm " + a.name + " did not land " + HITS + " hits: " + a.line());
                if (a.damage.size() < HITS) return false;
                SoldierGameTests.log("AC-BREACH-SWAP-1 %s ticks=%d", a.line(), tick - began[0]);
                ACTIVE.remove(target[0].getUUID());
                target[0].discard();
                target[0] = null;
                if (++arm[0] < kind.length) {
                    began[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                Arm sw = pool("A_netheriteP4_swap", arms, kind, 0, actor), no = pool("B_netheriteP4_noSwap", arms, kind, 1, actor), bare = pool("C_bare_swap", arms, kind, 2, actor);
                double ratio = sw.mean() / no.mean();
                SoldierGameTests.log("AC-BREACH-SWAP-1 result (pooled %d/%d/%d hits): mean dmg/hit swap %.3f vs no swap %.3f ratio %.2f; median interval swap %.1f vs no swap %.1f (means %.1f / %.1f); mace hits swap %d/%d, no swap %d, bare %d",
                        sw.damage.size(), no.damage.size(), bare.damage.size(), sw.mean(), no.mean(), ratio, sw.medianInterval(), no.medianInterval(), sw.meanInterval(), no.meanInterval(),
                        sw.maceHits, sw.damage.size(), no.maceHits, bare.maceHits);
                ctx.assertTrue(sw.maceHits > 0, "AC-BREACH-SWAP-1: never swapped against netherite: " + sw.line());
                ctx.assertTrue(ratio >= 1.5, "AC-BREACH-SWAP-1: damage ratio " + ratio + " < 1.5");
                SoldierGameTests.log("AC-BREACH-SWAP-1 cadence (gaps < %d) median swap %.1f (n=%d) vs no swap %.1f (n=%d)", CADENCE, sw.cadenceMedian(), sw.cadence().size(), no.cadenceMedian(), no.cadence().size());
                ctx.assertTrue(sw.cadence().size() >= 10 && no.cadence().size() >= 10, "AC-BREACH-SWAP-1: too few back-to-back hits to compare (" + sw.cadence().size() + " / " + no.cadence().size() + ")");
                ctx.assertTrue(sw.cadenceMedian() <= no.cadenceMedian() + 2, "AC-BREACH-SWAP-1: back-to-back hit interval median " + sw.cadenceMedian() + " vs " + no.cadenceMedian());
                ctx.assertTrue(no.maceHits == 0, "AC-BREACH-SWAP-1: breachSwap.use 0 still swapped: " + no.line());
                ctx.assertTrue(bare.maceHits == 0, "AC-BREACH-SWAP-1: swapped against an unarmoured target: " + bare.line());
                restore.run();
                return true;
            } catch (RuntimeException failure) {
                if (target[0] != null) {
                    ACTIVE.remove(target[0].getUUID());
                    target[0].discard();
                }
                restore.run();
                throw failure;
            }
        });
    }

    /** 同一类的几轮合并：伤害、锤 / 剑命中次数相加，命中间隔各轮内部算好再并（不跨轮） */
    private static Arm pool(String name, Arm[] arms, int[] kind, int k, ServerPlayer actor) {
        Arm p = new Arm(name, actor);
        for (int i = 0; i < arms.length; i++) {
            if (kind[i] != k || arms[i] == null) continue;
            p.damage.addAll(arms[i].damage);
            p.maceHits += arms[i].maceHits;
            p.swordHits += arms[i].swordHits;
            p.smashes += arms[i].smashes;
            p.gaps.addAll(arms[i].intervals());
        }
        return p;
    }

    /** 下界合金四件、每件保护 IV */
    private static void armour(GameTestHelper ctx, Husk h) {
        var ench = ctx.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        Item[] items = {Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS};
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (int i = 0; i < 4; i++) {
            ItemStack s = new ItemStack(items[i]);
            s.enchant(ench.getOrThrow(Enchantments.PROTECTION), 4);
            h.setItemSlot(slots[i], s);
            h.setDropChance(slots[i], 0);
        }
    }

    private static void diagnose(Arm a, int elapsed, ServerPlayer actor, BotUnit unit, Husk target) {
        var s = BrainProbe.of(unit).legacy("shadow.mace.snap", io.github.noncontextual.playerecho.brain.core.Snapshot.class);
        var t = s == null ? null : s.target();
        StringBuilder inv = new StringBuilder();
        for (int i = 0; i < 36; i++) {
            var st = actor.getInventory().getItem(i);
            if (st.is(Items.MACE) || i < 9) inv.append(i).append('=').append(st.isEmpty() ? "-" : st.getItem().toString().replace("minecraft:", ""))
                    .append(st.is(Items.MACE) ? st.getEnchantments().toString().replaceAll("[^A-Za-z0-9:=,{} ]", "") : "").append(' ');
        }
        var bs = BrainProbe.of(unit).legacy("shadow.crit.breach", io.github.noncontextual.playerecho.brain.skill.melee.BreachSwap.class);
        SoldierGameTests.log("AC-BREACH-SWAP-1-SWAP %s asked=%d swaps=%d lastMiss=%s hurt=%s progress=%s", a.name, bs == null ? -1 : bs.asked, bs == null ? -1 : bs.swaps,
                bs == null ? "?" : bs.miss, t == null ? "-" : t.hurtTime, s == null ? "-" : s.self.attackProgress);
        SoldierGameTests.log("AC-BREACH-SWAP-1-DIAG %s elapsed=%d hand=%s slot=%d ground=%s dist=%.2f hits=%d mace=%d targetHp=%.1f targetInvis=%s/%s targetFx=%s maceBreach=%d mace=%d breach=%d breachInv=%d heavy=%s inv=[%s] why=%s",
                a.name, elapsed, actor.getMainHandItem().getItem(), actor.getInventory().getSelectedSlot(), actor.onGround(), actor.distanceTo(target),
                a.damage.size(), a.maceHits, target.getHealth(), target.isInvisible(), target.hasEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY), target.getActiveEffects(),
                s == null ? -9 : s.mace.maceBreach, s == null ? -9 : s.mace.mace, s == null ? -9 : s.mace.breach,
                s == null ? -9 : s.mace.maceBreachInv, t == null ? "-" : String.valueOf(t.heavyArmor), inv, io.github.noncontextual.playerecho.brain.BrainSystem.why(actor.getUUID()));
    }
}
