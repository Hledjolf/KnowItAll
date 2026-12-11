package hledjolf.knowitall.api;

import java.util.List;
import java.util.Map;

/**
 * One player's entry about one subject. {@code display}: journal, implicit or op-only. A mod must
 * never display an implicit or op-only entry to a non-operator player.
 */
public final class EntryView {
    public final String subject;
    /** {@code known}, or {@code unidentified} (a ??? row). */
    public final String identity;
    /** For an unidentified entry, its hint's language key. */
    public final String hint;
    public final String display;
    /** By fact key, in key order. */
    public final Map<String, BeliefView> beliefs;
    /** Each as {@code <owner> <tag>}, in the order set. */
    public final List<String> tags;
    /** The world tick and the wall clock (epoch ms) when first learned. */
    public final long firstLearnedTick;
    public final long firstLearnedWall;
    /** Distance from the asked position, for {@code nearby}; else -1. */
    public final double distance;

    public EntryView(String subject, String identity, String hint, String display, Map<String, BeliefView> beliefs, List<String> tags,
        long firstLearnedTick, long firstLearnedWall, double distance) {
        this.subject = subject;
        this.identity = identity;
        this.hint = hint;
        this.display = display;
        this.beliefs = beliefs;
        this.tags = tags;
        this.firstLearnedTick = firstLearnedTick;
        this.firstLearnedWall = firstLearnedWall;
        this.distance = distance;
    }
}
