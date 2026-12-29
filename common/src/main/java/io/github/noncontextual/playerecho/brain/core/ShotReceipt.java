package io.github.noncontextual.playerecho.brain.core;

import java.util.function.ToIntFunction;

/** COMPOSE1227 */
public final class ShotReceipt {
    public enum State { PENDING, FIRED, DENIED, EXPIRED }

    public record Evidence(ToIntFunction<Snapshot> uses, ToIntFunction<Snapshot> ammo,
                           String spentItem, ToIntFunction<Snapshot> arrivals) {
        public Evidence(ToIntFunction<Snapshot> uses, ToIntFunction<Snapshot> ammo) {
            this(uses, ammo, null, null);
        }

        public Release track() { return new Release(this); }

        public ShotReceipt request(Snapshot s, Intent input) {
            return request(s, input, AtomResult.REPORT_TICKS);
        }

        public ShotReceipt request(Snapshot s, Intent input, double patience) {
            return new ShotReceipt(this, s, input, patience, false);
        }

        public ShotReceipt grantedUse(Snapshot s, Intent input) {
            return new ShotReceipt(this, s, input, AtomResult.REPORT_TICKS, true);
        }
    }

    public static final Evidence BOW = new Evidence(s -> s.inv.bowUses, s -> s.inv.arrows);
    public static final Evidence CROSSBOW = new Evidence(s -> s.inv.crossbowUses + s.inv.crossbowBroken, null);
    public static final Evidence TRIDENT = new Evidence(s -> s.inv.tridentUses, null);

    public static final Evidence PEARL = new Evidence(s -> s.self.ownPearls, s -> s.inv.count(ItemIds.PEARL),
            ItemIds.PEARL, s -> s.self.pearlTeleports);
    public static final Evidence WIND = new Evidence(s -> -s.inv.count(ItemIds.WIND), null, ItemIds.WIND, null);

    public static final class Release {
        private final Evidence evidence;
        private ShotReceipt shot;
        private State state;
        private long firedAt;

        private Release(Evidence evidence) { this.evidence = evidence; }
        public void reset() { shot = null; state = null; }

        public Intent submit(Snapshot s, Intent input) {
            if (input == null) return null;
            shot = evidence.request(s, input);
            state = State.PENDING;
            return input;
        }

        public long age(long now) { return shot == null ? Long.MAX_VALUE : now - shot.sentAt; }
        public int priorArrivals() { return shot == null ? -1 : shot.arrivals; }
        public boolean confirmed() { return state == State.FIRED; }
        public int flightTicks(long now) {
            return confirmed() ? (int) Math.clamp(now - firedAt, 0L, Integer.MAX_VALUE) : 0;
        }
        public boolean pending() { return state == State.PENDING; }
        public boolean landed(Snapshot s) { return confirmed() && shot.arrived(s); }
        public boolean observe(Snapshot s) {
            if (pending()) {
                state = shot.observe(s);
                if (confirmed()) firedAt = s.tick;
            }
            return confirmed();
        }
    }

    private final Evidence evidence;
    private final Intent input;
    private final boolean granted;
    private final long sentAt, deadline;
    private final int before, stock, arrivals;
    private final boolean ready;

    private ShotReceipt(Evidence evidence, Snapshot s, Intent input, double patience, boolean granted) {
        this.granted = granted;
        this.evidence = evidence;
        this.input = input;
        sentAt = s.tick;
        deadline = sentAt + Math.max(1, (long) Math.ceil(patience));
        before = evidence.uses.applyAsInt(s);
        stock = evidence.ammo == null ? 0 : evidence.ammo.applyAsInt(s);
        arrivals = evidence.arrivals == null ? 0 : evidence.arrivals.applyAsInt(s);
        ready = evidence.spentItem != null && s.self.cooldownTicks(evidence.spentItem) == 0;
    }

    public long sentAt() { return sentAt; }

    private boolean arrived(Snapshot s) {
        return evidence.arrivals != null && evidence.arrivals.applyAsInt(s) > arrivals;
    }

    public static boolean rejected(Snapshot s, Intent input, long sentAt, boolean granted) {
        return input.deniedUse() || !granted && !input.has(Channel.HOTBAR)
                || s.tick == sentAt + 1 && (granted || input.get(Channel.MOUSE_R) == Button.CLICK)
                && s.report.use != Snapshot.Outcome.NONE && s.report.use != Snapshot.Outcome.EXECUTED;
    }

    public State observe(Snapshot s) {
        if (s.tick <= sentAt) return State.PENDING;
        if (rejected(s, input, sentAt, granted)) return State.DENIED;
        if (s.tick > deadline) return State.EXPIRED;
        if (evidence.uses.applyAsInt(s) > before || arrived(s)
                || ready && (s.self.cooldownTicks(evidence.spentItem) > 0
                || s.tick == sentAt + 1 && evidence.spentItem.equals(s.report.consumed))
                || evidence.ammo != null && !s.self.usingItem && evidence.ammo.applyAsInt(s) < stock) return State.FIRED;
        return s.tick == deadline ? State.EXPIRED : State.PENDING;
    }
}
