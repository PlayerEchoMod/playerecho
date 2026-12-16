package io.github.noncontextual.playerecho.brain.core;

/**
 * Boss 军锁定期间被别的敌人近身打中时的反应（作者 11-19，每兵一种，习惯 bossLock.onHit）：
 * <ul>
 * <li>IGNORE：不还手，只追锁定目标；</li>
 * <li>RETALIATE：临时还手，对方离开近身范围或受击记录过期（这段时间它没再打中我）就回锁定目标；</li>
 * <li>NEAREST：近身的攻击者优先，离开近身范围才回锁定目标。</li>
 * </ul>
 * 只是目标层的一个分岔：候选（近身、在受击记录里、不是锁定目标的攻击者）由宿主从已有的受击记录里给，这里不扫实体。O(1)
 */
public final class LockReact {
    public enum Mode {
        IGNORE, RETALIATE, NEAREST;

        public static Mode of(String habit) {
            return switch (habit) {
                case "retaliate" -> RETALIATE;
                case "nearest" -> NEAREST;
                default -> IGNORE;
            };
        }
    }

    private int id = -1;

    /**
     * 每 tick 一次（只在锁定期间）。near：此刻在打的那名还在近身范围；recent：它还在受击记录里；candidate：近身受击记录里最近的一名攻击者（-1 = 没有）。
     * 返回这 tick 改打的实体编号，-1 = 打锁定目标
     */
    public int step(Mode mode, boolean near, boolean recent, int candidate) {
        if (mode == Mode.IGNORE) return id = -1;
        if (id >= 0 && !(near && (mode == Mode.NEAREST || recent))) id = -1;
        if (id < 0) id = candidate;
        return id;
    }

    public int current() {
        return id;
    }

    public void clear() {
        id = -1;
    }
}
