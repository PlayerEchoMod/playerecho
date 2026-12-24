package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.PackDefs;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.boss.SummonRequests;
import io.github.noncontextual.playerecho.boss.FactionTemplate;
import io.github.noncontextual.playerecho.boss.FactionTemplateLoader;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.unit.Position;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.argument;
import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/**
 * 给地图包用的命令（protocols_1214 §10）：/pecho map ally &lt;player&gt; &lt;bot|squad|generation&gt; &lt;ref&gt; [at &lt;x&gt; &lt;y&gt; &lt;z&gt;]。
 * 引用只查公共目录（preset 与数据包），拼成一份临时召唤计划后走并入个人军队的同一条服务（SummonRequests.join，目标本人另验 Dev 资格）
 */
public final class MapCommands {
    private MapCommands() {}

    public static final List<String> KINDS = List.of("bot", "squad", "generation");

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return literal("map")
                .then(literal("ally").then(argument("player", EntityArgument.player())
                        .then(argument("kind", StringArgumentType.word())
                                .suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(KINDS, b))
                                .then(argument("ref", StringArgumentType.greedyString()).executes(MapCommands::ally)))));
    }

    private static int ally(CommandContext<CommandSourceStack> ctx) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CommandSourceStack src = ctx.getSource();
        ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
        if (target.getTags().contains(NullArmy.TAG) || target.getTags().contains(NullArmy.FIGHTER_TAG)) return fail(src, "接收者须为在线真人，不能是 Bot");
        String kind = StringArgumentType.getString(ctx, "kind");
        String[] w = StringArgumentType.getString(ctx, "ref").trim().split("\\s+");
        Vec3 at = target.position();
        if (w.length == 5 && w[1].equals("at")) {
            at = position(src.getPosition(), w[2], w[3], w[4]);
            if (at == null) return fail(src, "坐标写成 at <x> <y> <z>（可用 ~）");
        } else if (w.length != 1) return fail(src, "用法：/pecho map ally <玩家> <类型> <引用> [at <x> <y> <z>]，类型 = " + String.join(" | ", KINDS));
        var built = template(kind, w[0], FactionDefs.personalArmy(target.getUUID()));
        if (built.problem() != null) return fail(src, built.problem());
        var receipt = SummonRequests.join(target, built.template(), at, m -> {});
        if (receipt.problem() != null) return fail(src, receipt.problem());
        src.sendSuccess(() -> Component.literal("[PlayerEcho] " + target.getScoreboardName() + " 获得友军 " + kind + " " + w[0] + "：" + receipt.members() + " 名 Bot 排队生成"), true);
        return Math.max(1, receipt.members());
    }

    public record Built(FactionTemplate template, String problem) {}

    /** 公共引用 → 临时召唤计划：bot = 一行 1 名；squad = 这份编制；generation = 自己的位置行一队，引用的编制各一队 */
    public static Built template(String kind, String ref, String army) {
        if (!ref.startsWith(io.github.noncontextual.playerecho.kits.KitIds.PRESET) && !ref.contains(":")) return new Built(null, "引用须为 preset: 或 <命名空间>:<路径>：" + ref);
        List<List<Position>> squads = new ArrayList<>();
        try {
            switch (kind) {
                case "bot" -> {
                    if (Players.bot(null, ref) == null) return new Built(null, "没有这个 Bot：" + ref);
                    squads.add(List.of(Position.bot(ref, 1).rename("ally")));
                }
                case "squad" -> {
                    JsonObject squad = FactionDefs.squadFile(ref);
                    if (squad == null) return new Built(null, "没有这个编制：" + ref);
                    squads.add(Position.read(squad.getAsJsonArray("positions"), true));
                }
                case "generation" -> {
                    JsonObject g = PackDefs.generation(ref);
                    if (g == null) return new Built(null, "没有这个生成方案：" + ref);
                    if (g.get("positions") instanceof JsonArray own && !own.isEmpty()) squads.add(Position.read(own, true));
                    for (var s : g.getAsJsonArray("squads")) {
                        JsonObject squad = FactionDefs.squadFile(s.getAsString());
                        if (squad == null) return new Built(null, "生成方案 " + ref + " 用到的编制不存在：" + s.getAsString());
                        squads.add(Position.read(squad.getAsJsonArray("positions"), true));
                    }
                }
                default -> { return new Built(null, "类型只有 " + String.join(" / ", KINDS) + "：" + kind); }
            }
        } catch (IllegalArgumentException bad) {
            return new Built(null, ref + " 的编制行有错：" + bad.getMessage());
        }
        if (squads.isEmpty()) return new Built(null, ref + " 没有可生成的行");
        var empty = FactionTemplateLoader.emptySquad();
        List<FactionTemplate.Squad> out = squads.stream().map(empty::withPositions).toList();
        return new Built(new FactionTemplate("ally:" + ref, ref, army, List.of(), out, new JsonObject(), null), null);
    }

    private static final java.util.regex.Pattern COORD = java.util.regex.Pattern.compile("~|~?-?\\d+(\\.\\d+)?");

    private static Vec3 position(Vec3 origin, String x, String y, String z) {
        if (!COORD.matcher(x).matches() || !COORD.matcher(y).matches() || !COORD.matcher(z).matches()) return null;
        return new Vec3(coord(origin.x, x), coord(origin.y, y), coord(origin.z, z));
    }

    private static double coord(double origin, String s) {
        if (s.startsWith("~")) return origin + (s.length() == 1 ? 0 : Double.parseDouble(s.substring(1)));
        return Double.parseDouble(s);
    }

    private static int fail(CommandSourceStack src, String msg) {
        src.sendFailure(Component.literal("[PlayerEcho] " + msg));
        return 0;
    }
}
