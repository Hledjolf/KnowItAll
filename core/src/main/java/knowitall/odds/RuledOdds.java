package knowitall.odds;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What a source can drop for one character with every loot rule and bonus applied (CONTRACT.md §3.4a: CommandDeck's
 * {@code odds}), in bare game ids. The {@code fingerprint} names the rules and bonuses in force; {@code ""} for none.
 */
public final class RuledOdds {
    public final String fingerprint;
    /** The list the source rolls after any list swap, or null when it rolls none (a block's own item). */
    public final String list;
    public final Map<String, ItemOdds> items;
    /** Items a closed gate keeps from dropping: chance 0. */
    public final Set<String> gated;

    public RuledOdds(String fingerprint, String list, Map<String, ItemOdds> items, Set<String> gated) {
        this.fingerprint = fingerprint == null ? "" : fingerprint;
        this.list = list;
        this.items = Collections.unmodifiableMap(new TreeMap<>(items));
        this.gated = Collections.unmodifiableSet(new TreeSet<>(gated));
    }

    /**
     * Each base item's chance weight and mean weight under these odds (INTERACTIONS-AND-DROPS.md §2): the chance and
     * mean now, each divided by the base value. A gated item, or one swapped away, weighs 0.
     */
    public Map<String, double[]> weights(Map<String, ItemOdds> base) {
        Map<String, double[]> out = new TreeMap<>();
        for (ItemOdds b : base.values()) {
            if (b.chance <= 0) continue;
            ItemOdds o = gated.contains(b.item) ? null : items.get(b.item);
            out.put(b.item, o == null ? new double[] {0, 0} : new double[] {o.chance / b.chance, b.mean > 0 ? o.mean / b.mean : 1});
        }
        return out;
    }

    /** Whether the other answer gives the same odds (the cache's check, when both carry one fingerprint). */
    public boolean same(RuledOdds o) {
        if (!fingerprint.equals(o.fingerprint) || !gated.equals(o.gated) || !items.keySet().equals(o.items.keySet())
            || (list == null ? o.list != null : !list.equals(o.list))) return false;
        for (ItemOdds a : items.values()) {
            ItemOdds b = o.items.get(a.item);
            if (Math.abs(a.chance - b.chance) > 1e-9 || Math.abs(a.mean - b.mean) > 1e-9) return false;
        }
        return true;
    }
}
