package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.army.BotEntries;
import io.github.noncontextual.playerecho.army.Players;
import io.github.noncontextual.playerecho.army.PresetCatalog;
import io.github.noncontextual.playerecho.army.Squad;
import io.github.noncontextual.playerecho.army.SquadTemplates;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.unit.Placement;
import io.github.noncontextual.playerecho.unit.Position;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 8 个内置召唤模板解析后召出来的是什么（行 → Bot、人数与上场数、拆出的预备部分、信物绑定、滞留图腾、入场单）与 5 个军队文件解析后的信物 / 能力 / 领袖 / 兵种家族 / Bot，
 * 逐行与 arch/summon_plan_snapshot.tsv 比。走 FactionTemplateLoader / BossSummons.spec / Positions / PresetCatalog / FactionDefs 的真实路径，
 * 不重读 JSON；故意改数据时重写基线（失败信息给出写到 build/arch/ 的今天全量）。ontology §8 第 4 步换了形状，与 rc.4 基线的对照见提交说明。
 * 只有开服才有的（LeaderArmy 存档领袖、TotemRecall.available 的开发者面板开关、实际落点）不在这里
 */
class SummonPlanSnapshotTest {
    static final List<String> ABILITIES = List.of("witherCannon", "totemRecall", "spokeNight", "deathSound");

    static List<String> rows() {
        List<String> out = new ArrayList<>();
        for (FactionTemplate raw : FactionTemplateLoader.builtins()) template(out, raw);
        for (String f : new TreeSet<>(ContentRegistry.get().factionIds())) faction(out, f);
        out.sort(null);
        return out;
    }

    static void template(List<String> out, FactionTemplate raw) {
        FactionTemplate t = raw.effective((java.util.UUID) null);
        String id = "summon/" + t.id();
        BossSummons.Spec spec = BossSummons.spec(t.id());
        // 独立模板（army = none）的召唤进 NULL 军（BossSummons LeaderArmy.nul）
        String host = t.army();
        out.add(id + "\tname\t" + t.name());
        out.add(id + "\tarmy\t" + t.army() + " host=" + host);
        out.add(id + "\taliases\t" + t.aliases());
        out.add(id + "\tsize\t" + t.size() + " squads=" + t.squads().size());
        out.add(id + "\tleaderKit\t" + t.leaderKit());
        out.add(id + "\tfactionSkills\t" + t.factionSkills());
        out.add(id + "\ticon\t" + t.icon());
        flatten(out, id + "\tsettings", t.settings());
        out.add(id + "\tspec\tfront=" + spec.front() + " deploy=" + spec.deploy() + " gates=" + spec.gates() + " abilityCooldown=" + spec.abilityCooldown()
                + " wolfCount=" + spec.wolfCount() + " targetRadius=" + spec.targetRadius());
        out.add(id + "\tspec.modes\tleader=" + spec.leaderMode() + " member=" + spec.memberMode() + " leaderSheet=" + sheet(spec.leaderSheet(), host)
                + " memberSheet=" + sheet(BossFixtures.memberSheet(spec), host));
        out.add(id + "\tspec.recipes\t" + spec.recipes() + " ability=" + spec.ability());
        out.add(id + "\tspec.allocation\tmain=" + new TreeMap<>(spec.allocation(false)) + " reserve=" + new TreeMap<>(spec.allocation(true)));
        out.add(id + "\tspec.leaderName\t" + spec.leaderName());
        for (int i = 0; i < t.squads().size(); i++) squad(out, id + "/s" + i, t, i, host);
    }

    static void squad(List<String> out, String id, FactionTemplate t, int index, String host) {
        var s = t.squads().get(index);
        FactionDefs.Leader preset = FactionDefs.leader(host, s.preset());
        out.add(id + "\tpreset\twritten=" + s.preset() + " resolved=" + preset.faction() + "/" + preset.id() + " label=" + preset.label());
        out.add(id + "\tafter\t" + s.after());
        var leader = s.commander();
        FactionTemplate.Mode leaderMode = leader == null ? FactionTemplate.Mode.INSTANT : s.arrival(leader).mode();
        out.add(id + "\tleader\t" + (leader == null ? "-" : leader.id() + " bot=" + leader.bot()));
        entrance(out, id + "\tentrance", s.entrance(), leaderMode, host);
        for (var e : new TreeMap<>(s.entrances()).entrySet()) entrance(out, id + "\toverride/" + e.getKey(), e.getValue(), leaderMode, host);
        for (var skill : s.skills()) flatten(out, id + "\tskill/" + skill.id(), skill.settings());
        for (Position p : s.positions()) {
            String ref = p.bot();
            var seat = io.github.noncontextual.playerecho.army.Positions.placement(null, p, ref, new Placement.Address(t.id(), null, index, p.id(), 0), false);
            var arrival = s.arrival(p);
            out.add(id + "\trow/" + p.id() + "\tbot=" + ref + " count=" + p.count() + " field=" + p.field() + " lead=" + p.leads() + " aux=" + p.aux()
                    + " " + family(host, ref) + " " + bound(ref, seat) + " arrival=" + arrival.resolvedMode(leaderMode) + "/" + sheet(arrival.sheet(leaderMode), host));
            if (p.leads() && p.value().lead().addItems() != null) flatten(out, id + "\trow/" + p.id() + "/addItems", p.value().lead().addItems());
        }
        for (Position p : Position.split(s.positions()))
            out.add(id + "\tsplit/" + p.id() + "\tbase=" + Position.baseId(p.id()) + " count=" + p.count() + " field=" + p.field() + " reserveOnly=" + p.reserveOnly());
    }

    /** 兵种家族（池表里的序号、显示名、是不是 Wraith 一族）；不在池表里为 -1 */
    static String family(String army, String ref) {
        String family = Squad.family(ref);
        int index = Squad.families(army).indexOf(family);
        return "family=" + family + " pool=" + index + " label=" + Squad.familyLabel(family)
                + " wraith=" + (index >= 0 && Squad.wraithPool(army, Squad.POOL_BASE + index));
    }

    /** 信物用掉时坠不坠虚空（tokenBound）、能不能滞留图腾（totemRecall）：Bot 定义的字段，独立生成的不算（BotUnit.tokenBound / TotemRecall.eligible） */
    static String bound(String ref, Placement seat) {
        var bot = Players.entries(null).bot(ref);
        var traits = bot == null ? BotEntries.Traits.NONE : bot.traits();
        return "tokenBound=" + (!seat.standalone() && traits.tokenBound()) + " totemRecall=" + (!seat.standalone() && traits.totemRecall());
    }

    static void entrance(List<String> out, String key, FactionTemplate.Entrance e, FactionTemplate.Mode leaderMode, String host) {
        out.add(key + "\tmode=" + e.mode() + " resolved=" + e.resolvedMode(leaderMode) + " sheet=" + sheet(e.sheet(leaderMode), host));
        flatten(out, key, e.settings());
    }

    static String sheet(FactionDefs.EntrySheet s, String faction) {
        return s.path() + ":" + s.invisibilityTicks() + "->" + s.invisibility(faction);
    }

    static void faction(List<String> out, String f) {
        String id = "faction/" + f;
        out.add(id + "\tlabel\t" + FactionDefs.label(f) + " deployMode=" + FactionDefs.deployMode(f) + " tokenPanel=" + FactionDefs.deployFromTokenPanel(f));
        out.add(id + "\thorn\t" + FactionDefs.horn(f) + " refusal=" + (io.github.noncontextual.playerecho.kits.Abilities.offered(f, io.github.noncontextual.playerecho.kits.Abilities.HORN) ? null : "这支军队没有号角"));
        var tk = FactionDefs.token(f);
        out.add(id + "\ttoken\titem=" + tk.item() + " open=" + tk.open() + " voidOnPop=" + tk.voidOnPop() + " voidOnHook=" + tk.voidOnHook()
                + " tokenOnlyKit=" + tk.tokenOnlyKit() + " onLeaderDeath=" + tk.onLeaderDeath());
        out.add(id + "\ttoken.look\t" + tk);
        for (String a : ABILITIES) out.add(id + "\tability/" + a + "\t" + io.github.noncontextual.playerecho.kits.Abilities.factionAbilities(f).contains(a));
        for (String feature : io.github.noncontextual.playerecho.kits.Abilities.PER_LEADER) out.add(id + "\tdeclares/" + feature + "\t" + io.github.noncontextual.playerecho.kits.Abilities.offered(f, feature));
        out.add(id + "\tleaders\t" + FactionDefs.leaderIds(f));
        var bots = new TreeSet<String>();
        for (String l : FactionDefs.leaderIds(f)) {
            var preset = FactionDefs.leader(f, l);
            String k = id + "\tleader/" + l;
            out.add(k + "\tlabel=" + preset.label() + " bot=" + preset.bot() + " leaderKits=" + preset.leaderKits() + " squads=" + preset.squads()
                    + " troops=" + preset.troops() + " persons=" + preset.persons() + " personKits=" + TroopFixture.personKits(preset));
            out.add(k + "/features\t" + preset.features());
            for (String a : ABILITIES) out.add(k + "/devGated/" + a + "\t" + preset.devGated(a));
            bots.addAll(preset.troops());
            if (preset.bot() != null) bots.add(preset.bot());
        }
        out.add(id + "\tspawnOrder\t" + SquadTemplates.spawnOrder(f));
        var families = Squad.families(f);
        for (int i = 0; i < families.size(); i++)
            out.add(id + "\tfamily/" + families.get(i) + "\tpool=" + i + " label=" + Squad.familyLabel(families.get(i)) + " wraith=" + Squad.wraithPool(f, Squad.POOL_BASE + i));
        for (var p : FactionDefs.persons(f)) {
            out.add(id + "\tperson/" + p.id() + "\tname=" + p.name() + " bot=" + p.bot());
            bots.add(p.bot());
        }
        for (String ref : bots) {
            var def = PresetCatalog.bots().get(ref);
            var traits = def == null ? BotEntries.Traits.NONE : def.traits();
            out.add(id + "\tbot/" + ref + "\tnaming=" + (def == null ? null : io.github.noncontextual.playerecho.kits.Ref.id(def.namingRef())) + " pathBlock=" + (def == null ? null : PresetCatalog.pathBlock(def.styleRef().id()))
                    + " tokenBound=" + traits.tokenBound() + " totemRecall=" + traits.totemRecall() + " icon=" + traits.icon());
        }
    }

    /** JSON 叶子逐行（键按字典序，数组带下标）：改一项只亮一行 */
    static void flatten(List<String> out, String prefix, JsonElement e) {
        if (e == null || e.isJsonNull()) out.add(prefix + "\tnull");
        else if (e instanceof JsonObject o) {
            if (o.isEmpty()) out.add(prefix + "\t{}");
            new TreeMap<>(o.asMap()).forEach((k, v) -> flatten(out, prefix + "." + k, v));
        } else if (e.isJsonArray()) {
            var a = e.getAsJsonArray();
            if (a.isEmpty()) out.add(prefix + "\t[]");
            for (int i = 0; i < a.size(); i++) flatten(out, prefix + "[" + i + "]", a.get(i));
        } else out.add(prefix + "\t" + e);
    }

    @Test
    void summonPlansMatchSnapshot() throws Exception {
        List<String> now = rows();
        Path out = Path.of("build/arch/summon_plan_snapshot.tsv");
        Files.createDirectories(out.getParent());
        Files.write(out, now, StandardCharsets.UTF_8);
        List<String> base;
        try (var in = SummonPlanSnapshotTest.class.getResourceAsStream("/arch/summon_plan_snapshot.tsv")) {
            base = in == null ? List.of() : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        assertEquals(String.join("\n", base), String.join("\n", now),
                "summon plans changed; if intended, copy " + out.toAbsolutePath() + " to common/src/test/resources/arch/summon_plan_snapshot.tsv");
    }
}
