package knowitall.catalogue;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import knowitall.id.SubjectRef;

/** One thing the running game has (CATALOGUE-AND-VISIBILITY.md §1): its ref, the pack that defines it, its name key and true facts. */
public final class CatalogueItem {
    public final SubjectRef ref;
    /** {@code hytale} for the game's own, else the pack's mod id. */
    public final String origin;
    /** The display name's language key, or null. */
    public final String names;
    public final Map<String, Object> facts;

    public CatalogueItem(SubjectRef ref, String origin, String names, Map<String, Object> facts) {
        if (ref == null || origin == null || origin.isEmpty()) throw new IllegalArgumentException("catalogue item needs a ref and origin");
        this.ref = ref;
        this.origin = origin;
        this.names = names;
        this.facts = Collections.unmodifiableMap(new TreeMap<>(facts == null ? Collections.<String, Object>emptyMap() : facts));
    }
}
