package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.EquipmentFixtures;
import io.github.noncontextual.playerecho.boss.BossFixtures;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.boss.BossSummons;
import io.github.noncontextual.playerecho.brain.assign.UnitDraw;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.kits.KitFill;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * player_layer_1213 §4 第 2 条：入场隐身只由入场单子给，Wraith 的那份改成打法上从自己 kit 喝一瓶。
 * 搬前 = max(单子, 兵种习惯 entryTicks：Wraith 座位 9600、其余 0)；搬后 = max(单子, 打法 arrival.buffs 开且续隐身时 kit 里最长的隐身药)。
 * 每个预设阵营的出兵方式与每个 Boss 的成员单子逐兵种对照
 */
class EntryConcealmentDataTest {
    private static final int OLD_WRAITH_ENTRY = 9600;

    private record Entry(String where, String faction, String era, String rank, int sheet) {}

    @Test
    void everyPresetSeatEntersAsLongAsBefore() throws Exception {
        var reg = ContentRegistry.get();
        var entries = new java.util.ArrayList<Entry>();
        for (String faction : reg.factionIds())
            for (String era : EquipmentFixtures.eraIds(faction)) {
                var sheets = new java.util.LinkedHashMap<String, Integer>();
                sheets.put("horn", FactionDefs.horn(faction).invisibilityTicks());
                if (FactionDefs.deployMode(faction) == FactionDefs.DeployMode.PORTAL) { sheets.put("gate", 0); sheets.put("pearl", 0); }
                for (var s : sheets.entrySet())
                    for (String rank : FactionDefs.era(faction, era).roster().keySet())
                        entries.add(new Entry(faction + "/" + s.getKey(), faction, era, rank, s.getValue()));
            }
        for (String boss : java.util.List.of("ashswagg", "clownpierce", "jamatop", "lettucek", "saparata", "spokeishere")) {
            var spec = BossSummons.spec(boss);
            String era = FactionDefs.era(spec.army(), spec.era().isEmpty() ? null : spec.era()).id();
            int sheet = BossFixtures.memberSheet(spec).invisibility(spec.army());
            for (String rank : spec.squad().positions().stream().filter(p -> !p.value().reserve() && p.troop() != null).map(p -> p.troop()).toList()) entries.add(new Entry("boss " + boss, spec.army(), era, rank, sheet));
        }
        Set<String> differ = new TreeSet<>(), drinks = new TreeSet<>();
        for (Entry e : entries) {
            var rank = NullArmy.Rank.byKey(e.faction(), e.rank());
            assertNotNull(rank, e.toString());
            var profile = UnitDraw.draw(reg, e.faction(), e.rank(), e.era(), Rng.seeded(7), 7).profile();
            String kit = FactionDefs.era(e.faction(), e.era()).roster().get(e.rank());
            int carried = profile.num("arrival.buffs", -1) > 0 && profile.num("invisibility.renew", -1) > 0 ? longestInvisibility(kit) : 0;
            int before = Math.max(e.sheet(), rank.wraith() ? OLD_WRAITH_ENTRY : 0), after = Math.max(e.sheet(), carried);
            if (before != after) differ.add(e + " before=" + before + " after=" + after);
            if (carried > e.sheet()) drinks.add(e.where() + " " + e.rank());
        }
        assertEquals(Set.of(), differ);
        assertEquals(Set.of("boss spokeishere wraith", "boss spokeishere wraith_cart", "boss spokeishere wraith_spear",
                "null/gate wraith", "null/gate wraith_cart", "null/gate wraith_spear",
                "null/pearl wraith", "null/pearl wraith_cart", "null/pearl wraith_spear"), drinks,
                "seats that now spend one carried potion at entry");
    }

    /** 过 KitFill 流水线后主包与副手里最长的隐身药（tick） */
    private static int longestInvisibility(String kit) throws Exception {
        int best = 0;
        var items = KitFillTest.kit(new KitFillTest.Ops(), kit);
        for (int i = 0; i < items.size(); i++) {
            if (i > 35 && i < 40) continue;
            var t = items.get(i);
            if (t.count() <= 0) continue;
            if (KitFill.LONG_INVIS.equals(t.potion())) best = Math.max(best, 9600);
            else if (KitFill.INVIS.equals(t.potion())) best = Math.max(best, 3600);
        }
        return best;
    }
}
