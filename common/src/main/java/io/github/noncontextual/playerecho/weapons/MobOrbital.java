package io.github.noncontextual.playerecho.weapons;

import io.github.noncontextual.playerecho.world.SkyDrop;

import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

import io.github.noncontextual.playerecho.brain.core.ModLog;

import io.github.noncontextual.playerecho.world.MsptGuard;
import com.google.common.base.Suppliers;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Mob Orbital（design/mob_orbital.md）：设置（物种 × 数量、原版喷溅药水）绑在每根竿上。
 * 手持竿左键 / 面板「生物轨道炮」选竿 → 设置页（草稿，确认才写回那根竿）；右键甩竿 = 在准星方块上方高空挤压式投放
 */
public final class MobOrbital {
    public static final String NAME = "Mob Orbital";
    public static final String KEY = "playerecho_mob_orbital";
    /** 投下的生物带这个标签，只作识别（摔落、挤压照原版，作者 11-07「允许摔伤」） */
    public static final String DROP_TAG = "playerecho.mob_orbital_drop";
    static final String EMPTY_HINT = "先左键设置生物";

    private MobOrbital() {}

    public static void register() {
    }

    public static boolean isRod(ItemStack stack) {
        return stack.is(Items.FISHING_ROD) && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().contains(KEY);
    }

    /** 新竿：空载荷（没有默认物种，防误触）；耐久同 Ender Pearl Orbital（SpokeSupplies.orbitalRod：上限 64、剩 4），一次性 */
    public static ItemStack rod() {
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        rod.set(DataComponents.MAX_DAMAGE, 64);
        rod.setDamageValue(60);
        write(rod, new MobOrbitalConfig());
        return rod;
    }

    /** 同 SpokeSupplies.orbitalAppearance：名字是不带样式的自定义名，原版按斜体显示（作者 11-05 珍珠炮斜体纠正）；清掉附魔与光效 */
    static boolean appearance(ItemStack rod) {
        boolean changed = false;
        var name = Component.literal(NAME);
        if (!name.equals(rod.get(DataComponents.CUSTOM_NAME))) { rod.set(DataComponents.CUSTOM_NAME, name); changed = true; }
        if (!rod.getOrDefault(DataComponents.ENCHANTMENTS, net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).isEmpty()) {
            rod.remove(DataComponents.ENCHANTMENTS); changed = true;
        }
        if (rod.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)) { rod.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE); changed = true; }
        return changed;
    }

    /** 身上第一根设置过载荷的竿（Bot 首领与成员同一条规则：空竿不放，载荷按竿上的设置）；没有为 −1 */
    public static int loadedRod(java.util.List<ItemStack> slots) {
        for (int i = 0; i < slots.size(); i++)
            if (isRod(slots.get(i)) && !config(slots.get(i)).empty()) return i;
        return -1;
    }

    public static MobOrbitalConfig config(ItemStack stack) {
        String json = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getStringOr(KEY, "");
        try { return MobOrbitalConfig.fromJson(json.isEmpty() ? null : JsonParser.parseString(json), catalog()); }
        catch (RuntimeException malformed) { return new MobOrbitalConfig(); }
    }

    public static void write(ItemStack stack, MobOrbitalConfig c) {
        appearance(stack);
        CompoundTag data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        data.putString(KEY, c.toJson().toString());
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        ItemCaps.writeMarkedLore.accept(stack, lore(c));
    }

    public static String[] lore(MobOrbitalConfig c) {
        return new String[]{"生物 " + payloadLine(c), "效果 " + effectsLine(c), "主手左键 设置生物与喷溅药水", "主手右键方块 投放", "一次性 成功投放后损坏"};
    }

    public static String payloadLine(MobOrbitalConfig c) {
        if (c.empty()) return "未设置";
        List<String> parts = new ArrayList<>();
        c.payload().forEach((id, n) -> parts.add(speciesName(id) + " ×" + n));
        return parts.size() <= 3 ? String.join("、", parts) : String.join("、", parts.subList(0, 3)) + " 等 " + parts.size() + " 种，共 " + c.total();
    }

    /** 生物身上最后的效果（多瓶同种按原版取舍后） */
    static String effectsLine(MobOrbitalConfig c) {
        List<String> names = new ArrayList<>();
        for (var e : c.merged(catalog())) names.add(effectLabel(e));
        return names.isEmpty() ? "无" : names.size() <= 3 ? String.join("、", names) : String.join("、", names.subList(0, 3)) + " 等 " + names.size() + " 种";
    }

    public static Optional<EntityType<?>> type(String id) {
        Identifier key = Identifier.tryParse(id);
        return key == null ? Optional.empty() : BuiltInRegistries.ENTITY_TYPE.getOptional(key);
    }

    public static Optional<Holder.Reference<MobEffect>> effect(String id) {
        Identifier key = Identifier.tryParse(id);
        return key == null ? Optional.empty() : BuiltInRegistries.MOB_EFFECT.get(key);
    }

    public static String speciesName(String id) {
        return type(id).map(t -> t.getDescription().getString()).orElse(id);
    }

    public static String effectLabel(MobOrbitalConfig.Effect e) {
        String name = effect(e.id()).map(r -> r.value().getDisplayName().getString()).orElse(e.id());
        return name + " " + MobOrbitalConfig.roman(e.amplifier() + 1) + (e.instant() ? " · 瞬间" : " · " + MobOrbitalConfig.clock(e.ticks()));
    }

    public static Optional<Holder.Reference<Potion>> potion(String id) {
        Identifier key = Identifier.tryParse(id);
        return key == null ? Optional.empty() : BuiltInRegistries.POTION.get(key);
    }

    /** 药水格的名字 = 原版喷溅药水的物品名（同名的普通 / 长效版靠说明里的时长分） */
    public static String potionName(String id) {
        return potion(id).map(p -> PotionContents.createItemStack(Items.SPLASH_POTION, p).getHoverName().getString()).orElse(id);
    }

    private static final Supplier<Map<String, List<MobOrbitalConfig.Effect>>> POTION_CATALOG =
            Suppliers.memoize(MobOrbital::buildPotionCatalog);

    /**
     * 可选的药水 = 原版（minecraft 命名空间）注册表里带效果、而且酿造台酿得出的药水，按注册表顺序（普通 / 长效 / 加强挨着）；水、粗制、浓稠、平凡没有效果，
     * 幸运没有酿造配方（作者 11-15「原版真实喷溅药水能实现的」），都不列。
     * 每项 = 喷溅药水直接命中时的效果：时长 × 喷溅药水物品的 POTION_DURATION_SCALE（原版 SplashPotionEntity：直接命中距离系数 1）。注册表是静态的，读一次
     */
    public static Map<String, List<MobOrbitalConfig.Effect>> catalog() {
        return POTION_CATALOG.get();
    }

    private static Map<String, List<MobOrbitalConfig.Effect>> buildPotionCatalog() {
        float scale = new ItemStack(Items.SPLASH_POTION).getOrDefault(DataComponents.POTION_DURATION_SCALE, 1f);
        // 全部特性下的配方表：实验特性的药水留在表里，本世界没开的由 potions(features) 滤掉
        var brewing = net.minecraft.world.item.alchemy.PotionBrewing.bootstrap(net.minecraft.world.flag.FeatureFlags.REGISTRY.allFlags());
        Map<String, List<MobOrbitalConfig.Effect>> out = new java.util.LinkedHashMap<>();
        for (var entry : BuiltInRegistries.POTION.listElements().toList()) {
            Identifier key = entry.key().identifier();
            if (!key.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) || entry.value().getEffects().isEmpty() || !brewing.isBrewablePotion(entry)) continue;
            List<MobOrbitalConfig.Effect> effects = new ArrayList<>();
            for (var e : entry.value().getEffects()) effects.add(new MobOrbitalConfig.Effect(e.getEffect().getRegisteredName(), e.getAmplifier(),
                    e.mapDuration(d -> (int) (scale * d + .5)), e.getEffect().value().isInstantenous()));
            out.put(key.toString(), List.copyOf(effects));
        }
        return java.util.Collections.unmodifiableMap(out);
    }

    /** 本世界可选的药水（去掉要实验特性而没开的） */
    public static List<String> potions(net.minecraft.world.flag.FeatureFlagSet features) {
        return catalog().keySet().stream().filter(id -> potion(id).filter(p -> p.value().isEnabled(features)).isPresent()).toList();
    }

    /** 物种页列出的种类：有原版生物蛋的实体，去掉 boss（末影龙、凋灵），按 ID 排序 */
    public static List<EntityType<?>> species() {
        List<EntityType<?>> out = new ArrayList<>();
        for (var type : BuiltInRegistries.ENTITY_TYPE)
            if (SpawnEggItem.byId(type) != null && !MobOrbitalConfig.boss(BuiltInRegistries.ENTITY_TYPE.getKey(type).toString())) out.add(type);
        out.sort(Comparator.comparing(type -> BuiltInRegistries.ENTITY_TYPE.getKey(type).toString()));
        return out;
    }

    static boolean listed(String id) {
        return type(id).filter(t -> SpawnEggItem.byId(t) != null).isPresent() && !MobOrbitalConfig.boss(id);
    }

    // ---------------- 右键甩竿：投放 ----------------

    public static void use(ServerPlayer player, ItemStack rod, java.util.function.BiConsumer<ServerPlayer, String> notice) {
        appearance(rod);
        if (player.getMainHandItem() != rod) { notice.accept(player, "请先把 Mob Orbital 拿在主手"); return; }
        MobOrbitalConfig c = config(rod);
        if (c.empty()) { notice.accept(player, EMPTY_HINT); return; }
        ServerLevel world = player.level();
        if (MsptGuard.throttled()) { notice.accept(player, "服务器保护中，暂不能投放"); return; }
        if (!(player.pick(128, 1, false) instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            notice.accept(player, "请对准128 格内的方块"); return;
        }
        Vec3 origin = Vec3.atBottomCenterOf(hit.getBlockPos().above()).add(0, SkyDrop.HEIGHT, 0);
        BlockPos at = BlockPos.containing(origin);
        if (!world.getWorldBorder().isWithinBounds(at) || origin.y >= world.getMaxY() || !world.isEmptyBlock(at)) {
            notice.accept(player, "目标上方" + SkyDrop.HEIGHT + "格不是合法投放空间"); return;
        }
        for (String id : c.payload().keySet()) {
            var type = type(id).filter(t -> listed(id) && t.isEnabled(world.enabledFeatures()));
            if (type.isEmpty()) { notice.accept(player, speciesName(id) + " 不可用，请左键重新设置"); return; }
            if (world.getDifficulty() == Difficulty.PEACEFUL && !type.get().isAllowedInPeaceful()) {
                notice.accept(player, "和平难度下不能投放敌对生物（" + speciesName(id) + "）"); return;
            }
        }
        int spawned = drop(world, origin, c, null);
        if (spawned == 0) { notice.accept(player, "投放失败，钓竿未消耗"); return; }
        // 同珍珠炮：一次性，创造模式与耐久附魔也照样消耗
        rod.shrink(1);
        player.playSound(net.minecraft.sounds.SoundEvents.FISHING_BOBBER_RETRIEVE, 1, 1);
        notice.accept(player, "已投放 " + payloadLine(c) + (spawned < c.total() ? "（实际 " + spawned + " 只）" : ""));
        ModLog.LOG.info("[mob-orbital] {} dropped {} ({} spawned) at {}", player.getName().getString(), c.payload(), spawned, origin);
    }

    /**
     * 整份载荷同一 tick 在 origin 挤成一团生成，按混装顺序各给一个下半球初速散开；返回实际生成数。
     * 药水照原版喷溅直接命中（SplashPotionEntity）：不受喷溅影响的生物跳过；持续效果逐项 addStatusEffect（同种由原版取舍：高等级覆盖、低等级长时长藏在下面），
     * 瞬间效果（治疗 / 伤害）生成进世界后再 applyInstantEffect，距离系数 1
     */
    /** 首领对目标放时的投放点：目标头顶 SkyDrop.HEIGHT 格，不出世界高度 */
    public static Vec3 above(net.minecraft.world.entity.Entity target) {
        BlockPos base = target.blockPosition().above();
        return new Vec3(base.getX() + 0.5, Math.min(base.getY() + SkyDrop.HEIGHT, target.level().getMaxY() - 2), base.getZ() + 0.5);
    }

    /** 可选传入友军记分板队伍名（Boss 召唤释放时把投放生物编入己方队伍，避免监守者屠杀友军） */
    public static int drop(ServerLevel world, Vec3 origin, MobOrbitalConfig c, String teamName) {
        List<String> order = c.sequence();
        int spawned = 0;
        BlockPos at = BlockPos.containing(origin);
        var scoreboard = world.getServer().getScoreboard();
        var team = teamName == null ? null : scoreboard.getPlayerTeam(teamName);
        for (int i = 0; i < order.size(); i++) {
            var type = type(order.get(i)).orElse(null);
            Entity entity = type == null ? null : type.create(world, null, at, EntitySpawnReason.COMMAND, false, false);
            if (entity == null) continue;
            entity.snapTo(origin.x, origin.y, origin.z, (float) (i * 137.50776 % 360), 0);
            var v = MobOrbitalConfig.burst(i, order.size());
            entity.setDeltaMovement(v.x(), v.y(), v.z());
            entity.addTag(DROP_TAG);
            if (entity instanceof Mob mob) mob.setPersistenceRequired();
            List<MobOrbitalConfig.Effect> effects = entity instanceof LivingEntity living && living.isAffectedByPotions() ? c.effects(catalog()) : List.of();
            for (var e : effects) if (!e.instant()) effect(e.id()).ifPresent(ref -> ((LivingEntity) entity).addEffect(new MobEffectInstance(ref, e.ticks(), e.amplifier())));
            if (!world.addFreshEntity(entity)) { entity.discard(); continue; }
            if (team != null) scoreboard.addPlayerToTeam(entity.getScoreboardName(), team);
            spawned++;
            for (var e : effects) if (e.instant() && entity.isAlive()) effect(e.id()).ifPresent(ref -> ref.value().applyInstantenousEffect(world, null, null, (LivingEntity) entity, e.amplifier(), 1));
        }
        return spawned;
    }
}
