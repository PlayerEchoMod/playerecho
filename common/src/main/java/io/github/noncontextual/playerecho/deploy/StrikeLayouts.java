package io.github.noncontextual.playerecho.deploy;

import io.github.noncontextual.playerecho.brain.core.Rng;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * NULL Strike 的门位布局表，来自数据包（tools/extract_layouts.py 生成 nullstrike_layouts.json）。
 * face：1 = 框在落脚点北侧（z-2），2 = 东（x+2），3 = 南（z+2），4 = 西（x-2）。
 */
public final class StrikeLayouts {
    public static final String[] SHAPES = {"square", "circle", "square2", "circle2", "spiral", "random"};

    public record Site(int dx, int dz, int face) {}

    public record Layout(int bound, List<Site> sites) {}

    private static JsonObject layouts;
    private static int[][] near;

    private StrikeLayouts() {}

    private static synchronized void load() {
        if (layouts != null) return;
        try (InputStream in = StrikeLayouts.class.getResourceAsStream("/fakesoldiers/nullstrike_layouts.json");
             Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
            JsonArray n = root.getAsJsonArray("near");
            int[][] parsed = new int[n.size()][];
            for (int i = 0; i < n.size(); i++) {
                JsonArray e = n.get(i).getAsJsonArray();
                parsed[i] = new int[]{e.get(0).getAsInt(), e.get(1).getAsInt(), e.get(2).getAsInt(), e.get(3).getAsInt()};
            }
            near = parsed;
            layouts = root.getAsJsonObject("layouts");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** random 形状每次随机取 8 个预生成变体之一，同数据包 */
    public static Layout get(String shape, int gates, Rng rng) {
        load();
        String key = shape.equals("random") ? gates + "_" + (1 + rng.nextInt(8)) : String.valueOf(gates);
        JsonObject o = layouts.getAsJsonObject(shape).getAsJsonObject(key);
        List<Site> sites = new ArrayList<>();
        for (var p : o.getAsJsonArray("pts")) {
            JsonArray a = p.getAsJsonArray();
            sites.add(new Site(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()));
        }
        return new Layout(o.get("bound").getAsInt(), sites);
    }

    /**
     * random 形状的一层：重新抽一个变体，整体旋转 rot × 90°（绕中心顺时针，从上往下看）、mirror 时先按 x 翻转；门向跟着转
     * （4n①：数据包只有 8 个变体，各层共用一个时门位看起来是固定的）
     */
    static List<Site> randomLayer(int gates, Rng rng) {
        List<Site> sites = get("random", gates, rng).sites();
        int rot = rng.nextInt(4);
        boolean mirror = rng.nextBoolean();
        List<Site> out = new ArrayList<>(sites.size());
        for (Site s : sites) out.add(transform(s, rot, mirror));
        return out;
    }

    /** face 编号 1 北 / 2 东 / 3 南 / 4 西；(dx, dz) 绕原点顺时针转 90° = (−dz, dx)，北 → 东 */
    static Site transform(Site s, int rot, boolean mirror) {
        int dx = mirror ? -s.dx() : s.dx(), dz = s.dz(), face = s.face();
        if (mirror && (face == 2 || face == 4)) face = 6 - face;
        for (int i = 0; i < rot; i++) {
            int t = dx;
            dx = -dz;
            dz = t;
            face = face % 4 + 1;
        }
        return new Site(dx, dz, face);
    }

    /** 邻近候选 [dx, dy, dz, 仅非地表模式]，按尝试顺序 */
    public static int[][] near() {
        load();
        return near;
    }
}
