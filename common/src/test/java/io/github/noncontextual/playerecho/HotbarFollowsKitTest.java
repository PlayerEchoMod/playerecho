package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.unit.UnitFixtures;
import io.github.noncontextual.playerecho.army.EntryFixtures;

import com.google.gson.JsonObject;
import io.github.noncontextual.playerecho.army.Auxiliaries;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.SquadPersons;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitFamilies;
import io.github.noncontextual.playerecho.kits.Kits;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.unit.UnitSpec;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * player_layer_1213 §5 第 1 条：打法全在 Bot 层，快捷栏不排序（格位照 kit，偏好 + 熟练度只决定补哪些物品上快捷栏）。
 * 座位、kit、各层数据都不带排法；退役的 hotbar.layout 读到记 C20 并忽略
 */
class HotbarFollowsKitTest {
    record Obj(String kind, String who, String kit, String faction, UnitSpec spec, UnitRank rank) {}

    static List<Obj> objects() {
        List<Obj> out = new ArrayList<>();
        var families = KitFamilies.catalog();
        for (String faction : ContentRegistry.get().factionIds())
            for (String period : EquipmentFixtures.eraIds(faction)) {
                var era = FactionDefs.era(faction, period);
                for (var row : era.roster().entrySet()) {
                    var rank = NullArmy.Rank.byKey(faction, row.getKey());
                    var variants = new TreeSet<>(List.of(row.getValue()));
                    for (String id : Kits.allBuiltinIds()) if (id.startsWith(row.getValue() + ".")) variants.add(id);
                    for (String id : variants) out.add(new Obj("roster", faction + "/" + period + "/" + row.getKey(), id, faction, null, rank));
                }
                for (String person : era.persons()) {
                    var spec = SquadPersons.byId(person).spec();
                    var rank = NullArmy.Rank.execution(faction, spec.placement());
                    for (String id : families.get(KitFamilies.family(EquipmentFixtures.personKit(era, person))))
                        out.add(new Obj("person", faction + "/" + period + "/" + person, id, faction, spec, rank));
                }
            }
        for (var spec : Auxiliaries.choices())
            out.add(new Obj("auxiliary", spec.kit(), spec.kit(), ContentRegistry.NULL, spec, NullArmy.Rank.execution(ContentRegistry.NULL, spec.placement())));
        for (String boss : List.of("ashswagg", "clownpierce", "flamefrags", "jamatop", "lettucek", "saparata", "spokeishere", "wemmbu")) {
            var spec = BossSummons.spec(boss);
            if (!spec.spawnLeader()) continue;
            var leader = EntryFixtures.preset(spec.squad().commander().value().bot(), null, null, null, 2);
            out.add(new Obj("leader", boss, leader.kit(), spec.army(), leader, NullArmy.Rank.execution(spec.army(), leader.placement())));
        }
        for (String id : Kits.allBuiltinIds()) {
            var spec = EntryFixtures.preset(Players.DEFAULT_BOT, "TestBot", id, null, 2);
            out.add(new Obj("preset", id, id, ContentRegistry.NULL, spec, NullArmy.Rank.execution(ContentRegistry.NULL, spec.placement())));
        }
        return out;
    }

    /** 每个对象（roster 行、人物、外援、首领、bot 预设）解析出的习惯树没有 hotbar 节点，座位行没有打法字段 */
    @Test
    void noLayerCarriesAHotbarLayout() {
        var reg = ContentRegistry.get();
        for (Obj o : objects()) {
            String profile = o.spec() == null ? o.rank().key : o.spec().profile();
            String[] fer = profile.split("/", -1);
            String content = reg.factionIds().contains(o.faction()) ? o.faction() : ContentRegistry.NULL;
            JsonObject tree = (fer.length == 3 ? reg.unit(fer[0], io.github.noncontextual.playerecho.unit.UnitSpec.Profile.parse(profile).rank(), fer[1]) : reg.unit(content, profile, null)).habitTree();
            assertFalse(tree.has("hotbar"), o.toString());
            assertFalse(Kits.cardHabits(o.kit()).containsKey("hotbar.layout"), o.toString());
        }
        for (String faction : reg.factionIds())
            for (var rank : reg.factionFile(faction).getAsJsonObject("ranks").entrySet())
                for (String field : List.of("brain", "maceGroup", "loadout"))
                    assertFalse(rank.getValue().getAsJsonObject().has(field), faction + "/" + rank.getKey() + "." + field);
    }

    /** 外部数据（个体卡、规格、调试命令）还写着 hotbar.layout：忽略，不抛 */
    @Test
    void theRetiredLayoutHabitIsIgnored() {
        var p = ContentRegistry.get().unit(ContentRegistry.NULL, "soldier");
        assertDoesNotThrow(() -> p.override("hotbar.layout", "mace"));
        assertDoesNotThrow(() -> p.override("hotbar.layout", 1));
        assertNull(p.habit("hotbar.layout"));
        var spec = UnitFixtures.withHabits(io.github.noncontextual.playerecho.army.EntryFixtures.preset("preset:null:soldier", "Gtx", null, null, 2)
                , java.util.Map.of("hotbar.layout", "axeFirst"));
        assertDoesNotThrow(() -> spec.applyHabits(ContentRegistry.get().unit(ContentRegistry.NULL, "soldier")));
    }

    /** 补给恢复不走 equip：kitClass（背包事实）要在建大脑之前恢复 */
    @Test
    void resumeSupplyClassifiesBeforeTheBrain() throws Exception {
        String src = Files.readString(ArchScan.MAIN.resolve("army/NullArmy.java"), StandardCharsets.UTF_8);
        int at = src.indexOf("static void resumeSupply(");
        String body = src.substring(at, src.indexOf("\n    }", at));
        int resume = body.indexOf("unit.equipment.resume(player)"), brain = body.indexOf("unit.brain(");
        assertTrue(resume >= 0 && brain > resume, "resumeSupply restores kitClass before building the brain");
    }
}
