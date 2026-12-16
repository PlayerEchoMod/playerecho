package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.access.Perm;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Display stacks never enter the cursor; issuance only fills an already empty main-inventory slot.
 * 底行按 design/panel_rules.md 守则 7：45 返回装备列表、48 / 50 翻页。领取没有可调参数（R4′，作者 11-08）：点了直接领，NULL 信物也一样。
 */
public final class SpecialItemsPanel extends PanelMenu {
    public static final int SIZE=PanelClick.SIZE,PER_PAGE=PanelClick.LIST,TOTEM=0,BACK=PanelClick.BACK,PREV=PanelClick.PREV,NEXT=PanelClick.NEXT;
    private final SimpleContainer display;
    final List<SpecialItemsCatalog.Entry> entries;
    private int page;
    /** 上一次点击提示过「再点一次」的信物格（哪支军队）；点别的任何一格就作废 */
    private String confirmToken, armed;

    private SpecialItemsPanel(int id,Inventory inventory,ServerPlayer viewer,SimpleContainer display,List<SpecialItemsCatalog.Entry> entries) {
        super(MenuType.GENERIC_9x6,id,inventory,display,PanelClick.ROWS,viewer);
        this.display=display;this.entries=entries;render();
    }
    public static void open(ServerPlayer player) {
        final List<SpecialItemsCatalog.Entry> entries;
        try { entries=SpecialItemsCatalog.build(player.level().getServer()); }
        catch(RuntimeException failure) {
            ModLog.LOG.error("读取特殊物品失败",failure);
            LeaderNotify.actionBar(player,"特殊物品读取失败，请查看日志");return;
        }
        PanelMenu.show(player, Component.literal(PanelTitle.SPECIAL),
                (id, inventory) -> new SpecialItemsPanel(id, inventory, player, new SimpleContainer(SIZE), entries));
    }
    public void refresh(){render();broadcastChanges();}
    public int page(){return page;}
    public int pages(){return (entries.size()+PER_PAGE-1)/PER_PAGE;}

    @Override protected boolean raw(int slot,int button,ClickType action){armed=confirmToken;confirmToken=null;return false;}
    // 一套点法（PanelClick）：全是动作 / 入口格，右键什么都不做
    @Override protected PanelClick.Kind kindAt(int slot){
        if(slot<PER_PAGE&&banner(page*PER_PAGE+slot))return PanelClick.Kind.EDITABLE; // TOKBANNER1213
        return slot==BACK||slot==PREV||slot==NEXT||slot<PER_PAGE&&page*PER_PAGE+slot<entries.size()?PanelClick.Kind.ACTION:null;
    }
    private boolean banner(int index){
        return index<entries.size()&&entries.get(index).token()!=null&&io.github.noncontextual.playerecho.army.TokenBanners.customizable(entries.get(index).token());
    }
    // 只有管理员能领（作者 11-06 夜，不看 kitclaim、不提示）：特殊物品含 NULL 信物，拿到就能当首领（群友报非 op 从这里领到了物品）
    @Override protected boolean opOnly(int slot,PanelClick.Click click){return slot<PER_PAGE;}
    @Override protected String opRefusal(int slot){return "";}
    @Override protected boolean onClick(int slot,PanelClick.Click click) {
        if(slot==BACK){KitPanel.open(viewer);return true;}
        if(slot==PREV||slot==NEXT) {
            page=PanelClick.turnPage(page,pages(),slot);
            refresh();return true;
        }
        int index=page*PER_PAGE+slot;
        if(click.right()){TokenBannerPage.open(viewer,entries.get(index).token());return true;} // TOKBANNER1213
        if(entries.get(index).token()!=null)claimToken(entries.get(index).token(),armed);else issue(index);
        refresh();return true;
    }
    /**
     * 信物格：别人带着 → 拒绝一行字；会解散一支有兵的军队 → 第一次只提示，同一格再点一次才执行；否则当场发。
     * 投放顺序：背包主区空格 → 副手空位 → 满包时直接掉落在玩家脚边。
     */
    private void claimToken(String faction,String armed) {
        Tokens.Claim claim=Tokens.claim(viewer,LeaderArmy.of(faction),faction.equals(armed),false);
        if(!claim.done()) {
            if(claim.branch()!=Tokens.Branch.REFUSED)confirmToken=faction;
            LeaderNotify.actionBar(viewer,claim.line());return;
        }
        deliver(claim.token());
    }
    /** 投放顺序：副手空位优先（setStackInHand(OFF_HAND)）→ 主背包 0..35 空格 → 都满时原版掉落在脚边 */
    private void deliver(ItemStack item) {
        String name=item.getHoverName().getString();
        if(viewer.getOffhandItem().isEmpty()) {
            viewer.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,item);
            viewer.getInventory().setChanged();
            viewer.inventoryMenu.broadcastChanges();
            LeaderNotify.actionBar(viewer,"已领取 "+name+"（副手）");
            return;
        }
        for(int i=0;i<36;i++) {
            if(viewer.getInventory().getItem(i).isEmpty()) {
                viewer.getInventory().setItem(i,item);
                viewer.getInventory().setChanged();
                viewer.inventoryMenu.broadcastChanges();
                LeaderNotify.actionBar(viewer,"已领取 "+name);
                return;
            }
        }
        viewer.drop(item,false);
        LeaderNotify.actionBar(viewer,"已领取 "+name+"（背包已满，掉落在脚边）");
    }
    private boolean issue(int index) {
        ItemStack item=entries.get(index).issue().get();
        deliver(item);
        return true;
    }
    /**
     * 首领工具格多写一行它属于哪支军队（作者 11-17「law 的号角和 spoke 的号角不一样」）：工具只替标记的那支军队做事，
     * 用的时候按那支军队的信物与时期判，领的时候不判（roles_boundaries 规则 1、2）。不是首领工具为 null
     */
    private String owner(ItemStack stack) {
        if(!ArmyToolItem.isTool(stack))return null;
        String army=ArmyToolItem.army(stack),label=LeaderArmy.labelOf(army);
        return Tokens.carries(viewer,army)?"属于 "+label+" 军（你带着它的信物）":"属于 "+label+" 军：使用时要带着 "+label+" 的有效信物";
    }
    private void render() {
        for(int i=0;i<SIZE;i++)display.setItem(i,StrikePanel.filler());
        boolean op=Perm.op(viewer);
        for(int slot=0;slot<PER_PAGE&&page*PER_PAGE+slot<entries.size();slot++) {
            int index=page*PER_PAGE+slot;
            var entry=entries.get(index);
            // 标题 = 物品真实显示名（名字、颜色、格式原样）；说明第一行点击说明（管理员才有，非管理员不提示，作者 11-06 夜）
            // 领取不看任何军队的时期（作者 11-17：召出 JamatoP boss 后 LAW 首领领不了 LAW 号角）；时期只在使用时按物品标记的军队判
            // 信物格：点之前就写明此刻会做什么；信物在别人身上的灰掉并写原因（同 kit 列表里的首领 kit 格）
            Tokens.Plan plan=entry.token()!=null&&op?Tokens.plan(viewer,LeaderArmy.of(entry.token())):null;
            String edit=op&&banner(index)?"编辑盾牌图案":null; // TOKBANNER1213
            if(plan!=null&&plan.branch()==Tokens.Branch.REFUSED) {
                PanelCell gray=StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE,entry.icon().getHoverName().getString(),ChatFormatting.GRAY).unavailable(plan.cell());
                display.setItem(slot,(edit==null?gray:gray.right(edit)).build());
                continue;
            }
            // 标题 = 物品真实显示名：图标是真物品，不改名字、不去属性
            PanelCell cell=PanelCell.of(entry.icon().copyWithCount(1)).display().intro(entry.note());
            String owner=owner(entry.icon());
            if(plan!=null)cell.kv("当前状态",plan.cell(),PanelCell.Tone.WARN);
            if(owner!=null)cell.kv("归属",owner,PanelCell.Tone.VALUE);
            if(op)cell.left("领取 1 个");
            if(edit!=null)cell.right(edit);
            display.setItem(slot,cell.build());
        }
        PanelClick.renderPages(display, PanelClick.ROWS, page, Math.max(1, pages()));
        display.setItem(BACK, PanelClick.backCell("回到装备列表").build());
    }
}
