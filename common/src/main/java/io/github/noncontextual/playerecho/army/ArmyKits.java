package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIssue;
import io.github.noncontextual.playerecho.kits.KitPacks;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

public final class ArmyKits {
    private ArmyKits() {}

    public static FactionDefs.Leader armyPreset(ServerPlayer viewer) {
        String held = Tokens.handArmy(viewer);
        if (held == null) held = Tokens.heldArmy(viewer);
        LeaderArmy army = held == null ? LeaderArmy.forOwner(viewer.getUUID()) : LeaderArmy.byId(held);
        return army == null ? LeaderArmy.nullPreset() : army.preset();
    }

    public static final String TOKEN_ONLY = "没有装备，请在主面板「成为领袖」领取信物";

    /** 只换装备（Bot、命令、召唤页换装走这里）；身份与信物只由显式领取改变（decouple_1213 第 14 条） */
    public static String claim(ServerPlayer p, Kits.Kit kit) {
        if (KitPacks.DEV_LEADER.equals(kit.builtin())) return claimDev(p, kit);
        if (KitIssue.isTokenOnlyKit(kit.builtin())) return TOKEN_ONLY;
        String problem = Kits.eraProblem(p.level().getServer(), kit.builtin());
        if (problem != null) return problem;
        KitIssue.apply(p, gear(kit), kit.ender());
        return null;
    }

    /** 首领 kit 这一下对信物做什么：issue = 连同信物一起发；cell = 格子说明与回执里的那句。不是首领 kit 为 null */
    public record TokenStep(String faction, boolean issue, String cell) {}

    public static TokenStep tokenStep(ServerPlayer p, Kits.Kit kit) {
        FactionDefs.Leader leader = kit.isBuiltin() ? FactionDefs.leaderKitOwner(kit.builtin()) : null;
        if (leader == null) return null;
        LeaderArmy army = LeaderArmy.of(leader.faction());
        boolean mine = Tokens.carries(p, army.faction);
        return step(army.faction, army.label(), mine, mine ? null : Tokens.plan(p, army), tokensFull(p), KitIssue.isTokenOnlyKit(kit.builtin()));
    }

    /**
     * kit_token_oneclick_1216 §2：自己带着 = 不重发；别人在线带着、Boss 控制 = 不发；会解散一支有兵的军队 = 不发（解散只在「成为领袖」点两次）；
     * 其余（没有信物、没人带着 = 接管）照 Tokens.plan 发。不发时普通首领 kit 照样换装备，仅发信物的 kit 什么都不做
     */
    static TokenStep step(String faction, String label, boolean mine, Tokens.Plan plan, boolean full, boolean tokenOnly) {
        String gearOnly = tokenOnly ? "" : "：只换装备";
        if (mine) return new TokenStep(faction, false, "你带着 " + label + " 信物" + gearOnly);
        if (plan.branch() == Tokens.Branch.REFUSED) return new TokenStep(faction, false, plan.cell() + gearOnly);
        if (plan.confirm()) return new TokenStep(faction, false, "重发 " + label + " 信物会解散军队，去主面板「成为领袖」领" + gearOnly);
        if (full) return new TokenStep(faction, false, "背包和副手都是信物，放不下 " + label + " 信物" + gearOnly);
        return new TokenStep(faction, true, plan.cell());
    }

    /** refused 不为空 = 什么都没做；receipt = 动作栏回执 */
    public record Claimed(String refused, String receipt) {}

    /**
     * 装备列表与时期页左键（kit_token_oneclick_1216）：首领 kit 连同本阵营信物一次领。信物走 Tokens.claim，与「成为领袖」、give totem 同一条；
     * 新信物经五参 apply 进副手（副手已是别的信物时进背包空格）
     */
    public static Claimed claimWithToken(ServerPlayer p, Kits.Kit kit) {
        TokenStep step = tokenStep(p, kit);
        if (step == null) {
            String refused = claim(p, kit);
            return new Claimed(refused, refused == null ? Kits.claimReceipt(kit) : null);
        }
        boolean tokenOnly = KitIssue.isTokenOnlyKit(kit.builtin());
        if (tokenOnly && !step.issue()) return new Claimed(step.cell(), null);
        String problem = tokenOnly ? null : Kits.eraProblem(p.level().getServer(), kit.builtin());
        if (problem != null) return new Claimed(problem, null);
        ItemStack token = ItemStack.EMPTY;
        if (step.issue()) {
            Tokens.Claim c = Tokens.claim(p, LeaderArmy.of(step.faction()), false, false);
            if (c.done()) token = c.token();
            else if (tokenOnly) return new Claimed(c.line(), null);
        }
        if (tokenOnly) return new Claimed(null, "已领取 " + token.getHoverName().getString() + "（" + Tokens.toHand(p, token) + "）");
        String name = token.getHoverName().getString();
        KitIssue.apply(p, gear(kit), kit.ender(), token, step.faction());
        if (!token.isEmpty()) toMainHand(p, step.faction());
        String note = token.isEmpty() ? "；" + step.cell() : "，并领取 " + name + (step.faction().equals(Tokens.validArmy(p.getMainHandItem())) ? "（主手）"
                : step.faction().equals(Tokens.validArmy(p.getOffhandItem())) ? "（副手，拿到主手才能右键）" : "（背包）");
        return new Claimed(null, Kits.claimReceipt(kit) + note);
    }

    private static List<ItemStack> gear(Kits.Kit kit) {
        List<ItemStack> items = new ArrayList<>(kit.items());
        for (int i = 0; i < items.size(); i++) if (Tokens.isToken(items.get(i))) items.set(i, ItemStack.EMPTY);
        return items;
    }

    /** 主背包与副手全是信物：新信物没有地方放 */
    private static boolean tokensFull(ServerPlayer p) {
        boolean full = KitIssue.isLeaderToken(p.getOffhandItem());
        for (int i = 0; i < 36 && full; i++) full = KitIssue.isLeaderToken(p.getInventory().getItem(i));
        return full;
    }

    /**
     * pecho_ui_1214 §4.2 Totem of Dev 整套：交付本人的个人装备，40 格只放信物。身上已有本人有效图腾就沿用，缺失才签发（重签会废掉身上那枚）；
     * 物品只经五参 apply 交付，其他有效信物与副手优先规则照旧。主背包与副手全被信物占满又需新发时先拒绝
     */
    static String claimDev(ServerPlayer p, Kits.Kit kit) {
        if (!Perm.kitClaim(p)) return Perm.KIT_DENIED;
        String no = Tokens.devProblem(p);
        if (no != null) return no;
        LeaderArmy own = Tokens.personalArmy(p);
        boolean fresh = !Tokens.carries(p, own.faction);
        if (fresh && tokensFull(p)) return "背包和副手都是信物，放不下新的 " + Tokens.devName(null);
        List<ItemStack> items = gear(kit);
        items.set(40, ItemStack.EMPTY);
        KitIssue.apply(p, items, kit.ender(), fresh ? Tokens.issue(p.level().getServer(), own) : ItemStack.EMPTY, own.faction);
        if (fresh) toMainHand(p, own.faction);
        return null;
    }

    /** 信物只认主手右键（TOKHAND1219）：发进副手的，主手空着就挪过去 */
    private static void toMainHand(ServerPlayer p, String faction) {
        if (!p.getMainHandItem().isEmpty() || !faction.equals(Tokens.validArmy(p.getOffhandItem()))) return;
        p.setItemInHand(InteractionHand.MAIN_HAND, p.getOffhandItem());
        p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
    }
}
