package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.SkillClaims.Decl;
import io.github.noncontextual.playerecho.brain.SkillClaims.Holds;
import io.github.noncontextual.playerecho.brain.SkillClaims.Ignore;
import io.github.noncontextual.playerecho.brain.SkillClaims.Interrupt;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 优先级不变量（作者 11-08「做！…我觉得是每次修复前的基础」，design/x1_registry_n3.md §8.5）：层 1 即时指令 &gt; 2 仪态锁手 &gt; 3 保命 &gt; 4 补给 &gt; 5 交战 / 指令赶路 &gt; 6 闲时习惯，
 * 层在 interrupts.json layers（唯一来源，SkillClaims 读时校验每个条目都有层）。
 * ① 打断表每一行只许高层（数小）打断低层，同层为层内先后；② 低层的占用不许把高层的开始门关着：claims 相交、又没有打断行（忽略占用）也没有 ignore 行 = 饿死。
 * 现存违规列在 KNOWN_*，每条写明出处、待作者裁；新出现的违规、或者 KNOWN 里已经不再违规的都让本测红（清单与实况保持一致）
 */
class PriorityLayersTest {
    /** 低层打断高层的现存行（holder &lt;- preempting）：11-05 AI 助手 §8.3 / §7.7 定的，不是作者裁决；报作者裁，未改 */
    static final Set<String> KNOWN_ROWS = Set.of(
            // T5（§7.7）：Engage 抢占捡盒——交战（5）挂起捡东西（4）
            "pickup<-engageSlot",
            // §8.3 第 1 条（AI 助手 11-05）：起飞开始时暂停正在跑的进食 / 喷药 / 续隐身——起飞（5）挂起保命（3）与补给（4）
            "sustain<-lift", "buff<-lift", "invisibility<-lift");

    /** 低层占用挡住高层开始门的现存组合（条目(层) blocked by 技能键/事实(层)）：基线在 test 资源 priority_starved_known.txt，待作者逐类裁 */
    static Set<String> knownStarved() throws java.io.IOException {
        try (var in = PriorityLayersTest.class.getResourceAsStream("/priority_starved_known.txt")) {
            assertNotNull(in, "priority_starved_known.txt");
            Set<String> out = new TreeSet<>();
            for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\\R"))
                if (!line.isBlank() && !line.startsWith("#")) out.add(line.trim());
            return out;
        }
    }

    @Test
    void everyRegisteredEntryHasALayer() {
        for (Decl d : SkillClaims.decls()) {
            int l = SkillClaims.layer(d.id());
            assertTrue(l >= 1 && l <= 6, d.id() + " layer " + l);
        }
    }

    @Test
    void interruptRowsOnlyLetAHigherLayerPreemptALowerOne() {
        Set<String> bad = new TreeSet<>();
        for (Interrupt r : SkillClaims.interrupts())
            if (SkillClaims.layer(r.preempting()) > SkillClaims.layer(r.holder()))
                bad.add(r.holder() + "<-" + r.preempting());
        assertEquals(new TreeSet<>(KNOWN_ROWS), bad, "rows where a lower layer suspends a higher one (holder<-preempting); fix the row or, if an owner ruling, list it in KNOWN_ROWS");
    }

    @Test
    void aLowerLayerNeverHoldsAHigherLayerOutOfItsGate() throws java.io.IOException {
        Set<String> bad = new TreeSet<>();
        for (Decl x : SkillClaims.decls()) {
            if (x.claims().isEmpty()) continue;
            int lx = SkillClaims.layer(x.id());
            for (Holds h : SkillClaims.holds()) {
                if (h.skill().equals(x.skill()) || h.skill().equals(SkillClaims.HOST) || Collections.disjoint(h.resources(), x.claims())) continue;
                // 占用方的层：这个技能键的条目里最高的（同一实例挂两处时取保守值，少报不多报）
                int lh = Integer.MAX_VALUE;
                List<String> entries = new ArrayList<>();
                for (Decl d : SkillClaims.declsOf(h.skill()))
                    if (d.skill().equals(h.skill())) {
                        lh = Math.min(lh, SkillClaims.layer(d.id()));
                        entries.add(d.id());
                    }
                if (entries.isEmpty() || lh <= lx) continue;
                boolean preempted = false;
                for (Interrupt r : SkillClaims.interrupts())
                    if (r.preempting().equals(SkillClaims.entry(x.id())) && entries.contains(r.holder()) && r.ignoreHolder()) preempted = true;
                boolean ignored = false;
                for (Ignore i : SkillClaims.ignores())
                    if (i.appliesTo(x) && (i.holder() == null || i.holder() == h.fact())) ignored = true;
                if (!preempted && !ignored) bad.add(x.id() + "(" + lx + ") blocked by " + h.skill() + "/" + h.fact() + "(" + lh + ")");
            }
        }
        var report = java.nio.file.Path.of("build/arch/priority_starved_known.txt");
        java.nio.file.Files.createDirectories(report.getParent());
        java.nio.file.Files.write(report, bad);
        assertEquals(knownStarved(), bad, "a lower layer's hold closes a higher layer's start gate with neither an interrupt row nor an ignore line");
    }
}
