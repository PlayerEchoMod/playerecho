package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.move.BridgeQueue;
import io.github.noncontextual.playerecho.brain.core.DragonFront;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.phys.AABB;

/**
 * 栖息的龙打头站位的外壳（design/end_campaign.md §2.7）：从龙此刻的部件（body / head / 两个 wing）取几何，交给 DragonFront；
 * 地面按格往下找能站的面（EndRing.standable）
 */
public final class DragonStance {
    /** 能站的面从龙身体底往下找几格 */
    static final int GROUND_DOWN = 16, GROUND_UP = 4;

    private DragonStance() {}

    private static DragonFront.Box box(AABB b) {
        return new DragonFront.Box(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
    }

    private static Vec3 centre(EnderDragon d, String name) {
        for (EnderDragonPart part : d.getSubEntities()) if (part.name.equals(name)) {
            net.minecraft.world.phys.Vec3 c = part.getBoundingBox().getCenter();
            return new Vec3(c.x, c.y, c.z);
        }
        return null;
    }

    static List<DragonFront.Box> wings(EnderDragon d) {
        List<DragonFront.Box> out = new ArrayList<>(2);
        for (EnderDragonPart part : d.getSubEntities()) if (part.name.equals("wing")) out.add(box(part.getBoundingBox()));
        return out;
    }

    /** 这名兵在翅膀推飞区里（外扩 1 格，DragonFront.launchZone） */
    public static boolean inWing(ServerPlayer p, EnderDragon d) {
        return DragonFront.inWing(wings(d), box(p.getBoundingBox()));
    }

    /** 站得不对：在翅膀推飞区或头 / 脖子咬伤区里，或不在身体正前方的扇区 */
    static boolean bad(ServerPlayer p, EnderDragon d) {
        Vec3 body = centre(d, "body"), head = centre(d, "head");
        if (body == null || head == null) return false;
        return inWing(p, d) || DragonFront.inBite(bites(d), box(p.getBoundingBox())) || !DragonFront.inFront(body, head, p.getX(), p.getZ());
    }

    private static DragonFront.Box partBox(EnderDragon d, String name) {
        for (EnderDragonPart part : d.getSubEntities()) if (part.name.equals(name)) return box(part.getBoundingBox());
        return null;
    }

    private static List<DragonFront.Box> bites(EnderDragon d) {
        List<DragonFront.Box> out = new ArrayList<>(2);
        for (EnderDragonPart part : d.getSubEntities()) if (part.name.equals("head") || part.name.equals("neck")) out.add(box(part.getBoundingBox()));
        return out;
    }

    /** 打头的站位（脚的点）；找不到为 null */
    static net.minecraft.world.phys.Vec3 spot(ServerPlayer p, EnderDragon d, double reach) {
        Vec3 body = centre(d, "body");
        DragonFront.Box head = partBox(d, "head");
        if (body == null || head == null) return null;
        ServerLevel w = p.level();
        io.github.noncontextual.playerecho.brain.mech.McBlockGrid g = new io.github.noncontextual.playerecho.brain.mech.McBlockGrid(p, pos -> false, false);
        Vec3 s = DragonFront.spot(body, head, bites(d), wings(d), (x, z, nearY) -> standY(w, g, x, z, nearY), new Vec3(p.getX(), p.getY(), p.getZ()), reach);
        return s == null ? null : new net.minecraft.world.phys.Vec3(s.x(), s.y(), s.z());
    }

    /** (x, z) 那一列从 nearY + GROUND_UP 往下 GROUND_DOWN 格里第一个能站的脚高，且不是窄地（BridgeQueue.narrowAny，窄桥 / 宽 ≤ 2 的边）；没有为 NaN */
    private static double standY(ServerLevel w, io.github.noncontextual.playerecho.brain.mech.McBlockGrid g, double x, double z, double nearY) {
        int bx = Mth.floor(x), bz = Mth.floor(z), y0 = Mth.floor(nearY + 0.01);
        for (int y = y0 + GROUND_UP; y >= y0 - GROUND_DOWN; y--) {
            if (!EndRing.standable(w, bx, y, bz)) continue;
            return BridgeQueue.narrowUpTo2(g, maxFall(), bx, y, bz) ? Double.NaN : y;
        }
        return Double.NaN;
    }

    private static int maxFall() {
        return io.github.noncontextual.playerecho.brain.data.NullTuning.get().nav.maxFall();
    }
}
