package io.github.noncontextual.playerecho.brain.control.nav;

import io.github.noncontextual.playerecho.brain.control.route.WaterDepth;
import io.github.noncontextual.playerecho.brain.core.FallModel;

import java.util.function.Supplier;

/** 寻路对世界的只读查询（docs/NAVIGATION.md §11）；实现在 mech 包 */
public interface BlockGrid extends WaterDepth.Cells {
    /** BF1127 G3：全服共享视图的世界键（ReachCache）；这名兵私有的视图（放开的门格、当墙的列、虚拟挖 / 放）为 null */
    default Object worldKey() {
        return null;
    }

    /** BF1127 G3 */
    default long gameTime() {
        return 0;
    }

    /** BF1127 G2：读世界（没命中缓存）的累计次数，测量用 */
    default long worldReads() {
        return 0;
    }

    int NO_BREAK = Integer.MAX_VALUE;

    /** One synchronous read-only slice; implementations may reuse geometry only until this returns. */
    default <T> T readOnly(Supplier<T> action) {
        return action.get();
    }

    /** Geometry for one future BREAK node, without changing the world or shared classifications. */
    default <T> T afterBreaking(long[] removed, Supplier<T> action) {
        return action.get();
    }

    /** 这一格的分类位（Cell） */
    int cell(int x, int y, int z);

    /** 游泳格（SwimSurface.swimCell；route/WaterDepth 经它读） */
    @Override
    default boolean swimCell(int x, int y, int z) {
        return SwimSurface.swimCell(this, x, y, z);
    }

    /** 含水（Cell.WATER；route/WaterDepth 经它读） */
    @Override
    default boolean waterCell(int x, int y, int z) {
        return Cell.has(cell(x, y, z), Cell.WATER);
    }

    /** Between slices: a previously unavailable terrain region became readable, invalidating closed frontier edges. */
    default boolean readinessChanged() {
        return false;
    }

    /**
     * (x, y − 1, z) 起往下连着几格是纯空气（分类恰为 Cell.OPEN，且不是这名兵放开的门格），最多数到 max。
     * 往下找落点的两处（Moves.descend、fallLoss）用它跳过悬空段：一串纯空气里除最下面一格外，每格都不可站、身体能过、不是水，逐格判的结果已知。
     * 实现可以按列记住（McBlockGrid）；默认逐格数
     */
    default int airBelow(int x, int y, int z, int max) {
        int n = 0;
        while (n < max && cell(x, y - 1 - n, z) == Cell.OPEN && !terminal(x, y - 1 - n, z)) n++;
        return n;
    }

    /**
     * 这次规划许不许「悬空直线搭过去」（PathSearch.voidAhead）：身边有队友正在搭路时不许——跟在别人后面的兵照旧排队 / 走侧路，
     * 不另起一条直线（真人也是：前面有人在搭就跟着或在旁边搭，自己站在一处悬空的地方才自己搭过去）。默认许
     */
    default boolean straightOverVoid() {
        return true;
    }

    /** 悬空直线搭过去时各兵的道往两边散开多宽（格，一侧）；0 = 都走直线。宿主按跟着这名首领的兵数给（人多散得开） */
    default double laneSpread() {
        return 0;
    }

    /** Feet/head clearance and actual support, including water, ladder tops and partial blocks. */
    default boolean standable(int x, int y, int z) {
        int f=cell(x,y,z);
        // 游泳（swimming.md §B）：潜水者在水里按游泳姿态（一格高）的节点规则，一串游泳格只有最上面那格
        if(Cell.has(f,Cell.WATER)&&!Cell.has(f,Cell.CLIMB)&&SwimSurface.diver(this)&&SwimSurface.swimCell(this,x,y,z))return SwimSurface.swimNode(this,x,y,z);
        if(!Cell.feet(f)||!Cell.head(cell(x,y+1,z)))return false;
        // 先用格分类判有没有可能的支撑，再做身体扫掠（一次读 36 格）：下面各分支都不成立时结果必是 false，与扫掠无关。
        // 悬空的格（搭路搜索里往下找落点 maxFallWater 格 × 8 向、fallLoss 再 64 格）以前每格都扫一遍，40 兵同时搭路时一 tick 约 190 ms（作者 11-13 三版录像）
        int below=cell(x,y-1,z);
        if(!Cell.has(f,Cell.CLIMB)&&!Cell.has(f,Cell.WATER)&&!Cell.has(f,Cell.LOW)&&!Cell.has(below,Cell.CLIMB)&&!Cell.floor(below)&&!Cell.has(below,Cell.TALL))return false;
        if(!bodyClear(x,y,z))return false;
        if(Cell.has(f,Cell.CLIMB))return true;
        // W1（nav_batch3 §2）：一列水只有水面那格是节点，bot 不潜
        if(Cell.has(f,Cell.WATER))return !SwimSurface.submerged(this,x,y,z);
        if(Cell.has(cell(x,y-1,z),Cell.CLIMB))return true;
        if(Cell.has(f,Cell.LOW))return true;
        return Cell.floor(cell(x,y-1,z))||Cell.has(cell(x,y-1,z),Cell.TALL)&&standY(x,y,z)>y+1e-6;
    }

    /** Hazardous floor or cardinal neighbor at feet/head height; portal frames are not hazards. */
    default boolean danger(int x, int y, int z) {
        if (Cell.has(cell(x, y - 1, z), Cell.AVOID)) return true;
        for (int dy = -1; dy <= 1; dy++) {
            if (Cell.has(cell(x + 1, y + dy, z), Cell.AVOID) || Cell.has(cell(x - 1, y + dy, z), Cell.AVOID)
                    || Cell.has(cell(x, y + dy, z + 1), Cell.AVOID) || Cell.has(cell(x, y + dy, z - 1), Cell.AVOID)) return true;
        }
        return false;
    }

    /** 节点的实际支撑高度；纯网格的 LOW 默认对应半砖 / 薄雪，适配器按真实形状覆盖。 */
    default double standY(int x, int y, int z) {
        int c = cell(x, y, z);
        return y + (Cell.has(c, Cell.LOW) ? Cell.has(c, Cell.HIGH_LOW) ? 0.5 : 0.25 : 0);
    }

    /** 粗分类之外的身体净空（含邻格伸入的形状）。 */
    default boolean bodyClear(int x, int y, int z) {
        return !Cell.has(cell(x, y, z), Cell.LOW) || Cell.head(cell(x, y + 2, z));
    }

    /** 同高相邻节点之间的身体扫掠净空；用于平走、直线层及路径重验。 */
    default boolean walkClear(int x, int y, int z, int nx, int nz) {
        return true;
    }

    /** 相邻支撑面之间的上方身体扫掠；不替调用方判高差是否能走 / 跳。 */
    default boolean transitionClear(int x, int y, int z, int nx, int ny, int nz) {
        return bodyClear(x, y, z) && bodyClear(nx, ny, nz);
    }

    default boolean climbClear(int x, int y, int z, int ny) {
        return bodyClear(x, y, z) && bodyClear(x, ny, z);
    }

    /** 用背包里最快的一件、站在地上挖开预计要几 tick；不能挖、不该挖（§8 硬名单）返回 NO_BREAK */
    int breakTicks(int x, int y, int z);

    /**
     * 平走 (x, y, z) → (nx, y, nz) 时挡住身体扫掠的方块格（竖着的活板门、栅栏 / 墙 / 玻璃板伸进来的臂、开着的门板……，按真实碰撞形状）：
     * 第二阶段把它们当作这一步要挖的格（"门还有石栅栏"，作者 11-08）。没有、或有一格不能挖（徒手能开的门、栅栏门、硬名单）返回 null。默认不查
     */
    default long[] sweepBlockers(int x, int y, int z, int nx, int nz) {
        return null;
    }

    /**
     * 这名兵最近挖这一格失败过、还在冷却期（E3，作者 11-08「刚失败的边别马上又选回来」；AtomFailMemory 的 DIG，到期 failEdgeTicks）：
     * 规划不再挖它（同挖不动），有别的路就绕、没有就等冷却过了再试。默认没有
     */
    default boolean digFailed(long cell) {
        return false;
    }

    /**
     * 按挖的时候的姿态：afloat = 脚不着地（原版 ÷ 5），submerged = 眼睛在水里（原版 × 水下挖掘速度，默认 0.2）。
     * 默认按这两条原版默认倍率放大 {@link #breakTicks(int, int, int)}；McBlockGrid 按这名兵的实际属性算
     */
    default int breakTicks(int x, int y, int z, boolean afloat, boolean submerged) {
        int t = breakTicks(x, y, z);
        if (t == NO_BREAK || !afloat && !submerged) return t;
        long k = (long) t * (afloat ? 5 : 1) * (submerged ? 5 : 1);
        return k >= NO_BREAK ? NO_BREAK : (int) k;
    }

    /**
     * 脚或头在本次获准的同一扇门里（跟首领过门，portal_follow_2 §3.3）：碰到就传送，只能作终点。
     * 目标本身也是门格时，进入任一获准门格即完成；普通目标不能穿过它。默认没有。
     */
    default boolean terminal(int x, int y, int z) {
        return false;
    }

    /**
     * 这次搜索的游泳能力（docs/design/swimming.md §B）：null = 开关关（W1 原样）；dive = 按潜水者的节点规则并出潜入 / 上浮边；
     * budget / startWet = PathSearch 的气标签（一段换不了气的水下路最多多少 tick）。默认 null
     */
    default Swim.Caps swim() {
        return null;
    }

    /** 快捷栏里有能放的方块（搭路 / 垫高） */
    boolean hasBlocks();

    /**
     * 这名兵现在能开始疾跑（原版 ClientPlayerEntity：没失明且饱食度 &gt; 6 或可飞行）。不能疾跑时不规划 3 格坑（TODO 4zbh G3，运动学见 Moves.parkour）
     */
    default boolean canSprint() {
        return true;
    }

    /** 背包里（快捷栏 + 主区）能放的方块一共几块：搜索按它定块数预算（超了的边不生成，快用完时罚分上升）；默认 = 有就当无限 */
    default int blocks() {
        return hasBlocks() ? Integer.MAX_VALUE : 0;
    }

    /**
     * 往下走 k 格落到 (x, y, z)（脚的格）这一步算不算数（docs/NAVIGATION.md §3.4）。默认：k ≤ maxFall，或落点是水（任何高度）。
     * 适配器按落点方块（干草、蜂蜜、黏液、床、蛛网）和这名兵此刻的跳下规则覆盖
     */
    default boolean fallOk(int x, int y, int z, int k, int maxFall) {
        return k <= maxFall || Cell.has(cell(x, y, z), Cell.WATER);
    }

    /** 落到 (x, y, z)（脚的格）时的落点修正。默认普通落点 */
    default FallModel.Landing landing(int x, int y, int z) {
        return FallModel.Landing.NORMAL;
    }

    /** R1 风险项用的伤害模型与当前血量。默认没穿甲、20 血 */
    default FallModel fallModel() {
        return FallModel.BARE;
    }

    default double health() {
        return 20;
    }

    /** fallLoss 往下最多看几格（落差再大按致死算） */
    int FALL_SCAN = 64;

    /**
     * R1 风险项（first_principles_1104「R1 规格」2）：脚在 (x, y, z) 时失足往下掉，预计伤害占当前血量的比例（0–1）。
     * 往下找第一个可站格：落点是水、落差 ≤ maxFall 为 0；伤害按 fallModel() 与落点修正（现有摔落模型）。
     * 往下每格先比普通落点的伤害，已 ≥ 当前血量就不再往下看、按 1 算（扫描至多约血量 + 安全高度格，O(1)）；FALL_SCAN 格内没有落脚处也按 1
     */
    default double fallLoss(int x, int y, int z, int maxFall) {
        FallModel m = fallModel();
        double hp = health();
        if (hp <= 0) return 1;
        // 悬空段：第 1 到 air − 1 格是纯空气且下面还是纯空气，不是水、不可站，原循环只会走「继续往下」那一支；落差伤害随高度单调，段末不致死则段内都不致死
        int air = airBelow(x, y, z, FALL_SCAN);
        int from = 1;
        if (air >= 2) {
            int last = air - 1;
            if (last > maxFall && m.damage(last) >= hp) return 1;
            from = air;
        }
        for (int k = from; k <= FALL_SCAN; k++) {
            int c = cell(x, y - k, z);
            if (Cell.has(c, Cell.WATER)) return 0;
            boolean land = standable(x, y - k, z);
            if (!land && Cell.feet(c)) {
                if (k > maxFall && m.damage(k) >= hp) return 1;
                continue;
            }
            // 脚格本身挡着（站不进去的实心）：落在它顶上，落差少 1
            int d = land ? k : k - 1;
            if (d <= maxFall) return 0;
            return Math.min(1, m.damage(d, land ? landing(x, y - k, z) : FallModel.Landing.NORMAL) / hp);
        }
        return 1;
    }

    /**
     * 别的兵此刻站在 (x, z) 这一列或它的 4 邻列、脚高与 y 相差 ≤ 2（AC-EDGE-1：相邻两列同时垫高时碰撞箱互相推挤，柱顶没余量，录像 4 例邻兵贴身后掉下去）；
     * 第二阶段给这一格的垫高步骤加罚分。默认没有别人
     */
    default boolean crowded(int x, int y, int z) {
        return false;
    }

    /** 别的兵此刻的脚就在 (x, y, z) 这一格（脚高差 ≤ 1）：第二阶段走进这一格另加罚分（柱顶上撞人会被挤下去，AC-EDGE-1）。默认没有别人 */
    default boolean occupied(int x, int y, int z) {
        return false;
    }

    /** (x, z) 这一列被别的兵认领了垫柱（TR1208 F2，PillarClaims）：第二阶段垫高步骤加 Moves.CLAIMED，不禁止。默认没有 */
    default boolean claimedPillar(int x, int z) {
        return false;
    }

    /** 这一格最近垫高失败过（跳了几次放不下：邻列有人的碰撞箱挡着放块、头顶被挡）：这次搜索不在这里垫（AC-STUCK-3）。默认没有 */
    default boolean noPillar(int x, int y, int z) {
        return false;
    }

    /**
     * 走进脚高 y 这一格另加的代价（end_campaign §2.7：末地龙战时高处窄桥上暴露得越久越危险，路线尽早下降到返回门高度）。默认 0
     */
    default double heightCost(int y) {
        return 0;
    }

    /** 这名兵最近在 (x, y, z) → (nx, ny, nz) 这一步（kind）上失败过、还没到期：规划不用这条边（first_principles_1104 S3-1 B0）。默认没有 */
    default boolean failedEdge(int x, int y, int z, int nx, int ny, int nz, Moves.Kind kind) {
        return false;
    }

    /** R1126 H10：这一步另加的失败代价（FailMemory.penalty），+∞ = 做不到。默认按 failedEdge 加 FAILED */
    default double failPenalty(int x, int y, int z, int nx, int ny, int nz, Moves.Kind kind) {
        return failedEdge(x, y, z, nx, ny, nz, kind) ? Moves.FAILED : 0;
    }

    /** 这一步要放 / 挖的格里有最近放块失败的格（实体占着）。默认没有 */
    default boolean failedEdit(long[] edits) {
        return false;
    }

    /** 身体（脚、头）进 (x, y, z) 会碰到这名兵最近被困过、还是网的那一格（FailMemory.avoidCell）。默认没有 */
    default boolean avoidedWeb(int x, int y, int z) {
        return false;
    }

    /** 有未到期的失败边（没有时 Moves 不逐边查）。默认没有 */
    default boolean anyFailedEdge() {
        return false;
    }

    /** 可以规划砍开蛛网（S3-1 D2：本 tick 允许改地形；有没有剑 / 剪刀由 breakTicks ≤ maxBreakTicks 判）。默认不砍 */
    default boolean cutWebs() {
        return false;
    }

    /** replay_fix_1121 A1：挖这些格要等多久（tick，M7 DIG_FACE 的 expectedWait，按列）。默认 0 */
    default double digFaceWait(long[] edits) {
        return 0;
    }

    /** Temporary worksite avoidance for a candidate route; world collision remains unchanged. */
    default boolean reserved(int x, int z) {
        return false;
    }
}
