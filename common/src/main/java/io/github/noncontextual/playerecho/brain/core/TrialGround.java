package io.github.noncontextual.playerecho.brain.core;

/** TRADE1226 */
public final class TrialGround {
    public static final TrialGround EMPTY = new TrialGround(null, 0, 0, 0, 0, 0);

    private final TrialGround below;
    private final int x, y, z, height, from;

    private TrialGround(TrialGround below, int x, int y, int z, int height, int from) {
        this.below = below;
        this.x = x;
        this.y = y;
        this.z = z;
        this.height = height;
        this.from = from;
    }

    public TrialGround block(int x, int y, int z) {
        return column(x, y, z, 1);
    }

    TrialGround column(int x, int y, int z, int height) {
        return new TrialGround(this, x, y, z, height, 0);
    }

    public TrialGround web(int x, int y, int z, int from) {
        return new TrialGround(this, x, y, z, 0, from);
    }

    public boolean occupied(int x, int y, int z) {
        for (var cell = this; cell != EMPTY; cell = cell.below)
            if (cell.x == x && cell.z == z && y >= cell.y && y < cell.y + Math.max(1, cell.height)) return true;
        return false;
    }

    public double floor(double x, double y, double z) {
        double top = Double.NEGATIVE_INFINITY;
        for (var cell = this; cell != EMPTY; cell = cell.below)
            if (cell.height > 0 && cell.x == Math.floor(x) && cell.z == Math.floor(z) && cell.y + cell.height <= y)
                top = Math.max(top, cell.y + cell.height);
        return top;
    }

    public record Web(int x, int y, int z, int from) {}

    public Web webAt(Vec3 feet, double body, double tick) {
        var cell = contact(feet, body, false, tick);
        return cell == null ? null : new Web(cell.x, cell.y, cell.z, cell.from);
    }

    public boolean touches(Vec3 feet, double body, boolean solid, double tick) {
        return contact(feet, body, solid, tick) != null;
    }

    private TrialGround contact(Vec3 feet, double body, boolean solid, double tick) {
        double w = Ballistics.BODY_HALF_WIDTH;
        for (var cell = this; cell != EMPTY; cell = cell.below)
            if ((cell.height > 0) == solid && tick >= cell.from
                    && feet.x() + w > cell.x && feet.x() - w < cell.x + 1
                    && feet.z() + w > cell.z && feet.z() - w < cell.z + 1
                    && feet.y() + body > cell.y && feet.y() < cell.y + Math.max(1, cell.height)) return cell;
        return null;
    }

    boolean hasBlocks() {
        for (var cell = this; cell != EMPTY; cell = cell.below) if (cell.height > 0) return true;
        return false;
    }

    boolean shields(double x, double y, double z, Vec3 centre) {
        for (var cell = this; cell != EMPTY; cell = cell.below)
            if (cell.height > 0 && Blast.segmentHitsCell(x, y, z, centre.x(), centre.y(), centre.z(),
                    cell.x, cell.y, cell.z, cell.height)) return true;
        return false;
    }
}
