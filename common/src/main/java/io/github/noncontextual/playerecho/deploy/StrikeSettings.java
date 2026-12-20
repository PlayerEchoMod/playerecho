package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.unit.Position;
import io.github.noncontextual.playerecho.unit.UnitCap;
import io.github.noncontextual.playerecho.weapons.TntPlan;
import io.github.noncontextual.playerecho.weapons.WitherCannonPattern;
import io.github.noncontextual.playerecho.world.TargetKind;
import io.github.noncontextual.playerecho.world.GateLimits;

import java.util.UUID;

/**
 * 一名玩家在 NULL Strike 面板上的设置。按玩家 UUID 存进 playerecho.json 的 strikeSettings（格式见 StrikeStore）：
 * 面板或 /playerecho strike set 改动后写盘，玩家第一次用到时才从存档读，重启后保留上次的设置。
 */
public final class StrikeSettings {

    /** 放置方式：贴地表（1 层，原版门）/ 混合（底层贴地表，上层叠悬空门）/ 悬空（1 层或多层，全带平台） */
    public enum Placement {
        SURFACE("贴地表"), MIXED("混合"), AIR("悬空");

        public final String label;

        Placement(String label) {
            this.label = label;
        }
    }

    /**
     * 出兵方式（TODO 4z2j，节拍见 DeployPlan）：分批式（默认 = 改动前的固定波次）/ 单波挤压式 /
     * 成对走出（作者 11-15：「两个两个从地狱门里走出来，如果是安全地形就往前走两格……放在单波爆多波那边」）。
     * 成对只有地狱门有：珍珠方式下存着的 PAIRS 按 BATCH（design/army_model.md S6.1）。brief = 面板格上的写法
     */
    public enum Deploy {
        BATCH("分批式", "分批"), SURGE("单波挤压式", "单波"), PAIRS("成对走出", "成对");

        public final String label, brief;

        Deploy(String label, String brief) {
            this.label = label;
            this.brief = brief;
        }

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** 珍珠投送只有一波（作者 11-15「珍珠应当也只有一波的」）：节奏固定单波，出兵页珍珠方式下不画节奏格 */
    static final java.util.List<Deploy> PEARL_CADENCES = java.util.List.of(Deploy.SURGE);

    /**
     * 地狱门分布的密度（design/tnt_minecart.md §1）：水平偏移乘的倍率；PACKED 不看形状，以中心由内向外逐个找能放下的位置。
     * 缺省为 NORMAL
     */
    public enum Density {
        SPARSE("稀疏", 1.5), NORMAL("标准", 1.0), DENSE("密集", 0.6), PACKED("贴紧", 0);

        public final String label;
        final double scale;

        Density(String label, double scale) {
            this.label = label;
            this.scale = scale;
        }

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * 浮空高度（design/tnt_minecart.md §4.2，作者 11-12「让浮空传送门直接改成合适高度以上」）：悬空的门开门时用 TNT 轰炸的同一个推算量落差，
     * 不到这么多格就整座往上抬。默认标准 10
     */
    public enum HoverHeight {
        LOW("低", 6), STANDARD("标准", 10), HIGH("高", 16), VERY_HIGH("很高", 24);

        public final String label;
        public final int drop;

        HoverHeight(String label, int drop) {
            this.label = label;
            this.drop = drop;
        }

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** 关门的顺序（作者 11-15「关门也可以选择顺序 / 间隔时间」）：一齐、按开门的顺序、倒过来、离首领近的先、随机（作者 11-15「还有随机关」）*/
    public enum CloseOrder {
        ALL("一齐"), OPENED("按开门顺序"), REVERSE("倒序"), NEAREST("离首领近的先"), RANDOM("随机");

        public final String label;

        CloseOrder(String label) {
            this.label = label;
        }

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public enum Transport { GATE("地狱门"), PEARL("珍珠投送"), STEALTH("隐身投送");
        public final String label;
        Transport(String label) { this.label = label; }
    }

    public static final int DEPLOY_WAVE_MAX = 8, DEPLOY_GAP_MIN = 5, DEPLOY_GAP_MAX = 100;

    public TargetKind kind = TargetKind.SELF;
    public UUID targetPlayer, targetEntity;
    public String targetName;
    public int selectedOrdnancePreset;
    public int selectedGatePreset; // Panel draft only.
    public int shape = 1;
    public int gates = 8;
    public int layers = 1;
    public int interval = 5;
    public Placement placement = Placement.SURFACE;
    public Density density = Density.NORMAL;
    public HoverHeight hoverHeight = HoverHeight.STANDARD;
    /** 关门：顺序与每座门之间隔几 tick（一齐时不用间隔），开门时随这一批记下 */
    public CloseOrder closeOrder = CloseOrder.ALL;
    public int closeInterval = 4;
    public int selectedGenerationPreset;
    public final java.util.List<Position> positions = new java.util.ArrayList<>();
    public final java.util.Set<String> botTemplates = new java.util.LinkedHashSet<>();
    public Deploy deploy = Deploy.BATCH;
    public Transport transport = Transport.GATE;
    /** -1: additional units; 0: all template squads; positive: one template squad. */
    public static final int FILL_SCOPE_MAX = 27;
    public int fillScope = -1;
    public final java.util.Map<Integer, String> fillTargets = new java.util.LinkedHashMap<>();
    /** 分批式每波每座门几名、波间隔（tick）；单波不用 */
    public int deployWave = 1;
    public int deployGap = 20;
    /** 仪态页的选编队页上次的选择（存档里记一份，stance_v3 §7「记住每种姿态上次的选择」）：编队写法同命令（all / 0,1,3）；没选过为 null */
    public String ceremonySquads;
    /** 预设 / 即时指令的选编队页上次的选择（两页共用一份）；没选过为 null */
    public String actionSquads;
    /** 凋灵炮设置（design/wither_cannon.md §6） */
    public final WitherCannonPattern.Settings cannon = new WitherCannonPattern.Settings();
    /** TNT 矿车轰炸设置（design/tnt_minecart.md §2.2） */
    public final TntPlan.Settings tnt = new TntPlan.Settings();

    record Delivery(Deploy deploy, int wave, int gap) {
        Delivery {
            if (deploy == null) deploy = Deploy.BATCH;
            wave = Math.clamp(wave, 1, DEPLOY_WAVE_MAX);
            gap = Math.clamp(gap, DEPLOY_GAP_MIN, DEPLOY_GAP_MAX);
        }
    }
    Delivery gateDelivery = new Delivery(Deploy.BATCH, 1, 20), pearlDelivery = new Delivery(Deploy.SURGE, 1, 20);

    void rememberDelivery() {
        Delivery current = new Delivery(deploy, deployWave, deployGap);
        if (transport == Transport.PEARL) pearlDelivery = current; else if (transport == Transport.GATE) gateDelivery = current;
    }

    /** 这份设置现在的投送方式在 faction 的军队里能选的节拍：地狱门按阵营文件 deploy.gate，珍珠没有成对 */
    public java.util.List<Deploy> cadences(GateRules gate) {
        return transport == Transport.PEARL ? PEARL_CADENCES : gate.cadences();
    }

    /** 实际用的节拍：存着的那个现在不能选（阵营固定了节拍、设置是别处带来的）就用能选的缺省那个 */
    public Deploy cadence(GateRules gate) {
        if (transport == Transport.PEARL) return PEARL_CADENCES.contains(deploy) ? deploy : Deploy.SURGE;
        return gate.effective(deploy);
    }

    public void switchTransport(Transport next) {
        if (transport == next) return;
        rememberDelivery();
        transport = next;
        if (next == Transport.STEALTH) return;
        Delivery saved = next == Transport.PEARL ? pearlDelivery : gateDelivery;
        deploy = saved.deploy(); deployWave = saved.wave(); deployGap = saved.gap();
        if (next == Transport.PEARL && !PEARL_CADENCES.contains(deploy)) deploy = Deploy.SURGE;
    }

    public int quantity(String id) {
        return positions.stream().filter(p -> p.id().equals(id)).mapToInt(Position::count).sum();
    }

    /** 一种兵的生成数量（面板「士兵 ×N」）：按 Bot 家族数，换过领袖时旧 Bot 的行也算这一种 */
    public int count(String bot) {
        String family = io.github.noncontextual.playerecho.kits.KitIds.botFamily(bot);
        return positions.stream().filter(p -> !p.leads() && family.equals(io.github.noncontextual.playerecho.kits.KitIds.botFamily(p.bot())))
                .mapToInt(Position::field).sum();
    }

    /** 改这一种兵的数量：已有这个家族的行就改那一行，否则按 bot 新开一行 */
    public void setCount(String bot, int n) {
        String family = io.github.noncontextual.playerecho.kits.KitIds.botFamily(bot);
        var row = positions.stream().filter(p -> !p.leads() && family.equals(io.github.noncontextual.playerecho.kits.KitIds.botFamily(p.bot()))).findFirst()
                .orElseGet(() -> Position.editRow(positions, Position.bot(bot, 0)));
        adjust(row, n);
    }

    public void adjust(Position row, int n) {
        var current = positions.stream().filter(p -> p.id().equals(row.id())).findFirst().orElse(row);
        if (fillScope < 0 && n <= 0 && current.value().bot() == null) positions.remove(current);
        else Position.set(positions, current.count(Math.clamp(n, 0, UnitCap.MAX)));
    }

    public void toggle(Position row, boolean on) {
        var current = positions.stream().filter(p -> p.id().equals(row.id())).findFirst().orElse(row);
        if (on) Position.set(positions, current.count(Math.max(1, current.count())));
        else if (current.count(row.count()).equals(row)) positions.remove(current);
        else Position.set(positions, current.count(0));
    }

    public static final String TEMPLATE_PREFIX = "template:";

    public java.util.List<String> templates() { return java.util.List.copyOf(botTemplates); }

    public void selectTemplate(String id, boolean selected) {
        if (selected) botTemplates.add(id);
        else botTemplates.remove(id);
    }

    public java.util.List<String> cards() {
        var out = new java.util.ArrayList<String>();
        // Dev 段没有兵种表：从目录加进来的兵种 Bot 也是一张卡（数量为零的兵种行是兵种表留下的空行，不算）
        for (var p : positions) if (p.aux() == null && !p.leads() && (p.count() > 0 || !p.bot().startsWith("preset:troop:"))) out.add(p.id());
        for (String id : botTemplates) out.add(TEMPLATE_PREFIX + id);
        return out;
    }

    public void setBot(String ref, int n) {
        if (n <= 0) positions.removeIf(p -> p.id().equals(ref));
        else adjust(Position.bot(ref, 0), n);
    }

    public void clearGeneration() {
        positions.clear();
        botTemplates.clear();
        fillScope = -1;
        fillTargets.clear();
    }

    public void copyGenerationFrom(StrikeSettings source) {
        if (source == this) return;
        positions.clear();
        positions.addAll(source.positions);
        botTemplates.clear();
        botTemplates.addAll(source.botTemplates);
        fillScope = source.fillScope;
        fillTargets.clear();
        fillTargets.putAll(source.fillTargets);
    }

    public String shapeName() {
        return StrikeLayouts.SHAPES[shape];
    }

    public void clamp() {
        if (shape < 0 || shape >= StrikeLayouts.SHAPES.length) shape = 1;
        layers = Math.clamp(layers, 1, 8);
        if (placement == Placement.SURFACE) layers = 1;
        if (placement == Placement.MIXED && layers < 2) layers = 2;
        gates = Math.clamp(gates, 1, GateLimits.MAX_TOTAL / layers);
        interval = Math.clamp(interval, 0, 100);
        closeInterval = Math.clamp(closeInterval, 1, 100);
        if (closeOrder == null) closeOrder = CloseOrder.ALL;
        if (density == null) density = Density.NORMAL;
        if (hoverHeight == null) hoverHeight = HoverHeight.STANDARD;
        if (transport == null) transport = Transport.GATE;
        fillScope = Math.clamp(fillScope, -1, FILL_SCOPE_MAX);
        if (deploy == null) deploy = Deploy.BATCH;
        // 珍珠只有单波：投送方式是珍珠时不留着别的节奏
        if (transport == Transport.PEARL && !PEARL_CADENCES.contains(deploy)) deploy = Deploy.SURGE;
        if (!PEARL_CADENCES.contains(pearlDelivery.deploy())) pearlDelivery = new Delivery(Deploy.SURGE, pearlDelivery.wave(), pearlDelivery.gap());
        deployWave = Math.clamp(deployWave, 1, DEPLOY_WAVE_MAX);
        deployGap = Math.clamp(deployGap, DEPLOY_GAP_MIN, DEPLOY_GAP_MAX);
        cannon.clamp();
        tnt.clamp();
    }

    public static StrikeSettings copy(StrikeSettings s) {
        StrikeSettings c = StrikeStore.fromJson(StrikeStore.toJson(s));
        c.clamp();
        return c;
    }

    /** 这种投送用的是哪项能力（ontology §5） */
    public static String transportAbility(Transport transport) {
        return switch (transport) {
            case GATE -> Abilities.NETHER_GATE;
            case PEARL -> Abilities.PEARL_ORBITAL;
            case STEALTH -> Abilities.HORN;
        };
    }
}
