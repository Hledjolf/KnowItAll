package knowitall.sidecar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import knowitall.engine.Knowledge;
import knowitall.json.Obj;

/**
 * Where a tagged book or line can be found (format 1.4): {@code {"region": ["Zone1_*"], "place": ["crypt"],
 * "underground": true}}. All it says must hold; in a list, any one. What isn't known of a spot (no Proscenium, so no
 * building) never matches.
 */
public final class Where {
    /** A spot in the world, as far as the adapter can tell. */
    public static final class Spot {
        public static final Spot UNKNOWN = new Spot(null, null, false);
        /** The game's region there, by its id, or null. */
        final String region;
        /** The kinds of the building there and of the site it's in ({@code crypt}, {@code camp}), and their own references. */
        final Collection<String> kinds;
        final boolean underground;

        public Spot(String region, Collection<String> kinds, boolean underground) {
            this.region = region;
            this.kinds = kinds == null ? Collections.<String>emptyList() : kinds;
            this.underground = underground;
        }
    }

    static final List<String> KEYS = Collections.unmodifiableList(Arrays.asList("region", "place", "underground"));

    private final List<String> regions;
    private final List<String> kinds;
    private final Boolean underground;

    private Where(List<String> regions, List<String> kinds, Boolean underground) {
        this.regions = regions;
        this.kinds = kinds;
        this.underground = underground;
    }

    /** Null for none; throws, in words, when it isn't one. */
    static Where parse(Object o) {
        if (o == null) return null;
        Map<String, Object> m = Obj.map(o);
        if (m == null || m.isEmpty()) throw new IllegalArgumentException("where needs region, place or underground");
        for (String k : m.keySet()) {
            if (!KEYS.contains(k)) throw new IllegalArgumentException("where has no " + k + ": it takes region, place and underground");
        }
        if (m.containsKey("underground") && !(m.get("underground") instanceof Boolean)) throw new IllegalArgumentException("where.underground isn't true or false");
        return new Where(patterns(m, "region"), patterns(m, "place"), (Boolean) m.get("underground"));
    }

    private static List<String> patterns(Map<String, Object> m, String key) {
        if (!m.containsKey(key)) return null;
        List<String> out = new ArrayList<>();
        for (Object o : m.get(key) instanceof List ? (List<?>) m.get(key) : Collections.singletonList(m.get(key))) {
            if (!(o instanceof String) || ((String) o).isEmpty()) throw new IllegalArgumentException("where." + key + " is a name, or a list of them");
            out.add((String) o);
        }
        if (out.isEmpty()) throw new IllegalArgumentException("where." + key + " is empty");
        return out;
    }

    boolean holds(Spot s) {
        if (underground != null && underground != s.underground) return false;
        if (regions != null && (s.region == null || !any(regions, s.region))) return false;
        if (kinds == null) return true;
        for (String k : s.kinds) {
            if (k != null && any(kinds, k)) return true;
        }
        return false;
    }

    private static boolean any(List<String> patterns, String text) {
        for (String p : patterns) {
            if (Knowledge.glob(p, text)) return true;
        }
        return false;
    }
}
