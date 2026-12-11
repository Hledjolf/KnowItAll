package hledjolf.knowitall.api;

import java.util.Set;

/** What {@code find} returns. Null fields don't filter. */
public final class Filter {
    /** A subject kind (place, creature...). */
    public String kind;
    /** Only entries holding a belief for this fact. */
    public String fact;
    /** Only entries with this tag (any owner). */
    public String tag;
    /** Only these displays; null means all. */
    public Set<String> displays;
    public int limit = 100;
}
