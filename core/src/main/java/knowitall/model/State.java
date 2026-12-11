package knowitall.model;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * One step in a subject's history (MODEL.md §3.1): when, what changed, the true facts from then on, and who said so
 * ({@code catalogue}, {@code adapter}, {@code operator}, {@code sidecar:<mod id>} or {@code provider:<mod id>}).
 * Facts hold JSON-level values (Boolean, Long, Double, String, and maps for positions and ranges).
 */
public final class State {
    public final Time since;
    public final Change change;
    public final Map<String, Object> facts;
    public final String source;

    public State(Time since, Change change, Map<String, Object> facts, String source) {
        if (change == null) throw new IllegalArgumentException("no change");
        if (!validSource(source)) throw new IllegalArgumentException("bad truth source: " + source);
        this.since = since;
        this.change = change;
        this.facts = Collections.unmodifiableMap(new TreeMap<>(facts == null ? Collections.<String, Object>emptyMap() : facts));
        this.source = source;
    }

    /** Decision 4: who may set true values. */
    public static boolean validSource(String s) {
        if ("catalogue".equals(s) || "adapter".equals(s) || "operator".equals(s)) return true;
        return s != null && ((s.startsWith("sidecar:") && s.length() > 8) || (s.startsWith("provider:") && s.length() > 9));
    }
}
