package io.github.noncontextual.playerecho.brain.control;

import io.github.noncontextual.playerecho.brain.core.*;

/** WATER1226 */
public final class BucketUse {
    private BucketUse() {}

    public static boolean held(Snapshot s, String item) {
        int slot = s.inv.selected;
        return slot >= 0 && slot < 9 && (item.equals(s.inv.hotbarItems[slot]) || s.inv.slotOf(item) == slot);
    }

    public static boolean aligned(Snapshot s, Vec3 cell) {
        var me = s.self;
        Vec3 ray = Ballistics.direction(me.yaw, me.pitch);
        if (ray.y() >= 0) return false;
        double distance = (cell.y() - me.eye.y()) / ray.y();
        return distance >= 0 && distance <= Ballistics.REACH && cell.equals(WaterFlow.cell(
                me.eye.add(ray.scale(distance)).add(new Vec3(0, 1e-6, 0))));
    }

    public static Intent pour(IntentOwner run, Vec3 aim, boolean click) {
        return pour(run, ItemIds.WATER_BUCKET, aim, click);
    }

    public static Intent pour(IntentOwner run, String bucket, Vec3 aim, boolean click) {
        return Intent.of(run).put(Channel.HOTBAR, bucket)
                .put(Channel.LOOK, Aim.steady(aim)).put(Channel.MOUSE_L, Button.RELEASE)
                .put(Channel.MOUSE_R, click ? Button.CLICK : Button.RELEASE);
    }

    public static final class Scoop {
        private final int gap;
        private final Fluid fluid;
        private ItemUse use;

        public Scoop(int gap) {
            this(gap, Fluid.WATER);
        }

        public Scoop(int gap, Fluid fluid) {
            this.fluid = fluid;
            this.gap = gap;
        }

        public boolean pending() {
            return use != null && !use.finished() && use.phase() == ItemUse.Phase.WAIT;
        }

        public boolean received(Snapshot s, IntentOwner run) {
            if (!pending()) return false;
            use.tick(s, run, null, false);
            return use.finished() && use.result().done();
        }

        public Intent aim(Snapshot s, IntentOwner run, Vec3 source, PlaceProbe probe) {
            boolean aligned = !pending() && held(s, ItemIds.BUCKET) && !s.self.crosshairInteractive && probe.drainsNow(source);
            return aim(s, run, source, aligned);
        }

        public Intent aim(Snapshot s, IntentOwner run, Vec3 source, boolean aligned) {
            if (use == null || use.finished())
                use = ItemUse.toss(ItemIds.BUCKET, x -> x.inv.count(fluid.bucket), gap, null);
            Intent it = pending() ? null : use.tick(s, run, () -> ItemIds.BUCKET, aligned && held(s, ItemIds.BUCKET));
            if (it == null) it = Intent.of(run).put(Channel.HOTBAR, ItemIds.BUCKET).put(Channel.MOUSE_R, Button.RELEASE);
            return it.put(Channel.LOOK, Aim.steady(source)).put(Channel.MOUSE_L, Button.RELEASE);
        }
    }
}
