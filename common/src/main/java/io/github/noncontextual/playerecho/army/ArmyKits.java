package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class ArmyKits {
    private ArmyKits() {}

    public static FactionDefs.Era armyEra(ServerPlayer viewer) {
        String held = Tokens.handArmy(viewer);
        if (held == null) held = Tokens.heldArmy(viewer);
        LeaderArmy army = held == null ? LeaderArmy.forOwner(viewer.getUUID()) : LeaderArmy.byId(held);
        return army == null ? LeaderArmy.nullEra() : army.era();
    }

    public static final String TOKEN_ONLY = "没有装备，请在特殊物品页领取信物";

    public static String claim(ServerPlayer p, Kits.Kit kit) {
        if (Kits.DEV_LEADER.equals(kit.builtin())) return claimDev(p, kit);
        if (Kits.isTokenOnlyKit(kit.builtin())) return TOKEN_ONLY;
        String problem = Kits.eraProblem(p.level().getServer(), kit.builtin());
        if (problem != null) return problem;
        List<ItemStack> items = new ArrayList<>(kit.items());
        for (int i = 0; i < items.size(); i++) if (Tokens.isToken(items.get(i))) items.set(i, ItemStack.EMPTY);
        Kits.apply(p, items, kit.ender());
        return null;
    }

    /**
     * pecho_ui_1214 §4.2 Totem of Dev 整套：交付本人的个人装备，40 格只放信物。身上已有本人有效图腾就沿用，缺失才签发（重签会废掉身上那枚）；
     * 物品只经五参 apply 交付，其他有效信物与副手优先规则照旧。主背包与副手全被信物占满又需新发时先拒绝
     */
    static String claimDev(ServerPlayer p, Kits.Kit kit) {
        if (!Perm.kitClaim(p)) return Perm.KIT_DENIED;
        String no = Tokens.devProblem(p);
        if (no != null) return no;
        boolean full = Kits.isLeaderToken(p.getOffhandItem());
        for (int i = 0; i < 36 && full; i++) full = Kits.isLeaderToken(p.getInventory().getItem(i));
        LeaderArmy own = Tokens.personalArmy(p);
        boolean fresh = !Tokens.carries(p, own.faction);
        if (fresh && full) return "背包和副手都是信物，放不下新的 " + Tokens.devName(null);
        List<ItemStack> items = new ArrayList<>(kit.items());
        for (int i = 0; i < items.size(); i++) if (Tokens.isToken(items.get(i))) items.set(i, ItemStack.EMPTY);
        items.set(40, ItemStack.EMPTY);
        Kits.apply(p, items, kit.ender(), fresh ? Tokens.issue(p.level().getServer(), own) : ItemStack.EMPTY, own.faction);
        return null;
    }
}
