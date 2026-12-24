package io.github.noncontextual.playerecho.brain.data;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Set;

/**
 * AC-PARAM-12④ 打包一半（./gradlew jarLoadCheck，check 依赖它）：只用打包后的模组 jar + Gson 建类加载器，从 jar 里加载
 * ContentRegistry 并按 classpath() 读新布局，确认资源根靠 defaults.json 定位、jar 里没有 styles.json / factions.json。
 * 参数：模组 jar 路径
 */
public final class JarLoadCheck {
    public static void main(String[] args) throws Exception {
        Path jar = Path.of(args[0]);
        CatalogCheck.check(jar);
        URL gson = com.google.gson.Gson.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader cl = new URLClassLoader(new URL[]{jar.toUri().toURL(), gson}, ClassLoader.getPlatformClassLoader())) {
            Class<?> reg = cl.loadClass("io.github.noncontextual.playerecho.brain.data.ContentRegistry");
            URL from = reg.getProtectionDomain().getCodeSource().getLocation();
            if (!Path.of(from.toURI()).equals(jar.toAbsolutePath())) throw new IllegalStateException("ContentRegistry loaded from " + from);
            if (cl.getResource("fakesoldiers/styles.json") != null || cl.getResource("fakesoldiers/factions.json") != null)
                throw new IllegalStateException("old layout still packed");
            Object src = reg.getMethod("classpath").invoke(null);
            Method load = reg.getMethod("load", reg.getClassLoader().loadClass("io.github.noncontextual.playerecho.brain.data.ContentRegistry$Source"));
            Object r = load.invoke(null, src);
            Object factions = reg.getMethod("factionIds").invoke(r);
            // 阵营不止 NULL（S5.3 起有 law、11-15 起有 nether）：只查 NULL 在、各阵营都读得出来
            if (!(factions instanceof Set<?> ids) || !ids.contains("null")) throw new IllegalStateException("factions " + factions);
            for (String rank : new String[]{"soldier", "general", "commander", "slicee"}) reg.getMethod("unit", String.class, String.class).invoke(r, "null", rank);
            System.out.println("jarLoadCheck ok: " + jar.getFileName() + " factions=" + factions);
        }
    }
}
