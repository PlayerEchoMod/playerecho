package io.github.noncontextual.playerecho.unit;

import java.util.UUID;

/**
 * An account belongs to the position even if the Bot changes. reserve = 生在这一行的预备部分（count − field）；
 * vanguard = 生在编制的第一行（行序即出兵顺序，ontology §1.3）
 */
public record Placement(Address address, boolean reserve, String bot, UUID partition, Seat seat, boolean standalone, boolean vanguard) {
    public Placement {
        if (seat == null) seat = Seat.BOT;
    }

    public record Address(String template, UUID instance, int squad, String row, int index) {
        public Address {
            if (row == null || row.isBlank() || index < 0) throw new IllegalArgumentException("placement.address");
        }
    }

    /**
     * 这一位出生时就定下的身份（生成时由 Bot 定义推出，之后不再反推）：leader = 召唤计划的领袖行；troop = Bot 用起名规则（兵种）；
     * account = 人物单人队的人物 id 或外援账号 aux:&lt;Bot 引用&gt;；addItems = 领袖领 kit 时补的物品
     */
    public record Seat(boolean leader, boolean troop, String account, com.google.gson.JsonObject addItems) {
        public static final Seat BOT = new Seat(false, false, null, null);

        public Seat {
            if (addItems != null) addItems = addItems.deepCopy();
        }
    }

    public static Placement of(String ref, UUID owner, Address address, boolean solo, boolean reserve, Seat seat, boolean vanguard) {
        return new Placement(address, reserve, ref, owner, seat, solo, vanguard);
    }

    public static Placement single(String ref) {
        return new Placement(null, false, ref, null, Seat.BOT, false, false);
    }

    public Placement owned(UUID owner) {
        return partition != null || owner == null ? this : new Placement(address, reserve, bot, owner, seat, standalone, vanguard);
    }

    public Placement solo() {
        return new Placement(address, reserve, bot, partition, seat, true, vanguard);
    }

    public Placement at(Address updated) {
        return new Placement(updated, reserve, bot, partition, seat, standalone, vanguard);
    }

    public boolean troop() { return seat.troop(); }
    public boolean leader() { return seat.leader(); }
    public String account() { return seat.account(); }
    public boolean auxiliary() { return account() != null && account().startsWith(UnitSpec.AUXILIARY_PREFIX); }
    public boolean personalSlot() { return account() != null || standalone && !leader(); }

    /** 这名兵是不是这一行（的主行或预备部分）生出来的：同一 Bot、同一分区、同样的领袖与预备身份 */
    public boolean matches(Position row, String ref, UUID owner, boolean reserve) {
        return bot != null && bot.equals(ref) && (!bot.startsWith("custom:") || partition != null && partition.equals(owner))
                && !standalone && this.reserve == reserve && leader() == row.leads();
    }
}
