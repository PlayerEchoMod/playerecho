package io.github.noncontextual.playerecho.ui;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.LeaderDispatcher;
import io.github.noncontextual.playerecho.army.OrderCommands;
import io.github.noncontextual.playerecho.army.PostureCommands;
import io.github.noncontextual.playerecho.army.SquadSelectors;
import io.github.noncontextual.playerecho.army.LeaderOrderSpec;
import io.github.noncontextual.playerecho.army.SquadOps;
import io.github.noncontextual.playerecho.army.SquadScope;
import io.github.noncontextual.playerecho.unit.UnitOrders;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import com.google.gson.JsonObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 编队的四个属性页与即时指令的流程（docs/design/stance_v3.md §7、§10）：纯状态机，面板（StrikePanel / LeaderChoices / SquadPanel）只负责画格子、把点击转进来、
 * 照返回的 {@link Step} 换页和发命令，所以每条走向能在单元测试里不开服务器钉住。
 * <ul>
 * <li>单选的顶页（交战姿态 / 移动命令 / 预设 / 即时指令，作者 11-08）：没有确认格，点一个选项 = 选中并直接进下一步（选编队页；跟随 → 跟谁；首要目标 → 头像多选页）；
 * 一个流程只做一件事。返回 = 回主面板、草稿丢掉。</li>
 * <li>仪态页是多属性的设置页：「下一步：选编队」；它的子属性页（含朝某玩家）是单选，点了就记进草稿、回仪态页（{@link #done}）。</li>
 * <li>首要目标头像页是多选：「下一步：选编队」。跟谁 / 跟随某编队 / 跟随某玩家是单选：点了直接往下走。</li>
 * <li>返回 = 退一步、不记这一步的改动。选编队页：最后一步，「应用到编队」/「执行」只发本流程改的项、回主面板；区域 / 巡逻是「下一步：在世界中点目的地 / 画路线」，关界面进世界。</li>
 * </ul>
 */
public final class StanceFlow {
    /** 主面板第 3 行五格；key = 选编队页记住上次选择用的任务键 */
    public enum Top {
        STANCE("交战姿态", "engage"), MOVE("移动命令", "move"), POSTURE("仪态", "posture"), PRESET("预设", "preset"), INSTANT("即时指令", "instant");

        public final String label, key;

        Top(String label, String key) {
            this.label = label;
            this.key = key;
        }

        /** 本页管的项 */
        public Set<Field> fields() {
            return switch (this) {
                case STANCE -> EnumSet.of(Field.STANCE, Field.PRIMARY);
                case MOVE -> EnumSet.of(Field.MOVE);
                case POSTURE -> EnumSet.copyOf(POSTURE_FIELDS);
                case PRESET -> EnumSet.of(Field.PRESET);
                case INSTANT -> EnumSet.of(Field.INSTANT);
            };
        }

    }

    /** 页：TOP = 顶页；SQUADS = 选编队页；WORLD = 关界面进世界选点；MAIN = 回主面板（流程结束） */
    public enum Page { MAIN, TOP, PRIMARY, AREA, PATROL, FOLLOW, FOLLOW_SQUAD, FOLLOW_PLAYER, FOLLOW_RADIUS, SUB, FACING_PLAYER, SQUADS, WORLD }

    /** 草稿里的项；仪态九项依次 = 仪态页三组（装备、朝向、动作）的格序 */
    public enum Field {
        STANCE("交战姿态"), PRIMARY("首要目标"), MOVE("移动命令"),
        MAIN("主手物品"), OFF("副手物品"), LEFT("左键动作"), RIGHT("右键动作"), ARMOR("盔甲"), FACING("水平"), PITCH("俯仰"), JUMP("跳"), CROUCH("蹲"),
        FORMATION("仪态阵型"), SPACING("站位间距"), COLUMNS("每排人数"),
        PRESET("预设"), INSTANT("喷隐身");

        public final String label;

        Field(String label) {
            this.label = label;
        }
    }

    public static final List<Field> POSTURE_FIELDS = List.of(Field.MAIN, Field.OFF, Field.LEFT, Field.RIGHT, Field.ARMOR, Field.FACING, Field.PITCH, Field.JUMP, Field.CROUCH, Field.FORMATION, Field.SPACING, Field.COLUMNS);

    public enum Preset {
        STEALTH("隐身行军", List.of(item("喷隐身", "一次"), item("盔甲", "脱"), item("主手", "空手"), item("副手", "空手"))),
        READY("恢复战备", List.of(item("盔甲", "穿"), item("主手", "照常"), item("副手", "照常")));

        final String label;
        final List<PanelCell.Line> details;

        private static PanelCell.Line item(String label, String value) {
            return PanelCell.Line.kv(label, value, PanelCell.Tone.VALUE);
        }

        Preset(String label, List<PanelCell.Line> details) {
            this.label = label;
            this.details = details;
        }

        LeaderDispatcher.Action action(String faction, SquadScope scope) {
            return switch (this) {
                case STEALTH -> LeaderDispatcher.Action.of(faction, "ceremony", "action", "stealth", SquadSelectors.squadsToken(faction, scope));
                case READY -> LeaderDispatcher.Action.of(faction, "ceremony", PostureCommands.postureArgs("posture", scope,
                        List.of("armor", "on", "main", "default", "off", "default")).toArray(String[]::new));
            };
        }
    }

    /** 跟随谁：squad &gt; 0 = 跟随第 N 队；player 不为 null = 跟随这名玩家；都没有 = 跟随首领 */
    public record Follow(int squad, UUID player, String name) {
        static final Follow LEADER = new Follow(0, null, null);

        boolean leader() {
            return squad <= 0 && player == null;
        }

        public String label() {
            return SquadOps.followLabel(squad, player, name);
        }
    }

    /** 一份草稿（页内暂存）；copy 给子属性页的返回还原用 */
    public static final class Draft {
        public String stance;
        public final Map<UUID, String> primary = new LinkedHashMap<>();
        String move;
        Follow follow;
        /** 区域 / 跟随 / 巡逻的半径；区域 0 = 站住不动，另两种 0 = 没写 */
        int radius;
        public Ceremony.Equip equip;
        public Ceremony keys;
        public Preset preset;
        public boolean instant;
        public final EnumSet<Field> touched = EnumSet.noneOf(Field.class);

        public Draft(String stance, Map<UUID, String> primary, String move, Follow follow, Ceremony.Equip equip, Ceremony keys) {
            this.stance = stance;
            this.primary.putAll(primary);
            this.move = move;
            this.follow = follow == null ? Follow.LEADER : follow;
            this.equip = equip;
            this.keys = keys;
        }

        public static Draft defaults(String stance) {
            return new Draft(stance, Map.of(), UnitOrders.FOLLOW, Follow.LEADER, Ceremony.Equip.DEFAULT, Ceremony.DEFAULT);
        }

        Draft copy() {
            Draft d = new Draft(stance, primary, move, follow, equip, keys);
            d.preset = preset;
            d.instant = instant;
            d.radius = radius;
            d.touched.addAll(touched);
            return d;
        }

        /** 移动命令的显示：跟随写跟谁 */
        String moveLabel() {
            return SquadOps.orderLabel(new UnitOrders.Order(move, null, null, 0, follow.squad, follow.player, follow.name, radius));
        }

        String primaryLabel() {
            return primary.isEmpty() ? "无" : String.join("、", primary.values());
        }

        /** 仪态一项的显示 */
        public String value(Field f) {
            return switch (f) {
                case MAIN -> equip.main().label();
                case OFF -> equip.off().label();
                case ARMOR -> equip.armorOff() ? "脱" : "穿";
                case LEFT -> keys.left().label();
                case RIGHT -> keys.right().label();
                case JUMP -> keys.jump().label();
                case CROUCH -> keys.crouch().label();
                case FACING -> keys.facingLabel();
                case PITCH -> Ceremony.pitchLabel(keys.pitch());
                case FORMATION -> formationLabel(keys.formation());
                case SPACING -> keys.spacing() + " 格";
                case COLUMNS -> columnsLabel(keys.columns());
                case STANCE -> LeaderOrderSpec.get().label(stance);
                case PRIMARY -> primaryLabel();
                case MOVE -> moveLabel();
                case PRESET -> preset == null ? "未选" : preset.label;
                case INSTANT -> instant ? "选中" : "未选";
            };
        }

        /** 仪态一项 &lt;项&gt; &lt;值&gt; 对（ceremony posture 的写法） */
        List<String> pairs(Field f) {
            String key = f.name().toLowerCase(java.util.Locale.ROOT);
            return switch (f) {
                case MAIN -> List.of(key, Ceremony.token(equip.main()));
                case OFF -> List.of(key, Ceremony.token(equip.off()));
                case ARMOR -> List.of(key, equip.armorOff() ? "off" : "on");
                case LEFT -> List.of(key, Ceremony.token(keys.left()));
                case RIGHT -> List.of(key, Ceremony.token(keys.right()));
                case JUMP -> List.of(key, Ceremony.token(keys.jump()));
                case CROUCH -> List.of(key, Ceremony.token(keys.crouch()));
                case PITCH -> List.of(key, Ceremony.pitchToken(keys.pitch()));
                case FORMATION -> List.of(key, Ceremony.token(keys.formation()));
                case SPACING -> List.of(key, Integer.toString(keys.spacing()));
                case COLUMNS -> List.of(key, Integer.toString(keys.columns()));
                case FACING -> {
                    List<String> a = new ArrayList<>(List.of(key, Ceremony.token(keys.facing())));
                    if (keys.facing() == Ceremony.Facing.BLOCK && keys.faceBlock() != null)
                        a.addAll(List.of("faceBlock", keys.faceBlock().x() + "," + keys.faceBlock().y() + "," + keys.faceBlock().z()));
                    if (keys.facing() == Ceremony.Facing.PLAYER && keys.facePlayer() != null) {
                        a.addAll(List.of("facePlayer", keys.facePlayer()));
                        if (keys.facePlayerName() != null) a.addAll(List.of("facePlayerName", keys.facePlayerName()));
                    }
                    yield a;
                }
                default -> List.of();
            };
        }

        /** 左右键互斥，一起发：按着的那个键；都没按 = 两个都写无 */
        public List<String> keyPairs() {
            if (keys.left() != Ceremony.Press.NONE) return List.of("left", Ceremony.token(keys.left()));
            if (keys.right() != Ceremony.Press.NONE) return List.of("right", Ceremony.token(keys.right()));
            return List.of("left", "none", "right", "none");
        }

        PanelCell.Line keyLabel() {
            if (keys.left() != Ceremony.Press.NONE) return PanelCell.Line.kv(Field.LEFT.label, keys.left().label());
            if (keys.right() != Ceremony.Press.NONE) return PanelCell.Line.kv(Field.RIGHT.label, keys.right().label());
            return PanelCell.Line.kv("左键 / 右键动作", "无");
        }

        /** 改过的仪态项（仪态页三组的格序） */
        List<Field> postureTouched() {
            List<Field> out = new ArrayList<>();
            for (Field f : POSTURE_FIELDS) if (touched.contains(f)) out.add(f);
            return out;
        }
    }

    /** 走向：to = 去哪页；send = 要发的命令（只在最后一步）；pick / order = 进世界选点（pos / route）用的种类与指令；error 不为 null = 留在本页并提示 */
    public record Step(Page to, List<LeaderDispatcher.Action> send, String pick, String order, String error) {
        static Step go(Page to) {
            return new Step(to, List.of(), null, null, null);
        }

        static Step stay(Page at, String why) {
            return new Step(at, List.of(), null, null, why);
        }

        public boolean ok() {
            return error == null;
        }
    }

    private record Frame(Page page, Field field, Draft saved) {}

    final Top top;
    final Page firstPage;
    /** 打开时所选编队的真实状态（「原值 → 新值」的原值） */
    public final Draft base;
    Draft d;
    int selectedPosturePreset;
    private final Deque<Frame> stack = new ArrayDeque<>();

    /** 这次流程发出的命令给哪支军队：面板对着的那一支（StrikePanel 建流程时写）；不经面板建的流程 = NULL 军 */
    String faction = LeaderArmy.ROOT_KEYED;

    public StanceFlow(Top top, Draft base) {
        this(top, base, Page.TOP);
    }

    public StanceFlow(Top top, Draft base, Page firstPage) {
        this.top = top;
        this.firstPage = firstPage;
        this.base = base.copy();
        this.base.touched.clear();
        this.d = base.copy();
        this.d.touched.clear();
    }

    public Draft draft() {
        return d;
    }

    public JsonObject posturePreset() {
        JsonObject values = new JsonObject();
        for (Field field : POSTURE_FIELDS) if (d.touched.contains(field)) {
            // The first pair is the setting. Subsequent facing pairs identify this use's target.
            var pair = d.pairs(field);
            values.addProperty(pair.getFirst(), pair.get(1));
        }
        return values;
    }

    public boolean loadPosturePreset(JsonObject values) {
        Draft next = readPosturePreset(values, base);
        if (next == null) return false;
        d = next;
        return true;
    }

    static Draft readPosturePreset(JsonObject values, Draft base) {
        Draft next = base.copy();
        next.touched.clear();
        for (Field field : POSTURE_FIELDS) {
            String key = next.pairs(field).getFirst();
            if (!values.has(key)) continue;
            var value = values.get(key);
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return null;
            if (field == Field.MAIN || field == Field.OFF || field == Field.ARMOR) {
                next.equip = next.equip.set(key, value.getAsString());
                if (next.equip == null) return null;
            } else {
                next.keys = next.keys.set(key, value.getAsString());
                if (next.keys == null) return null;
                if (field == Field.FACING) next.keys = next.keys.withFacePlayer(null, null).withFaceBlock(null);
            }
            next.touched.add(field);
        }
        if (next.touched.size() != values.size()) return null;
        return next;
    }

    public Page page() {
        return stack.isEmpty() ? firstPage : stack.peek().page();
    }

    /** 正在改的仪态子属性（SUB / FACING_PLAYER 页）；不在子属性页为 null */
    public Field field() {
        for (Frame f : stack) if (f.field() != null) return f.field();
        return null;
    }

    /** 本页（顶页）有没有改过的项 */
    public boolean changed() {
        for (Field f : top.fields()) if (d.touched.contains(f)) return true;
        return false;
    }

    /** 单选：改草稿并进下一页（记下改之前的草稿，返回时还原 = 不记这一下） */
    private Step forward(Page next, Runnable change) {
        Draft saved = d.copy();
        change.run();
        stack.push(new Frame(next, null, saved));
        return Step.go(next);
    }

    // ---------------- 单选顶页上的点（点了直接往下走） ----------------

    /** 主动 / 被动 / 停火 → 选编队页 */
    public Step stance(String id) {
        return forward(Page.SQUADS, () -> {
            d.stance = id;
            d.touched.add(Field.STANCE);
        });
    }

    /** 区域页选一个半径 → 选编队页 */
    public Step area(int radius) {
        return move(OrderCommands.areaType(radius), radius);
    }

    /** 巡逻半径页选一项 → 选编队页；0 = 没写 */
    public Step patrol(int radius) {
        return move("patrol", radius);
    }

    private Step move(String id, int radius) {
        return forward(Page.SQUADS, () -> {
            d.move = id;
            d.radius = radius;
            d.follow = Follow.LEADER;
            d.touched.add(Field.MOVE);
        });
    }

    /** 预设页选一项 → 选编队页 */
    public Step preset(Preset preset) {
        return forward(Page.SQUADS, () -> {
            d.preset = preset;
            d.touched.add(Field.PRESET);
        });
    }

    /** 即时指令页「喷隐身」→ 选编队页 */
    public Step instant() {
        return forward(Page.SQUADS, () -> {
            d.instant = true;
            d.touched.add(Field.INSTANT);
        });
    }

    /** 仪态页「恢复默认」：各项设回默认（仍要下一步 → 选编队 → 应用）；单选页没有这一格 */
    public void reset() {
        if (top != Top.POSTURE) return;
        d.equip = Ceremony.Equip.DEFAULT;
        d.keys = Ceremony.DEFAULT;
        d.touched.addAll(top.fields());
    }

    /** 进子属性页（首要目标、跟谁、仪态子属性…）：记下进来时的草稿，返回时还原 */
    public Step enter(Page p, Field f) {
        stack.push(new Frame(p, f, d.copy()));
        if (p == Page.FOLLOW && !UnitOrders.FOLLOW.equals(d.move)) {
            d.follow = Follow.LEADER;
            d.radius = 0;
        }
        return Step.go(p);
    }

    public Step enter(Page p) {
        return enter(p, null);
    }

    // ---------------- 仪态子属性页上的点（单选：面板点了就调 {@link #done} 回仪态页） ----------------

    public void main(Ceremony.Hold h) {
        d.equip = d.equip.withMain(h);
        d.touched.add(Field.MAIN);
    }

    void off(Ceremony.Hold h) {
        d.equip = d.equip.withOff(h);
        d.touched.add(Field.OFF);
    }

    void armor(boolean off) {
        d.equip = d.equip.withArmorOff(off);
        d.touched.add(Field.ARMOR);
    }

    /** 左右键互斥：改了一个，两个一起发 */
    public void left(Ceremony.Press p) {
        d.keys = d.keys.withLeft(p);
        d.touched.add(Field.LEFT);
        d.touched.add(Field.RIGHT);
    }

    public void right(Ceremony.Press p) {
        d.keys = d.keys.withRight(p);
        d.touched.add(Field.LEFT);
        d.touched.add(Field.RIGHT);
    }

    void jump(Ceremony.Jump j) {
        d.keys = d.keys.withJump(j);
        d.touched.add(Field.JUMP);
    }

    static String formationLabel(Ceremony.Formation shape) {
        return switch (shape) {
            case KEEP -> "默认站位";
            case LINE -> "横排";
            case COLUMN -> "纵列";
            case SQUARE -> "方阵";
            case CIRCLE -> "圆阵";
        };
    }

    static String columnsLabel(int n) { return n == 0 ? "自动" : Integer.toString(n); }

    void formation(Ceremony.Formation shape) {
        d.keys = d.keys.withFormation(shape);
        d.touched.add(Field.FORMATION);
    }

    void spacing(int n) {
        d.keys = d.keys.withSpacing(n);
        d.touched.add(Field.SPACING);
    }

    void columns(int n) {
        d.keys = d.keys.withColumns(n);
        d.touched.add(Field.COLUMNS);
    }

    void crouch(Ceremony.Crouch c) {
        d.keys = d.keys.withCrouch(c);
        d.touched.add(Field.CROUCH);
    }

    public void pitch(int deg) {
        d.keys = d.keys.withPitch(deg);
        d.touched.add(Field.PITCH);
    }

    /** 水平朝向（朝某玩家走 {@link #facePlayer}） */
    public void facing(Ceremony.Facing f) {
        d.keys = d.keys.withFacing(f).withFacePlayer(null, null).withFaceBlock(null);
        d.touched.add(Field.FACING);
    }

    public void facePlayer(UUID id, String name) {
        d.keys = d.keys.withFacing(Ceremony.Facing.PLAYER).withFacePlayer(id.toString(), name).withFaceBlock(null);
        d.touched.add(Field.FACING);
    }

    /** 朝指针方块：最后一步取首领准星的方块 */
    public void faceBlock(int x, int y, int z) {
        d.keys = d.keys.withFaceBlock(new Ceremony.Block(x, y, z));
    }

    /** 仪态子属性单选：点了就记进草稿、回仪态页（朝某玩家页也直接回仪态页） */
    public Step done() {
        while (!stack.isEmpty() && (stack.peek().page() == Page.SUB || stack.peek().page() == Page.FACING_PLAYER)) stack.pop();
        return Step.go(page());
    }

    // ---------------- 首要目标（多选）、跟谁（单选） ----------------

    public void primary(UUID id, String name) {
        if (d.primary.remove(id) == null) d.primary.put(id, name);
        d.touched.add(Field.PRIMARY);
    }

    public void primaryClear() {
        d.primary.clear();
        d.touched.add(Field.PRIMARY);
    }

    private Step follow(Follow who) {
        return forward(Page.SQUADS, () -> {
            d.move = UnitOrders.FOLLOW;
            d.follow = who;
            d.touched.add(Field.MOVE);
        });
    }

    /** 跟随半径页选一项 → 回跟谁页；0 = 不限 */
    public Step followRadius(int radius) {
        stack.pop();
        d.radius = radius;
        return Step.go(page());
    }

    /** 跟谁页「首领」→ 选编队页 */
    public Step followLeader() {
        return follow(Follow.LEADER);
    }

    /** 跟随某编队页点一个编队 → 选编队页 */
    public Step followSquad(int n) {
        return follow(new Follow(n, null, null));
    }

    /** 跟随某玩家页点一名玩家 → 选编队页 */
    public Step followPlayer(UUID id, String name) {
        return follow(new Follow(0, id, name));
    }

    // ---------------- 确认 / 返回 ----------------

    /** 本页的确认格：仪态页与首要目标头像页（多选）「下一步：选编队」；单选页没有确认格 */
    public Step ok() {
        Page at = page();
        if (at == Page.TOP && top == Top.POSTURE && d.touched.contains(Field.FACING)
                && d.keys.facing() == Ceremony.Facing.PLAYER && d.keys.facePlayer() == null)
            return Step.stay(Page.TOP, "请先选择这次要朝向的玩家");
        if (at == Page.TOP && top == Top.POSTURE) return changed() ? forward(Page.SQUADS, () -> {}) : Step.stay(Page.TOP, "本页没有改动");
        if (at == Page.PRIMARY) return forward(Page.SQUADS, () -> d.touched.add(Field.PRIMARY));
        if (at == Page.SQUADS) return Step.stay(Page.SQUADS, "先选编队");
        return Step.stay(at, "点一个选项");
    }

    /** 返回：退一步、不记这一步的改动；顶页返回 = 回主面板（流程结束、草稿丢掉） */
    public Step back() {
        if (stack.isEmpty()) return Step.go(Page.MAIN);
        d = stack.pop().saved();
        return Step.go(page());
    }

    /** 选编队页最后一格的名字 */
    public String finalLabel() {
        if (top == Top.INSTANT) return "执行";
        if (top == Top.MOVE && worldPick() != null) return worldPick().equals("route") ? "下一步：在世界中画路线" : "下一步：在世界中点目的地";
        return "应用到编队";
    }

    /** 区域（半径不是 0）= 世界里点目的地（pos），巡逻 = 画路线（route）；其余移动命令直接下令为 null */
    String worldPick() {
        if (top != Top.MOVE) return null;
        return switch (d.move) {
            case "patrol" -> "route";
            case "hold", "free" -> "pos";
            default -> null;
        };
    }

    /** 选编队页确认：只发本流程改的项；区域 / 巡逻进世界选点（不在这里发命令） */
    public Step apply(SquadScope scope) {
        if (page() != Page.SQUADS) return Step.stay(page(), "先选编队");
        if (scope.isEmpty()) return Step.stay(Page.SQUADS, "先选编队");
        String pick = worldPick();
        if (pick != null) return new Step(Page.WORLD, List.of(), pick, d.move, null);
        if (top == Top.MOVE && d.follow.squad() > 0 && scope.contains(d.follow.squad()))
            return Step.stay(Page.SQUADS, "第 " + d.follow.squad() + " 队不能跟随自己");
        if (top == Top.POSTURE && d.touched.contains(Field.FACING) && d.keys.facing() == Ceremony.Facing.BLOCK && d.keys.faceBlock() == null)
            return Step.stay(Page.SQUADS, "朝指针方块：准星没有指着方块");
        return new Step(Page.MAIN, commands(scope), null, null, null);
    }

    /** 本页改过的项要发的命令（同命令行，经 LeaderDispatcher） */
    List<LeaderDispatcher.Action> commands(SquadScope scope) {
        String f = faction, sel = SquadSelectors.selector(f, scope);
        List<LeaderDispatcher.Action> out = new ArrayList<>();
        switch (top) {
            case STANCE -> {
                if (d.touched.contains(Field.STANCE)) out.add(new LeaderDispatcher.Action(f, "stance", List.of(d.stance), sel));
                if (d.touched.contains(Field.PRIMARY)) {
                    List<String> a = new ArrayList<>();
                    if (d.primary.isEmpty()) a.add("clear");
                    else {
                        a.add("set");
                        for (UUID id : d.primary.keySet()) a.add(id.toString());
                    }
                    out.add(new LeaderDispatcher.Action(f, "target", List.copyOf(a), sel));
                }
            }
            case MOVE -> {
                if (!d.touched.contains(Field.MOVE)) break;
                List<String> a = new ArrayList<>(UnitOrders.FOLLOW.equals(d.move) ? List.of(d.move) : List.of("area", "0"));
                if (UnitOrders.FOLLOW.equals(d.move)) {
                    if (d.follow.player() != null) a.addAll(List.of("player", d.follow.name()));
                    else if (d.follow.squad() > 0) a.add(String.valueOf(d.follow.squad()));
                    if (d.radius > 0) a.addAll(List.of("radius", String.valueOf(d.radius)));
                }
                out.add(new LeaderDispatcher.Action(f, "order", List.copyOf(a), sel));
            }
            case POSTURE -> {
                List<String> pairs = new ArrayList<>();
                for (Field x : d.postureTouched()) {
                    if (x == Field.RIGHT) continue;
                    pairs.addAll(x == Field.LEFT ? d.keyPairs() : d.pairs(x));
                }
                if (!pairs.isEmpty()) out.add(LeaderDispatcher.Action.of(f, "ceremony", PostureCommands.postureArgs("posture", scope, pairs).toArray(String[]::new)));
            }
            case PRESET -> {
                if (d.preset != null) out.add(d.preset.action(faction, scope));
            }
            case INSTANT -> {
                if (d.instant) out.add(LeaderDispatcher.Action.of(f, "ceremony", "action", "splash", SquadSelectors.squadsToken(f, scope)));
            }
        }
        return out;
    }

    /** 选编队页确认格的说明：要应用的项（R12，参数摘要写进确认按钮） */
    public List<PanelCell.Line> summary() {
        List<PanelCell.Line> out = new ArrayList<>();
        for (Field f : top.fields()) {
            if (!d.touched.contains(f) || f == Field.RIGHT) continue;
            if (f == Field.LEFT) out.add(d.keyLabel());
            else out.add(PanelCell.Line.kv(f.label, d.value(f)));
        }
        if (d.preset != null) out.addAll(d.preset.details);
        return out;
    }

}
