package io.github.noncontextual.playerecho.army;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.authlib.yggdrasil.ServicesKeyType;
import io.github.noncontextual.playerecho.platform.Platform;
import io.github.noncontextual.playerecho.world.SkinBundle;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.SignatureValidator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static io.github.noncontextual.playerecho.army.EntryStore.*;

/** 分享行的字段约定（protocols_1214 §1.1、§1.3）与签名皮肤校验；包封装与局部编号另由分享入口处理 */
public final class SharePack {
    private SharePack() {}

    public static final String BRAIN = "playerecho:";

    /** 移进 playerecho: 块的大脑字段 */
    public static List<String> brainKeys(Table<?> t) {
        if (t == BOTS) return List.of("style", "proficiency");
        if (t == STYLES) return List.of("base", "habits", "prefs", "actions");
        if (t == PROFICIENCIES) return List.of("base", "all", "skills");
        return List.of();
    }

    /** 拆开大脑块后的一行允许的字段；no、私有展示字段不在其中 */
    public static Set<String> fields(Table<?> t) {
        Set<String> allowed = new HashSet<>(brainKeys(t));
        allowed.add("name");
        if (t != BOTS) allowed.add("icon");
        if (t == BOTS) allowed.addAll(List.of("kit", "skin", "nick", "naming"));
        if (t == KITS) allowed.addAll(List.of("items", "ender", "random"));
        if (t == RULES) allowed.add("rule");
        if (t == PLANS) allowed.addAll(List.of("base", "changes"));
        if (t == SKINS) allowed.add("signed");
        return Set.copyOf(allowed);
    }

    /** 图标与公开物品：已注册、非空气，排除管理与调试方块 */
    public static void checkIcon(String id) {
        Identifier key = id == null ? null : Identifier.tryParse(id);
        if (key == null || !BuiltInRegistries.ITEM.containsKey(key) || switch (key.getPath()) {
            case "air", "barrier", "structure_block", "structure_void", "jigsaw", "command_block", "command_block_minecart",
                    "repeating_command_block", "chain_command_block", "debug_stick", "light", "test_block", "test_instance_block" -> true;
            default -> false;
        }) throw new IllegalArgumentException("invalid item id");
    }

    /** signed = {value, signature}：贴图须在 textures.minecraft.net，签名按服务器的档案公钥验 */
    public static void verify(MinecraftServer server, JsonObject signed) {
        String value = str(signed, "value"), signature = str(signed, "signature");
        var decoded = value == null ? null : SkinBundle.decode(value);
        if (signed.size() != 2 || signature == null || decoded == null || !decoded.url().matches("https?://textures[.]minecraft[.]net/texture/[a-fA-F0-9]{64}") || server == null)
            throw new IllegalArgumentException("skin.signed");
        var validator = SignatureValidator.from(server.services().servicesKeySet(), ServicesKeyType.PROFILE_PROPERTY);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(signature);
        } catch (IllegalArgumentException bad) {
            throw new IllegalArgumentException("skin.signed.signature", bad);
        }
        if (validator == null || !validator.validate(output -> output.update(value.getBytes(StandardCharsets.UTF_8)), bytes))
            throw new IllegalArgumentException("skin.signed.signature");
    }

    /** 服务器 config/playerecho/skins/ 顶层的一个文件；problem = null 为验签通过，文件名不作引用 */
    public record ServerSkin(String file, JsonObject signed, String problem) {}

    /** 按文件名排序列出服务器签名皮肤，格式 {"value":"…","signature":"…"} */
    public static List<ServerSkin> serverSkins(MinecraftServer server) {
        Path dir = Platform.I.configDir().resolve("playerecho/skins");
        List<ServerSkin> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        List<Path> files;
        try (var list = Files.list(dir)) {
            files = list.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".json")).sorted().toList();
        } catch (IOException bad) {
            return out;
        }
        for (Path file : files) {
            JsonObject signed = null;
            String problem = null;
            try {
                signed = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                for (var e : signed.entrySet())
                    if (!(e.getValue() instanceof JsonPrimitive p) || !p.isString()) throw new IllegalArgumentException("skin.signed." + e.getKey());
                verify(server, signed);
            } catch (IOException | RuntimeException bad) {
                problem = bad.getMessage() == null ? bad.getClass().getSimpleName() : bad.getMessage();
            }
            out.add(new ServerSkin(file.getFileName().toString(), signed, problem));
        }
        return out;
    }
}
