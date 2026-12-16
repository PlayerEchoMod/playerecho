package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.kits.FactionDefs;

import java.util.Objects;
import java.util.UUID;

/** An account belongs to the position even if the Bot changes. */
public record Placement(Address address, boolean reserve, String bot, UUID partition,
                        Position.Treatment treatment, boolean standalone) {
    public record Address(String template, UUID instance, int squad, String row, int index) {
        public Address {
            if (row == null || row.isBlank() || index < 0) throw new IllegalArgumentException("placement.address");
        }
    }

    public static Placement of(Position row, String ref, UUID owner, Address address, boolean solo) {
        return new Placement(address, row.value().reserve(), ref, owner, row.value().treatment(), solo);
    }

    public static Placement single(String ref) {
        return new Placement(null, false, ref, null, null, false);
    }

    public Placement owned(UUID owner) {
        return partition != null || owner == null ? this : new Placement(address, reserve, bot, owner, treatment, standalone);
    }

    public Placement solo() {
        return new Placement(address, reserve, bot, partition, treatment, true);
    }

    public boolean troop() { return treatment != null && treatment.troop() != null; }
    public boolean leader() { return treatment != null && treatment.as() != null; }
    public String account() { return treatment == null ? null : treatment.aux(); }
    public boolean auxiliary() { return account() != null && account().startsWith(UnitSpec.AUXILIARY_PREFIX); }
    public boolean personalSlot() { return account() != null || standalone && !leader(); }
    public String rank() {
        if (leader()) return treatment.as();
        if (!troop()) return "commander";
        return Position.Troop.parse(null, treatment.troop()).rank();
    }

    public String faction(String fallback) {
        return troop() ? Position.Troop.parse(fallback, treatment.troop()).faction() : fallback;
    }

    public boolean survivesToken(String faction) {
        return standalone || (troop() || account() != null)
                && FactionDefs.survivesToken(faction(faction), troop() ? rank() : null, account());
    }

    public boolean matches(Position row, String ref, UUID owner) {
        return bot != null && bot.equals(ref) && (!bot.startsWith("custom:") || partition != null && partition.equals(owner))
                && !standalone && reserve == row.value().reserve() && Objects.equals(treatment, row.value().treatment());
    }
}
