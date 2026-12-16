package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderArmy;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.unit.UnitRank;
import io.github.noncontextual.playerecho.world.SkinCards;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;

/** 兵种默认 Bot 与指定 Bot 上线后分别核对待遇、定义、出身和实选皮肤。 */
public class SeatPersonResolveGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_seat_person", structure = "fakesoldiers-gametest:arena", maxTicks = 600)
    public void seatAndPersonKeepTheirBirth(GameTestHelper ctx) {
        String[] seat = {null};
        boolean[] spawned = {false};
        LeaderPanelGameTests.run(ctx, "gt_seat_person", (leader, tick) -> {
            var server = ctx.getLevel().getServer();
            ctx.assertTrue(tick < 500, "the seat soldier and the person must come online");
            LeaderArmy nul = LeaderArmy.nul();
            if (!spawned[0]) {
                if (tick < 3) return false;
                ctx.assertTrue(GtFixtures.troop(ctx.getLevel(), ctx.absoluteVec(new Vec3(14.5, 1, 10.5)), 0, NullArmy.Rank.SOLDIER, leader.getUUID(), true, -1, nul),
                        "soldier seat queued");
                seat[0] = NullArmy.lastSpawned;
                ctx.assertTrue(GtFixtures.spawn(ctx.getLevel(), ctx.absoluteVec(new Vec3(18.5, 1, 10.5)), 0, GtFixtures.UNDERSCORE, leader.getUUID(), true, -1),
                        "queue " + GtFixtures.UNDERSCORE.bot());
                spawned[0] = true;
                return false;
            }
            BotUnit soldier = NullArmy.units().get(seat[0]), person = NullArmy.units().get(GtFixtures.UNDERSCORE.nick().toLowerCase(java.util.Locale.ROOT));
            if (soldier == null || person == null) return false;
            ServerPlayer soldierBody = server.getPlayerList().getPlayer(soldier.id), personBody = server.getPlayerList().getPlayer(person.id);
            if (soldierBody == null || personBody == null || soldierBody.tickCount < 3 || personBody.tickCount < 3) return false;

            ctx.assertTrue(soldier.spec.placement().troop() && nul.era().defaultBot("soldier").equals(soldier.spec.bot()), "troop keeps its selected Bot");
            ctx.assertTrue(soldier.rank == NullArmy.Rank.SOLDIER, "seat rank: " + soldier.rank);
            ctx.assertTrue(nul.birth().equals(soldier.origin), "seat origin = the army's: " + soldier.origin);
            ctx.assertTrue(wears(soldierBody, io.github.noncontextual.playerecho.army.SoloBots.skin(soldier.spec.skin())), "troop uses the selected skin");

            var expected = GtFixtures.UNDERSCORE;
            ctx.assertTrue(person.spec != null && expected.bot().equals(person.spec.bot()) && expected.nick().equals(person.spec.name())
                    && expected.kit().equals(person.spec.kit()) && expected.slot().equals(person.spec.placement().account()), "person spec: " + person.spec);
            ctx.assertTrue(fields(NullArmy.Rank.execution(nul.faction, person.spec.placement())).equals(fields(person.rank)), "person rank row: " + person.rank);
            ctx.assertTrue(nul.birth().equals(person.origin), "person origin = the army's: " + person.origin);
            ctx.assertTrue(wears(personBody, io.github.noncontextual.playerecho.army.SoloBots.skin(person.spec.skin())), "Bot uses its selected skin");
            return true;
        });
    }

    private static List<Object> fields(UnitRank r) {
        return Arrays.asList(r.faction, r.ordinal(), r.key, r.label, r.naming, r.pathBlock, r.vanguard, r.survivesToken, r.wraith());
    }

    private static boolean wears(ServerPlayer body, SkinCards.Look look) {
        SkinCards.Skin s = look == null || look.skin() == null ? null : SkinCards.get().skin(look.skin());
        if (s == null) return true;
        var profile = body.getGameProfile();
        return SkinCards.get().signed(profile, s.id()) || s.local() != null && s.local().equals(SkinCards.get().local(profile));
    }
}
