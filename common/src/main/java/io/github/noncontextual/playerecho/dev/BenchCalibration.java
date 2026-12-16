package io.github.noncontextual.playerecho.dev;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * 重锤（鞘翅 + 烟花 + 风弹 + 锤）打法的分布校准（作者 11-05「烟花锤可能没有，就用历史数据」）：标准 kit 对打覆盖不全，兵这边在评测台上
 * 采样，作者那边从历史录像（10-29 等）取同口径的数，逐项比分位数。现在只有兵这边；作者数据放 &lt;bench 目录&gt;/owner/mace.json，
 * 格式与接入步骤见 docs/TODO.md「PvP 评测台」。判据（差多少算不像）未定，compare 只并排列数、不下结论。
 * <p>
 * 口径：一段飞行 = 离地到落地；起飞高度 = 这段最高点 − 起飞前最后站着的高度（升不到 MIN_RISE 格的普通跳不记）；
 * 出锤 = 空中手持重锤的近战命中，俯冲角 = 上一 tick 位移的向下角（度，向下为正），出锤时机 = 起飞后第几 tick，另记出锤时的摔落距离。
 */
public final class BenchCalibration {
    static final double MIN_RISE = 2.0;
    static final String[] KEYS = {"takeoffHeight", "diveAngle", "strikeTicks", "strikeFall"};

    final List<Double> takeoffHeight = new ArrayList<>(), diveAngle = new ArrayList<>(), strikeTicks = new ArrayList<>(), strikeFall = new ArrayList<>();
    public int flights, glides, strikes;

    private boolean air, counted, glided;
    private double standY = Double.NaN, groundY, peakY;
    private int t0;

    /** 每 tick（参战者是锤 kit 的兵）：离地记起飞点，空中记最高点与是否开过鞘翅，落地收一段 */
    public void tick(ServerPlayer p, int t) {
        double y = p.getY();
        if (p.onGround()) {
            if (air && !counted && peakY - groundY >= MIN_RISE) record();
            air = false;
            standY = y;
            return;
        }
        if (!air) {
            air = true;
            counted = glided = false;
            groundY = Double.isNaN(standY) ? y : standY;
            peakY = y;
            t0 = t;
        }
        peakY = Math.max(peakY, y);
        if (p.isFallFlying()) glided = true;
    }

    /** 空中手持重锤的近战命中（BenchRecorder 在伤害事件里调） */
    public void strike(ServerPlayer p, Vec3 motion, int t) {
        if (!air) return;
        strikes++;
        diveAngle.add(Math.toDegrees(Math.atan2(-motion.y, Math.hypot(motion.x, motion.z))));
        strikeTicks.add((double) (t - t0));
        strikeFall.add((double) p.fallDistance);
        if (!counted && peakY - groundY >= MIN_RISE) record();
    }

    private void record() {
        takeoffHeight.add(peakY - groundY);
        flights++;
        if (glided) glides++;
        counted = true;
    }

    private List<Double> get(String key) {
        return switch (key) {
            case "takeoffHeight" -> takeoffHeight;
            case "diveAngle" -> diveAngle;
            case "strikeTicks" -> strikeTicks;
            default -> strikeFall;
        };
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("flights", flights);
        o.addProperty("glides", glides);
        o.addProperty("strikes", strikes);
        for (String k : KEYS) {
            JsonArray a = new JsonArray();
            for (double v : get(k)) a.add(Math.round(v * 100) / 100.0);
            o.add(k, a);
        }
        return o;
    }

    public static double quantile(List<Double> v, double q) {
        if (v.isEmpty()) return Double.NaN;
        List<Double> s = new ArrayList<>(v);
        s.sort(null);
        return s.get(Math.min(s.size() - 1, (int) Math.floor(q * (s.size() - 1) + 0.5)));
    }

    private static String q3(List<Double> v) {
        return v.isEmpty() ? "n=0" : String.format(Locale.ROOT, "n=%d q10/50/90=%.1f/%.1f/%.1f", v.size(), quantile(v, 0.1), quantile(v, 0.5), quantile(v, 0.9));
    }

    public String summary(String who) {
        return String.format(Locale.ROOT, "[bench] mace calibration %s flights=%d (elytra %d) strikes=%d | takeoffHeight %s | diveAngle %s | strikeTicks %s | strikeFall %s",
                who, flights, glides, strikes, q3(takeoffHeight), q3(diveAngle), q3(strikeTicks), q3(strikeFall));
    }

    /** 作者录像数据的位置（docs/TODO.md「PvP 评测台」） */
    static Path ownerFile() {
        return BenchStats.dir().resolve("owner").resolve("mace.json");
    }

    /** 与作者数据并排列分位数；作者数据还没接入时返回一行说明 */
    public List<String> compare() {
        Path f = ownerFile();
        List<String> out = new ArrayList<>();
        if (!Files.isRegularFile(f)) {
            out.add("[bench] mace calibration: 对局录像数据未接入（放 " + f + "，格式见 docs/TODO.md「PvP 评测台」）");
            return out;
        }
        JsonObject owner;
        try {
            owner = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            out.add("[bench] mace calibration: 读 " + f + " 失败：" + e);
            return out;
        }
        for (String k : KEYS) {
            List<Double> o = new ArrayList<>();
            if (owner.get(k) instanceof JsonArray a) for (JsonElement e : a) o.add(e.getAsDouble());
            out.add(String.format(Locale.ROOT, "[bench] mace calibration %s bot %s | owner %s", k, q3(get(k)), q3(o)));
        }
        return out;
    }
}
