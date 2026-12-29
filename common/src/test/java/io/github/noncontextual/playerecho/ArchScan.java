package io.github.noncontextual.playerecho;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * O11 模块合同（docs/design/movement_fit_o11.md §2.7 / §2.8）的源码扫描：语法层（正则，注释与字符串内容先抹掉、行号不变），
 * 每条规则给出 (文件, 行, 片段)。守卫在 ArchitectureGuardTest；量出来的现状与理由见 docs/research/arch_audit_1120.md。
 * {@link #main} 打印各规则逐文件计数（审计报告用，不进测试）。
 */
public final class ArchScan {
    static final Path MAIN = Path.of("common/src/main/java/io/github/noncontextual/playerecho");

    static final Path FABRIC_MAIN = Path.of("fabric/src/main/java/io/github/noncontextual/playerecho");

    /** 一个源文件：rel = 相对 io/github/noncontextual/playerecho/ 的路径（brain/control/route/Goals.java）；code = 抹掉注释与字符串内容后的行 */
    public record Src(String rel, List<String> code) {
        String name() {
            return rel.substring(rel.lastIndexOf('/') + 1);
        }

        String cls() {
            return name().substring(0, name().length() - 5);
        }

        boolean under(String dir) {
            return rel.startsWith(dir);
        }

        boolean gameplayHost() {
            return root() || under("input/") || under("kits/") || under("ui/") || under("boss/") || under("army/") || under("deploy/") || under("unit/") || under("move/");
        }

        boolean root() {
            return rel.indexOf('/') < 0;
        }
    }

    public record Hit(String rule, String file, int line, String text) {
        @Override
        public String toString() {
            return file + ":" + line + ": " + text;
        }
    }

    // ---------------- 范围 ----------------

    /** 根包里属于移动（选路 / 跟路 / 执行 / 非步行手段 / 占位）的宿主类 */
    static final Set<String> MOVE_HOSTS = Set.of("Navigator", "PlanState", "NavService", "PlainNav", "StepExecutor", "QueueGate", "LedgeGuard",
            "SwimControl", "GaitControl", "BridgeQueue", "BridgeRun", "ClimbSlots", "ColumnClimb", "PillarClaims", "ExitClaims", "AllyBlocks",
            "SharedRouting", "SideRoute", "TrailFollow", "RelayFollow", "RoadWork", "Unstick", "WaterExitTakeover", "PortalFollow", "ElytraNet", "PearlCrossing",
            "FlightRoutes", "GlideCall", "LeaderTrails", "LeaderStands", "LeaderDeck", "DescendHandoff", "LiftProbe", "NetLandingSites",
            "SoldierHost", "InputHazard", "InputGuard");
    static final Set<String> MOVE_SKILLS = Set.of("FollowLift", "TravelPearl", "TravelLunge", "TravelGlide", "FlightContinuation");

    /** 移动代码：brain/control/**、brain/skill/mobility/**、锤兵赶路技能、根包移动宿主 */
    static boolean movement(Src s) {
        return s.under("brain/control/") || s.under("brain/skill/mobility/") || s.under("brain/skill/mace/") && MOVE_SKILLS.contains(s.cls())
                || s.gameplayHost() && MOVE_HOSTS.contains(s.cls());
    }

    // ---------------- 读源码 ----------------

    public static List<Src> load() throws IOException {
        return texts().entrySet().stream().map(entry -> of(entry.getKey(), entry.getValue())).toList();
    }

    public static Src of(String rel, String text) {
        return new Src(rel, strip(text));
    }

    /** 抹掉块注释、行注释、字符串与文本块内容（引号留着），换行保留，行号不变 */
    static List<String> strip(String t) {
        return List.of(strip(t, false, null).split("\n", -1));
    }

    /**
     * 同一个词法：抹掉注释（keepStrings = true 时字符串原样留着，用来读 -D 键）；comments 不为 null 时把每行的注释原文收进去（行号 → 文本，C7 棘轮用）
     */
    static String strip(String t, boolean keepStrings, Map<Integer, StringBuilder> comments) {
        StringBuilder b = new StringBuilder(t.length());
        int n = t.length(), line = 1;
        for (int i = 0; i < n; ) {
            char c = t.charAt(i);
            if (c == '/' && i + 1 < n && t.charAt(i + 1) == '*') {
                int e = t.indexOf("*/", i + 2);
                e = e < 0 ? n : e + 2;
                for (int k = i; k < e; k++) {
                    if (t.charAt(k) == '\n') {
                        b.append('\n');
                        line++;
                    } else if (comments != null) comments.computeIfAbsent(line, x -> new StringBuilder()).append(t.charAt(k));
                }
                i = e;
            } else if (c == '/' && i + 1 < n && t.charAt(i + 1) == '/') {
                int e = i;
                while (e < n && t.charAt(e) != '\n') e++;
                if (comments != null) comments.computeIfAbsent(line, x -> new StringBuilder()).append(t, i, e);
                i = e;
            } else if (c == '"' && t.startsWith("\"\"\"", i)) {
                int e = t.indexOf("\"\"\"", i + 3);
                e = e < 0 ? n : e + 3;
                if (keepStrings) b.append(t, i, e);
                else {
                    b.append("\"\"");
                    for (int k = i; k < e; k++) if (t.charAt(k) == '\n') b.append('\n');
                }
                for (int k = i; k < e; k++) if (t.charAt(k) == '\n') line++;
                i = e;
            } else if (c == '"' || c == '\'') {
                int k = i + 1;
                while (k < n && t.charAt(k) != c && t.charAt(k) != '\n') k += t.charAt(k) == '\\' ? 2 : 1;
                if (keepStrings) b.append(t, i, Math.min(n, k + 1));
                else b.append(c).append(c);
                if (k < n && t.charAt(k) == '\n') line++;
                i = Math.min(n, k + 1);
            } else {
                if (c == '\n') line++;
                b.append(c);
                i++;
            }
        }
        return b.toString();
    }

    // ---------------- 通用：按正则逐行找 ----------------

    static List<Hit> grep(String rule, List<Src> srcs, Predicate<Src> scope, Pattern p) {
        List<Hit> out = new ArrayList<>();
        for (Src s : srcs) {
            if (!scope.test(s)) continue;
            for (int i = 0; i < s.code().size(); i++) {
                Matcher m = p.matcher(s.code().get(i));
                while (m.find()) out.add(new Hit(rule, s.rel(), i + 1, m.group().trim()));
            }
        }
        return out;
    }

    static List<Hit> grepAcrossLines(String rule, List<Src> srcs, Predicate<Src> scope, Pattern pattern) {
        List<Hit> out = new ArrayList<>();
        for (Src s : srcs) {
            if (!scope.test(s)) continue;
            String code = String.join("\n", s.code());
            Matcher match = pattern.matcher(code);
            while (match.find()) out.add(new Hit(rule, s.rel(), lineOf(code, match.start()), match.group().strip()));
        }
        return out;
    }

    static Predicate<Src> all() {
        return s -> true;
    }

    static Predicate<Src> not(String... names) {
        Set<String> skip = Set.of(names);
        return s -> !skip.contains(s.rel());
    }

    // ---------------- M5 执行仲裁 ----------------

    static final Pattern BOT_VAR = Pattern.compile("\\bBotInput\\s+([a-z]\\w*)\\s*[=;,)]");
    static final Pattern BOT_VAR_INFER = Pattern.compile("\\bvar\\s+([a-z]\\w*)\\s*=\\s*BotInput\\s*\\.\\s*(?:of|active)\\(");

    /** 文件里声明成 BotInput 的变量名（参数、局部变量、var x = BotInput.of(..)） */
    static Set<String> botVars(Src s) {
        Set<String> names = new TreeSet<>();
        for (String l : s.code()) {
            Matcher m = BOT_VAR.matcher(l);
            while (m.find()) names.add(m.group(1));
            m = BOT_VAR_INFER.matcher(l);
            while (m.find()) names.add(m.group(1));
        }
        return names;
    }

    /** 给 BotInput 的这些字段直接赋值（按类型认接收者，不按变量名猜） */
    static List<Hit> botFieldWrites(String rule, List<Src> srcs, Predicate<Src> scope, String fields) {
        List<Hit> out = new ArrayList<>();
        Pattern of = Pattern.compile("BotInput\\s*\\.\\s*(?:of|active)\\([^()]*\\)\\s*\\.\\s*(?:" + fields + ")\\s*[|&+\\-]?=(?!=)");
        for (Src s : srcs) {
            if (!scope.test(s)) continue;
            Set<String> vars = botVars(s);
            List<Pattern> ps = new ArrayList<>(List.of(of));
            if (!vars.isEmpty())
                ps.add(Pattern.compile("(?<![\\w.])(?:" + String.join("|", vars) + ")\\s*\\.\\s*(?:" + fields + ")\\s*[|&+\\-]?=(?!=)"));
            for (int i = 0; i < s.code().size(); i++)
                for (Pattern p : ps) {
                    Matcher m = p.matcher(s.code().get(i));
                    while (m.find()) out.add(new Hit(rule, s.rel(), i + 1, m.group().trim()));
                }
        }
        return out;
    }

    static final String KEYS = "jump|sprint|sneak";
    static final String LOOK = "look|yaw|pitch|wantYaw";
    static final String HOTBAR = "select|swap|slotLock";
    static final String USE = "useHeld|drawSlot|drawItem|drawFire";
    static final String MOVE = "forward|strafe";
    static final Pattern MC_DIRECT = Pattern.compile("\\.\\s*(?:setYRot|setXRot|setYHeadRot|setYBodyRot|setSelectedSlot|releaseUsingItem|startUsingItem)\\(|\\.\\s*swing\\(\\s*(?:InteractionHand\\s*\\.|\\w*[Hh]and\\b)"
            + "|gameMode\\s*\\.\\s*(?:useItem|useItemOn|startDestroyBlock|handleBlockBreakAction|destroyBlock)\\(");
    static final Pattern BOT_CHANNEL_CALLS = Pattern.compile("\\b(?:BotInput|Mouse|InputTick)\\s*\\.\\s*(?:face|look|hold|attack|airSwing|attackHolding|use|holdUse|holdIdleShield"
            + "|stopUsing|useOnBlock|openBlock|holdAttack|click|swing|selectSlot|walkTo|steer|dropSelected)\\(");

    static final String BOT = "input/BotInput.java", WRITER = "input/InputWriter.java";
    /** 输入层自己：每 tick 执行按键、准星、左右键 */
    static final String TICK = "input/InputTick.java", SIGHT = "input/Sight.java", MOUSE = "input/Mouse.java";

    public static List<Hit> m5Keys(List<Src> s) {
        return botFieldWrites("M5.keys", s, not(BOT, TICK), KEYS);
    }

    public static List<Hit> m5Look(List<Src> s) {
        return botFieldWrites("M5.look", s, not(BOT, WRITER, TICK), LOOK);
    }

    public static List<Hit> m5Hotbar(List<Src> s) {
        return botFieldWrites("M5.hotbar", s, not(BOT, WRITER, TICK), HOTBAR);
    }

    public static List<Hit> m5Use(List<Src> s) {
        return botFieldWrites("M5.use", s, not(BOT, WRITER, TICK, MOUSE), USE);
    }

    public static List<Hit> m5Move(List<Src> s) {
        return botFieldWrites("M5.move", s, not(BOT, WRITER, TICK), MOVE);
    }

    public static List<Hit> m5Mc(List<Src> s) {
        return grep("M5.mc", s, not(BOT, TICK, SIGHT, MOUSE), MC_DIRECT);
    }

    public static List<Hit> m5Calls(List<Src> s) {
        return grep("M5.calls", s, not(BOT, WRITER, TICK), BOT_CHANNEL_CALLS);
    }

    // ---------------- M0 移动意图 / M8 目标 ----------------

    static final Pattern ADOPT = Pattern.compile("(?<!NavProf)\\.\\s*adopt(?:Fresh)?\\(");
    static final Pattern DROP = Pattern.compile("\\.\\s*invalidate\\(\\s*(?:PlanState\\s*\\.\\s*)?Reason\\s*\\.");
    static final Pattern CALLER_REPLAN = Pattern.compile("\\bnav(?:\\(\\))?\\s*\\.\\s*(?:disengage|retryFollow|retarget)\\(");
    static final Pattern MEANS_SWITCH = Pattern.compile("\\.\\s*lift\\s*\\.\\s*wanted\\s*=(?!=)|\\b[fF]lightDraw\\s*\\.\\s*choose\\(|\\bBridgeFlight\\s*\\.\\s*(?:requested|overBridge)\\("
            + "|\\bPearlCrossing\\s*\\.\\s*destination\\(|\\.\\s*descendWanted\\(");
    static final Pattern MOVE_TO = Pattern.compile("\\.\\s*moveTo\\(");
    static final Pattern GOAL_BYPASS = Pattern.compile("\\.\\s*(?:fixedConstructionGoal|prepareFlight)\\(");

    public static List<Hit> m0Adopt(List<Src> s) {
        return grep("M0.adopt", s, x -> x.gameplayHost() && !x.rel().equals("move/PlanState.java"), ADOPT);
    }

    public static List<Hit> m0Drop(List<Src> s) {
        return grep("M0.drop", s, not("move/PlanState.java"), DROP);
    }

    public static List<Hit> m0CallerReplan(List<Src> s) {
        return grep("M0.callerReplan", s, not("move/Navigator.java"), CALLER_REPLAN);
    }

    public static List<Hit> m0MeansSwitch(List<Src> s) {
        return grep("M0.meansSwitch", s, not("move/Navigator.java"), MEANS_SWITCH);
    }

    public static List<Hit> m8MoveTo(List<Src> s) {
        return grep("M8.moveTo", s, all(), MOVE_TO);
    }

    public static List<Hit> m8GoalBypass(List<Src> s) {
        return grep("M8.goalBypass", s, not("move/Navigator.java"), GOAL_BYPASS);
    }

    static final Pattern GOAL_TYPE = Pattern.compile("\\b(?:record|class|interface)\\s+Goal\\b");

    /** 另立的「终点」类型（与 Goals.Goal 并行的第二种终点） */
    public static List<Hit> m8GoalTypes(List<Src> s) {
        return grep("M8.goalTypes", s, not("brain/control/route/Goals.java"), GOAL_TYPE);
    }

    static final Pattern LANDING =Pattern.compile("\\b(?:landing\\w*|Landing\\w*|land(?:At|Cell|Spot)|dropCell|destination)\\b");
    static final Pattern TRAVEL_MEANS = Pattern.compile("\\b(?:\\w*[Gg]lid\\w*|\\w*[Pp]earl\\w*|\\w*[Ee]lytra\\w*|\\w*[Rr]ocket\\w*|WIND\\w*|wind\\w*|\\w*[Bb]ucket\\w*|\\w*FallFlying\\w*)\\b");

    /** 自己挑落点 / 终点、再用非步行手段去的类：同一文件既算落点又用滑翔 / 珍珠 / 鞘翅 / 烟花 / 风弹 / 水桶（每文件记 1） */
    public static List<Hit> m8OwnDestination(List<Src> srcs) {
        List<Hit> out = new ArrayList<>();
        for (Src s : srcs) {
            if (!(s.under("brain/skill/") || s.gameplayHost())) continue;
            int land = -1;
            boolean means = false;
            for (int i = 0; i < s.code().size(); i++) {
                String l = s.code().get(i);
                if (land < 0 && LANDING.matcher(l).find()) land = i;
                if (!means && TRAVEL_MEANS.matcher(l).find()) means = true;
            }
            if (land >= 0 && means) out.add(new Hit("M8.ownDestination", s.rel(), land + 1, s.code().get(land).trim()));
        }
        return out;
    }

    // ---------------- M7 预约 ----------------

    static final Pattern CLAIM_TABLE_FIELD = Pattern.compile("\\bstatic\\b[^=;(]*\\b(?:(?:\\w*Map|\\w*Set)\\s*<[^=;]*>\\s+(?i:(\\w*claims?|\\w*bans?|exits|by|occupancy|\\w*slots|landings?|reserv\\w*|taken))"
            + "|(?:ClimbSlotTable|ExitClaimTable|AllyBlockTable|Occupancy|LocalOccupancy)\\s+\\w+)\\s*[=;]");
    static final Pattern NEW_TABLE = Pattern.compile("\\bnew\\s+(?:ClimbSlotTable|ExitClaimTable|AllyBlockTable|LocalOccupancy|Goals\\s*\\.\\s*LocalOccupancy)\\s*\\(");

    /** 占位 / 排队 / 认领状态不在 Reservations 里的表（静态表声明，或在 Reservations 之外 new 出来的占位表） */
    public static List<Hit> m7Tables(List<Src> srcs) {
        Predicate<Src> scope = s -> (s.gameplayHost() || s.under("brain/control/") || s.under("brain/skill/")) && !s.rel().equals("brain/control/route/Reservations.java");
        List<Hit> out = new ArrayList<>();
        List<Hit> found = new ArrayList<>(grep("M7.tables", srcs, scope, CLAIM_TABLE_FIELD));
        found.addAll(grep("M7.tables", srcs, scope, NEW_TABLE));
        for (Hit h : found) {
            // 别名：表本身从 Reservations.get() 取（ClimbSlots.TABLE 这类）不算另记
            String line = srcs.stream().filter(s -> s.rel().equals(h.file())).findFirst().orElseThrow().code().get(h.line() - 1);
            if (!line.contains("Reservations") && out.stream().noneMatch(o -> o.file().equals(h.file()) && o.line() == h.line())) out.add(h);
        }
        return out;
    }

    // ---------------- R4 一个语义一个实现（AG1128 R4） ----------------

    static final Pattern ALLIED = Pattern.compile("\\.isAlliedTo\\s*\\(");
    /** 敌我：记分板 isAlliedTo 只在 Relations（关系入口）、TeamCache（它的缓存）与 Visibility（队伍对队伍的原版隐身规则） */
    static final Set<String> ALLIED_HOME = Set.of("army/Relations.java", "world/TeamCache.java", "brain/perception/Visibility.java");

    public static List<Hit> r4Allied(List<Src> s) {
        var outside = (Predicate<Src>) x -> !ALLIED_HOME.contains(x.rel());
        var hits = grep("R4.allied", s, outside, ALLIED);
        hits.addAll(grepAcrossLines("R4.allied", s, outside, TEAM_COMPARE));
        return hits;
    }

    static final Set<String> REL_GUARDED = Set.of("boss/BossSummons.java", "boss/LeaderSkillDriver.java", "boss/HandRecipes.java", "boss/AutoSkills.java", "unit/MaceKit.java");
    static final Pattern REL_DIRECT = Pattern.compile("\\bTeamCache\\s*\\.\\s*teammate\\s*\\(|\\.\\s*hostileTo\\s*\\(");

    public static List<Hit> relEnemyDirect(List<Src> s) {
        return grep("REL.enemy", s, x -> REL_GUARDED.contains(x.rel()), REL_DIRECT);
    }

    static final Pattern TEAM_COMPARE = Pattern.compile("\\.\\s*getTeam\\s*\\(\\s*\\)\\s*(?:==|!=)\\s*[\\w.]+\\s*\\.\\s*getTeam\\s*\\(\\s*\\)");
    static final Pattern TARGET_MODE = Pattern.compile("\\.\\s*is(Creative|Spectator)\\s*\\(\\s*\\)[^;{}]*?"
            + "\\.\\s*is(?!\\1\\b)(?:Creative|Spectator)\\s*\\(\\s*\\)");

    public static List<Hit> r4TargetMode(List<Src> s) {
        return grepAcrossLines("R4.targetMode", s, not("world/TargetMode.java"), TARGET_MODE);
    }

    static final Pattern RAW_BLOCK_RAY = Pattern.compile("\\.\\s*clip\\s*\\(\\s*new\\s+(?:[\\w.]+\\.)?ClipContext\\s*\\(");
    static final Pattern RAW_ITEM_CLASS = Pattern.compile("(?:\\b(?:[\\w.]+\\.)?ItemTags\\.(?:SWORDS|AXES|SPEARS)|\\.is\\s*\\(\\s*(?:[\\w.]+\\.)?Items\\.(?:SHIELD|MACE|TOTEM_OF_UNDYING))\\b");

    public static List<Hit> r4BlockRay(List<Src> s) {
        return grepAcrossLines("R4.blockRay", s, not("brain/mt/MtWorld.java"), RAW_BLOCK_RAY);
    }

    public static List<Hit> r4ItemClass(List<Src> s) {
        return grepAcrossLines("R4.itemClass", s, not("brain/mech/ItemCaps.java"), RAW_ITEM_CLASS);
    }

    static final Pattern RAW_LOS = Pattern.compile("\\.hasLineOfSight\\s*\\(");
    /** 实体视线：原版射线只在 MtWorld（工作线程用区块表）；其余经 LosCache.canSee（感知）/ clearRay（身体射线） */
    static final Set<String> LOS_HOME = Set.of("brain/mt/MtWorld.java");

    public static List<Hit> r4Los(List<Src> s) {
        return grep("R4.los", s, x -> !LOS_HOME.contains(x.rel()), RAW_LOS);
    }

    static final Pattern RAW_DETECTABLE = Pattern.compile("\\bVisibility\\.detectable\\s*\\(");

    /** 感知的「看见」= LosCache.sees / canSee（先 Visibility.detectable 再射线，SKILLS §3.10）；perception 外不另拼 detectable + 射线（AG1128 R4b） */
    public static List<Hit> r4bSees(List<Src> s) {
        return grep("R4b.sees", s, x -> !x.rel().startsWith("brain/perception/"), RAW_DETECTABLE);
    }

    static final Pattern ANGLE_DECL = Pattern.compile("\\bstatic\\s+(?:double|float)\\s+(?:wrap\\w*|\\w*[aA]ngleDiff\\w*|wrapDeg\\w*)\\s*\\(");

    static final Pattern ANGLE_OFFSET = Pattern.compile("%\\s*360\\s*\\)?\\s*\\+\\s*540");

    static final Pattern YAW_ATAN = Pattern.compile(
            "\\batan2\\s*\\(\\s*-\\s*(?:\\(\\s*)?(?:\\w*(?:[xX]|\\[0\\])\\b|\\w+(?:\\([^,;]*?\\))?\\.(?:x\\b|getX\\s*\\())"
            + "|\\batan2\\s*\\([^;{}]*?\\)\\s*\\)\\s*-\\s*90(?:\\.0+)?[fFdD]?(?![\\w.])");
    static final Pattern PITCH_ATAN = Pattern.compile("-\\s*(?:Math\\s*\\.\\s*)?toDegrees\\s*\\(\\s*(?:Math\\s*\\.\\s*)?atan2\\s*\\(");
    static final Pattern ANGLE_ADJUST = Pattern.compile("(?:[<>]=?\\s*-?180(?:\\.0+)?\\s*\\)\\s*\\{?\\s*\\w+\\s*[+-]=\\s*360\\b)");
    static final Pattern VANILLA_WRAP = Pattern.compile("\\bMth\\s*\\.\\s*wrapDegrees\\s*\\(");

    /** 角度取模 / 角度差另写一份（Angles.wrap / signedDiff / absDiff 是唯一实现） */
    public static List<Hit> r4Angles(List<Src> s) {
        Predicate<Src> outsideAngles = not("brain/core/Angles.java");
        List<Hit> hits = grep("R4.angles", s, outsideAngles, ANGLE_DECL);
        hits.addAll(grep("R4.angles", s, outsideAngles, ANGLE_OFFSET));
        hits.addAll(grepAcrossLines("R4.angles", s, not("brain/core/Ballistics.java"), YAW_ATAN));
        hits.addAll(grepAcrossLines("R4.angles", s, not("brain/core/Ballistics.java"), PITCH_ATAN));
        hits.addAll(grepAcrossLines("R4.angles", s, outsideAngles, ANGLE_ADJUST));
        hits.addAll(grepAcrossLines("R4.angles", s, x -> x.under("brain/"), VANILLA_WRAP));
        return hits;
    }

    static final Pattern LOGGING = Pattern.compile("\\b(?:ModLog\\s*\\.\\s*)?LOG(?:GER)?\\s*\\.\\s*(?:trace|debug|info|warn|error)\\s*\\(");
    static final Pattern LOG_THROTTLE = Pattern.compile(
            "\\bif\\s*\\([^;{}]*?(?:\\.\\s*(?:add|putIfAbsent|(?:getAnd|andGet)\\w*|incrementAndGet|decrementAndGet)\\s*\\(|(?:\\+\\+|--)\\s*\\w*(?:\\s*\\[\\d+\\])?\\s*<=?)[^;{}]*?\\)\\s*\\{?\\s*"
            + LOGGING.pattern() + "|\\bclass\\s+LogLimit\\b");

    public static List<Hit> logLimiters(List<Src> s) {
        return grepAcrossLines("C.logLimiter", s, not("brain/core/Dbg.java"), LOG_THROTTLE);
    }

    private static final Pattern CATCH_START = Pattern.compile("\\bcatch\\s*\\([^)]*\\)\\s*\\{");
    private static final Pattern EMPTY_FALLBACK = Pattern.compile(
            "\\breturn\\s+(?:null|(?:[\\w.]+\\.)?(?:(?:List|Set|Map)\\s*\\.\\s*(?:of|ofEntries)"
                    + "|Collections\\s*\\.\\s*empty\\w+|Optional(?:Int|Long|Double)?\\s*\\.\\s*empty)\\s*\\(\\s*\\)"
                    + "|new\\s+(?:[\\w.]+\\.)?(?:Json(?:Object|Array)|(?:Array|Linked)List|(?:Hash|LinkedHash|Tree)(?:Map|Set)"
                    + "|ArrayDeque)(?:\\s*<[^;{}]*?>)?\\s*\\(\\s*\\))\\s*;");
    private static final Pattern FAILURE_REPORT = Pattern.compile("\\bModLog\\s*\\.\\s*dataFailure\\s*\\(");
    private static final List<String> SAVE_READERS = List.of("world/", "army/", "deploy/", "unit/", "boss/", "kits/", "ui/", "bot/", "mixin/", "brain/data/");

    public static List<Hit> silentScopedCatches(List<Src> srcs) {
        List<Hit> hits = new ArrayList<>();
        for (Src src : srcs) {
            if (SAVE_READERS.stream().noneMatch(src::under)) continue;
            String code = String.join("\n", src.code());
            Matcher catcher = CATCH_START.matcher(code);
            while (catcher.find()) {
                int bodyEnd = catcher.end();
                int depth = 1;
                while (bodyEnd < code.length() && depth > 0) {
                    char c = code.charAt(bodyEnd++);
                    if (c == '{') depth++;
                    if (c == '}') depth--;
                }
                if (depth != 0) continue;
                String body = code.substring(catcher.end(), bodyEnd - 1);
                if (body.isBlank() || EMPTY_FALLBACK.matcher(body).find() && !FAILURE_REPORT.matcher(body).find())
                    hits.add(new Hit("C.dataCatch", src.rel(), lineOf(code, catcher.start()), catcher.group()));
            }
        }
        return hits;
    }

    /** Explicit dependencies on the data loader and on the world-probe layer, including qualified references. */
    public static List<Hit> brainInternalBackEdges(List<Src> srcs) {
        var hits = grep("C.brainInternal", srcs, s -> s.under("brain/core/"),
                Pattern.compile("\\bio\\.github\\.noncontextual\\.playerecho\\.brain\\.data\\."));
        hits.addAll(grep("C.brainInternal", srcs, s -> s.under("brain/mt/"),
                Pattern.compile("\\bio\\.github\\.noncontextual\\.playerecho\\.brain\\.mech\\.")));
        return hits;
    }

    static final Pattern SHIFT32 = Pattern.compile("<<\\s*32\\b");

    /** 手写 x << 32 | z 列键（CellKey.column 是唯一编码；McBlockGrid 的 reserved / claimed 谓词依赖预约表用同一编码） */
    public static List<Hit> r4ColumnKey(List<Src> s) {
        return grep("R4.columnKey", s, x -> !x.rel().equals("brain/core/CellKey.java"), SHIFT32);
    }

    static final Pattern HORIZONTAL_DECL = Pattern.compile("\\bstatic\\s+double\\s+horizontal\\w*\\s*\\(\\s*(?:[\\w.]*\\.)?Vec3\\b");

    /** 两点水平距离另写一份（brain Vec3.horizontalDistance 是唯一实现） */
    public static List<Hit> r4Horizontal(List<Src> s) {
        return grep("R4.horizontal", s, not("brain/core/Vec3.java"), HORIZONTAL_DECL);
    }

    static final Pattern STAND_DECL = Pattern.compile("\\bboolean\\s+(?:standable\\w*|walkable\\w*|canStand\\w*)\\s*\\(");

    /** 「能不能站」的实现（BlockGrid.standable / StandShape.anySupport / fullFace 是正本；现存的入口按文件计数，只准减） */
    public static List<Hit> r4Stand(List<Src> s) {
        return grep("R4.stand", s, x -> !x.rel().equals("brain/mech/StandShape.java"), STAND_DECL);
    }

    // ---------------- U 面板（AG1128 R7） ----------------

    static final Pattern CHEST_MENU = Pattern.compile("\\bextends\\s+ChestMenu\\b");
    static final Pattern MENU_PROVIDER = Pattern.compile("\\bnew\\s+(?:net\\.minecraft\\.world\\.)?SimpleMenuProvider\\s*\\(");
    static final Pattern PAGE_DRAW = Pattern.compile("\\bsetItem\\s*\\(\\s*(?:PanelClick\\.)?(?:PREV|PAGE|NEXT)\\s*,");
    /** 箱子面板只继承 PanelMenu（点击前置一处） */
    static final Set<String> CHEST_MENU_HOME = Set.of("ui/PanelMenu.java");

    public static List<Hit> uMenu(List<Src> s) {
        var hits = grep("U.menu", s, x -> !CHEST_MENU_HOME.contains(x.rel()), CHEST_MENU);
        hits.addAll(grepAcrossLines("U.menu", s, x -> x.rel().startsWith("ui/") && !CHEST_MENU_HOME.contains(x.rel())
                && !x.rel().equals("ui/NameInputPanel.java") && !x.rel().equals("ui/SquadRenamePanel.java"), MENU_PROVIDER));
        hits.addAll(grepAcrossLines("U.menu", s, x -> x.rel().startsWith("ui/") && !x.rel().equals("ui/PanelClick.java"), PAGE_DRAW));
        return hits;
    }

    static final Pattern NEW_LORE = Pattern.compile("\\bnew\\s+ItemLore\\s*\\(");
    /** 物品写说明只在 PanelCell（面板格）；SpecialItemText 是物品本身的描述（走 ALLOW） */
    public static List<Hit> uLore(List<Src> s) {
        return grep("U.lore", s, x -> !x.rel().equals("ui/PanelCell.java"), NEW_LORE);
    }

    /** 旧写法的说明（按字符串猜段）：StrikePanel.button / stateButton(…, String...) 调用（声明出现在 PanelCell 以外也算） */
    static final Pattern LEGACY_LORE = Pattern.compile("(?<![\\w.])(?:StrikePanel\\s*\\.\\s*)?(?:button|stateButton)\\s*\\(");
    /** PanelCell 里的猜段函数（按前缀 / 冒号猜段、按值猜颜色） */
    static final Pattern LORE_GUESS = Pattern.compile("\\b(?:parseStatLine|parseSingleStat|parseActionLine|statValueColor|legacy)\\s*\\(");
    /** 键值从拼好的串里切出来（R7c：上游交 PanelCell.Line，不交「标签：值」串） */
    static final Pattern LORE_SPLIT = Pattern.compile("\\b(?:kv|stat)\\s*\\(.*\\b(?:substring|split)\\s*\\(");
    /** R7c 删掉的按固定格式拆串的函数 */
    static final Pattern LORE_SPLITTERS = Pattern.compile("\\b(?:labelled|templateLore|templateRows|loreLines)\\s*\\(");
    /** 说明段（简介 / 不可用 / 时期）交进来的是拼好的「短标签：」+ 值，或「…」+ "：" + 值（R7c：标签和值分开交 kv / Line.kv） */
    static final Pattern LORE_PREJOINED = Pattern.compile("\\b(?:intro|unavailable|period)\\s*\\(\\s*(?:\"[^\"\\s：，。、（）]{1,6}：\"\\s*\\+|[^;]*\\+\\s*\"：\"\\s*\\+)");
    /** 面板文件里按全角冒号 / 逗号 / 空格切说明串（看字面量，对保留字符串的源码查） */
    static final Pattern LORE_CUT = Pattern.compile("\\b(?:indexOf|lastIndexOf|split)\\s*\\(\\s*['\"](?:：|，| )['\"]\\s*\\)");

    static final Pattern CLICK_TYPE = Pattern.compile("\\bClickType\\s*\\.\\s*[A-Z_]+");
    static final Pattern PANEL_MENU = Pattern.compile("\\bextends\\s+Panel(?:Menu|List|Editor|Catalog)\\b");

    /** PanelMenu 的面板不认原版点击种类（PanelClick.of 归一）；放行背包的 KitPanel 走 ALLOW */
    public static List<Hit> uClick(List<Src> s) {
        return grep("U.click", s, x -> x.code().stream().anyMatch(l -> PANEL_MENU.matcher(l).find()), CLICK_TYPE);
    }

    /** 大脑里写成字面量的物品 id / 类别选择器（ItemIds 里有的那些）：要用 ItemIds 的常量 */
    public static List<Hit> r4ItemIds(Map<String, String> texts, Set<String> ids) {
        List<Hit> out = new ArrayList<>();
        Pattern lit = Pattern.compile("\"([^\"\\\\]*)\"");
        for (var t : texts.entrySet()) {
            if (!t.getKey().startsWith("brain/") || t.getKey().equals("brain/core/ItemIds.java")) continue;
            String[] lines = strip(t.getValue(), true, null).split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                Matcher m = lit.matcher(lines[i]);
                while (m.find()) if (ids.contains(m.group(1))) out.add(new Hit("R4.itemIds", t.getKey(), i + 1, m.group()));
            }
        }
        return out;
    }

    // ---------------- M6 原语用时 ----------------

    /** 原版运动学数（疾跑 / 走 / 潜行速度、水里速度、重力与空气阻力、空中水平衰减、Baritone 同口径） */
    static final Pattern PHYSICS = Pattern.compile("0\\.2806|\\b4\\.317\\b|\\b5\\.612\\b|\\b0\\.098\\b|\\b0\\.196\\b|\\b3\\.564\\b|\\b4\\.633\\b|\\b20\\s*/\\s*1\\.3\\b"
            + "|\\b0\\.08\\s*\\)\\s*\\*\\s*0\\.98\\b|pow\\(\\s*0\\.91\\b|\\b1\\s*/\\s*0\\.135\\b");
    /** 物理库（原版运动学的定义处）：Primitives 用时表与 brain/core 的弹道 / 运动学 */
    static final Set<String> PHYSICS_HOME = Set.of("brain/control/route/Primitives.java", "brain/core/Ballistics.java", "brain/core/Mechanics.java",
            "brain/core/MoveGuard.java", "brain/core/DiveCut.java");
    static final Pattern TIMING_CONST = Pattern.compile("\\bstatic\\s+final\\s+(?:int|long|double|float)\\s+([A-Z_0-9]*(?:WALK|SPRINT|JUMP|HOP|AIR|PLACE|DIG|BREAK|MINE|SWIM|FALL|GLIDE|ELYTRA|SNEAK|PILLAR|BRIDGE|CLIMB|UP)"
            + "[A-Z_0-9]*)\\s*=\\s*-?[0-9(][0-9._ /*()+\\-]*[dDfFL]?\\s*[;,]");

    public static List<Hit> m6Physics(List<Src> s) {
        return grep("M6.physics", s, x -> !PHYSICS_HOME.contains(x.rel()), PHYSICS);
    }

    /** 移动代码与技能包里以字面量定义的原语用时常数（名字含原语词又含用时词，或本身就是腾空时长 AIR / HANG_AIR 这类；超时 / 看门狗 / 上限不算）；W2-5 ⑥ */
    public static List<Hit> m6TimingConst(List<Src> srcs) {
        List<Hit> out = new ArrayList<>();
        for (Hit h : grep("M6.timingConst", srcs, x -> (movement(x) || x.under("brain/skill/")) && !PHYSICS_HOME.contains(x.rel()), TIMING_CONST)) {
            Matcher m = TIMING_CONST.matcher(h.text());
            String name = m.find() ? m.group(1) : "";
            if ((name.matches(".*(TICK|COST|TIME|PER_|SPEED).*") || name.matches("(?:[A-Z0-9]+_)*AIR"))
                    && !name.matches(".*(TIMEOUT|WATCH|MAX|LIMIT|COOLDOWN|WAIT|GIVE_UP|RETRY|EVERY).*")) out.add(h);
        }
        return out;
    }

    // ---------------- M1 参数源 ----------------

    /** RouteParams 名下的量在别处另写：稀缺倍率（64 / n、frac²）、垫柱项（起跳 + 放块）、绕远比（3 × … + 20、1.25）、同名常数另赋字面量 */
    static final Pattern M1_DUP = Pattern.compile("\\b64(?:\\.0)?\\s*/\\s*(?:Math|\\(|[a-z])|\\bfrac\\s*\\*\\s*frac\\b"
            + "|\\bJUMP_UP\\s*\\+\\s*(?:\\w+\\s*\\.\\s*)?PLACE\\b|\\bPLACE\\s*\\+\\s*(?:\\w+\\s*\\.\\s*)?JUMP_UP\\b"
            + "|>\\s*3(?:\\.0)?\\s*\\*\\s*\\w+(?:\\s*\\+\\s*20\\b)?|\\b1\\.25\\b"
            + "|\\b(?:BLOCK_REF|SCARCITY|[A-Z_]*DETOUR[A-Z_]*|CORRIDOR_[A-Z_]+|GAP_MIN|MIN_LEG_GAP|COST_GROWTH|MAX_STRETCH|MIN_LEG)\\s*=\\s*-?[0-9]");
    /** 来源：RouteParams、NavParams；Primitives 放垫柱项 pillarStep（起跳 + 放块是原语用时，11-20 从 RouteParams 移去拆 M1 ↔ nav） */
    static final Set<String> M1_HOME = Set.of("brain/control/route/RouteParams.java", "brain/data/NavParams.java", "brain/control/route/Primitives.java");

    public static List<Hit> m1Literals(List<Src> s) {
        return grep("M1.literals", s, x -> movement(x) && !M1_HOME.contains(x.rel()), M1_DUP);
    }

    // ---------------- 耦合：brain 纯度、route 模块间依赖 ----------------

    static final Pattern IMPURE = Pattern.compile("\\bnet\\.minecraft\\b|\\bio\\.github\\.noncontextual\\.playerecho\\.(?!brain\\.)[A-Za-z_]\\w*|\\bRank\\b|\\bNullArmy\\b");

    /**
     * build.gradle checkBrainPurity 的同一规则（不得见 MC 类与根包游戏类），但抹掉注释后扫，并进 test 任务。范围 = gradle 的 core / skill / control
     * 加 PURE_EXTRA（AG1128 R1：data / assign 今天 0 处，先由 test 守；build.gradle 的 brainPureDirs 等 P3 B 拆子项目那次一起改，C15）
     */
    public static List<Hit> purity(List<Src> s) {
        return grep("C.purity", s, x -> x.under("brain/core/") || x.under("brain/skill/") || x.under("brain/control/") || PURE_EXTRA.stream().anyMatch(x::under), IMPURE);
    }

    static final List<String> PURE_EXTRA = List.of("brain/data/", "brain/assign/");

    /** bot 包只引原版、authlib / DFU、Netty、JDK（p2 §3.1，P3 整包进 common）：不引本模组别的包、加载器 API */
    static final Pattern BOT_FOREIGN = Pattern.compile("^\\s*import\\s+(?:static\\s+)?(?!(?:net\\.minecraft|com\\.mojang|io\\.netty|java)\\.)[\\w.]+"
            + "|\\bio\\.github\\.noncontextual\\.playerecho\\.(?!bot\\b)\\w+|\\b(?:net\\.fabricmc|net\\.neoforged|org)\\.\\w+");

    public static List<Hit> botVanillaOnly(List<Src> s) {
        return grep("C.bot", s, x -> x.under("bot/"), BOT_FOREIGN);
    }

    /** 加载器 API 只在各自的平台层（neoforge_port_p3_multiloader §5 A1；R1126 A1）：net.fabricmc 只许在 platform/fabric/，net.neoforged 只许在 platform/neoforge/ */
    static final Pattern FABRIC = Pattern.compile("\\bnet\\.fabricmc\\b");
    static final Pattern NEOFORGE = Pattern.compile("\\bnet\\.neoforged\\b");

    public static List<Hit> loaderOnlyInPlatform(List<Src> s) {
        List<Hit> out = new ArrayList<>(grep("C.loader", s, x -> !x.under("platform/fabric/") && !x.under("boot/fabric/"), FABRIC));
        out.addAll(grep("C.loader", s, x -> !x.under("platform/neoforge/"), NEOFORGE));
        return out;
    }

    /**
     * build.gradle 的 checkBrainPurity 原样复算：目录与禁词正则直接从 build.gradle 读（不另抄一份），逐行扫未抹注释的原文，每行每个命中的正则记一条。
     * gradle 任务不在 test 里（cc.sh unit 只跑 test），这一条让 test 也照它红
     */
    public static List<Hit> gradlePurity() throws IOException {
        return gradlePurity(List.of());
    }

    /** dirs 非空：改扫这些目录（禁词仍从 build.gradle 读）。给 PURE_EXTRA 用：拆子项目把它们并进 brainPureDirs 时不会冒出新红 */
    public static List<Hit> gradlePurity(List<String> onlyDirs) throws IOException {
        List<String> gradle = Files.readAllLines(Path.of("common/build.gradle"), StandardCharsets.UTF_8);
        List<String> dirs = new ArrayList<>();
        List<Pattern> forbidden = new ArrayList<>();
        boolean inList = false;
        for (String l : gradle) {
            if (l.startsWith("def brainPureDirs")) {
                Matcher m = Pattern.compile("'(\\w+)'").matcher(l.substring(0, l.indexOf(']')));
                while (m.find()) dirs.add("brain/" + m.group(1) + "/");
            }
            if (l.startsWith("def brainForbidden")) inList = true;
            else if (inList && l.trim().equals("]")) inList = false;
            else if (inList && !l.trim().startsWith("//")) {
                Matcher m = Pattern.compile("(?<![\\w*])/((?:\\\\/|[^/])+)/,").matcher(l);
                while (m.find()) forbidden.add(Pattern.compile(m.group(1)));
            }
        }
        if (dirs.isEmpty() || forbidden.isEmpty()) throw new IllegalStateException("build.gradle checkBrainPurity 改了写法，gradlePurity 读不出目录 / 禁词：" + dirs + " " + forbidden);
        if (!onlyDirs.isEmpty()) {
            dirs.clear();
            dirs.addAll(onlyDirs);
        }
        List<Hit> out = new ArrayList<>();
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path f : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".java")).sorted()::iterator) {
                String rel = MAIN.relativize(f).toString().replace('\\', '/');
                if (dirs.stream().noneMatch(rel::startsWith)) continue;
                List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++)
                    for (Pattern p : forbidden) if (p.matcher(lines.get(i)).find()) out.add(new Hit("C.gradlePurity", rel, i + 1, lines.get(i).trim()));
            }
        }
        return out;
    }

    /** route/ 文件归哪个模块（§2.7）；ctx = 共用的上下文值对象 */
    static String module(Src s) {
        if (s.under("brain/control/route/coarse/")) return "M4";
        if (!s.under("brain/control/route/")) {
            if (s.rel().equals("brain/control/KeyArbiter.java") || s.rel().equals("brain/control/ChannelArbiter.java")) return "M5";
            return null;
        }
        return switch (s.cls()) {
            case "MoveIntent", "MoveIntentShadow", "Handover" -> "M0";
            // MeansKind / MeansFamily：M1 / M2 / M3 / M6 共用的值类型（11-20 从 Means 里拆出来，拆掉 M1 ↔ M2、M2 ↔ M6 两个环）
            case "RouteParams", "Tuning", "ItemCounts", "WaterDepth", "MeansKind", "MeansFamily" -> "M1";
            case "Means", "Affordances", "Candidate", "Features", "Combos",
                    "BuildGlide", "Descents", "Dig", "EditPath", "Elytra", "Pearl", "PitEscape", "Lunge", "Walk",
                    "WaterBucket", "WindGlide", "WindJump", "WindPearl", "GateRide" -> "M2";
            case "RouteScorer", "RouteShadow", "GateExitChoice", "GateAccess" -> "M3";
            case "Primitives", "ExecLog", "MotionFact" -> "M6";
            case "Reservations", "ClimbSlotTable", "ExitClaimTable", "AllyBlockTable" -> "M7";
            case "Goals" -> "M8";
            // Stock（道具可用数，RouteContext.stock 的值类型，无依赖）归 ctx：AG1128 R3 L-T14，拆掉 M1 ↔ ctx 名义环
            case "RouteContext", "Situation", "Stock", "GateOffer" -> "ctx";
            default -> "route?";
        };
    }

    /** 包级节点：route 的模块、brain 其余子包、根包宿主 */
    static String node(Src s) {
        String m = module(s);
        if (m != null) return m;
        if ((s.gameplayHost() && !Set.of("Crosshair", "MovementAxes").contains(s.cls())) || s.under("world/") || s.under("boot/") || s.under("weapons/") || s.under("dev/")) return "host";
        if (s.under("brain/control/nav/")) return "nav";
        if (s.under("brain/control/")) return "control";
        if (s.under("brain/skill/")) return "skill";
        if (s.under("brain/core/")) return "core";
        if (s.under("brain/mech/")) return "mech";
        if (s.under("brain/perception/")) return "perception";
        if (s.under("brain/data/")) return "data";
        if (s.under("brain/")) return "brain";
        if (s.under("mixin/")) return "mixin";
        return "other";
    }

    /** 依赖边 from→to：from 节点的文件里出现 to 节点的类名（按「文件 × 被引类」去重计数）；同节点内不计 */
    public record Edge(String from, String to, int refs, Set<String> classes) {}

    static final Pattern WILD = Pattern.compile("^\\s*import\\s+io\\.github\\.noncontextual\\.playerecho\\.((?:[a-z]\\w*\\.)+)\\*\\s*;");

    public static Map<String, Edge> edges(List<Src> srcs) {
        return edges(srcs, ArchScan::node);
    }

    /** 同一套引用解析，节点由 node 定（route 视图用 {@link #node}，全图用 {@link #pkgNode}） */
    public static Map<String, Edge> edges(List<Src> srcs, java.util.function.Function<Src, String> node) {
        // 类按路径认（brain/control/route/Goals），简单名只在 import 过或同目录时才解析，免得嵌套类同名（PathSearch.Status 与 skill.Status）串边
        Map<String, String> nodeOf = new LinkedHashMap<>();
        for (Src s : srcs) nodeOf.put(s.rel().substring(0, s.rel().length() - 5), node.apply(s));
        Pattern imp = Pattern.compile("^\\s*import\\s+(static\\s+)?io\\.github\\.noncontextual\\.playerecho\\.((?:[a-z]\\w*\\.)*)([A-Z]\\w*)");
        Pattern fq = Pattern.compile("\\bio\\.github\\.noncontextual\\.playerecho\\.((?:[a-z]\\w*\\.)*)([A-Z]\\w*)");
        Pattern word = Pattern.compile("\\b[A-Z]\\w*\\b");
        Map<String, Edge> out = new TreeMap<>();
        for (Src s : srcs) {
            String from = node.apply(s), dir = s.rel().contains("/") ? s.rel().substring(0, s.rel().lastIndexOf('/') + 1) : "";
            Map<String, String> simple = new LinkedHashMap<>();
            for (String k : nodeOf.keySet()) if (k.startsWith(dir) && k.indexOf('/', dir.length()) < 0) simple.put(k.substring(dir.length()), k);
            Set<String> targets = new TreeSet<>();
            for (String l : s.code()) {
                Matcher m = WILD.matcher(l);
                if (m.find()) {
                    String d = m.group(1).replace('.', '/');
                    for (String k : nodeOf.keySet()) if (k.startsWith(d) && k.indexOf('/', d.length()) < 0) simple.putIfAbsent(k.substring(d.length()), k);
                    continue;
                }
                m = imp.matcher(l);
                if (m.find()) {
                    String k = m.group(2).replace('.', '/') + m.group(3);
                    if (nodeOf.containsKey(k)) {
                        simple.put(m.group(3), k);
                        if (m.group(1) != null) targets.add(k);
                    }
                    continue;
                }
                if (l.trim().startsWith("package ")) continue;
                m = fq.matcher(l);
                while (m.find()) {
                    String k = m.group(1).replace('.', '/') + m.group(2);
                    if (nodeOf.containsKey(k)) targets.add(k);
                }
                String rest = fq.matcher(l).replaceAll(" ");
                m = word.matcher(rest);
                while (m.find()) {
                    String k = simple.get(m.group());
                    if (k != null) targets.add(k);
                }
            }
            for (String k : targets) {
                String to = nodeOf.get(k);
                if (to.equals(from) || k.equals(s.rel().substring(0, s.rel().length() - 5))) continue;
                String cls = k.substring(k.lastIndexOf('/') + 1);
                Edge e = out.get(from + "->" + to);
                Set<String> cs = e == null ? new TreeSet<>() : new TreeSet<>(e.classes());
                cs.add(cls);
                out.put(from + "->" + to, new Edge(from, to, (e == null ? 0 : e.refs()) + 1, cs));
            }
        }
        return out;
    }

    /** 只留与 route 模块（M0–M8、ctx）相关、或 nav ↔ host 的边：审计关心的那张图 */
    public static Map<String, Edge> routeView(Map<String, Edge> all) {
        Map<String, Edge> out = new TreeMap<>();
        for (var e : all.entrySet()) {
            String f = e.getValue().from(), t = e.getValue().to();
            if (routeish(f) || routeish(t) || f.equals("nav") && t.equals("host") || f.equals("host") && t.equals("nav")) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    static boolean routeish(String n) {
        return n.matches("M\\d|ctx|route\\?");
    }

    /** 强连通分量（≥ 2 个节点的 = 环） */
    public static List<Set<String>> cycles(Map<String, Edge> edges) {
        Map<String, Set<String>> g = new TreeMap<>();
        for (Edge e : edges.values()) {
            g.computeIfAbsent(e.from(), k -> new TreeSet<>()).add(e.to());
            g.computeIfAbsent(e.to(), k -> new TreeSet<>());
        }
        List<Set<String>> out = new ArrayList<>();
        Map<String, Integer> idx = new TreeMap<>(), low = new TreeMap<>();
        List<String> stack = new ArrayList<>();
        Set<String> on = new TreeSet<>();
        int[] counter = {0};
        for (String v : g.keySet()) if (!idx.containsKey(v)) tarjan(v, g, idx, low, stack, on, counter, out);
        return out;
    }

    private static void tarjan(String v, Map<String, Set<String>> g, Map<String, Integer> idx, Map<String, Integer> low, List<String> stack, Set<String> on,
                               int[] counter, List<Set<String>> out) {
        idx.put(v, counter[0]);
        low.put(v, counter[0]++);
        stack.add(v);
        on.add(v);
        for (String w : g.get(v)) {
            if (!idx.containsKey(w)) {
                tarjan(w, g, idx, low, stack, on, counter, out);
                low.put(v, Math.min(low.get(v), low.get(w)));
            } else if (on.contains(w)) low.put(v, Math.min(low.get(v), idx.get(w)));
        }
        if (low.get(v).equals(idx.get(v))) {
            Set<String> c = new TreeSet<>();
            String w;
            do {
                w = stack.remove(stack.size() - 1);
                on.remove(w);
                c.add(w);
            } while (!w.equals(v));
            if (c.size() > 1) out.add(c);
        }
    }

    // ---------------- 全图：包 + 根包虚拟模块（AG1128 R1，1_layers_deps.md L-T1） ----------------

    /** 棘轮基线所在目录（test 资源；Gradle 的 test 工作目录是仓库根） */
    static final Path ARCH_RES = Path.of("common/src/test/resources/arch");

    /** 根包类 → 虚拟模块：arch/root_modules.txt，一行「模块: 类 类 …」（模块划分见 AG1128 摸底 1_layers_deps.md §1.3） */
    public static Map<String, String> rootModules() throws IOException {
        Map<String, String> out = new TreeMap<>();
        for (String l : Files.readAllLines(ARCH_RES.resolve("root_modules.txt"), StandardCharsets.UTF_8)) {
            if (l.isBlank() || l.startsWith("#")) continue;
            int c = l.indexOf(':');
            for (String cls : l.substring(c + 1).trim().split("\\s+"))
                if (out.put(cls, l.substring(0, c).trim()) != null) throw new IllegalStateException("root_modules.txt 里 " + cls + " 登记了两次");
        }
        return out;
    }

    /** 全图节点：根包文件 = root.模块（没登记 = root.?）；mixin 的访问器（*Accessor / *Invoker）= mixin/acc（被宿主和 brain 适配层引，是下层）；其余 = 所在包目录 */
    static String pkgNode(Src s, Map<String, String> modules) {
        if (s.root()) return "root." + modules.getOrDefault(s.cls(), "?");
        if (s.under("mixin/") && s.cls().matches(".*(Accessor|Invoker)")) return "mixin/acc";
        return s.rel().substring(0, s.rel().lastIndexOf('/'));
    }

    /**
     * 层序（数大 = 上层，可以引下层）：节点按最长前缀取层。来自摸底 1_layers_deps.md L-T1 (b)：platform/fabric、mixin ＞ 根包 ＞ bot / platform ＞ brain 顶层
     * ＞ perception / mech / mt ＞ mixin 访问器 ＞ skill ＞ control ＞ nav / route ＞ data / assign ＞ core。bot / platform 放在 brain 之上，是因为 L-T2 要砍的正是 brain → bot / platform
     */
    static final List<Map.Entry<String, Integer>> LAYERS = List.of(Map.entry("platform/fabric", 100), Map.entry("mixin", 100), Map.entry("boot", 100), Map.entry("dev", 100), Map.entry("migrate", 95), Map.entry("root.", 90), Map.entry("ui", 89), Map.entry("boss", 88), Map.entry("army", 87), Map.entry("deploy", 86), Map.entry("unit", 85), Map.entry("move", 84),
            Map.entry("kits", 83), Map.entry("input", 82), Map.entry("weapons", 82), Map.entry("access", 81), Map.entry("world", 81),
            Map.entry("bot", 80), Map.entry("platform", 80), Map.entry("brain", 70), Map.entry("brain/perception", 60), Map.entry("brain/mech", 60),
            Map.entry("brain/mt", 60), Map.entry("mixin/acc", 55), Map.entry("brain/skill", 50), Map.entry("brain/control", 40), Map.entry("brain/control/nav", 30),
            Map.entry("brain/control/route", 30), Map.entry("brain/data", 20), Map.entry("brain/assign", 20), Map.entry("brain/core", 10));

    static int layer(String node) {
        int best = -1, rank = 0;
        for (var e : LAYERS)
            if ((node.equals(e.getKey()) || node.startsWith(e.getKey().endsWith(".") ? e.getKey() : e.getKey() + "/")) && e.getKey().length() > best) {
                best = e.getKey().length();
                rank = e.getValue();
            }
        if (best < 0) throw new IllegalStateException("ArchScan.LAYERS 没有覆盖节点 " + node + "（新包要先定层）");
        return rank;
    }

    /**
     * 反向边：引了更上层的节点（层号 from ＜ to）；同层节点之间（根包的模块、skill 的子包…）没有定序，只算同层子图里成环的边。
     * 「from -> to」排好序。断环 = 让它们消失（L-T2 / L-T3 / L-T5）
     */
    public static List<String> backEdges(Map<String, Edge> edges) {
        List<String> out = new ArrayList<>();
        Map<String, Edge> same = new TreeMap<>();
        for (var e : edges.entrySet()) {
            int f = layer(e.getValue().from()), t = layer(e.getValue().to());
            if (f < t) out.add(e.getValue().from() + " -> " + e.getValue().to());
            else if (f == t) same.put(e.getKey(), e.getValue());
        }
        Map<String, Integer> scc = new TreeMap<>();
        List<Set<String>> cs = cycles(same);
        for (int i = 0; i < cs.size(); i++) for (String v : cs.get(i)) scc.put(v, i);
        for (Edge e : same.values())
            if (scc.containsKey(e.from()) && scc.get(e.from()).equals(scc.get(e.to()))) out.add(e.from() + " -> " + e.to());
        out.sort(null);
        return out;
    }

    // ---------------- 基线文件（arch/*.txt：# 开头是注释；只准缩不准涨，缩了也要改文件） ----------------

    static List<String> baselineLines(String name) throws IOException {
        Path f = ARCH_RES.resolve(name);
        if (!Files.exists(f)) return List.of();
        return Files.readAllLines(f, StandardCharsets.UTF_8).stream().filter(l -> !l.isBlank() && !l.startsWith("#")).toList();
    }

    /** 把今天量到的全量写到 build/arch/name，失败信息指过去：确认变化合理后整份替换 common/src/test/resources/arch/name */
    static String writeFresh(String name, String header, List<String> lines) throws IOException {
        Path out = Path.of("build/arch").resolve(name);
        Files.createDirectories(out.getParent());
        Files.writeString(out, header + String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
        return out.toString().replace('\\', '/');
    }

    /** 两份行集合的差：null = 一致 */
    static String setDiff(String name, List<String> got, String header) throws IOException {
        Set<String> want = new TreeSet<>(baselineLines(name)), have = new TreeSet<>(got);
        List<String> bad = new ArrayList<>();
        for (String l : have) if (!want.contains(l)) bad.add("新增 " + l);
        for (String l : want) if (!have.contains(l)) bad.add("基线过期（已没有，删掉这一行）" + l);
        if (bad.isEmpty()) return null;
        return String.join("\n  ", bad) + "\n  今天的全量：" + writeFresh(name, header, new ArrayList<>(have));
    }

    /** 逐文件计数与基线比：变多 = 新违例，变少 = 基线过期（降下来）；null = 一致 */
    static String countDiff(String name, Map<String, Integer> got, String header) throws IOException {
        Map<String, Integer> want = new TreeMap<>();
        for (String l : baselineLines(name)) {
            int sp = l.lastIndexOf(' ');
            want.put(l.substring(0, sp), Integer.parseInt(l.substring(sp + 1)));
        }
        List<String> bad = new ArrayList<>();
        Set<String> files = new TreeSet<>(want.keySet());
        files.addAll(got.keySet());
        for (String f : files) {
            int w = want.getOrDefault(f, 0), g = got.getOrDefault(f, 0);
            if (g > w) bad.add("变多 " + f + "：" + w + " → " + g);
            else if (g < w) bad.add("基线过期 " + f + "：" + w + " → " + g + "（把基线降到 " + g + (g == 0 ? "，即删掉这一行）" : "）"));
        }
        if (bad.isEmpty()) return null;
        List<String> fresh = new ArrayList<>();
        new TreeMap<>(got).forEach((f, n) -> fresh.add(f + " " + n));
        return String.join("\n  ", bad) + "\n  今天的全量：" + writeFresh(name, header, fresh);
    }

    // ---------------- 原文（留字符串，抹注释） ----------------

    /** rel → 源码原文 */
    public static Map<String, String> texts() throws IOException {
        Map<String, String> out = new TreeMap<>();
        for (Path root : List.of(MAIN, FABRIC_MAIN)) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".java")).sorted()::iterator)
                    out.put(root.relativize(file).toString().replace('\\', '/'), Files.readString(file, StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    // ---------------- -D / 环境变量开关登记（AG1128 R1，2_duplicates.md D-T3 登记部分、4_ui_cmd_test_docs.md U-G8 方案 B） ----------------

    /** 一个开关：key、kind（prop = 系统属性，env = 环境变量）、读它的类（相对路径去掉 .java） */
    public record Switch(String key, String kind, String owner) {}

    static final String SWITCH_ACCESSOR = "brain/core/SwitchRegistry.java";
    private static final Pattern RAW_PROPERTY = Pattern.compile("\\bSystem\\s*(?:\\.\\s*getProperty\\s*\\(|::\\s*getProperty\\b)");
    static final Pattern SWITCH_READ = Pattern.compile("\\b(SwitchRegistry\\s*\\.\\s*property|Boolean\\s*\\.\\s*getBoolean|Integer\\s*\\.\\s*getInteger|Long\\s*\\.\\s*getLong|System\\s*\\.\\s*getenv)"
            + "\\s*\\(\\s*(\"(?:[^\"\\\\\\n]|\\\\.)*\"(?=\\s*[,)]))?");

    /** 键写在包装函数调用里的地方：文件、调用正则（组 1 = 系统属性键，组 2 若有 = 同时读的环境变量）、系统属性键的前缀 */
    record Wrapper(String file, Pattern call, String prefix) {}

    static final List<Wrapper> WRAPPERS = List.of(
            new Wrapper("dev/BenchStats.java", Pattern.compile("\\b(?:prop|intSetting)\\(\\s*\"([^\"]+)\"\\s*,\\s*\"([^\"]+)\""), ""),
            new Wrapper("brain/mech/Lean.java", Pattern.compile("\\bon\\(\\s*\"(\\w+)\"\\s*\\)"), "playerecho."),
            new Wrapper("platform/MixinGate.java", Pattern.compile("\\benv\\s*\\.\\s*property\\(\\s*\"([^\"]+)\"\\s*\\)"), ""));
    /** 只有这几处许用非字面量的键读开关（就是上面包装的实现）；别处出现 = 新包装，没登记就看不见键 */
    static final Set<String> WRAPPER_IMPLS = Set.of("dev/BenchStats.java", "brain/mech/Lean.java", "boot/MixinGatePlugin.java", "platform/fabric/FabricMixinEnv.java");

    static List<Hit> rawProperties(Map<String, String> texts) {
        List<Hit> out = new ArrayList<>();
        for (var source : texts.entrySet()) {
            if (source.getKey().equals(SWITCH_ACCESSOR)) continue;
            String code = strip(source.getValue(), false, null);
            RAW_PROPERTY.matcher(code).results().forEach(m -> out.add(
                    new Hit("C14.rawProperty", source.getKey(), lineOf(code, m.start()), m.group())));
        }
        return out;
    }

    public static List<Switch> switches(Map<String, String> texts) {
        List<Switch> out = new ArrayList<>();
        for (var t : texts.entrySet()) {
            String rel = t.getKey(), owner = rel.substring(0, rel.length() - 5), code = strip(t.getValue(), true, null);
            Matcher m = SWITCH_READ.matcher(code);
            while (m.find())
                if (m.group(2) != null) out.add(new Switch(m.group(2).substring(1, m.group(2).length() - 1), m.group(1).endsWith("getenv") ? "env" : "prop", owner));
            for (Wrapper w : WRAPPERS) {
                if (!w.file().equals(rel)) continue;
                Matcher c = w.call().matcher(code);
                while (c.find()) {
                    out.add(new Switch(w.prefix() + c.group(1), "prop", owner));
                    if (c.groupCount() >= 2 && c.group(2) != null) out.add(new Switch(c.group(2), "env", owner));
                }
            }
        }
        return out;
    }

    /** 键不是字面量的读开关（包装实现以外） */
    public static List<Hit> switchIndirect(Map<String, String> texts) {
        List<Hit> out = new ArrayList<>();
        for (var t : texts.entrySet()) {
            if (WRAPPER_IMPLS.contains(t.getKey())) continue;
            String code = strip(t.getValue(), true, null);
            Matcher m = SWITCH_READ.matcher(code);
            while (m.find())
                if (m.group(2) == null) out.add(new Hit("C14.indirect", t.getKey(), lineOf(code, m.start()), code.substring(m.start(), Math.min(code.length(), m.end() + 30)).split("\n")[0]));
        }
        return out;
    }

    static int lineOf(String code, int at) {
        int n = 1;
        for (int i = 0; i < at; i++) if (code.charAt(i) == '\n') n++;
        return n;
    }

    // ---------------- C7 注释棘轮（AG1128 R1，4_ui_cmd_test_docs.md U-G12 方案 A） ----------------

    /**
     * 「带理由的注释」的近似：注释里提到作者（裁决出处、原话、为什么这么做；旧称同样算；操作者、原作者、Credits 的「项目 / 作者」不算）。C7 要的是注释只留 ID 指针、理由进文档，
     * 所以这样的行只准减。按物理行计（块注释每行各算），一行多段注释算一次
     */
    static final Pattern REASON_COMMENT = Pattern.compile("主人|(?<![操原写])(?<!项目 / )作者(?!名)");

    public static int reasonComments(String text) {
        return commentLines(text, REASON_COMMENT);
    }

    /** C7 第二道（constraints_audit_1212.md）：注释里写了历史 / 证据（原来怎样、混战 / 录像 / 回放数据、审阅出处、独立的月-日日期） */
    static final Pattern HISTORY_COMMENT = Pattern.compile("原来|混战|util3|群友|录像|回放|实测|审阅|Codex|(?<![\\w.-])(?:1[0-2]|0?[1-9])-[0-3]\\d(?![\\w.-])");

    public static int historyComments(String text) {
        return commentLines(text, HISTORY_COMMENT);
    }

    private static int commentLines(String text, Pattern p) {
        Map<Integer, StringBuilder> cm = new TreeMap<>();
        strip(text, false, cm);
        int n = 0;
        for (StringBuilder b : cm.values()) if (p.matcher(b).find()) n++;
        return n;
    }

    // ---------------- 情境分支：世界相等 ----------------

    /** 直接比较两个世界 / 维度（== / equals / getRegistryKey 比较），不经统一的 helper */
    static final Pattern WORLD_EQ = Pattern.compile("\\blevel\\(\\)\\s*[!=]=(?!\\s*null)|(?<!null)\\s[!=]=\\s*[\\w.()]*\\b(?:level|getLevel)\\(\\)"
            + "|\\bgetLevel\\(\\)\\s*[!=]=(?!\\s*null)|dimension\\(\\)\\s*(?:\\.equals\\(|[!=]=)|\\.equals\\([\\w.()]*dimension\\(\\)\\)"
            + "|dimension\\(\\)\\.identifier\\(\\)\\.toString\\(\\)");

    public static List<Hit> worldEq(List<Src> s, Predicate<Src> scope) {
        return grep("S.worldEq", s, scope, WORLD_EQ);
    }

    // ---------------- 打印（审计报告用） ----------------

    static Map<String, Integer> perFile(List<Hit> hits) {
        Map<String, Integer> m = new TreeMap<>();
        for (Hit h : hits) m.merge(h.file(), 1, Integer::sum);
        return m;
    }

    public static void main(String[] args) throws IOException {
        List<Src> srcs = load();
        Map<String, List<Hit>> rules = new LinkedHashMap<>();
        rules.put("M5.keys", m5Keys(srcs));
        rules.put("M5.look", m5Look(srcs));
        rules.put("M5.hotbar", m5Hotbar(srcs));
        rules.put("M5.use", m5Use(srcs));
        rules.put("M5.move", m5Move(srcs));
        rules.put("M5.mc", m5Mc(srcs));
        rules.put("M5.calls", m5Calls(srcs));
        rules.put("M0.adopt", m0Adopt(srcs));
        rules.put("M0.drop", m0Drop(srcs));
        rules.put("M0.callerReplan", m0CallerReplan(srcs));
        rules.put("M0.meansSwitch", m0MeansSwitch(srcs));
        rules.put("M8.moveTo", m8MoveTo(srcs));
        rules.put("M8.goalBypass", m8GoalBypass(srcs));
        rules.put("M8.ownDestination", m8OwnDestination(srcs));
        rules.put("M8.goalTypes", m8GoalTypes(srcs));
        rules.put("M7.tables", m7Tables(srcs));
        rules.put("M6.physics", m6Physics(srcs));
        rules.put("M6.timingConst", m6TimingConst(srcs));
        rules.put("M1.literals", m1Literals(srcs));
        rules.put("C.purity", purity(srcs));
        rules.put("S.worldEq", worldEq(srcs, all()));
        boolean detail = args.length > 0;
        for (var e : rules.entrySet()) {
            System.out.println("## " + e.getKey() + " total=" + e.getValue().size());
            perFile(e.getValue()).forEach((f, n) -> System.out.println("  " + f + " " + n));
            if (detail) for (Hit h : e.getValue()) System.out.println("    " + h);
        }
        System.out.println("## edges");
        Map<String, Edge> all = edges(srcs);
        for (Edge e : routeView(all).values()) System.out.println("  " + e.from() + " -> " + e.to() + " " + e.refs() + " " + e.classes());
        System.out.println("## cycles(all nodes) " + cycles(all));
        System.out.println("## cycles(route view) " + cycles(routeView(all)));
    }
}
