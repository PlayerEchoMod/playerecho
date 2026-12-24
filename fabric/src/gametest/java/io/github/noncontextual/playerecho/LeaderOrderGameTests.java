package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.army.OrderFixtures;
import io.github.noncontextual.playerecho.ui.PanelFixtures;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.ui.SquadPanel;
import io.github.noncontextual.playerecho.ui.StrikePanel;
import io.github.noncontextual.playerecho.army.Hostility;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Dismissal;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.unit.Formation;
import io.github.noncontextual.playerecho.unit.LeaderDraws;
import io.github.noncontextual.playerecho.unit.MaceKit;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.CalloutAnswer;
import io.github.noncontextual.playerecho.unit.Stance;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.move.NavGeometry;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.SpokeNight;
import io.github.noncontextual.playerecho.world.DeathSound;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.brain.core.OrderView;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;

/** 领袖通用命令的行为验收（AC §25 AC-CMD-2..42 的第 1 期部分，design/leader_commands.md 10-31 第二版） */
public class LeaderOrderGameTests {
    // ---------------- 夹具 ----------------

    /**
     * 一支有领袖的军队：80 × 80 平地，领袖（Carpet 假人，主手有效图腾）在 (40.5, 1, 20.5)，ranks 里的兵在 z = 24 一排出兵；
     * 全部接管后每 tick 调 body(领袖, 第几 tick)，返回 true = 完成
     */
    static void army(GameTestHelper ctx, long seed, String lead, int soldiers, BiFunction<ServerPlayer, Long, Boolean> body) {
        TroopFixture[] r = new TroopFixture[soldiers];
        java.util.Arrays.fill(r, TroopFixture.SOLDIER);
        army(ctx, seed, lead, r, body);
    }

    static void army(GameTestHelper ctx, long seed, String lead, TroopFixture[] ranks, BiFunction<ServerPlayer, Long, Boolean> body) {
        rounds(ctx, 1, k -> seed, k -> lead, ranks, k -> body);
    }

    /**
     * 同一测试里顺序跑 n 场（第 k 场种子 seedOf(k)、领袖 leadOf(k)、每 tick 调 bodyOf(k)）：上一场完成、清场后下一场重新布场出兵。
     * 换场在同一个每 tick 回调里做（回调里不能再登记 runAtEveryTick：GameTestState 正在遍历它的表）
     */
    static void rounds(GameTestHelper ctx, int n, java.util.function.IntFunction<Long> seedOf, java.util.function.IntFunction<String> leadOf, TroopFixture[] ranks,
                       java.util.function.IntFunction<BiFunction<ServerPlayer, Long, Boolean>> bodyOf) {
        MinecraftServer server = ctx.getLevel().getServer();
        int[] stage = {0}, round = {0};
        long[] t0 = {ctx.getTick()};
        @SuppressWarnings("unchecked") BiFunction<ServerPlayer, Long, Boolean>[] body = new BiFunction[]{bodyOf.apply(0)};
        setup(ctx, seedOf.apply(0), leadOf.apply(0));
        ctx.failIfEver(() -> {
            if (stage[0] == 9) return;
            String lead = leadOf.apply(round[0]);
            ServerPlayer p = server.getPlayerList().getPlayerByName(lead);
            try {
                switch (stage[0]) {
                    case -1 -> {
                        setup(ctx, seedOf.apply(round[0]), lead);
                        body[0] = bodyOf.apply(round[0]);
                        stage[0] = 0;
                        t0[0] = ctx.getTick();
                    }
                    case 0 -> {
                        if (p == null || p.tickCount < 2) {
                            if (ctx.getTick() - t0[0] > 400) throw SoldierGameTests.error(ctx, "fixture: leader did not join");
                            return;
                        }
                        p.getInventory().clearContent();
                        p.setItemInHand(InteractionHand.MAIN_HAND, Tokens.issue(server, LeaderArmy.nul()));
                        for (int i = 0; i < ranks.length; i++)
                            SoldierGameTests.spawn(ctx, new Vec3(36.5 + i % 10, 1, 24.5 + i / 10), 0f, ranks[i], p.getUUID());
                        stage[0] = 1;
                        t0[0] = ctx.getTick();
                    }
                    case 1 -> {
                        // 领袖上线后 60 tick 内服务端不处理它的交互包（ServerPlayNetworkHandler.canInteractWithGame）
                        if (NullArmy.soldiers().size() < ranks.length || !p.connection.hasClientLoaded()) {
                            if (ctx.getTick() - t0[0] > 600) throw SoldierGameTests.error(ctx, "fixture: soldiers did not join");
                            return;
                        }
                        stage[0] = 2;
                        t0[0] = ctx.getTick();
                    }
                    default -> {
                        if (body[0].apply(p, ctx.getTick() - t0[0])) {
                            cleanup(ctx, lead);
                            if (++round[0] < n) {
                                stage[0] = -1;
                                return;
                            }
                            stage[0] = 9;
                            SoldierGameTests.finish(ctx);
                        }
                    }
                }
            } catch (RuntimeException | AssertionError e) {
                stage[0] = 9;
                cleanup(ctx, lead);
                throw e;
            }
        });
    }

    private static void setup(GameTestHelper ctx, long seed, String lead) {
        MinecraftServer server = ctx.getLevel().getServer();
        SoldierGameTests.reset(ctx, seed);
        SoldierGameTests.arena(ctx, 8);
        Tokens.issue(server, LeaderArmy.nul());
        CritFixGameTests.spawn(ctx, lead, new Vec3(40.5, 1, 20.5), 0);
        TIME0.put(lead, ctx.getLevel().getDayTime());
        GtEvents.notifyLogging = true;
        GtEvents.notifications.clear();
    }

    static final List<String> EXTRAS = new ArrayList<>();
    static final Map<String, Long> TIME0 = new HashMap<>();

    static void cleanup(GameTestHelper ctx, String lead) {
        MinecraftServer server = ctx.getLevel().getServer();
        // BF1127 T
        ServerPlayer leadNow = server.getPlayerList().getPlayerByName(lead);
        java.util.UUID leadId = leadNow == null ? null : leadNow.getUUID();
        Dismissal.dismissWhere(server, q -> q.level() == ctx.getLevel() || leadId != null && NullArmy.unitOf(q) != null && leadId.equals(NullArmy.unitOf(q).owner));
        SoldierGameTests.clearTargetsHere(ctx);
        if (server.getPlayerList().getPlayerByName(lead) != null) CritFixGameTests.kill(ctx, lead);
        for (String e : EXTRAS) if (server.getPlayerList().getPlayerByName(e) != null) CritFixGameTests.kill(ctx, e);
        EXTRAS.clear();
        Long t0 = TIME0.remove(lead);
        if (t0 != null) ctx.getLevel().setDayTime(t0);
        GtEvents.logging = false;
        GtEvents.LOG.clear();
        GtEvents.notifyLogging = false;
        GtEvents.notifications.clear();
        LeaderArmy.logging = false;
        LeaderArmy.EVENTS.clear();
        MessageLog.stop();
        LeaderArmy.clearAll();
        LeaderClick.clear();
        LeaderDispatcher.clearMemory();
        SquadPanel.clear();
        NullArmy.formation = Formation.FREE;
    }

    /** 以玩家 p 执行命令：根只给管理员（作者 11-06 夜），源提到权限等级 2 过根；领袖判定仍按 p 身上的信物 */
    static CommandGameTests.Run cmd(ServerPlayer p, String c) {
        return CommandGameTests.run(CommandGameTests.asOp(p), c);
    }

    static String text(CommandGameTests.Run r) {
        return String.join(" | ", r.out().strings());
    }

    /** 执行命令并取回执：成功回执进动作栏（LeaderNotify），失败与 status 在命令输出里 */
    record Said(int result, String text) {}

    static Said say(ServerPlayer p, String c) {
        int n = GtEvents.notifications.size();
        var r = cmd(p, c);
        return new Said(r.result(), String.join(" | ", GtEvents.notifications.subList(n, GtEvents.notifications.size())) + " || " + text(r));
    }

    static String bar(int from) {
        return String.join(" | ", GtEvents.notifications.subList(Math.min(from, GtEvents.notifications.size()), GtEvents.notifications.size()));
    }

    static List<ServerPlayer> units(MinecraftServer server) {
        List<ServerPlayer> l = new ArrayList<>();
        for (BotUnit u : NullArmy.soldiers()) {
            ServerPlayer q = server.getPlayerList().getPlayer(u.id);
            if (q != null) l.add(q);
        }
        return l;
    }

    static boolean anyTargets(LivingEntity e) {
        for (BotUnit u : NullArmy.soldiers()) if (u.target == e) return true;
        return false;
    }

    static int targeting(LivingEntity e) {
        int n = 0;
        for (BotUnit u : NullArmy.soldiers()) if (u.target == e) n++;
        return n;
    }

    static double horiz(Vec3 a, Vec3 b) {
        double dx = a.x - b.x, dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    static Vec3 v(UnitOrders.Pt p) {
        return new Vec3(p.x(), p.y(), p.z());
    }

    static <T extends Mob> T calm(GameTestHelper ctx, EntityType<T> type, Vec3 rel) {
        T m = ctx.spawn(type, rel);
        m.setNoAi(true);
        m.setPersistenceRequired();
        m.setSilent(true);
        return m;
    }

    /** 同 calm，但拿斧穿满甲：残血时留着打必输，避险的测试用（空手不动的对手，残血留着打才是对的） */
    static <T extends Mob> T deadly(GameTestHelper ctx, EntityType<T> type, Vec3 rel) {
        T m = calm(ctx, type, rel);
        m.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_AXE));
        m.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(Items.NETHERITE_HELMET));
        m.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
        m.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, new ItemStack(Items.NETHERITE_LEGGINGS));
        m.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new ItemStack(Items.NETHERITE_BOOTS));
        return m;
    }

    static ServerPlayer fake(GameTestHelper ctx, String name, Vec3 rel, boolean enemy) {
        MinecraftServer server = ctx.getLevel().getServer();
        ServerPlayer q = server.getPlayerList().getPlayerByName(name);
        if (q == null) {
            if (!EXTRAS.contains(name)) {
                EXTRAS.add(name);
                CritFixGameTests.spawn(ctx, name, rel, 180);
            }
            return null;
        }
        if (enemy) q.addTag("sr.enemy");
        else q.removeTag("sr.enemy");
        return q;
    }

    static LeaderArmy army() {
        return LeaderArmy.nul();
    }

    static Squad sq(int n) {
        return LeaderArmy.nul().squads[n];
    }

    /** 兵的驻扎点（主世界） */
    static Vec3 holdPt(ServerPlayer q) {
        UnitOrders.Pts pts = army().points.get(q.getName().getString().toLowerCase(Locale.ROOT));
        if (pts == null) return null;
        // 驻扎带目的地（作者 10-31 Q12 起用户驻扎都带点）：点在 slot；内部退回的原地点在 hold
        UnitOrders.Pt pt = pts.slot != null && pts.slot.world().equals(WorldScope.id(q)) ? pts.slot : pts.hold.get(WorldScope.id(q));
        return pt == null ? null : v(pt);
    }

    /** 判据半径：空闲站位半径 + followRadius + 2 格（同 AC-CMD-6 实施记录） */
    static double roamLimit(BotUnit u) {
        return BrainProbe.of(u).legacy("command.homeRadius()",Double.class) + u.habits.profile().num("regroup.followRadius", 2.5) + 2;
    }

    static void swing(ServerPlayer p) {
        p.connection.handleAnimate(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
    }

    static void attack(ServerPlayer p, net.minecraft.world.entity.Entity e) {
        p.connection.handleInteract(ServerboundInteractPacket.createAttackPacket(e, p.isShiftKeyDown()));
    }

    static void look(ServerPlayer p, Vec3 at) {
        p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, at);
    }

    record ServerCommandSourceRun(net.minecraft.commands.CommandSourceStack src) {
        CommandGameTests.Run run(String c) {
            return CommandGameTests.run(src, c);
        }
    }

    // ---------------- AC-CMD-2：持信物即可命令，权限只判一次 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_cmd_2_permission(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        army(ctx, 26001, "gt_cmd2_lead", 1, (p, t) -> {
            ServerPlayer op = fake(ctx, "gt_cmd2_op", new Vec3(30.5, 1, 30.5), false);
            if (op == null || op.tickCount < 2) return false;
            ctx.assertTrue(!Perm.op(p), "fixture: leader should not be an operator");
            // 作者 11-06 夜：非管理员持信物也打不了命令（根要管理员），不进分发函数
            GtEvents.authCalls = 0;
            CommandGameTests.assertRootDenied(ctx, p, "playerecho army stance passive @all", "pecho army stance passive @all");
            ctx.assertTrue(GtEvents.authCalls == 0, "AC-CMD-2: refused root still reached the dispatcher, auth calls " + GtEvents.authCalls);
            GtEvents.authCalls = 0;
            var r = say(p, "playerecho army stance passive @all");
            boolean allPassive = true;
            // @all = 这个阵营池表里的编队（70c95982 起池表按名单定，别的阵营的人物槽 / 外援槽不在 NULL 军里，不受命令）
            for (int n : SquadSelectors.squadSet(army().faction, SquadSelectors.ALL_SQUADS)) allPassive &= sq(n).state.stance().equals("passive");
            ctx.assertTrue(r.result() == 1 && allPassive, "AC-CMD-2: holder (perm 0) refused: " + r.text());
            ctx.assertTrue(GtEvents.authCalls == 1, "AC-CMD-2: auth calls " + GtEvents.authCalls);
            server.getPlayerList().op(new net.minecraft.server.players.NameAndId(op.getGameProfile()),
                    java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), java.util.Optional.empty());
            try {
                GtEvents.authCalls = 0;
                r = say(op, "playerecho army stance active");
                ctx.assertTrue(r.result() == 0 && sq(Squad.POOL_SOLDIER).state.stance().equals("passive") && r.text().contains("dev as"), "AC-CMD-2: op without token: " + r.text());
                ctx.assertTrue(GtEvents.authCalls == 1, "AC-CMD-2: auth calls (op) " + GtEvents.authCalls);
                GtEvents.authCalls = 0;
                r = say(op, "playerecho dev as null army stance active");
                boolean allActive = true;
                for (int n : SquadSelectors.squadSet(army().faction, SquadSelectors.ALL_SQUADS)) allActive &= sq(n).state.stance().equals("active");
                ctx.assertTrue(r.result() == 1 && allActive && r.text().contains("[dev]"), "AC-CMD-2: dev leader: " + r.text());
                ctx.assertTrue(GtEvents.authCalls == 1, "AC-CMD-2: auth calls (dev) " + GtEvents.authCalls);
                // 作废的图腾
                op.setItemInHand(InteractionHand.MAIN_HAND, p.getMainHandItem().copy());
                Tokens.issue(server, LeaderArmy.nul());
                GtEvents.authCalls = 0;
                r = say(p, "playerecho army stance passive");
                ctx.assertTrue(r.result() == 0 && sq(Squad.POOL_SOLDIER).state.stance().equals("active"), "AC-CMD-2: void token accepted: " + r.text());
                ctx.assertTrue(GtEvents.authCalls == 1, "AC-CMD-2: auth calls (void) " + GtEvents.authCalls);
            } finally {
                server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(op.getGameProfile()));
            }
            SoldierGameTests.log("AC-CMD-2 pass: holder ok (all 28 squads passive), op refused with hint, dev leader ok [dev], void token refused; 1 auth call each");
            return true;
        });
    }

    // ---------------- AC-CMD-3：面板按钮与命令同一入口 ----------------

    /** 比较用的状态：编队状态、开关、开门中心 */
    static String state(ServerPlayer p) {
        return army().file.json().toString() + "|" + DeathSound.on() + "|" + SpokeNight.on() + "|" + NullStrike.settings(p).kind;
    }

    static void restore(ServerPlayer p, String st) {
        String[] f = st.split("\\|");
        army().file.read(com.google.gson.JsonParser.parseString(f[0]).getAsJsonObject());
        if (DeathSound.on() != Boolean.parseBoolean(f[1])) DeathSound.toggle();
        if (SpokeNight.on() != Boolean.parseBoolean(f[2])) SpokeNight.toggle(p.level().getServer());
        NullStrike.settings(p).kind = TargetKind.valueOf(f[3]);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ac_cmd_3_panel_same_entry(GameTestHelper ctx) {
        int[] stage = {0};
        long[] mark = {0};
        List<String> clickLog = new ArrayList<>();
        String[] after = {null};
        army(ctx, 26003, "gt_cmd3_lead", 2, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    if (t < 20) return false;
                    // Current direct controls (main-panel toggles). Gate target choices use the separate selector workflow, not phantom panel slots.
                    List<StrikePanel.Control> controls = List.of(StrikePanel.Control.SOUND, StrikePanel.Control.SPOKE);
                    StrikePanel h = null;
                    // 光效、死亡音效 11-15 起在开发者面板（panel_tidy_1115 #10），要管理员
                    CommandGameTests.op(p, true);
                    for (StrikePanel.Control c : controls) {
                        ctx.assertTrue(where(c) != null && PanelFixtures.slot(where(c), c) >= 0,
                                "AC-CMD-3: expected current direct control is absent: " + c);
                        StrikePanel.openView(p, where(c));
                        h = (StrikePanel) p.containerMenu;
                        String before = state(p);
                        GtEvents.logging = true;
                        GtEvents.LOG.clear();
                        h.clicked(PanelFixtures.slot(h.view(), c), 0, ClickType.PICKUP, p); PanelGameTests.through(p);
                        List<String> log = new ArrayList<>(GtEvents.LOG);
                        String st = state(p);
                        StrikePanel.openView(p, where(c));
                        h = (StrikePanel) p.containerMenu;
                        String command = "/pecho config null " + (c == StrikePanel.Control.SOUND
                                ? "deathsound " + (DeathSound.on() ? "on" : "off")
                                : "spokenight " + (SpokeNight.on() ? "on" : "off"));
                        ctx.assertTrue(log.size() == 1, "AC-CMD-3: " + c + " click made " + log.size() + " dispatch records");
                        restore(p, before);
                        GtEvents.LOG.clear();
                        var r = cmd(p, command.substring(1));
                        ctx.assertTrue(r.result() == 1, "AC-CMD-3: " + c + " command '" + command + "' failed: " + text(r));
                        ctx.assertTrue(GtEvents.LOG.equals(log), "AC-CMD-3: " + c + " records differ: click " + log + " vs command " + GtEvents.LOG);
                        ctx.assertTrue(state(p).equals(st), "AC-CMD-3: " + c + " state " + state(p) + " vs click " + st);
                        restore(p, before);
                    }
                    CommandGameTests.op(p, false);
                    // 编队属性页（stance_v3 §7、§10）：交战姿态 / 移动命令页 → 下一步 → 全选 →「应用到编队」= 1 条分发，与等价命令同记录同状态
                    for (String[] f : new String[][]{{"stance", "passive"}, {"order", "follow"}}) {
                        String before = state(p);
                        GtEvents.logging = true;
                        GtEvents.LOG.clear();
                        StrikePanel.openView(p, StrikePanel.View.MAIN);
                        if (f[0].equals("stance")) PanelGameTests.stance(p, f[1]); else PanelGameTests.move(p, f[1]);
                        List<String> log = new ArrayList<>(GtEvents.LOG);
                        String st = state(p);
                        String command = "playerecho army null " + f[0] + " " + f[1] + " @all";
                        ctx.assertTrue(log.size() == 1 && p.containerMenu instanceof StrikePanel m && m.view() == StrikePanel.View.MAIN,
                                "AC-CMD-3: " + f[1] + " page made " + log + " and ended on " + p.containerMenu);
                        restore(p, before);
                        GtEvents.LOG.clear();
                        var r = cmd(p, command);
                        ctx.assertTrue(r.result() == 1, "AC-CMD-3: " + f[1] + " command '" + command + "' failed: " + text(r));
                        ctx.assertTrue(GtEvents.LOG.equals(log), "AC-CMD-3: " + f[1] + " records differ: panel " + log + " vs command " + GtEvents.LOG);
                        ctx.assertTrue(state(p).equals(st), "AC-CMD-3: " + f[1] + " state " + state(p) + " vs panel " + st);
                        restore(p, before);
                    }
                    // 驻扎：移动命令页 → 下一步 → 全选 →「下一步：在世界中点目的地」= 选点状态，无分发；之后一次左键方块 = 1 条分发，与等价命令（填上坐标）相同
                    StrikePanel.openView(p, StrikePanel.View.MAIN);
                    String before = state(p);
                    GtEvents.LOG.clear();
                    PanelGameTests.move(p, "hold");
                    ctx.assertTrue(GtEvents.LOG.isEmpty() && OrderFixtures.pick(p) != null, "AC-CMD-3: 驻扎 dispatched " + GtEvents.LOG);
                    look(p, ctx.absoluteVec(new Vec3(40.5, 0.99, 40.5)));
                    swing(p);
                    clickLog.addAll(GtEvents.LOG);
                    after[0] = state(p);
                    ctx.assertTrue(clickLog.size() == 1 && clickLog.get(0).startsWith("null order area ") && clickLog.get(0).endsWith(" @all"), "AC-CMD-3: hold-pick click gave " + clickLog);
                    restore(p, before);
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (t - mark[0] < 6) return false;
                    GtEvents.LOG.clear();
                    String c = clickLog.get(0);
                    var r = cmd(p, "playerecho army " + c);
                    ctx.assertTrue(r.result() == 1 && GtEvents.LOG.equals(clickLog), "AC-CMD-3: hold-pick command records " + GtEvents.LOG + " vs " + clickLog);
                    ctx.assertTrue(state(p).equals(after[0]), "AC-CMD-3: hold-pick state differs");
                    SoldierGameTests.log("AC-CMD-3 pass: 2 direct toggles + 交战姿态 / 跟随 pages + 驻扎 pick: 1 dispatch record each, command = click (record and state)");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-4 / 5：被动交战 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_4_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void ac_cmd_4_passive_1(GameTestHelper ctx) { passive(ctx, 26041); }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_4_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void ac_cmd_4_passive_2(GameTestHelper ctx) { passive(ctx, 26042); }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_4_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2600)
    public void ac_cmd_4_passive_3(GameTestHelper ctx) { passive(ctx, 26043); }

    /**
     * 6 兵被动跟随（stance_v3 §2：被动不再主动打敌对怪）。②孤立获取：没打过我们的（平静的狼、末影人、猪灵、亮处蜘蛛 / 洞穴蜘蛛、P、Q）一起放 400 tick，
     * 没有兵以它们为目标；敌对怪（尸壳、苦力怕）一次放一只，100 tick 内没人以它为目标、也不可打；尸壳真打了一名兵后 20 tick 内至少 1 名兵以它为目标。
     * 暗处蜘蛛关在封死的盒子里只核可打判定（被动下不可打）。
     * ①资格谓词：攻击目标（平静的狼）可打；P 打兵后可打，最后一次动手满 600 tick 后不可打；改主动后同一组实体的结果与 isEnemy 逐个相同
     */
    static void passive(GameTestHelper ctx, long seed) {
        MinecraftServer server = ctx.getLevel().getServer();
        Map<String, LivingEntity> e = new HashMap<>();
        long[] mark = {0}, hitAt = {0};
        int[] stage = {0}, k = {0};
        List<String> report = new ArrayList<>();
        army(ctx, seed, "gt_cmd4_lead", 6, (p, t) -> {
            ServerPlayer P = fake(ctx, "gt_cmd4_p", new Vec3(28.5, 1, 40.5), false);
            ServerPlayer Q = fake(ctx, "gt_cmd4_q", new Vec3(52.5, 1, 40.5), true);
            switch (stage[0]) {
                case 0 -> {
                    if (P == null || Q == null || P.tickCount < 2 || Q.tickCount < 2) return false;
                    if (mark[0] == 0) {
                        var r = say(p, "playerecho army stance passive");
                        ctx.assertTrue(r.result() == 1, "AC-CMD-4: stance passive failed: " + r.text());
                        mark[0] = t;
                    }
                    // 全部兵听到被动之后再布置（听到延迟最多 60 tick）
                    if (t - mark[0] < LeaderDraws.HEAR_MAX + 5) return false;
                    for (int x = 36; x <= 38; x++) for (int y = 1; y <= 3; y++) for (int z = 39; z <= 41; z++)
                        if (x != 37 || z != 40 || y == 3) ctx.setBlock(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
                    e.put("darkSpider", calm(ctx, EntityType.SPIDER, new Vec3(37.5, 1, 40.5)));
                    e.put("wolf", calm(ctx, EntityType.WOLF, new Vec3(40.5, 1, 40.5)));
                    e.put("enderman", calm(ctx, EntityType.ENDERMAN, new Vec3(43.5, 1, 40.5)));
                    e.put("lightSpider", calm(ctx, EntityType.SPIDER, new Vec3(46.5, 1, 40.5)));
                    e.put("caveSpider", calm(ctx, EntityType.CAVE_SPIDER, new Vec3(49.5, 1, 40.5)));
                    e.put("piglin", calm(ctx, EntityType.PIGLIN, new Vec3(55.5, 1, 40.5)));
                    for (LivingEntity x : e.values()) {
                        x.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);
                        x.setHealth(1024);
                    }
                    e.put("P", P);
                    e.put("Q", Q);
                    for (ServerPlayer pl : List.of(P, Q)) pl.setInvulnerable(true);
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    long d = t - mark[0];
                    for (String n : List.of("wolf", "enderman", "lightSpider", "caveSpider", "piglin", "P", "Q"))
                        ctx.assertTrue(!anyTargets(e.get(n)), "AC-CMD-4 ②: passive targeted " + n + " at tick " + d);
                    if (d == 80) {
                        ServerPlayer sp = units(server).get(0);
                        ctx.assertTrue(e.get("darkSpider").getLightLevelDependentMagicValue() < 0.5f && !CalloutAnswer.enemyOf(sp, e.get("darkSpider")),
                                "AC-STANCE3-1: dark (hostile) spider attackable under passive before it hit us (brightness " + e.get("darkSpider").getLightLevelDependentMagicValue() + ")");
                        ctx.assertTrue(e.get("lightSpider").getLightLevelDependentMagicValue() >= 0.5f && !CalloutAnswer.enemyOf(sp, e.get("lightSpider")),
                                "AC-CMD-4 ①: bright spider attackable under passive");
                    }
                    if (d < 400) return false;
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    // 敌对怪一次放一只：100 tick 不打；尸壳真打了兵之后打（反击记录）
                    String[] names = {"zombie", "creeper"};
                    if (k[0] >= names.length) {
                        P.attack(units(server).get(0));
                        hitAt[0] = t;
                        stage[0] = 3;
                        mark[0] = t;
                        return false;
                    }
                    String n = names[k[0]];
                    LivingEntity x = e.get(n);
                    if (x == null) {
                        x = k[0] == 0 ? calm(ctx, EntityType.HUSK, new Vec3(40.5, 1, 36.5)) : calm(ctx, EntityType.CREEPER, new Vec3(40.5, 1, 36.5));
                        x.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024);
                        x.setHealth(1024);
                        e.put(n, x);
                        mark[0] = t;
                        return false;
                    }
                    long d = t - mark[0];
                    if (d <= 100) {
                        ctx.assertTrue(!anyTargets(x) && !CalloutAnswer.enemyOf(units(server).get(0), x),
                                "AC-STANCE3-1: passive targeted the hostile " + n + " that never hit us, tick " + d);
                        if (d < 100) return false;
                        if (n.equals("creeper")) {
                            report.add(n + " ignored 100");
                            x.discard();
                            k[0]++;
                            return false;
                        }
                        ServerPlayer sp = units(server).get(0);
                        float hp = sp.getHealth();
                        ctx.assertTrue(((Mob) x).doHurtTarget(ctx.getLevel(), sp) && sp.getHealth() < hp, "AC-STANCE3-1 fixture: the husk's real melee must hurt a soldier");
                        return false;
                    }
                    if (anyTargets(x)) {
                        report.add(n + " after its hit " + (d - 100));
                        x.discard();
                        k[0]++;
                        return false;
                    }
                    ctx.assertTrue(d <= 120, "AC-STANCE3-1: passive did not target " + n + " within 20 ticks after it hit a soldier");
                }
                case 3 -> {
                    if (anyTargets(P)) {
                        report.add("P " + (t - mark[0]));
                        stage[0] = 4;
                        mark[0] = t;
                    } else ctx.assertTrue(t - mark[0] < 20, "AC-CMD-4 ①: P not targeted within 20 ticks after hitting a soldier");
                }
                case 4 -> {
                    // 攻击目标（平静的狼）对本编队可打（资格谓词，听到之后）
                    if (t - mark[0] == 1) say(p, "playerecho army order attack " + e.get("wolf").getStringUUID());
                    if (t - mark[0] < 80) return false;
                    ServerPlayer sp = units(server).get(0);
                    ctx.assertTrue(CalloutAnswer.enemyOf(sp, e.get("wolf")), "AC-CMD-4 ①: the attack target (calm wolf) not attackable under passive");
                    ctx.assertTrue(!CalloutAnswer.enemyOf(sp, e.get("enderman")), "AC-CMD-4 ①: enderman attackable under passive");
                    say(p, "playerecho army order attack end");
                    stage[0] = 5;
                    mark[0] = t;
                }
                case 5 -> {
                    long sinceHit = t - hitAt[0];
                    if (sinceHit < 620) return false;
                    ServerPlayer sp = units(server).get(0);
                    ctx.assertTrue(!CalloutAnswer.enemyOf(sp, P), "AC-CMD-4 ①: P attackable 600 ticks after its last hit");
                    say(p, "playerecho army stance active");
                    stage[0] = 6;
                    mark[0] = t;
                }
                case 6 -> {
                    if (t - mark[0] < 80) return false;
                    ServerPlayer sp = units(server).get(0);
                    for (String n : List.of("wolf", "enderman", "lightSpider", "caveSpider", "piglin", "P", "Q", "darkSpider")) {
                        LivingEntity x = e.get(n);
                        // 11-02 主动交战生物编辑（a1044cec，TODO 4za6）：中立生物（亮处蜘蛛、末影人、猪灵…）没在「交战设置」里选为攻击时，只在生气 / 敌对时打
                        boolean want = Stance.neutral(x) ? Stance.passive(sp, x) || Hostility.of(LeaderArmy.ofUnit(NullArmy.unitOf(sp)), x) != Hostility.Level.NEUTRAL : MaceKit.isEnemy(sp, x), got = CalloutAnswer.enemyOf(sp, x);
                        ctx.assertTrue(want == got, "AC-CMD-4 ① control: active " + n + " attackable " + got + " vs isEnemy " + want);
                    }
                    for (LivingEntity x : e.values()) if (!(x instanceof ServerPlayer)) x.discard();
                    SoldierGameTests.log("AC-CMD-4 seed %d pass: 7 non-attackables untouched 400 ticks; hostile mobs %s; attack target attackable; P expires; active = isEnemy", seed, report);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /** AC-CMD-5：主动下正在打带 sr.enemy、未动手的 D；改被动后每名兵在自己听到的那一 tick 之后不以 D 为目标；D 打了兵后重新被获取 */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_5", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_cmd_5_switch_mid_fight(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0}, seq = {0};
        Map<UUID, Long> heardAt = new HashMap<>();
        army(ctx, 26005, "gt_cmd5_lead", 4, (p, t) -> {
            ServerPlayer D = fake(ctx, "gt_cmd5_d", new Vec3(40.5, 1, 40.5), true);
            if (D == null || D.tickCount < 2) return false;
            D.setInvulnerable(true);
            switch (stage[0]) {
                case 0 -> {
                    if (!anyTargets(D)) {
                        ctx.assertTrue(t < 400, "AC-CMD-5: active soldiers did not engage D");
                        return false;
                    }
                    var r = say(p, "playerecho army stance passive");
                    ctx.assertTrue(r.result() == 1, "AC-CMD-5: " + r.text());
                    seq[0] = sq(Squad.POOL_SOLDIER).seq;
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    for (BotUnit u : NullArmy.soldiers()) {
                        if (u.heardSeq == seq[0]) heardAt.putIfAbsent(u.id, t);
                        Long h = heardAt.get(u.id);
                        if (h != null && t > h) ctx.assertTrue(u.target != D, "AC-CMD-5: a soldier still on D " + (t - h) + " ticks after it heard passive");
                        if (h == null) ctx.assertTrue(t - mark[0] <= LeaderDraws.HEAR_MAX + 1, "AC-CMD-5: a soldier never heard passive");
                    }
                    if (t - mark[0] < 100) return false;
                    D.attack(units(server).get(0));
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (anyTargets(D)) {
                        SoldierGameTests.log("AC-CMD-5 pass: D dropped from each soldier's hear tick on (hear delays %s), re-acquired %d ticks after it hit", heardAt.values(), t - mark[0]);
                        return true;
                    }
                    ctx.assertTrue(t - mark[0] < 20, "AC-CMD-5: D not re-acquired after hitting");
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-6：自由活动 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_6_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_cmd_6_free_roam_1(GameTestHelper ctx) { freeRoam(ctx, 26061); }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_6_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_cmd_6_free_roam_2(GameTestHelper ctx) { freeRoam(ctx, 26062); }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_6_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4000)
    public void ac_cmd_6_free_roam_3(GameTestHelper ctx) { freeRoam(ctx, 26063); }

    /**
     * AC-CMD-6（作者 10-31 Q12、Q13 改写）：8 士兵 `order area ~ ~ ~ 20`（中心 = 领袖脚下），领袖走开 40 格，1200 tick 无敌人：
     * 每名离中心 ≤ 20 + 2 × 空闲站位半径 + 2；各兵"离中心最大距离"的中位数 ≥ 10 格、至少 1 名 > 15 格；至少 1 名在走。
     * 对照：同一中心改下驻扎，到点后 400 tick 内每名离自己的驻扎点 ≤ followRadius + 空闲站位半径 + 2
     */
    static void freeRoam(GameTestHelper ctx, long seed) {
        MinecraftServer server = ctx.getLevel().getServer();
        Map<UUID, Vec3> lastPos = new HashMap<>();
        Map<UUID, Double> path = new HashMap<>(), far = new HashMap<>(), holdFar = new HashMap<>();
        Vec3[] centre = {null};
        long[] mark = {0};
        int[] stage = {0};
        army(ctx, seed, "gt_cmd6_lead", 8, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    if (t < 60) return false;
                    centre[0] = p.position();
                    var r = say(p, "playerecho army order area ~ ~ ~ 20");
                    ctx.assertTrue(r.result() == 1 && sq(Squad.POOL_SOLDIER).state.order().type().equals("free") && sq(Squad.POOL_SOLDIER).state.order().dest() != null, "AC-CMD-6: " + r.text());
                    stage[0] = 10;
                    mark[0] = t;
                }
                case 10 -> {
                    // 领袖在全部兵听到自由活动之后再走开（听到之前兵照旧跟随）
                    if (t - mark[0] < LeaderDraws.HEAR_MAX + 5) return false;
                    for (ServerPlayer q : units(server)) lastPos.put(q.getUUID(), q.position());
                    p.teleportTo(p.getX(), p.getY(), p.getZ() + 40);
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    long k = t - mark[0];
                    for (ServerPlayer q : units(server)) {
                        BotUnit u = NullArmy.unitOf(q);
                        double d = horiz(q.position(), centre[0]), limit = 20 + 2 * BrainProbe.of(u).legacy("command.homeRadius()",Double.class) + 2;
                        ctx.assertTrue(d <= limit, String.format(Locale.ROOT, "AC-CMD-6: %s %.1f from the centre (limit %.1f) at tick %d",
                                q.getName().getString(), d, limit, k));
                        far.merge(q.getUUID(), d, Math::max);
                        path.merge(q.getUUID(), horiz(q.position(), lastPos.get(q.getUUID())), Double::sum);
                        lastPos.put(q.getUUID(), q.position());
                    }
                    if (k < 1200) return false;
                    int moved = 0, wide = 0;
                    List<Double> maxes = new ArrayList<>(far.values());
                    java.util.Collections.sort(maxes);
                    for (ServerPlayer q : units(server)) if (path.get(q.getUUID()) >= 2) moved++;
                    for (double m : maxes) if (m > 15) wide++;
                    double med = (maxes.get(3) + maxes.get(4)) / 2;
                    StringBuilder radii = new StringBuilder();
                    for (ServerPlayer q : units(server)) radii.append(String.format(Locale.ROOT, " %.1f", far.get(q.getUUID())));
                    SoldierGameTests.log("AC-CMD-6 seed %d: max distance from centre median %.1f, %d > 15, %d walked >= 2 blocks; max:%s", seed, med, wide, moved, radii);
                    ctx.assertTrue(moved >= 1, "AC-CMD-6: nobody wandered");
                    ctx.assertTrue(med >= 10, "AC-CMD-6: median max distance " + med + " < 10");
                    ctx.assertTrue(wide >= 1, "AC-CMD-6: nobody used the outer part of the radius: " + maxes);
                    // 对照：同一中心驻扎
                    var r = say(p, String.format(Locale.ROOT, "playerecho army order area %.3f %.3f %.3f", centre[0].x, centre[0].y, centre[0].z));
                    ctx.assertTrue(r.result() == 1, "AC-CMD-6 control: " + r.text());
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    boolean all = true;
                    for (ServerPlayer q : units(server)) if (holdPt(q) == null || horiz(q.position(), holdPt(q)) > roamLimit(NullArmy.unitOf(q))) all = false;
                    if (!all) {
                        ctx.assertTrue(t - mark[0] < 900, "AC-CMD-6 control: hold soldiers did not reach their slots within 900 ticks");
                        return false;
                    }
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    for (ServerPlayer q : units(server)) {
                        double d = horiz(q.position(), holdPt(q));
                        ctx.assertTrue(d <= roamLimit(NullArmy.unitOf(q)), String.format(Locale.ROOT, "AC-CMD-6 control: %s %.1f from its hold slot", q.getName().getString(), d));
                        holdFar.merge(q.getUUID(), horiz(q.position(), centre[0]), Math::max);
                    }
                    if (t - mark[0] < 400) return false;
                    List<Double> hm = new ArrayList<>(holdFar.values());
                    java.util.Collections.sort(hm);
                    SoldierGameTests.log("AC-CMD-6 seed %d control: hold soldiers stayed at their slots, max distance from centre median %.1f", seed, (hm.get(3) + hm.get(4)) / 2);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-43：驻扎、自由活动必须带点（作者 10-31 Q12） ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_43", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void ac_cmd_43_coords_required(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        army(ctx, 26043, "gt_cmd43_lead", 2, (p, t) -> {
            if (t < 20) return false;
            // ① 坐标缺一半、半径越界、没有这个指令：拒绝（键入命令出错进聊天栏），编队状态与序号不变；dev 代理同样拒绝
            String before = army().file.json().toString();
            for (String c : List.of("order area ~ ~", "order area ~ ~ ~ 129", "order area -1 @0s", "order free ~ ~ ~", "order follow radius 3")) {
                var r = cmd(p, "playerecho army " + c);
                ctx.assertTrue(r.result() == 0, "AC-CMD-43 ①: '" + c + "' -> " + r.result() + " " + text(r));
            }
            var dev = CommandGameTests.run(server.createCommandSourceStack(), "playerecho dev as null army order area ~ ~");
            ctx.assertTrue(dev.result() == 0, "AC-CMD-43 ①: dev free without a point -> " + dev.result() + " " + text(dev));
            ctx.assertTrue(army().file.json().toString().equals(before), "AC-CMD-43 ①: rejected orders changed the army state");
            // ② ~ ~ ~ = 下令者脚下，与键入同一坐标的结果相同
            Vec3 at = p.position();
            var r = cmd(p, "playerecho army order area ~ ~ ~ @all");
            ctx.assertTrue(r.result() == 1, "AC-CMD-43 ②: hold ~ ~ ~ " + text(r));
            UnitOrders.Pt d = sq(Squad.POOL_SOLDIER).state.order().dest();
            ctx.assertTrue(d != null && Math.abs(d.x() - at.x) < 1e-6 && Math.abs(d.y() - at.y) < 1e-6 && Math.abs(d.z() - at.z) < 1e-6, "AC-CMD-43 ②: ~ ~ ~ gave " + d + " leader at " + at);
            String viaTilde = sq(Squad.POOL_SOLDIER).state.order().type() + " " + sq(Squad.POOL_SOLDIER).state.order().dest();
            cmd(p, "playerecho army order follow @all");
            cmd(p, String.format(Locale.ROOT, "playerecho army order area %.6f %.6f %.6f @all", at.x, at.y, at.z));
            // 科学计数法不悄悄截断（原版解析读到 E 就停）：拒绝
            ctx.assertTrue(cmd(p, "playerecho army order area 1.5E7 64 0 20 @all").result() == 0, "AC-CMD-43 ②: 1.5E7 accepted");
            UnitOrders.Pt td = sq(Squad.POOL_SOLDIER).state.order().dest();
            ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.order().type().equals("hold") && td != null && Math.abs(td.x() - d.x()) < 1e-5 && Math.abs(td.y() - d.y()) < 1e-5 && Math.abs(td.z() - d.z()) < 1e-5
                    && td.world().equals(d.world()), "AC-CMD-43 ②: typed coordinates " + td + " vs ~ " + viaTilde);
            r = cmd(p, "playerecho army order area ~ ~2 ~ 20 @all");
            d = sq(Squad.POOL_SOLDIER).state.order().dest();
            ctx.assertTrue(r.result() == 1 && sq(Squad.POOL_SOLDIER).state.order().type().equals("free") && d != null && Math.abs(d.y() - (at.y + 2)) < 1e-6, "AC-CMD-43 ②: free ~ ~2 ~ gave " + d);
            r = cmd(p, "playerecho army order patrol line ~ ~ ~ ~10 ~ ~ @all");
            var route = sq(Squad.POOL_SOLDIER).state.order().route();
            ctx.assertTrue(r.result() == 1 && route != null && route.pts().size() == 2 && Math.abs(route.pts().get(1).x() - route.pts().get(0).x() - 10) < 1e-6,
                    "AC-CMD-43 ②: patrol with ~ " + text(r) + " " + route);
            SoldierGameTests.log("AC-CMD-43: hold / free without a point rejected (state unchanged, dev too); ~ ~ ~ = leader's feet, same as typed coordinates; ~ works for free and patrol");
            return true;
        });
    }

    // ---------------- AC-CMD-44：画完路线后的潜行左键不把巡逻换成跟随我（作者 10-31 bug） ----------------

    /**
     * 作者 10-31「有时候 shift+左键标巡逻点的时候怎么会跟随我」：①按住潜行左键（每 tick 一个挥手包，30 tick）完成路线 → 巡逻留着、1 条分发；
     * ②松开后 20 tick 内再潜行左键不取消；③过了 20 tick 后同样不取消，均提示打开首领面板；
     * ④路点 < 2：第一个潜行手势只提示，第二个才取消
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_44", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ac_cmd_44_sneak_after_route(GameTestHelper ctx) {
        long[] mark = {-1};
        int[] from = {0};
        Object[] completedOrder = {null};
        army(ctx, 26044, "gt_cmd44_lead", 1, (p, t) -> {
            if (t < 20) return false;
            if (mark[0] < 0) mark[0] = t;
            long k = t - mark[0];
            Vec3 A = ctx.absoluteVec(new Vec3(30.5, 0.99, 40.5)), B = ctx.absoluteVec(new Vec3(50.5, 0.99, 40.5));
            GtEvents.logging = true;
            GtEvents.notifyLogging = true;
            if (k == 0) {
                StrikePanel.open(p);
                PanelGameTests.move(p, "patrol");
                GtEvents.LOG.clear();
                look(p, A);
                swing(p);
            } else if (k == 6) {
                look(p, B);
                swing(p);
            } else if (k >= 12 && k < 42) {
                // ① 按住潜行左键 30 tick：一个手势
                p.setShiftKeyDown(true);
                swing(p);
                p.setShiftKeyDown(false);
                if (k == 41) {
                    ctx.assertTrue(GtEvents.LOG.size() == 1 && GtEvents.LOG.get(0).startsWith("null order patrol line ") && sq(Squad.POOL_SOLDIER).state.order().type().equals("patrol"),
                            "AC-CMD-44 ①: holding sneak-left gave " + GtEvents.LOG + " state " + sq(Squad.POOL_SOLDIER).state);
                    completedOrder[0] = sq(Squad.POOL_SOLDIER).state.order();
                }
            } else if (k == 50) {
                // ② 松开（最后一个包在 41）后再按，离完成 < 20 tick
                from[0] = GtEvents.notifications.size();
                p.setShiftKeyDown(true);
                swing(p);
                p.setShiftKeyDown(false);
                ctx.assertTrue(GtEvents.LOG.size() == 1 && sq(Squad.POOL_SOLDIER).state.order().type().equals("patrol") && completedOrder[0].equals(sq(Squad.POOL_SOLDIER).state.order()) && OrderFixtures.pick(p) == null && GtEvents.notifications.size() == from[0],
                        "AC-CMD-44 ②: click within 20 ticks " + GtEvents.LOG + " state " + sq(Squad.POOL_SOLDIER).state + " bar " + bar(from[0]));
            } else if (k == 80) {
                // ③ 晚些再按也不改变巡逻
                from[0] = GtEvents.notifications.size();
                p.setShiftKeyDown(true);
                swing(p);
                p.setShiftKeyDown(false);
                ctx.assertTrue(GtEvents.LOG.size() == 1 && sq(Squad.POOL_SOLDIER).state.order().type().equals("patrol") && completedOrder[0].equals(sq(Squad.POOL_SOLDIER).state.order()) && OrderFixtures.pick(p) == null && GtEvents.notifications.size() == from[0], "AC-CMD-44 ③: later sneak changed patrol " + sq(Squad.POOL_SOLDIER).state + " bar " + bar(from[0]));
            } else if (k == 90) {
                // ④ 路点 < 2
                StrikePanel.open(p);
                PanelGameTests.move(p, "patrol");
                look(p, A);
                swing(p);
            } else if (k == 96 || k == 102) {
                from[0] = GtEvents.notifications.size();
                p.setShiftKeyDown(true);
                swing(p);
                p.setShiftKeyDown(false);
                if (k == 96) ctx.assertTrue(OrderFixtures.pick(p) != null && bar(from[0]).contains("至少要 2 个路点才能完成"), "AC-CMD-44 ④: first sneak with 1 point " + bar(from[0]));
                else ctx.assertTrue(OrderFixtures.pick(p) == null, "AC-CMD-44 ④: second sneak did not cancel");
            } else if (k == 104) {
                SoldierGameTests.log("AC-CMD-44 pass: held sneak-left finished the route and kept it, early and later re-clicks keep patrol, 1 point needs two sneaks");
                return true;
            }
            return false;
        });
    }

    // ---------------- AC-CMD-7：驻扎、带目的地、到不了 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_7", structure = "fakesoldiers-gametest:arena_open", maxTicks = 4800)
    public void ac_cmd_7_hold_destination(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0}, barFrom = {0};
        LivingEntity[] foe = {null};
        army(ctx, 26007, "gt_cmd7_lead", 8, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    if (t < 60) return false;
                    // 作者 10-31 Q12：没有原地驻扎，驻扎在领袖脚下（~ ~ ~）；每兵的点 = 那里周围的阵位，下令那一刻采
                    var r = say(p, "playerecho army order area ~ ~ ~");
                    ctx.assertTrue(r.result() == 1, "AC-CMD-7: " + r.text());
                    for (ServerPlayer q : units(server))
                        ctx.assertTrue(holdPt(q) != null && horiz(holdPt(q), p.position()) < 12, "AC-CMD-7: hold slot not sampled around the leader at dispatch: " + holdPt(q));
                    stage[0] = 50;
                    mark[0] = t;
                }
                case 50 -> {
                    // 驻扎带点：先走到各自的阵位（Q12 前是原地驻扎，点 = 此刻位置，不用等）；并且已经听到驻扎（听到延迟 3–60 tick，leader_commands §4.5）：
                    // 点按下令时的位置采，兵站着就「到了」，首领下一 tick 就走开，还没听到的兵照旧跟首领跑（red_ledger §7：盐 5 的 7.6 格）
                    boolean all = true;
                    for (ServerPlayer q : units(server)) {
                        var heard = NullArmy.unitOf(q).orderHeard;
                        if (horiz(q.position(), holdPt(q)) > roamLimit(NullArmy.unitOf(q)) || heard == null || heard.order() == null || !"hold".equals(heard.order().type())) all = false;
                    }
                    if (!all) {
                        ctx.assertTrue(t - mark[0] < 600, "AC-CMD-7 ①: soldiers did not reach their hold slots within 600 ticks");
                        return false;
                    }
                    p.teleportTo(p.getX(), p.getY(), p.getZ() + 40);
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    for (ServerPlayer q : units(server)) {
                        double d = horiz(q.position(), holdPt(q));
                        ctx.assertTrue(d <= roamLimit(NullArmy.unitOf(q)), String.format(Locale.ROOT, "AC-CMD-7 ①: %s %.1f from its hold point", q.getName().getString(), d));
                    }
                    if (t - mark[0] < 600) return false;
                    Husk h = SoldierGameTests.dummy(ctx, new Vec3(40.5, 1, 34.5));
                    h.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(20);
                    h.setHealth(20);
                    foe[0] = h;
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (foe[0].isAlive()) {
                        ctx.assertTrue(t - mark[0] < 600, "AC-CMD-7 ①: soldiers did not kill the enemy 10 blocks out");
                        return false;
                    }
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    boolean all = true;
                    for (ServerPlayer q : units(server)) if (horiz(q.position(), holdPt(q)) > roamLimit(NullArmy.unitOf(q))) all = false;
                    if (!all) {
                        ctx.assertTrue(t - mark[0] < 400, "AC-CMD-7 ①: soldiers not back at their hold points within 400 ticks after the fight");
                        return false;
                    }
                    // ② 带目的地：30 格外的方块上表面
                    Vec3 R = ctx.absoluteVec(new Vec3(10.5, 1, 40.5));
                    var r = say(p, String.format(Locale.ROOT, "playerecho army order area %.1f %.1f %.1f", R.x, R.y, R.z));
                    ctx.assertTrue(r.result() == 1, "AC-CMD-7 ②: " + r.text());
                    stage[0] = 4;
                    mark[0] = t;
                }
                case 4 -> {
                    int in = 0;
                    for (ServerPlayer q : units(server)) {
                        UnitOrders.Pt slot = army().points.get(q.getName().getString().toLowerCase(Locale.ROOT)).slot;
                        if (slot != null && horiz(q.position(), v(slot)) <= roamLimit(NullArmy.unitOf(q))) in++;
                    }
                    if (in < 7) {
                        ctx.assertTrue(t - mark[0] < 600, "AC-CMD-7 ②: only " + in + "/8 at their slots around the destination");
                        return false;
                    }
                    SoldierGameTests.log("AC-CMD-7 ②: %d/8 at their destination slots after %d ticks", in, t - mark[0]);
                    stage[0] = 5;
                    mark[0] = t;
                }
                case 5 -> {
                    // 到了按驻扎处理：不漫步（离自己的点 ≤ 判据半径），600 tick
                    for (ServerPlayer q : units(server)) {
                        UnitOrders.Pts pts = army().points.get(q.getName().getString().toLowerCase(Locale.ROOT));
                        if (pts.travel) continue;
                        double d = horiz(q.position(), v(pts.slot));
                        ctx.assertTrue(d <= roamLimit(NullArmy.unitOf(q)), String.format(Locale.ROOT, "AC-CMD-7 ②: %s %.1f from its slot after arriving", q.getName().getString(), d));
                    }
                    if (t - mark[0] < 600) return false;
                    // ②′ 到不了：目的地在封闭石室里
                    for (int x = 50; x <= 76; x++) for (int y = 1; y <= 6; y++) for (int z = 50; z <= 76; z++)
                        if (x == 50 || x == 76 || y == 6 || z == 50 || z == 76) ctx.setBlock(new BlockPos(x, y, z), Blocks.BEDROCK.defaultBlockState());
                    Vec3 R = ctx.absoluteVec(new Vec3(63.5, 1, 63.5));
                    barFrom[0] = GtEvents.notifications.size();
                    var r = say(p, String.format(Locale.ROOT, "playerecho army order area %.1f %.1f %.1f", R.x, R.y, R.z));
                    ctx.assertTrue(r.result() == 1, "AC-CMD-7 ②′: " + r.text());
                    barFrom[0] = GtEvents.notifications.size();
                    stage[0] = 6;
                    mark[0] = t;
                }
                case 6 -> {
                    if (t - mark[0] < LeaderArmy.TRAVEL_TIMEOUT + 60) return false;
                    List<String> unreach = new ArrayList<>();
                    for (String l : GtEvents.notifications.subList(barFrom[0], GtEvents.notifications.size())) if (l.contains("到不了")) unreach.add(l);
                    ctx.assertTrue(unreach.size() == 1 && unreach.get(0).contains("未编队：NULL 士兵到不了（8 人停在原地）"), "AC-CMD-7 ②′: unreachable notices " + unreach);
                    for (ServerPlayer q : units(server)) {
                        UnitOrders.Pts pts = army().points.get(q.getName().getString().toLowerCase(Locale.ROOT));
                        ctx.assertTrue(!pts.travel && pts.slot != null && horiz(v(pts.slot), q.position()) <= roamLimit(NullArmy.unitOf(q)),
                                "AC-CMD-7 ②′: " + q.getName().getString() + " hold point not moved to where it got stuck: travel=" + pts.travel + " slot=" + (pts.slot == null ? null : ctx.relativeVec(v(pts.slot)))
                                        + " at=" + ctx.relativeVec(q.position()) + String.format(Locale.ROOT, " d=%.2f limit=%.2f", pts.slot == null ? Double.NaN : horiz(v(pts.slot), q.position()), roamLimit(NullArmy.unitOf(q))));
                    }
                    SoldierGameTests.log("AC-CMD-7 pass: hold held 600 ticks with the leader 40 away, back after a fight; destination reached; unreachable -> 1 notice '%s'", unreach.get(0));
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-9 / 20：换领袖、卸任 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_9", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_cmd_9_leader_change(GameTestHelper ctx) {
        long[] mark = {0};
        int[] stage = {0};
        LivingEntity[] c = {null};
        String[] pts = {null};
        army(ctx, 26009, "gt_cmd9_lead", 3, (p, t) -> {
            ServerPlayer b = fake(ctx, "gt_cmd9_b", new Vec3(30.5, 1, 20.5), false);
            if (b == null || b.tickCount < 2) return false;
            switch (stage[0]) {
                case 0 -> {
                    c[0] = SoldierGameTests.dummy(ctx, new Vec3(10.5, 1, 70.5));
                    say(p, "playerecho army stance passive @0s");
                    say(p, "playerecho army order area ~ ~ ~ @0s");
                    say(p, "playerecho army order attack " + c[0].getStringUUID() + " @0s");
                    pts[0] = army().file.json().get("points").toString();
                    b.getInventory().clearContent();
                    b.setItemInHand(InteractionHand.MAIN_HAND, p.getMainHandItem().copy());
                    p.getInventory().clearContent();
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (t - mark[0] < 5) return false;
                    UnitOrders.State st = sq(Squad.POOL_SOLDIER).state;
                    ctx.assertTrue(b.getUUID().equals(NullArmy.leader()), "AC-CMD-9: B did not become leader");
                    ctx.assertTrue(st.stance().equals("passive") && st.temp() != null && st.temp().target().equals(c[0].getUUID())
                                    && st.temp().fallback().type().equals("hold") && army().file.json().get("points").toString().equals(pts[0]),
                            "AC-CMD-9 ①: squad 1 changed on leader change: " + st);
                    var r = say(b, "playerecho army stance active @0s");
                    ctx.assertTrue(r.result() == 1 && sq(Squad.POOL_SOLDIER).state.stance().equals("active"), "AC-CMD-9 ①: B cannot command soldiers spawned by the previous leader: " + r.text());
                    c[0].discard();
                    SoldierGameTests.log("AC-CMD-9 ① pass: token handed over, squad 1 passive + attack (fallback hold) + hold points kept, B commands");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /**
     * AC-CMD-20：未编队·士兵被动 + 驻扎并攻击一只平静的狼 C（不死，兵看得见）；宽限期内拿开 200 tick 再放回：攻击与反击记录都在；
     * 第二次拿开：第 590 tick P 打一名兵；第 599 tick 攻击与 P 的记录仍在；满 600 tick 之后也一样——没有在线首领时命令原样不动
     *（作者 11-15「首领死了兵留下，保持最后的常驻命令」；design/army_model.md S3.6 取消了原来的「600 tick 卸任」）：第 601、700 tick 攻击还在、
     * 指令仍是同一条驻扎、姿态仍为被动，第 601 tick P 的反击记录还在
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_20", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1900)
    public void ac_cmd_20_standdown(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        LivingEntity[] wolf = {null};
        ItemStack[] token = {null};
        army(ctx, 26020, "gt_cmd20_lead", 4, (p, t) -> {
            ServerPlayer P = fake(ctx, "gt_cmd20_p", new Vec3(44.5, 1, 30.5), false);
            if (P == null || P.tickCount < 2) return false;
            P.setInvulnerable(true);
            switch (stage[0]) {
                case 0 -> {
                    wolf[0] = calm(ctx, EntityType.WOLF, new Vec3(40.5, 1, 32.5));
                    wolf[0].setInvulnerable(true);
                    say(p, "playerecho army order area ~ ~ ~ @0s");
                    say(p, "playerecho army stance passive @0s");
                    say(p, "playerecho army order attack " + wolf[0].getStringUUID() + " @0s");
                    army().counter.hit(UUID.randomUUID(), server.getTickCount());
                    token[0] = p.getMainHandItem().copy();
                    p.getInventory().clearContent();
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (t - mark[0] < 200) return false;
                    p.setItemInHand(InteractionHand.MAIN_HAND, token[0].copy());
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (t - mark[0] < 5) return false;
                    ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.temp() != null && army().counter.size(server.getTickCount()) == 1 && sq(Squad.POOL_SOLDIER).state.stance().equals("passive"),
                            "AC-CMD-20 control: within grace " + sq(Squad.POOL_SOLDIER).state + " counter " + army().counter.size(server.getTickCount()));
                    p.getInventory().clearContent();
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    long k = t - mark[0];
                    if (k == 590) P.attack(units(server).get(0));
                    if (k == 599)
                        ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.temp() != null && army().counter.has(P.getUUID(), server.getTickCount()), "AC-CMD-20: at 599 attack " + sq(Squad.POOL_SOLDIER).state.temp() + " P recorded " + army().counter.has(P.getUUID(), server.getTickCount()));
                    if (k < LeaderArmy.GRACE + 1) return false;
                    UnitOrders.State st = sq(Squad.POOL_SOLDIER).state;
                    if (k == LeaderArmy.GRACE + 1)
                        ctx.assertTrue(st.temp() != null && st.order().type().equals("hold") && st.order().dest() != null && st.stance().equals("passive") && army().counter.has(P.getUUID(), server.getTickCount()),
                                "AC-CMD-20: 601 ticks without a leader nothing is dropped " + st + " counter " + army().counter.size(server.getTickCount()));
                    if (k < 700) return false;
                    ctx.assertTrue(st.temp() != null && st.order().type().equals("hold") && st.order().dest() != null && st.stance().equals("passive") && army().leader == null,
                            "AC-CMD-20: 700 ticks without a leader the squad still has its attack, its hold order and its stance " + st);
                    wolf[0].discard();
                    SoldierGameTests.log("AC-CMD-20 pass: grace keeps attack + counter; after 700 ticks without a leader the order, the attack and the stance are unchanged");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-46：到场跟随（§4.13，作者 11-07） ----------------

    /** 服务端视距 2 区块 → 领袖视距圈 25.6 格（FollowCombatScope.radius）；领袖在 (40.5, 1, 20.5) */
    static final int ENTRY_VIEW = 2;

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_46_1", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_cmd_46_entry_release_near(GameTestHelper ctx) { entry(ctx, 26461, "gt_cmd46a_lead", true, new Vec3(40.5, 1, 42.5), false, true); }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_46_2", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_cmd_46_entry_spawn_near(GameTestHelper ctx) { entry(ctx, 26462, "gt_cmd46b_lead", false, new Vec3(40.5, 1, 42.5), false, true); }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_46_3", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_cmd_46_entry_release_far(GameTestHelper ctx) { entry(ctx, 26463, "gt_cmd46c_lead", true, new Vec3(40.5, 1, 60.5), false, false); }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_46_4", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1200)
    public void ac_cmd_46_entry_hold_kept(GameTestHelper ctx) { entry(ctx, 26464, "gt_cmd46d_lead", true, new Vec3(40.5, 1, 42.5), true, false); }

    /**
     * ⑤跟随我（默认）下 4 名兵到站站定 200 tick 后，领袖以 0.2 格 / tick 走开 40 格（z 20.5 → 60.5）：领袖走出 26 格（130 tick）时每名兵都已离开
     * 自己站定的位置 ≥ 2 格（重新跟随 + 起步反应 ≤ 60 tick，不是站着等 8 秒）；领袖停下后 300 tick 内每名兵离它 ≤ 12 格
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_46_5", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_cmd_46_leader_walks_away(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        Map<String, Vec3> settled = new HashMap<>();
        army(ctx, 26465, "gt_cmd46e_lead", 4, (p, t) -> {
            if (t < 200) return false;
            if (settled.isEmpty()) {
                for (var e : NullArmy.units().entrySet()) settled.put(e.getKey(), server.getPlayerList().getPlayer(e.getValue().id).position());
                mark[0] = t;
            }
            long k = t - mark[0];
            if (k <= 200) {
                Vec3 at = ctx.absoluteVec(new Vec3(40.5, 1, 20.5 + 0.2 * k));
                p.teleportTo(at.x, at.y, at.z);
            }
            if (k == 130)
                for (var e : NullArmy.units().entrySet()) {
                    double d = horiz(server.getPlayerList().getPlayer(e.getValue().id).position(), settled.get(e.getKey()));
                    ctx.assertTrue(d >= 2, "AC-CMD-46 ⑤: " + e.getKey() + " still at its old spot (" + Math.round(d * 10) / 10.0 + ") with the leader 26 blocks away");
                }
            if (k <= 200) return false;
            double worst = 0;
            for (BotUnit u : NullArmy.units().values()) worst = Math.max(worst, horiz(server.getPlayerList().getPlayer(u.id).position(), p.position()));
            if (worst <= 12) {
                SoldierGameTests.log("AC-CMD-46 ⑤ pass: all re-followed, worst " + Math.round(worst * 10) / 10.0 + " blocks " + (k - 200) + " ticks after the leader stopped");
                return true;
            }
            if (k > 500) throw SoldierGameTests.error(ctx, "AC-CMD-46 ⑤: a soldier is %.1f blocks from the leader 300 ticks after it stopped", worst);
            return false;
        });
    }

    /**
     * ⑥读档后第一次有领袖（作者 11-07 裁定）：4 名兵，各编队是系统退回的无点自由活动。把 1 名兵移进第 5 队、第 5 队状态设为带点驻扎（代表领袖下过的指令）。读档后领袖第一次带上信物：1 tick 内未编队·士兵改为跟随我，
     * HEAR_MAX + 2 tick 时池里 3 名兵视图锚点 = 领袖；第 5 队仍是同一条驻扎、那名兵锚点不是领袖；动作栏有一条「已恢复为跟随你」。
     * 对照（同一个测试的前一段）：开服以后信物离手满 GRACE 再拿回——命令不变，没有这条通知
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_46_6", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_cmd_46_new_leader_resumes(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        ItemStack[] token = {null};
        String[] kept = {null};
        UnitOrders.Order[] hold = {null}, was = {null};
        int[] wasSeq = {0};
        army(ctx, 26466, "gt_cmd46f_lead", 4, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    was[0] = sq(Squad.POOL_SOLDIER).state.order();
                    wasSeq[0] = sq(Squad.POOL_SOLDIER).seq;
                    token[0] = p.getMainHandItem().copy();
                    p.getInventory().clearContent();
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (t - mark[0] < LeaderArmy.GRACE + 2) return false;
                    // 对照：开服以后信物离手满 GRACE，命令不动；拿回来也不改、不通知
                    ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.order().same(was[0]) && sq(Squad.POOL_SOLDIER).seq == wasSeq[0],
                            "AC-CMD-46 ⑥ control: orders changed while nobody carried the token " + sq(Squad.POOL_SOLDIER).state);
                    p.setItemInHand(InteractionHand.MAIN_HAND, token[0].copy());
                    stage[0] = 10;
                    mark[0] = t;
                }
                case 10 -> {
                    if (t - mark[0] < 5) return false;
                    ctx.assertTrue(p.getUUID().equals(army().leader) && sq(Squad.POOL_SOLDIER).state.order().same(was[0]) && sq(Squad.POOL_SOLDIER).seq == wasSeq[0]
                            && GtEvents.notifications.stream().noneMatch(s -> s.contains("已恢复为跟随你")), "AC-CMD-46 ⑥ control: taking the token back changed an order or announced a resume " + GtEvents.notifications);
                    // 各编队处于系统退回状态，读档后还没有过领袖
                    p.getInventory().clearContent();
                    army().order(server, java.util.List.of(army().squads), new UnitOrders.Order("free", null, null, 0), server.getTickCount());
                    ctx.assertTrue(LeaderArmy.leftover(sq(Squad.POOL_SOLDIER).state), "AC-CMD-46 ⑥ fixture: no system fallback " + sq(Squad.POOL_SOLDIER).state);
                    kept[0] = NullArmy.units().keySet().iterator().next();
                    army().move(kept[0], 5);
                    hold[0] = new UnitOrders.Order("hold", UnitOrders.Pt.at(p, 0), null, army().id());
                    sq(5).set(new UnitOrders.State("active", hold[0], null));
                    stage[0] = 11;
                    mark[0] = t;
                }
                case 11 -> {
                    if (t - mark[0] < 3) return false;
                    army().hadLeader = false;
                    p.setItemInHand(InteractionHand.MAIN_HAND, token[0].copy());
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    long k = t - mark[0];
                    if (k == 2) ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.order().type().equals("follow"), "AC-CMD-46 ⑥: pool not resumed " + sq(Squad.POOL_SOLDIER).state);
                    if (k < LeaderDraws.HEAR_MAX + 2) return false;
                    for (var e : NullArmy.units().entrySet()) {
                        boolean lead = e.getValue().view.anchor() == OrderView.Anchor.LEADER;
                        ctx.assertTrue(e.getKey().equals(kept[0]) ? !lead : lead, "AC-CMD-46 ⑥: " + e.getKey() + " anchor " + e.getValue().view.anchor());
                    }
                    ctx.assertTrue(sq(5).state.order().same(hold[0]), "AC-CMD-46 ⑥: explicit hold changed " + sq(5).state);
                    ctx.assertTrue(GtEvents.notifications.stream().anyMatch(s -> s.contains("已恢复为跟随你")), "AC-CMD-46 ⑥: no action-bar notice " + GtEvents.notifications);
                    SoldierGameTests.log("AC-CMD-46 ⑥ pass: new leader resumed follow, explicit hold kept");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /**
     * 两名在场兵；hold = false：卸任（C7）把各编队写成无点自由活动（系统退回），领袖仍拿着信物；hold = true：领袖下 `order area ~ ~ ~ @0s`（带点）。
     * 然后一名新兵到场：staged = true 走出兵的真实入口（冻结生成 → BotSpawning.release，同 StrikeJob），false 走不冻结的生成（BotSpawning.spawn，同 /pecho spawn）。
     * follow = true：40 tick 内未编队·士兵改为跟随我、新兵视图锚点 = 领袖，在场两名兵听到后也跟随，400 tick 内新兵离领袖 ≤ 10 格；
     * follow = false：200 tick 内编队指令与序号不变、新兵锚点不是领袖
     */
    static void entry(GameTestHelper ctx, long seed, String lead, boolean staged, Vec3 out, boolean hold, boolean follow) {
        MinecraftServer server = ctx.getLevel().getServer();
        int savedView = server.getPlayerList().getViewDistance();
        long[] mark = {0};
        int[] stage = {0}, seq = {0};
        String[] name = {null};
        UnitOrders.Order[] before = {null};
        army(ctx, seed, lead, 2, (p, t) -> {
            try {
                switch (stage[0]) {
                    case 0 -> {
                        server.getPlayerList().setViewDistance(ENTRY_VIEW);
                        if (hold) say(p, "playerecho army order area ~ ~ ~ @0s");
                        // 系统退回（无点自由活动）：这里直接设置这一状态
                        else army().order(server, java.util.List.of(army().squads), new UnitOrders.Order("free", null, null, 0), server.getTickCount());
                        UnitOrders.Order o = sq(Squad.POOL_SOLDIER).state.order();
                        ctx.assertTrue(hold ? o.type().equals("hold") && o.dest() != null : LeaderArmy.fallback(o), "AC-CMD-46 fixture: pool order " + o);
                        before[0] = o;
                        seq[0] = sq(Squad.POOL_SOLDIER).seq;
                        Vec3 at = staged ? new Vec3(70.5, 1, 70.5) : out;
                        if (!GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(at), 0f, TroopFixture.SOLDIER, p.getUUID(), staged))
                            throw SoldierGameTests.error(ctx, "AC-CMD-46 fixture: spawn refused");
                        name[0] = BotSpawning.lastSpawned;
                        stage[0] = 1;
                        mark[0] = t;
                    }
                    case 1 -> {
                        BotUnit u = NullArmy.units().get(name[0]);
                        if (u == null) {
                            if (t - mark[0] > 400) throw SoldierGameTests.error(ctx, "AC-CMD-46 fixture: new soldier did not join");
                            return false;
                        }
                        if (staged) {
                            ctx.assertTrue(u.command.held(), "AC-CMD-46 fixture: staged soldier not held");
                            ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.order().same(before[0]), "AC-CMD-46: a staged soldier changed the squad order before it came out");
                            if (!BotSpawning.release(server, name[0], ctx.getLevel(), ctx.absoluteVec(out), 0f, null))
                                throw SoldierGameTests.error(ctx, "AC-CMD-46 fixture: release failed");
                        }
                        stage[0] = 2;
                        mark[0] = t;
                    }
                    case 2 -> {
                        long k = t - mark[0];
                        BotUnit u = NullArmy.units().get(name[0]);
                        ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                        UnitOrders.Order o = sq(Squad.POOL_SOLDIER).state.order();
                        if (!follow) {
                            if (k < 200) return false;
                            ctx.assertTrue(o.same(before[0]) && sq(Squad.POOL_SOLDIER).seq == seq[0],
                                    "AC-CMD-46: squad order changed " + before[0] + " -> " + o + " seq " + seq[0] + " -> " + sq(Squad.POOL_SOLDIER).seq);
                            ctx.assertTrue(u.view.anchor() != OrderView.Anchor.LEADER, "AC-CMD-46: new soldier follows the leader (" + u.view.anchor() + ")");
                            SoldierGameTests.log("AC-CMD-46 pass (" + (hold ? "explicit hold kept" : "out of range unchanged") + "): order " + o.type()
                                    + " dist " + Math.round(horiz(q.position(), p.position())));
                            server.getPlayerList().setViewDistance(savedView);
                            return true;
                        }
                        if (stage[0] == 2 && k <= 40) {
                            if (!o.type().equals("follow") || u.view.anchor() != OrderView.Anchor.LEADER) return false;
                            stage[0] = 3;
                            mark[0] = t;
                            return false;
                        }
                        throw SoldierGameTests.error(ctx, "AC-CMD-46: no follow within 40 ticks of entry (order %s, anchor %s)", o, u.view.anchor());
                    }
                    case 3 -> {
                        long k = t - mark[0];
                        BotUnit u = NullArmy.units().get(name[0]);
                        ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                        double d = horiz(q.position(), p.position());
                        if (k == LeaderDraws.HEAR_MAX + 2)
                            for (var e : NullArmy.units().entrySet())
                                ctx.assertTrue(e.getValue().view.anchor() == OrderView.Anchor.LEADER, "AC-CMD-46: squad mate " + e.getKey() + " did not hear follow (" + e.getValue().view.anchor() + ")");
                        if (k > LeaderDraws.HEAR_MAX + 2 && d <= 10) {
                            SoldierGameTests.log("AC-CMD-46 pass (" + (staged ? "release" : "spawn") + " near): follow at entry, at leader after " + k + " ticks, dist " + Math.round(d * 10) / 10.0);
                            server.getPlayerList().setViewDistance(savedView);
                            return true;
                        }
                        if (k > 400) throw SoldierGameTests.error(ctx, "AC-CMD-46: new soldier still %.1f blocks from the leader after 400 ticks", d);
                    }
                    default -> {
                    }
                }
                return false;
            } catch (RuntimeException | AssertionError e) {
                server.getPlayerList().setViewDistance(savedView);
                throw e;
            }
        });
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_11", structure = "fakesoldiers-gametest:arena_open", maxTicks = 600)
    public void ac_cmd_11_strike_forward(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        army(ctx, 26011, "gt_cmd11_lead", 1, (p, t) -> {
            ServerCommandSourceRun op = new ServerCommandSourceRun(server.createCommandSourceStack().withLevel(ctx.getLevel()).withEntity(p).withPosition(p.position()));
            GtEvents.logging = true;
            GtEvents.LOG.clear();
            var r = op.run("playerecho dev as null gate centre self");
            ctx.assertTrue(r.result() == 1 && r.out().strings().stream().anyMatch(line -> line.contains("开门中心：我的位置")),
                    "AC-CMD-11: missing centre confirmation: " + text(r));
            ctx.assertTrue(GtEvents.LOG.equals(List.of("null faction gate centre self")), "AC-CMD-11: unexpected action: " + GtEvents.LOG);
            op.run("playerecho dev as null config deathsound off");
            ctx.assertTrue(!DeathSound.on(), "AC-CMD-11: sound still enabled");
            op.run("playerecho dev as null config deathsound toggle");
            ctx.assertTrue(DeathSound.on(), "AC-CMD-11: toggle did not turn the sound back on");
            r = op.run("playerecho dev as null config gates 6");
            ctx.assertTrue(NullStrike.settings(p).gates == 6, "AC-CMD-11: gate count not applied: " + text(r));
            r = op.run("playerecho dev as null army status");
            ctx.assertTrue(r.result() == 1 && !r.out().strings().isEmpty(), "AC-CMD-11: " + text(r));
            Husk h = SoldierGameTests.dummy(ctx, new Vec3(40.5, 1, 40.5));
            GtEvents.LOG.clear();
            op.run("playerecho dev as null army order attack " + h.getStringUUID() + " @all");
            ctx.assertTrue(GtEvents.LOG.equals(List.of("null order attack " + h.getStringUUID() + " @all")) && army().attacking(h.getUUID()),
                    "AC-CMD-11: attack gave " + GtEvents.LOG);
            h.discard();
            // cmd() 的源是权限等级 2（根只给管理员，作者 11-06 夜），这里用 p 本人的源：非管理员连根都过不了
            CommandGameTests.assertRootDenied(ctx, p, "playerecho dev as null army status", "playerecho army status");
            SoldierGameTests.log("AC-CMD-11 pass: dev as routes gate, config, status and attack with operator permission");
            return true;
        });
    }

    // ---------------- AC-CMD-18 / 19：指令替换、攻击回退 ----------------

    /** AC-CMD-18：未编队·士兵依次下 驻扎（目的地 B）→ 驻扎（目的地 A）→ 巡逻（A、B）→ 自由活动（中心 B）（作者 10-31 Q12 起没有原地版）：每次之后只有一个指令，等于最后一条；上一条的点不再被任何兵使用 */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_18", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_cmd_18_replace(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        int[] i = {0};
        long[] mark = {0};
        army(ctx, 26018, "gt_cmd18_lead", 4, (p, t) -> {
            if (t - mark[0] < 80) return false;
            mark[0] = t;
            Vec3 A = ctx.absoluteVec(new Vec3(20.5, 1, 40.5)), B = ctx.absoluteVec(new Vec3(60.5, 1, 40.5));
            String[] cmds = {String.format(Locale.ROOT, "area %.1f %.1f %.1f", B.x, B.y, B.z), String.format(Locale.ROOT, "area %.1f %.1f %.1f", A.x, A.y, A.z),
                    String.format(Locale.ROOT, "patrol line %.1f %.1f %.1f %.1f %.1f %.1f", A.x, A.y, A.z, B.x, B.y, B.z), String.format(Locale.ROOT, "area %.1f %.1f %.1f 20", B.x, B.y, B.z)};
            String[] type = {"hold", "hold", "patrol", "free"};
            if (i[0] > 0) {
                UnitOrders.State st = sq(Squad.POOL_SOLDIER).state;
                ctx.assertTrue(st.temp() == null && st.order().type().equals(type[i[0] - 1]), "AC-CMD-18: after '" + cmds[i[0] - 1] + "' state " + st);
                for (BotUnit u : NullArmy.soldiers()) {
                    OrderView.Anchor want = switch (i[0] - 1) {
                        case 2 -> OrderView.Anchor.ROUTE;
                        case 3 -> OrderView.Anchor.POINT;
                        default -> OrderView.Anchor.SELF;
                    };
                    ctx.assertTrue(BrainProbe.of(u).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class) == want, "AC-CMD-18: after '" + cmds[i[0] - 1] + "' a soldier's anchor " + BrainProbe.of(u).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class));
                    if (i[0] - 1 == 1) {
                        UnitOrders.Pt slot = army().points.get(server.getPlayerList().getPlayer(u.id).getName().getString().toLowerCase(Locale.ROOT)).slot;
                        ctx.assertTrue(slot != null && BrainProbe.of(u).legacy("view.leashAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class) == null || slot != null && Math.abs(BrainProbe.of(u).legacy("view.leashAt()",io.github.noncontextual.playerecho.brain.core.Vec3.class).x() - slot.x()) < 1e-9,
                                "AC-CMD-18: hold point not replaced by the destination slot");
                    }
                }
            }
            if (i[0] == cmds.length) {
                SoldierGameTests.log("AC-CMD-18 pass: hold B -> hold A -> patrol A B -> free B, one order each time, anchors follow the last one");
                return true;
            }
            var r = say(p, "playerecho army order " + cmds[i[0]] + " @0s");
            ctx.assertTrue(r.result() == 1, "AC-CMD-18: " + r.text());
            i[0]++;
            return false;
        });
    }

    /**
     * AC-CMD-19（驻扎原地一种情形 + 中途补兵 + 攻击中显式下驻扎）：未编队·士兵在 A 驻扎，对 30 格外的尸壳 C 下攻击，兵追过去；C 死后（KILLED，当 tick 结束）
     * 回到驻扎、驻扎点逐兵不变，400 tick 内回到 A；攻击中补的兵在加入那一刻采了驻扎点；攻击 D 中显式下驻扎：攻击结束、驻扎点为此刻位置
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_19", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_cmd_19_attack_revert(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        Map<String, Vec3> hold = new HashMap<>();
        Husk[] c = {null};
        army(ctx, 26019, "gt_cmd19_lead", 6, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    if (t < 40) return false;
                    say(p, "playerecho army order area ~ ~ ~ @0s");
                    for (ServerPlayer q : units(server)) hold.put(q.getName().getString(), holdPt(q));
                    c[0] = SoldierGameTests.dummy(ctx, new Vec3(40.5, 1, 56.5));
                    c[0].getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(60);
                    c[0].setHealth(60);
                    var r = say(p, "playerecho army order attack " + c[0].getStringUUID() + " @0s");
                    ctx.assertTrue(r.result() == 1 && sq(Squad.POOL_SOLDIER).state.temp() != null && sq(Squad.POOL_SOLDIER).state.temp().fallback().type().equals("hold"), "AC-CMD-19: " + r.text());
                    // 攻击中补一名兵
                    SoldierGameTests.spawn(ctx, new Vec3(30.5, 1, 22.5), 0f, TroopFixture.SOLDIER, p.getUUID());
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (NullArmy.soldiers().size() == 7 && hold.size() == 6) {
                        for (ServerPlayer q : units(server))
                            if (!hold.containsKey(q.getName().getString()) && holdPt(q) != null) hold.put(q.getName().getString(), holdPt(q));
                    }
                    if (!c[0].isRemoved()) {
                        ctx.assertTrue(t - mark[0] < 900, "AC-CMD-19: attack target 32 blocks out not killed in 900 ticks");
                        return false;
                    }
                    UnitOrders.State st = sq(Squad.POOL_SOLDIER).state;
                    ctx.assertTrue(st.temp() == null && st.order().type().equals("hold") && st.order().dest() != null, "AC-CMD-19: after C died " + st);
                    ctx.assertTrue(hold.size() == 7, "AC-CMD-19: the soldier added during the attack has no hold point");
                    for (ServerPlayer q : units(server)) ctx.assertTrue(holdPt(q).equals(hold.get(q.getName().getString())), "AC-CMD-19: hold point resampled for " + q.getName().getString());
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    boolean all = true;
                    for (ServerPlayer q : units(server)) if (horiz(q.position(), hold.get(q.getName().getString())) > roamLimit(NullArmy.unitOf(q))) all = false;
                    if (!all) {
                        ctx.assertTrue(t - mark[0] < 400, "AC-CMD-19: not back at the hold points within 400 ticks after C died");
                        return false;
                    }
                    SoldierGameTests.log("AC-CMD-19: back at the original hold points %d ticks after C died", t - mark[0]);
                    Husk d = SoldierGameTests.dummy(ctx, new Vec3(70.5, 1, 70.5));
                    say(p, "playerecho army order attack " + d.getStringUUID() + " @0s");
                    c[0] = d;
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    if (t - mark[0] < 100) return false;
                    // 显式驻扎换一个点（领袖脚下往东 4 格）：每兵的阵位点重采（Q12 起没有原地驻扎，原判据是"点 = 兵此刻位置"）
                    say(p, "playerecho army order area ~4 ~ ~ @0s");
                    UnitOrders.State st = sq(Squad.POOL_SOLDIER).state;
                    ctx.assertTrue(st.temp() == null && st.order().type().equals("hold"), "AC-CMD-19: explicit hold during the attack: " + st);
                    // 判据（AI 助手 11-01 改判据，不是放宽）：原"每兵点都变了"在 HoldCells 下不成立——站格贴整格网格，新目的地只挪 4 格，新旧两组格大半重叠，
                    // 站在重叠格上的兵按"离兵最近"会分回同一格。改为：指令目的地 = 新点，各兵点恰是新目的地重算的那组站格、两两不同
                    UnitOrders.Pt dest = st.order().dest();
                    ctx.assertTrue(dest != null && Math.abs(dest.x() - (p.getX() + 4)) < 1e-6 && Math.abs(dest.z() - p.getZ()) < 1e-6, "AC-CMD-19: explicit hold dest " + dest);
                    List<ServerPlayer> us = units(server);
                    List<Vec3> want = new ArrayList<>();
                    for (var cell : NavGeometry.holdCells(p, dest.x(), dest.y(), dest.z(), us.size())) want.add(new Vec3(cell.x(), cell.y(), cell.z()));
                    List<Vec3> got = new ArrayList<>();
                    for (ServerPlayer q : us) {
                        Vec3 h = holdPt(q);
                        ctx.assertTrue(h != null && want.contains(h) && !got.contains(h), "AC-CMD-19: explicit hold point of " + q.getName().getString() + " = " + h + " not a fresh cell of " + want);
                        got.add(h);
                    }
                    c[0].discard();
                    SoldierGameTests.log("AC-CMD-19 pass (hold-here case): revert keeps the points, late joiner sampled, explicit hold resamples");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-22：反击记录 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_22", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_cmd_22_counterattack(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0}, hitAt = {0}, until = {0};
        int[] stage = {0};
        army(ctx, 26022, "gt_cmd22_lead", 4, (p, t) -> {
            ServerPlayer P = fake(ctx, "gt_cmd22_p", new Vec3(40.5, 1, 34.5), false);
            if (P == null || P.tickCount < 2) return false;
            P.setInvulnerable(true);
            switch (stage[0]) {
                case 0 -> {
                    P.attack(units(server).get(0));
                    hitAt[0] = t;
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (!anyTargets(P)) {
                        ctx.assertTrue(t - mark[0] < 20, "AC-CMD-22 ①: P not counter-attacked under active within 20 ticks");
                        return false;
                    }
                    until[0] = army().counter.until(P.getUUID());
                    say(p, "playerecho army order attack " + P.getStringUUID());
                    say(p, "playerecho army order attack end");
                    ctx.assertTrue(army().counter.until(P.getUUID()) == until[0], "AC-CMD-22 ②: ending the attack changed the counter record");
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (t - hitAt[0] < 300) return false;
                    say(p, "playerecho army stance passive");
                    stage[0] = 3;
                    mark[0] = t;
                }
                case 3 -> {
                    if (t - mark[0] < 80) return false;
                    ctx.assertTrue(CalloutAnswer.enemyOf(units(server).get(0), P), "AC-CMD-22 ①: P not attackable under passive while recorded");
                    stage[0] = 4;
                }
                case 4 -> {
                    if (t - hitAt[0] < 610) return false;
                    ctx.assertTrue(!CalloutAnswer.enemyOf(units(server).get(0), P), "AC-CMD-22 ①: P still attackable 600 ticks after its last hit (passive)");
                    SoldierGameTests.log("AC-CMD-22 pass: counter-attack under active, attack end keeps the record, passive keeps it attackable until 600 ticks");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-23 ②：听到延迟 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_23", structure = "fakesoldiers-gametest:arena_open", maxTicks = 800)
    public void ac_cmd_23_hear_delay(GameTestHelper ctx) {
        long[] mark = {0};
        int[] stage = {0};
        Map<UUID, Long> due = new HashMap<>(), flipped = new HashMap<>();
        army(ctx, 26023, "gt_cmd23_lead", 6, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    if (t < 40) return false;
                    say(p, "playerecho army stance passive");
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    // 测试回调在本 tick 兵的准备阶段之前跑：看到的视图是上一 tick 合成的
                    long view = p.level().getServer().getTickCount() - 1;
                    for (BotUnit u : NullArmy.soldiers()) {
                        if (u.hearAt >= 0) due.putIfAbsent(u.id, u.hearAt);
                        if (BrainProbe.of(u).legacy("view.gate()",io.github.noncontextual.playerecho.brain.core.OrderView.Gate.class) == OrderView.Gate.PASSIVE) flipped.putIfAbsent(u.id, view);
                        else ctx.assertTrue(!due.containsKey(u.id) || view < due.get(u.id), "AC-CMD-23 ②: still active after its due tick");
                    }
                    if (t - mark[0] == 2) {
                        // 延迟期间再分发驻扎：兵在原到期 tick 直接得到被动 + 驻扎
                        say(p, "playerecho army order area ~ ~ ~");
                    }
                    if (flipped.size() < 6) {
                        ctx.assertTrue(t - mark[0] < LeaderDraws.HEAR_MAX + 5, "AC-CMD-23 ②: only " + flipped.size() + "/6 heard");
                        return false;
                    }
                    List<Long> delays = new ArrayList<>();
                    for (BotUnit u : NullArmy.soldiers()) {
                        ctx.assertTrue(flipped.get(u.id).equals(due.get(u.id)), "AC-CMD-23 ②: heard at " + flipped.get(u.id) + " but due " + due.get(u.id));
                        delays.add(due.get(u.id) - (p.level().getServer().getTickCount() - (t - mark[0])));
                    }
                    stage[0] = 2;
                    mark[0] = t;
                    SoldierGameTests.log("AC-CMD-23 ② hear delays (ticks after dispatch, approx.): %s", delays);
                }
                case 2 -> {
                    if (t - mark[0] < 2) return false;
                    for (BotUnit u : NullArmy.soldiers())
                        ctx.assertTrue(BrainProbe.of(u).legacy("view.gate()",io.github.noncontextual.playerecho.brain.core.OrderView.Gate.class) == OrderView.Gate.PASSIVE && BrainProbe.of(u).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class) == OrderView.Anchor.SELF && u.hearAt < 0,
                                "AC-CMD-23 ②: a soldier did not get passive + hold at its original due tick: " + BrainProbe.of(u).legacy("view.gate()",io.github.noncontextual.playerecho.brain.core.OrderView.Gate.class) + " " + BrainProbe.of(u).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class) + " hearAt " + u.hearAt);
                    SoldierGameTests.log("AC-CMD-23 ② pass: each soldier flipped exactly at its own due tick; the second change during the delay arrived at the same tick");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-24：幂等 ----------------

    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_24", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_cmd_24_repeat(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        int[] i = {0};
        long[] mark = {0};
        String[] before = {null};
        LivingEntity[] h = {null};
        army(ctx, 26024, "gt_cmd24_lead", 3, (p, t) -> {
            if (h[0] == null) h[0] = SoldierGameTests.dummy(ctx, new Vec3(40.5, 1, 50.5));
            Vec3 A = ctx.absoluteVec(new Vec3(30.5, 1, 40.5));
            String a = String.format(Locale.ROOT, "%.1f %.1f %.1f", A.x, A.y, A.z);
            List<String> cmds = List.of("army stance passive", "army order area " + a, "army order area " + a + " 20", "army order follow",
                    "config deathsound off", "config soldiers 5", "army order attack " + h[0].getStringUUID());
            if (i[0] >= cmds.size() * 2) {
                DeathSound.toggle();
                h[0].discard();
                SoldierGameTests.log("AC-CMD-24 pass: %d setters sent twice 20 ticks apart; second time state + seq unchanged with 已经是; attack twice = refresh (known position, glow, seq + 1)", cmds.size() - 1);
                return true;
            }
            if (t - mark[0] < 20) return false;
            mark[0] = t;
            String c = "playerecho " + cmds.get(i[0] / 2);
            boolean attack = c.contains("attack");
            if (i[0] % 2 == 0) {
                say(p, c);
                before[0] = army().file.json().toString() + DeathSound.on() + NullStrike.settings(p).count(TroopFixture.SOLDIER.bot);
                if (attack) h[0].teleportTo(h[0].getX() + 3, h[0].getY(), h[0].getZ());
            } else if (!attack) {
                var r = say(p, c);
                ctx.assertTrue((army().file.json().toString() + DeathSound.on() + NullStrike.settings(p).count(TroopFixture.SOLDIER.bot)).equals(before[0]), "AC-CMD-24 ①: second '" + c + "' changed state");
                ctx.assertTrue(r.text().contains("已经是"), "AC-CMD-24 ①: second '" + c + "' receipt: " + r.text());
            } else {
                int seq = sq(Squad.POOL_SOLDIER).seq;
                say(p, c);
                UnitOrders.Temp tp = sq(Squad.POOL_SOLDIER).state.temp();
                ctx.assertTrue(sq(Squad.POOL_SOLDIER).seq == seq + 1 && Math.abs(tp.known().x() - h[0].getX()) < 1e-6, "AC-CMD-24 ②: refresh seq " + seq + " -> " + sq(Squad.POOL_SOLDIER).seq + " known " + tp.known());
                ctx.assertTrue(h[0].getEffect(net.minecraft.world.effect.MobEffects.GLOWING).getDuration() >= LeaderArmy.GLOW - 1, "AC-CMD-24 ②: refresh did not re-glow");
            }
            i[0]++;
            return false;
        });
    }

    // ---------------- AC-CMD-26：攻击的真实感 ----------------

    /**
     * ①只知道已知位置：对 40 格外、看得见的假人 C 下攻击，随后（听到之前）把 C 传到墙后另一处；每名兵听到后先朝原位置走（40 tick 内位移方向与"兵 → 原位置"
     * 夹角 &lt; 45° 的兵 ≥ 6 名），看见 C 之前没有兵以 C 为目标；⑨发光；③丢失：C 关在封闭石室，满 400 tick 没人看见 → 攻击结束、回到跟随我，399 tick 时仍在
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_26", structure = "fakesoldiers-gametest:arena_open", maxTicks = 1600)
    public void ac_cmd_26_attack_realism(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0}, lastSeen = {0}, activeUnseen = {-1};
        int[] stage = {0};
        Vec3[] known = {null};
        Map<UUID, Vec3> heardPos = new HashMap<>();
        Map<UUID, Long> heardTick = new HashMap<>();
        List<String> report = new ArrayList<>();
        army(ctx, 26026, "gt_cmd26_lead", 8, (p, t) -> {
            ServerPlayer C = fake(ctx, "gt_cmd26_c", new Vec3(40.5, 1, 64.5), false);
            if (C == null || C.tickCount < 2) return false;
            C.setInvulnerable(true);
            switch (stage[0]) {
                case 0 -> {
                    if (t < 40) return false;
                    // 墙后的另一处：x = 70 一带的石室（封闭，后面 ③ 也用它）
                    for (int x = 66; x <= 74; x++) for (int y = 1; y <= 4; y++) for (int z = 60; z <= 68; z++)
                        if (x == 66 || x == 74 || y == 4 || z == 60 || z == 68) ctx.setBlock(new BlockPos(x, y, z), Blocks.BEDROCK.defaultBlockState());
                    known[0] = C.position();
                    var r = say(p, "playerecho army order attack " + C.getName().getString());
                    ctx.assertTrue(r.result() == 1, "AC-CMD-26: " + r.text());
                    // 丢失计时从下令起（没人看见过时）
                    lastSeen[0] = server.getTickCount();
                    ctx.assertTrue(C.hasEffect(net.minecraft.world.effect.MobEffects.GLOWING), "AC-CMD-26 ⑨: target does not glow");
                    C.teleportTo(ctx.absoluteVec(new Vec3(70.5, 1, 64.5)).x, C.getY(), ctx.absoluteVec(new Vec3(70.5, 1, 64.5)).z);
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    long now = server.getTickCount();
                    for (BotUnit u : NullArmy.soldiers()) {
                        ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                        if (BrainProbe.of(u).legacy("view.attack()",java.util.UUID.class) != null && !heardPos.containsKey(u.id)) {
                            heardPos.put(u.id, q.position());
                            heardTick.put(u.id, now);
                        }
                        ctx.assertTrue(UnitFixtures.attackSeen(u) || u.target != C, "AC-CMD-26 ①: a soldier targets C before it ever saw it");
                    }
                    if (heardPos.size() < 8 || now - java.util.Collections.max(heardTick.values()) < 40) {
                        ctx.assertTrue(t - mark[0] < 200, "AC-CMD-26: not all soldiers heard the attack");
                        return false;
                    }
                    int toward = 0;
                    for (BotUnit u : NullArmy.soldiers()) {
                        ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                        Vec3 moved = q.position().subtract(heardPos.get(u.id)).multiply(1, 0, 1), want = known[0].subtract(heardPos.get(u.id)).multiply(1, 0, 1);
                        if (moved.length() > 0.5 && moved.normalize().dot(want.normalize()) > Math.cos(Math.toRadians(45))) toward++;
                    }
                    report.add("toward " + toward + "/8");
                    ctx.assertTrue(toward >= 6, "AC-CMD-26 ①: only " + toward + "/8 headed for the known position");
                    stage[0] = 2;
                    mark[0] = t;
                    lastSeen[0] = Math.max(lastSeen[0], sq(Squad.POOL_SOLDIER).sawTick);
                }
                case 2 -> {
                    // ③ C 在封闭石室里，没人看得见：从最后一次被看见（或下令）起满 400 tick 结束
                    long now = server.getTickCount();
                    if (sq(Squad.POOL_SOLDIER).sawTick > lastSeen[0]) lastSeen[0] = sq(Squad.POOL_SOLDIER).sawTick;
                    if (sq(Squad.POOL_SOLDIER).state.temp() != null) {
                        ctx.assertTrue(sq(Squad.POOL_SOLDIER).unseen < LeaderArmy.LOST_AFTER, "AC-CMD-26 ③: attack still on after " + sq(Squad.POOL_SOLDIER).unseen + " unseen ticks");
                        ctx.assertTrue(t - mark[0] < 700, "AC-CMD-26 ③: attack did not end");
                        activeUnseen[0] = sq(Squad.POOL_SOLDIER).unseen;
                        return false;
                    }
                    // 不能提前结束（审计）：结束前最后一次看到攻击还在时已累计 399 tick 没人看见，结束时离最后一次被看见 400 tick（回调与军队 tick 的先后差 ≤ 2）
                    ctx.assertTrue(activeUnseen[0] >= LeaderArmy.LOST_AFTER - 1, "AC-CMD-26 ③: attack ended early, last active unseen = " + activeUnseen[0]);
                    long gap = now - lastSeen[0];
                    ctx.assertTrue(gap >= LeaderArmy.LOST_AFTER && gap <= LeaderArmy.LOST_AFTER + 2, "AC-CMD-26 ③: ended " + gap + " ticks after last seen (want " + LeaderArmy.LOST_AFTER + ")");
                    ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.order().type().equals("follow"), "AC-CMD-26 ③: did not revert to follow: " + sq(Squad.POOL_SOLDIER).state);
                    report.add("lost after unseen " + activeUnseen[0] + "+1, " + gap + " ticks after last seen");
                    SoldierGameTests.log("AC-CMD-26 pass (① ③ ⑨): %s", report);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-27..30：左键 ----------------

    // AC-CMD-27 图腾左键上下文快捷攻击：09a791f4（11-02）按 ui_text_pass §3.1 取消（左键无已选命令不下令、不查看、不伤害），测试退役；现行"面板选攻击 → 左键选目标"由 AC-LEADER-TOTEM-1 覆盖

    /** 上下文潜行左键不下令；驻扎与临时攻击均保留（作者 11-02）。选点取消另见 AC-CMD-29。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_28", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_cmd_28_sneak_cancel(GameTestHelper ctx) {
        long[] mark = {-1};
        Husk[] target = {null};
        UnitOrders.State[] states = new UnitOrders.State[2];
        LeaderDispatcher.Group[] group = {null};
        army(ctx, 26028, "gt_cmd28_lead", new TroopFixture[]{TroopFixture.SOLDIER, TroopFixture.SOLDIER, TroopFixture.GENERAL}, (p, t) -> {
            if (t < 20) return false;
            if (mark[0] < 0) {
                mark[0] = t;
                target[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(p.position().add(0, 0, 2.2)));
                say(p, "playerecho army order area ~ ~ ~ @0s,0g");
                say(p, "playerecho army order attack " + target[0].getStringUUID() + " @0s");
                say(p, "playerecho army stance passive @0s,0g");
                states[0] = sq(Squad.POOL_SOLDIER).state;
                states[1] = sq(Squad.POOL_GENERAL).state;
                group[0] = LeaderDispatcher.lastGroup(p);
                GtEvents.logging = true;
                GtEvents.LOG.clear();
            }
            long k = t - mark[0];
            if (k == 6 || k == 12 || k == 18 || k >= 24 && k < 64 || k == 70 || k == 100) {
                int from = GtEvents.notifications.size();
                p.setShiftKeyDown(true);
                if (k == 18) {
                    look(p, target[0].getEyePosition());
                    attack(p, target[0]);
                } else {
                    p.setXRot(k == 12 ? -90f : 90f);
                    swing(p);
                }
                p.setShiftKeyDown(false);
                ctx.assertTrue(GtEvents.LOG.isEmpty(), "AC-CMD-28: sneak dispatched " + GtEvents.LOG);
                ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.equals(states[0]) && sq(Squad.POOL_GENERAL).state.equals(states[1]),
                        "AC-CMD-28: sneak changed hold or temporary attack at " + k);
                ctx.assertTrue(LeaderDispatcher.lastGroup(p).equals(group[0]), "AC-CMD-28: last group changed");
                // 面板提示文案随 09a791f4（ui_text_pass §3.1：左键无已选命令不下令、不出提示）取消，只保留"不下令、不改驻扎 / 上一组、不挖"的判据
                ctx.assertTrue(!p.level().getBlockState(p.blockPosition().below()).isAir(), "AC-CMD-28: floor mined");
            }
            if (k == 101) {
                target[0].discard();
                SoldierGameTests.log("AC-CMD-28 pass: block / air / living / held 40 ticks / later sneaks send no orders; mixed hold and temporary attack unchanged");
                return true;
            }
            return false;
        });
    }

    /**
     * AC-CMD-29（第 1 期：不弹选编队箱子，一律「名下全部」）：①格 19 驻扎（此处）立即生效，无选点状态；②格 20 → 面板关闭、动作栏提示；对活体挥手 → 不发、
     * 「请左键一个方块」；对方块 → 1 条 order area x y z @all；③格 23 选点下对方块 → 「请左键一个目标」，对活体 → 1 条 order attack；④潜行左键取消；信物移出主手、
     * 1200 tick 无左键、重新打开面板各自取消；⑥格 25 / 26 立即生效、指令不变
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_29", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2400)
    public void ac_cmd_29_panel_targeting(GameTestHelper ctx) {
        long[] mark = {0};
        int[] stage = {0}, from = {0};
        Husk[] h = {null};
        ItemStack[] token = {null};
        army(ctx, 26029, "gt_cmd29_lead", 2, (p, t) -> {
            long k = t - mark[0];
            switch (stage[0]) {
                case 0 -> {
                    if (t < 20) return false;
                    h[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(p.position().add(0, 0, 3)));
                    StrikePanel.open(p);
                    StrikePanel panel = (StrikePanel) p.containerMenu;
                    GtEvents.logging = true;
                    GtEvents.LOG.clear();
                    // ①（作者 10-31 Q12）：没有原地格；「自由活动」与驻扎一样选编队后进选点状态、无分发
                    from[0] = GtEvents.notifications.size();
                    PanelGameTests.move(p, "free");
                    ctx.assertTrue(GtEvents.LOG.isEmpty() && OrderFixtures.pick(p) != null && bar(from[0]).contains("给 全部编队 下令：区域，半径 8 格——左键选点，潜行左键取消"),
                            "AC-CMD-29 ①: free-roam cell " + GtEvents.LOG + " bar " + bar(from[0]));
                    StrikePanel.open(p);
                    panel = (StrikePanel) p.containerMenu;
                    ctx.assertTrue(OrderFixtures.pick(p) == null, "AC-CMD-29 ④: reopening the panel did not cancel the pick");
                    // ⑥ 交战姿态（stance_v3 §7：交战姿态页 → 下一步 → 选编队箱旗下全选 → 应用到编队）：全部主动 → 全部被动，移动命令不变
                    String order0 = sq(Squad.POOL_SOLDIER).state.order().type();
                    PanelGameTests.stance(p, "passive");
                    ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.stance().equals("passive") && sq(5).state.stance().equals("passive") && sq(Squad.POOL_SOLDIER).state.order().type().equals(order0),
                            "AC-CMD-29 ⑥: stance via the 交战姿态 page " + sq(Squad.POOL_SOLDIER).state);
                    StrikePanel.open(p);
                    panel = (StrikePanel) p.containerMenu;
                    from[0] = GtEvents.notifications.size();
                    PanelGameTests.move(p, "hold");
                    ctx.assertTrue(!(p.containerMenu instanceof StrikePanel) && OrderFixtures.pick(p) != null && bar(from[0]).contains("给 全部编队 下令：区域，半径 4 格——左键选点，潜行左键取消"),
                            "AC-CMD-29 ②: hold-pick prompt " + bar(from[0]));
                    GtEvents.LOG.clear();
                    look(p, h[0].getEyePosition());
                    from[0] = GtEvents.notifications.size();
                    attack(p, h[0]);
                    ctx.assertTrue(GtEvents.LOG.isEmpty() && OrderFixtures.pick(p) != null && bar(from[0]).contains("请左键一个方块"), "AC-CMD-29 ②: living click " + GtEvents.LOG + " " + bar(from[0])
                            + " [dbg canInteract " + p.connection.hasClientLoaded() + " dist " + p.distanceTo(h[0]) + " main " + p.getMainHandItem() + " screen " + p.containerMenu + " pick " + OrderFixtures.pick(p) + "]");
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (k < 6) return false;
                    look(p, ctx.absoluteVec(new Vec3(30.5, 0.99, 40.5)));
                    swing(p);
                    ctx.assertTrue(GtEvents.LOG.size() == 1 && GtEvents.LOG.get(0).startsWith("null order area ") && GtEvents.LOG.get(0).endsWith("@all")
                            && OrderFixtures.pick(p) == null, "AC-CMD-29 ②: block click " + GtEvents.LOG);
                    StrikePanel.open(p);
                    // stance_v3 §2：面板不再有「攻击」格（首要目标取代）；LeaderClick 的选目标状态照旧，这里直接进入
                    p.closeContainer();
                    LeaderClick.beginPick(p, "entity", "attack", StrikePanel.FACTION, "all", SquadSelectors.squadsLabel(LeaderArmy.ROOT_KEYED, SquadSelectors.ALL_SQUADS), java.util.List.of());
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (k == 6) {
                        GtEvents.LOG.clear();
                        from[0] = GtEvents.notifications.size();
                        look(p, ctx.absoluteVec(new Vec3(30.5, 0.99, 40.5)));
                        swing(p);
                        ctx.assertTrue(GtEvents.LOG.isEmpty() && bar(from[0]).contains("请左键一个目标"), "AC-CMD-29 ③: block in attack pick " + GtEvents.LOG);
                    }
                    if (k == 12) {
                        look(p, h[0].getEyePosition());
                        attack(p, h[0]);
                        ctx.assertTrue(GtEvents.LOG.equals(List.of("null order attack " + h[0].getStringUUID() + " @all")), "AC-CMD-29 ③: living in attack pick " + GtEvents.LOG);
                        // ④ 潜行左键取消
                        StrikePanel.open(p);
                        PanelGameTests.move(p, "hold");
                    }
                    if (k == 18) {
                        GtEvents.LOG.clear();
                        p.setShiftKeyDown(true);
                        swing(p);
                        p.setShiftKeyDown(false);
                        ctx.assertTrue(GtEvents.LOG.isEmpty() && OrderFixtures.pick(p) == null, "AC-CMD-29 ④: sneak did not cancel the pick " + GtEvents.LOG);
                        // 信物移出主手
                        StrikePanel.open(p);
                        PanelGameTests.move(p, "hold");
                        token[0] = p.getMainHandItem().copy();
                        p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                        p.getInventory().setItem(8, token[0].copy());
                    }
                    if (k == 21) {
                        ctx.assertTrue(OrderFixtures.pick(p) == null, "AC-CMD-29 ④: token off the main hand did not cancel");
                        p.getInventory().setItem(8, ItemStack.EMPTY);
                        p.setItemInHand(InteractionHand.MAIN_HAND, token[0].copy());
                        // 重新打开面板
                        StrikePanel.open(p);
                        PanelGameTests.move(p, "hold");
                        StrikePanel.open(p);
                        ctx.assertTrue(OrderFixtures.pick(p) == null, "AC-CMD-29 ④: reopening the panel did not cancel");
                        p.closeContainer();
                        // 1200 tick 无左键
                        StrikePanel.open(p);
                        PanelGameTests.move(p, "hold");
                        stage[0] = 3;
                        mark[0] = t;
                    }
                    return false;
                }
                case 3 -> {
                    if (k < LeaderClick.PICK_TIMEOUT - 2) {
                        ctx.assertTrue(OrderFixtures.pick(p) != null, "AC-CMD-29 ④: pick ended early at " + k);
                        return false;
                    }
                    if (k < LeaderClick.PICK_TIMEOUT + 2) return false;
                    ctx.assertTrue(OrderFixtures.pick(p) == null, "AC-CMD-29 ④: pick not cancelled after 1200 ticks without a click");
                    h[0].discard();
                    SoldierGameTests.log("AC-CMD-29 pass (phase 1, 名下全部): hold-here / passive immediate, hold-pick and attack-pick prompts, wrong-kind hints, one record each, four cancel paths");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /**
     * AC-CMD-30：用真面板画环线、往返线，验证取消、路点上限以及路线粒子的范围。
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_30", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_cmd_30_patrol_draw(GameTestHelper ctx) {
        long[] mark = {0};
        int[] stage = {0}, n = {0}, from = {0};
        int[] other = {0};
        army(ctx, 26030, "gt_cmd30_lead", 1, (p, t) -> {
            ServerPlayer o = fake(ctx, "gt_cmd30_o", new Vec3(42.5, 1, 20.5), false);
            if (o == null || o.tickCount < 2) return false;
            long k = t - mark[0];
            if (k % 6 != 0 || k == 0) return false;
            Vec3 A = ctx.absoluteVec(new Vec3(30.5, 0.99, 40.5)), B = ctx.absoluteVec(new Vec3(50.5, 0.99, 40.5)), C = ctx.absoluteVec(new Vec3(40.5, 0.99, 55.5));
            GtEvents.logging = true;
            switch (stage[0]) {
                case 0 -> {
                    // ① loop
                    if (n[0] == 0) {
                        StrikePanel.open(p);
                        PanelGameTests.move(p, "patrol");
                        GtEvents.LOG.clear();
                    }
                    Vec3[] seq = {A, B, C, A};
                    look(p, seq[n[0]]);
                    swing(p);
                    if (n[0] == 1) {
                        int mine = LeaderClick.PARTICLES.getOrDefault(p.getName().getString(), 0);
                        other[0] += LeaderClick.PARTICLES.getOrDefault(o.getName().getString(), 0);
                        ctx.assertTrue(other[0] == 0, "AC-CMD-30 ⑦: another player received route particles");
                    }
                    if (++n[0] < 4) return false;
                    ctx.assertTrue(GtEvents.LOG.size() == 1 && GtEvents.LOG.get(0).startsWith("null order patrol loop ") && sq(Squad.POOL_SOLDIER).state.order().route().loop()
                            && sq(Squad.POOL_SOLDIER).state.order().route().pts().size() == 3, "AC-CMD-30 ①: " + GtEvents.LOG);
                    n[0] = 0;
                    stage[0] = 1;
                }
                case 1 -> {
                    // ② line（潜行完成）
                    if (n[0] == 0) {
                        StrikePanel.open(p);
                        PanelGameTests.move(p, "patrol");
                        GtEvents.LOG.clear();
                    }
                    if (n[0] < 3) {
                        look(p, new Vec3[]{A, B, C}[n[0]]);
                        swing(p);
                        n[0]++;
                        return false;
                    }
                    p.setShiftKeyDown(true);
                    swing(p);
                    p.setShiftKeyDown(false);
                    ctx.assertTrue(GtEvents.LOG.size() == 1 && GtEvents.LOG.get(0).startsWith("null order patrol line ") && !sq(Squad.POOL_SOLDIER).state.order().route().loop(), "AC-CMD-30 ②: " + GtEvents.LOG);
                    n[0] = 0;
                    stage[0] = 2;
                }
                case 2 -> {
                    // ③ 一个点后潜行 → 取消；⑥ A、B 后左键 A → 第 3 点
                    if (n[0] == 0) {
                        StrikePanel.open(p);
                        PanelGameTests.move(p, "patrol");
                        GtEvents.LOG.clear();
                        look(p, A);
                        swing(p);
                        n[0]++;
                        return false;
                    }
                    if (n[0] == 1) {
                        // ③（作者 10-31 bug 修后）：路点 < 2 的第一个潜行手势只提示，不取消
                        from[0] = GtEvents.notifications.size();
                        p.setShiftKeyDown(true);
                        swing(p);
                        p.setShiftKeyDown(false);
                        ctx.assertTrue(GtEvents.LOG.isEmpty() && OrderFixtures.pick(p) != null && bar(from[0]).contains("至少要 2 个路点才能完成"),
                                "AC-CMD-30 ③: one point + first sneak " + GtEvents.LOG + " bar " + bar(from[0]));
                        n[0]++;
                        return false;
                    }
                    if (n[0] == 2) {
                        p.setShiftKeyDown(true);
                        swing(p);
                        p.setShiftKeyDown(false);
                        ctx.assertTrue(GtEvents.LOG.isEmpty() && OrderFixtures.pick(p) == null, "AC-CMD-30 ③: second sneak did not cancel " + GtEvents.LOG);
                        StrikePanel.open(p);
                        PanelGameTests.move(p, "patrol");
                        n[0]++;
                        return false;
                    }
                    Vec3[] seq = {A, B, A};
                    look(p, seq[n[0] - 3]);
                    swing(p);
                    if (++n[0] < 6) return false;
                    ctx.assertTrue(GtEvents.LOG.isEmpty() && OrderFixtures.pick(p) != null && OrderFixtures.pick(p).route.size() == 3, "AC-CMD-30 ⑥: A B A gave " + GtEvents.LOG);
                    LeaderClick.cancelPick(p, "测试取消");
                    n[0] = 0;
                    stage[0] = 3;
                }
                case 3 -> {
                    // ⑤ 32 个路点上限
                    if (n[0] == 0) {
                        StrikePanel.open(p);
                        PanelGameTests.move(p, "patrol");
                        GtEvents.LOG.clear();
                        from[0] = GtEvents.notifications.size();
                    }
                    // 上面的环线与往返已覆盖准星。这里只验证真实方块点击到上限，避免兵挡住视线。
                    LeaderClick.attackBlock(p, ctx.absolutePos(new BlockPos(20 + 3 * (n[0] % 8), 0, 50 + 4 * (n[0] / 8))));
                    if (++n[0] < 32) return false;
                    ctx.assertTrue(GtEvents.LOG.size() == 1 && GtEvents.LOG.get(0).startsWith("null order patrol line ") && sq(Squad.POOL_SOLDIER).state.order().route().pts().size() == 32
                            && bar(from[0]).contains("已到 32 个路点上限"), "AC-CMD-30 ⑤: 32 points gave " + GtEvents.LOG + " bar " + bar(from[0]));
                    StringBuilder tooLong = new StringBuilder("playerecho army order patrol line");
                    for (int i = 0; i < 33; i++) tooLong.append(String.format(Locale.ROOT, " %.1f 64 %.1f", A.x + i, A.z));
                    var r = say(p, tooLong.toString());
                    ctx.assertTrue(r.result() == 0, "AC-CMD-30 ⑤: a 33-point command was accepted");
                    SoldierGameTests.log("AC-CMD-30 pass: loop, line, cancel, 32-point auto line, 33 refused, particles only to the leader");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-31：巡逻的行为 ----------------

    /** ①到点前进（无敌人，3000 tick，WEDGE）：首尾相连的路点序列为 A B C A B C …；多数未交战成员到各自阵位 1 格内才换点，没有卡住跳点。 */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_31", structure = "fakesoldiers-gametest:arena_open", maxTicks = 3600)
    public void ac_cmd_31_patrol_walk(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0}, seenEvents = {0};
        // 上一个回调时各编队"不在交战的巡逻成员数 / 其中离自己阵位 ≤ reachRadius 的人数"（审计：每次到点前进时要多数真的到了自己的阵位）
        int[][] prev = {new int[Squad.COUNT], new int[Squad.COUNT]};
        List<String> reachLog = new ArrayList<>();
        army(ctx, 26031, "gt_cmd31_lead", 8, (p, t) -> {
            if (stage[0] == 1) {
                for (int i = seenEvents[0]; i < LeaderArmy.EVENTS.size(); i++) {
                    String[] f = LeaderArmy.EVENTS.get(i).split(" ");
                    if (!f[1].equals("reach")) continue;
                    int no = Integer.parseInt(f[0]);
                    reachLog.add(prev[1][no] + "/" + prev[0][no]);
                    ctx.assertTrue(prev[0][no] > 0 && prev[1][no] * 2 > prev[0][no], "AC-CMD-31: advance with only " + prev[1][no] + "/" + prev[0][no] + " calm members at their slot");
                }
                seenEvents[0] = LeaderArmy.EVENTS.size();
                int[] calm = new int[Squad.COUNT], near = new int[Squad.COUNT];
                for (BotUnit u : NullArmy.soldiers()) {
                    ServerPlayer q = server.getPlayerList().getPlayer(u.id);
                    if (q == null || BrainProbe.of(u).legacy("view.anchor()",io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.class) != OrderView.Anchor.ROUTE || u.engagedTarget() != null || BrainProbe.of(u).legacy("order()",io.github.noncontextual.playerecho.brain.core.CommandLayer.Order.class) == null || BrainProbe.of(u).legacy("order().dest()",io.github.noncontextual.playerecho.brain.core.Vec3.class) == null) continue;
                    int no = army().squadOf(q.getName().getString().toLowerCase(Locale.ROOT));
                    calm[no]++;
                    var d = BrainProbe.of(u).legacy("order().dest()",io.github.noncontextual.playerecho.brain.core.Vec3.class);
                    // 回调取上一 tick 的位置，保留半格采样误差；CommandLayerTest 核对判定边界。
                    if (q.position().distanceTo(new Vec3(d.x(), d.y(), d.z())) <= LeaderArmy.PATROL_REACH + 0.5) near[no]++;
                }
                prev[0] = calm;
                prev[1] = near;
            }
            switch (stage[0]) {
                case 0 -> {
                    if (t < 20) return false;
                    NullArmy.formation = Formation.FREE;
                    Vec3 A = ctx.absoluteVec(new Vec3(20.5, 1, 40.5)), B = ctx.absoluteVec(new Vec3(50.5, 1, 40.5)), C = ctx.absoluteVec(new Vec3(35.5, 1, 66.5));
                    LeaderArmy.logging = true;
                    LeaderArmy.EVENTS.clear();
                    var r = say(p, String.format(Locale.ROOT, "playerecho army order patrol loop %.1f %.1f %.1f %.1f %.1f %.1f %.1f %.1f %.1f", A.x, A.y, A.z, B.x, B.y, B.z, C.x, C.y, C.z));
                    ctx.assertTrue(r.result() == 1, "AC-CMD-31: " + r.text());
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (t - mark[0] < 3000) return false;
                    StringBuilder seq = new StringBuilder("0");
                    int skips = 0;
                    for (String e : LeaderArmy.EVENTS) {
                        String[] f = e.split(" ");
                        if (f[1].equals("skip")) skips++;
                        if (f[1].equals("reach") || f[1].equals("skip")) seq.append(f[2]);
                    }
                    ctx.assertTrue(skips == 0, "AC-CMD-31 ①: stuck skips in 3000 ticks with no obstacle: " + LeaderArmy.EVENTS);
                    ctx.assertTrue(seq.length() >= 4, "AC-CMD-31 ①: fewer than 3 advances in 3000 ticks: " + seq);
                    for (int i = 0; i < seq.length(); i++) ctx.assertTrue(seq.charAt(i) - '0' == i % 3, "AC-CMD-31 ①: waypoint sequence " + seq);
                    SoldierGameTests.log("AC-CMD-31 ① pass: WEDGE loop waypoint sequence %s, 0 skips, at-slot/calm at each advance %s", seq, reachLog);
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    /** 实现审计 #1 / #10：NaN、无穷、出了世界边界或高度范围的坐标在解析时被拒（不改编队、不画路线）；控制台设阵型不抛异常 */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_audit", structure = "fakesoldiers-gametest:arena_open", maxTicks = 400)
    public void ac_cmd_audit_bad_coords(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        army(ctx, 26044, "gt_cmdbc_lead", 1, (p, t) -> {
            if (t < 20) return false;
            for (String c : List.of("playerecho army order patrol loop 0 64 0 NaN 64 0 1e308 64 0 @0s", "playerecho army order area 1e308 64 0 @0s",
                    "playerecho army order area 0 Infinity 0 20 @0s", "playerecho army order area 0 99999 0 @0s", "playerecho army order patrol line 0 64 0 40000000 64 0 @0s")) {
                var r = say(p, c);
                ctx.assertTrue(r.result() != 1, "audit #1: accepted /" + c + " -> " + r.text());
            }
            ctx.assertTrue(sq(Squad.POOL_SOLDIER).state.order().type().equals("follow"), "audit #1: squad 1 order changed: " + sq(Squad.POOL_SOLDIER).state);
            Formation before = NullArmy.formation;
            var r = CommandGameTests.run(server.createCommandSourceStack(), "playerecho dev as null config formation free");
            boolean ok = r.result() == 1 && NullArmy.formation == Formation.FREE;
            NullArmy.formation = before;
            ctx.assertTrue(ok, "audit #10: console formation set -> " + r.result() + " " + r.out().strings());
            SoldierGameTests.log("audit #1 / #10 pass: 5 bad-coordinate orders refused, console formation set ok");
            return true;
        });
    }

    // ---------------- AC-CMD-32：按兵种默认填充 ----------------

    /** 出兵 3 士兵 + 2 将军 + 2 指挥官：士兵全在未编队·士兵、将军在未编队·将军、指挥官在未编队·指挥官，普通编队与人物单人队为空；兵死亡后从编队里消失，编队状态不变 */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_32", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_cmd_32_default_fill(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        int[] stage = {0};
        long[] mark = {0};
        String[] dead = {null};
        TroopFixture S = TroopFixture.SOLDIER, G = TroopFixture.GENERAL, C = TroopFixture.COMMANDER;
        army(ctx, 26032, "gt_cmd32_lead", new TroopFixture[]{S, S, S, G, G, C, C}, (p, t) -> {
            switch (stage[0]) {
                case 0 -> {
                    if (t < 10) return false;
                    int[] count = new int[Squad.COUNT];
                    for (Map.Entry<String, BotUnit> e : NullArmy.units().entrySet()) {
                        int no = army().squadOf(e.getKey());
                        count[no]++;
                        ctx.assertTrue(no == TroopFixture.pool(TroopFixture.of(e.getValue())), "AC-CMD-32 / AC-TPL-10: " + e.getKey() + " (" + TroopFixture.of(e.getValue()) + ") in squad " + no);
                    }
                    ctx.assertTrue(count[Squad.POOL_SOLDIER] == 3 && count[Squad.POOL_GENERAL] == 2 && count[Squad.POOL_COMMANDER] == 2
                            && count[Squad.SPECIAL] == 0 && count[Squad.personPool("slicee")] == 0 && count[Squad.personPool("underscore")] == 0,
                            "AC-CMD-32: counts " + java.util.Arrays.toString(count));
                    for (int i = 1; i <= Squad.NUMBERED; i++) ctx.assertTrue(count[i] == 0, "AC-CMD-32: squad " + i + " not empty");
                    say(p, "playerecho army order area ~ ~ ~ @0s");
                    dead[0] = units(server).stream().filter(q -> TroopFixture.of(NullArmy.unitOf(q)) == S).findFirst().get().getName().getString().toLowerCase(Locale.ROOT);
                    CritFixGameTests.kill(ctx, dead[0]);
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    if (t - mark[0] < 40) return false;
                    ctx.assertTrue(!army().members.containsKey(dead[0]) && sq(Squad.POOL_SOLDIER).state.order().type().equals("hold"), "AC-CMD-32: dead soldier still a member, or squad state changed: " + sq(Squad.POOL_SOLDIER).state);
                    SoldierGameTests.log("AC-CMD-32 pass: default fill 3/2/2 into the soldier / general / commander pools, squads 1-27 empty; a dead soldier leaves, pool state kept");
                    return true;
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-37：驻扎的拴绳与两种姿态 ----------------

    /**
     * ②主动交战：带 sr.enemy、没动手的假人走到驻扎点 10 格内 → 60 tick 内被获取（朝着他的看见后报给背对的）；停在超出全部兵 leash 2 格外 → 不被获取（400 tick）。
     * ③被动交战：同一假人 10 格内 400 tick 不被获取；它打一名兵后 → 20 tick 内被获取
     */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_37", structure = "fakesoldiers-gametest:arena_open", maxTicks = 2000)
    public void ac_cmd_37_hold_leash(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] mark = {0};
        int[] stage = {0};
        double[] far = {0};
        army(ctx, 26037, "gt_cmd37_lead", 6, (p, t) -> {
            ServerPlayer E = fake(ctx, "gt_cmd37_e", new Vec3(40.5, 1, 78.5), stage[0] >= 1);
            if (E == null || E.tickCount < 2) return false;
            E.setInvulnerable(true);
            switch (stage[0]) {
                case 0 -> {
                    if (mark[0] == 0) {
                        say(p, "playerecho army order area ~ ~ ~");
                        mark[0] = Math.max(1, t);
                    }
                    if (t - mark[0] < LeaderDraws.HEAR_MAX + 5) return false;
                    double max = 0;
                    for (BotUnit u : NullArmy.soldiers()) max = Math.max(max, u.holdLeash);
                    far[0] = max + 2;
                    // 停在离最远驻扎点也超出 leash 的地方（驻扎点在 z ≈ 24 一排）
                    Vec3 at = ctx.absoluteVec(new Vec3(40.5, 1, 24.5 + far[0] + 1));
                    E.teleportTo(at.x, at.y, at.z);
                    E.addTag("sr.enemy");
                    stage[0] = 1;
                    mark[0] = t;
                }
                case 1 -> {
                    ctx.assertTrue(!anyTargets(E), "AC-CMD-37 ②: E beyond every leash (" + Math.round(far[0]) + "+ blocks) acquired");
                    if (t - mark[0] < 400) return false;
                    Vec3 at = ctx.absoluteVec(new Vec3(40.5, 1, 34.5));
                    E.teleportTo(at.x, at.y, at.z);
                    stage[0] = 2;
                    mark[0] = t;
                }
                case 2 -> {
                    if (anyTargets(E)) {
                        SoldierGameTests.log("AC-CMD-37 ②: E 10 blocks from the hold points acquired %d ticks later (active); E at %s, leashes %s", t - mark[0],
                                ctx.relativeVec(E.position()), NullArmy.soldiers().stream().map(u -> Math.round(u.holdLeash)).toList());
                        say(p, "playerecho army stance passive");
                        stage[0] = 3;
                        mark[0] = t;
                        return false;
                    }
                    ctx.assertTrue(t - mark[0] <= 60, "AC-CMD-37 ②: E 10 blocks out not acquired within 60 ticks (active)");
                }
                case 3 -> {
                    // 被动：听到后（≤ 60 tick）丢掉 E；之后 400 tick 不再获取
                    if (t - mark[0] < LeaderDraws.HEAR_MAX + 5) return false;
                    if (t - mark[0] < LeaderDraws.HEAR_MAX + 405) {
                        ctx.assertTrue(!anyTargets(E), "AC-CMD-37 ③: passive acquired E 10 blocks out");
                        return false;
                    }
                    E.attack(units(server).get(0));
                    stage[0] = 4;
                    mark[0] = t;
                }
                case 4 -> {
                    if (anyTargets(E)) {
                        SoldierGameTests.log("AC-CMD-37 pass (② ③): beyond leash ignored, 10 blocks acquired (active); passive ignores until hit, then acquired %d ticks later", t - mark[0]);
                        return true;
                    }
                    ctx.assertTrue(t - mark[0] <= 20, "AC-CMD-37 ③: E not acquired within 20 ticks after it hit a soldier");
                }
                default -> {
                }
            }
            return false;
        });
    }

    // ---------------- AC-CMD-42：提示只进动作栏 ----------------

    /** Current panel/selection flows keep feedback in the action bar; explicit status alone uses chat. */
    @GameTest(environment = "fakesoldiers-gametest:ac_cmd_42", structure = "fakesoldiers-gametest:arena_open", maxTicks = 900)
    public void ac_cmd_42_actionbar_only(GameTestHelper ctx) {
        MinecraftServer server = ctx.getLevel().getServer();
        long[] start = {-1}, statusAt = {-1};
        Husk[] target = {null};
        boolean sound = DeathSound.on(), terrain = army().terrain;
        var formation = NullArmy.formation;
        var ceremony = army().ceremoniesCopy();
        Runnable cleanup = () -> {
            MessageLog.stop(); GtEvents.notifyLogging = false;
            army().ceremonies(ceremony);
            if (target[0] != null) target[0].discard();
            if (DeathSound.on() != sound) DeathSound.toggle();
            army().terrain = terrain; army().squadTerrain.clear(); NullArmy.formation = formation;
        };
        army(ctx, 26042, "gt_cmd42_lead", 2, (player, tick) -> {
            try {
                if (tick < 20) return false;
                if (start[0] < 0) {
                    start[0] = tick; MessageLog.track(player.getName().getString());
                    target[0] = SoldierGameTests.dummy(ctx, ctx.relativeVec(player.position().add(0, 0, 3)));
                }
                long k = tick - start[0];
                // 交战姿态页 → 下一步 → 全选 → 应用到编队（stance_v3 §10），两次各一条回执
                if (k == 0) PanelGameTests.stance(player, "passive");
                if (k == 6) PanelGameTests.stance(player, "active");
                if (k == 12) notificationPanelClick(player, StrikePanel.Control.SOUND);
                // 地形破坏 11-08 起按编队：选择页点「不允许」→ 选编队页全选 →「应用到编队」，一条回执
                if (k == 18) {
                    notificationPanelClick(player, StrikePanel.Control.ARMY_TERRAIN);
                    player.containerMenu.clicked(GtFixtures.choice(player, 1), 0, ClickType.PICKUP, player);
                    PanelGameTests.through(player);
                }
                if (k == 24) notificationPick(ctx, player, "hold");
                if (k == 30) {
                    look(player, player.position().add(0, -.01, 0));
                    ctx.assertTrue(Crosshair.sightTarget(player, 256) == null
                            && player.pick(128, 1, false).getType() == net.minecraft.world.phys.HitResult.Type.BLOCK, "fixture must point at an unobstructed floor");
                    swing(player);
                    ctx.assertTrue(OrderFixtures.pick(player) == null, "a real floor click must finish the selected hold command");
                }
                if (k == 36) {
                    // 面板不再有「攻击」格（stance_v3 §2：首要目标取代）；LeaderClick 的选目标状态照旧，直接进入
                    player.closeContainer();
                    LeaderClick.beginPick(player, "entity", "attack", StrikePanel.FACTION, "all", SquadSelectors.squadsLabel(LeaderArmy.ROOT_KEYED, SquadSelectors.ALL_SQUADS), java.util.List.of());
                    look(player, target[0].getEyePosition()); attack(player, target[0]);
                    ctx.assertTrue(OrderFixtures.pick(player) == null, "explicitly selected attack must accept the real entity click");
                }
                if (k == 42) ctx.assertTrue(LeaderClick.inspect(player, units(server).getFirst()), "main-hand right-click inspection must accept our own soldier");
                if (k == 48) {
                    notificationPick(ctx, player, "free");
                    player.setXRot(-90); player.setShiftKeyDown(true); swing(player); player.setShiftKeyDown(false);
                    ctx.assertTrue(OrderFixtures.pick(player) == null, "sneaking must cancel an unfinished selection");
                }
                if (k == 54) {
                    cmd(player, "playerecho army order area ~ ~ ~");
                    cmd(player, "playerecho config deathsound on");
                }
                if (k == 60) {
                    army().tell(server, "第 1 队已空，第 2 队改为跟随你");
                    army().tell(server, "第 3 队已空，第 4 队改为跟随你");
                }
                if (k == 66) {
                    statusAt[0] = server.getTickCount();
                    try { server.getCommands().getDispatcher().execute("playerecho army status", CommandGameTests.asOp(player)); }
                    catch (com.mojang.brigadier.exceptions.CommandSyntaxException failure) { throw new AssertionError(failure); }
                }
                if (k < 72) return false;
                var chat = MessageLog.MSGS.stream().filter(m -> !m.overlay()).toList();
                ctx.assertTrue(!chat.isEmpty() && chat.stream().allMatch(m -> m.tick() >= statusAt[0]), "only explicit status may send chat: " + chat);
                long overlay = MessageLog.MSGS.stream().filter(MessageLog.Msg::overlay).count();
                ctx.assertTrue(overlay >= 9, "panel/selection/inspection/cancel/typed/notices must reach the action bar: " + MessageLog.MSGS);
                Map<Long, Integer> perTick = new HashMap<>();
                for (var message : MessageLog.MSGS) if (message.overlay()) perTick.merge(message.tick(), 1, Integer::sum);
                ctx.assertTrue(perTick.values().stream().allMatch(count -> count == 1), "at most one action-bar message per tick: " + perTick);
                ctx.assertTrue(MessageLog.MSGS.stream().anyMatch(m -> m.overlay() && m.text().contains("第 1 队已空") && m.text().contains("第 3 队已空")), "same-tick feedback must be merged");
                SoldierGameTests.log("AC-CMD-42 pass: %d action-bar messages, chat only for explicit status, one overlay per tick", overlay);
                cleanup.run(); return true;
            } catch (RuntimeException failure) { cleanup.run(); throw failure; }
        });
    }

    private static void notificationPanelClick(ServerPlayer player, StrikePanel.Control control) {
        var view = where(control);
        if (view == null) throw new IllegalStateException("required current control has no panel: " + control);
        boolean dev = view == StrikePanel.View.DEV;
        if (dev) CommandGameTests.op(player, true);
        StrikePanel.openView(player, view);
        ((StrikePanel) player.containerMenu).clicked(PanelFixtures.slot(view, control), 0, ClickType.PICKUP, player);
        PanelGameTests.through(player);
        if (dev) CommandGameTests.op(player, false);
    }

    /** 控件在哪张面板：首领面板，或（光效、死亡音效这类 11-15 起只给管理员的）开发者面板 */
    private static StrikePanel.View where(StrikePanel.Control control) {
        var home = PanelFixtures.home(control);
        return home != null ? home : java.util.Arrays.asList(PanelFixtures.layout(StrikePanel.View.DEV)).contains(control) ? StrikePanel.View.DEV : null;
    }

    /** 移动命令页 → 下一步 → 全选 →「下一步：在世界中点目的地」（stance_v3 §10） */
    private static void notificationPick(GameTestHelper ctx, ServerPlayer player, String order) {
        StrikePanel.openView(player, StrikePanel.View.MAIN);
        PanelGameTests.move(player, order);
        ctx.assertTrue(OrderFixtures.pick(player) != null, "confirming squads must begin world selection");
    }

}
