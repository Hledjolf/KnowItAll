package knowitall.model;

/** An operator made a player forget something (CONTRACT.md §12.6): kept with the player's notes for good, so it can be looked up. */
public final class Forgotten {
    public final Time at;
    /** The operator's player id, or {@code console}. */
    public final String by;
    /** As it was asked for: a subject, {@code set:...}, {@code kind:...} or {@code all}. */
    public final String what;
    /** How many entries and counts went. */
    public final int entries;
    public final int counters;

    public Forgotten(Time at, String by, String what, int entries, int counters) {
        if (at == null || by == null || by.isEmpty() || what == null || what.isEmpty()) throw new IllegalArgumentException("who forgot what, when?");
        this.at = at;
        this.by = by;
        this.what = what;
        this.entries = entries;
        this.counters = counters;
    }
}
