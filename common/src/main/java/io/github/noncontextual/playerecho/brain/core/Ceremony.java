package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Locale;

/**
 * 编队的按键与朝向（docs/design/stance_v3.md §1、§4、§5，取代 ceremony_v2 的「仪式」）：每个编队一份（LeaderArmy.ceremonies），设了一直生效、打起来也照设定（作者 11-07），
 * 没有「开着才生效」。左键 / 右键各一个按法（左右键互斥），跳跃键、蹲键属于仪态；水平朝向（朝向）与俯仰（高低角）各自独立。
 * 手上拿什么、盔甲是仪态的另一半（{@link Equip}，LeaderArmy.equips）；喷隐身是即时指令（{@link Forced}）
 */
public record Ceremony(Press left, Press right, Jump jump, Crouch crouch, int pitch, Facing facing,
                       Block faceBlock, String facePlayer, String facePlayerName, Formation formation, int spacing, int columns) {
    /**
     * 即时指令（作者 11-07）：喷隐身 = 所选编队每名兵用自己背包里的长效隐身喷溅药按一下（站得近的合用一瓶，stance_v3 §5），做完照常；
     * 一键预设 = 喷隐身 + 把所选编队的仪态设成 盔甲脱 + 主手空手 + 副手空手（{@link Equip#STRIPPED}）。没药的兵跳过
     */
    public enum Forced {
        SPLASH("喷隐身"), STEALTH("一键预设");

        private final String label;

        Forced(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        /** 要扔隐身喷溅药（两样都要） */
        public boolean splash() {
            return true;
        }
    }

    /**
     * 仪态里的物品与盔甲（stance_v3 §4，每个编队一份）：armorOff = 盔甲脱（脱进背包、一直脱着，补位不穿回去，直到设回穿）；
     * main / off = 主手 / 副手拿什么（照常 = 兵自己的行为；空手；或一类物品，背包里没有 → 那只手空）。主副手要同一件、只有一件时主手优先
     */
    public record Equip(boolean armorOff, Hold main, Hold off) {
        public static final Equip DEFAULT = new Equip(false, Hold.DEFAULT, Hold.DEFAULT);
        /** 一键预设 / 隐身投送设成的装备 */
        public static final Equip STRIPPED = new Equip(true, Hold.EMPTY, Hold.EMPTY);

        public Equip {
            if (main == null || off == null) throw new IllegalArgumentException("equip hand null");
        }

        /** 两只手都空手（原「手上：空手」） */
        public boolean handsEmpty() {
            return main == Hold.EMPTY && off == Hold.EMPTY;
        }

        public Equip withArmorOff(boolean v) {
            return new Equip(v, main, off);
        }

        public Equip withMain(Hold h) {
            return new Equip(armorOff, h, off);
        }

        public Equip withOff(Hold h) {
            return new Equip(armorOff, main, h);
        }

        public JsonObject json() {
            JsonObject o = new JsonObject();
            if (armorOff) o.addProperty("armor", "off");
            if (main != Hold.DEFAULT) o.addProperty("main", token(main));
            if (off != Hold.DEFAULT) o.addProperty("off", token(off));
            return o;
        }

        /** 读存档：armor / main / off；旧写法 hands: empty（main / off 都没写时）= 主手空手 + 副手空手（stance_v3 §6） */
        public static Equip read(JsonElement e) {
            if (!(e instanceof JsonObject o)) return DEFAULT;
            boolean empty = "empty".equals(str(o, "hands"));
            Hold m = or(parse(Hold.class, str(o, "main")), empty ? Hold.EMPTY : Hold.DEFAULT);
            Hold f = or(parse(Hold.class, str(o, "off")), empty ? Hold.EMPTY : Hold.DEFAULT);
            return new Equip("off".equals(str(o, "armor")), m, f);
        }

        /** 命令写法（只改这一项）：armor on|off、main / off &lt;物品&gt;、旧 hands normal|empty（= 两只手 照常 / 空手）；认不出为 null */
        public Equip set(String key, String value) {
            return switch (key) {
                case "armor" -> value.equals("off") ? withArmorOff(true) : value.equals("on") ? withArmorOff(false) : null;
                case "hands" -> value.equals("empty") ? new Equip(armorOff, Hold.EMPTY, Hold.EMPTY)
                        : value.equals("normal") ? new Equip(armorOff, Hold.DEFAULT, Hold.DEFAULT) : null;
                case "main", "off" -> {
                    Hold h = parse(Hold.class, value);
                    yield h == null ? null : key.equals("main") ? withMain(h) : withOff(h);
                }
                default -> null;
            };
        }

        /** 全部三项的命令写法（ceremony equip 的参数） */
        public java.util.List<String> args() {
            return java.util.List.of("armor", armorOff ? "off" : "on", "main", token(main), "off", token(off));
        }

        public String summary() {
            return "盔甲 " + (armorOff ? "脱" : "穿") + "、主手 " + main.label() + "、副手 " + off.label();
        }
    }

    /** 手上拿什么：照常（兵自己的行为）、空手、按类别从自己背包里拿（背包里没有该类 → 空手）；口径 = HotbarLayout.Cat / InventoryView 种类 */
    public enum Hold {
        DEFAULT("照常"), EMPTY("空手"), SWORD("剑"), AXE("斧"), MACE("锤"), SPEAR("矛"), BOW("弓"), CROSSBOW("弩"), SHIELD("盾"), TOTEM("图腾"),
        POTION("药水"), INVISIBILITY("隐身喷溅药水"), FOOD("食物"), APPLE("金苹果"), BANNER("旗帜"), BLOCKS("方块"), HORN("号角"), PEARL("珍珠"),
        WIND("风弹"), FIREWORK("烟花"), TOOL("工具");

        private final String label;

        Hold(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        /** 拿某一类东西（不是照常、不是空手） */
        public boolean item() {
            return this != DEFAULT && this != EMPTY;
        }
    }

    /** 左键 / 右键的按法（面板左键循环 无 → 长按 → 点按）：点按 = 按一下（作者 11-07），长按 = 一直按住 */
    public enum Press {
        NONE("无"), HOLD("长按"), TAP("点按");

        private final String label;

        Press(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 跳跃键：默认由兵决定；长按空格；不跳明确松开空格。OFF 追加以保留既有选项顺序 */
    public enum Jump {
        DEFAULT("默认"), HOLD("长按"), OFF("不跳");

        private final String label;

        Jump(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 蹲键：默认由兵决定；点按全军同拍；长按潜行；不蹲明确松开潜行 */
    public enum Crouch {
        DEFAULT("默认"), TAP("点按"), HOLD("长按"), OFF("不蹲");

        private final String label;

        Crouch(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 水平朝向（stance_v3 §5）：不管｜固定方位｜朝首领｜背对首领｜与首领同向｜朝指针方块｜朝某玩家 */
    public enum Facing {
        DEFAULT("不管"), PLUS_X("+X"), PLUS_Z("+Z"), MINUS_X("−X"), MINUS_Z("−Z"), LEADER("朝首领"), AWAY("背对首领"), SAME("与首领同向"), BLOCK("朝指针方块"),
        PLAYER("朝某玩家");

        private final String label;

        Facing(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        /** 世界固定方向的原版 yaw（+Z = 0、−X = 90、−Z = 180、+X = −90）；不是固定方向为 NaN */
        public double fixedYaw() {
            return switch (this) {
                case PLUS_X -> -90;
                case PLUS_Z -> 0;
                case MINUS_X -> 90;
                case MINUS_Z -> 180;
                default -> Double.NaN;
            };
        }
    }

    /** 阵型（仪式第二批；面板暂不放，代码留着） */
    public enum Formation {
        KEEP, LINE, COLUMN, SQUARE, CIRCLE
    }

    /** 方块坐标（朝指针方块：确认时首领准星指着的那一格） */
    public record Block(int x, int y, int z) {
        public Vec3 centre() {
            return new Vec3(x + 0.5, y + 0.5, z + 0.5);
        }

        String token() {
            return x + "," + y + "," + z;
        }

        static Block parse(String t) {
            if (t == null) return null;
            String[] p = t.split(",");
            if (p.length != 3) return null;
            try {
                return new Block(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()));
            } catch (NumberFormatException bad) {
                return null;
            }
        }
    }

    /** 高低角「不管」；有值时 −90…+90 度，正 = 抬头（面板每格 PITCH_STEP） */
    public static final int NO_PITCH = Integer.MIN_VALUE, PITCH_MAX = 90, PITCH_STEP = 15;
    /** 阵型间距（格）：默认与上下限（AI 助手代定 11-07） */
    public static final int SPACING_DEFAULT = 2, SPACING_MIN = 1, SPACING_MAX = 6;
    public static final Ceremony DEFAULT = new Ceremony(Press.NONE, Press.NONE, Jump.DEFAULT, Crouch.DEFAULT, NO_PITCH, Facing.DEFAULT, null, null, null,
            Formation.KEEP, SPACING_DEFAULT, 0);
    /** 按键的项（ceremony equip 的 left / right / jump / crouch） */
    public static final java.util.Set<String> KEY_KEYS = java.util.Set.of("left", "right", "jump", "crouch");
    /** 朝向的项（ceremony look） */
    public static final java.util.Set<String> LOOK_KEYS = java.util.Set.of("facing", "faceBlock", "facePlayer", "facePlayerName", "pitch");

    public static final int MAX_COLUMNS = 27;

    public Ceremony(Press left, Press right, Jump jump, Crouch crouch, int pitch, Facing facing,
                    Block faceBlock, String facePlayer, String facePlayerName, Formation formation, int spacing) {
        this(left, right, jump, crouch, pitch, facing, faceBlock, facePlayer, facePlayerName, formation, spacing, 0);
    }

    public Ceremony {
        if (left == null || right == null || jump == null || crouch == null || facing == null || formation == null)
            throw new IllegalArgumentException("ceremony setting null");
        if (left != Press.NONE && right != Press.NONE) throw new IllegalArgumentException("left and right keys are mutually exclusive");
        if (pitch != NO_PITCH) pitch = Math.clamp(pitch, -PITCH_MAX, PITCH_MAX);
        spacing = Math.clamp(spacing, SPACING_MIN, SPACING_MAX);
        columns = Math.clamp(columns, 0, MAX_COLUMNS);
    }

    /** 有朝向设置（朝向或高低角不是不管） */
    public boolean sight() {
        return facing != Facing.DEFAULT || pitch != NO_PITCH;
    }

    /** 生效的设置都是默认（W5 P1-IW）：朝向不是朝方块 / 朝玩家时，记着的方块 / 玩家不算 */
    public boolean isDefault() {
        return DEFAULT.equals(new Ceremony(left, right, jump, crouch, pitch, facing, facing == Facing.BLOCK ? faceBlock : null,
                facing == Facing.PLAYER ? facePlayer : null, facing == Facing.PLAYER ? facePlayerName : null, formation, spacing, columns));
    }

    /** 按着的那个键（左 / 右；都没按为 null） */
    public Press key() {
        return left != Press.NONE ? left : right != Press.NONE ? right : null;
    }

    /** 按键与朝向都清回默认（ceremony cancel；阵型留着） */
    public Ceremony cleared() {
        return new Ceremony(Press.NONE, Press.NONE, Jump.DEFAULT, Crouch.DEFAULT, NO_PITCH, Facing.DEFAULT, null, null, null, formation, spacing, columns);
    }

    /** 设左键按法；左右键互斥：设成不是无时右键回无 */
    public Ceremony withLeft(Press p) {
        return new Ceremony(p, p == Press.NONE ? right : Press.NONE, jump, crouch, pitch, facing, faceBlock, facePlayer, facePlayerName, formation, spacing, columns);
    }

    /** 设右键按法；左右键互斥：设成不是无时左键回无 */
    public Ceremony withRight(Press p) {
        return new Ceremony(p == Press.NONE ? left : Press.NONE, p, jump, crouch, pitch, facing, faceBlock, facePlayer, facePlayerName, formation, spacing, columns);
    }

    public Ceremony withJump(Jump j) {
        return new Ceremony(left, right, j, crouch, pitch, facing, faceBlock, facePlayer, facePlayerName, formation, spacing, columns);
    }

    public Ceremony withCrouch(Crouch c) {
        return new Ceremony(left, right, jump, c, pitch, facing, faceBlock, facePlayer, facePlayerName, formation, spacing, columns);
    }

    /** 高低角（度，正 = 抬头；NO_PITCH = 不管） */
    public Ceremony withPitch(int deg) {
        return new Ceremony(left, right, jump, crouch, deg, facing, faceBlock, facePlayer, facePlayerName, formation, spacing, columns);
    }

    public Ceremony withFacing(Facing f) {
        return new Ceremony(left, right, jump, crouch, pitch, f, faceBlock, facePlayer, facePlayerName, formation, spacing, columns);
    }

    public Ceremony withFaceBlock(Block b) {
        return new Ceremony(left, right, jump, crouch, pitch, facing, b, facePlayer, facePlayerName, formation, spacing, columns);
    }

    /** 朝某玩家：UUID 字符串 + 显示名 */
    public Ceremony withFacePlayer(String uuid, String name) {
        return new Ceremony(left, right, jump, crouch, pitch, facing, faceBlock, uuid, name, formation, spacing, columns);
    }

    public Ceremony withFormation(Formation f) {
        return new Ceremony(left, right, jump, crouch, pitch, facing, faceBlock, facePlayer, facePlayerName, f, spacing, columns);
    }

    public Ceremony withColumns(int n) {
        return new Ceremony(left, right, jump, crouch, pitch, facing, faceBlock, facePlayer, facePlayerName, formation, spacing, n);
    }

    public Ceremony withSpacing(int d) {
        return new Ceremony(left, right, jump, crouch, pitch, facing, faceBlock, facePlayer, facePlayerName, formation, d, columns);
    }

    /** 命令 / 存档里的写法：小写枚举名；不认识为 null */
    public static <E extends Enum<E>> E parse(Class<E> type, String token) {
        if (token == null) return null;
        try {
            return Enum.valueOf(type, token.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    public static String token(Enum<?> e) {
        return e.name().toLowerCase(Locale.ROOT);
    }

    /** 高低角的写法：default 或 −90…90 的整数（度）；认不出为 null */
    public static Integer parsePitch(String t) {
        if (t == null) return null;
        if (t.equals("default")) return NO_PITCH;
        try {
            int v = Integer.parseInt(t.trim());
            return v < -PITCH_MAX || v > PITCH_MAX ? null : v;
        } catch (NumberFormatException bad) {
            return null;
        }
    }

    public static String pitchToken(int pitch) {
        return pitch == NO_PITCH ? "default" : String.valueOf(pitch);
    }

    public static String pitchLabel(int pitch) {
        if (pitch == NO_PITCH) return "不管";
        return pitch == 0 ? "平视 0°" : (pitch > 0 ? "抬头 " : "低头 ") + Math.abs(pitch) + "°";
    }

    /** 朝向的显示（朝某玩家带名字） */
    public String facingLabel() {
        if (facing == Facing.PLAYER) return "朝 " + (facePlayerName == null ? "?" : facePlayerName);
        if (facing == Facing.BLOCK && faceBlock != null) return "朝方块 " + faceBlock.token();
        return facing.label();
    }

    /**
     * 一项设置（命令 ceremony equip 的按键项、ceremony look 的朝向项；存档也按这些读）；项或值认不出为 null。
     * 项：left / right（none|hold|tap）、jump（default|hold|off）、crouch（default|tap|hold|off）、pitch、facing、faceBlock（x,y,z）、facePlayer（uuid）、
     * facePlayerName、formation、spacing、columns
     */
    public Ceremony set(String key, String value) {
        return switch (key) {
            case "left", "right" -> {
                Press p = parse(Press.class, value);
                yield p == null ? null : key.equals("left") ? withLeft(p) : withRight(p);
            }
            case "jump" -> {
                Jump j = parse(Jump.class, value);
                yield j == null ? null : withJump(j);
            }
            case "crouch" -> {
                Crouch c = parse(Crouch.class, value);
                yield c == null ? null : withCrouch(c);
            }
            case "pitch" -> {
                Integer d = parsePitch(value);
                yield d == null ? null : withPitch(d);
            }
            case "facing" -> {
                Facing f = parse(Facing.class, value);
                yield f == null ? null : withFacing(f);
            }
            case "faceBlock" -> {
                Block b = Block.parse(value);
                yield b == null ? null : withFaceBlock(b);
            }
            case "facePlayer" -> withFacePlayer(value, facePlayerName);
            case "facePlayerName" -> withFacePlayer(facePlayer, value);
            case "formation" -> {
                Formation f = parse(Formation.class, value);
                yield f == null ? null : withFormation(f);
            }
            case "spacing", "columns" -> {
                try {
                    int d = Integer.parseInt(value);
                    if (key.equals("columns")) yield d < 0 || d > MAX_COLUMNS ? null : withColumns(d);
                    yield d < SPACING_MIN || d > SPACING_MAX ? null : withSpacing(d);
                } catch (NumberFormatException bad) {
                    yield null;
                }
            }
            default -> null;
        };
    }

    /** 不是默认的项写成 &lt;项&gt; &lt;值&gt; 对（DEFAULT 为空表） */
    public java.util.List<String> args() {
        java.util.List<String> a = new java.util.ArrayList<>();
        Ceremony d = DEFAULT;
        if (left != d.left) a.addAll(java.util.List.of("left", token(left)));
        if (right != d.right) a.addAll(java.util.List.of("right", token(right)));
        if (jump != d.jump) a.addAll(java.util.List.of("jump", token(jump)));
        if (crouch != d.crouch) a.addAll(java.util.List.of("crouch", token(crouch)));
        if (pitch != d.pitch) a.addAll(java.util.List.of("pitch", pitchToken(pitch)));
        if (facing != d.facing) a.addAll(java.util.List.of("facing", token(facing)));
        if (faceBlock != null) a.addAll(java.util.List.of("faceBlock", faceBlock.token()));
        if (facePlayer != null) a.addAll(java.util.List.of("facePlayer", facePlayer));
        if (facePlayerName != null) a.addAll(java.util.List.of("facePlayerName", facePlayerName));
        if (formation != d.formation) a.addAll(java.util.List.of("formation", token(formation)));
        if (columns != d.columns) a.addAll(java.util.List.of("columns", String.valueOf(columns)));
        if (spacing != d.spacing) a.addAll(java.util.List.of("spacing", String.valueOf(spacing)));
        return a;
    }

    /** 按键的项（ceremony equip 发的那一半） */
    public java.util.List<String> keyArgs() {
        return java.util.List.of("left", token(left), "right", token(right), "jump", token(jump), "crouch", token(crouch));
    }

    /** 朝向的项（ceremony look 发的那一半；朝某玩家 / 朝指针方块带上对象） */
    public java.util.List<String> lookArgs() {
        java.util.List<String> a = new java.util.ArrayList<>(java.util.List.of("facing", token(facing), "pitch", pitchToken(pitch)));
        if (facing == Facing.BLOCK && faceBlock != null) a.addAll(java.util.List.of("faceBlock", faceBlock.token()));
        if (facing == Facing.PLAYER && facePlayer != null) {
            a.addAll(java.util.List.of("facePlayer", facePlayer));
            if (facePlayerName != null) a.addAll(java.util.List.of("facePlayerName", facePlayerName));
        }
        return a;
    }

    public JsonObject json() {
        JsonObject o = new JsonObject();
        java.util.List<String> a = args();
        for (int i = 0; i + 1 < a.size(); i += 2) o.addProperty(a.get(i), a.get(i + 1));
        return o;
    }

    /** 读存档（stance v3 写法）：逐项按 set 解析，认不出的项 / 值跳过；左右键都按着时留左键 */
    public static Ceremony read(JsonElement e) {
        if (!(e instanceof JsonObject o)) return DEFAULT;
        Ceremony k = DEFAULT;
        String[] order = {"right", "left", "jump", "crouch", "pitch", "facing", "faceBlock", "facePlayer", "facePlayerName", "formation", "spacing", "columns"};
        for (String key : order) {
            if (!(o.get(key) instanceof JsonPrimitive p)) continue;
            Ceremony next = k.set(key, p.getAsString());
            if (next != null) k = next;
        }
        return k;
    }

    private static <T> T or(T v, T d) {
        return v == null ? d : v;
    }

    private static String str(JsonObject o, String k) {
        return o.get(k) instanceof JsonPrimitive p && p.isString() ? p.getAsString() : null;
    }
}
