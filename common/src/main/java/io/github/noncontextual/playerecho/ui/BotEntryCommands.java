package io.github.noncontextual.playerecho.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import io.github.noncontextual.playerecho.army.BotEntries;
import io.github.noncontextual.playerecho.army.BotSelection;
import io.github.noncontextual.playerecho.army.EntryStore;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.SharePack;
import io.github.noncontextual.playerecho.kits.KitRefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitPacks;
import io.github.noncontextual.playerecho.kits.PresetDefs;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import static io.github.noncontextual.playerecho.platform.CommandBuilders.literal;

/** /playerecho bot 里对应自建 Bot 编辑页的子命令：copy、new、rename、delete、set */
final class BotEntryCommands {
    private BotEntryCommands() {}

    static final EntryCommands.Type<BotEntries.Bot> BOT = new EntryCommands.Type<>(EntryStore.BOTS, "Bot", Players.DEFAULT_BOT, Players::bot,
            EntryCommands.Type.plain(Players::bot, BotEditor::named), BotEditor::named, null);

    private record Change(BotEditor.Draft draft, String text) {
        Change(BotEntries.Bot bot, String text) { this(new BotEditor.Draft(bot), text); }
    }

    private interface Field {
        Change set(ServerPlayer p, BotEntries.Bot bot, String text);
    }

    static void attach(LiteralArgumentBuilder<CommandSourceStack> bot) {
        EntryCommands.attach(bot, BOT);
        RequiredArgumentBuilder<CommandSourceStack, String> entry = EntryCommands.entry(BOT, true);
        field(entry, "kit", p -> KitRefs.suggest(List.of("")), (p, b, text) -> {
            JsonElement kit = value(text, "kit", one -> kit(p, one));
            return new Change(BotEditor.kit(b, kit), "Kit：" + text.strip());
        });
        field(entry, "skin", BotEntryCommands::skinNames, BotEntryCommands::skin);
        field(entry, "style", p -> entries(p, EntryStore.STYLES), (p, b, text) -> {
            String ref = EntryCommands.find(p.getUUID(), EntryStore.STYLES, "打法", text, false);
            return new Change(BotEditor.style(b, ref), "打法：" + BotFields.name(p.getUUID(), EntryStore.STYLES, ref).getString());
        });
        field(entry, "proficiency", p -> entries(p, EntryStore.PROFICIENCIES), (p, b, text) -> {
            String ref = EntryCommands.find(p.getUUID(), EntryStore.PROFICIENCIES, "熟练度", text, false);
            return new Change(BotEditor.proficiency(b, ref), "熟练度：" + BotFields.name(p.getUUID(), EntryStore.PROFICIENCIES, ref).getString());
        });
        field(entry, "naming", p -> entries(p, EntryStore.RULES), (p, b, text) -> {
            String ref = EntryCommands.find(p.getUUID(), EntryStore.RULES, "起名规则", text, false);
            return new Change(BotEditor.naming(b, ref), "起名规则：" + BotFields.ruleName(p.getUUID(), ref).getString());
        });
        field(entry, "nick", p -> List.of(), (p, b, text) -> {
            String nick = BotEditor.NICK.apply(text);
            if (nick == null) throw new IllegalArgumentException("「" + text.strip() + "」不能当玩家名：要 1–16 个英文字母、数字或下划线");
            return new Change(BotEditor.nick(b, nick), "固定名字：" + nick);
        });
        bot.then(literal("set").then(entry));
    }

    private static void field(RequiredArgumentBuilder<CommandSourceStack, String> entry, String name, Function<ServerPlayer, List<String>> words, Field field) {
        entry.then(literal(name).then(EntryCommands.last("value", words, (ctx, p) -> {
            String ref = EntryCommands.find(p.getUUID(), BOT, StringArgumentType.getString(ctx, "entry"), true);
            Change next = field.set(p, EntryCommands.value(p, BOT, ref), StringArgumentType.getString(ctx, "value"));
            var d = next.draft();
            if (EntryStore.saveBot(p.getUUID(), PresetCatalog.customNo(ref), d.bot(), d.file(), d.signed()) <= 0) throw EntryCommands.unsaved();
            return EntryCommands.label(p.getUUID(), BOT, ref) + " 的" + next.text();
        })));
    }

    /** 一个值，或按权重随机的组合「值=权重,值=权重」 */
    private static JsonElement value(String text, String field, Function<String, String> read) {
        if (text.indexOf('=') < 0) return new JsonPrimitive(read.apply(text));
        List<PresetDefs.Candidate> out = new ArrayList<>();
        for (var e : EntryCommands.weights(text)) out.add(new PresetDefs.Candidate(read.apply(e.getKey()), e.getValue()));
        if (out.size() > WeightPage.LIMIT) throw new IllegalArgumentException("最多 " + WeightPage.LIMIT + " 项");
        return BotEntries.combo(field, out);
    }

    static String kit(ServerPlayer p, String text) {
        var server = p.level().getServer();
        var ref = KitRefs.resolve(p.createCommandSourceStack(), BotSelection.words(text.strip()));
        if (ref.error() != null) throw new IllegalArgumentException(ref.error());
        var kit = Kits.spawnKit(server, ref.id(), p.getUUID());
        if (kit == null || KitPacks.DEV_LEADER.equals(kit.builtin())) throw new IllegalArgumentException("Bot 不能用这套 Kit：" + text.strip());
        return KitPanel.refOf(kit);
    }

    /** 皮肤表里的名字或引用，或服务器皮肤文件夹里的文件名（签名皮肤和 Bot 一起写入） */
    private static Change skin(ServerPlayer p, BotEntries.Bot b, String text) {
        for (var s : SharePack.serverSkins(p.level().getServer())) {
            if (!s.file().equalsIgnoreCase(text.strip())) continue;
            if (s.problem() != null) throw new IllegalArgumentException("这个皮肤文件用不了：" + s.problem());
            if (s.signed() != null) return new Change(new BotEditor.Draft(b, s.signed().deepCopy(), base(s.file())), "皮肤：" + s.file());
            return new Change(BotEditor.skin(b, new JsonPrimitive(s.ref())), "皮肤：" + s.file());
        }
        return new Change(BotEditor.skin(b, value(text, "skin", one -> EntryCommands.find(p.getUUID(), EntryStore.SKINS, "皮肤", one, false))), "皮肤：" + text.strip());
    }

    private static String base(String file) {
        return file.substring(0, file.lastIndexOf('.'));
    }

    private static List<String> skinNames(ServerPlayer p) {
        List<String> out = entries(p, EntryStore.SKINS);
        for (var s : SharePack.serverSkins(p.level().getServer())) if (s.problem() == null) out.add(s.file());
        return out;
    }

    private static List<String> entries(ServerPlayer p, EntryStore.Table<?> table) {
        return new ArrayList<>(PresetCatalog.catalog(p.getUUID(), table).stream().map(PresetCatalog.Entry::name).toList());
    }

    static List<Map.Entry<String, String>> help() {
        return List.of(
                Map.entry("/playerecho " + BotCommands.NOUN + " new <名字>", "新建一种自建 Bot，内容先和默认 Bot 一样，再用 set 改"),
                Map.entry("/playerecho " + BotCommands.NOUN + " copy <Bot> <名字>", "把内置或自建的 Bot 复制成一种新的自建 Bot"),
                Map.entry("/playerecho " + BotCommands.NOUN + " set <Bot> kit <kit>", "改自建 Bot 的 Kit；另有 skin、style（打法）、proficiency（熟练度）、naming（起名规则）、nick（固定名字）"),
                Map.entry("/playerecho " + BotCommands.NOUN + " rename <Bot> <名字>", "给自建 Bot 改名"),
                Map.entry("/playerecho " + BotCommands.NOUN + " delete <Bot>", "删除自建 Bot；还有编制或配置在用时不删"));
    }
}
