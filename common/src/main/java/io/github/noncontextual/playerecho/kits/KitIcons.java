package io.github.noncontextual.playerecho.kits;

import io.github.noncontextual.playerecho.world.SkinBundle;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.item.component.TooltipDisplay;
import java.util.List;
import java.util.UUID;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/** Kit 与 Bot 在面板上的图标 */
public final class KitIcons {
    private KitIcons() {}

    /** 复制完整组件，避免盾旗帜、胸甲纹饰在面板上丢失（顺序：花纹盾 → 纹饰胸甲 → 普通胸甲）。 */
    static ItemStack kitPreview(List<ItemStack> items) {
        if (items == null) return null;
        for (ItemStack item : items) if (item.is(Items.SHIELD) && emblem(item)) return item.copyWithCount(1);
        ItemStack chestFallback = null;
        for (ItemStack item : items) {
            var equipment = item.get(DataComponents.EQUIPPABLE);
            if (equipment == null || equipment.slot() != EquipmentSlot.CHEST || ItemCaps.glider(item)) continue;
            if (item.get(DataComponents.TRIM) != null) return item.copyWithCount(1);
            if (chestFallback == null) chestFallback = item.copyWithCount(1);
        }
        return chestFallback;
    }

    /** Bot 默认头像回退图标：从套装中提取带花纹盾牌或纹饰胸甲，供 PanelHeads 共用。 */
    public static ItemStack gearIcon(MinecraftServer server, UUID owner, String kitRef) {
        if (server == null || kitRef == null) return null;
        Kits.Kit kit = Kits.spawnKit(server, KitPacks.kitId(kitRef), owner);
        if (kit == null) return null;
        ItemStack gear = kitPreview(kit.items());
        return gear == null ? null : panelIcon(gear);
    }

    /** generation_1206 §2 KI1 */
    static boolean emblem(ItemStack shield) {
        var patterns = shield.get(DataComponents.BANNER_PATTERNS);
        return patterns != null && !patterns.layers().isEmpty() || shield.get(DataComponents.BASE_COLOR) != null;
    }

    /** 说明框只留按钮的名字和操作提示：旗帜图案、底色、武器的攻击属性行、头颅的「动态」皮肤行、药水效果行不显示（只是面板按钮，kit 里真实物品的说明照原版） */
    public static ItemStack panelIcon(ItemStack icon) {
        icon.set(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT.withHidden(DataComponents.BANNER_PATTERNS, true)
                .withHidden(DataComponents.BASE_COLOR, true).withHidden(DataComponents.ATTRIBUTE_MODIFIERS, true)
                .withHidden(DataComponents.PROFILE, true).withHidden(DataComponents.TRIM, true).withHidden(DataComponents.INSTRUMENT, true)
                .withHidden(DataComponents.ENCHANTMENTS, true)
                .withHidden(DataComponents.CHARGED_PROJECTILES, true).withHidden(DataComponents.POTION_CONTENTS, true));
        return icon;
    }

    /** panel_layout_pass §3b */
    /** 兵种 Bot 的面板图标：icon = Bot 定义的 icon 物品（ontology §1.3 从兵种表移来，PresetCatalog.unitIcon 查表）；null 为盾 */
    public static ItemStack unitIcon(MinecraftServer server, String icon) {
        return panelIcon(icon == null ? new ItemStack(Items.SHIELD) : Kits.parseItem(server, icon, 1));
    }

    /**
     * 内置 kit 的面板图标（2026-10-26 作者：不取第一件物品）；不认识的 id 返回 null。角色 kit = 该角色的头（预下载皮肤，见 head）；
     * 领袖与人物 kit = 那名玩家的头（{@link #person}，作者 11-17「凡是领袖/玩家全部用头像」，design/faction_kits.md §6.1）；非人物兵种按生效套装取盾或装备胸甲（作者 11-18，§6.0）；
     * 其余势力 kit 的图标在 kits/index.json 的 icon。地图预设 7 套 10-31 移除（作者「以后 kit 不再从地图读取」），图标随之删除。
     */
    public static ItemStack builtinIcon(MinecraftServer server, String id) {
        var pack = KitPacks.pack(id);
        if (pack != null) return pack.icon(server);
        if (id == null) return null; // DEVICON1213
        if (KitPacks.DEV_LEADER.equals(id)) return new ItemStack(Items.TOTEM_OF_UNDYING);
        String person = person(id);
        if (person != null) return personHead(person, skinEra(id));
        if (Kits.troopId(id)) {
            ItemStack gear = kitPreview(Kits.effective(server, id));
            if (gear != null) return gear;
        }
        var row = BuiltinKits.row(id);
        return row == null || row.def().icon() == null ? null : PackKits.stack(server, row.def().icon(), "$.icon");
    }

    /** 这套 kit 的人用哪个时期的本地覆盖皮（皮肤表 skin_cards.json 的个体卡，G1.1）；没有为 null */
    public static String skinEra(String id) {
        if (id == null) return null;
        return io.github.noncontextual.playerecho.world.SkinCards.get().era(person(id), id);
    }

    /** 内置 kit 是哪名玩家的（列表图标用他的头）：kits/index.json 的 person；兵种与公会标准 kit 没有人，为 null */
    public static String person(String id) {
        var row = BuiltinKits.row(id);
        return row != null ? row.person() : id != null && id.startsWith(KitIds.PERSON) ? personName(id) : null;
    }

    /** person:&lt;XXX&gt;.&lt;Y&gt; 是谁：目录里写了 person 的取它，其余取 XXX */
    public static String personName(String id) {
        var row = BuiltinKits.row(id);
        return row != null && row.person() != null ? row.person() : PresetDefs.accountName(KitIds.family(id).substring(KitIds.PERSON.length()));
    }

    public static ResolvableProfile headProfile(String name) {
        return headProfile(name, null);
    }

    /** era picks that period's override signature for vanilla clients (SkinBundle.textures) */
    public static ResolvableProfile headProfile(String name, String era) {
        GameProfile bundled = SkinBundle.get().headProfile(name, era);
        if (bundled != null) return ResolvableProfile.createResolved(KitFamilies.playerProfile(bundled));
        return PlayerNames.encodable(name) ? ResolvableProfile.createUnresolved(name)
                : ResolvableProfile.createResolved(KitFamilies.playerProfile(SkinBundle.placeholder(name)));
    }

    public static ItemStack playerHead(ServerPlayer player) {
        ItemStack head = new ItemStack(Items.PLAYER_HEAD);
        head.set(DataComponents.PROFILE, ResolvableProfile.createResolved(player.getGameProfile()));
        return head;
    }

    public static ItemStack personHead(String name, String era) {
        ItemStack head = new ItemStack(Items.PLAYER_HEAD);
        head.set(DataComponents.PROFILE, personHeadProfile(name, era));
        return head;
    }

    public static ResolvableProfile personHeadProfile(String name, String era) {
        GameProfile fixed = Kits.host == null ? null : Kits.host.personProfile(name);
        ResolvableProfile profile = fixed == null ? headProfile(name, era) : ResolvableProfile.createResolved(KitFamilies.playerProfile(fixed));
        return era == null ? profile : ResolvableProfile.createResolved(SkinBundle.withEra(profile.partialProfile(), era));
    }

    static final String ICON = "icon";
    /** 自建 kit 设过的图标（只记物品种类），没设或认不出为 null */
    static ItemStack customIcon(String id) {
        Identifier key = id == null ? null : Identifier.tryParse(id);
        return key != null && BuiltInRegistries.ITEM.containsKey(key) ? new ItemStack(BuiltInRegistries.ITEM.getValue(key)) : null;
    }

    public static boolean rename(MinecraftServer server, UUID owner, int index, String name) {
        List<Kits.Kit> kits = Kits.list(server, owner);
        if (index < 0 || index >= kits.size() || kits.get(index).isBuiltin()) return false;
        Kits.Kit k = kits.get(index);
        return Kits.persist(owner, root -> Kits.writeCustom(server, root, new Kits.Kit(name, k.items(), k.ender(), null, k.kitClass(), false, k.no(), k.iconId())));
    }
}
