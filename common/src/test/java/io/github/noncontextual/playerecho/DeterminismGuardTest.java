package io.github.noncontextual.playerecho;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 确定性守卫（docs/design/determinism.md §5，docs/ENGINEERING.md「决策代码只遍历有序集合」）：brain/ 下的代码不得遍历键不是值哈希的无序集合
 * （身份哈希的顺序随任何无关改动变）、不得遍历 Set.of / Map.of（每次启动换盐），不得用每次运行不同的来源。确需例外的写进 ALLOW，附理由；
 * ALLOW 里不再命中的条目也算失败（免得例外表比代码活得久）。扫描是语法层的（DeterminismScan），跨类传进来的集合要靠调用点守。
 */
class DeterminismGuardTest {
    static final Path BRAIN = Path.of("common/src/main/java/io/github/noncontextual/playerecho/brain");

    /** 路径（相对 brain/）、种类、明细里要含的片段、理由 */
    record Allow(String file, String kind, String detail, String why) {
        boolean matches(DeterminismScan.Finding f) {
            return f.file().equals(file) && f.kind().equals(kind) && f.detail().contains(detail);
        }
    }

    static final List<Allow> ALLOW = List.of(
            new Allow("perception/SnapshotBuilder.java", "ITER", "st.getEnchantments().keySet()", "anyMatch 只问有没有火焰附魔，与顺序无关"),
            new Allow("mech/WeaponReader.java", "ITER", "getEnchantments().entrySet()", "点燃、弹起取最大的一个，突进只有一种，与顺序无关"),
            new Allow("perception/SnapshotBuilder.java", "ITER", "p.getActiveEffects", "各效果的攻击加成求和，都是整数，与顺序无关"),
            new Allow("control/nav/NavProf.java", "ITER", "LIVE", "剖析：只在 Prof.profile 开着时累加整数计数，不进决策"),
            new Allow("mech/McBlockGrid.java", "ITER", "CELLS.values()", "卸载世界时逐个 clear，与顺序无关"),
            new Allow("control/route/coarse/CoarseRoute.java", "ITER", "WORLDS.values()", "非服务端线程改过方块后逐个整张清，与顺序无关"),
            new Allow("mech/McBlockGrid.java", "ITER", "GEOMETRY.values()", "卸载世界时逐个 clear，与顺序无关"),
            new Allow("mech/McBlockGrid.java", "ITER", "AIR.values()", "整张清时逐个 clear，与顺序无关"),
            new Allow("perception/PlayerIndex.java", "ITER", "GRIDS.values()", "每 tick 逐个 clear 后重建，与顺序无关"),
            new Allow("perception/Visibility.java", "ITER", "FOG", "每名观察者的暗适应各自独立推进：不抽数、不读别人的状态"),
            new Allow("perception/WorldTape.java", "ITER", "TRACKS", "每个被观察实体各记各的一帧；移除条件只看这条记录自己"),
            new Allow("perception/WorldTape.java", "ITER", "threats.values()", "每个世界各自结算自己的名单，实体不跨世界，与顺序无关"),
            new Allow("Brain.java", "SOURCE", "System.nanoTime()", "分段计时，只进剖析表"),
            new Allow("control/nav/JumpSim.java", "SOURCE", "System.nanoTime()", "起跳模拟的耗时计数（性能 GameTest 读），不进决策"),
            new Allow("perception/SoundTape.java", "SOURCE", "System.nanoTime()", "记录声音的耗时计数（snd:tape:record），只在剖析开着时取，不进决策"),
            new Allow("BrainSystem.java", "SOURCE", "System.nanoTime()", "分段计时，只进剖析表与状态画像"),
            new Allow("core/Prof.java", "SOURCE", "System.nanoTime()", "剖析口的分段计时（t0 / lap / lap2），只进剖析表；关着时不读时钟"),
            new Allow("StateProf.java", "SOURCE", "System.", "状态画像的耗时与文件时间戳，不进决策"),
            new Allow("mech/VoidLanding.java", "SOURCE", "System.nanoTime()", "VOID_TIMING 测量（GameTest 读耗时），不进决策"),
            new Allow("control/nav/NavBudget.java", "SOURCE", "System.nanoTime", "F1 墙钟上限：生产默认开（作者 11-13，保 tick），GameTest 与单测默认关（-Dplayerecho.perfSearchCap=false）；开了寻路结果随机器负载变，见 determinism.md §7"),
            new Allow("SkillRegistry.java", "SOURCE", "System.identityHashCode()", "诊断签名字符串（rng@…），不进决策"),
            new Allow("perception/PlayerIndex.java", "SOURCE", "System.identityHashCode()", "MT 预测签名，只与同一进程里自己上一次的签名比"),
            new Allow("skill/idle/ComposeDrive.java", "SOURCE", "System.identityHashCode()", "行军探针的诊断列，不进决策"),
            new Allow("core/GlobalRng.java", "SOURCE", "new Random()", "生产时全局随机源的默认值；GameTest 在 reset 里按测试种子替换"));

    static final Path ROOT = Path.of("common/src/main/java/io/github/noncontextual/playerecho");

    /** R11e 搬迁模块的随机源基线：文件、处数、理由。只看随机（每次运行不同的抽数） */
    record RootRng(String file, int count, String why) {}

    static final List<RootRng> ROOT_RNG = List.of(
            new RootRng("boss/LeaderSkillDriver.java", 1, "TNT 批次种子（2_duplicates.md D-T14，待改种子化）。落点抖动 ×2 随 DEP1206 B2 删掉"),
            new RootRng("boss/CannonRods.java", 1, "竿碎掉的音效音高（从 BossSummons 搬来）"),
            new RootRng("deploy/PearlDeployment.java", 2, "爆炸音效音高，不进决策"));

    static boolean rng(DeterminismScan.Finding f) {
        return f.kind().equals("SOURCE") && f.detail().contains("andom") && !f.detail().contains("randomUUID");
    }

    /** AG1128 R1 / R11e：原根包的玩法随机源逐文件只准减，搬包后沿用原基线。 */
    @Test
    void movedModuleRandomSourcesOnlyShrink() throws Exception {
        Set<String> movedModules = Set.of("army", "boss", "deploy", "input", "kits", "move", "ui", "unit");
        java.util.Map<String, Integer> got = new java.util.TreeMap<>(), want = new java.util.TreeMap<>();
        java.util.Map<String, List<String>> where = new java.util.TreeMap<>();
        for (DeterminismScan.Finding f : DeterminismScan.scan(ROOT, 2)) {
            int slash = f.file().indexOf('/');
            if ((slash < 0 || movedModules.contains(f.file().substring(0, slash))) && rng(f)) {
                got.merge(f.file(), 1, Integer::sum);
                where.computeIfAbsent(f.file(), k -> new ArrayList<>()).add(f.line() + " " + f.detail());
            }
        }
        for (RootRng r : ROOT_RNG) want.put(r.file(), r.count());
        List<String> bad = new ArrayList<>();
        for (var e : got.entrySet())
            if (e.getValue() > want.getOrDefault(e.getKey(), 0)) bad.add("变多 " + e.getKey() + "（" + e.getValue() + " > " + want.getOrDefault(e.getKey(), 0) + "）：" + where.get(e.getKey()));
        for (var e : want.entrySet())
            if (got.getOrDefault(e.getKey(), 0) < e.getValue()) bad.add("ROOT_RNG 过期 " + e.getKey() + "：现在 " + got.getOrDefault(e.getKey(), 0) + " 处，把计数降下来");
        assertTrue(bad.isEmpty(), "原根包模块的随机源（docs/design/determinism.md §4：玩法抽数用种子化的 Rng，原版随机源只给音效 / 粒子）：\n  " + String.join("\n  ", bad));
    }

    @Test
    void scannerFlagsVanillaRandomFieldNotImportsOrMethods() {
        String code = """
                package p;
                import java.util.random.RandomGenerator;
                class A {
                    void f(Level world, Inst inst) {
                        long a = world.random.nextLong();
                        double b = inst.world.random.nextDouble();
                        double c = rng.random();
                    }
                }
                """;
        assertEquals(List.of("5 SOURCE", "6 SOURCE"), DeterminismScan.scanSource("p/A.java", code).stream().map(f -> f.line() + " " + f.kind()).toList());
    }

    @Test
    void brainIteratesOnlyOrderedCollections() throws Exception {
        List<DeterminismScan.Finding> bad = new ArrayList<>();
        for (DeterminismScan.Finding f : DeterminismScan.scan(BRAIN))
            if (ALLOW.stream().noneMatch(a -> a.matches(f))) bad.add(f);
        assertTrue(bad.isEmpty(), "brain/ 的决策代码遍历了顺序不稳的集合或用了每次运行不同的来源（docs/design/determinism.md §5；"
                + "改成 LinkedHashMap / EnumMap / 排序后遍历，或确实与顺序无关时把理由写进 DeterminismGuardTest.ALLOW）：\n  "
                + String.join("\n  ", bad.stream().map(Object::toString).toList()));
    }

    @Test
    void everyAllowEntryStillMatches() throws Exception {
        List<DeterminismScan.Finding> all = DeterminismScan.scan(BRAIN);
        List<Allow> stale = ALLOW.stream().filter(a -> all.stream().noneMatch(a::matches)).toList();
        assertTrue(stale.isEmpty(), "DeterminismGuardTest.ALLOW 里这些条目已经不命中，删掉：" + stale);
    }

    @Test
    void scannerFlagsUnstableIterationAndSources() {
        String code = """
                package p;
                import java.util.*;
                class A {
                    enum E { X, Y }
                    record V(String s, int i) {}
                    record Q(E e) {}
                    static class Ent {}
                    private final Map<Ent, Integer> byEntity = new HashMap<>();
                    private final Map<String, Integer> byName = new HashMap<>();
                    private final Map<E, Integer> byEnum;
                    private final Set<V> values = new HashSet<>();
                    private final Set<Q> enumRecords = new HashSet<>();
                    private final Map<E, Integer> ordered = new EnumMap<>(E.class);
                    private final Set<Ent> linked = new LinkedHashSet<>();
                    private final Set<Ent> ids = Collections.newSetFromMap(new IdentityHashMap<>());
                    A() { byEnum = new HashMap<>(); }
                    void f(List<Ent> l) {
                        for (var e : byEntity.entrySet()) {}
                        for (String k : byName.keySet()) {}
                        byEnum.forEach((k, v) -> {});
                        for (V v : values) {}
                        for (Q q : enumRecords) {}
                        for (var e : ordered.entrySet()) {}
                        for (Ent e : linked) {}
                        ids.contains(null);
                        new ArrayList<>(ids);
                        for (E e : Set.of(E.X, E.Y)) {}
                        for (E e : Set.of(E.X)) {}
                        Set<Ent> s = l.stream().collect(java.util.stream.Collectors.toSet());
                        s.stream().count();
                        new Random();
                        new Random(42);
                        Math.random();
                        UUID.randomUUID();
                        System.identityHashCode(this);
                        java.util.concurrent.ThreadLocalRandom.current();
                        l.parallelStream();
                        getRandom();
                    }
                }
                """;
        List<String> got = DeterminismScan.scanSource("p/A.java", code).stream().map(f -> f.line() + " " + f.kind()).toList();
        assertEquals(List.of("18 ITER", "20 ITER", "22 ITER", "26 ITER", "27 ITER", "30 ITER", "31 SOURCE", "33 SOURCE", "34 SOURCE", "35 SOURCE",
                "36 SOURCE", "37 SOURCE", "38 SOURCE"), got);
    }
}
