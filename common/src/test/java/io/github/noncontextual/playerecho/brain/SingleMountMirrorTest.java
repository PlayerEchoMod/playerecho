package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.SkillClaims.Expr;
import io.github.noncontextual.playerecho.brain.SkillClaims.Fact;
import io.github.noncontextual.playerecho.brain.SkillClaims.Item;
import io.github.noncontextual.playerecho.brain.skill.Skill.Resource;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** S2c §2.3, historical declaration data from faf884064. */
class SingleMountMirrorTest {
    private static final Set<Fact> MACE_STATE_FACTS = EnumSet.of(Fact.SLOT, Fact.SLOT_SIT, Fact.ESCAPE_WIND_LAUNCH);
    private static final Set<String> DOCUMENTED = Set.of("escape#mace", "loadout", "descend", "bowl", "maceDefence", "sustain", "lift", "smash",
            "portalExit", "idle", "engage", "sprintTail", "keepRange", "strafe", "shieldUse", "aimTrack", "jumpReset", "shieldReact", "comboBreak");

    @Test
    void soldierDeclarationsMatchAndMaceChangesAreExplicit() throws Exception {
        var differences = new TreeSet<String>();
        var report = new ArrayList<String>();
        try (var in = getClass().getResourceAsStream("/arch/s2c_old_claims.txt")) {
            assertNotNull(in);
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
                String[] fields = line.split(" ; ");
                String[] head = fields[0].split(" ");
                if (!head[0].equals("M")) compare(false, head[1], fields, differences, report);
                if (!head[0].equals("S")) compare(true, head[1], fields, differences, report);
            }
        }
        Path out = Path.of("build/arch/s2c_decl_diff.txt");
        Files.createDirectories(out.getParent());
        Files.write(out, report, StandardCharsets.UTF_8);
        assertEquals(DOCUMENTED, differences);
    }

    private static void compare(boolean mace, String oldId, String[] fields, Set<String> differences, List<String> report) {
        String id = mace && oldId.equals("escape") ? "escape#mace" : oldId;
        var now = SkillClaims.of(id);
        assertNotNull(now, id);
        var oldClaims = EnumSet.noneOf(Resource.class);
        for (String part : fields[1].split(" ")) {
            if (part.equals("-") || part.endsWith(mace ? "@S" : "@M")) continue;
            oldClaims.add(Resource.valueOf(part.split("@")[0]));
        }
        Expr oldWhen = historical(fields[2], mace), oldAlways = historical(fields[3], mace);
        Item oldGear = Item.valueOf(fields[4]);
        if (!mace) {
            if (id.equals("crossbow")) {
                assertTrue(oldClaims.isEmpty());
                oldClaims.add(Resource.HANDS);
            }
            assertEquals(oldClaims, now.claims(), id);
            assertEquals(oldGear, now.requires(), id);
        } else if (!oldClaims.equals(now.claims()) || oldGear != now.requires()) {
            differences.add(id);
            report.add(id + " claims " + oldClaims + " -> " + now.claims() + ", item " + oldGear + " -> " + now.requires());
        }
        var facts = EnumSet.noneOf(Fact.class);
        facts.addAll(oldWhen.facts());
        facts.addAll(oldAlways.facts());
        facts.addAll(now.when().facts());
        facts.addAll(now.always().facts());
        if (!mace) facts.removeAll(MACE_STATE_FACTS);
        Fact[] bits = facts.toArray(Fact[]::new);
        for (int mask = 0; mask < (1 << bits.length); mask++) {
            var on = EnumSet.noneOf(Fact.class);
            for (int i = 0; i < bits.length; i++) if ((mask & (1 << i)) != 0) on.add(bits[i]);
            if (!mace && id.equals("descend") && now.when().facts().contains(Fact.RESCUE_NEEDED)
                    && on.contains(Fact.RESCUE_NEEDED) && (on.contains(Fact.LIFT_REVOKED)
                    || on.contains(Fact.LIFT_ROUTING) && !on.contains(Fact.LIFT_LAUNCHING))) continue;
            boolean wasWhen = oldWhen.eval(on::contains), isWhen = now.when().eval(on::contains);
            if (id.equals("sustain") || id.equals("descend")) isWhen |= SkillClaims.plan(now).running(on::contains);
            boolean wasAlways = oldAlways.eval(on::contains), isAlways = now.always().eval(on::contains);
            if (!mace) {
                assertEquals(wasWhen, isWhen, id + " when at " + on);
                assertEquals(wasAlways, isAlways, id + " always at " + on);
            } else if (wasWhen != isWhen || wasAlways != isAlways) {
                differences.add(id);
                report.add(id + " " + on + " when " + wasWhen + " -> " + isWhen + ", always " + wasAlways + " -> " + isAlways);
            }
        }
    }

    private static Expr historical(String text, boolean mace) {
        return new Expr(text.replace("MACE_MODE", Boolean.toString(mace)).replace("RECOVERY_OWNED", "RECOVERY")
                .replace("SLOT_GROUND", "false").replace("HAS_TARGET && !SLOT_APPROACH", "false")
                .replace("SUSTAIN || EAT_WALK", "SUSTAIN"));
    }
}
