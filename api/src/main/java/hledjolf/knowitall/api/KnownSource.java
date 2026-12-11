package hledjolf.knowitall.api;

/**
 * A source of an item the player knows ({@code knownSources}) or a yield of a subject ({@code knownYields}). {@code beliefOdds}: the believed chance per event, or -1 when only the fact is known.
 * {@code how}: experience, told or declared.
 */
public final class KnownSource {
    public final String from;
    public final String action;
    public final String item;
    public final double beliefOdds;
    public final long trials;
    public final String how;
    /** The method's display key, for sources a mod declared; else null. */
    public final String method;

    public KnownSource(String from, String action, String item, double beliefOdds, long trials, String how, String method) {
        this.from = from;
        this.action = action;
        this.item = item;
        this.beliefOdds = beliefOdds;
        this.trials = trials;
        this.how = how;
        this.method = method;
    }
}
