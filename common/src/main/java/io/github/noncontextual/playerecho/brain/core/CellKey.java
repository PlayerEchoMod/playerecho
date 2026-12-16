package io.github.noncontextual.playerecho.brain.core;

/** 方块坐标打包成一个 long（x、z 各 26 位，y 12 位）：寻路（nav/Moves）与预约表（route/Reservations）共用同一种键 */
public final class CellKey {
    private CellKey() {}

    public static long pack(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | (y & 0xFFFL);
    }

    /**
     * 一列（x, z）打包成 long：高 32 位 x、低 32 位 z。预约表（Reservations / PillarClaims）写、McBlockGrid 的 reserved / claimed 谓词读的是同一种键，
     * 只许经这里编码（AG1128 R4，D-T8；ArchitectureGuardTest.columnKeyOnlyInCellKey）
     */
    public static long column(int x, int z) {
        return (long) x << 32 | (z & 0xFFFFFFFFL);
    }

    public static int unpackX(long p) {
        return (int) (p >> 38);
    }

    public static int unpackY(long p) {
        return (int) (p << 52 >> 52);
    }

    public static int unpackZ(long p) {
        return (int) (p << 26 >> 38);
    }
}
