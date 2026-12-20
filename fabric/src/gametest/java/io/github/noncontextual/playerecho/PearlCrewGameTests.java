package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.ArmyFixtures;
import io.github.noncontextual.playerecho.deploy.DeploymentFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.ui.PearlRodPanel;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikeInteractions;
import io.github.noncontextual.playerecho.army.ArmyTeams;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.StagedBots;
import io.github.noncontextual.playerecho.army.NullCrew;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.DeploymentClaims;
import io.github.noncontextual.playerecho.deploy.DeploymentReservations;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.deploy.PearlRecord;
import io.github.noncontextual.playerecho.deploy.Staging;
import io.github.noncontextual.playerecho.deploy.StrikeSettings;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** AC-PEARL-CREW-1..6：珍珠炮左键开选编队界面、按编队号绑定、换首领 / 卸任、队员登记与投送（design/pearl_crew.md §7） */
public class PearlCrewGameTests {

    private static JsonObject record(String id) {
        return WorldState.root().getAsJsonObject(DeploymentClaims.PEARL_KEY).getAsJsonObject(id);
    }

    private static void stage(GameTestHelper ctx, ServerPlayer leader, int squad, int n) {
        var server = ctx.getLevel().getServer();
        String refusal = Staging.platform(leader);
        ctx.assertTrue(refusal == null, "prepare standby: " + refusal);
        for (int i = 0; i < n; i++) ctx.assertTrue(GtFixtures.troop(Staging.world(leader.level()), Staging.nextCell(leader), 0,
                TroopFixture.SOLDIER, leader.getUUID(), true, squad), "stage a soldier into squad " + squad);
    }

    private static boolean held(BotUnit unit) { return BrainProbe.of(unit).legacy("command.held()", Boolean.class); }

    /** squad 里在场、待命的兵名 */
    private static List<String> heldIn(int squad) {
        return NullArmy.units().entrySet().stream().filter(e -> LeaderArmy.nul().squadOf(e.getKey()) == squad && held(e.getValue())).map(java.util.Map.Entry::getKey).sorted().toList();
    }

    /** 首领把图腾放进背包、主手拿一根未绑定的 Orbital */
    private static ItemStack rodInHand(ServerPlayer leader) {
        if (ArmyFixtures.isValid(leader.getMainHandItem())) leader.getInventory().setItem(9, leader.getMainHandItem().copy());
        ItemStack rod = SpokeSupplies.rod();
        leader.setItemInHand(InteractionHand.MAIN_HAND, rod);
        return leader.getMainHandItem();
    }

    /** 主手那根竿：左键开界面（不走手势过滤）→ 选编队 / 队员 → 确认；返回绑定 id */
    private static String bindHand(GameTestHelper ctx, ServerPlayer leader, Set<Integer> squads, Set<UUID> crew) {
        PearlRodPanel.openFromHand(leader);
        ctx.assertTrue(leader.containerMenu instanceof SquadPanel, "hand rod must open the picker");
        var picker = (SquadPanel) leader.containerMenu;
        // 选编队页预选上次确认的选择（panel_rules.md §5）：先全不选，再按参数选
        picker.clicked(SquadPanel.CLEAR, 0, ClickType.PICKUP, leader);
        for (int n : squads) picker.clicked(PanelFixtures.squadCellIndex(picker, n), 0, ClickType.PICKUP, leader);
        for (UUID id : crew) picker.clicked(PanelFixtures.crewCellIndex(picker, id), 0, ClickType.PICKUP, leader);
        picker.clicked(SquadPanel.CONFIRM, 0, ClickType.PICKUP, leader);
        ctx.assertTrue(leader.containerMenu == leader.inventoryMenu, "successful binding closes the picker");
        String id = DeploymentRod.binding(leader.getMainHandItem());
        ctx.assertTrue(!id.isEmpty() && PearlRecord.v2(record(id)) && !record(id).has("members"), "binding is a v2 record without a roster");
        return id;
    }

    private static void command(ServerPlayer player, String line) {
        // 根只给管理员（作者 11-06 夜）：源提到权限等级 2；队员本身也只能是管理员（NullCrew.OPS_ONLY）
        player.level().getServer().getCommands().performPrefixedCommand(CommandGameTests.asOp(player).withSuppressedOutput(), line);
    }

    private static boolean inArmyTeam(ServerPlayer p) {
        return p.getTeam() != null && ArmyTeams.TEAM.equals(p.getTeam().getName());
    }

    /** ① 拿竿左键开选编队界面（挥手 / 攻击方块 / 攻击实体三处入口），右键后紧跟的挥手不算，无图腾不开 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_crew_left_click", structure = "fakesoldiers-gametest:arena", maxTicks = 200)
    public void leftClickOpensThePicker(GameTestHelper ctx) {
        LeaderPanelGameTests.run(ctx, "gt_pc_left", (player, tick) -> {
            var world = ctx.getLevel();
            if (tick < 3) return false;
            if (tick == 3) {
                rodInHand(player);
                StrikeInteractions.airSwing(player);
                ctx.assertTrue(player.containerMenu instanceof SquadPanel panel && PanelFixtures.mode(panel) == SquadPanel.Mode.PICK
                        && SquadPanel.ui(player).pending.kind().equals("pearl") && PearlRodPanel.fromHand(player), "air swing with the rod opens the pearl picker");
                player.containerMenu.clicked(SquadPanel.BACK6, 0, ClickType.PICKUP, player);
                ctx.assertTrue(player.containerMenu == player.inventoryMenu, "back from a hand-opened picker closes it");
                return false;
            }
            if (tick == 10) {
                StrikeInteractions.rightClick(player);
                StrikeInteractions.airSwing(player);
                ctx.assertTrue(player.containerMenu == player.inventoryMenu, "the swing that follows a right click is not a left click");
                return false;
            }
            if (tick == 17) {
                BlockPos pos = player.blockPosition().below();
                var before = world.getBlockState(pos);
                var result = AttackBlockCallback.EVENT.invoker().interact(player, world, InteractionHand.MAIN_HAND, pos, Direction.UP);
                ctx.assertTrue(result == InteractionResult.FAIL && world.getBlockState(pos) == before, "left click on a block must not break it");
                ctx.assertTrue(player.containerMenu instanceof SquadPanel, "left click on a block opens the picker");
                player.closeContainer();
                return false;
            }
            if (tick == 24) {
                var pig = EntityType.PIG.create(world, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                pig.setPos(player.getX() + 2, player.getY(), player.getZ());
                world.addFreshEntity(pig);
                float health = pig.getHealth();
                var result = StrikeInteractions.onAttackEntity(player, world, InteractionHand.MAIN_HAND, pig, null);
                ctx.assertTrue(result == InteractionResult.FAIL && pig.getHealth() == health, "left click on an entity is cancelled (owner 11-06: only opens the picker)");
                ctx.assertTrue(player.containerMenu instanceof SquadPanel, "left click on an entity opens the picker");
                player.closeContainer();
                pig.discard();
                return false;
            }
            if (tick == 31) {
                player.getEnderChestInventory().setItem(0, player.getInventory().getItem(9).copy());
                player.getInventory().setItem(9, ItemStack.EMPTY);
                StrikeInteractions.airSwing(player);
                ctx.assertTrue(player.containerMenu == player.inventoryMenu
                        && LeaderNotify.pending(player).contains("需要首领信物"),
                        "without a valid totem the picker stays closed and says why: " + LeaderNotify.pending(player));
                SoldierGameTests.log("AC-PEARL-CREW-1: rod left click (swing / block / entity) opens the pearl picker; right-click swing ignored; no totem refused");
                return true;
            }
            return false;
        });
    }

    /** ② 按编队号绑定 → 补兵 → 发射包含新兵；旧冻结名单的绑定只是预定，不占兵（deploy_1206 裁决 5，DEP1206 B1），兵照样进这批 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_crew_squads", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void bindBySquadTakesSoldiersAtLaunch(GameTestHelper ctx) {
        int[] phase = {0}, launched = {-1};
        String[] rodId = {null};
        LeaderPanelGameTests.run(ctx, "gt_pc_squads", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            if (phase[0] == 0) {
                if (tick < 3) return false;
                stage(ctx, player, 3, 1);
                phase[0] = 1; return false;
            }
            if (phase[0] == 1) {
                if (heldIn(3).size() != 1) return false;
                rodInHand(player);
                rodId[0] = bindHand(ctx, player, Set.of(3), Set.of());
                ctx.assertTrue(PearlRecord.squads(record(rodId[0])).equals(List.of(3)) && heldIn(3).stream().noneMatch(DeploymentReservations::reserved),
                        "binding stores squad 3 and reserves nobody");
                ctx.assertTrue(LoreAsserts.raw(player.getMainHandItem()).lines().stream().anyMatch(l -> l.getString().contains("绑定 编队 3")), "rod lore names the squad");
                stage(ctx, player, 3, 2);
                phase[0] = 2; return false;
            }
            if (phase[0] == 2) {
                List<String> staged = heldIn(3);
                if (staged.size() != 3) return false;
                // 第三名写在一条还没发射的旧冻结名单记录里：只有已出发的投送占兵（DEP1206 B1），他照样进这批
                String busy = staged.get(2);
                JsonObject legacy = new JsonObject();
                legacy.addProperty("owner", player.getStringUUID()); legacy.addProperty("state", "bound");
                var members = new com.google.gson.JsonArray(); var m = new JsonObject();
                m.addProperty("name", busy); m.addProperty("life", StagedBots.life(busy)); members.add(m);
                legacy.add("members", members);
                WorldState.root().getAsJsonObject(DeploymentClaims.PEARL_KEY).add("gt-legacy-fixture", legacy);
                DeploymentReservations.invalidate();
                ctx.assertTrue(!DeploymentReservations.reserved(busy), "a bound legacy roster no longer reserves its member");
                NullStrike.settings(player).deploy = StrikeSettings.Deploy.SURGE;
                player.setYRot(0); player.setXRot(55);
                ItemStack rod = player.getMainHandItem();
                PearlDeployment.use(player, rod);
                ctx.assertTrue(rod.isEmpty(), "launch consumes the rod");
                var names = PearlRecord.members(record(rodId[0])).stream().map(row -> PearlRecord.text(row, "name")).sorted().toList();
                ctx.assertTrue(names.equals(staged.stream().sorted().toList()), "launch takes the squad as it is now, incl. reinforcement and the bound legacy member: " + names);
                launched[0] = tick; phase[0] = 3; return false;
            }
            if (PearlDeployment.inFlight() != 0 && tick - launched[0] < 180) return false;
            record("gt-legacy-fixture").addProperty("state", "unbound");
            var names = PearlRecord.members(record(rodId[0])).stream().map(row -> PearlRecord.text(row, "name")).toList();
            for (String name : names) {
                BotUnit unit = NullArmy.units().get(name);
                ctx.assertTrue(unit != null && !held(unit) && server.getPlayerList().getPlayer(unit.id).level() == ctx.getLevel(), "launched soldier landed and was released: " + name);
            }
            ctx.assertTrue(heldIn(3).isEmpty(), "nobody stays on standby");
            SoldierGameTests.log("AC-PEARL-CREW-2: v2 squad binding, reinforcement and bound legacy member included at launch, three landings");
            return true;
        });
    }

    /** ③ 换首领：有效投送谁都能扔（generation_1206 G3.3），旧首领照样能发射自己绑的竿；解绑要信物，新首领能解 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_crew_handoff", structure = "fakesoldiers-gametest:arena", maxTicks = 700)
    public void permissionFollowsTheTotem(GameTestHelper ctx) {
        int[] phase = {0}, launched = {-1};
        String next = "gt_pc_hand_b";
        ItemStack[] rods = new ItemStack[2];
        LeaderPanelGameTests.run(ctx, "gt_pc_hand_a", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            ServerPlayer heir = server.getPlayerList().getPlayerByName(next);
            try {
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    CritFixGameTests.spawn(ctx, next, new Vec3(12.5, 1, 10.5), 0);
                    stage(ctx, player, 3, 2);
                    phase[0] = 1; return false;
                }
                if (phase[0] == 1) {
                    if (heir == null || heir.tickCount < 2 || heldIn(3).size() != 2) return false;
                    rodInHand(player); bindHand(ctx, player, Set.of(3), Set.of()); rods[0] = player.getMainHandItem().copy();
                    rodInHand(player); bindHand(ctx, player, Set.of(3), Set.of()); rods[1] = player.getMainHandItem().copy();
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    heir.getInventory().setItem(9, Tokens.issue(server, LeaderArmy.nul()));
                    phase[0] = 2; return false;
                }
                if (phase[0] == 2) {
                    if (!heir.getUUID().equals(NullArmy.leader())) return false;
                    heir.getEnderChestInventory().setItem(0, rods[1]);
                    PearlRodPanel.openRods(heir);
                    int undo = -1;
                    for (int i = 0; i < 45; i++) if (heir.containerMenu.getSlot(i).getItem().is(Items.SHEARS)
                            && heir.containerMenu.getSlot(i).getItem().getHoverName().getString().contains("末影箱")) undo = i;
                    ctx.assertTrue(undo >= 0, "new leader sees the unbind choice");
                    heir.containerMenu.clicked(undo, 0, ClickType.PICKUP, heir);
                    ctx.assertTrue(DeploymentRod.binding(heir.getEnderChestInventory().getItem(0)).isEmpty(), "new leader can unbind a rod the former leader bound");
                    heir.closeContainer();
                    player.setItemInHand(InteractionHand.MAIN_HAND, rods[0]);
                    player.setYRot(0); player.setXRot(55);
                    PearlDeployment.use(player, player.getMainHandItem());
                    ctx.assertTrue(player.getMainHandItem().isEmpty() && PearlDeployment.inFlight() == 2, "a valid delivery is thrown by whoever holds it, the former leader included");
                    launched[0] = tick; phase[0] = 3; return false;
                }
                if (PearlDeployment.inFlight() != 0 && tick - launched[0] < 180) return false;
                ctx.assertTrue(heldIn(3).isEmpty(), "both soldiers landed and were released");
                SoldierGameTests.log("AC-PEARL-CREW-3: new leader unbound one rod; former leader launched the other");
                CritFixGameTests.kill(ctx, next);
                return true;
            } catch (RuntimeException failure) {
                CritFixGameTests.kill(ctx, next);
                throw failure;
            }
        });
    }

    /** ④ 珍珠单波（deploy_1206 裁决 5）：一次全发，收起信物也照常落地，不留发射中的批次挡出兵 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_crew_stand_down", structure = "fakesoldiers-gametest:arena", maxTicks = 1100)
    public void standDownCancelsSending(GameTestHelper ctx) {
        int[] phase = {0}, dropped = {-1};
        String[] rodId = {null};
        LeaderPanelGameTests.run(ctx, "gt_pc_stand", (player, tick) -> {
            if (phase[0] == 0) {
                if (tick < 3) return false;
                stage(ctx, player, 3, 3);
                phase[0] = 1; return false;
            }
            if (phase[0] == 1) {
                if (heldIn(3).size() != 3) return false;
                rodInHand(player);
                rodId[0] = bindHand(ctx, player, Set.of(3), Set.of());
                var settings = NullStrike.settings(player); settings.deploy = StrikeSettings.Deploy.BATCH; settings.deployWave = 1; settings.deployGap = 20;
                player.setYRot(0); player.setXRot(55);
                PearlDeployment.use(player, player.getMainHandItem());
                ctx.assertTrue(!DeploymentFixtures.sending() && record(rodId[0]).get("cursor").getAsInt() == 3
                        && PearlRecord.text(record(rodId[0]), "state").equals("consumed"), "pearl is one wave: all three leave at once, nothing left sending (deploy_1206 裁决 5)");
                player.getEnderChestInventory().setItem(0, player.getInventory().getItem(9).copy());
                player.getInventory().setItem(9, ItemStack.EMPTY);
                dropped[0] = tick; phase[0] = 2; return false;
            }
            if (!heldIn(3).isEmpty()) { ctx.assertTrue(tick - dropped[0] < 300, "the single wave lands without a leader"); return false; }
            ctx.assertTrue(!DeploymentFixtures.sending(), "a consumed single wave never blocks deployment");
            SoldierGameTests.log("AC-PEARL-CREW-4: single wave of 3 landed %d ticks after the totem was put away", tick - dropped[0]);
            return true;
        });
    }

    /** ⑤ 队员：邀请 → 接受 → 选中投送 → 玩家落到目标；leave / 移除后不再出现 */
    @GameTest(environment = "fakesoldiers-gametest:ac_pearl_crew_player", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void crewMemberIsDeliveredByPearl(GameTestHelper ctx) {
        int[] phase = {0}, launched = {-1};
        BlockPos[] target = {null};
        String crewName = "gt_pc_crew_b";
        LeaderPanelGameTests.run(ctx, "gt_pc_crew_a", (player, tick) -> {
            var server = ctx.getLevel().getServer();
            ServerPlayer crew = server.getPlayerList().getPlayerByName(crewName);
            try {
                if (phase[0] == 0) {
                    if (tick < 3) return false;
                    CritFixGameTests.spawn(ctx, crewName, new Vec3(14.5, 1, 4.5), 0);
                    phase[0] = 1; return false;
                }
                if (phase[0] == 1) {
                    if (crew == null || crew.tickCount < 2) return false;
                    SquadPanel.openCrew(player);
                    var panel = (SquadPanel) player.containerMenu;
                    int cell = PanelFixtures.crewCellIndex(panel, crew.getUUID());
                    ctx.assertTrue(cell >= 0, "online non-bot player is listed for invitation");
                    // 作者 11-06 夜：队员只能是管理员——邀请非管理员当场拒、不发邀请
                    ctx.assertTrue(!Perm.op(crew), "fixture: crew starts as a non-operator");
                    panel.clicked(cell, 0, ClickType.PICKUP, player);
                    var bar = LeaderNotify.pending(player);
                    ctx.assertTrue(ArmyFixtures.pendingToken(crew.getUUID()) == null && !bar.isEmpty() && bar.get(bar.size() - 1).equals(NullCrew.OPS_ONLY),
                            "inviting a non-operator is refused with " + NullCrew.OPS_ONLY + ", queue " + bar);
                    server.getPlayerList().op(new net.minecraft.server.players.NameAndId(crew.getGameProfile()),
                            java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
                    ctx.assertTrue(Perm.op(crew), "fixture: crew is an operator after addToOperators");
                    panel.clicked(cell, 0, ClickType.PICKUP, player);
                    String token = ArmyFixtures.pendingToken(crew.getUUID());
                    ctx.assertTrue(token != null && !NullCrew.has(crew.getUUID()), "invitation alone does not register");
                    command(crew, "playerecho crew accept " + token);
                    ctx.assertTrue(NullCrew.has(crew.getUUID()) && inArmyTeam(crew), "accepting registers and joins sr_army");
                    player.closeContainer();

                    rodInHand(player);
                    PearlRodPanel.openFromHand(player);
                    var picker = (SquadPanel) player.containerMenu;
                    int at = PanelFixtures.crewCellIndex(picker, crew.getUUID());
                    // R14（作者 11-08）：没有「— 队员 —」类别牌，队员排在最后、另起一行
                    ctx.assertTrue(at >= 0 && at % 9 == 0 && java.util.stream.IntStream.range(0, 45).noneMatch(i -> picker.getSlot(i).getItem().getHoverName().getString().equals("— 队员 —")),
                            "crew start their own row, no category badge: cell " + at);
                    player.closeContainer();
                    String id = bindHand(ctx, player, Set.of(), Set.of(crew.getUUID()));
                    ctx.assertTrue(PearlRecord.crew(record(id)).equals(List.of(crew.getUUID())), "binding stores the crew member");
                    player.setYRot(0); player.setXRot(55);
                    var hit = (net.minecraft.world.phys.BlockHitResult) player.pick(128, 1, false);
                    target[0] = hit.getBlockPos();
                    PearlDeployment.use(player, player.getMainHandItem());
                    ctx.assertTrue(player.getMainHandItem().isEmpty(), "launch consumes the rod");
                    ctx.assertTrue(crew.getY() > target[0].getY() + 20, "crew member is moved to the launch point");
                    var row = PearlRecord.members(record(id)).getFirst();
                    ctx.assertTrue(PearlRecord.player(row) && PearlRecord.done(row), "a player is done as soon as the pearl leaves");
                    launched[0] = tick; phase[0] = 2; return false;
                }
                if (phase[0] == 2) {
                    // 一颗珍珠落在第一档（50–70°），离发射点水平 13.5–26 格、方位随机（design/pearl_crew.md §8：GameTest 判 ≤ 30 格）
                    double r = Math.hypot(crew.getX() - target[0].getX() - .5, crew.getZ() - target[0].getZ() - .5);
                    // 散射落点可能是场地边缘的墙顶或邻格结构（0.9.0 二验 y 高出 8 格、r 13），只判落地 + 水平 ≤ 30 格
                    boolean down = crew.onGround() && crew.getY() < target[0].getY() + 20 && r <= 30;
                    if (!down) {
                        ctx.assertTrue(tick - launched[0] < 150, "crew member must land within 30 blocks of the target: r=" + r + " y=" + crew.getY() + " ground=" + crew.onGround());
                        return false;
                    }
                    ctx.assertTrue(crew.isAlive() && crew.getHealth() >= 10, "pearl landing, not a 32-block fall: health " + crew.getHealth());
                    command(crew, "playerecho crew leave");
                    ctx.assertTrue(!NullCrew.has(crew.getUUID()) && !inArmyTeam(crew), "leave unregisters and leaves sr_army");
                    rodInHand(player);
                    PearlRodPanel.openFromHand(player);
                    ctx.assertTrue(PanelFixtures.crewCellIndex(((SquadPanel) player.containerMenu), crew.getUUID()) < 0, "a crew member who left is no longer offered");
                    player.closeContainer();
                    // 再登记一次，首领在面板移除（点两次确认）
                    NullCrew.invite(player, crew);
                    command(crew, "playerecho crew accept " + ArmyFixtures.pendingToken(crew.getUUID()));
                    ctx.assertTrue(NullCrew.has(crew.getUUID()), "re-registered");
                    SquadPanel.openCrew(player);
                    var panel = (SquadPanel) player.containerMenu;
                    int cell = PanelFixtures.crewCellIndex(panel, crew.getUUID());
                    panel.clicked(cell, 0, ClickType.PICKUP, player);
                    ctx.assertTrue(NullCrew.has(crew.getUUID()), "first click only asks for confirmation");
                    panel.clicked(cell, 0, ClickType.PICKUP, player);
                    ctx.assertTrue(!NullCrew.has(crew.getUUID()) && !inArmyTeam(crew), "second click removes the member");
                    player.closeContainer();
                    // 撤掉 op 的队员：下一次读名单就删行、移出 sr_army
                    NullCrew.invite(player, crew);
                    command(crew, "playerecho crew accept " + ArmyFixtures.pendingToken(crew.getUUID()));
                    ctx.assertTrue(NullCrew.has(crew.getUUID()), "re-registered once more");
                    server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(crew.getGameProfile()));
                    ctx.assertTrue(!NullCrew.has(crew.getUUID()) && !NullCrew.has(WorldState.root(), crew.getUUID()) && !inArmyTeam(crew),
                            "a de-opped member is dropped on the next check");
                    SoldierGameTests.log("AC-PEARL-CREW-6: invite/accept, crew row with badge, player delivered by pearl, leave and leader removal");
                    CritFixGameTests.kill(ctx, crewName);
                    return true;
                }
                return false;
            } catch (RuntimeException failure) {
                if (crew != null) {
                    NullCrew.remove(WorldState.root(), crew.getUUID());
                    server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(crew.getGameProfile()));
                }
                CritFixGameTests.kill(ctx, crewName);
                throw failure;
            }
        });
    }
}
