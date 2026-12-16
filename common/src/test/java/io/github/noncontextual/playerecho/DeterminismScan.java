package io.github.noncontextual.playerecho;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 确定性静态扫描（docs/design/determinism.md §5）：只解析不编译（javac 语法树，不需要类路径），找两类问题——
 * <ul>
 * <li>{@code ITER}：遍历键 / 元素不是值哈希的无序集合（HashMap / HashSet / IdentityHashMap / WeakHashMap / ConcurrentHashMap / fastutil 开放寻址表 /
 * Collectors.toSet），或遍历 Set.of / Map.of / copyOf（JDK 每次启动换盐）。遍历 = for-each、forEach、stream、iterator、toArray、
 * 复制进 List（new ArrayList(x)、List.copyOf(x)、addAll(x)）、作为 for-each 的 keySet / values / entrySet；只做 get / put / contains / remove 不算。</li>
 * <li>{@code SOURCE}：每次运行不同的来源——ThreadLocalRandom、Math.random、无种子 Random / SplittableRandom、UUID.randomUUID、System.identityHashCode、
 * 墙钟（nanoTime、currentTimeMillis、Instant.now）、并行流、原版的实体 / 世界随机源（getRandom()、Random.create()）。</li>
 * </ul>
 * 值哈希的键：String、装箱数、UUID、BlockPos 等（VALUE_TYPES），以及扫描范围里所有组件都是值类型的 record、自己覆写了 hashCode 的类。
 * 枚举、实体、物品、技能对象、没覆写 hashCode 的类都是身份哈希。语法层面的近似：只认同一文件里按名字能找到的声明；跨类传进来的集合要靠调用点自己守。
 */
public final class DeterminismScan {
    public record Finding(String file, int line, String kind, String detail) {
        @Override
        public String toString() {
            return file + ":" + line + ": " + kind + " " + detail;
        }
    }

    /** -Dscan.decls=true：另报每个键不稳的无序集合声明（DECL，不论遍历与否；只给报告用，守卫不看） */
    static final boolean DECLS = Boolean.getBoolean("scan.decls");
    static final Set<String> UNORDERED = Set.of("HashMap", "HashSet", "IdentityHashMap", "WeakHashMap", "ConcurrentHashMap", "Hashtable");
    static final Pattern FASTUTIL_UNORDERED = Pattern.compile("^(?!.*Linked)\\w*(OpenHash(Map|Set)|OpenCustomHash(Map|Set))$");
    /** fastutil 以基本类型为键的表（Long2IntOpenHashMap、LongOpenHashSet…）：键是值哈希 */
    static final Pattern PRIMITIVE_KEYED = Pattern.compile("^(newSetFromMap\\()?(Long|Int|Short|Byte|Char|Double|Float)(2|OpenHash)");
    static final Set<String> SALTED_FACTORIES = Set.of("of", "copyOf", "ofEntries");
    static final Set<String> VALUE_TYPES = Set.of("String", "Integer", "Long", "Short", "Byte", "Character", "Boolean", "Double", "Float",
            "UUID", "BlockPos", "Vec3", "Vec3i", "ChunkPos", "SectionPos", "Identifier", "BigInteger", "BigDecimal", "Instant", "Duration",
            "LocalDate", "Path", "int", "long");
    /** 遍历 x 的方法（x.m(…)） */
    static final Set<String> ITER_METHODS = Set.of("forEach", "stream", "parallelStream", "iterator", "spliterator", "toArray");
    /** 视图方法：x.keySet() 等再遍历 */
    static final Set<String> VIEWS = Set.of("keySet", "values", "entrySet", "keys", "int2ObjectEntrySet", "object2IntEntrySet", "reference2ObjectEntrySet");
    /** 把 x 的顺序复制进有序容器：List.copyOf(x)、new ArrayList(x)、y.addAll(x) */
    static final Set<String> COPY_INTO = Set.of("ArrayList", "LinkedList", "ArrayDeque", "LinkedHashSet", "LinkedHashMap");
    /** 原版里按身份哈希排列的表：遍历它们的返回值同样不稳 */
    static final Set<String> UNORDERED_GETTERS = Set.of("getActiveEffects", "getActiveEffectsMap", "getEnchantments", "getEnchantmentsForCrafting");

    private final Map<String, Boolean> valueTypes = new HashMap<>();
    private final Set<String> enums = new HashSet<>();
    private final Map<String, List<String>> records = new HashMap<>();
    private final Set<String> hashCodeOverrides = new HashSet<>();

    /** 扫描 root 下所有 .java；rel 用于报告里的路径前缀（相对 root） */
    public static List<Finding> scan(Path root) throws IOException {
        return scan(root, Integer.MAX_VALUE);
    }

    /** depth = 1：只扫 root 这一层的文件（根包，不进子包） */
    public static List<Finding> scan(Path root, int depth) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.walk(root, depth)) {
            files = s.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
        List<JavaFileObject> objs = new ArrayList<>();
        for (Path p : files) objs.add(source(root.relativize(p).toString().replace('\\', '/'), Files.readString(p, StandardCharsets.UTF_8)));
        return new DeterminismScan().run(objs);
    }

    /** 单测用：直接扫一段源码 */
    public static List<Finding> scanSource(String name, String code) {
        return new DeterminismScan().run(List.of(source(name, code)));
    }

    private static JavaFileObject source(String name, String code) {
        return new SimpleJavaFileObject(URI.create("string:///" + name), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };
    }

    private List<Finding> run(List<JavaFileObject> objs) {
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler();
        if (jc == null) throw new IllegalStateException("DeterminismScan needs a JDK (javac), not a JRE");
        StandardJavaFileManager fm = jc.getStandardFileManager(null, null, StandardCharsets.UTF_8);
        JavacTask task = (JavacTask) jc.getTask(null, fm, d -> {}, List.of("-proc:none"), null, objs);
        List<CompilationUnitTree> units = new ArrayList<>();
        try {
            for (CompilationUnitTree u : task.parse()) units.add(u);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        SourcePositions pos = Trees.instance(task).getSourcePositions();
        for (CompilationUnitTree u : units) new TypeIndex().scan(u, null);
        List<Finding> out = new ArrayList<>();
        for (CompilationUnitTree u : units) {
            String file = u.getSourceFile().toUri().getPath().replaceFirst("^/", "");
            new Checker(u, pos, file, out).scan(u, null);
        }
        out.sort((a, b) -> a.file.equals(b.file) ? Integer.compare(a.line, b.line) : a.file.compareTo(b.file));
        return out;
    }

    // ---------------- 类型索引：枚举、record 组件、覆写 hashCode 的类 ----------------

    private final class TypeIndex extends TreeScanner<Void, Void> {
        @Override
        public Void visitClass(ClassTree c, Void v) {
            String name = c.getSimpleName().toString();
            switch (c.getKind()) {
                case ENUM -> enums.add(name);
                case RECORD -> {
                    List<String> comps = new ArrayList<>();
                    for (Tree m : c.getMembers())
                        if (m instanceof VariableTree vt && !vt.getModifiers().getFlags().contains(javax.lang.model.element.Modifier.STATIC))
                            comps.add(vt.getType().toString());
                    records.put(name, comps);
                }
                default -> {
                }
            }
            for (Tree m : c.getMembers())
                if (m instanceof MethodTree mt && mt.getName().contentEquals("hashCode") && mt.getParameters().isEmpty()) hashCodeOverrides.add(name);
            return super.visitClass(c, v);
        }
    }

    /** 键类型（源码里的类型文本）是不是值哈希 */
    boolean valueType(String type) {
        String t = type.replaceAll("@\\w+(\\([^)]*\\))?\\s*", "").trim();
        int lt = t.indexOf('<');
        String raw = lt < 0 ? t : t.substring(0, lt);
        raw = raw.substring(raw.lastIndexOf('.') + 1);
        if (raw.equals("List") || raw.equals("Pair")) {
            if (lt < 0) return false;
            for (String a : splitArgs(t.substring(lt + 1, t.lastIndexOf('>')))) if (!valueType(a)) return false;
            return true;
        }
        if (VALUE_TYPES.contains(raw) || hashCodeOverrides.contains(raw)) return true;
        if (enums.contains(raw)) return false;
        Boolean known = valueTypes.get(raw);
        if (known != null) return known;
        List<String> comps = records.get(raw);
        if (comps == null) return false;
        valueTypes.put(raw, false);
        boolean all = true;
        for (String c : comps) all &= valueType(c);
        valueTypes.put(raw, all);
        return all;
    }

    static List<String> splitArgs(String s) {
        List<String> out = new ArrayList<>();
        int depth = 0, from = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '<') depth++;
            else if (ch == '>') depth--;
            else if (ch == ',' && depth == 0) {
                out.add(s.substring(from, i).trim());
                from = i + 1;
            }
        }
        if (from < s.length()) out.add(s.substring(from).trim());
        return out;
    }

    // ---------------- 检查 ----------------

    /** 一个已知是无序集合的变量：键类型（null = 不知道）、种类说明、是否 Set.of 一类（换盐） */
    private record Coll(String key, String kind, boolean salted) {}

    private final class Checker extends TreeScanner<Void, Void> {
        final CompilationUnitTree unit;
        final SourcePositions pos;
        final String file;
        final List<Finding> out;
        /** 字段：整个文件按名字（同名字段按最后一个，语法层近似） */
        final Map<String, Coll> fields = new HashMap<>();
        final Map<String, Tree> fieldTypes = new HashMap<>();
        final Deque<Map<String, Coll>> locals = new ArrayDeque<>();
        final Set<Tree> reported = new HashSet<>();
        /** 方法调用的 x.m 部分（x.random() 是方法，不是字段） */
        final Set<Tree> calls = new HashSet<>();

        Checker(CompilationUnitTree unit, SourcePositions pos, String file, List<Finding> out) {
            this.unit = unit;
            this.pos = pos;
            this.file = file;
            this.out = out;
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitClass(ClassTree c, Void v) {
                    for (Tree m : c.getMembers())
                        if (m instanceof VariableTree vt) {
                            Coll k = classify(vt.getType(), vt.getInitializer());
                            if (k != null) fields.put(vt.getName().toString(), k);
                            if (k != null && DECLS && unstable(k)) report(vt, "DECL", vt.getName() + " " + k.kind + "<" + k.key + ">");
                        }
                    for (Tree m : c.getMembers())
                        if (m instanceof VariableTree vt) fieldTypes.put(vt.getName().toString(), vt.getType());
                    return super.visitClass(c, v);
                }

                /** 声明成接口类型、在构造器 / 方法里才 new 的字段：x = new HashMap<>() / this.x = … */
                @Override
                public Void visitAssignment(AssignmentTree a, Void v) {
                    String name = a.getVariable() instanceof IdentifierTree id ? id.getName().toString()
                            : a.getVariable() instanceof MemberSelectTree ms && ms.getExpression().toString().equals("this") ? ms.getIdentifier().toString() : null;
                    if (name != null && fieldTypes.containsKey(name) && !fields.containsKey(name)) {
                        Coll k = classify(fieldTypes.get(name), a.getExpression());
                        if (k != null) {
                            fields.put(name, k);
                            if (DECLS && unstable(k)) report(a, "DECL", name + " " + k.kind + "<" + k.key + ">");
                        }
                    }
                    return super.visitAssignment(a, v);
                }
            }.scan(unit, null);
        }

        int line(Tree t) {
            return (int) unit.getLineMap().getLineNumber(pos.getStartPosition(unit, t));
        }

        void report(Tree t, String kind, String detail) {
            if (reported.add(t)) out.add(new Finding(file, line(t), kind, detail));
        }

        @Override
        public Void visitMethod(MethodTree m, Void v) {
            locals.push(new HashMap<>());
            try {
                return super.visitMethod(m, v);
            } finally {
                locals.pop();
            }
        }

        @Override
        public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
            locals.push(new HashMap<>());
            try {
                return super.visitLambdaExpression(l, v);
            } finally {
                locals.pop();
            }
        }

        @Override
        public Void visitVariable(VariableTree vt, Void v) {
            if (!locals.isEmpty()) {
                Coll k = classify(vt.getType(), vt.getInitializer());
                if (k != null) locals.peek().put(vt.getName().toString(), k);
                else locals.peek().remove(vt.getName().toString());
                if (k != null && DECLS && unstable(k)) report(vt, "DECL", vt.getName() + " " + k.kind + "<" + k.key + ">");
            }
            return super.visitVariable(vt, v);
        }

        Coll lookup(String name) {
            for (Map<String, Coll> m : locals) if (m.containsKey(name)) return m.get(name);
            return fields.get(name);
        }

        /** 表达式本身是一个无序集合（变量、this.x、视图 x.keySet()、内联 Set.of / new HashSet / collect(toSet())）时返回它 */
        Coll collOf(ExpressionTree e) {
            if (e instanceof IdentifierTree id) return lookup(id.getName().toString());
            if (e instanceof MemberSelectTree ms && ms.getExpression() instanceof IdentifierTree q && q.getName().contentEquals("this"))
                return fields.get(ms.getIdentifier().toString());
            if (e instanceof MethodInvocationTree mi && mi.getMethodSelect() instanceof MemberSelectTree ms) {
                String m = ms.getIdentifier().toString();
                if (VIEWS.contains(m) && mi.getArguments().isEmpty()) return collOf(ms.getExpression());
                if (UNORDERED_GETTERS.contains(m) && mi.getArguments().isEmpty()) return new Coll(null, "vanilla " + m + "()", false);
            }
            return classify(null, e);
        }

        /** 声明类型 / 初始化表达式 → 无序集合说明；有序或不是集合返回 null */
        Coll classify(Tree type, ExpressionTree init) {
            String declKey = keyOf(type);
            if (init instanceof NewClassTree nc) {
                String raw = rawName(nc.getIdentifier());
                if (UNORDERED.contains(raw) || FASTUTIL_UNORDERED.matcher(raw).matches()) {
                    String k = declKey != null ? declKey : keyOf(nc.getIdentifier());
                    return new Coll(k, raw, false);
                }
                return null;
            }
            if (init instanceof MethodInvocationTree mi && mi.getMethodSelect() instanceof MemberSelectTree ms) {
                String m = ms.getIdentifier().toString(), recv = ms.getExpression().toString();
                if ((recv.endsWith("Set") || recv.endsWith("Map")) && !recv.contains("(") && SALTED_FACTORIES.contains(m)
                        && (recv.equals("Set") || recv.equals("Map") || recv.equals("java.util.Set") || recv.equals("java.util.Map"))) {
                    // 0 / 1 / 2 个元素的 Set.of 顺序不随盐变；元素数从参数看（copyOf 不知道，按换盐算）
                    if (m.equals("of") && mi.getArguments().size() <= (recv.endsWith("Map") ? 2 : 1)) return null;
                    return new Coll(declKey, recv + "." + m, true);
                }
                if (m.equals("newSetFromMap") && !mi.getArguments().isEmpty()) {
                    Coll inner = classify(null, mi.getArguments().get(0));
                    return inner == null ? null : new Coll(declKey != null ? declKey : inner.key, "newSetFromMap(" + inner.kind + ")", inner.salted);
                }
                if (m.equals("newKeySet") && recv.endsWith("ConcurrentHashMap")) return new Coll(declKey, "ConcurrentHashMap.newKeySet", false);
                if (m.equals("collect") && mi.getArguments().size() == 1) {
                    String c = mi.getArguments().get(0).toString();
                    if (c.matches("(java\\.util\\.stream\\.)?Collectors\\.(toSet|toMap|groupingBy|toUnmodifiableSet|toUnmodifiableMap)\\(.*"))
                        return new Coll(declKey, c.replaceAll("\\(.*", "()"), c.contains("Unmodifiable"));
                }
            }
            if (type != null) {
                String raw = rawName(type);
                if (UNORDERED.contains(raw) || FASTUTIL_UNORDERED.matcher(raw).matches()) return new Coll(declKey, raw, false);
            }
            return null;
        }

        String rawName(Tree t) {
            if (t instanceof ParameterizedTypeTree pt) t = pt.getType();
            String s = t.toString();
            return s.substring(s.lastIndexOf('.') + 1);
        }

        String keyOf(Tree t) {
            if (t instanceof ParameterizedTypeTree pt && !pt.getTypeArguments().isEmpty()) return pt.getTypeArguments().get(0).toString();
            return null;
        }

        /** c 的遍历顺序会不会每次不同 */
        boolean unstable(Coll c) {
            if (c.salted) return true;
            if (c.key == null) return !PRIMITIVE_KEYED.matcher(c.kind).find();
            return !valueType(c.key);
        }

        void iterated(Tree at, Coll c, String how) {
            if (unstable(c)) report(at, "ITER", how + " over " + c.kind + (c.key == null ? "" : "<" + c.key + ">") + (c.salted ? " (salted per JVM start)" : ""));
        }

        @Override
        public Void visitEnhancedForLoop(EnhancedForLoopTree f, Void v) {
            Coll c = collOf(f.getExpression());
            if (c != null) iterated(f.getExpression(), c, "for-each " + f.getExpression());
            return super.visitEnhancedForLoop(f, v);
        }

        @Override
        public Void visitNewClass(NewClassTree nc, Void v) {
            String raw = rawName(nc.getIdentifier());
            if (raw.equals("Random") || raw.equals("SplittableRandom")) {
                if (nc.getArguments().isEmpty()) report(nc, "SOURCE", "new " + raw + "() without seed");
            } else if (COPY_INTO.contains(raw) && nc.getArguments().size() == 1) {
                Coll c = collOf(nc.getArguments().get(0));
                if (c != null) iterated(nc, c, "copy into " + raw + "(" + nc.getArguments().get(0) + ")");
            }
            return super.visitNewClass(nc, v);
        }

        /** 方法引用形式的来源：System::nanoTime、Math::random、UUID::randomUUID… */
        @Override
        public Void visitMemberReference(MemberReferenceTree mr, Void v) {
            String call = mr.getQualifierExpression() + "." + mr.getName();
            if (call.equals("System.nanoTime") || call.equals("System.currentTimeMillis") || call.equals("Math.random") || call.endsWith("UUID.randomUUID")
                    || call.equals("System.identityHashCode"))
                report(mr, "SOURCE", call + " (method reference)");
            return super.visitMemberReference(mr, v);
        }

        /** import 里的 java.util.random 不是字段 */
        @Override
        public Void visitImport(ImportTree it, Void v) {
            return null;
        }

        /** 原版的世界 / 实体随机源字段：level.random、world.random（AG1128 R1；BossSummons 拿它定 TNT 批次种子与落点抖动） */
        @Override
        public Void visitMemberSelect(MemberSelectTree ms, Void v) {
            if (ms.getIdentifier().contentEquals("random") && !calls.contains(ms)) report(ms, "SOURCE", "vanilla random " + ms + " field");
            return super.visitMemberSelect(ms, v);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree mi, Void v) {
            if (mi.getMethodSelect() instanceof MemberSelectTree sel) calls.add(sel);
            if (mi.getMethodSelect() instanceof IdentifierTree id && id.getName().contentEquals("getRandom") && mi.getArguments().isEmpty())
                report(mi, "SOURCE", "vanilla random getRandom()");
            if (mi.getMethodSelect() instanceof MemberSelectTree ms) {
                String m = ms.getIdentifier().toString(), recv = ms.getExpression().toString();
                String call = recv + "." + m;
                if (call.endsWith("ThreadLocalRandom.current") || call.equals("Math.random") || call.endsWith("UUID.randomUUID")
                        || call.equals("System.identityHashCode") || call.equals("System.nanoTime") || call.equals("System.currentTimeMillis")
                        || call.endsWith("Instant.now") || call.endsWith("LocalDateTime.now"))
                    report(mi, "SOURCE", call + "()");
                if (m.equals("parallelStream") || m.equals("parallel") && mi.getArguments().isEmpty()) report(mi, "SOURCE", "parallel stream ." + m + "()");
                // 原版的实体 / 世界随机源按 nanoTime 起种、被原版各处消耗
                if (m.equals("getRandom") && mi.getArguments().isEmpty() || call.equals("Random.create") && mi.getArguments().isEmpty())
                    report(mi, "SOURCE", "vanilla random " + call + "()");
                if (ITER_METHODS.contains(m)) {
                    Coll c = collOf(ms.getExpression());
                    if (c != null) iterated(mi, c, "." + m + "() on " + recv);
                }
                if ((m.equals("addAll") || call.endsWith("List.copyOf")) && mi.getArguments().size() == 1) {
                    Coll c = collOf(mi.getArguments().get(0));
                    if (c != null) iterated(mi, c, call + "(" + mi.getArguments().get(0) + ")");
                }
            }
            return super.visitMethodInvocation(mi, v);
        }
    }

    /** 命令行：扫描给定目录（默认 common/src/main/java），每行一条 */
    public static void main(String[] args) throws IOException {
        Path root = Path.of(args.length > 0 ? args[0] : "common/src/main/java");
        for (Finding f : scan(root)) System.out.println(f);
    }
}
