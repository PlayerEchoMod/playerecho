package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.brain.core.DiveForecast;
import io.github.noncontextual.playerecho.brain.skill.reflex.MaceDefence;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** 0.9.4 F7 重锤兵主手举盾（design/shield_axe_093.md F7，AC-MACE-SHIELD-1） */
public class MaceShieldGameTests {
    private static void log(String fmt, Object... args) {
        SoldierGameTests.log(fmt, args);
    }

    static boolean shieldInMain(ServerPlayer p) {
        return p.getMainHandItem().is(Items.SHIELD);
    }

    static boolean raisingMain(ServerPlayer p) {
        return p.isUsingItem() && p.getUsedItemHand() == InteractionHand.MAIN_HAND && p.getUseItem().is(Items.SHIELD);
    }

    /** 优先使用快捷栏已有的盾，装备夹具缺盾时放进第一个空格。 */
    static int giveShield(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) if (inv.getItem(i).is(Items.SHIELD)) return i;
        for (int i = 0; i < 9; i++)
            if (inv.getItem(i).isEmpty()) {
                inv.setItem(i, new ItemStack(Items.SHIELD));
                return i;
            }
        // 老排版快捷栏满了：从右往左换掉第一件不是武器 / 保命物 / 起飞物的（末影箱、方块、食物、镐…），记一行
        for (int i = 8; i >= 0; i--) {
            ItemStack st = inv.getItem(i);
            if (st.is(Items.MACE) || st.is(net.minecraft.tags.ItemTags.AXES) || st.is(net.minecraft.tags.ItemTags.SWORDS)
                    || st.is(Items.TOTEM_OF_UNDYING) || st.is(Items.GOLDEN_APPLE) || st.is(Items.ENCHANTED_GOLDEN_APPLE) || st.is(Items.ENDER_PEARL)
                    || st.is(Items.WIND_CHARGE) || st.is(Items.FIREWORK_ROCKET) || st.is(Items.ELYTRA)) continue;
            log("AC-MACE-SHIELD-1 fixture: hotbar %d %s -> shield", i, st.getItem());
            inv.setItem(i, new ItemStack(Items.SHIELD));
            return i;
        }
        return -1;
    }

    /** 内置默认 kit（不是测试钉的老排版）快捷栏里盾在哪格；没有为 −1 */
    static int kitHasShield(GameTestHelper ctx, String id) {
        var items = io.github.noncontextual.playerecho.kits.Kits.builtinDefault(ctx.getLevel().getServer(), id);
        if (items == null) return -1;
        for (int i = 0; i < 9; i++) if (items.get(i).is(Items.SHIELD)) return i;
        return -1;
    }

    /** 指挥官 kit 拿掉起飞 / 搭路的物品（风弹、珍珠、烟花、鞘翅、方块）：钉在原地的兵只走地面，不开空战段（空战段持 CARRIER 时锤视图的防锤不跑） */
    static void groundOnly(ServerPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(Items.WIND_CHARGE) || s.is(Items.ENDER_PEARL) || s.is(Items.FIREWORK_ROCKET) || s.is(Items.ELYTRA)
                    || s.getItem() instanceof net.minecraft.world.item.BlockItem) inv.setItem(i, ItemStack.EMPTY);
        }
    }

    /**
     * AC-MACE-SHIELD-1 (a)：档 3 指挥官（自带 kit，开局检查盾在快捷栏），持锤者从头顶 12 格、水平偏 0.3–1.2 格随机方向竖直落下，
     * 接触那一 tick 按原版锤击（暴击 1.5 ×（6 + 下落加成））结算一次。组 0 习惯开 n = 20、组 1 习惯关 n = 20
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_mace_shield_drop", structure = "fakesoldiers-gametest:arena_open", maxTicks = 9000)
    public void ac_mace_shield_drop(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        drop(ctx, 9401, new int[]{20, 20}, new double[]{1, 0}, 3);
    }

    /** AC-MACE-SHIELD-1 (c)：档 0（习惯开）同夹具 n = 10，盾从没拿到主手 */
    @GameTest(environment = "fakesoldiers-gametest:ac_mace_shield_tier0", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_mace_shield_tier0(GameTestHelper ctx) {
        if (!GtBots.requireCarpet(ctx)) return;
        drop(ctx, 9403, new int[]{10}, new double[]{1}, 0);
    }

    private static void drop(GameTestHelper ctx, long seed, int[] trials, double[] use, int tier) {
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 24);
        MaceDefence.enabled = true;
        Random rnd = new Random(seed);
        Vec3 home = new Vec3(20.5, 1, 40.5);
        double height = 12;
        SoldierGameTests.spawn(ctx, home, -90f, TroopFixture.COMMANDER, null);
        ServerPlayer[] dv = MaceDefenceGameTests.diver(ctx, home.add(0.6, height, 0), true);
        ServerPlayer[] bot = {null};
        boolean[] configured = {false};
        int groups = trials.length;
        MaceDefence.Listener lst = new MaceDefence.Listener() {
            @Override
            public void decided(long tick, MaceDefence.Choice c, boolean totem, double damage, int eta) {
                log("AC-MACE-SHIELD-1 decided t=%d choice=%s damage=%.1f eta=%d", tick, c, damage, eta);
            }
        };
        GtInput.maceDefenceLog = lst;
        int[] phase = {0}, age = {0}, group = {0}, done = new int[groups], inTime = new int[groups], blockedN = new int[groups], shieldTicks = new int[groups],
                offhandBad = {0}, kitSlot = {-1};
        double[] dmg = new double[groups];
        double[] off = {0.6, 0};
        long[] contactAt = {-1}, raiseAt = {-1};
        int[] homeSlot = {-1};
        List<Integer> back = new ArrayList<>(), lead = new ArrayList<>();
        DiveForecast.Body[] st = {null};
        double[] fall = {0};
        ctx.failIfEver(() -> {
            if (bot[0] == null) GtInput.maceDefenceLog = lst;
            if (dv[0] == null) return;
            ServerPlayer diver = dv[0];
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            if (u == null) return;
            Vec3 at = ctx.absoluteVec(home);
            var h = u.habits.profile();
            if (!configured[0]) {
                configured[0] = true;
                kitSlot[0] = kitHasShield(ctx, "troop:null_commander.spoke");
                int js = kitHasShield(ctx, "troop:null_commander.jamato"), ss = kitHasShield(ctx, "person:slicee.null");
                log("AC-MACE-SHIELD-1 builtin kits: shield on hotbar slot null:commander %d, jamato:commander %d, null:slicee %d; fixture offhand %s",
                        kitSlot[0], js, ss, p.getOffhandItem().getItem());
                ctx.assertTrue(kitSlot[0] == 4 && js == 4 && ss == 3, "builtin mace kits without the hotbar shield");
                groundOnly(p);
                ctx.assertTrue(giveShield(p) >= 0, "no free hotbar slot for the shield");
                h.override("tier.maceDefence", tier);
                h.override("maceDef.height", 3);
                h.override("maceDef.mainTotemUse", 0);
                h.override("maceDef.response.sidestep", 0);
                h.override("maceDef.response.cover", 0);
            }
            if (group[0] >= groups) return;
            h.override("maceShield.use", use[group[0]]);
            if (!p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) offhandBad[0]++;
            p.snapTo(at, p.getYRot(), p.getXRot());
            p.setDeltaMovement(Vec3.ZERO);
            p.setOnGround(true);
            for (EquipmentSlot es : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND})
                p.getItemBySlot(es).setDamageValue(0);
            for (int i = 0; i < 9; i++) if (p.getInventory().getItem(i).is(Items.SHIELD)) p.getInventory().getItem(i).setDamageValue(0);
            if (shieldInMain(p)) shieldTicks[group[0]]++;
            int g = group[0];
            age[0]++;
            switch (phase[0]) {
                case 0 -> {
                    if (age[0] == 1) {
                        double r = 0.3 + 0.9 * rnd.nextDouble(), a = rnd.nextDouble() * 2 * Math.PI;
                        off[0] = r * Math.cos(a);
                        off[1] = r * Math.sin(a);
                        p.setHealth(p.getMaxHealth());
                        p.setAbsorptionAmount(0);
                        p.getFoodData().setFoodLevel(20);
                    }
                    diver.snapTo(at.add(off[0], height, off[1]), 0, 90);
                    diver.setOnGround(false);
                    if (age[0] >= 40) {
                        phase[0] = 1;
                        age[0] = 0;
                        st[0] = new DiveForecast.Body(off[0], height, off[1], 0, 0, 0);
                        fall[0] = 0;
                        raiseAt[0] = -1;
                        homeSlot[0] = p.getInventory().getSelectedSlot();
                    }
                }
                case 1 -> {
                    if (raiseAt[0] < 0 && raisingMain(p)) raiseAt[0] = ctx.getTick();
                    DiveForecast.Body n = DiveForecast.ballisticStep(st[0]);
                    if (n.y() < st[0].y()) fall[0] += st[0].y() - n.y();
                    st[0] = n;
                    diver.snapTo(at.add(n.x(), n.y(), n.z()), 0, 90);
                    diver.setOnGround(false);
                    if (fall[0] > DiveForecast.MIN_FALL && DiveForecast.eyeToBox(n.x(), n.y() + DiveForecast.EYE, n.z(), 0, 0, 0) <= DiveForecast.REACH || n.y() <= 0) {
                        var sw = (ServerLevel) p.level();
                        float before = p.getHealth() + p.getAbsorptionAmount();
                        boolean up = p.isBlocking(), main = raisingMain(p);
                        p.invulnerableTime = 0;
                        float raw = (float) (1.5 * (DiveForecast.MACE_BASE + DiveForecast.maceBonus(fall[0])));
                        p.hurtServer(sw, p.damageSources().mace(diver), raw);
                        float taken = before - (p.getHealth() + p.getAbsorptionAmount());
                        long now = ctx.getTick();
                        boolean ok = main && up && raiseAt[0] >= 0 && now - raiseAt[0] >= 5;
                        if (ok) inTime[g]++;
                        if (up) blockedN[g]++;
                        if (raiseAt[0] >= 0) lead.add((int) (now - raiseAt[0]));
                        dmg[g] += taken;
                        done[g]++;
                        log("AC-MACE-SHIELD-1 group=%d use=%.0f tier=%d trial=%d off=(%.2f,%.2f) fall=%.2f raw=%.1f taken=%.2f blocking=%s mainShield=%s raise-lead=%d yaw=%.1f head=%.1f",
                                g, use[g], tier, done[g], off[0], off[1], fall[0], raw, taken, up, main, raiseAt[0] < 0 ? -1 : now - raiseAt[0], p.getYRot(), p.getYHeadRot());
                        p.setHealth(p.getMaxHealth());
                        contactAt[0] = now;
                        phase[0] = 2;
                        age[0] = 0;
                    }
                }
                default -> {
                    // 落地：他站在旁边地上（防锤看到着地，这一段结束）
                    diver.snapTo(at.add(off[0] * 2.5, 0, off[1] * 2.5), 0, 0);
                    diver.setOnGround(true);
                    // 武器回到手上 = 主手不再是盾（切回的格之后兵自己照常换武器，不按格号判）
                    if (contactAt[0] >= 0 && raiseAt[0] >= 0 && !shieldInMain(p)) {
                        back.add((int) (ctx.getTick() - contactAt[0]));
                        contactAt[0] = -1;
                    }
                    if (age[0] >= 40) {
                        if (contactAt[0] >= 0 && raiseAt[0] >= 0) back.add(999);
                        contactAt[0] = -1;
                        phase[0] = 0;
                        age[0] = 0;
                        if (done[g] >= trials[g]) group[0]++;
                    }
                }
            }
            if (group[0] >= groups) {
                Collections.sort(back);
                Collections.sort(lead);
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < groups; k++)
                    sb.append(String.format(java.util.Locale.ROOT, " | group %d (maceShield.use %.0f, tier %d): in time %d/%d, blocking at contact %d/%d, damage per smash %.2f, main-hand shield ticks %d",
                            k, use[k], tier, inTime[k], done[k], blockedN[k], done[k], dmg[k] / Math.max(1, done[k]), shieldTicks[k]));
                GtInput.maceDefenceLog = null;
                log("AC-MACE-SHIELD-1 summary%s | raise lead (contact - raise) %s | back to weapon after contact %s | offhand not totem ticks %d",
                        sb, lead, back, offhandBad[0]);
                ctx.assertTrue(offhandBad[0] == 0, "offhand was not the totem for " + offhandBad[0] + " ticks");
                for (int k = 0; k < groups; k++) {
                    if (use[k] > 0 && tier >= 1) {
                        ctx.assertTrue(inTime[k] >= 0.8 * done[k], "main-hand shield raised >= 5 ticks before contact " + inTime[k] + "/" + done[k]);
                        int quick = 0;
                        // 接触后：看到他落地（视图延迟 ≤ 6）+ 这段结束 + 收尾 SHIELD_AFTER 4 + 切格（≤ 3 次）≈ 11–16 tick；线 20
                        for (int b : back) if (b <= 20) quick++;
                        ctx.assertTrue(quick >= 0.9 * back.size(), "weapon back within 20 ticks " + quick + "/" + back.size());
                    } else {
                        ctx.assertTrue(shieldTicks[k] == 0, "shield in the main hand for " + shieldTicks[k] + " ticks with habit off / tier 0");
                    }
                }
                SoldierGameTests.finish(ctx);
            }
        });
    }

    /** AC-MACE-SHIELD-1 (b)：没有头上的威胁，习惯开的档 3 指挥官（完整 kit）对拿剑的尸壳地面打 600 tick，盾从没拿到主手 */
    @GameTest(environment = "fakesoldiers-gametest:ac_mace_shield_ground", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1400)
    public void ac_mace_shield_ground(GameTestHelper ctx) {
        SoldierGameTests.reset(ctx, 9402);
        SoldierGameTests.arena(ctx, 24);
        var dummy = SoldierGameTests.dummy(ctx, new Vec3(24.5, 1, 40.5));
        dummy.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_SWORD));
        SoldierGameTests.spawn(ctx, new Vec3(20.5, 1, 40.5), -90f, TroopFixture.COMMANDER, null);
        ServerPlayer[] bot = {null};
        long[] start = {-1};
        int[] shieldTicks = {0}, hits = {0}, offhandBad = {0};
        float[] last = {1024};
        ctx.failIfEver(() -> {
            if (bot[0] == null && (bot[0] = SoldierGameTests.unit(ctx)) == null) return;
            ServerPlayer p = bot[0];
            BotUnit u = NullArmy.soldier(p.getUUID());
            if (u == null) return;
            if (start[0] < 0) {
                start[0] = ctx.getTick();
                u.habits.profile().override("tier.maceDefence", 3);
                u.habits.profile().override("maceShield.use", 1);
                var h = u.habits.profile();
                for (String opener : List.of("elytraDive", "windJumpSmash:height", "windJumpSmash:approach", "windJumpSmash:moving",
                        "pearlWind:height", "pearlWind:approach", "lungeChase", "windLunge:entry", "elytraSpear")) h.overridePref("mace", opener, 0);
                h.overridePref("mace", "groundMelee", 1);
                h.overridePref("mace", "pursue", 1);
                ctx.assertTrue(giveShield(p) >= 0, "no free hotbar slot for the shield");
            }
            if (shieldInMain(p)) shieldTicks[0]++;
            if (!p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) offhandBad[0]++;
            if (dummy.getHealth() < last[0]) hits[0]++;
            dummy.setHealth(1024);
            last[0] = dummy.getHealth();
            if (ctx.getTick() - start[0] < 600) return;
            log("AC-MACE-SHIELD-1 (b) ground fight 600 ticks: main-hand shield ticks %d, hits on the dummy %d, offhand not totem ticks %d", shieldTicks[0], hits[0], offhandBad[0]);
            ctx.assertTrue(shieldTicks[0] == 0, "shield taken to the main hand without a threat above: " + shieldTicks[0] + " ticks");
            ctx.assertTrue(hits[0] > 0, "the soldier never fought the dummy");
            SoldierGameTests.finish(ctx);
        });
    }
}
