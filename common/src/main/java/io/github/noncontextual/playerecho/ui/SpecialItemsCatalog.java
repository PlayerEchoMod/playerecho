package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitIds;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.WolfCannon;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/** Templates belong to this panel/server registry, never a static cross-world stack cache. */
public final class SpecialItemsCatalog {
    /**
     * icon = 领到手的真实外观（标题按它原样显示，作者 11-05）；note = 标题下一行说明。
     * token = 这一格是哪支军队的信物（别的格为 null）：信物不走 issue，走 Tokens.claim——这一格就是「带着的人明确要求重发」的手势
     *（作者 11-15 补充 1；design/army_model.md §2.3）
     */
    public record Entry(String note, ItemStack icon, Supplier<ItemStack> issue, boolean unique, String token, String leader) {
        Entry(String note, ItemStack icon, Supplier<ItemStack> issue, boolean unique) {
            this(note, icon, issue, unique, null, null);
        }

        /** 面板筛选用的分区（{@link #CAT_TOKEN} 等） */
        int category() {
            return token != null ? CAT_TOKEN : SpecialItemsCatalog.category(itemId(icon));
        }
    }

    /** 面板分区 */
    /** LEADERTOK1221（panel_1221.md）每位领袖一格：只有一位领袖的军队不写领袖，领到哪格就把军队换成哪位领袖 */
    private static void leaderTokens(List<Entry> out, net.minecraft.server.MinecraftServer server, String faction) {
        String label = LeaderArmy.labelOf(faction);
        List<String> ids = FactionDefs.leaderIds(faction);
        if (ids.size() <= 1) {
            String single = ids.isEmpty() ? null : ids.getFirst();
            out.add(new Entry(label + " 首领信物。重新领取后，现有的 " + label + " 军会解散，原来的信物失效",
                    Tokens.preview(server, faction), () -> ItemStack.EMPTY, true, faction, single));
            return;
        }
        for (String id : ids) {
            String who = FactionDefs.leader(faction, id).label();
            out.add(new Entry(label + " - " + who + " 的首领信物，按 " + who + " 开能力、出编制。重新领取后，现有的 " + label + " 军会解散，原来的信物失效",
                    Tokens.preview(server, faction), () -> ItemStack.EMPTY, true, faction, id));
        }
    }

    public static final int CAT_TOKEN = 0, CAT_UTILITY = 1, CAT_WEAPON = 2, CAT_SHIELD = 3, CAT_ARMOR = 4;

    private record Named(String source, ItemStack stack) {}
    private SpecialItemsCatalog() {}

    public static List<Entry> build(MinecraftServer server) {
        var errors = Kits.builtinErrors(server);
        if (!errors.isEmpty()) throw new IllegalStateException("默认特殊物品解析失败：" + errors);

        List<Entry> tokens = new ArrayList<>();
        List<Entry> utilities = new ArrayList<>();
        List<Entry> weapons = new ArrayList<>();
        List<Entry> shields = new ArrayList<>();
        List<Entry> armor = new ArrayList<>();

        // 1. 首领信物（NULL 固定在 0 号位，其余阵营按注册顺序紧随其后）
        leaderTokens(tokens, server, LeaderArmy.ROOT_KEYED);
        List<Entry> factionHorns = new ArrayList<>();
        for (String faction : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds()) {
            if (LeaderArmy.ROOT_KEYED.equals(faction)) continue;
            String label = LeaderArmy.labelOf(faction);
            leaderTokens(tokens, server, faction);
            if (FactionDefs.horn(faction) != FactionDefs.DREAM && !FactionDefs.deployFromTokenPanel(faction)) {
                FactionDefs.HornDef h = FactionDefs.horn(faction);
                String desc = h.airdrop()
                        ? label + " " + h.label() + "：让待命的编队从高空降落。没有鞘翅的 Bot 会缓降落地"
                        : label + " 号角：把待命的编队隐身送到目标附近。Bot 到达后自己穿上盔甲";
                factionHorns.add(new Entry(desc, SpokeSupplies.horn(faction), () -> SpokeSupplies.horn(faction), false));
            }
        }

        // 2. 特殊道具（钓竿/轨道炮类 -> 号角类 -> 其他功能道具）
        utilities.add(new Entry("珍珠投送竿：先绑定待命的编队，再右键方块，把编队送到那里", SpokeSupplies.rod(), SpokeSupplies::rod, false));
        utilities.add(new Entry("Mob Orbital：左键设置生物和药水效果，右键方块从高空投放", MobOrbital.rod(), MobOrbital::rod, false));
        utilities.add(new Entry("Stab Shot：右键方块发射轨道炮，从上往下垂直炸穿", OrbitalCannon.rod(OrbitalCannon.STAB), () -> OrbitalCannon.rod(OrbitalCannon.STAB), false));
        utilities.add(new Entry("Nuke Shot：右键方块发射轨道炮，按一圈一圈的圆环轰炸", OrbitalCannon.rod(OrbitalCannon.NUKE), () -> OrbitalCannon.rod(OrbitalCannon.NUKE), false));
        utilities.add(new Entry("Wolf Cannon：右键方块投放狼群。狼穿狼铠，带力量 II、速度 II 和抗火", WolfCannon.rod(WolfCannon.DEFAULT_COUNT), () -> WolfCannon.rod(WolfCannon.DEFAULT_COUNT), false));
        utilities.add(new Entry("NULL 想象号角：召来 _________，也可以把待命的编队隐身送到目标附近", SpokeSupplies.horn(), SpokeSupplies::horn, false));
        utilities.addAll(factionHorns);
        utilities.add(new Entry("成年鲑鱼。离开水也能存活，不受普通伤害", SpokeSupplies.fish(), SpokeSupplies::fish, false));
        utilities.add(new Entry("开发者工具，仅管理员可用", DevTools.tool(), DevTools::tool, false));

        // 3. 默认具名特殊物品：按 特殊道具 / 武器 / 盾牌 / 盔甲 分类，每类内再按细分类别（剑/斧/锤/矛/弓，头/胸/腿/脚/鞘翅）与名称排序
        List<Named> named = new ArrayList<>();
        for (String id : Kits.builtinIds(server)) {
            if (Kits.imported(id)) continue; // SPECIAL1212
            var defaults = Kits.builtinDefault(server, id);
            if (defaults == null) throw new IllegalStateException("缺少默认 Kit：" + id);
            collect(named, id, defaults);
            collect(named, id, Kits.builtinEnder(server, id));
        }
        if (named.isEmpty()) throw new IllegalStateException("未读到默认具名特殊物品");

        Comparator<Named> byTypeThenName = Comparator
                .comparingInt((Named n) -> subOrder(itemId(n.stack())))
                .thenComparing(n -> n.stack().getHoverName().getString().toLowerCase(Locale.ROOT))
                .thenComparing(Named::source);

        List<Named> namedUtil = new ArrayList<>();
        List<Named> namedWeapon = new ArrayList<>();
        List<Named> namedShield = new ArrayList<>();
        List<Named> namedArmor = new ArrayList<>();
        for (Named n : named) {
            int cat = category(itemId(n.stack()));
            if (cat == CAT_WEAPON) namedWeapon.add(n);
            else if (cat == CAT_SHIELD) namedShield.add(n);
            else if (cat == CAT_ARMOR) namedArmor.add(n);
            else namedUtil.add(n);
        }
        namedUtil.sort(byTypeThenName);
        namedWeapon.sort(byTypeThenName);
        namedShield.sort(byTypeThenName);
        namedArmor.sort(byTypeThenName);

        for (Named n : namedUtil) utilities.add(toEntry(n));
        for (Named n : namedWeapon) weapons.add(toEntry(n));
        for (Named n : namedShield) shields.add(toEntry(n));
        for (Named n : namedArmor) armor.add(toEntry(n));

        List<Entry> entries = new ArrayList<>(tokens.size() + utilities.size() + weapons.size() + shields.size() + armor.size());
        entries.addAll(tokens);
        entries.addAll(utilities);
        entries.addAll(weapons);
        entries.addAll(shields);
        entries.addAll(armor);
        return List.copyOf(entries);
    }

    private static Entry toEntry(Named item) {
        String note = item.stack().getItem().getName().getString() + " · 来自 " + item.source().replace(KitIds.PERSON, "");
        return new Entry(note, item.stack().copy(), () -> item.stack().copy(), false);
    }

    private static String itemId(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
    }

    /** 按物品路径归类：武器 / 盾牌 / 盔甲 / 其余归入特殊道具 */
    public static int category(String path) {
        if (path == null) return CAT_UTILITY;
        if (path.endsWith("_sword") || path.endsWith("_axe") || "mace".equals(path)
                || "trident".equals(path) || path.endsWith("_spear") || "bow".equals(path) || "crossbow".equals(path)) {
            return CAT_WEAPON;
        }
        if (path.endsWith("_helmet") || path.endsWith("_chestplate") || path.endsWith("_leggings")
                || path.endsWith("_boots") || "elytra".equals(path)) {
            return CAT_ARMOR;
        }
        return "shield".equals(path) ? CAT_SHIELD : CAT_UTILITY;
    }

    /** 同栏目内按细分类别排序：武器=剑/斧/锤/矛与三叉戟/弓/弩；盔甲=头/胸/腿/脚/鞘翅；道具=镐/铲/锄/钓竿/号角/其余 */
    public static int subOrder(String path) {
        if (path == null) return 99;
        // 武器
        if (path.endsWith("_sword")) return 10;
        if (path.endsWith("_axe")) return 20;
        if ("mace".equals(path)) return 30;
        if ("trident".equals(path) || path.endsWith("_spear")) return 40;
        if ("bow".equals(path)) return 50;
        if ("crossbow".equals(path)) return 60;
        // 盔甲与防具
        if (path.endsWith("_helmet")) return 10;
        if (path.endsWith("_chestplate")) return 20;
        if (path.endsWith("_leggings")) return 30;
        if (path.endsWith("_boots")) return 40;
        if ("elytra".equals(path)) return 50;
        // 特殊道具细分
        if (path.endsWith("_pickaxe")) return 10;
        if (path.endsWith("_shovel")) return 20;
        if (path.endsWith("_hoe")) return 30;
        if ("fishing_rod".equals(path)) return 40;
        if ("goat_horn".equals(path)) return 50;
        if ("totem_of_undying".equals(path)) return 60;
        return 90;
    }

    private static void collect(List<Named> out, String source, List<ItemStack> stacks) {
        if (stacks == null) return;
        for (var stack : stacks) {
            if (SupplyMarks.box(stack)) {
                collect(out, source, SupplyMarks.boxContentsCopy(stack));
                continue;
            }
            if (stack.isEmpty() || !stack.has(DataComponents.CUSTOM_NAME) || stack.is(Items.PLAYER_HEAD)
                    || SpecialItemText.marked(stack)) continue;
            if (out.stream().anyMatch(old -> ItemStack.isSameItemSameComponents(old.stack(), stack))) continue;
            out.add(new Named(source, stack.copyWithCount(1)));
        }
    }
}
