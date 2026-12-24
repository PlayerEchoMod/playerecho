package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.ArmyKits;
import io.github.noncontextual.playerecho.army.ArmyWeapons;
import io.github.noncontextual.playerecho.army.HornControl;
import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderClick;
import io.github.noncontextual.playerecho.army.LeaderNotify;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Tokens;
import io.github.noncontextual.playerecho.deploy.PearlDeployment;
import io.github.noncontextual.playerecho.kits.ArmyToolItem;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.KitStore;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitDrafts;
import io.github.noncontextual.playerecho.kits.KitIcons;
import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import io.github.noncontextual.playerecho.world.DeploymentRod;
import io.github.noncontextual.playerecho.weapons.MobOrbital;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.WolfCannon;
import io.github.noncontextual.playerecho.input.Crosshair;
import io.github.noncontextual.playerecho.world.MsptGuard;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.access.Perm;
import io.github.noncontextual.playerecho.platform.Hooks;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import java.util.List;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/** 首领物品手势与命令入口（docs/COMMANDS.md、docs/NULL_STRIKE.md）。 */
public final class StrikeInteractions {
    private StrikeInteractions() {}

    public static void register() {
        Hooks.USE_ITEM.register(StrikeInteractions::onUseItem);
        Hooks.USE_ENTITY.register((player, world, hand, entity, hit) -> {
            // 右键开界面只认主手的信物；副手信物只当指挥棒（选点、命令归属）
            if (!(player instanceof ServerPlayer sp) || hand != InteractionHand.MAIN_HAND || !Tokens.isToken(player.getMainHandItem())) return InteractionResult.PASS;
            ItemStack stack = player.getItemInHand(hand);
            String army = Tokens.validArmy(stack);
            if (army == null || Tokens.voidsOnHook(stack, army)) return InteractionResult.PASS;
            return LeaderClick.inspect(sp, entity) ? InteractionResult.CONSUME : InteractionResult.PASS;
        });
        Hooks.USE_BLOCK.register((player, world, hand, hit) -> {
            ItemStack main = player.getMainHandItem();
            boolean tool = hand == InteractionHand.MAIN_HAND && (DeploymentRod.marked(main) || MobOrbital.isRod(main) || OrbitalCannon.isRod(main) || WolfCannon.isRod(main));
            if (!tool && !(hand == InteractionHand.MAIN_HAND && Tokens.isToken(main))) return InteractionResult.PASS;
            return onUseItem(player, world, hand);
        });
        Hooks.ATTACK_ENTITY.register(StrikeInteractions::onAttackEntity);
        Hooks.ATTACK_BLOCK.register((player, world, hand, pos, dir) -> {
            if (hand == InteractionHand.MAIN_HAND && SpokeSupplies.markedHorn(player.getMainHandItem())) {
                if (world.isClientSide()) return InteractionResult.SUCCESS;
                if (player instanceof ServerPlayer sp) HornControl.leftClick(sp, false);
                return InteractionResult.FAIL;
            }
            // 珍珠炮钓竿左键 = 打开选编队界面，不破坏方块（pearl_crew §1）
            if (hand == InteractionHand.MAIN_HAND && DeploymentRod.marked(player.getMainHandItem())) {
                if (world.isClientSide()) return InteractionResult.SUCCESS;
                if (player instanceof ServerPlayer sp) PearlRodPanel.leftClick(sp, false);
                return InteractionResult.FAIL;
            }
            // Mob Orbital 左键 = 编辑物种与药水效果，不破坏方块（design/mob_orbital.md §3）
            if (hand == InteractionHand.MAIN_HAND && MobOrbital.isRod(player.getMainHandItem())) {
                if (world.isClientSide()) return InteractionResult.SUCCESS;
                if (player instanceof ServerPlayer sp) ArmyWeapons.mobOrbitalLeftClick(sp, false, MobOrbitalPanel::beginHeld);
                return InteractionResult.FAIL;
            }
            if (world.isClientSide() || !(player instanceof ServerPlayer sp) || LeaderClick.leftArmy(sp) == null) return InteractionResult.PASS;
            return LeaderClick.attackBlock(sp, pos);
        });
        // 攻击结束 ①（leader_commands §4.2）：非玩家目标死亡或被丢弃（KILLED / DISCARDED）；区块卸载、换维度按"没人看见"计时
        Hooks.ENTITY_UNLOAD.register((entity, world) -> {
            if (entity instanceof Player || entity.getRemovalReason() == null || !entity.getRemovalReason().shouldDestroy()) return;
            for (LeaderArmy a : LeaderArmy.all()) {
                if (!a.attacking(entity.getUUID())) continue;
                a.targetGone(world.getServer(), entity.getUUID(), entity.getName().getString());
                WorldState.markDirty();
                for (ServerPlayer q : world.getServer().getPlayerList().getPlayers())
                    if (q.containerMenu instanceof StrikePanel panel) panel.refresh();
            }
        });
    }

    public static void protect(MinecraftServer server) {
        MsptGuard.tick(server, () -> NullArmy.count() + NullArmy.personCount(), LeaderNotify::actionBar);
    }

    public static void present(MinecraftServer server) {
        UxOps.tick(server);
        if (server.getTickCount() % 10 == 0) {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (p.containerMenu instanceof StrikePanel panel) panel.refresh();
            }
        }
    }

    /**
     * 主手的信物：按它的数据开首领面板（Tokens.opensPanel），开的是这件信物那支军队的；不该开的这一下交回原版（盾举起来）。
     * 副手的信物不开面板；开面板这一下不挥手（CONSUME）
     */
    public static InteractionResult onUseItem(Player player, Level world, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (world.isClientSide() && SpokeSupplies.markedHorn(stack) && (hand != InteractionHand.MAIN_HAND || player.isShiftKeyDown())) return InteractionResult.SUCCESS;
        if (SpokeSupplies.markedHorn(stack) && player instanceof ServerPlayer sp) {
            InteractionResult horn = HornControl.beforeUse(sp, hand, stack);
            if (horn != InteractionResult.PASS) return horn;
        }
        if (hand == InteractionHand.MAIN_HAND && DeploymentRod.marked(stack)) {
            if (world.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
            return PearlDeployment.use(sp, stack) ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }
        if (hand == InteractionHand.MAIN_HAND && MobOrbital.isRod(stack)) {
            if (!world.isClientSide() && player instanceof ServerPlayer sp) ArmyWeapons.useMobOrbital(sp, stack);
            return InteractionResult.SUCCESS;
        }
        if (hand == InteractionHand.MAIN_HAND && OrbitalCannon.isRod(stack)) {
            if (!world.isClientSide() && player instanceof ServerPlayer sp)
                OrbitalCannon.use(sp, stack, LeaderNotify::actionBar);
            return InteractionResult.SUCCESS;
        }
        if (hand == InteractionHand.MAIN_HAND && WolfCannon.isRod(stack)) {
            if (!world.isClientSide() && player instanceof ServerPlayer sp)
                ArmyWeapons.useWolfCannon(sp, stack);
            return InteractionResult.SUCCESS;
        }
        if (hand == InteractionHand.MAIN_HAND && Tokens.opensPanel(stack, player.isShiftKeyDown())) {
            if (world.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.CONSUME;
            String army = Tokens.validArmy(stack);
            if (army == null || !Tokens.carries(sp, army)) {
                LeaderNotify.actionBar(sp, "这枚 " + LeaderArmy.labelOf(ArmyToolItem.army(stack)) + " 信物已失效");
                return InteractionResult.CONSUME;
            }
            if (!LeaderClick.justInspected(sp)) StrikePanel.open(sp, LeaderArmy.of(army));
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    /**
     * 首领工具左键（0.8.1，AC-DEV-7）：主手拿有效信物（哪支军队的都算）左键活体 = 这一下不造成伤害，交给选点状态；
     * 拿作废的信物照常攻击；哪只手算见 LeaderClick.leftArmy（OFFTOKEN1213）
     */
    public static InteractionResult onAttackEntity(Player player, Level world, InteractionHand hand, net.minecraft.world.entity.Entity target, net.minecraft.world.phys.EntityHitResult hit) {
        ItemStack stack = player.getMainHandItem();
        if (hand == InteractionHand.MAIN_HAND && SpokeSupplies.markedHorn(stack)) {
            if (world.isClientSide()) return InteractionResult.SUCCESS;
            if (player instanceof ServerPlayer sp) HornControl.leftClick(sp, false);
            return InteractionResult.FAIL;
        }
        // 珍珠炮钓竿左键实体：取消这一下攻击，只开界面
        if (hand == InteractionHand.MAIN_HAND && DeploymentRod.marked(stack)) {
            if (world.isClientSide()) return InteractionResult.SUCCESS;
            if (player instanceof ServerPlayer sp) PearlRodPanel.leftClick(sp, false);
            return InteractionResult.FAIL;
        }
        if (hand == InteractionHand.MAIN_HAND && MobOrbital.isRod(stack)) {
            if (world.isClientSide()) return InteractionResult.SUCCESS;
            if (player instanceof ServerPlayer sp) ArmyWeapons.mobOrbitalLeftClick(sp, false, MobOrbitalPanel::beginHeld);
            return InteractionResult.FAIL;
        }
        // 末影龙：左键打到的是部件（EnderDragonPart，不是活体；龙本体 canHit = false），按它的本体算（AC-END-6）
        target = Crosshair.hitOwner(target);
        // 客户端：活体 SUCCESS = 只发攻击包、不在本地结算；非活体照原版
        if (world.isClientSide()) return Tokens.isToken(stack) ? InteractionResult.SUCCESS : InteractionResult.PASS;
        if (!(player instanceof ServerPlayer sp) || LeaderClick.leftArmy(sp) == null) return InteractionResult.PASS;
        return LeaderClick.attackEntity(sp, target);
    }

    /** 挥手包（左键的入口之一，leader_commands §5.4） */
    public static void airSwing(ServerPlayer p) {
        if (!HornControl.leftClick(p, true) && !PearlRodPanel.leftClick(p, true) && !ArmyWeapons.mobOrbitalLeftClick(p, true, MobOrbitalPanel::beginHeld)) LeaderClick.swing(p);
    }

    /** 右键交互包（右键挥手过滤，§5.4） */
    public static void rightClick(ServerPlayer p) {
        HornControl.rightClick(p);
        LeaderClick.rightClick(p);
    }

    // ---------------- 指令 ----------------

    /**
     * /playerecho kit 组（docs/COMMANDS.md）：根只给管理员，本组不再另判；give / 列表左键领取再按
     * Perm.kitClaim；改 kit 的子命令要管理员
     */
    static LiteralArgumentBuilder<CommandSourceStack> kitNode(String name) {
        var node = literal(name)
                .executes(ctx -> {
                    KitPanel.open(ctx.getSource().getPlayerOrException());
                    return 1;
                })
                .then(literal("panel").executes(ctx -> {
                    KitPanel.open(ctx.getSource().getPlayerOrException());
                    return 1;
                }))
                // <kit> = 类别 + 类别内编号、内置 id
                .then(literal("give").then(argument("kit", StringArgumentType.greedyString()).suggests(StrikeInteractions::suggestKits).executes(KitCommands::give)))
                .then(literal("eras")
                        .then(literal("list")
                                .executes(ctx -> reply(ctx.getSource(), "Kit 家族：" + String.join("、", KitFamilies.familyNames(KitFamilies.catalog()))))
                                .then(eraFamilyArg()))
                        .then(literal("give").then(argument("family_era", StringArgumentType.greedyString())
                                .suggests((ctx, b) -> suggestKitEras(b, true))
                                .executes(ctx -> giveKitEra(ctx.getSource(), StringArgumentType.getString(ctx, "family_era")))))
                        .then(eraFamilyArg()))
                .then(literal("new").executes(ctx -> {
                    KitPanel.create(ctx.getSource().getPlayerOrException());
                    return 1;
                }).then(argument("name", StringArgumentType.greedyString())
                        .executes(ctx -> saveWorn(ctx.getSource(), StringArgumentType.getString(ctx, "name")))))
                .then(literal("update").then(argument("kit", StringArgumentType.greedyString()).suggests(StrikeInteractions::suggestKits)
                        .executes(ctx -> updateWorn(ctx.getSource(), StringArgumentType.getString(ctx, "kit")))))
                .then(literal("edit").then(argument("kit", StringArgumentType.greedyString()).suggests(StrikeInteractions::suggestKits).executes(ctx -> {
                    int i = kitArg(ctx.getSource(), Kits.list(ctx.getSource().getServer(), ctx.getSource().getPlayerOrException().getUUID()), StringArgumentType.getString(ctx, "kit"));
                    if (i < 0) return 0;
                    KitEditor.open(ctx.getSource().getPlayerOrException(), i);
                    return 1;
                })))
                .then(literal("ender").then(argument("kit", StringArgumentType.greedyString()).suggests(StrikeInteractions::suggestKits).executes(ctx -> {
                    int i = kitArg(ctx.getSource(), Kits.list(ctx.getSource().getServer(), ctx.getSource().getPlayerOrException().getUUID()), StringArgumentType.getString(ctx, "kit"));
                    if (i < 0) return 0;
                    KitEditor.open(ctx.getSource().getPlayerOrException(), i, true);
                    return 1;
                })))
                .then(renameNode());
        KitCommands.attach(node);
        return node;
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> eraFamilyArg() {
        return argument("family", StringArgumentType.greedyString()).suggests((ctx, b) -> suggestKitEras(b, false))
                .executes(ctx -> listKitEras(ctx.getSource(), StringArgumentType.getString(ctx, "family")));
    }

    private static int listKitEras(CommandSourceStack src, String text) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var catalog = KitFamilies.catalog();
        String family = KitFamilies.find(catalog, text);
        if (family == null) return kitError(src, "没有 Kit 家族 " + text);
        var era = src.getEntity() instanceof ServerPlayer p ? ArmyKits.armyPreset(p) : LeaderArmy.nullPreset();
        List<String> ids = catalog.get(family);
        String current = KitFamilies.current(family, ids, era);
        StringBuilder out = new StringBuilder(Kits.builtinName(family));
        for (String id : KitFamilies.ordered(ids, current)) {
            out.append('\n').append(KitFamilies.period(id)).append(" · ").append(id).append(" · ").append(KitFamilies.source(id))
                    .append(id.equals(current) ? " · 当前时期" : "");
        }
        return reply(src, out.toString());
    }

    private static int giveKitEra(CommandSourceStack src, String text) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = src.getPlayerOrException();
        if (!Perm.op().test(src)) return kitError(src, Perm.KIT_DENIED);
        String[] args = text.strip().split("\\s+");
        if (args.length != 2) return kitError(src, "写法：kit eras give <家族> <时期>");
        var ref = io.github.noncontextual.playerecho.kits.KitRefs.era(args[0], args[1]);
        if (ref.error() != null) return kitError(src, ref.error());
        String key = ref.id();
        var kits = Kits.listing(src.getServer(), player.getUUID(), key::equals).kits();
        Kits.Kit kit = kits.stream().filter(Kits.Kit::isBuiltin).findFirst().orElse(null);
        if (kit == null) {
            String problem = Kits.eraProblem(src.getServer(), key);
            return kitError(src, problem == null ? "这套装备不可用" : problem);
        }
        String refused = ArmyKits.claim(player, kit);
        if (refused != null) return kitError(src, refused);
        LeaderNotify.actionBar(player, Kits.claimReceipt(kit));
        return 1;
    }

    static int kitError(CommandSourceStack src, String problem) {
        src.sendFailure(Component.literal(problem));
        return 0;
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestKitEras(
            com.mojang.brigadier.suggestion.SuggestionsBuilder builder, boolean give) {
        var catalog = KitFamilies.catalog();
        String input = builder.getRemaining();
        int split = input.indexOf(' ');
        if (give && split >= 0) {
            String family = KitFamilies.find(catalog, input.substring(0, split));
            if (family == null) return builder.buildFuture();
            var eras = builder.createOffset(builder.getStart() + split + 1);
            if ("default".startsWith(eras.getRemainingLowerCase())) eras.suggest("default");
            for (String key : catalog.get(family)) {
                if (key.toLowerCase(java.util.Locale.ROOT).startsWith(eras.getRemainingLowerCase())) eras.suggest(key);
                if (key.startsWith(family + ".")) {
                    String suffix = key.substring(family.length() + 1);
                    if (suffix.startsWith(eras.getRemainingLowerCase())) eras.suggest(suffix);
                }
            }
            return eras.buildFuture();
        }
        for (String key : KitFamilies.familyNames(catalog))
            if (key.toLowerCase(java.util.Locale.ROOT).startsWith(builder.getRemainingLowerCase())) builder.suggest(key);
        return builder.buildFuture();
    }

    private static final String WITH_ENDER = " ender";

    /** kit new <名字> [ender]：身上的装备（加 ender 连末影箱）直接存成自建 kit，不开编辑页 */
    private static int saveWorn(CommandSourceStack src, String text) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        boolean ender = text.stripTrailing().endsWith(WITH_ENDER);
        String name = io.github.noncontextual.playerecho.army.Squad.validName(ender ? text.stripTrailing().substring(0, text.stripTrailing().length() - WITH_ENDER.length()) : text);
        if (name == null) return kitError(src, "名字不能为空，也不能超过 " + net.minecraft.world.inventory.AnvilMenu.MAX_NAME_LENGTH + " 个字");
        var kits = Kits.list(src.getServer(), p.getUUID());
        if (!Kits.named(kits, name).isEmpty()) return kitError(src, "已经有「" + name + "」了；要用身上的覆盖它：/pecho kit update " + name);
        if (Kits.resolve(kits, name).index() >= 0) return kitError(src, "「" + name + "」已经指着另一套 Kit，换个名字");
        var items = Kits.snapshot(p);
        var chest = ender ? Kits.snapshotEnder(p) : null;
        if (items.stream().allMatch(ItemStack::isEmpty) && (chest == null || chest.stream().allMatch(ItemStack::isEmpty))) return kitError(src, "身上没有能存的东西");
        int no = KitDrafts.create(src.getServer(), p.getUUID(), new KitDrafts.Draft(name, items, chest, null, null, null));
        if (no == 0) return kitError(src, "没有保存成功，请稍后重试");
        return reply(src, "已保存 自建 #" + no + " " + name + (ender ? "（含末影箱）" : "") + "，领取：/pecho kit give " + name);
    }

    /** kit update <kit>：用身上的装备覆盖一套自建的背包区；末影箱不动 */
    private static int updateWorn(CommandSourceStack src, String text) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        var kits = Kits.list(src.getServer(), p.getUUID());
        int i = kitArg(src, kits, text);
        if (i < 0) return 0;
        Kits.Kit kit = kits.get(i);
        if (kit.isBuiltin()) return kitError(src, "只能更新自建的 Kit");
        var items = Kits.snapshot(p);
        if (items.stream().allMatch(ItemStack::isEmpty)) return kitError(src, "身上没有能存的东西");
        var draft = KitDrafts.draft(src.getServer(), p.getUUID(), kit);
        if (draft == null || !KitDrafts.save(src.getServer(), p.getUUID(), Kits.spawnRef(kit), false, draft.withItems(items))) return kitError(src, "没有保存成功，请稍后重试");
        return reply(src, "已更新 自建 #" + kit.no() + " " + kit.name());
    }

    /** kit rename 自建 <编号> <名字>（自建也可写 custom / c） */
    private static LiteralArgumentBuilder<CommandSourceStack> renameNode() {
        var node = literal("rename");
        for (String alias : KitStore.CUSTOM_ALIASES) {
            node.then(literal(alias).then(argument("n", IntegerArgumentType.integer(1))
                    .then(argument("name", StringArgumentType.greedyString()).executes(ctx -> rename(ctx.getSource(), "自建 " + IntegerArgumentType.getInteger(ctx, "n"),
                            StringArgumentType.getString(ctx, "name"))))));
        }
        return node;
    }

    private static int rename(CommandSourceStack src, String ref, String name) {
        var server = src.getServer();
        if (src.getPlayer() == null) return 0;
        var kits = Kits.list(server, src.getPlayer().getUUID());
        int i = kitArg(src, kits, ref);
        if (i < 0) return 0;
        if (kits.get(i).isBuiltin()) {
            src.sendFailure(Component.literal("内置 kit 不能改名"));
            return 0;
        }
        if (!KitIcons.rename(server, src.getPlayer().getUUID(), i, name)) { src.sendFailure(Component.literal("改名失败：无法保存，请稍后重试")); return 0; }
        return reply(src, "已改名：" + Kits.ref(kits, i) + " " + name);
    }

    /** 命令里的 <kit> → Kits.list 下标；找不到在聊天栏报错返回 -1 */
    static int kitArg(CommandSourceStack src, List<Kits.Kit> kits, String text) {
        Kits.Resolved r = Kits.resolve(kits, text);
        if (r.index() < 0) {
            src.sendFailure(Component.literal(r.error()));
            return -1;
        }
        return r.index();
    }

    /** <kit> 的补全：四个类别名与全部内置 id */
    static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestKits(
            com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx, com.mojang.brigadier.suggestion.SuggestionsBuilder b) {
        String typed = b.getRemaining().toLowerCase(java.util.Locale.ROOT);
        List<String> all = new java.util.ArrayList<>();
        for (Kits.Category c : Kits.Category.values()) all.add(c.label);
        all.addAll(Kits.allBuiltinIds());
        if (ctx.getSource().getPlayer() != null)
            for (var kit : Kits.list(ctx.getSource().getServer(), ctx.getSource().getPlayer().getUUID())) if (!kit.isBuiltin()) all.add(kit.name());
        for (String s : all) if (s.toLowerCase(java.util.Locale.ROOT).startsWith(typed)) b.suggest(s);
        return b.buildFuture();
    }

    static int reply(CommandSourceStack src, String msg) {
        if (msg != null) src.sendSuccess(() -> Component.literal("[PlayerEcho] " + msg).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }
}
