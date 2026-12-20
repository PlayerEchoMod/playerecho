package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.kits.KitIcons;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 从代码 / 数据生成人物总表（作者 11-20：docs/research/persons_table_1120.md 不手抄）。每套人物 / 领袖 kit 一行；
 * 写到 -Dplayerecho.personsTable 指的文件，没给写 build/persons_table_1120.md
 */
class PersonsTableTest {
    @Test
    void writePersonsTable() throws Exception {
        List<FactionDefs.Leader> eras = new ArrayList<>();
        for (String f : io.github.noncontextual.playerecho.brain.data.ContentRegistry.get().factionIds())
            for (String id : EquipmentFixtures.eraIds(f)) eras.add(io.github.noncontextual.playerecho.army.TroopFixture.era(f, id));
        StringBuilder b = new StringBuilder();
        b.append("# 人物 / 领袖 kit 总表（作者 11-20「名单说了算」）\n\n");
        b.append("由 `PersonsTableTest` 从阵营文件名单与 kits/index.json 生成，不手改。身份只看名单：名单上 = 那个阵营那段时期的人物，")
                .append("不在任何名单上的人物类 kit = 外援，首领 kit = 领袖本人；阵营、时期两列只是显示用的标签。\n\n");
        b.append("| 人 | 键 | 阵营 | 时期 | 身份 | 外援页不显示的阵营时期 |\n|---|---|---|---|---|---|\n");
        int rows = 0;
        for (String kit : Kits.allBuiltinIds()) {
            Kits.Label l = Kits.builtinLabel(kit);
            if (l.category() != Kits.Category.FREAK && l.category() != Kits.Category.LEADER) continue;
            String who = KitIcons.person(kit);
            List<String> identity = new ArrayList<>(), hidden = new ArrayList<>();
            for (FactionDefs.Leader e : eras) {
                String at = FactionDefs.label(e.faction()) + "·" + e.label();
                if (e.leaderKits().contains(kit)) identity.add(at + " 领袖本人");
                if (io.github.noncontextual.playerecho.army.TroopFixture.personKits(e).contains(kit)) identity.add(at + " 人物");
            }
            UnitSpec aux = Auxiliaries.choices().stream().filter(s -> s.kit().equals(kit)).findFirst().orElse(null);
            if (aux != null) {
                identity.add("外援");
                for (FactionDefs.Leader e : eras) if (!Auxiliaries.visible(aux, e)) hidden.add(FactionDefs.label(e.faction()) + "·" + e.label());
            }
            if (identity.isEmpty()) identity.add("哪里都招不到");
            String period = Kits.periodText(kit);
            b.append("| ").append(who).append(" | `").append(kit).append("` | ").append(l.faction())
                    .append(" | ").append(period == null ? "—" : period).append(" | ").append(String.join("；", identity))
                    .append(" | ").append(hidden.isEmpty() ? "—" : String.join("、", hidden)).append(" |\n");
            rows++;
        }
        String out = System.getProperty("playerecho.personsTable", "build/persons_table_1120.md");
        Path p = Path.of(out);
        if (p.getParent() != null) Files.createDirectories(p.getParent());
        Files.writeString(p, b.toString());
        assertTrue(rows > 20, "rows " + rows);
    }
}
