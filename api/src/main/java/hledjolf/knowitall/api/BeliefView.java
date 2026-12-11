package hledjolf.knowitall.api;

import java.util.List;

/**
 * What a player believes about one fact. {@code value} is JSON-level: Boolean, Long, Double,
 * String, or a Map (a position {world, x, y, z}, a range {min, max, n}).
 */
public final class BeliefView {
    public final String fact;
    public final Object value;
    public final double confidence;
    public final boolean firstHand;
    public final int corroboration;
    /** The source types behind it, newest first, each once. */
    public final List<String> sourceTypes;
    /** It differs from the subject's current true value. */
    public final boolean stale;
    /** Two of its sources disagree. */
    public final boolean contradicted;

    public BeliefView(String fact, Object value, double confidence, boolean firstHand, int corroboration, List<String> sourceTypes, boolean stale,
        boolean contradicted) {
        this.fact = fact;
        this.value = value;
        this.confidence = confidence;
        this.firstHand = firstHand;
        this.corroboration = corroboration;
        this.sourceTypes = sourceTypes;
        this.stale = stale;
        this.contradicted = contradicted;
    }
}
