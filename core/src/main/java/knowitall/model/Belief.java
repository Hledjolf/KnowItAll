package knowitall.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What one player believes about one fact of one subject (MODEL.md §3.3). Each source is kept with the value it
 * gave, newest first, capped at {@link #CAP} with a count of the rest, so "contradicted" can be worked out. The
 * believed value, confidence, first-hand flag and corroboration are derived from them by {@link Weights}.
 */
public final class Belief {
    public static final int CAP = 8;

    /** A source and the value it gave. */
    public static final class Said {
        public final Source source;
        public final Object value;

        public Said(Source source, Object value) {
            this.source = source;
            this.value = value;
        }
    }

    private final List<Said> said = new ArrayList<>();
    private int more;
    private Time learnedAt;

    public List<Said> said() {
        return Collections.unmodifiableList(said);
    }

    /** Sources dropped past the cap. */
    public int more() {
        return more;
    }

    /** When the player first held this belief. */
    public Time learnedAt() {
        return learnedAt;
    }

    /** Adds what a source said, newest first. */
    public void add(Source s, Object value) {
        if (learnedAt == null) learnedAt = s.at;
        said.add(0, new Said(s, value));
        while (said.size() > CAP) {
            said.remove(said.size() - 1);
            more++;
        }
    }

    /**
     * For imports and running observations, which must be safe to repeat: when the newest source has the same
     * origin, its value is replaced (or left alone if equal) instead of a new source being added. Returns false when
     * nothing changed.
     */
    public boolean upsert(Source s, Object value) {
        if (!said.isEmpty() && said.get(0).source.sameOrigin(s)) {
            if (same(said.get(0).value, value)) return false;
            said.set(0, new Said(s, value));
            return true;
        }
        for (Said x : said) {
            if (x.source.sameOrigin(s) && same(x.value, value)) return false;
        }
        add(s, value);
        return true;
    }

    /** Takes out what these sources said. Returns whether any had; with none left, the belief says nothing. */
    public boolean forget(java.util.function.Predicate<Source> from) {
        return said.removeIf(s -> from.test(s.source));
    }

    /** For the store: rebuilds a belief exactly as saved. {@code newestFirst} as {@link #said()} gives it. */
    public static Belief restore(List<Said> newestFirst, int more, Time learnedAt) {
        Belief b = new Belief();
        b.said.addAll(newestFirst);
        b.more = more;
        b.learnedAt = learnedAt;
        return b;
    }

    /**
     * The value believed: an operator's correction if there is one (the newest), else the newest first-hand one, else
     * the newest from the most trusted source.
     */
    public Object value() {
        for (Said s : said) {
            if (s.source.type == SourceType.OPERATOR) return s.value;
        }
        Said best = null;
        for (Said s : said) {
            if (s.source.type == SourceType.EXPERIENCE) return s.value;
            if (best == null || Weights.weight(s.source) > Weights.weight(best.source)) best = s;
        }
        return best == null ? null : best.value;
    }

    public boolean firstHand() {
        for (Said s : said) {
            if (s.source.type == SourceType.EXPERIENCE) return true;
        }
        return false;
    }

    /** Independent sources (different type or id) agreeing with the believed value. */
    public int corroboration() {
        Object v = value();
        List<Source> origins = new ArrayList<>();
        for (Said s : said) {
            if (!same(s.value, v)) continue;
            boolean seen = false;
            for (Source o : origins) seen |= o.sameOrigin(s.source);
            if (!seen) origins.add(s.source);
        }
        return origins.size();
    }

    /** Confidence 0..1 from the independent agreeing sources: 1 − Π(1 − weight). */
    public double confidence() {
        Object v = value();
        List<Source> origins = new ArrayList<>();
        double miss = 1.0;
        for (Said s : said) {
            if (!same(s.value, v)) continue;
            boolean seen = false;
            for (Source o : origins) seen |= o.sameOrigin(s.source);
            if (seen) continue;
            origins.add(s.source);
            miss *= 1 - Weights.weight(s.source);
        }
        return 1 - miss;
    }

    /** Two kept sources gave different values. */
    public boolean contradicted() {
        for (int i = 1; i < said.size(); i++) {
            if (!same(said.get(i).value, said.get(0).value)) return true;
        }
        return false;
    }

    static boolean same(Object a, Object b) {
        if (a == null || b == null) return a == b;
        if (a instanceof Number && b instanceof Number) return ((Number) a).doubleValue() == ((Number) b).doubleValue();
        return a.equals(b);
    }

    /**
     * How much one source counts toward confidence. Provisional constants (MODEL.md §6: "the confidence formula's
     * constants" are data, to tune); kept in one place so they can move to a data file.
     */
    public static final class Weights {
        private Weights() {
        }

        public static double weight(Source s) {
            double base;
            switch (s.type) {
                case OPERATOR: base = 1.0; break;
                case WORLD: base = 0.95; break;
                case EXPERIENCE: base = 0.9; break;
                case PRACTICE: base = 0.8; break;
                case TEXT: base = 0.7; break;
                case TRIANGULATION: base = 0.6; break;
                case SHARED: base = 0.6; break;
                case ENEMY: base = 0.4; break;
                default: base = 0.3; break; // hearsay
            }
            if ("untrusted".equals(s.trust)) return base * 0.4;
            return base;
        }
    }
}
