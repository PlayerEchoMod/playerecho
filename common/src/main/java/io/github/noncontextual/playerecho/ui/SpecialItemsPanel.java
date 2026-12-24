package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.access.Perm;
import java.util.List;
import net.minecraft.ChatFormatting;
import io.github.noncontextual.playerecho.kits.FactionDefs;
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
 * {@link #kinds} 先选一类，底行 45 返回、46 换一类、48 / 50 翻页。领取没有可调参数（R4′，作者 11-08）：点了直接领，NULL 信物也一样。
 */
public final class SpecialItemsPanel extends PanelMenu {
    public static final int SIZE=PanelClick.SIZE,PER_PAGE=PanelClick.GRID,TOTEM=PanelClick.cell(0),FILTER=46,BACK=PanelClick.BACK,PREV=PanelClick.PREV,NEXT=PanelClick.NEXT;
    private static final List<String> FILTERS=List.of("all","token","utility","weapon","shield","armor");
    private final SimpleContainer display;
    private final List<SpecialItemsCatalog.Entry> all;
    List<SpecialItemsCatalog.Entry> entries;
    private int page,filter;
    /** 上一次点击提示过「再点一次」的信物格（哪支军队）；点别的任何一格就作废 */
    private String confirmToken, armed;

    /** 主面板「成为领袖」：只列各军队的信物 */
    private final boolean tokens;
    private final Runnable back;

    private SpecialItemsPanel(int id,Inventory inventory,ServerPlayer viewer,SimpleContainer display,List<SpecialItemsCatalog.Entry> entries,boolean tokens,int filter,Runnable back) {
        super(MenuType.GENERIC_9x6,id,inventory,display,PanelClick.ROWS,viewer);
        this.display=display;this.all=entries;this.tokens=tokens;this.back=back;filter(filter);render();
    }
    private void filter(int index) {
        filter=index;page=0;
        entries=index==0?all:all.stream().filter(e->e.category()==index-1).toList();
    }
    public static void open(ServerPlayer player) { open(player, () -> KitPanel.open(player)); }
    public static void open(ServerPlayer player, Runnable back) { open(player, false, 0, back); }
    public static void openTokens(ServerPlayer player) { open(player, true, 0, () -> EntryPanel.open(player)); }
    private static void open(ServerPlayer player,boolean tokens,int filter,Runnable back) {
        final List<SpecialItemsCatalog.Entry> entries;
        try { entries=SpecialItemsCatalog.build(player.level().getServer()).stream().filter(e->!tokens||e.token()!=null).toList(); }
        catch(RuntimeException failure) {
            ModLog.LOG.error("读取特殊物品失败",failure);
            LeaderNotify.actionBar(player,"特殊物品读取失败，请查看日志");return;
        }
        PanelMenu.show(player, Component.literal(tokens?PanelTitle.CLAIM_LEADER:PanelTitle.SPECIAL),
                (id, inventory) -> new SpecialItemsPanel(id, inventory, player, new SimpleContainer(SIZE), entries, tokens, filter, back));
    }
    public void refresh(){render();broadcastChanges();}
    public int page(){return page;}
    public int pages(){return Math.max(1,(entries.size()+PER_PAGE-1)/PER_PAGE);}
    /** 这一格是目录里第几件；空格、外圈和底行为 −1 */
    private int at(int slot){int i=PanelClick.index(slot);return i<0||page*PER_PAGE+i>=entries.size()?-1:page*PER_PAGE+i;}

    @Override protected boolean raw(int slot,int button,ClickType action){armed=confirmToken;confirmToken=null;return false;}
    // 一套点法（PanelClick）：全是动作 / 入口格，右键什么都不做
    @Override protected PanelClick.Kind kindAt(int slot){
        int index=at(slot);
        if(index>=0&&banner(index))return PanelClick.Kind.EDITABLE; // TOKBANNER1213
        if(slot==FILTER)return tokens?null:PanelClick.Kind.STATE;
        return slot==BACK||slot==PREV||slot==NEXT||index>=0?PanelClick.Kind.ACTION:null;
    }
    private boolean banner(int index){
        return index<entries.size()&&entries.get(index).token()!=null&&io.github.noncontextual.playerecho.army.TokenBanners.customizable(entries.get(index).token());
    }
    // 只有管理员能领（作者 11-06 夜，不看 kitclaim、不提示）：特殊物品含 NULL 信物，拿到就能当首领（群友报非 op 从这里领到了物品）
    @Override protected boolean opOnly(int slot,PanelClick.Click click){return at(slot)>=0;}
    @Override protected String opRefusal(int slot){return "";}
    @Override protected boolean onClick(int slot,PanelClick.Click click) {
        if(slot==BACK){back.run();return true;}
        if(slot==PREV||slot==NEXT) {
            page=PanelClick.turnPage(page,pages(),slot);
            refresh();return true;
        }
        if(slot==FILTER) {
            filter(Math.floorMod(filter+click.dir(),FILTERS.size()));
            refresh();return true;
        }
        int index=at(slot);
        if(click.right()){TokenBannerPage.open(viewer,entries.get(index).token());return true;} // TOKBANNER1213
        if(entries.get(index).token()!=null)claimToken(entries.get(index),armed);else issue(index);
        refresh();return true;
    }
    /**
     * 信物格：别人带着 → 拒绝一行字；会解散一支有兵的军队 → 第一次只提示，同一格再点一次才执行；否则当场发。
     * 放在哪见 Tokens.toHand。
     */
    private void claimToken(SpecialItemsCatalog.Entry entry,String armed) {
        String faction=entry.token();
        LeaderArmy army=LeaderArmy.of(faction);
        Tokens.Claim claim=Tokens.claim(viewer,army,true,false);
        if(!claim.done()) {
            LeaderNotify.actionBar(viewer,claim.line());return;
        }
        if(entry.leader()!=null&&FactionDefs.leaderIds(faction).size()>1)army.changePreset(viewer.level().getServer(),entry.leader());
        deliver(claim.token());
    }
    /** 统一信物格标题为「阵营 - 领袖」（与生成敌军页 SummonPanel.cardTitle 对齐） */
    private static String tokenTitle(SpecialItemsCatalog.Entry entry) {
        String label=LeaderArmy.labelOf(entry.token());
        if(entry.leader()==null)return label;
        String who=FactionDefs.leader(entry.token(),entry.leader()).label();
        return who==null||who.isBlank()||who.equalsIgnoreCase(label)?label:label+" - "+who;
    }
    private void deliver(ItemStack item) {
        String name=item.getHoverName().getString();
        LeaderNotify.actionBar(viewer,"已领取 "+name+"（"+Tokens.toHand(viewer,item)+"）");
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
        return Tokens.carries(viewer,army)?label+" 军。你带着它的信物，可以使用":label+" 军。使用时需要带着 "+label+" 的有效信物";
    }
    private void render() {
        for(int i=0;i<SIZE;i++)display.setItem(i,StrikePanel.filler());
        boolean op=Perm.op(viewer);
        for(int i=0;i<PER_PAGE&&page*PER_PAGE+i<entries.size();i++) {
            int index=page*PER_PAGE+i,slot=PanelClick.cell(i);
            var entry=entries.get(index);
            // 标题 = 物品真实显示名（名字、颜色、格式原样）；说明第一行点击说明（管理员才有，非管理员不提示，作者 11-06 夜）
            // 领取不看任何军队的时期（作者 11-17：召出 JamatoP boss 后 LAW 首领领不了 LAW 号角）；时期只在使用时按物品标记的军队判
            // 信物格：点之前就写明此刻会做什么；信物在别人身上的灰掉并写原因（同 kit 列表里的首领 kit 格）
            Tokens.Plan plan=entry.token()!=null&&op?Tokens.plan(viewer,LeaderArmy.of(entry.token())):null;
            String edit=op&&banner(index)?"编辑盾牌图案":null; // TOKBANNER1213
            if(plan!=null&&plan.branch()==Tokens.Branch.REFUSED) {
                PanelCell gray=StrikePanel.cell(Items.GRAY_STAINED_GLASS_PANE,tokenTitle(entry),ChatFormatting.GRAY).unavailable(plan.cell());
                display.setItem(slot,(edit==null?gray:gray.right(edit)).build());
                continue;
            }
            if(entry.token()!=null) {
                PanelCell cell=PanelCell.of(entry.icon().copyWithCount(1)).display().hideTooltipParts().name(Component.literal(tokenTitle(entry)),ChatFormatting.AQUA);
                if(plan!=null&&plan.branch()!=Tokens.Branch.ISSUE)cell.kv("当前状态",plan.cell(),PanelCell.Tone.WARN);
                if(op)cell.left("领取信物");
                if(edit!=null)cell.right(edit);
                display.setItem(slot,cell.build());
                continue;
            }
            // 标题 = 物品真实显示名：图标是真物品，不改名字、不去属性
            PanelCell cell=PanelCell.of(entry.icon().copyWithCount(1)).display().intro(entry.note());
            String owner=owner(entry.icon());
            if(owner!=null)cell.kv("归属",owner,PanelCell.Tone.VALUE);
            if(op)cell.left("领取 1 个");
            if(edit!=null)cell.right(edit);
            display.setItem(slot,cell.build());
        }
        PanelClick.renderPages(display, PanelClick.ROWS, page, pages());
        if(!tokens)display.setItem(FILTER,PanelCell.of(Items.HOPPER).name(PanelLore.tr("nav.filter"),ChatFormatting.AQUA)
                .about(PanelLore.tr("special."+FILTERS.get(filter))).about(PanelLore.tr("nav.count",entries.size()))
                .left(PanelLore.tr("hint.next")).right(PanelLore.tr("hint.prev")).build());
        display.setItem(BACK, PanelClick.backCell(tokens?"回到主面板":"回到上一页").build());
    }
}
