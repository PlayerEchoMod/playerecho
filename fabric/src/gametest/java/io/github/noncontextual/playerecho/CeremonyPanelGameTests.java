package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.StrikeOrderPage;
import io.github.noncontextual.playerecho.ui.LeaderChoices;
import io.github.noncontextual.playerecho.ui.PanelFlow;
import io.github.noncontextual.playerecho.ui.PanelPresets;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StanceFlow;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

/**
 * 编队的属性页（docs/design/stance_v3.md §7、§10，作者 11-07；取代 ceremony_v2 的姿态 / 动作页），全是真点击：
 * ①面板：主面板第 3 行四格、仪态页三组名牌、子属性页（单选）点选项 = 记进草稿回仪态页、返回 = 不记、左右键互斥、朝某玩家、
 * 下一步没改动时灰掉、草稿在最后一步之前不生效、选编队页返回回仪态页草稿留着、写盘失败回滚、只发改过的项、再进读真实状态、记住上次的选择、
 * 交战姿态页只发交战姿态、预设 / 即时指令页（选项预先勾上）、失去首领身份关面板；
 * ②行为：交战姿态 停火 + 仪态 副手盾 + 右键长按 → 举盾、挨打不还手；仪态恢复默认 + 交战姿态 主动 → 打；预设 · 一键预设 → 喷隐身、脱甲
 */
public class CeremonyPanelGameTests {

    private static String title(ServerPlayer p, int slot) {
        return p.containerMenu.getSlot(slot).getItem().getHoverName().getString();
    }

    /** 守则 16 的 2B */
    private static boolean shows(ServerPlayer p, int slot, String noun, String value) {
        ItemStack st = p.containerMenu.getSlot(slot).getItem();
        String current = LoreAsserts.current(st);
        return title(p, slot).equals(noun) && (value.equals(current) || current != null && current.endsWith(" → " + value));
    }

    private static String dump(ServerPlayer p, int slot) {
        return LoreAsserts.dump(p.containerMenu.getSlot(slot).getItem());
    }

    private static StanceFlow.Draft draft(ServerPlayer p) {
        return StrikeOrderPage.flow(p).draft();
    }

    private static boolean on(ServerPlayer p, StrikePanel.View v) {
        return p.containerMenu instanceof StrikePanel sp && sp.view() == v;
    }

    /** 仪态页一个子属性格 → 子属性页（单选，没有确认格，作者 11-08 晚）点第 index 项 = 记进草稿、回仪态页 */
    private static void sub(GameTestHelper ctx, ServerPlayer p, int cell, int index) {
        GtFixtures.click(p, cell, 0);
        ctx.assertTrue(p.containerMenu instanceof LeaderChoices, "posture cell " + cell + " opens its sub-property page: " + p.containerMenu);
        LeaderChoices c = (LeaderChoices) p.containerMenu;
        ctx.assertTrue(c.getSlot(c.confirmSlot()).getItem().is(Items.BLACK_STAINED_GLASS_PANE), "a single-choice sub-property page has no confirm cell: " + title(p, c.confirmSlot()));
        GtFixtures.click(p, index, 0);
        ctx.assertTrue(on(p, StrikePanel.View.POSTURE), "clicking an option records it and returns to the 仪态 page: " + p.containerMenu);
    }

    /** 选编队页：只选士兵池 → 最后一格 */
    private static void soldierPool(GameTestHelper ctx, ServerPlayer p) {
        ctx.assertTrue(p.containerMenu instanceof SquadPanel s && PanelFixtures.mode(s) == SquadPanel.Mode.PICK, "下一步 opens the squad picker: " + p.containerMenu);
        var squads = (SquadPanel) p.containerMenu;
        squads.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, p);
        squads.clicked(PanelFixtures.squadCellIndex(squads, Squad.POOL_SOLDIER), 0, ClickType.PICKUP, p);
        squads.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, p);
    }

    private static final SquadScope POOL = SquadScope.of(Squad.POOL_SOLDIER);

    @GameTest(environment = "fakesoldiers-gametest:ac_ceremony_2_panel", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void postureAndActionPanelsWithRealClicks(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_cer_panel", (owner, tick) -> {
            if (tick < 3) return false;
            var army = LeaderArmy.nul();
            String saved = army.file.json().toString();
            String oldPick = NullStrike.settings(owner).ceremonySquads, oldAction = NullStrike.settings(owner).actionSquads;
            try {
                java.util.Arrays.fill(army.ceremonies, Ceremony.DEFAULT);
                java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT);
                army.stance(List.of(army.squads), "active");
                NullStrike.settings(owner).ceremonySquads = null;
                NullStrike.settings(owner).actionSquads = null;
                ctx.assertTrue(WorldState.save(), "establish actual saved default");
                // stance_v3 §7 主面板：第 3 行 交战姿态 · 仪态 · 即时指令 · 预设
                var layout = PanelFixtures.layout(StrikePanel.View.MAIN);
                ctx.assertTrue(layout[StrikePanel.STANCE_CELL] == StrikePanel.Control.STANCE && layout[StrikePanel.POSTURE_CELL] == StrikePanel.Control.POSTURE
                        && layout[StrikePanel.PRESET_CELL] == StrikePanel.Control.PRESET && layout[StrikePanel.INSTANT_CELL] == StrikePanel.Control.INSTANT,
                        "main panel row 3: 交战姿态 / 移动命令 / 仪态 / 预设 / 即时指令");
                StrikePanel.openView(owner, StrikePanel.View.MAIN);
                GtFixtures.click(owner, StrikePanel.POSTURE_CELL, 0);
                ctx.assertTrue(on(owner, StrikePanel.View.POSTURE) && owner.containerMenu.slots.size() >= StrikePanel.View.POSTURE.size()
                        && ((StrikePanel) owner.containerMenu).getRowCount() == 6 && StrikePanel.View.POSTURE.back() == 45
                        && StrikePanel.View.POSTURE.confirm() == 53, "six-row posture page keeps its final navigation row");
                // R14（作者 11-08）：没有行首名牌，每组从行首开始
                for (int row = 0; row < 3; row++) ctx.assertTrue(!title(owner, row * 9).startsWith("— ") && !title(owner, row * 9).isBlank(), "row " + row + " starts with a sub-property, no label: " + title(owner, row * 9));
                int step = StrikePanel.View.POSTURE.confirm();
                ctx.assertTrue(owner.containerMenu.getSlot(step).getItem().is(Items.GRAY_STAINED_GLASS_PANE) && title(owner, step).equals(PanelFlow.NEXT_SQUADS),
                        "nothing changed yet: 下一步 greyed: " + title(owner, step));
                GtFixtures.click(owner, step, 0);
                ctx.assertTrue(on(owner, StrikePanel.View.POSTURE), "a greyed 下一步 only explains why");
                // 子属性页（单选）：右键动作 → 点长按 = 记下、回仪态页；左键动作 长按 → 右键回到无（互斥）
                sub(ctx, owner, StrikePanel.PS_RIGHT_CELL, Ceremony.Press.HOLD.ordinal());
                ctx.assertTrue(draft(owner).keys.right() == Ceremony.Press.HOLD && shows(owner, StrikePanel.PS_RIGHT_CELL, "右键动作", "长按"), dump(owner, StrikePanel.PS_RIGHT_CELL));
                sub(ctx, owner, StrikePanel.PS_LEFT_CELL, Ceremony.Press.HOLD.ordinal());
                ctx.assertTrue(draft(owner).keys.left() == Ceremony.Press.HOLD && draft(owner).keys.right() == Ceremony.Press.NONE, "setting the left key resets the right key");
                int preset = StrikePanel.PS_PRESET_ROW + 8;
                GtFixtures.click(owner, preset, 1);
                ctx.assertTrue(title(owner, preset).equals("✔ 预设 9"), "right click saves and selects the ninth posture preset");
                ItemStack presetCell=owner.containerMenu.getSlot(preset).getItem();
                ctx.assertTrue("载入到本页草稿".equals(LoreAsserts.left(presetCell)) && "保存本页草稿".equals(LoreAsserts.right(presetCell))
                        && "长按".equals(LoreAsserts.kv(presetCell,"左键动作")) && LoreAsserts.kv(presetCell,"俯仰")==null,"only saved posture actions: "+LoreAsserts.dump(presetCell));
                var savedPreset = PanelPresets.read(owner.getUUID(), army.faction, "ceremony", 9);
                ctx.assertTrue(savedPreset != null && savedPreset.keySet().equals(java.util.Set.of("left","right")),
                        "only the two explicit button settings are stored");
                sub(ctx, owner, StrikePanel.PS_JUMP_CELL, Ceremony.Jump.OFF.ordinal());
                GtFixtures.click(owner, preset, 0);
                ctx.assertTrue(!draft(owner).touched.contains(StanceFlow.Field.JUMP) && draft(owner).keys.left() == Ceremony.Press.HOLD
                        && army.ceremony(Squad.POOL_SOLDIER).equals(Ceremony.DEFAULT),
                        "loading leaves jump unchanged on target squads and dispatches no order");
                // 返回 = 不记、回上一级
                GtFixtures.click(owner, StrikePanel.PS_OFF_CELL, 0);
                ctx.assertTrue(owner.containerMenu.getSlot(Ceremony.Hold.SHIELD.ordinal()).getItem().is(Items.SHIELD), "item categories are item icons");
                GtFixtures.click(owner, ((LeaderChoices) owner.containerMenu).backSlot(), 0);
                ctx.assertTrue(on(owner, StrikePanel.View.POSTURE) && draft(owner).equip.off() == Ceremony.Hold.DEFAULT, "back from a sub-property page records nothing");
                sub(ctx, owner, StrikePanel.PS_OFF_CELL, Ceremony.Hold.SHIELD.ordinal());
                sub(ctx, owner, StrikePanel.PS_RIGHT_CELL, Ceremony.Press.HOLD.ordinal());
                ctx.assertTrue(draft(owner).equip.off() == Ceremony.Hold.SHIELD && draft(owner).keys.right() == Ceremony.Press.HOLD && draft(owner).keys.left() == Ceremony.Press.NONE,
                        "副手盾 + 右键长按 in the draft (the right key resets the left)");
                // 动作组与俯仰
                sub(ctx, owner, StrikePanel.PS_JUMP_CELL, Ceremony.Jump.OFF.ordinal());
                sub(ctx, owner, StrikePanel.PS_CROUCH_CELL, Ceremony.Crouch.OFF.ordinal());
                ctx.assertTrue(shows(owner, StrikePanel.PS_JUMP_CELL, "跳", "不跳") && shows(owner, StrikePanel.PS_CROUCH_CELL, "蹲", "不蹲")
                        && army.ceremony(Squad.POOL_SOLDIER).equals(Ceremony.DEFAULT), "explicit off is visible and remains a draft before confirmation");
                sub(ctx, owner, StrikePanel.PS_JUMP_CELL, Ceremony.Jump.HOLD.ordinal());
                sub(ctx, owner, StrikePanel.PS_CROUCH_CELL, Ceremony.Crouch.HOLD.ordinal());
                sub(ctx, owner, StrikePanel.PS_PITCH_CELL, 1);
                ctx.assertTrue(draft(owner).keys.jump() == Ceremony.Jump.HOLD && draft(owner).keys.crouch() == Ceremony.Crouch.HOLD && draft(owner).keys.pitch() == 0,
                        "jump 长按, crouch 长按, pitch 平视");
                // 水平 → 朝某玩家（再进一层头像页，点一名 = 记下、直接回仪态页）→ 再改 −X
                GtFixtures.click(owner, StrikePanel.PS_FACING_CELL, 0);
                GtFixtures.click(owner, Ceremony.Facing.PLAYER.ordinal(), 0);
                ctx.assertTrue(owner.containerMenu instanceof LeaderChoices, "朝某玩家 opens the player heads");
                int me = -1;
                for (int i = 0; i < 45; i++) if (title(owner, i).equals(owner.getName().getString())) me = i;
                ctx.assertTrue(me >= 0, "the leader's head is listed");
                GtFixtures.click(owner, me, 0);
                ctx.assertTrue(on(owner, StrikePanel.View.POSTURE), "a head records and returns to the 仪态 page: " + owner.containerMenu);
                ctx.assertTrue(draft(owner).keys.facing() == Ceremony.Facing.PLAYER && owner.getStringUUID().equals(draft(owner).keys.facePlayer()), "facing that player");
                sub(ctx, owner, StrikePanel.PS_FACING_CELL, Ceremony.Facing.MINUS_X.ordinal());
                ctx.assertTrue(draft(owner).keys.facing() == Ceremony.Facing.MINUS_X, "facing −X");
                // 盔甲 脱
                sub(ctx, owner, StrikePanel.PS_ARMOR_CELL, 1);
                ctx.assertTrue(draft(owner).equip.armorOff() && shows(owner, StrikePanel.PS_ARMOR_CELL, "盔甲", "脱"), dump(owner, StrikePanel.PS_ARMOR_CELL));
                ctx.assertTrue(army.ceremony(Squad.POOL_SOLDIER).equals(Ceremony.DEFAULT) && army.equip(Squad.POOL_SOLDIER).equals(Ceremony.Equip.DEFAULT),
                        "the 仪态 page edits a draft: nothing applied yet");
                // 下一步：选编队 → 选编队页（最后一格「应用到编队」）；返回 = 回仪态页、草稿留着
                ctx.assertTrue(title(owner, step).equals(PanelFlow.NEXT_SQUADS) && !owner.containerMenu.getSlot(step).getItem().is(Items.GRAY_STAINED_GLASS_PANE), "下一步 enabled after a change");
                GtFixtures.click(owner, step, 0);
                ctx.assertTrue(owner.containerMenu instanceof SquadPanel s && PanelFixtures.mode(s) == SquadPanel.Mode.PICK && SquadPanel.ui(owner).squads.isEmpty(), "下一步 opens the squad picker, nothing remembered yet");
                ctx.assertTrue(SquadPanel.action(SquadPanel.ui(owner).pending).equals(PanelFlow.APPLY), "the last step is 应用到编队");
                GtFixtures.click(owner, SquadPanel.BACK6, 0);
                ctx.assertTrue(on(owner, StrikePanel.View.POSTURE) && draft(owner).equip.off() == Ceremony.Hold.SHIELD && draft(owner).equip.armorOff(), "squad picker back keeps the draft");
                ctx.assertTrue(army.ceremony(Squad.POOL_SOLDIER).equals(Ceremony.DEFAULT), "going back applies nothing");
                GtFixtures.click(owner, step, 0);
                var squads = (SquadPanel) owner.containerMenu;
                squads.clicked(PanelFixtures.squadCellIndex(squads, Squad.POOL_SOLDIER), 0, ClickType.PICKUP, owner);
                ctx.assertTrue(title(owner, SquadPanel.CONFIRM).equals(PanelFlow.APPLY) && army.ceremony(Squad.POOL_SOLDIER).equals(Ceremony.DEFAULT), "picking squads applies nothing");
                // 应用到编队 → 写盘失败回滚、留在选编队页 → 再点生效、回主面板；只发改过的项（主手没动 = 不发）
                GtEvents.logging = true;
                GtEvents.LOG.clear();
                LeaderPanelGameTests.rejectWorldWrites(ctx, () -> GtFixtures.click(owner, SquadPanel.CONFIRM, 0));
                ctx.assertTrue(army.ceremony(Squad.POOL_SOLDIER).equals(Ceremony.DEFAULT) && army.equip(Squad.POOL_SOLDIER).equals(Ceremony.Equip.DEFAULT), "a failed save rolls the 仪态 back");
                ctx.assertTrue(owner.containerMenu == squads, "still on the squad picker, draft kept");
                GtEvents.LOG.clear();
                GtFixtures.click(owner, SquadPanel.CONFIRM, 0);
                List<String> sent = new ArrayList<>(GtEvents.LOG);
                GtEvents.logging = false;
                ctx.assertTrue(sent.size() == 1 && sent.get(0).startsWith("null ceremony posture " + SquadSelectors.squadsToken(POOL) + " ")
                        && sent.get(0).contains(" off shield") && sent.get(0).contains(" right hold") && sent.get(0).contains(" armor off") && !sent.get(0).contains(" main "),
                        "one ceremony posture with only the changed sub-properties: " + sent);
                ctx.assertTrue(on(owner, StrikePanel.View.MAIN) && StrikeOrderPage.flow(owner) == null, "应用到编队 returns to the main panel and ends the flow (§10)");
                var keys = army.ceremony(Squad.POOL_SOLDIER);
                ctx.assertTrue(keys.right() == Ceremony.Press.HOLD && keys.left() == Ceremony.Press.NONE && keys.facing() == Ceremony.Facing.MINUS_X && keys.pitch() == 0
                        && keys.jump() == Ceremony.Jump.HOLD && keys.crouch() == Ceremony.Crouch.HOLD && army.ceremony(1).equals(Ceremony.DEFAULT),
                        "only the picked squad gets the keys: " + keys);
                ctx.assertTrue(army.equip(Squad.POOL_SOLDIER).equals(new Ceremony.Equip(true, Ceremony.Hold.DEFAULT, Ceremony.Hold.SHIELD)) && army.equip(1).equals(Ceremony.Equip.DEFAULT),
                        "and the 装备 group: " + army.equip(Squad.POOL_SOLDIER));
                ctx.assertTrue(army.squads[Squad.POOL_SOLDIER].state.stance().equals("active"), "the 仪态 page never touches 交战姿态");
                var json = WorldState.root().getAsJsonObject(LeaderArmy.KEY).getAsJsonObject("null");
                String pool = String.valueOf(Squad.POOL_SOLDIER);
                ctx.assertTrue(json.getAsJsonObject("equips").getAsJsonObject(pool).get("off").getAsString().equals("shield")
                        && json.getAsJsonObject("ceremonies").getAsJsonObject(pool).get("right").getAsString().equals("hold"), "the actual army JSON holds the per-squad 仪态");
                // 再进仪态页：草稿从上次所选编队的真实状态读入（「现在」）、下一步灰掉；改一项 → 选编队页记住上次的选择 → 返回 → 返回主面板 = 草稿丢掉
                GtFixtures.click(owner, StrikePanel.POSTURE_CELL, 0);
                ctx.assertTrue(draft(owner).equip.off() == Ceremony.Hold.SHIELD && draft(owner).equip.armorOff() && draft(owner).keys.right() == Ceremony.Press.HOLD
                        && shows(owner, StrikePanel.PS_OFF_CELL, "副手物品", "盾"), "the 仪态 page loads the picked squad's real state: " + dump(owner, StrikePanel.PS_OFF_CELL));
                ctx.assertTrue(owner.containerMenu.getSlot(step).getItem().is(Items.GRAY_STAINED_GLASS_PANE), "a fresh flow has nothing to apply");
                sub(ctx, owner, StrikePanel.PS_ARMOR_CELL, 0);
                GtFixtures.click(owner, step, 0);
                ctx.assertTrue(SquadPanel.ui(owner).squads.equals(java.util.Set.of(Squad.POOL_SOLDIER)), "the squad picker remembers the last selection: " + SquadPanel.ui(owner).squads);
                GtFixtures.click(owner, SquadPanel.BACK6, 0);
                GtFixtures.click(owner, StrikePanel.View.POSTURE.back(), 0);
                ctx.assertTrue(on(owner, StrikePanel.View.MAIN) && StrikeOrderPage.flow(owner) == null && army.equip(Squad.POOL_SOLDIER).armorOff(), "back to main drops the draft, nothing applied");
                // 交战姿态页（2 行，单选）：点停火 = 直接进选编队页 → 只发 stance，首要目标不动
                GtFixtures.click(owner, StrikePanel.STANCE_CELL, 0);
                ctx.assertTrue(on(owner, StrikePanel.View.STANCE) && ((StrikePanel) owner.containerMenu).getRowCount() == 2, "the 交战姿态 page has 2 rows");
                ctx.assertTrue(title(owner, 0).startsWith("✔ 主动交战"), "the current 交战姿态 is ticked: " + title(owner, 0));
                GtFixtures.click(owner, 2, 0);
                ctx.assertTrue(army.squads[Squad.POOL_SOLDIER].state.stance().equals("active"), "an option applies nothing before the squad picker");
                GtEvents.logging = true;
                GtEvents.LOG.clear();
                soldierPool(ctx, owner);
                sent = new ArrayList<>(GtEvents.LOG);
                GtEvents.logging = false;
                ctx.assertTrue(sent.equals(List.of("null stance ceasefire @" + SquadSelectors.selector(LeaderArmy.ROOT_KEYED, POOL))), "only the changed 交战姿态 is sent: " + sent);
                ctx.assertTrue(army.squads[Squad.POOL_SOLDIER].state.stance().equals("ceasefire") && army.squads[1].state.stance().equals("active") && on(owner, StrikePanel.View.MAIN),
                        "停火 for the picked squad only, back on the main panel");
                // 预设（作者 11-08 晚）：列表页点「一键预设」→ 选编队页 → 应用到编队 → 主面板，记住选择；返回 = 回预设页
                GtFixtures.click(owner, StrikePanel.PRESET_CELL, 0);
                ctx.assertTrue(on(owner, StrikePanel.View.PRESET), "预设 opens its list page: " + owner.containerMenu);
                GtFixtures.click(owner, 0, 0);
                // 第一次进预设的选编队页没有记住的选择，确认格是「应用到编队」、当前「未选编队」
                ctx.assertTrue(owner.containerMenu instanceof SquadPanel && title(owner, SquadPanel.CONFIRM).startsWith(PanelFlow.APPLY),
                        "一键预设 opens the squad picker: " + owner.containerMenu);
                GtFixtures.click(owner, SquadPanel.BACK6, 0);
                ctx.assertTrue(on(owner, StrikePanel.View.PRESET), "back from the picker = the list page");
                GtFixtures.click(owner, 0, 0);
                soldierPool(ctx, owner);
                ctx.assertTrue(on(owner, StrikePanel.View.MAIN) && army.equip(Squad.POOL_SOLDIER).equals(Ceremony.Equip.STRIPPED), "一键预设 sets 盔甲脱 + 主副手空手 and returns to the main panel");
                ctx.assertTrue(NullStrike.settings(owner).actionSquads != null, "the preset picker remembers its selection");
                var keysBefore = army.ceremony(Squad.POOL_SOLDIER);
                var stateBefore = army.squads[Squad.POOL_SOLDIER].state;
                var otherEquip = army.equip(1);
                GtFixtures.click(owner, StrikePanel.PRESET_CELL, 0);
                ctx.assertTrue(title(owner, 0).equals("隐身行军") && title(owner, 1).equals("恢复战备"), "both presets are visible");
                GtFixtures.click(owner, 1, 0);
                var ready = owner.containerMenu.getSlot(SquadPanel.CONFIRM).getItem();
                String detail = LoreAsserts.dump(ready);
                ctx.assertTrue(army.equip(Squad.POOL_SOLDIER).equals(Ceremony.Equip.STRIPPED)
                        && "恢复战备".equals(LoreAsserts.kv(ready, "预设")) && "穿".equals(LoreAsserts.kv(ready, "盔甲"))
                        && "照常".equals(LoreAsserts.kv(ready, "主手")) && "照常".equals(LoreAsserts.kv(ready, "副手")), "restoring equipment is a draft until confirmation: " + detail);
                GtFixtures.click(owner, SquadPanel.CONFIRM, 0);
                ctx.assertTrue(on(owner, StrikePanel.View.MAIN) && army.equip(Squad.POOL_SOLDIER).equals(Ceremony.Equip.DEFAULT)
                        && army.ceremony(Squad.POOL_SOLDIER).equals(keysBefore) && army.squads[Squad.POOL_SOLDIER].state.equals(stateBefore)
                        && army.equip(1).equals(otherEquip), "恢复战备 changes only armor and held items of the selected squad");
                GtFixtures.click(owner, StrikePanel.POSTURE_CELL, 0);
                var untouched = army.ceremony(1);
                sub(ctx, owner, StrikePanel.PS_JUMP_CELL, Ceremony.Jump.OFF.ordinal());
                sub(ctx, owner, StrikePanel.PS_CROUCH_CELL, Ceremony.Crouch.OFF.ordinal());
                GtFixtures.click(owner, StrikePanel.View.POSTURE.confirm(), 0);
                String offSummary = LoreAsserts.text(owner.containerMenu.getSlot(SquadPanel.CONFIRM).getItem());
                ctx.assertTrue(offSummary.contains("跳：不跳") && offSummary.contains("蹲：不蹲"), "the confirmation shows both explicit off settings: " + offSummary);
                soldierPool(ctx, owner);
                ctx.assertTrue(army.ceremony(Squad.POOL_SOLDIER).jump() == Ceremony.Jump.OFF && army.ceremony(Squad.POOL_SOLDIER).crouch() == Ceremony.Crouch.OFF
                        && army.ceremony(1).equals(untouched), "confirmed off changes only the selected squad");
                // 即时指令：列表页点「喷隐身」→ 选编队页，最后一格「执行」；失去首领身份 → 点击关面板
                GtFixtures.click(owner, StrikePanel.INSTANT_CELL, 0);
                ctx.assertTrue(on(owner, StrikePanel.View.INSTANT), "即时指令 opens its list page: " + owner.containerMenu);
                GtFixtures.click(owner, 0, 0);
                ctx.assertTrue(owner.containerMenu instanceof SquadPanel && SquadPanel.ui(owner).squads.contains(Squad.POOL_SOLDIER) && title(owner, SquadPanel.CONFIRM).equals(PanelFlow.RUN),
                        "即时指令 ends in 执行, preselected from the last action: " + title(owner, SquadPanel.CONFIRM));
                ItemStack token = owner.getMainHandItem(); owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                try {
                    GtFixtures.click(owner, SquadPanel.CONFIRM, 0);
                    ctx.assertTrue(owner.containerMenu == owner.inventoryMenu, "lost leader authority closes the panel");
                } finally { owner.setItemInHand(InteractionHand.MAIN_HAND, token); }
                SoldierGameTests.log("AC-STANCE3-9 PASS 仪态 / 交战姿态 / 预设 / 即时指令 pages: single-choice click records / goes on, back discards, exclusion, squad page, rollback, changed-only, remembered pick");
                return true;
            } finally {
                GtEvents.logging = false;
                army.file.read(com.google.gson.JsonParser.parseString(saved).getAsJsonObject());
                NullStrike.settings(owner).ceremonySquads = oldPick;
                NullStrike.settings(owner).actionSquads = oldAction;
                WorldState.save();
            }
        });
    }

    /**
     * 行为（真点击）：2 名兵（剑、盾在背包、四件铁甲、一瓶隐身喷溅药）。仪态 主手剑 + 副手盾 + 右键长按（stance_v3 §8.5）、交战姿态 停火 → 选士兵池：都举盾、尸壳贴身打 100 tick 不还手；
     * 仪态恢复默认 + 交战姿态 主动 → 300 tick 内打尸壳；预设 · 一键预设 → 选士兵池：喷隐身、脱甲
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_ceremony_3_panel_behaviour", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void postureCeremonyShieldThenActiveThenCancelThenAction(GameTestHelper ctx) {
        var army = LeaderArmy.nul();
        var old = army.ceremoniesCopy();
        int[] phase = {0}, since = {0};
        List<String> names = new ArrayList<>();
        List<BotUnit> units = new ArrayList<>();
        Husk[] husk = {null};
        Runnable restore = () -> {
            army.ceremonies(old); java.util.Arrays.fill(army.equips, Ceremony.Equip.DEFAULT);
            army.stance(List.of(army.squads[Squad.POOL_SOLDIER]), "active");
            WorldState.save();
        };
        LeaderPanelGameTests.run(ctx, "gt_cer_panel_b", (leader, tick) -> {
            try {
                ctx.assertTrue(tick < 2300, "behaviour panel test must finish (phase " + phase[0] + ")");
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    names.addAll(CeremonyOwnerRulingsGameTests.spawn(ctx, leader, 2));
                    NullStrike.settings(leader).ceremonySquads = null;
                    NullStrike.settings(leader).actionSquads = null;
                    phase[0] = 1;
                    return false;
                }
                var ps = CeremonyOwnerRulingsGameTests.actors(ctx, names, units);
                if (ps == null) return false;
                if (phase[0] == 1) {
                    if (tick < 60) return false;
                    for (var p : ps) {
                        p.getInventory().clearContent();
                        p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
                        p.getInventory().setItem(9, new ItemStack(Items.SHIELD));
                        p.getInventory().setItem(10, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.LONG_INVISIBILITY));
                        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
                        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
                    }
                    posture(ctx, leader, false, new int[]{StrikePanel.PS_MAIN_CELL, Ceremony.Hold.SWORD.ordinal()}, new int[]{StrikePanel.PS_OFF_CELL, Ceremony.Hold.SHIELD.ordinal()},
                            new int[]{StrikePanel.PS_RIGHT_CELL, Ceremony.Press.HOLD.ordinal()});
                    stance(ctx, leader, "ceasefire");
                    ctx.assertTrue(army.equip(Squad.POOL_SOLDIER).main() == Ceremony.Hold.SWORD && army.equip(Squad.POOL_SOLDIER).off() == Ceremony.Hold.SHIELD && army.ceremony(Squad.POOL_SOLDIER).right() == Ceremony.Press.HOLD
                            && army.squads[Squad.POOL_SOLDIER].state.stance().equals("ceasefire"), "停火 + 主手剑 + 副手盾 + 右键长按 applied to the soldier pool");
                    since[0] = tick;
                    phase[0] = 2;
                    return false;
                }
                if (phase[0] == 2) {
                    boolean up = ps.stream().allMatch(p -> p.isBlocking() && p.getOffhandItem().is(Items.SHIELD));
                    if (!up) {
                        ctx.assertTrue(tick - since[0] < 300, "主手剑 + 副手盾 + 右键长按 raises the shield");
                        return false;
                    }
                    var rel = ctx.relativeVec(ps.get(0).position().add(1.2, 0, 0));
                    husk[0] = SoldierGameTests.dummy(ctx, new Vec3(rel.x, 1, rel.z));
                    since[0] = tick;
                    phase[0] = 3;
                    return false;
                }
                if (phase[0] == 3) {
                    if ((tick - since[0]) % 10 == 0) ps.get(0).hurtServer(ctx.getLevel(), ctx.getLevel().damageSources().mobAttack(husk[0]), 1f);
                    ctx.assertTrue(husk[0].getHealth() >= 1024f, "a squad in 停火 never hits back");
                    if (tick - since[0] < 100) return false;
                    // 右键长按一直按住（打起来也照设定），先把仪态恢复默认再切主动
                    posture(ctx, leader, true);
                    stance(ctx, leader, "active");
                    ctx.assertTrue(army.ceremony(Squad.POOL_SOLDIER).right() == Ceremony.Press.NONE && army.equip(Squad.POOL_SOLDIER).equals(Ceremony.Equip.DEFAULT)
                            && army.squads[Squad.POOL_SOLDIER].state.stance().equals("active"), "仪态 back to default, switched to 主动");
                    since[0] = tick;
                    phase[0] = 4;
                    return false;
                }
                if (phase[0] == 4) {
                    if (husk[0].getHealth() >= 1024f) {
                        ctx.assertTrue(tick - since[0] < 300, "主动 again: they attack");
                        return false;
                    }
                    husk[0].discard();
                    // 预设（作者 11-08 晚，列表页恢复）：主面板格 → 预设页点「一键预设」→ 只选士兵池 → 应用到编队
                    StrikePanel.open(leader);
                    GtFixtures.click(leader, StrikePanel.PRESET_CELL, 0);
                    ctx.assertTrue(on(leader, StrikePanel.View.PRESET), "预设 opens its list page: " + leader.containerMenu);
                    GtFixtures.click(leader, 0, 0);
                    soldierPool(ctx, leader);

                    leader.closeContainer();
                    since[0] = tick;
                    phase[0] = 5;
                    return false;
                }
                boolean done = true;
                for (var p : ps)
                    done &= p.hasEffect(MobEffects.INVISIBILITY) && p.getItemBySlot(EquipmentSlot.CHEST).isEmpty() && LeaderArmy.forcedFor(p.getName().getString()) == null;
                if (!done) {
                    ctx.assertTrue(tick - since[0] < 600, "一键预设 via the 预设 page: each soldier splashes and strips once");
                    return false;
                }
                ctx.assertTrue(army.equip(Squad.POOL_SOLDIER).equals(Ceremony.Equip.STRIPPED) && army.squads[Squad.POOL_SOLDIER].state.stance().equals("active"),
                        "一键预设 leaves 仪态 盔甲脱 + 空手 and does not touch 交战姿态");
                SoldierGameTests.log("AC-STANCE3-5 PASS ceasefire shield / active attacks / preset splash+strip after %d ticks", tick - since[0]);
                restore.run();
                return true;
            } catch (RuntimeException | Error failure) {
                restore.run();
                if (husk[0] != null) husk[0].discard();
                throw failure;
            }
        });
    }

    /**
     * 仪态页真点击：从主面板进（草稿按所选编队的真实状态读入）；reset = 先点「恢复默认」；edits = {子属性格, 子属性页选项序号}；
     * 下一步 → 只选士兵池 → 应用到编队（回主面板）
     */
    private static void posture(GameTestHelper ctx, ServerPlayer leader, boolean reset, int[]... edits) {
        StrikePanel.open(leader);
        GtFixtures.click(leader, StrikePanel.POSTURE_CELL, 0);
        ctx.assertTrue(on(leader, StrikePanel.View.POSTURE), "仪态 page");
        if (reset) GtFixtures.click(leader, StrikePanel.resetCell(StrikePanel.View.POSTURE), 0);
        for (int[] e : edits) sub(ctx, leader, e[0], e[1]);
        GtFixtures.click(leader, StrikePanel.View.POSTURE.confirm(), 0);
        soldierPool(ctx, leader);
        ctx.assertTrue(on(leader, StrikePanel.View.MAIN), "仪态 应用到编队 returns to the main panel: " + leader.containerMenu);
        leader.closeContainer();
    }

    /** 交战姿态页真点击：点 id（单选 = 直接进选编队页）→ 只选士兵池 → 应用到编队（回主面板） */
    private static void stance(GameTestHelper ctx, ServerPlayer leader, String id) {
        StrikePanel.open(leader);
        GtFixtures.click(leader, StrikePanel.STANCE_CELL, 0);
        GtFixtures.click(leader, LeaderOrderSpec.get().stances.indexOf(LeaderOrderSpec.get().stance(id)), 0);
        soldierPool(ctx, leader);
        ctx.assertTrue(on(leader, StrikePanel.View.MAIN), "交战姿态 应用到编队 returns to the main panel: " + leader.containerMenu);
        leader.closeContainer();
    }
}
